"""결정 포인트 — 확정 기능의 숫자로 '무엇을 정해야 하고, 선택지별로 어떻게 되며, 무엇을 검토하면 되는지'를 고정 문장으로 만든다.

자동 생성 문장(LLM)을 쓰지 않는다. 문장 틀과 검토 제안은 아래 규칙이 전부이고, 숫자는 모두 확정 기능의 출력 값이다.
각 포인트 = {id, question, decide(정할 것), finding(결론 한 줄), options(선택지별 결과), suggestion(검토 제안), evidence(근거 수치·검증·사례), confidence, caveat}
검토 제안은 '이렇게 하면 늘어난다'는 효과 주장이 아니다(효과는 검증되지 않음) — 숫자가 가리키는 방향에 맞는 점검 항목이다.
"""
from __future__ import annotations

fmt = lambda v: f"{int(round(v)):,}"  # noqa: E731
pct = lambda v: f"{v:+.1f}%"  # noqa: E731


def _dp(id_, q, decide, finding, options=None, suggestion=None, evidence=None, confidence="조건부", caveat=None):
    return {"id": id_, "question": q, "decide": decide, "finding": finding, "options": options or [], "suggestion": suggestion,
            "evidence": evidence or {}, "confidence": confidence, "caveat": caveat}


def scale(ev: dict) -> dict | None:
    if not ev or "total" not in ev:
        return None
    ly = ev.get("last_year_same_period"); d = (ev["total"] / ly - 1) * 100 if ly else None
    if d is None:
        f = f"이 기간 시설 방문량은 약 {fmt(ev['total'])}명(하루 평균 {fmt(ev['per_day'])}명)으로 계산됩니다."; sug = "작년 같은 기간 기록이 없어 비교 기준이 없습니다. 비슷한 과거 사례의 같은 기간 시설 방문량을 함께 보세요."
    else:
        f = f"이 기간 시설 방문량은 약 {fmt(ev['total'])}명으로, 작년 같은 기간 {fmt(ly)}명보다 {pct(d)}입니다."
        sug = ("작년보다 방문 환경이 좋습니다. 안내·안전 인력과 동선을 작년 이상 규모로 계획하는지 점검하세요." if d >= 10 else
               "작년보다 방문 환경이 약합니다. 홍보·연계 프로그램 계획을 함께 점검하세요." if d <= -10 else
               "작년과 비슷한 방문 환경입니다. 작년 운영 규모를 기준선으로 쓰세요.")
    return _dp("scale", "이 기간 시설 방문 환경은 어떤가요?", "운영 규모(인력·예산)의 기준", f, suggestion=sug,
               evidence={"expected_total": ev["total"], "per_day": ev["per_day"], "last_year_same_period": ly, "validation": ev.get("validation")},
               caveat="시설 전체 방문량이며 이 프로그램의 참여 인원이 아닙니다. 갑작스러운 사회적 화제·대형 흥행작은 낮게 계산되는 경향이 있습니다.")


def timing(st: dict) -> dict | None:
    if not st or st.get("status") != "OK":
        return None
    n, r = st["n_candidates"], st["current_rank"]; top = st["top"]; share = r / n
    opts = [{"label": "지금 일정", "start_date": st["current"]["start_date"], "per_day": st["current"]["per_day"], "vs_current_pct": 0.0}] + \
           [{"label": f"다른 시기 {i + 1}", "start_date": t["start_date"], "per_day": t["per_day"], "vs_current_pct": t["vs_current_pct"]} for i, t in enumerate(top)]
    f = f"지금 시작일은 앞뒤 반년 안의 같은 길이 후보 {n}개 중 {r}위(상위 {share * 100:.0f}%)의 시설 방문 환경입니다."
    sug = ("시설 방문 환경으로는 지금 시기가 유리한 편입니다. 일정 변경 근거는 약합니다." if share <= 0.25 else
           "시설 방문 환경이 더 나은 시기가 있습니다. 다른 일정 제약(대관·작품 준비)과 함께 검토할 만합니다." if share > 0.5 else
           "지금 시기는 중간 수준입니다. 다른 조건이 같다면 상위 후보 시기를 참고하세요.")
    return _dp("timing", "언제 여는 것이 시설 방문 환경상 유리한가요?", "일정 확정 또는 시기 조정 검토", f, options=opts, suggestion=sug,
               evidence={"validation": st.get("validation")},
               caveat="시설의 시기별 방문 환경 비교입니다. 프로그램을 그 시기로 옮기면 더 성공한다는 근거는 아닙니다.")


def duration(du: list, ev: dict) -> dict | None:
    opts = [o for o in (du or []) if "change_days" in o]
    if not opts or not ev:
        return None
    meta = next((o for o in du if "validation" in o), {})
    rows = [{"label": "지금", "total": ev["total"], "per_day": ev["per_day"], "change_pct": 0.0}] + \
           [{"label": f"{'+' if o['change_days'] > 0 else '−'}{abs(o['change_days']) // 7}주", "end_date": o["end_date"], "total": o["total"], "per_day": o["per_day"], "change_pct": o["change_pct"]} for o in opts]
    plus = next((o for o in opts if o["change_days"] > 0), None); minus = next((o for o in opts if o["change_days"] < 0), None)
    parts = []
    if plus:
        parts.append(f"2주 늘리면 시설 방문량 합계 {pct(plus['change_pct'])}")
    if minus:
        parts.append(f"2주 줄이면 {pct(minus['change_pct'])}")
    f = ", ".join(parts) + "입니다."
    sug = None
    if plus:
        added_per_day = (plus["total"] - ev["total"]) / 14 if plus["total"] else 0
        sug = ("늘린 2주도 지금과 비슷한 하루 방문 환경입니다. 연장 비용 대비 검토 가치가 있습니다." if added_per_day >= 0.9 * ev["per_day"] else
               "늘린 2주는 지금보다 하루 방문 환경이 약합니다. 연장은 비용 대비 신중히 검토하세요.")
    return _dp("duration", "기간을 늘리거나 줄이면 어떻게 되나요?", "운영 기간(종료일)", f, options=rows, suggestion=sug,
               evidence={"validation": meta.get("validation")}, caveat="시설 방문량 합계 참고입니다. 프로그램을 연장했을 때의 참여 효과는 검증되지 않았습니다.")


def busy(bd: dict) -> dict | None:
    if not bd or bd.get("status") != "OK" or not bd.get("top_days"):
        return None
    days = bd["top_days"]; we = sum(1 for d in days if d["weekday"] in ("토", "일") or d["holiday"])
    lst = ", ".join(f"{d['date'][5:].replace('-', '/')}({d['weekday']})" for d in days[:5])
    f = f"방문량이 많을 날은 {len(days)}일이며, 그중 {we}일이 주말·공휴일입니다. 예: {lst}"
    return _dp("busy", "어느 날 인력을 집중해야 하나요?", "안내·안전 인력 배치, 예약 운영 여부", f,
               options=[{"date": d["date"], "weekday": d["weekday"], "holiday": d["holiday"]} for d in days],
               suggestion="해당 날짜에 안내·안전 인력을 먼저 배치하고, 예약제나 시간 지정 입장이 필요한지 검토하세요.",
               evidence={"validation": bd.get("validation")}, caveat="방문량이 많을 날의 예측이며 실시간 밀집도·안전 위험 예측은 아닙니다.")


def goal(gl: dict) -> dict | None:
    if not gl:
        return None
    if gl.get("status") == "HOLD":
        return _dp("goal", "목표는 현실적인가요?", "목표 인원 설정", "이 시설은 목표 달성 판정을 보류합니다.", suggestion="비슷한 과거 사례의 실적과 작년 같은 기간 시설 방문량을 기준으로 목표를 정하세요.",
                   confidence="보류", caveat=gl.get("reason"))
    if gl.get("status") != "OK":
        return None
    f = f"{gl['goal_basis']} {fmt(gl['goal'])}명을 넘을 가능성은 '{gl['level']}'입니다."
    sug = {"높음": "목표를 넘을 가능성이 높습니다. 목표를 높일 여지가 있는지 검토하세요.",
           "반반": "목표 근처입니다. 개막 후 2~3주 실적으로 중간 점검 기준을 정해 두세요.",
           "낮음": "목표 달성이 어렵습니다. 목표를 낮추거나 시기·기간을 다시 검토하세요."}[gl["level"]]
    return _dp("goal", "목표는 현실적인가요?", "목표 인원 설정", f, suggestion=sug, evidence={"validation": gl.get("validation"), "scope": gl.get("evidence_scope")},
               confidence="제한적", caveat="과거 기록으로 판정한 3단계이며 달성을 보장하지 않습니다.")


def cases(sim: dict) -> dict | None:
    if not sim or sim.get("status") != "OK" or not sim.get("cases"):
        return None
    c = sim["cases"][0]
    f = (f"가장 비슷한 과거 사례는 「{c['title']}」({c['start_date'][:7]}, {c['venue']})로, 실제 {fmt(c['total_visitors'])}명"
         f"({c['unit']} {fmt(c['per_unit'])}명)이 관람했습니다. 비슷한 이유: {', '.join(c['why_similar'])}.")
    sp = sim.get("same_period_cases") or []
    if sp:
        f += f" 작년 같은 시기에는 「{sp[0]['title']}」가 {fmt(sp[0]['total_visitors'])}명을 모았습니다."
    return _dp("cases", "비슷한 과거 프로그램은 어땠나요?", "목표·운영 방식 설정의 참고", f, options=sim["cases"],
               suggestion="사례의 운영 기간·회차·관람객을 목표와 운영 계획의 참고선으로 쓰세요. 사례의 홍보·운영 방식도 확인해 보세요.",
               evidence={"source": c.get("source"), "same_period_cases": sp}, confidence="실제 기록",
               caveat="과거 실제 기록입니다. 이 기획안의 예상 성과가 아닙니다.")


def build(features: dict, start_timing: dict | None, similar: dict | None) -> list:
    pts = [scale(features.get("expected_visitors")), timing(start_timing), duration(features.get("duration_compare"), features.get("expected_visitors")),
           busy(features.get("busy_days")), goal(features.get("goal_level")), cases(similar)]
    return [p for p in pts if p]
