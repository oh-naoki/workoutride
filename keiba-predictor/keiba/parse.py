"""netkeiba のHTMLを解析する関数（ネットワークに依存しない）。

注意: ページ構造は netkeiba の変更で変わることがあります。解析に失敗したページは
ログに出して飛ばすので、`python -m keiba summary` で空欄率を確認してください。
"""
from __future__ import annotations

import re
from datetime import date

from bs4 import BeautifulSoup

from . import JRA_COURSES

RACE_ID_RE = re.compile(r"/race/(\d{12})/?")
KAISAI_DATE_RE = re.compile(r"kaisai_date=(\d{8})")
HORSE_RE = re.compile(r"/horse/([0-9A-Za-z]+)")
JOCKEY_RE = re.compile(r"/jockey/(?:result/recent/|result/|profile/)?([0-9A-Za-z]+)")
TRAINER_RE = re.compile(r"/trainer/(?:result/recent/|result/|profile/)?([0-9A-Za-z]+)")
TRACK_MAP = {"良": "良", "稍重": "稍", "稍": "稍", "重": "重", "不良": "不", "不": "不"}


class ParseError(ValueError):
    pass


def place_code(race_id: str) -> str:
    return race_id[4:6]


def is_jra(race_id: str) -> bool:
    return len(race_id) == 12 and race_id.isdigit() and place_code(race_id) in JRA_COURSES


# ---------------- カレンダー / レース一覧 ----------------
def parse_calendar(html: str) -> list[str]:
    """カレンダーから kaisai_date=YYYYMMDD を集める（重複なし・昇順）。"""
    return sorted(set(KAISAI_DATE_RE.findall(html)))


def parse_race_list(html: str) -> list[str]:
    """レース一覧ページからレースID（12桁）を集める。中央以外も含む（呼び出し側で絞る）。"""
    soup = BeautifulSoup(html, "lxml")
    ids: list[str] = []
    for a in soup.find_all("a", href=True):
        m = RACE_ID_RE.search(a["href"])
        # /race/list/... や /race/movie/... ではなく /race/{12桁}/ だけ
        if m and re.search(r"/race/\d{12}/?($|\?|#)", a["href"]):
            ids.append(m.group(1))
    return sorted(set(ids))


# ---------------- 結果ページ ----------------
def _norm(s: str) -> str:
    return re.sub(r"\s+", "", s or "")


def _to_int(s: str | None):
    if s is None:
        return None
    m = re.search(r"-?\d+", s.replace(",", ""))
    return int(m.group()) if m else None


def _to_float(s: str | None):
    if s is None:
        return None
    m = re.search(r"-?\d+(?:\.\d+)?", s.replace(",", ""))
    return float(m.group()) if m else None


def parse_finish_pos(s: str):
    """'1' -> 1, '3(降)' -> 3, '中'/'取'/'除'/'失' -> None"""
    s = _norm(s)
    m = re.match(r"^(\d+)", s)
    return int(m.group(1)) if m else None


def parse_sex_age(s: str):
    s = _norm(s)
    m = re.match(r"^(牡|牝|セ|騸)(\d+)$", s)
    if not m:
        return None, None
    sex = "セ" if m.group(1) == "騸" else m.group(1)
    return sex, int(m.group(2))


def parse_body_weight(s: str):
    """'486(+4)' -> (486, 4)、'486(0)' -> (486, 0)、'計不' -> (None, None)"""
    s = _norm(s)
    m = re.match(r"^(\d{3})(?:\(([+\-]?\d+)\))?", s)
    if not m:
        return None, None
    w = int(m.group(1))
    d = int(m.group(2)) if m.group(2) is not None else None
    return w, d


def parse_race_conditions(text: str):
    """'芝右 外1600m / 天候 : 晴 / 芝 : 良 / 発走 : 15:25' などから (surface, distance, track_cond)。"""
    surface = distance = track = None
    m = re.search(r"(障|芝|ダ)[^0-9/]*?(\d{3,4})\s*m", text)
    if m:
        surface, distance = m.group(1), int(m.group(2))
    m = re.search(r"(?:芝|ダート|ダ)\s*[:：]\s*(稍重|不良|良|稍|重|不)", text)
    if m:
        track = TRACK_MAP[m.group(1)]
    return surface, distance, track


def _header_index(headers: list[str]) -> dict[str, int]:
    aliases = {
        "finish_pos": ["着順"],
        "frame_no": ["枠番", "枠"],
        "horse_no": ["馬番"],
        "horse": ["馬名"],
        "sex_age": ["性齢"],
        "weight_carried": ["斤量"],
        "jockey": ["騎手"],
        "last3f": ["上り", "上がり", "後3F"],
        "win_odds": ["単勝", "単勝オッズ", "オッズ"],
        "popularity": ["人気"],
        "body_weight": ["馬体重", "馬体重(増減)"],
        "trainer": ["調教師", "厩舎"],
    }
    idx: dict[str, int] = {}
    for key, names in aliases.items():
        for i, h in enumerate(headers):
            if h in names:
                idx[key] = i
                break
    required = ["finish_pos", "horse_no", "horse"]
    missing = [k for k in required if k not in idx]
    if missing:
        raise ParseError(f"結果表の列が見つかりません: {missing} / headers={headers}")
    return idx


def parse_result_page(html: str, race_id: str, fallback_date: date | None = None) -> list[dict]:
    """db.netkeiba.com/race/{race_id}/ を 1頭1行の dict のリストにする。"""
    soup = BeautifulSoup(html, "lxml")

    # --- レース条件 ---
    cond_text = ""
    box = soup.select_one("dl.racedata") or soup.select_one("div.data_intro") \
        or soup.select_one("div.RaceData01")
    if box is not None:
        cond_text = box.get_text(" ", strip=True)
    surface, distance, track = parse_race_conditions(cond_text)
    if surface is None:
        surface, distance, track2 = parse_race_conditions(soup.get_text(" ", strip=True)[:5000])
        track = track or track2

    # --- 日付 ---
    race_date = None
    small = soup.select_one("p.smalltxt") or soup.select_one("div.data_intro")
    text_for_date = small.get_text(" ", strip=True) if small else soup.get_text(" ", strip=True)[:5000]
    m = re.search(r"(\d{4})年(\d{1,2})月(\d{1,2})日", text_for_date)
    if m:
        race_date = date(int(m.group(1)), int(m.group(2)), int(m.group(3)))
    elif fallback_date is not None:
        race_date = fallback_date

    # --- 結果表 ---
    table = soup.select_one("table.race_table_01") or soup.find(
        "table", summary=re.compile("レース結果"))
    if table is None:
        raise ParseError(f"{race_id}: 結果表が見つかりません")
    rows = table.find_all("tr")
    header_cells = rows[0].find_all(["th", "td"])
    headers = [_norm(c.get_text()) for c in header_cells]
    idx = _header_index(headers)

    def cell(tds, key):
        i = idx.get(key)
        return tds[i] if i is not None and i < len(tds) else None

    def text(tds, key):
        c = cell(tds, key)
        return c.get_text(" ", strip=True) if c is not None else None

    def link_id(tds, key, regex):
        c = cell(tds, key)
        if c is None:
            return None
        for a in c.find_all("a", href=True):
            mm = regex.search(a["href"])
            if mm:
                return mm.group(1)
        return None

    out = []
    for tr in rows[1:]:
        tds = tr.find_all("td")
        if len(tds) < len(headers) - 2:   # 注記行などは飛ばす
            continue
        sex, age = parse_sex_age(text(tds, "sex_age") or "")
        bw, bwd = parse_body_weight(text(tds, "body_weight") or "")
        finish = parse_finish_pos(text(tds, "finish_pos") or "")
        out.append({
            "race_id": race_id,
            "race_date": race_date.isoformat() if race_date else None,
            "course": JRA_COURSES.get(place_code(race_id)),
            "surface": surface,
            "distance": distance,
            "track_cond": track,
            "horse_id": link_id(tds, "horse", HORSE_RE),
            "jockey_id": link_id(tds, "jockey", JOCKEY_RE),
            "trainer_id": link_id(tds, "trainer", TRAINER_RE),
            "frame_no": _to_int(text(tds, "frame_no")),
            "horse_no": _to_int(text(tds, "horse_no")),
            "sex": sex,
            "age": age,
            "weight_carried": _to_float(text(tds, "weight_carried")),
            "body_weight": bw,
            "body_weight_diff": bwd,
            "finish_pos": finish,
            "last3f": _to_float(text(tds, "last3f")),
            "win_odds": _to_float(text(tds, "win_odds")),
            "popularity": _to_int(text(tds, "popularity")),
        })
    if not out:
        raise ParseError(f"{race_id}: 結果表に行がありません")
    return out
