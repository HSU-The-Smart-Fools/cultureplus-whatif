"""채택안(2026-11-27) 요청 처리 — 예술의전당·세종문화회관·국립중앙박물관.

응답은 기존 v3.2 봉투 모양을 그대로 쓴다(백엔드 계약 유지):
  plan · simulation(선택한 홀 기준: 프로그램 없음 0 → 있음 = 예상 관람객 중앙값, 주별은 운영일 비례 배분) · program_attendance
그리고 채택 기능은 result.adopted(version adopted-2026-11-27)에 담는다:
  forecast(①) · similar_cases(②) · interview_split(③) · schedule_design(④) · audience_fit(⑤)."""
from __future__ import annotations

import pandas as pd

from . import audience, catalog, features, forecast, interview_split, label, optimize, schedule, similar, strategy
from .engine_client import predict_quantiles

EVENT_KIND = {"EXHIBITION": "전시", "PERFORMANCE": "공연", "EDUCATION": "교육", "EXPERIENCE": "교육"}


def _theme(lab: dict, kind: str, title: str, description: str | None, venue: str) -> tuple[str, str]:
    if kind == "전시":
        return features.EXH_THEME.get(lab.get("exh_type"), "단체전·기획전"), ("자동 라벨" if lab.get("exh_type") else "기본값(단체전·기획전)")
    if lab.get("event_type") and lab["event_type"] != "전시/미술":
        return features.THEME.get(lab["event_type"], "공연(장르 미확인)"), "자동 라벨"
    g = similar.classify_genre(f"{title} {description or ''}", "공연", venue)
    return features.GENRE_THEME.get(g, "공연(장르 미확인)"), f"제목 규칙({g})"


def _weekly(start: str, end: str, op: list[str], total: int) -> list[dict]:
    s = pd.Timestamp(start); e = pd.Timestamp(end); weeks = []; i = 1
    while s <= e:
        we = min(s + pd.Timedelta(days=6), e); days = [d for d in op if str(s.date()) <= d <= str(we.date())]
        if days:
            weeks.append({"week": i, "start": days[0], "end": days[-1], "days": len(days)})
        s += pd.Timedelta(days=7); i += 1
    n = sum(w["days"] for w in weeks); units = total // 10
    raw = [units * w["days"] / n for w in weeks] if n else []
    base = [int(x) for x in raw]; rem = units - sum(base)
    for j in sorted(range(len(raw)), key=lambda j: -(raw[j] - base[j]))[:rem]:
        base[j] += 1
    for w, u in zip(weeks, base):
        w.update({"baseline": 0, "with_program": u * 10, "delta_pct": None})
    return weeks


def _interpret(code, period, closed, goal, program_name, description, fee, venue, event_type, goal_visitors,
               parse_period, parse_closed, parse_goal):
    """입력 해석(기간·홀·휴관·목표 → plan). run() 과 interview_context() 가 함께 쓴다(2026-11-29 분리, 동작 동일).
    해석 실패면 (응답 dict, None), 성공이면 (None, 문맥 dict)."""
    per = parse_period(period); fac = {"status": "SUPPORTED", "facility": catalog.KEYS[code], "name": catalog.NAMES[code]}
    parsed = {"facility": fac, "period": per}
    if per["status"] != "OK":
        return {"status": "INVALID_INPUT", "reason": per["reason"], "parsed_input": parsed}, None
    v = catalog.resolve_venue(code, venue, event_type)
    if v is None:
        names = ", ".join(x["venue"] for x in catalog.venues(code))
        return {"status": "INVALID_INPUT", "parsed_input": parsed,
                "reason": f"{catalog.NAMES[code]}은(는) 홀(공간)을 골라야 예측할 수 있습니다. 고를 수 있는 홀: {names}"}, None
    et = (event_type or ("EXHIBITION" if v["kind"] == "전시" else "PERFORMANCE")).upper()
    kind = EVENT_KIND.get(et, v["kind"])
    cl = parse_closed(closed, int(per["start_date"][:4]), per["start_date"], per["end_date"])
    gl = parse_goal(goal); gv = goal_visitors or gl.get("goal_visitors")
    parsed.update({"closed": cl, "goal": gl, "closed_text": closed or "", "venue": v["venue"]})
    s, e = per["start_date"], per["end_date"]
    op = features.operating_days(s, e, cl["days_of_week"], cl["closed_dates"])
    fac_closed = [d for d in op if code == "NMK" and d[5:] == "01-01"]   # 국립중앙박물관 1월 1일 정기 휴관(백엔드 OfficialFacilityMapping 과 같은 규칙)
    op = [d for d in op if d not in fac_closed]
    plan = {"facility": catalog.KEYS[code], "program_name": program_name or "신규 프로그램", "event_type": et, "start_date": s, "end_date": e,
            "days_of_week": cl["days_of_week"], "closed_dates": cl["closed_dates"], "target": gl["target"], "venue": v["venue"]}
    if description:
        plan["description"] = description
    if fee:
        plan["fee_type"] = fee
    if not op:
        return {"status": "INVALID_INPUT", "reason": "운영일이 하루도 없습니다(모든 날이 휴관). 휴관 요일·날짜를 확인하세요.", "parsed_input": parsed, "plan": plan}, None
    return None, {"parsed": parsed, "v": v, "et": et, "kind": kind, "cl": cl, "gl": gl, "gv": gv, "s": s, "e": e, "op": op, "plan": plan,
                  "fac_closed": fac_closed}


def interview_context(code: str, period: str, closed: str, goal: str, program_name: str | None, description: str | None,
                      fee: str | None, venue: str | None, event_type: str | None, goal_visitors: int | None,
                      parse_period, parse_closed, parse_goal) -> dict:
    """인터뷰 전용 입구(2026-11-29): 가상 인터뷰에 필요한 것만 계산한다 — 해석된 plan, 홀, 인지도(라벨).
    TabPFN 예측·운영 조건·유사 사례·관객층은 계산하지 않는다(인터뷰 서버가 예측 작업자를 띄울 필요가 없음)."""
    early, c = _interpret(code, period, closed, goal, program_name, description, fee, venue, event_type, goal_visitors,
                          parse_period, parse_closed, parse_goal)
    if early:
        return early
    sim_kind = "전시" if c["kind"] == "전시" else "공연"
    lab = label.label(program_name or "", f"{catalog.NAMES[code]} {c['v']['venue']}", sim_kind, description)
    rec = int(lab.get("recognition") or 0)
    return {"status": "COMPLETED", "parsed_input": c["parsed"], "plan": c["plan"], "venue": c["v"],
            "recognition": rec, "recognition_text": label.RECOG_TXT[rec]}


def run(code: str, facility_text: str, period: str, closed: str, goal: str, program_name: str | None, description: str | None,
        fee: str | None, venue: str | None, event_type: str | None, time: str | None, goal_visitors: int | None,
        parse_period, parse_closed, parse_goal, genre: str | None = None) -> dict:
    early, c = _interpret(code, period, closed, goal, program_name, description, fee, venue, event_type, goal_visitors,
                          parse_period, parse_closed, parse_goal)
    if early:
        return early
    parsed, v, et, kind, cl, gl, gv, s, e, op, plan, fac_closed = (c[k] for k in ("parsed", "v", "et", "kind", "cl", "gl", "gv", "s", "e", "op", "plan", "fac_closed"))
    notices = []
    if kind != v["kind"]:
        notices.append(f"{v['venue']}의 학습 사례는 {v['kind']} 위주입니다. {kind} 예측은 참고로만 보세요.")
    if v["n_train"] < 15:
        notices.append(f"{v['venue']}은(는) 2025 학습 사례가 {v['n_train']}건뿐이라 예측 신뢰도가 낮습니다.")
    sim_kind = "전시" if kind == "전시" else "공연"   # 과거 사례·라벨은 공연/전시 두 종류(교육·체험은 공연 쪽)
    lab = label.label(program_name or "", f"{catalog.NAMES[code]} {v['venue']}", sim_kind, description)
    if genre in features.GENRES:   # 기획자가 고른 유형이 있으면 그대로 학습 테마로
        theme, theme_src = features.GENRES[genre][0], f"기획자 선택({genre})"
    else:
        theme, theme_src = _theme(lab, sim_kind, program_name or "", description, v["venue"])
    slot, slot_src = features.time_slot(time, "전시" if kind == "전시" else "공연")
    paid = 0 if (fee or "").strip().startswith("무료") else 1
    rec = int(lab.get("recognition") or 0)
    base = features.row(v, theme, slot, s, e, paid, rec, len(op))
    cands = schedule.candidates(s, e, cl["days_of_week"], cl["closed_dates"])
    for c in cands:   # 화면의 기준 예측과 같도록 시설 정기 휴관일(국중박 1/1)을 빼고 셈
        c["operating_days"] = optimize._opdays(code, s, e, [d for d in features.DAYS if d not in c["closed_weekdays"]], cl["closed_dates"])
    ovs = optimize.variants(code, v, theme, slot, s, e, paid, rec, cl["days_of_week"], cl["closed_dates"], "공연" if kind != "전시" else "전시")
    oX = []
    for ov in ovs:
        r_, ov["op"] = optimize.row_of(code, ov["params"], theme, rec, cl["closed_dates"]); oX.append(r_)
    X = [base] + [features.row(v, theme, slot, s, e, paid, rec, c["operating_days"]) for c in cands] + oX
    Q = predict_quantiles(features.nan_to_none(X), forecast.TAUS)
    fc = forecast.summarize(Q[0], len(op), gv)
    oQ = Q[1 + len(cands):]; Q = Q[:1 + len(cands)]
    base_p = {"venue": v, "slot": slot, "s": s, "e": e, "paid": paid, "dow": list(cl["days_of_week"])}
    try:
        cb = optimize.combo_params(base_p, ovs, oQ, Q[0], len(op), gv)
        if cb:
            cx, cop = optimize.row_of(code, cb["params"], theme, rec, cl["closed_dates"])
            cq = predict_quantiles(features.nan_to_none([cx]), forecast.TAUS)[0]
            cs = optimize._summ(cq, cop, gv)
            cb = {**cs, "label": cb["label"], "changes": cb["changes"], "change": " + ".join(cb["changes"]), "n_changes": cb["n_changes"],
                  "change_pct": round((cs["visitors"] / fc["visitors"] - 1) * 100, 1) if fc["visitors"] else None}
        condition_search = optimize.assemble(Q[0], len(op), ovs, oQ, gv, cb)
    except Exception as ex:  # noqa: BLE001
        condition_search = {"status": "ERROR", "reason": f"조건 조정 시뮬레이션을 하지 못했습니다({type(ex).__name__})."}
    try:   # 운영 일정 최적화: 개막 시기·기간 후보를 같은 모델로 시뮬레이션해 상위 3개 안
        schedule_plans = optimize.schedule_plans(code, v, theme, slot, s, e, paid, rec, cl["days_of_week"], cl["closed_dates"],
                                                 "전시" if kind == "전시" else "공연", (gl["target"] or {}).get("ages") or [],
                                                 lambda X_: predict_quantiles(X_, forecast.TAUS))
    except Exception as ex:  # noqa: BLE001
        schedule_plans = {"status": "ERROR", "reason": f"운영 일정 최적화를 하지 못했습니다({type(ex).__name__})."}
    total = fc["visitors"]
    months = features.months(s, e)
    sim = {"status": "COMPLETED", "facility": {"id": catalog.KEYS[code], "name": catalog.NAMES[code], "venue": v["venue"]},
           "program": {"name": plan["program_name"], "event_type": et, "period": f"{s} ~ {e}", "operating_days": len(op),
                       "excluded_facility_closed_days": len(fac_closed), "excluded_user_closed_days": (pd.Timestamp(e) - pd.Timestamp(s)).days + 1 - len(op) - len(fac_closed)},
           "summary": {"baseline_visitors": 0, "with_program_visitors": total, "delta": total, "delta_pct": None},
           "weekly": _weekly(s, e, op, total),
           "scope": "선택한 홀·기간의 프로그램 관람객(시설 전체 방문량 아님). 주별 값은 운영일 비례 배분한 참고값입니다."}
    try:
        sc = similar.find(code, sim_kind, program_name or "", s, e, description, v["venue"], len(op) if sim_kind == "공연" else None)
    except Exception as ex:  # noqa: BLE001
        sc = {"status": "ERROR", "reason": f"과거 사례를 찾지 못했습니다({type(ex).__name__})."}
    plan_brief = {"title": plan["program_name"], "kind": sim_kind, "theme": genre if genre in features.GENRES else theme,   # 학습 분류명(예: 클래식·국악)을 주면 AI 가 '결합'으로 오해 "venue": f"{catalog.NAMES[code]} {v['venue']}", "period": f"{s} ~ {e}",
                  "operating_days": len(op), "fee": "유료" if paid else "무료", "description": (description or "")[:300]}
    if sc.get("status") == "OK":
        try:
            ex_ = similar.explain(sc["cases"], plan_brief)
            if ex_:
                for i, c in enumerate(sc["cases"]):
                    c.update({k: v_ for k, v_ in (ex_["items"].get(str(i)) or {}).items() if v_})
                sc["explain_method"] = f"Gemini({ex_['model']}) — 기록된 사실만 근거"
                if ex_.get("advice"):
                    sc["advice"] = ex_["advice"]
        except Exception:  # noqa: BLE001
            pass
    af = audience.fit(v["lg_facility_id"], months, gl["target"])
    try:
        af["strategy"] = strategy.build(af, plan_brief, sim_kind, theme, (gl["target"] or {}).get("ages") or [])
    except Exception as ex:  # noqa: BLE001
        af["strategy"] = {"status": "ERROR", "reason": type(ex).__name__}
    adopted = {
        "version": catalog.VERSION,
        "facility": {"code": code, "name": catalog.NAMES[code], "venue": v["venue"], "kind": v["kind"], "n_train": v["n_train"]},
        "inputs": {"theme": theme, "theme_source": theme_src, "time_slot": slot, "time_source": slot_src, "paid": bool(paid),
                   "recognition": rec, "recognition_text": label.RECOG_TXT[rec], "recognition_source": lab["source"],
                   "period_days": (pd.Timestamp(e) - pd.Timestamp(s)).days + 1, "operating_days": len(op)},
        "forecast": fc,
        "condition_search": condition_search,
        "schedule_plans": schedule_plans,
        "similar_cases": sc,
        "schedule_design": schedule.design(cands, [forecast.at(q, 0.5) for q in Q[1:]] if cands else [], v["lg_facility_id"], months, slot),
        "audience_fit": af,
        "interview_split": {"status": "NOT_REQUESTED"},
        "model": {"name": catalog.meta()["model"], "validation": catalog.meta()["validation"], "license": catalog.meta()["license"],
                  "scope": "2025 학습 → 2022·2023·2024·2026 실제 프로그램 4,479건으로 검증"},
        "notices": notices,
    }
    out = {"status": "COMPLETED", "parsed_input": parsed, "plan": plan, "simulation": sim,
           "program_attendance": {"predicted": total, "range_80": fc["range_80"], "unit": "명", "scope": "선택한 홀·기간"},
           "adopted": adopted, "notices": notices}
    if gv and "goal" in fc:
        out["goal_probability"] = {"goal": int(gv), "what": "총 관람객", "predicted": total, "probability_pct": fc["goal"]["probability_pct"],
                                   "reading": fc["goal"]["reading"], "method": fc["goal"]["method"]}
    return out


def attach_interview(out: dict, iv: dict | None) -> None:
    if isinstance(out.get("adopted"), dict):
        out["adopted"]["interview_split"] = interview_split.split(iv)
