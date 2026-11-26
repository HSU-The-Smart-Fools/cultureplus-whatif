"""최근 실험에서 살린 기능 (E103·E120, 2026-11-27) — 시뮬레이터 예측에 LG U+ 월·요일 패턴(과 작년 실적)을 섞어 계산.

  start_timing      운영 시작 시기 비교: 같은 길이로 시작일을 옮겼을 때 하루 평균 순위 (E103 T1)
  (요일 비중·추천 시작 시기는 실제 프로그램 검증 E123·E126·E128 에서 단순 기준선을 확실히 이기지 못해 삭제)
공통 계산: B(날) = 시설 모델 예측과 LG 2025 '같은 달·요일 하루 평균 방문'(공휴일=일요일)을 각각 평균으로 나눈 상대값의 기하평균 × 예측 평균.
작년 실적은 입력으로만 쓴다(2025 자료만 학습 규칙). 검증 수치는 VALIDATION.
"""
from __future__ import annotations

from functools import lru_cache

import numpy as np
import pandas as pd

from whatif import config as C

from .facmodel import LG_ID, NAME, NMK, facility

DOW = ["월", "화", "수", "목", "금", "토", "일"]
r10 = lambda x: int(round(float(x), -1))  # noqa: E731
VALIDATION = {
    "start_timing": {"국립중앙박물관": "실제 특별전 6건 순위 일치도 0.76 vs 작년 순서 0.51", "예술의전당": "실제 공연 38건 0.49 vs 작년 순서 0.04"},
}


@lru_cache(maxsize=2)
def _lg(key):
    d = pd.read_parquet(C.DATA / "lgu_dow.parquet"); d = d[d.FACL_ID.astype(str) == LG_ID[key]]
    days = pd.Series(pd.date_range("2025-01-01", "2025-12-31")); cnt = days.groupby([days.dt.month, days.dt.weekday]).size()
    ix = d.set_index(["month", "dow"]); return ix.frth / cnt.reindex(ix.index).to_numpy()


def blended(key, days, plan_year) -> pd.Series:
    import holidays
    KR = holidays.KR(years=range(2010, 2030))
    P = facility(key).predict(days, plan_year); lg = _lg(key)
    L = pd.Series([lg.get((x.month, 6 if x.date() in KR else x.weekday()), np.nan) for x in P.index], index=P.index).fillna(lg.mean())
    return np.exp(0.5 * np.log(P.clip(lower=1) / P.mean()) + 0.5 * np.log(L / L.mean())) * P.mean()


def start_timing(key, s, e, open_filter, span_weeks: int = 26, step_days: int = 7, top: int = 3) -> dict:
    """현재 기간과 같은 길이로 시작일을 ±span_weeks 안에서 7일씩 옮겨 비교. 값은 하루 평균(휴관일 수 차이 제거)."""
    n = (e - s).days; rows = []
    for k in range(-span_weeks, span_weeks + 1):
        s2 = s + pd.Timedelta(days=k * step_days); e2 = s2 + pd.Timedelta(days=n)
        days = open_filter(pd.date_range(s2, e2))
        if len(days) < 3:
            continue
        b = blended(key, days, s.year)
        rows.append({"start_date": str(s2.date()), "end_date": str(e2.date()), "per_day": float(b.mean()), "current": k == 0})
    R = pd.DataFrame(rows); cur = R[R.current].iloc[0]
    R["vs_current_pct"] = (R.per_day / cur.per_day - 1) * 100
    best = R[~R.current].sort_values("per_day", ascending=False).head(top)
    return {"status": "OK", "current": {"start_date": cur.start_date, "per_day": r10(cur.per_day)},
            "top": [{"start_date": r.start_date, "end_date": r.end_date, "per_day": r10(r.per_day), "vs_current_pct": round(float(r.vs_current_pct), 1)} for r in best.itertuples()],
            "current_rank": int((R.per_day > cur.per_day).sum()) + 1, "n_candidates": int(len(R)),
            "method": "시설 모델 × LG U+ 월·요일 패턴(반반) 하루 평균, 같은 기간 길이·같은 휴관 규칙", "reading": "순서(어느 시기가 더 나은가) 중심으로 읽고 %는 참고",
            "meaning": "시설의 시기별 방문 환경 비교 — 프로그램을 그 시기로 옮기면 더 성공한다는 근거가 아님",
            "validation": VALIDATION["start_timing"][NAME[key]]}


def run(key, s, e, open_filter) -> dict:
    return {"start_timing": start_timing(key, s, e, open_filter)}
