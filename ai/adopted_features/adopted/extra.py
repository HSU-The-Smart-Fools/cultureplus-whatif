"""최근 실험에서 살린 기능 (E103·E120, 2026-11-27) — 시뮬레이터 예측에 LG U+ 월·요일 패턴(과 작년 실적)을 섞어 계산.

  start_timing      운영 시작 시기 비교: 같은 길이로 시작일을 옮겼을 때 하루 평균 순위 (E103 T1)
  weekday_share     요일별 관람 비중: (모델×LG) 요일 비중과 작년 같은 기간 요일 비중의 평균 (E120 W1)
  recommend_start   추천 시작 시기: start_timing 의 1위 (E120 W3)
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
    "start_timing": {"국립중앙박물관": "28일 기간 하루 평균 순위 일치도 0.70 vs 작년 순서 0.64 (5년 중 3년 우세, 근소)",
                     "예술의전당": "0.67 vs 작년 순서 0.21 (5년 중 4년 우세)"},
    "weekday_share": {"국립중앙박물관": "요일 비중 오차 0.79%p vs 직전 8주 평균 1.13·작년 그대로 1.01",
                      "예술의전당": "0.52%p vs 1.00·0.75"},
    "recommend_start": {"국립중앙박물관": "추천 기간이 그해 실제 최상위(작년 1위 기간을 추천해도 같은 수준)",
                        "예술의전당": "추천 기간이 실제 상위 8% (작년 1위 기간은 상위 22%)"},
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
            "validation": VALIDATION["start_timing"][NAME[key]]}


def weekday_share(key, s, e, days) -> dict:
    b = blended(key, days, s.year)
    ly = facility(key).actual(s - pd.DateOffset(years=1), e - pd.DateOffset(years=1))
    sh = lambda x: x.groupby(x.index.weekday).sum() / x.sum()  # noqa: E731
    sb = sh(b)
    sl = sh(ly).reindex(sb.index) if len(ly) >= 14 else None
    comb = (sb + sl.fillna(sb)) / 2 if sl is not None else sb
    comb = comb / comb.sum()
    per_day = b.groupby(b.index.weekday).mean()
    wk = [int(d) for d in comb.index if d < 5]
    least = min(wk, key=lambda d: per_day[d]) if wk else None
    return {"status": "OK", "rows": [{"weekday": DOW[int(d)], "share_pct": round(float(v) * 100, 1)} for d, v in comb.items()],
            "weekend_share_pct": round(float(comb[[d for d in comb.index if d >= 5]].sum()) * 100, 1),
            "least_busy_weekday": DOW[least] if least is not None else None,
            "basis": "(모델×LG) 요일 비중과 작년 같은 기간 실제 요일 비중의 평균" if sl is not None else "(모델×LG) 요일 비중(작년 기록 없음)",
            "validation": VALIDATION["weekday_share"][NAME[key]],
            "note": "'하루 더 쉰다면' 요일은 별도 검증 기준을 통과하지 못해 참고로만 표시"}


def recommend_start(timing: dict, key) -> dict:
    if not timing.get("top"):
        return {"status": "NOT_AVAILABLE"}
    t = timing["top"][0]
    better = t["vs_current_pct"] > 0
    return {"status": "OK", "recommended": t, "keep_current": not better,
            "message": f"{t['start_date']} 시작이 하루 평균 {t['vs_current_pct']:+.1f}%" if better else "지금 일정이 비교한 시기 중 가장 좋습니다",
            "validation": VALIDATION["recommend_start"][NAME[key]],
            "note": "기간 길이·휴관 규칙은 그대로 두고 시작일만 옮긴 비교입니다. 입력에 자동 적용되지 않습니다." + (" 국립중앙박물관은 작년 가장 붐볐던 시기를 고르는 것과 같은 수준입니다." if key == NMK else "")}


def run(key, s, e, open_filter) -> dict:
    days = open_filter(pd.date_range(s, e))
    tm = start_timing(key, s, e, open_filter)
    return {"start_timing": tm, "weekday_share": weekday_share(key, s, e, days), "recommend_start": recommend_start(tm, key)}
