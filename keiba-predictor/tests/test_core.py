import numpy as np
import pandas as pd
import pytest

from keiba.dummy import make_dummy
from keiba.backtest import evaluate_bets
from keiba.features import build_features
from keiba.fetcher import Fetcher, MIN_INTERVAL
from keiba.parse import (is_jra, parse_body_weight, parse_calendar, parse_finish_pos,
                         parse_race_conditions, parse_race_list, parse_result_page, parse_sex_age)


# ---------------- 解析 ----------------
def test_small_parsers():
    assert parse_body_weight("486(+4)") == (486, 4)
    assert parse_body_weight("450(-12)") == (450, -12)
    assert parse_body_weight("500(0)") == (500, 0)
    assert parse_body_weight("計不") == (None, None)
    assert parse_finish_pos("1") == 1
    assert parse_finish_pos("3(降)") == 3
    for s in ["中", "取", "除", "失"]:
        assert parse_finish_pos(s) is None
    assert parse_sex_age("牡3") == ("牡", 3)
    assert parse_sex_age("セ5") == ("セ", 5)
    assert parse_race_conditions("芝右 外1600m / 天候 : 晴 / 芝 : 良 / 発走 : 15:25") == ("芝", 1600, "良")
    assert parse_race_conditions("ダ右1800m / 天候 : 曇 / ダート : 稍重") == ("ダ", 1800, "稍")
    assert parse_race_conditions("障芝 外-内3570m / 天候 : 晴 / 芝 : 不良") == ("障", 3570, "不")
    assert is_jra("202406050811") and not is_jra("202444121801")


def test_calendar_and_list():
    cal = '<a href="../top/race_list.html?kaisai_date=20241228">28</a><a href="?kaisai_date=20241222">'
    assert parse_calendar(cal) == ["20241222", "20241228"]
    lst = ('<a href="/race/202406050811/">有馬記念</a><a href="/race/list/20241222/">x</a>'
           '<a href="/race/202409050912/">y</a><a href="/race/movie/202406050811/">m</a>')
    assert parse_race_list(lst) == ["202406050811", "202409050912"]


RESULT_HTML = """
<html><body><div class="data_intro"><dl class="racedata fc"><dd><h1>テストS</h1>
<p><span>芝右1600m / 天候 : 晴 / 芝 : 良 / 発走 : 15:25</span></p></dd></dl>
<p class="smalltxt">2024年12月28日 5回中山9日目 3歳以上オープン</p></div>
<table class="race_table_01" summary="レース結果">
<tr><th>着順</th><th>枠番</th><th>馬番</th><th>馬名</th><th>性齢</th><th>斤量</th><th>騎手</th>
<th>タイム</th><th>着差</th><th>通過</th><th>上り</th><th>単勝</th><th>人気</th><th>馬体重</th>
<th>調教師</th></tr>
<tr><td>1</td><td>3</td><td>5</td><td><a href="/horse/2020104567/">A</a></td><td>牡4</td><td>57</td>
<td><a href="/jockey/result/recent/05339/">J</a></td><td>1:33.0</td><td></td><td>2-2</td>
<td>34.1</td><td>3.4</td><td>1</td><td>486(+4)</td><td>[東] <a href="/trainer/result/recent/01051/">T</a></td></tr>
<tr><td>中</td><td>1</td><td>1</td><td><a href="/horse/2019a00123/">B</a></td><td>牝5</td><td>55</td>
<td><a href="/jockey/01088/">J2</a></td><td></td><td></td><td></td>
<td></td><td>25.1</td><td>8</td><td>計不</td><td><a href="/trainer/01120/">T2</a></td></tr>
</table></body></html>
"""


def test_result_page():
    rows = parse_result_page(RESULT_HTML, "202406050909")
    assert len(rows) == 2
    r = rows[0]
    assert r["race_date"] == "2024-12-28" and r["course"] == "中山"
    assert (r["surface"], r["distance"], r["track_cond"]) == ("芝", 1600, "良")
    assert (r["horse_id"], r["jockey_id"], r["trainer_id"]) == ("2020104567", "05339", "01051")
    assert (r["body_weight"], r["body_weight_diff"]) == (486, 4)
    assert (r["finish_pos"], r["last3f"], r["win_odds"], r["popularity"]) == (1, 34.1, 3.4, 1)
    assert rows[1]["finish_pos"] is None and rows[1]["horse_id"] == "2019a00123"


# ---------------- 取得 ----------------
def test_fetcher_interval_floor_and_cache(tmp_path):
    f = Fetcher(raw_dir=tmp_path, interval=0.5, offline=True)
    assert f.interval == MIN_INTERVAL
    url = "https://db.netkeiba.com/race/202406050811/"
    p = f.cache_path(url)
    p.parent.mkdir(parents=True)
    p.write_bytes('<meta charset="EUC-JP">テスト'.encode("euc_jp"))
    assert "テスト" in f.get(url)
    assert f.n_network == 0
    assert f.get("https://db.netkeiba.com/race/209999999999/") is None


# ---------------- リーク防止 ----------------
@pytest.fixture(scope="module")
def small():
    raw = make_dummy(start_year=2022, end_year=2022, races_per_day=6, seed=1)
    raw["race_date"] = pd.to_datetime(raw["race_date"])
    return raw


def test_no_same_day_or_future_leak(small):
    df, feats = build_features(small)
    # ある日以降の結果を全部消しても、その日の特徴量は変わらないはず
    cutoff = df["race_date"].sort_values().unique()[len(df["race_date"].unique()) // 2]
    mutated = small.copy()
    later = mutated["race_date"] >= cutoff
    mutated.loc[later, ["finish_pos", "last3f"]] = np.nan
    mutated.loc[later, "win_odds"] = 2.0   # 出走扱いは保つ
    df2, _ = build_features(mutated)
    key = ["race_id", "horse_id"]
    a = df[df["race_date"] == cutoff].set_index(key)[feats].sort_index()
    b = df2[df2["race_date"] == cutoff].set_index(key)[feats].sort_index()
    pd.testing.assert_frame_equal(a, b, check_dtype=False)


def test_odds_not_features(small):
    _, feats = build_features(small)
    assert not any("odds" in f or "popularity" in f for f in feats)


# ---------------- 買い方の集計 ----------------
def test_evaluate_bets_simple():
    pred = pd.DataFrame({
        "race_id": ["r1", "r1", "r2", "r2"],
        "race_date": pd.to_datetime(["2024-01-01"] * 2 + ["2024-01-02"] * 2),
        "year": 2024, "horse_no": [1, 2, 1, 2],
        "win": [1, 0, 0, 1], "win_odds": [2.0, 3.0, 1.5, 4.0], "popularity": [1, 2, 1, 2],
        "p_model": [0.6, 0.4, 0.7, 0.3],
    })
    pred["ev"] = pred["p_model"] * pred["win_odds"]
    s, y = evaluate_bets(pred, n_boot=50)
    s = s.set_index("買い方")
    assert s.loc["1番人気", "購入数"] == 2 and s.loc["1番人気", "回収率"] == pytest.approx(1.0)
    assert s.loc["全頭買い", "回収率"] == pytest.approx((200 + 400) / 400)
    assert s.loc["1番人気", "最大ドローダウン(円)"] == pytest.approx(100)
    # 期待値: 1.2, 1.2, 1.05, 1.2 → 1.1以上は3点
    assert s.loc["期待値1.1以上", "購入数"] == 3
