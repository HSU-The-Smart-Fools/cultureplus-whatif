"""확정 기능 묶음 (2026-11-27 감사 기준) — 한 번 호출로 확정 기능·비슷한 과거 사례·결정 포인트를 만든다. 서비스·화면 연결 전 단계.

    from adopted import final
    out = final.build("NMK", "우리가 인디언으로 알던 사람들", "2024-06-18", "2024-10-09", closed_dates=["2024-09-17"])

확정(조건부 활용): 예상 시설 방문량 · 붐비는 날 · 운영 시작 시기(시설 방문 환경) · 운영 기간(시설 합계 참고) · 목표 3단계(예술의전당 제한적, 국중박 보류)
                  · 비슷한 과거 사례(실제 기록) · 결정 포인트
보류(코드는 있으나 출력하지 않음): 프로그램 참여 인원·관람 비율, 운영 중 갱신 — 추가 검증 필요
제거: 요일·주차별·추천 일정·영향 요인·지역 분포·홍보 우선 지역·관람층·시간대
"""
from __future__ import annotations

import pandas as pd

from . import decision_points, extra, features as F, similar
from .facmodel import KIND, NAME

HOLD = [{"feature": "프로그램 참여 인원·관람 비율", "reason": "개별 프로그램 참여 인원은 추가 검증 필요(국중박 실측 오차 100%)"},
        {"feature": "운영 중 갱신", "reason": "감사 범위에서 재검증 전"}]
REMOVED = [{"feature": f, "reason": r} for f, r in [
    ("요일별 관람량", "개막 전 8주 패턴보다 확실히 낫지 않음(E123·E126·E128)"), ("주차별 관람량·가장 붐비는 주", "작년 같은 주를 이기지 못함"),
    ("추천 일정", "작년 1위 시기 대비 차이 불확실, 프로그램 이동 효과 근거 없음"), ("주요 영향 요인", "국중박 효과 크기 오차가 작년 기록보다 큼, 전시 효과 정답 없음"),
    ("지역별 분포·홍보 우선 지역", "LG 그대로 표시, 기대치 모형이 국중박에서 인구 비중보다 못함(E124·E127)"),
    ("예상 관람층 구성·목표층 인원", "실제 연령 정답 없음, LG 20대 과소"), ("LG 시간대 표·시간대별 인원", "연간 평균 비중 대비 개선 없음(E103)")]]


def build(key: str, title: str, start, end, *, venue: str | None = None, n_sessions: int | None = None, description: str | None = None,
          closed_weekdays: list[int] | None = None, closed_dates: list[str] | None = None, goal: int | None = None, llm_genre=None) -> dict:
    s, e = pd.Timestamp(start), pd.Timestamp(end)
    cw = set(closed_weekdays or []); cd = set(pd.to_datetime(closed_dates or []))
    open_filter = lambda idx: pd.DatetimeIndex([d for d in idx if d.weekday() not in cw and d not in cd and not (d.month == 1 and d.day == 1)])  # noqa: E731
    days = open_filter(pd.date_range(s, e))
    out = {"facility": NAME[key], "facility_key": key, "kind": KIND[key], "features": {}, "errors": [], "hold": HOLD, "removed": REMOVED}
    f = out["features"]

    def safe(name, fn):
        try:
            return fn()
        except Exception as ex:  # noqa: BLE001
            out["errors"].append({"feature": name, "error": f"{type(ex).__name__}: {str(ex)[:160]}"}); return None
    r = safe("expected_visitors", lambda: F.expected(key, s, e, days))
    if r:
        f["expected_visitors"], p = r
        f["busy_days"] = safe("busy_days", lambda: F.busy(key, p))
        f["duration_compare"] = safe("duration_compare", lambda: F.duration(key, s, e, float(p.sum()), open_filter))
        f["goal_level"] = safe("goal_level", lambda: F.goal_level(key, float(p.sum()), goal, f["expected_visitors"].get("last_year_same_period")))
    f["start_timing"] = safe("start_timing", lambda: extra.start_timing(key, s, e, open_filter))
    for t in (f.get("start_timing") or {}).get("top", []):   # 사례 연결: 그 후보 시기에 지난해 실제로 열렸던 프로그램
        t["past_programs_then"] = safe("timing_cases", lambda t=t: similar.same_period(key, KIND[key], pd.Timestamp(t["start_date"]), pd.Timestamp(t["end_date"]), venue, years=1, k=2)) or []
    out["similar_cases"] = safe("similar_cases", lambda: similar.find(key, KIND[key], title, s, e, description, venue, n_sessions, llm_genre=llm_genre))
    out["decision_points"] = safe("decision_points", lambda: decision_points.build(f, f.get("start_timing"), out.get("similar_cases"))) or []
    out["status"] = "OK" if not out["errors"] else "PARTIAL"
    return out
