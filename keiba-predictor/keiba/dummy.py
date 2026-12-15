"""動作確認用の架空データ（races.csv と同じ列）を作る。実在のレース・馬とは無関係。"""
from __future__ import annotations

from datetime import date, timedelta
from pathlib import Path

import numpy as np
import pandas as pd

from . import JRA_COURSES, RACES_COLUMNS


def make_dummy(
    start_year: int = 2019,
    end_year: int = 2024,
    races_per_day: int = 12,
    courses_per_day: int = 2,
    seed: int = 0,
) -> pd.DataFrame:
    rng = np.random.default_rng(seed)
    n_horses, n_jockeys, n_trainers = 6000, 150, 200
    ability = rng.normal(0, 1, n_horses)
    surf_pref = rng.normal(0, 0.5, n_horses)          # >0 で芝向き
    best_dist = rng.choice([1200, 1400, 1600, 1800, 2000, 2400], n_horses)
    sex = rng.choice(["牡", "牝", "セ"], n_horses, p=[0.5, 0.42, 0.08])
    birth_year = rng.integers(start_year - 5, end_year - 1, n_horses)
    base_bw = rng.normal(470, 25, n_horses).round()
    horse_trainer = rng.integers(0, n_trainers, n_horses)
    jockey_skill = rng.normal(0, 0.35, n_jockeys)
    trainer_skill = rng.normal(0, 0.25, n_trainers)
    jockey_pop = np.exp(jockey_skill * 2); jockey_pop /= jockey_pop.sum()
    last_run = np.full(n_horses, -999)
    course_codes = list(JRA_COURSES)

    rows = []
    d = date(start_year, 1, 5)
    end = date(end_year, 12, 28)
    meet_count: dict[tuple[int, str], int] = {}
    while d <= end:
        if d.weekday() in (5, 6):
            day_no_now = (d - date(start_year, 1, 1)).days
            todays_courses = rng.choice(course_codes, courses_per_day, replace=False)
            used_today = set()
            for cc in todays_courses:
                k_ = meet_count.get((d.year, cc), 0)
                meet_count[(d.year, cc)] = k_ + 1
                kai, nichi = k_ // 12 + 1, k_ % 12 + 1
                for r in range(1, races_per_day + 1):
                    race_id = f"{d.year}{cc}{kai:02d}{nichi:02d}{r:02d}"
                    surface = "芝" if rng.random() < 0.5 else "ダ"
                    distance = int(rng.choice([1000, 1200, 1400, 1600, 1800, 2000, 2200, 2400, 2500]))
                    track = rng.choice(["良", "稍", "重", "不"], p=[0.7, 0.17, 0.09, 0.04])
                    n = int(rng.integers(8, 19))
                    age_ok = (d.year - birth_year >= 2) & (d.year - birth_year <= 8)
                    rest_ok = (day_no_now - last_run) >= 14
                    cand = np.where(age_ok & rest_ok)[0]
                    cand = np.setdiff1d(cand, list(used_today))
                    if len(cand) < n:
                        continue
                    hs = rng.choice(cand, n, replace=False)
                    used_today.update(hs.tolist())
                    last_run[hs] = day_no_now
                    js = rng.choice(n_jockeys, n, replace=False, p=jockey_pop)
                    ages = d.year - birth_year[hs]
                    wc = np.where(sex[hs] == "牝", 54.0, 56.0) + rng.choice([-1, 0, 0, 1], n)
                    bw_diff = rng.choice(np.arange(-12, 14, 2), n)
                    bw = base_bw[hs] + bw_diff + rng.normal(0, 3, n).round()
                    age_eff = -0.15 * np.abs(ages - 4)
                    dist_eff = -np.abs(np.log(distance / best_dist[hs])) * 1.5
                    surf_eff = np.where(surface == "芝", surf_pref[hs], -surf_pref[hs])
                    strength = (ability[hs] + jockey_skill[js] + trainer_skill[horse_trainer[hs]]
                                + age_eff + dist_eff + surf_eff - 0.03 * (wc - 55))
                    # 着順: Plackett-Luce（Gumbelノイズ）
                    perf = strength * 1.3 + rng.gumbel(0, 1, n)
                    order = np.argsort(-perf)
                    finish = np.empty(n, int); finish[order] = np.arange(1, n + 1)
                    # 市場（オッズ）: 真の強さ + 小さなノイズ。穴馬がやや過剰に買われる傾向を入れ、
                    # 全頭買い・1番人気の回収率がどちらも約80%（控除率20%）になるよう調整。
                    mkt = np.exp((strength * 1.3 + rng.normal(0, 0.3, n)) * 0.94)
                    p_mkt = mkt / mkt.sum()
                    odds = np.maximum(1.0, np.round(0.8 / p_mkt, 1))
                    pop = pd.Series(odds).rank(method="first").astype(int).to_numpy()
                    last3f = np.round(35.5 - 0.4 * strength + rng.normal(0, 0.6, n)
                                      + (0.8 if surface == "ダ" else 0), 1)
                    horse_no = rng.permutation(np.arange(1, n + 1))
                    frame = np.ceil(horse_no / max(1, n / 8)).clip(1, 8).astype(int)
                    for k in range(n):
                        scratched = rng.random() < 0.005
                        rows.append({
                            "race_id": race_id, "race_date": d.isoformat(),
                            "course": JRA_COURSES[cc], "surface": surface, "distance": distance,
                            "track_cond": track, "horse_id": f"H{hs[k]:06d}",
                            "jockey_id": f"J{js[k]:04d}", "trainer_id": f"T{horse_trainer[hs[k]]:04d}",
                            "frame_no": frame[k], "horse_no": horse_no[k], "sex": sex[hs[k]],
                            "age": ages[k], "weight_carried": wc[k],
                            "body_weight": None if scratched else bw[k],
                            "body_weight_diff": None if scratched else bw_diff[k],
                            "finish_pos": None if scratched else finish[k],
                            "last3f": None if scratched else last3f[k],
                            "win_odds": None if scratched else odds[k],
                            "popularity": None if scratched else pop[k],
                        })
            # 能力は少しずつ変化する
            ability += rng.normal(0, 0.01, n_horses)
        d += timedelta(days=1)
    return pd.DataFrame(rows, columns=RACES_COLUMNS)


def write_dummy(path: Path | str = "data/dummy/races.csv", **kw) -> Path:
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    make_dummy(**kw).to_csv(path, index=False)
    return path
