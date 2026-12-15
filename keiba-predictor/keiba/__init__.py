"""JRA 単勝予想モデル（個人分析専用）。"""

RACES_COLUMNS = [
    "race_id", "race_date", "course", "surface", "distance", "track_cond",
    "horse_id", "jockey_id", "trainer_id", "frame_no", "horse_no", "sex", "age",
    "weight_carried", "body_weight", "body_weight_diff", "finish_pos", "last3f",
    "win_odds", "popularity",
]

# レースIDの5〜6桁目（場コード）。01〜10 が中央競馬。
JRA_COURSES = {
    "01": "札幌", "02": "函館", "03": "福島", "04": "新潟", "05": "東京",
    "06": "中山", "07": "中京", "08": "京都", "09": "阪神", "10": "小倉",
}
