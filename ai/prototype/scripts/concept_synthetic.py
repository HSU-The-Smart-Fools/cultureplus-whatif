"""파이프라인 시험용 가상 컨셉 테스트 응답 생성 — 모든 행 source=SYNTHETIC (실측이 아님, 결과를 실측처럼 보고 금지).
    python scripts/concept_synthetic.py --fid 16644156 --program "빛과 소리의 정원" [--n 400] [--out 경로]
패널이 실제 방문자보다 20~30대에 치우친 상황을 흉내 내 사후 가중(raking)이 작동하는지 시험한다. 응답 값은 무작위 규칙이며 의미 없음."""
import argparse, sys
from pathlib import Path
import numpy as np
import pandas as pd
ROOT = Path(__file__).resolve().parents[1]; sys.path.insert(0, str(ROOT / "src"))
from whatif import config as C  # noqa: E402
from whatif.concept.schema import AGES, APPEALS, BARRIERS, COMPANION, plan_key  # noqa: E402

ap = argparse.ArgumentParser(); ap.add_argument("--fid", required=True); ap.add_argument("--program", required=True)
ap.add_argument("--n", type=int, default=400); ap.add_argument("--seed", type=int, default=36); ap.add_argument("--out")
a = ap.parse_args()
rng = np.random.default_rng(a.seed)
age_p = np.array([0.06, 0.30, 0.28, 0.16, 0.12, 0.08])                      # 패널 치우침(20~30대 과다)
rows = []
for i in range(a.n):
    age = rng.choice(AGES, p=age_p); sex = rng.choice(["남성", "여성"], p=[0.4, 0.6])
    interest = int(np.clip(round(rng.normal(3.3 - 0.15 * AGES.index(age), 1.0)), 1, 5))
    intent = int(np.clip(interest - rng.integers(0, 2), 1, 5))
    bar = ["특별한 걸림돌 없음"] if rng.random() < 0.25 else list(rng.choice(BARRIERS[:-1], size=rng.integers(1, 3), replace=False))
    app = ["특별히 없음"] if rng.random() < 0.15 else list(rng.choice(APPEALS[:-1], size=rng.integers(1, 4), replace=False))
    sido, sgg = (("서울특별시", rng.choice(["노원구", "도봉구", "강북구", "성북구", "마포구"], p=[0.4, 0.2, 0.15, 0.15, 0.1])) if rng.random() < 0.7
                 else (("경기도", "의정부시") if rng.random() < 0.7 else ("부산광역시", "해운대구")))
    rows.append({"respondent_id": f"S{i:05d}", "plan_id": plan_key(a.fid, a.program), "variant": "base", "interest": interest, "intent": intent,
                 "companion": rng.choice(COMPANION[:-1]) if intent >= 3 else "가지 않음", "appeals": ";".join(app), "barriers": ";".join(bar),
                 "free_text": "", "sex": sex, "age_band": age, "sido": sido, "sigungu": sgg,
                 "past_visits_12m": rng.choice(["0", "1-2", "3-5", "6+"], p=[0.35, 0.35, 0.2, 0.1]), "consent": "Y", "source": "SYNTHETIC",
                 "completed_at": "2026-11-21T00:00:00"})
out = Path(a.out) if a.out else C.RUNTIME / "concept_tests" / f"{plan_key(a.fid, a.program)}.csv"
out.parent.mkdir(parents=True, exist_ok=True)
pd.DataFrame(rows).to_csv(out, index=False, encoding="utf-8")
print(f"SYNTHETIC {len(rows)}행 → {out}")
