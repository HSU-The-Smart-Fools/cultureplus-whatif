"""분위수 → 예상 관람객·보정 80% 범위·목표 달성 확률 (E180).

범위: PIT 재보정(E180 B, 제한 채택). 보정 해 PIT 경험 분포의 10%·90% 분위 수준에서 모델 분위수를 읽는다.
목표 달성 확률: 보정 없는 모델 분포 P(관람객 ≥ 목표) (E180 규칙: B 의 Brier 가 2026 에서 나빠짐)."""
from __future__ import annotations

import json
from functools import lru_cache

import numpy as np

from .. import config as C

TAUS = [round(0.01 * k, 2) for k in range(1, 100)]
# E202(2026-12-01): 한 해 빼기 보정으로 다른 해 실제 기록 4,479건(2022·2023·2024·2026)에 맞춰 본 결과.
# 국립중앙박물관 특별전은 이 검증 자료에 없음(학습 2건) → 화면에서 따로 안내.
RANGE_CHECK = {"n": 4479, "years": "2022·2023·2024·2026", "hit_50_pct": 49, "hit_80_pct": 79, "below_80_pct": 11, "above_80_pct": 10}


@lru_cache(maxsize=1)
def calibration() -> dict:
    return json.loads((C.EVIDENCE / "adopted_calibration.json").read_text(encoding="utf-8"))


def _q(qrow) -> np.ndarray:
    return np.maximum.accumulate(np.asarray(qrow, float))


def at(qrow, level: float) -> float:
    return float(np.expm1(np.interp(min(max(level, 0.01), 0.99), TAUS, _q(qrow))))


def r10(v: float) -> int:
    return int(max(0, round(v / 10.0)) * 10)


def summarize(qrow, op_days: int, goal: int | None = None) -> dict:
    pit = calibration()["pit_quantiles_101"]
    lo_l, hi_l = float(pit[10]), float(pit[90])
    med = at(qrow, 0.5)
    out = {"visitors": r10(med), "range_80": [r10(at(qrow, lo_l)), r10(at(qrow, hi_l))],
           "range_80_raw_model": [r10(at(qrow, 0.1)), r10(at(qrow, 0.9))],
           # 2026-12-01 두 겹 범위: 같은 보정표의 25%·75% 수준 = '가능성 높은 범위'(50%). 80% 범위는 그대로.
           "range_50": [r10(at(qrow, float(pit[25]))), r10(at(qrow, float(pit[75])))],
           "range_check": dict(RANGE_CHECK),
           "daily_avg": r10(med / op_days) if op_days else None, "operating_days": op_days,
           "range_method": "보정 80% 범위(E180: 다른 해 실제 기록으로 보정, 2022 같은 해에는 범위를 벗어날 수 있음)"}
    if goal:
        F = float(np.interp(np.log1p(goal), _q(qrow), TAUS, left=0.0, right=1.0))
        p = 1.0 - F
        pct = round(p * 100)
        out["goal"] = {"goal_visitors": int(goal), "probability_pct": int(min(99, max(1, pct))),
                       "bound": "1% 미만" if p < 0.01 else "99% 이상" if p > 0.99 else None,
                       "reading": "달성 가능성 높음" if p >= 0.7 else "반반" if p >= 0.4 else "달성 어려움",
                       "method": "모델 예측 분포에서 목표 이상일 확률(보정 없음, E180)"}
    return out
