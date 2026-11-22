"""컨셉 테스트 가중 집계 = 새 기획안 반응의 '기준값'(출처 라벨: 실측).
세그먼트: 전체 / 연령 / 성별 / 거주지 4구분 / 동반. 칸 유효 표본(Kish) < n_min 이면 수치를 내지 않고 '표본 부족'.
구간: 응답자 재추출 부트스트랩 95%(가중치 고정)."""
from __future__ import annotations

import numpy as np
import pandas as pd

from .raking import kish_n
from .schema import APPEALS, BARRIERS, COMPANION

INTENT3 = {"가겠다": (4, 5), "잘 모르겠다": (3, 3), "안 가겠다": (1, 2)}


def _boot(fn, d: pd.DataFrame, B: int = 300, seed: int = 36):
    rng = np.random.default_rng(seed)
    v = [fn(d.iloc[rng.integers(0, len(d), len(d))]) for _ in range(B)]
    return [round(float(np.percentile(v, 2.5)), 1), round(float(np.percentile(v, 97.5)), 1)]


def summarize(d: pd.DataFrame, B: int = 300) -> dict:
    w = d.w.to_numpy(float)
    wm = lambda x: float(np.average(x, weights=w))  # noqa: E731
    top2 = lambda dd: 100 * float(np.average(dd.intent >= 4, weights=dd.w))  # noqa: E731
    out = {"n": int(len(d)), "eff_n": round(kish_n(w), 1),
           "interest_mean": round(wm(d.interest), 2), "interest_mean_ci95": _boot(lambda dd: float(np.average(dd.interest, weights=dd.w)), d, B),
           "intent_top2_pct": round(top2(d), 1), "intent_top2_ci95": _boot(top2, d, B),
           "intent_pct": {k: round(100 * float(np.average(d.intent.between(*r), weights=w)), 1) for k, r in INTENT3.items()},
           "barriers_selected_pct": {b: round(100 * float(np.average([b in x for x in d.barriers_l], weights=w)), 1) for b in BARRIERS},
           "appeals_selected_pct": {a: round(100 * float(np.average([a in x for x in d.appeals_l], weights=w)), 1) for a in APPEALS},
           "companion_pct": {c: round(100 * float(np.average(d.companion == c, weights=w)), 1) for c in COMPANION}}
    # 복수 선택 → 합 100 분포(응답자마다 고른 보기에 가중 1을 나눠 줌) — barrier_pct 필드 의미(합 100) 유지용
    acc = {b: 0.0 for b in BARRIERS}
    for x, wi in zip(d.barriers_l, w):
        for b in x:
            acc[b] += wi / len(x)
    s = sum(acc.values()) or 1.0
    out["barrier_dist_pct"] = {k: round(100 * v / s, 1) for k, v in sorted(acc.items(), key=lambda t: -t[1]) if v > 0}
    return out


def by_segment(d: pd.DataFrame, n_min: float = 30, B: int = 200) -> dict:
    res = {"전체": summarize(d, B)}
    for col, lab in (("age_band", "연령"), ("sex", "성별"), ("res4", "거주지"), ("companion", "동반")):
        if col not in d:
            continue
        for k, g in d.dropna(subset=[col]).groupby(col):
            key = f"{lab}:{k}"
            res[key] = summarize(g, B) if kish_n(g.w) >= n_min else {"n": int(len(g)), "eff_n": round(kish_n(g.w), 1), "note": f"표본 부족(유효 {n_min:g} 미만) — 수치 미표시"}
    return res


def barrier_top(d: pd.DataFrame, B: int = 200, need: float = 0.8, seed: int = 36) -> dict:
    """실측 걸림돌 1위 — barrier_dist_pct 와 같은 계산(복수 선택 → 합 100), 응답자 재추출 지지율. 형식은 서비스 barrier_top 과 같다."""
    def dist(dd):
        acc = {b: 0.0 for b in BARRIERS}
        for x, wi in zip(dd.barriers_l, dd.w):
            for b in x:
                acc[b] += wi / len(x)
        return {k: v for k, v in acc.items() if v > 0}
    full = dist(d)
    if not full:
        return {}
    rng = np.random.default_rng(seed)
    top = max(full, key=full.get)
    boots = [dist(d.iloc[rng.integers(0, len(d), len(d))]) for _ in range(B)]
    sup = float(np.mean([bool(b) and max(b, key=b.get) == top for b in boots]))
    return {"value": top, "support_pct": round(100 * sup), "stable": sup >= need,
            "candidates": [k for k, _ in sorted(full.items(), key=lambda t: -t[1])[:2]], "n": int(len(d))}
