"""LightGBM 二値分類（1着かどうか）。出力はレース内で合計1に正規化する。"""
from __future__ import annotations

import lightgbm as lgb
import numpy as np
import pandas as pd

PARAMS = dict(
    objective="binary",
    learning_rate=0.03,
    num_leaves=31,
    min_child_samples=100,
    feature_fraction=0.8,
    bagging_fraction=0.8,
    bagging_freq=1,
    lambda_l2=1.0,
    verbose=-1,
    seed=42,
)
CATEGORICAL_FEATURES = ["surface_c", "track_c", "sex_c"]


def normalize_by_race(race_ids: pd.Series, p: np.ndarray) -> np.ndarray:
    s = pd.Series(p, index=race_ids.index)
    return (s / s.groupby(race_ids).transform("sum")).to_numpy()


def train(train_df: pd.DataFrame, valid_df: pd.DataFrame, features: list[str],
          num_boost_round: int = 3000, early_stopping: int = 100) -> lgb.Booster:
    cats = [c for c in CATEGORICAL_FEATURES if c in features]
    dtrain = lgb.Dataset(train_df[features], train_df["win"], categorical_feature=cats,
                         free_raw_data=False)
    dvalid = lgb.Dataset(valid_df[features], valid_df["win"], categorical_feature=cats,
                         reference=dtrain)
    return lgb.train(
        PARAMS, dtrain, num_boost_round=num_boost_round, valid_sets=[dvalid],
        callbacks=[lgb.early_stopping(early_stopping, verbose=False)],
    )


def predict(model: lgb.Booster, df: pd.DataFrame, features: list[str]) -> np.ndarray:
    raw = model.predict(df[features], num_iteration=model.best_iteration)
    return normalize_by_race(df["race_id"], raw)


def market_prob(df: pd.DataFrame) -> np.ndarray:
    """確定オッズから逆算した市場の勝率（1/オッズ をレース内で正規化し、控除分を除く）。"""
    inv = 1.0 / df["win_odds"]
    return (inv / inv.groupby(df["race_id"]).transform("sum")).to_numpy()
