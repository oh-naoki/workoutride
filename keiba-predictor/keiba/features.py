"""特徴量の作成。

リーク防止: 馬・騎手・調教師の過去成績は「レース日より前の日付」の結果だけから作る。
（日ごとに集計した累積値を merge_asof(allow_exact_matches=False) で結合するので、
同じ日の前のレースの結果も入らない。）オッズ・人気は特徴量に入れない。
"""
from __future__ import annotations

import numpy as np
import pandas as pd

CATEGORICAL = ["surface", "track_cond", "sex"]
SURFACE_CODE = {"芝": 0, "ダ": 1, "障": 2}
TRACK_CODE = {"良": 0, "稍": 1, "重": 2, "不": 3}
SEX_CODE = {"牡": 0, "牝": 1, "セ": 2}

PRIOR_STRENGTH = 30.0   # 騎手・調教師の率を全体平均に寄せる強さ（擬似出走数）


def load_races(path) -> pd.DataFrame:
    df = pd.read_csv(path, dtype={"race_id": str, "horse_id": str,
                                  "jockey_id": str, "trainer_id": str})
    df["race_date"] = pd.to_datetime(df["race_date"])
    return df


def prepare(df: pd.DataFrame) -> pd.DataFrame:
    """出走馬だけに絞り、目的変数や基本列を作る。"""
    df = df.copy()
    df = df[df["surface"] != "障"]
    # 取消・除外: 着順もオッズもない → 出走していないので除く。
    # 中止: 着順はないがオッズはある → 出走して負けた馬として残す。
    started = df["finish_pos"].notna() | df["win_odds"].notna()
    df = df[started & df["horse_id"].notna()].copy()
    df = df.sort_values(["race_date", "race_id", "horse_no"], kind="stable").reset_index(drop=True)
    df["year"] = df["race_date"].dt.year
    df["n_runners"] = df.groupby("race_id")["horse_id"].transform("size")
    df["win"] = (df["finish_pos"] == 1).astype(int)
    df["top3"] = (df["finish_pos"] <= 3).astype(int)
    denom = (df["n_runners"] - 1).clip(lower=1)
    df["finish_ratio"] = (df["finish_pos"] - 1) / denom          # 0 = 1着, 1 = 最下位
    df["last3f_rank"] = df.groupby("race_id")["last3f"].rank(method="average")
    n3 = df.groupby("race_id")["last3f"].transform("count")
    df["last3f_ratio"] = (df["last3f_rank"] - 1) / (n3 - 1).clip(lower=1)
    return df


def _asof_join(df: pd.DataFrame, stats: pd.DataFrame, by: list[str], cols: list[str]) -> pd.DataFrame:
    """stats（キー×日付ごとの「その日の結果まで含めた」値）を、df の各行に
    「レース日より前の最新の日付」の値として結合する。"""
    left = df[["_row", "race_date"] + by].sort_values("race_date")
    right = stats[["race_date"] + by + cols].sort_values("race_date")
    for b in by:  # merge_asof は by 列の型が揃っている必要がある
        left[b] = left[b].astype(str)
        right[b] = right[b].astype(str)
    merged = pd.merge_asof(left, right, on="race_date", by=by,
                           allow_exact_matches=False, direction="backward")
    merged = merged.set_index("_row")[cols]
    return df.join(merged, on="_row")


def _horse_history(df: pd.DataFrame) -> pd.DataFrame:
    h = df.sort_values(["horse_id", "race_date", "race_id"]).copy()
    g = h.groupby("horse_id", sort=False)
    h["h_prev_ratio"] = h["finish_ratio"]
    h["h_ratio_3"] = g["finish_ratio"].transform(lambda s: s.rolling(3, min_periods=1).mean())
    h["h_ratio_5"] = g["finish_ratio"].transform(lambda s: s.rolling(5, min_periods=1).mean())
    h["h_prev_l3f"] = h["last3f_ratio"]
    h["h_l3f_3"] = g["last3f_ratio"].transform(lambda s: s.rolling(3, min_periods=1).mean())
    h["h_starts"] = g.cumcount() + 1
    h["h_wins"] = g["win"].cumsum()
    h["h_top3"] = g["top3"].cumsum()
    h["h_win_rate"] = h["h_wins"] / h["h_starts"]
    h["h_top3_rate"] = h["h_top3"] / h["h_starts"]
    h["h_last_date"] = h["race_date"]
    h["h_last_dist"] = h["distance"]
    h["h_last_bw"] = h["body_weight"]
    cols = ["h_prev_ratio", "h_ratio_3", "h_ratio_5", "h_prev_l3f", "h_l3f_3", "h_starts",
            "h_win_rate", "h_top3_rate", "h_last_date", "h_last_dist", "h_last_bw"]
    # 同じ馬が同じ日に2回出ることは通常ないが、念のため日ごとの最後の値にまとめる
    return h.groupby(["horse_id", "race_date"], sort=False)[cols].last().reset_index(), cols


def _horse_surface_history(df: pd.DataFrame):
    h = df.sort_values(["horse_id", "surface", "race_date", "race_id"]).copy()
    g = h.groupby(["horse_id", "surface"], sort=False)
    h["hs_starts"] = g.cumcount() + 1
    h["hs_win_rate"] = g["win"].cumsum() / h["hs_starts"]
    h["hs_top3_rate"] = g["top3"].cumsum() / h["hs_starts"]
    h["_ratio_filled"] = h["finish_ratio"]
    h["hs_ratio_mean"] = g["_ratio_filled"].transform(lambda s: s.expanding().mean())
    cols = ["hs_starts", "hs_win_rate", "hs_top3_rate", "hs_ratio_mean"]
    return h.groupby(["horse_id", "surface", "race_date"], sort=False)[cols].last().reset_index(), cols


def _person_history(df: pd.DataFrame, key: str, prefix: str):
    """騎手・調教師: 日ごとの集計 → 累積。率は全体平均（その日まで）に寄せる。"""
    daily = df.groupby([key, "race_date"]).agg(n=("win", "size"), w=("win", "sum"),
                                               t=("top3", "sum")).reset_index()
    daily = daily.sort_values([key, "race_date"])
    g = daily.groupby(key, sort=False)
    daily[f"{prefix}_rides"] = g["n"].cumsum()
    daily["_w"] = g["w"].cumsum()
    daily["_t"] = g["t"].cumsum()
    # 全体平均もその日までの累積から（未来の情報を使わない）
    tot = df.groupby("race_date").agg(n=("win", "size"), w=("win", "sum"), t=("top3", "sum")).cumsum()
    tot["gw"] = tot["w"] / tot["n"]
    tot["gt"] = tot["t"] / tot["n"]
    daily = daily.join(tot[["gw", "gt"]], on="race_date")
    m = PRIOR_STRENGTH
    daily[f"{prefix}_win_rate"] = (daily["_w"] + m * daily["gw"]) / (daily[f"{prefix}_rides"] + m)
    daily[f"{prefix}_top3_rate"] = (daily["_t"] + m * daily["gt"]) / (daily[f"{prefix}_rides"] + m)
    cols = [f"{prefix}_rides", f"{prefix}_win_rate", f"{prefix}_top3_rate"]
    return daily[[key, "race_date"] + cols], cols


RELATIVE_COLS = ["h_ratio_5", "h_ratio_3", "h_prev_ratio", "h_win_rate", "h_l3f_3",
                 "j_win_rate", "t_win_rate", "body_weight", "weight_carried", "age",
                 "h_starts", "days_since"]


def build_features(df_raw: pd.DataFrame) -> tuple[pd.DataFrame, list[str]]:
    df = prepare(df_raw)
    df["_row"] = np.arange(len(df))

    hstats, hcols = _horse_history(df)
    df = _asof_join(df, hstats, ["horse_id"], hcols)
    sstats, scols = _horse_surface_history(df)
    df = _asof_join(df, sstats, ["horse_id", "surface"], scols)

    # 騎手・調教師: 全体平均に寄せた率。履歴がない人は全体平均そのもの。
    global_prior = df.groupby("race_date").agg(n=("win", "size"), w=("win", "sum"),
                                               t=("top3", "sum")).cumsum()
    global_prior = (global_prior[["w", "t"]].div(global_prior["n"], axis=0)
                    .rename(columns={"w": "_gw", "t": "_gt"}).reset_index())
    df = df.sort_values("race_date")
    df = pd.merge_asof(df, global_prior, on="race_date", allow_exact_matches=False)
    for key, prefix in [("jockey_id", "j"), ("trainer_id", "t")]:
        df[key] = df[key].fillna("unknown")
        pstats, pcols = _person_history(df, key, prefix)
        df = _asof_join(df, pstats, [key], pcols)
        df[f"{prefix}_rides"] = df[f"{prefix}_rides"].fillna(0)
        df[f"{prefix}_win_rate"] = df[f"{prefix}_win_rate"].fillna(df["_gw"])
        df[f"{prefix}_top3_rate"] = df[f"{prefix}_top3_rate"].fillna(df["_gt"])
    df = df.sort_values("_row").reset_index(drop=True)

    df["h_starts"] = df["h_starts"].fillna(0)
    df["hs_starts"] = df["hs_starts"].fillna(0)
    df["days_since"] = (df["race_date"] - df["h_last_date"]).dt.days
    df["dist_change"] = df["distance"] - df["h_last_dist"]
    df["is_debut"] = (df["h_starts"] == 0).astype(int)

    df["surface_c"] = df["surface"].map(SURFACE_CODE)
    df["track_c"] = df["track_cond"].map(TRACK_CODE)
    df["sex_c"] = df["sex"].map(SEX_CODE)

    rel = []
    g = df.groupby("race_id")
    for c in RELATIVE_COLS:
        df[f"{c}_rk"] = g[c].rank(pct=True)
        df[f"{c}_dm"] = df[c] - g[c].transform("mean")
        rel += [f"{c}_rk", f"{c}_dm"]

    feature_cols = [
        # レース条件
        "distance", "surface_c", "track_c", "n_runners",
        # 枠・馬
        "frame_no", "horse_no", "sex_c", "age", "weight_carried", "body_weight", "body_weight_diff",
        # 馬の過去成績
        "h_prev_ratio", "h_ratio_3", "h_ratio_5", "h_prev_l3f", "h_l3f_3", "h_starts",
        "h_win_rate", "h_top3_rate", "days_since", "dist_change", "is_debut",
        "hs_starts", "hs_win_rate", "hs_top3_rate", "hs_ratio_mean",
        # 騎手・調教師
        "j_rides", "j_win_rate", "j_top3_rate", "t_rides", "t_win_rate", "t_top3_rate",
    ] + rel
    return df, feature_cols
