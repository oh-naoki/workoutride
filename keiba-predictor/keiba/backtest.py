"""年単位のウォークフォワード検証と、単勝100円買いのシミュレーション。"""
from __future__ import annotations

import logging
from pathlib import Path

import numpy as np
import pandas as pd
from sklearn.metrics import log_loss, roc_auc_score

from .features import build_features, load_races
from .model import market_prob, predict, train

log = logging.getLogger(__name__)

STAKE = 100
EV_THRESHOLDS = [1.0, 1.1, 1.2, 1.5]

CAVEATS = """\
【注意】
- 確定オッズ（締切後の最終オッズ）で計算しています。実際に買う時点のオッズは確定オッズと違い、
  期待値で選ぶ買い方ほど不利な方向にずれやすいので、ここでの回収率は実際より良く出やすいです。
- JRAの単勝の払戻率は80%です（控除率20%）。全頭買いの回収率が約80%になるのはこのためで、
  長期で100%を超えるのは簡単ではありません。
- 回収率の95%区間はレース単位のブートストラップです。区間が100%をまたぐなら、
  「儲かる」とも「損する」とも言えない程度の差です。
- 同じデータで何通りも買い方を試しているので、一番良い買い方の結果は偶然で良く見えている可能性があります。
- 個人の分析用です。結果は将来の利益を保証しません。"""


# ---------------- ウォークフォワード ----------------
def walk_forward(df: pd.DataFrame, features: list[str], min_train_years: int = 1) -> pd.DataFrame:
    years = sorted(df["year"].unique())
    preds = []
    for y in years:
        train_years = [t for t in years if t <= y - 2]
        if len(train_years) < min_train_years or (y - 1) not in years:
            continue
        tr = df[df["year"] <= y - 2]
        va = df[df["year"] == y - 1]
        te = df[df["year"] == y].copy()
        model = train(tr, va, features)
        te["p_model"] = predict(model, te, features)
        log.info("テスト年 %d: 学習 %d〜%d年 (%d行), 早期終了 %d年, 木の数 %d",
                 y, min(train_years), max(train_years), len(tr), y - 1, model.best_iteration)
        preds.append(te)
        if y == years[-1]:
            imp = pd.Series(model.feature_importance("gain"), index=features)
            te.attrs["importance"] = imp.sort_values(ascending=False)
    if not preds:
        raise SystemExit("ウォークフォワードには少なくとも連続した3年分のデータが必要です。")
    out = pd.concat(preds, ignore_index=True)
    out.attrs["importance"] = preds[-1].attrs.get("importance")
    out["p_market"] = market_prob(out)
    out["ev"] = out["p_model"] * out["win_odds"]
    return out


# ---------------- 確率の質 ----------------
def probability_metrics(pred: pd.DataFrame) -> pd.DataFrame:
    # 市場確率と同じ行で比べる（オッズが欠けているレースは除く）
    ok = pred.groupby("race_id")["win_odds"].transform(lambda s: s.notna().all())
    d = pred[ok & pred["p_market"].notna()]
    rows = []
    for name, col in [("モデル", "p_model"), ("市場（オッズ逆算）", "p_market")]:
        for label, part in [("全期間", d)] + [(str(y), g) for y, g in d.groupby("year")]:
            p = part[col].clip(1e-6, 1 - 1e-6)
            winners = part[part["win"] == 1]
            rows.append({
                "確率": name, "期間": label, "行数": len(part),
                "logloss": log_loss(part["win"], p, labels=[0, 1]),
                "AUC": roc_auc_score(part["win"], p) if part["win"].nunique() > 1 else np.nan,
                "勝ち馬の平均対数尤度": np.log(winners[col].clip(1e-6)).mean(),
            })
    return pd.DataFrame(rows)


# ---------------- 買い方 ----------------
def _pick_favorite(d: pd.DataFrame) -> pd.Series:
    o = d.sort_values(["race_id", "popularity", "win_odds", "horse_no"])
    first = o[o["win_odds"].notna()].groupby("race_id").head(1).index
    return d.index.isin(first)


def _pick_model_top(d: pd.DataFrame) -> pd.Series:
    o = d.sort_values(["race_id", "p_model", "horse_no"], ascending=[True, False, True])
    first = o[o["win_odds"].notna()].groupby("race_id").head(1).index
    return d.index.isin(first)


def strategies(pred: pd.DataFrame) -> dict[str, np.ndarray]:
    has_odds = pred["win_odds"].notna().to_numpy()
    s = {
        "1番人気": _pick_favorite(pred),
        "全頭買い": has_odds,
        "モデル本命1頭": _pick_model_top(pred),
    }
    for t in EV_THRESHOLDS:
        s[f"期待値{t:.1f}以上"] = (pred["ev"] >= t).to_numpy() & has_odds
    return s


def _bootstrap_ci(stake_r: np.ndarray, pay_r: np.ndarray, n_boot: int, rng) -> tuple[float, float]:
    n = len(stake_r)
    if n == 0 or stake_r.sum() == 0:
        return np.nan, np.nan
    vals = []
    for start in range(0, n_boot, 200):
        b = min(200, n_boot - start)
        idx = rng.integers(0, n, (b, n))
        st = stake_r[idx].sum(1)
        py = pay_r[idx].sum(1)
        vals.append(np.where(st > 0, py / np.maximum(st, 1), np.nan))
    v = np.concatenate(vals)
    return float(np.nanpercentile(v, 2.5)), float(np.nanpercentile(v, 97.5))


def evaluate_bets(pred: pd.DataFrame, n_boot: int = 2000, seed: int = 0):
    pred = pred.sort_values(["race_date", "race_id", "horse_no"]).reset_index(drop=True)
    payout_if_bet = np.where(pred["win"] == 1, pred["win_odds"].fillna(0) * STAKE, 0.0)
    # 時系列順のレース番号（ドローダウン計算用）
    order = pred.drop_duplicates("race_id")[["race_id"]].reset_index(drop=True)
    race_pos = pd.Series(np.arange(len(order)), index=order["race_id"]).loc[pred["race_id"]].to_numpy()
    rng = np.random.default_rng(seed)

    summary, yearly = [], []
    for name, mask in strategies(pred).items():
        mask = np.asarray(mask, bool)
        stake = mask * STAKE
        pay = mask * payout_if_bet
        n_bets = int(mask.sum())
        total_pay = float(pay.sum())
        # レースごとに集計 → 時系列の累積収支 → 最大ドローダウン
        stake_r = np.bincount(race_pos, weights=stake, minlength=len(order))
        pay_r = np.bincount(race_pos, weights=pay, minlength=len(order))
        cum = np.cumsum(pay_r - stake_r)
        peak = np.maximum.accumulate(np.concatenate([[0.0], cum]))[1:]
        max_dd = float((peak - cum).max()) if len(cum) else 0.0
        lo, hi = _bootstrap_ci(stake_r, pay_r, n_boot, rng)
        summary.append({
            "買い方": name,
            "購入数": n_bets,
            "的中数": int((mask & (pred["win"] == 1).to_numpy()).sum()),
            "的中率": (mask & (pred["win"] == 1).to_numpy()).sum() / n_bets if n_bets else np.nan,
            "回収率": total_pay / (n_bets * STAKE) if n_bets else np.nan,
            "回収率95%下限": lo,
            "回収率95%上限": hi,
            "収支(円)": total_pay - n_bets * STAKE,
            "最大ドローダウン(円)": max_dd,
        })
        for y, g in pred.assign(_m=mask, _p=pay).groupby("year"):
            nb = int(g["_m"].sum())
            yearly.append({"買い方": name, "年": y, "購入数": nb,
                           "回収率": g["_p"].sum() / (nb * STAKE) if nb else np.nan})
    yearly_df = pd.DataFrame(yearly).pivot(index="買い方", columns="年", values="回収率")
    yearly_df = yearly_df.reindex([s["買い方"] for s in summary])
    return pd.DataFrame(summary), yearly_df


# ---------------- まとめ ----------------
def _fmt(df: pd.DataFrame) -> str:
    d = df.copy()
    for c in d.columns:
        if c in ("的中率", "回収率", "回収率95%下限", "回収率95%上限") or isinstance(c, (int, np.integer)):
            d[c] = d[c].map(lambda v: "" if pd.isna(v) else f"{v:.1%}")
        elif c in ("収支(円)", "最大ドローダウン(円)"):
            d[c] = d[c].map(lambda v: f"{v:,.0f}")
        elif c in ("logloss", "AUC", "勝ち馬の平均対数尤度"):
            d[c] = d[c].map(lambda v: f"{v:.4f}")
    return d.to_string(index=not isinstance(df.index, pd.RangeIndex))


def run_backtest(races_csv: Path | str, out_dir: Path | str = "data/output", n_boot: int = 2000) -> str:
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    raw = load_races(races_csv)
    log.info("読み込み: %d 行, %d レース", len(raw), raw["race_id"].nunique())
    df, features = build_features(raw)
    log.info("特徴量 %d 個", len(features))
    pred = walk_forward(df, features)

    pm = probability_metrics(pred)
    summary, yearly = evaluate_bets(pred, n_boot=n_boot)

    keep = ["race_id", "race_date", "course", "horse_id", "horse_no", "finish_pos",
            "win_odds", "popularity", "p_model", "p_market", "ev"]
    pred[keep].to_csv(out_dir / "predictions.csv", index=False)
    pm.to_csv(out_dir / "probability_metrics.csv", index=False)
    summary.to_csv(out_dir / "betting_summary.csv", index=False)
    yearly.to_csv(out_dir / "betting_by_year.csv")

    test_years = sorted(pred["year"].unique())
    parts = [
        f"入力: {races_csv}",
        f"テスト年: {', '.join(map(str, test_years))}（各年 Y: 〜Y-2年で学習、Y-1年で早期終了、Y年を予測）",
        f"テスト対象: {pred['race_id'].nunique()} レース / {len(pred)} 頭",
        "",
        "■ 確率の質（logloss・AUC。どちらも市場と比べる。logloss は小さいほど、AUC は大きいほど良い）",
        _fmt(pm),
        "",
        "■ 単勝100円ずつ買った場合（全テスト年）",
        _fmt(summary),
        "",
        "■ 年別の回収率",
        _fmt(yearly),
    ]
    imp = pred.attrs.get("importance")
    if imp is not None:
        parts += ["", "■ 特徴量の重要度（最後のテスト年のモデル、gain 上位15）",
                  "\n".join(f"  {k:<22} {v:,.0f}" for k, v in imp.head(15).items())]
    parts += ["", CAVEATS]
    report = "\n".join(parts)
    (out_dir / "report.txt").write_text(report, encoding="utf-8")
    return report
