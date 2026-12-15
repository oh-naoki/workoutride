"""開催日 → レースID → 結果ページ の順に取得して data/races.csv を作る。

同じコマンドを再実行すると、data/raw/ に保存済みのページはネットに取りに行かないので、
中断したところから続きを進められる。
"""
from __future__ import annotations

import logging
from datetime import date, timedelta
from pathlib import Path

import pandas as pd

from . import RACES_COLUMNS
from .fetcher import AccessBlocked, DisallowedByRobots, Fetcher, FetchError
from .parse import ParseError, is_jra, parse_calendar, parse_race_list, parse_result_page

log = logging.getLogger(__name__)

CALENDAR_URL = "https://race.netkeiba.com/top/calendar.html?year={y}&month={m}"
RACE_LIST_URL = "https://db.netkeiba.com/race/list/{ymd}/"
RESULT_URL = "https://db.netkeiba.com/race/{race_id}/"


def _months(start: date, end: date):
    y, m = start.year, start.month
    while (y, m) <= (end.year, end.month):
        yield y, m
        y, m = (y + 1, 1) if m == 12 else (y, m + 1)


def _month_end(y: int, m: int) -> date:
    nxt = date(y + 1, 1, 1) if m == 12 else date(y, m + 1, 1)
    return nxt - timedelta(days=1)


def kaisai_dates(fetcher: Fetcher, start: date, end: date) -> list[date]:
    out: list[date] = []
    today = date.today()
    for y, m in _months(start, end):
        url = CALENDAR_URL.format(y=y, m=m)
        # 終わっていない月のカレンダーは後で変わり得るので、キャッシュを使わず取り直す
        finished = _month_end(y, m) < today
        html = fetcher.get(url, use_cache=finished)
        if html is None:
            log.warning("カレンダーが取得できません: %s", url)
            continue
        for ymd in parse_calendar(html):
            d = date(int(ymd[:4]), int(ymd[4:6]), int(ymd[6:]))
            if start <= d <= end and d < today:
                out.append(d)
    return sorted(set(out))


def scrape(
    start: date,
    end: date,
    out_csv: Path | str = "data/races.csv",
    fetcher: Fetcher | None = None,
    include_jump: bool = False,
) -> pd.DataFrame:
    fetcher = fetcher or Fetcher()
    out_csv = Path(out_csv)
    rows: list[dict] = []
    done_race_ids: set[str] = set()
    failures: list[str] = []
    stopped_reason = None

    try:
        dates = kaisai_dates(fetcher, start, end)
        log.info("開催日 %d 日: %s", len(dates), ", ".join(d.isoformat() for d in dates[:10])
                 + (" ..." if len(dates) > 10 else ""))
        for d in dates:
            ymd = d.strftime("%Y%m%d")
            html = fetcher.get(RACE_LIST_URL.format(ymd=ymd))
            if html is None:
                log.warning("レース一覧なし: %s", ymd)
                continue
            race_ids = [r for r in parse_race_list(html) if is_jra(r)]
            log.info("%s: 中央 %d レース", d.isoformat(), len(race_ids))
            for race_id in race_ids:
                try:
                    page = fetcher.get(RESULT_URL.format(race_id=race_id))
                    if page is None:
                        failures.append(f"{race_id}\t404")
                        continue
                    recs = parse_result_page(page, race_id, fallback_date=d)
                except (FetchError, ParseError, DisallowedByRobots) as e:
                    log.warning("飛ばします %s: %s", race_id, e)
                    failures.append(f"{race_id}\t{e}")
                    continue
                if not include_jump and recs and recs[0]["surface"] == "障":
                    done_race_ids.add(race_id)   # 障害は既定で除外（取得済みなので再取得もしない）
                    continue
                rows.extend(recs)
                done_race_ids.add(race_id)
    except AccessBlocked as e:
        stopped_reason = str(e)
        log.error(stopped_reason)
    except DisallowedByRobots as e:
        stopped_reason = f"robots.txt で禁止されたページです: {e}"
        log.error(stopped_reason)
    except KeyboardInterrupt:
        stopped_reason = "中断されました（同じコマンドで続きから再開できます）"
        log.error(stopped_reason)

    df = merge_into_csv(rows, done_race_ids, out_csv)
    if failures:
        fail_path = out_csv.parent / "scrape_failures.tsv"
        fail_path.parent.mkdir(parents=True, exist_ok=True)
        with fail_path.open("a", encoding="utf-8") as f:
            f.write("\n".join(failures) + "\n")
        log.warning("取得・解析に失敗したレース %d 件 → %s", len(failures), fail_path)
    log.info("ネット取得 %d 回 / キャッシュ利用 %d 回", fetcher.n_network, fetcher.n_cache)
    if stopped_reason:
        raise SystemExit(f"停止: {stopped_reason}")
    return df


def merge_into_csv(rows: list[dict], race_ids: set[str], out_csv: Path) -> pd.DataFrame:
    """既存の races.csv に、今回のレースを差し替えで書き込む。"""
    new = pd.DataFrame(rows, columns=RACES_COLUMNS)
    if out_csv.exists():
        old = pd.read_csv(out_csv, dtype={"race_id": str, "horse_id": str,
                                          "jockey_id": str, "trainer_id": str})
        old = old[~old["race_id"].isin(race_ids)]
        new = pd.concat([old, new], ignore_index=True)
    new = new.sort_values(["race_date", "race_id", "horse_no"], kind="stable")
    out_csv.parent.mkdir(parents=True, exist_ok=True)
    tmp = out_csv.with_suffix(".csv.part")
    new.to_csv(tmp, index=False)
    tmp.replace(out_csv)
    return new


def summarize(df: pd.DataFrame) -> str:
    lines = []
    n_races = df["race_id"].nunique()
    lines.append(f"レース数: {n_races}  行数(頭数): {len(df)}")
    if n_races:
        lines.append(f"期間: {df['race_date'].min()} 〜 {df['race_date'].max()}")
        by = df.groupby(["race_date", "course"])["race_id"].nunique()
        lines.append("開催別レース数:")
        for (d, c), n in by.items():
            lines.append(f"  {d} {c}: {n}")
        lines.append("surface 内訳: " + ", ".join(f"{k}={v}" for k, v in
                                                df.drop_duplicates("race_id")["surface"].value_counts(dropna=False).items()))
    lines.append("列ごとの空欄率（高い順）:")
    na = df.isna().mean().sort_values(ascending=False)
    for col, r in na.items():
        lines.append(f"  {col:<18} {r:6.1%}  ({int(df[col].isna().sum())}件)")
    lines.append("※ finish_pos の空欄は取消・除外・中止。body_weight の空欄は計不・取消など。")
    return "\n".join(lines)
