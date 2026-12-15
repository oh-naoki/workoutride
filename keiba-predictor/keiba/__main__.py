"""使い方: python -m keiba {scrape,summary,backtest} ...（詳しくは README.md）"""
from __future__ import annotations

import argparse
import logging
from datetime import date
from pathlib import Path

import pandas as pd


def _date(s: str) -> date:
    return date.fromisoformat(s)


def main(argv=None) -> None:
    ap = argparse.ArgumentParser(prog="python -m keiba", description="JRA 単勝予想モデル（個人分析専用）")
    ap.add_argument("-v", "--verbose", action="store_true")
    sub = ap.add_subparsers(dest="cmd", required=True)

    sp = sub.add_parser("scrape", help="netkeiba から結果を取得して data/races.csv を作る")
    sp.add_argument("--start", type=_date, required=True, help="YYYY-MM-DD")
    sp.add_argument("--end", type=_date, help="YYYY-MM-DD（省略時は start と同じ日）")
    sp.add_argument("--out", default="data/races.csv")
    sp.add_argument("--raw-dir", default="data/raw")
    sp.add_argument("--interval", type=float, default=3.0, help="アクセス間隔（秒）。2秒未満は2秒に切り上げ")
    sp.add_argument("--include-jump", action="store_true", help="障害レースも含める")
    sp.add_argument("--offline", action="store_true", help="ネットに行かず data/raw/ だけから作り直す")

    sm = sub.add_parser("summary", help="races.csv のレース数と空欄率を表示")
    sm.add_argument("--csv", default="data/races.csv")

    bt = sub.add_parser("backtest", help="ウォークフォワード検証と回収率シミュレーション")
    bt.add_argument("--csv", default="data/races.csv")
    bt.add_argument("--dummy", action="store_true", help="架空データを作って検証する（data/dummy/）")
    bt.add_argument("--out-dir", default=None)
    bt.add_argument("--n-boot", type=int, default=2000)

    dm = sub.add_parser("dummy", help="架空データだけを作る")
    dm.add_argument("--out", default="data/dummy/races.csv")
    dm.add_argument("--start-year", type=int, default=2019)
    dm.add_argument("--end-year", type=int, default=2024)
    dm.add_argument("--seed", type=int, default=0)

    a = ap.parse_args(argv)
    logging.basicConfig(level=logging.DEBUG if a.verbose else logging.INFO,
                        format="%(asctime)s %(levelname)s %(message)s", datefmt="%H:%M:%S")
    logging.getLogger("urllib3").setLevel(logging.WARNING)

    if a.cmd == "scrape":
        from .fetcher import Fetcher
        from .scraper import scrape, summarize
        end = a.end or a.start
        if end < a.start:
            ap.error("--end は --start 以降にしてください")
        f = Fetcher(raw_dir=a.raw_dir, interval=a.interval, offline=a.offline)
        df = scrape(a.start, end, out_csv=a.out, fetcher=f, include_jump=a.include_jump)
        part = df[(df["race_date"] >= a.start.isoformat()) & (df["race_date"] <= end.isoformat())]
        print("\n" + summarize(part))
    elif a.cmd == "summary":
        from .scraper import summarize
        print(summarize(pd.read_csv(a.csv, dtype=str).replace("", pd.NA)))
    elif a.cmd == "dummy":
        from .dummy import write_dummy
        p = write_dummy(a.out, start_year=a.start_year, end_year=a.end_year, seed=a.seed)
        print(f"架空データを書きました: {p}")
    elif a.cmd == "backtest":
        from .backtest import run_backtest
        csv, out_dir = a.csv, a.out_dir
        if a.dummy:
            from .dummy import write_dummy
            csv = "data/dummy/races.csv"
            if not Path(csv).exists():
                logging.info("架空データを作成します → %s", csv)
                write_dummy(csv)
            out_dir = out_dir or "data/dummy/output"
        print(run_backtest(csv, out_dir or "data/output", n_boot=a.n_boot))


if __name__ == "__main__":
    main()
