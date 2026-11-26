"""예술의전당 공연장 — 서비스 완료 결과(COMPLETED) 만들기.

백엔드 계약(PythonSimulateMapper·PythonSyncCompatibility)이 읽는 모양을 국립중앙박물관 결과와 같게 맞춘다:
plan(시설 키·기간·운영 요일·휴관일·프로그램명 되돌려 주기), simulation(status·facility.id·summary·weekly 7일 창), program_attendance.
숫자는 채택 기능의 예술의전당 공연장 모델(2025 학습 + 직전 해 수준)에서 나온다. 프로그램 효과는 따로 계산하지 않으므로
'프로그램 없을 때'와 '있을 때'가 같다(delta 0). 관람객은 10명 단위 반올림(기존 결과와 같은 규칙).
"""
from __future__ import annotations

import pandas as pd

from .facmodel import NAME, SAC, facility

SAC_KEY = "SAC_예술의전당"
DOWC = ["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"]
r10 = lambda x: int(round(float(x), -1))  # noqa: E731


def run(facility_text: str, period: str, closed: str = "", goal: str = "", program_name=None, description=None, fee=None,
        include_program_attendance: bool = False, venue=None, n_sessions=None, **_):
    import service as S   # whatif/pipeline/service.py (입력 해석은 기존 규칙 그대로)
    per = S.parse_period(period)
    parsed = {"facility": {"status": "SUPPORTED", "facility": SAC_KEY, "name": NAME[SAC]}, "period": per}
    if per["status"] != "OK":
        return {"status": "INVALID_INPUT", "reason": per["reason"], "parsed_input": parsed}
    cl = S.parse_closed(closed, int(per["start_date"][:4]), per["start_date"], per["end_date"])
    gl = S.parse_goal(goal)
    parsed.update({"closed": cl, "goal": gl, "closed_text": closed or ""})
    plan = {"facility": SAC_KEY, "program_name": program_name or "신규 프로그램", "event_type": "PERFORMANCE",
            "start_date": per["start_date"], "end_date": per["end_date"], "days_of_week": cl["days_of_week"],
            "closed_dates": cl["closed_dates"], "target": gl["target"]}
    if description:
        plan["description"] = description
    if fee:
        plan["fee_type"] = fee
    s, e = pd.Timestamp(per["start_date"]), pd.Timestamp(per["end_date"])
    if e < s:
        return {"status": "INVALID_INPUT", "reason": "종료일이 시작일보다 빠릅니다.", "parsed_input": parsed, "plan": plan}
    open_dow = {DOWC.index(d) for d in cl["days_of_week"] if d in DOWC}
    closed_d = set(cl["closed_dates"])
    is_open = lambda d: d.weekday() in open_dow and str(d.date()) not in closed_d and not (d.month == 1 and d.day == 1)  # noqa: E731
    days = pd.DatetimeIndex([d for d in pd.date_range(s, e) if is_open(d)])
    if not len(days):
        return {"status": "INVALID_INPUT", "reason": "운영하는 날이 없습니다(모든 날이 휴관).", "parsed_input": parsed, "plan": plan}
    p = facility(SAC).predict(days, s.year)
    weekly, idx, start = [], 0, s
    while start <= e:
        idx += 1
        end = min(start + pd.Timedelta(days=6), e)
        w = p[(p.index >= start) & (p.index <= end)]
        if len(w):
            v = r10(w.sum())
            weekly.append({"week": idx, "days": int(len(w)), "start": str(w.index[0].date()), "end": str(w.index[-1].date()),
                           "baseline": v, "with_program": v, "delta": 0, "delta_pct": 0.0})
        start = start + pd.Timedelta(days=7)
    tot = r10(p.sum())
    sim = {"status": "COMPLETED", "facility": {"id": SAC_KEY, "name": NAME[SAC]},
           "summary": {"baseline_visitors": tot, "with_program_visitors": tot, "delta": 0, "delta_pct": 0.0, "operating_days": int(len(days))},
           "weekly": weekly,
           "scope": "예술의전당 공연장 전체 입장객(전시 건물·인춘아트홀 제외)",
           "notes": ["예술의전당 공연장 모델(2025 학습, 공연 회차 일정 반영)로 계산했습니다. 프로그램 효과는 따로 계산하지 않습니다."]}
    out = {"status": "COMPLETED", "parsed_input": parsed, "plan": plan, "simulation": sim}
    if include_program_attendance:
        from . import features as F
        part, _ = F.participants(SAC, program_name, venue, s, e, n_sessions, float(p.sum()))
        if part.get("status") == "OK":
            out["program_attendance"] = {"predicted": r10(part["point"]), "range80": part["range80"], "basis": part["model"]}
    return out
