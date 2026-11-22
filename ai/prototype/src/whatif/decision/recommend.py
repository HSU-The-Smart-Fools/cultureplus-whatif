"""v3: 추천 기획안 — the separate recommendations merged into ONE revised plan, re-simulated.

Rules (only validated levers change the plan; everything else is advice):
  기간 이동   best_windows top-1, only when reliability is '순위 신뢰 가능' or '우세 가능성' (gap >= 10%)
  기간 길이   only with a numeric goal: the shortest extension (+2/+4 weeks) that lifts the goal probability to >= 70%
              (duration what-if validated in exp_duration.py; Tier A only)
  휴관 규칙   user's rule is kept and re-applied to the new dates (it is an operating constraint, not a lever)
  누구·어디·무엇  LG U+ segments / catchment, interview channel (only if stable), interview ideas (guard-passed) -> actions
Numbers in the result come only from the simulator (re-run on the revised plan) and its calibrated intervals.
The report text is a deterministic template (no LLM writes numbers).
"""
from __future__ import annotations

import pandas as pd

import enhance

GOAL_OK = 70


def _closed_for(closed_text: str, start: str, end: str) -> dict:
    import service
    return service.parse_closed(closed_text or "", int(start[:4]), start, end)


def _metrics_a(eng, plan: dict, sim: dict, goal: float | None, use_t: bool) -> dict:
    s = sim["summary"]
    vw = (sim.get("target_audience") or {}).get("visitor_weighted") or {}
    u = enhance.uncertainty_v2(plan["facility"], s["baseline_visitors"], s["with_program_visitors"], plan["start_date"], plan["end_date"])
    m = {"start_date": plan["start_date"], "end_date": plan["end_date"], "operating_days": sim["program"]["operating_days"],
         "visitors": s["with_program_visitors"], "visitors_80": (u or {}).get("with_program_80"),
         "target_visitors": vw.get("with_program"), "daily_avg": int(round(s["with_program_visitors"] / max(sim["program"]["operating_days"], 1), -1))}
    if goal:
        base = vw.get("with_program") if use_t else s["with_program_visitors"]
        gp = enhance.goal_probability(plan["facility"], base, goal, plan["start_date"], plan["end_date"],
                                      "목표층 인원" if use_t else "총 관람객")
        m["goal_probability_pct"] = gp["probability_pct"] if gp else None
    return m


def _gain_txt(bw: dict, pct: float, ref: bool = False) -> str:
    """추천 근거 문장(화면 표시용): 판정 등급·프로그램 포함/미포함·LG 품질 표현 없이 '현재안 대비 얼마'만. 등급은 best_windows.top[].reliability 에 있음."""
    if ref:
        what = "목표층 참고 추정 인원" if bw.get("objective") == "target" else "참고 추정 관람객"
    else:
        what = "목표층 예상 인원" if bw.get("objective") == "target" else "예상 관람객"
    return f"현재안보다 {what} {pct:+.0f}%"


def _barrier_src(iv: dict) -> dict:
    """v5: caveats[4] 고정 표지·패널별 출처 문장에서 걸림돌 출처를 읽는다. 표지가 없으면(v4 이전 형식) 가상 응답으로 본다."""
    cav = iv.get("caveats") or []
    c4 = str(cav[4]) if len(cav) > 4 else ""
    if not c4.startswith("[걸림돌 출처:"):
        return {"visitors": "llm", "non_visitors": "llm"}
    out = {}
    for key, label in (("visitors", "예상 관람층"), ("non_visitors", "비관람층")):
        i = c4.find(label)
        j = c4.find(",", i) if i >= 0 else -1
        seg = (c4[i:j] if j > i else c4[i:i + 60]) if i >= 0 else ""
        out[key] = "measured" if "실측" in seg else "survey" if "설문 기준" in seg else "llm" if "가상 응답" in seg else "survey"
    return out


def _actions(out: dict) -> list[dict]:
    """Who / where / what — LG U+ facts and stable, rule-checked interview findings (qualitative)."""
    acts = []
    segs = out.get("segments") or {}
    seg = segs.get("top") or []
    if seg:
        low = segs.get("sample_quality") == "LOW"
        acts.append({"area": "주요 대상", "action": "가장 많이 올 층 중심으로 기획·홍보: " + ", ".join(
            f"{x['segment']}({x['expected_visitor_share_pct']}%)" for x in seg[:3]), "source": "LG U+ × 서울서베이 관람 성향",
            "reliability": "참고용(이 기간 LG 표본이 작음)" if low else "층 간 순위 검증 0.72"})
    lg = (out.get("simulation") or {}).get("lgu_insights") or out.get("diagnosis") or {}
    cat = lg.get("catchment") or {} if isinstance(lg, dict) else {}
    if cat.get("top_districts"):
        gaps = [g.get("district") for g in ((lg.get("promotion_gaps") or {}).get("under_reached") or [])[:3]]
        acts.append({"area": "홍보 지역", "action": "핵심 배후지 " + ", ".join(d["district"] for d in cat["top_districts"][:3])
                     + (f" 집중, 확장 후보(상대적으로 덜 오는 곳) {', '.join(gaps)}" if gaps else ""),
                     "source": "LG U+ 거주지 분포", "reliability": "높음(상·하반기 안정성 0.99)"})
    aud = (lg.get("audience") or {}) if isinstance(lg, dict) else {}
    if aud.get("suggestion") and ((out.get("parsed_input") or {}).get("goal") or {}).get("target"):
        acts.append({"area": "목표층 요일", "action": aud["suggestion"], "source": "LG U+ 성·연령 × 주중/주말", "reliability": "참고"})
    iv = out.get("interview") or {}
    sm = iv.get("summary") or {}
    ch = sm.get("channel_top") or {}
    if ch.get("stable"):
        acts.append({"area": "홍보 채널", "action": f"{ch['value']} 우선", "source": "가상인터뷰(재표본 지지 " + str(ch["support_pct"]) + "%)",
                     "reliability": "참고(가상 응답)"})
    # v5: 걸림돌 제안은 그 패널의 걸림돌 출처에 맞게 — 설문 기준(표 49 전국값)은 패널(관람층·비관람층) 구분이 없어 '이 패널의 걸림돌'로 제안하지 않음
    bsrc = _barrier_src(iv)
    bt = sm.get("barrier_top") or {}
    if bt.get("stable") and bsrc.get("visitors") in ("measured", "llm"):
        acts.append({"area": "걸림돌 대응", "action": f"예상관람층의 주된 걸림돌 '{bt['value']}' 해소 방안 마련",
                     "source": ("컨셉 테스트 실측(재표본 지지 " if bsrc["visitors"] == "measured" else "가상인터뷰(재표본 지지 ") + str(bt["support_pct"]) + "%)",
                     "reliability": "참고" if bsrc["visitors"] == "measured" else "참고(가상 응답)"})
    nb = ((iv.get("non_visitor_panel") or {}).get("summary") or {}).get("barrier_top") or {}
    if nb.get("stable") and bsrc.get("non_visitors") in ("measured", "llm"):
        acts.append({"area": "신규층 유입", "action": f"비관람층의 주된 걸림돌 '{nb['value']}' — 신규 관람객 유입 조건으로 검토",
                     "source": ("컨셉 테스트 실측 비관람 응답자(재표본 지지 " if bsrc["non_visitors"] == "measured" else "가상인터뷰 비관람층(재표본 지지 ")
                     + str(nb["support_pct"]) + "%)", "reliability": "참고" if bsrc["non_visitors"] == "measured" else "참고(가상 응답)"})
    ideas = [x for x in (sm.get("change_mind") or []) if isinstance(x, str) and len(x) > 5][:3]
    if ideas:
        acts.append({"area": "콘텐츠 보완 아이디어", "action": " / ".join(ideas), "source": "가상인터뷰(규칙 점검 통과 응답)",
                     "reliability": "아이디어 발굴용(관람객 수에는 반영 안 함)"})
    return acts


def recommend_a(out: dict, eng, closed_text: str) -> dict:
    plan, sim = out["plan"], out["simulation"]
    gl = (out.get("parsed_input") or {}).get("goal") or {}
    goal = gl.get("goal_visitors")
    use_t = bool(goal and gl.get("target") and ((sim.get("target_audience") or {}).get("visitor_weighted") or {}).get("with_program"))
    cur = _metrics_a(eng, plan, sim, goal, use_t)
    rec, changes = dict(plan), []

    # 1) 기간 이동
    bw = out.get("best_windows") or {}
    top = (bw.get("top") or [None])[0]
    if top and bw.get("objective") == "delta":
        # effect-size objective: only the direction of program effects is validated -> never moves the plan
        changes.append({"item": "운영 기간", "current": f"{plan['start_date']}~{plan['end_date']}", "recommended": "유지",
                        "why": (f"효과가 가장 클 것으로 보이는 기간 대안({top['start_date']}~{top['end_date']})은 "
                                "효과 크기가 검증되지 않아 반영하지 않음(참고만)"), "source": "시뮬레이터 기간 비교"})
    elif top and top["reliability"] in ("순위 신뢰 가능", "우세 가능성") and top["vs_current_pct"] >= 10 and top["start_date"] != plan["start_date"]:
        cl = _closed_for(closed_text, top["start_date"], top["end_date"])
        rec.update(start_date=top["start_date"], end_date=top["end_date"], days_of_week=cl["days_of_week"], closed_dates=cl["closed_dates"])
        changes.append({"item": "운영 기간", "current": f"{plan['start_date']}~{plan['end_date']}", "recommended": f"{top['start_date']}~{top['end_date']}",
                        "why": _gain_txt(bw, top["vs_current_pct"]), "source": "시뮬레이터 기간 비교"})
    elif top:
        changes.append({"item": "운영 기간", "current": f"{plan['start_date']}~{plan['end_date']}", "recommended": "유지",
                        "why": ("현재안이 가장 좋음" if top["start_date"] == plan["start_date"] or top["vs_current_pct"] < 0.5 else
                                f"가장 나은 기간 대안과 차이가 {top['vs_current_pct']:+.0f}%로 작아 기간을 옮기지 않음"), "source": "시뮬레이터 기간 비교"})
    sim_r = eng.simulate(rec)
    if sim_r.get("status") != "COMPLETED":
        return {"status": "NOT_AVAILABLE", "reason": "추천안 재계산 실패"}

    # 2) 기간 길이 (goal only)
    optional = []
    if goal:
        m = _metrics_a(eng, rec, sim_r, goal, use_t)
        if (m.get("goal_probability_pct") or 0) < GOAL_OK:
            du = enhance.duration_options(eng, rec, sim_r, goal, use_t, changes=(14, 28), max_end=(out.get("planning_window") or {}).get("last_date"), max_days=182)
            ok = [o for o in (du or {}).get("options", []) if (o.get("goal_probability_pct") or 0) >= GOAL_OK]
            if ok:
                o = ok[0]
                cl = _closed_for(closed_text, rec["start_date"], o["end_date"])
                prev_end = rec["end_date"]
                rec.update(end_date=o["end_date"], days_of_week=cl["days_of_week"], closed_dates=cl["closed_dates"])
                sim_r = eng.simulate(rec)
                changes.append({"item": "운영 길이", "current": f"~{prev_end}", "recommended": f"~{o['end_date']} ({o['change_days'] // 7}주 연장)",
                                "why": f"목표 {int(goal):,}명 달성 확률 {m['goal_probability_pct']}% → {o['goal_probability_pct']}%",
                                "source": "시뮬레이터 기간 길이 비교"})
            else:
                changes.append({"item": "운영 길이", "current": "유지", "recommended": "유지(연장으로는 부족)",
                                "why": f"4주 연장해도 목표 달성 확률 70% 미만 — 목표 조정 또는 홍보·콘텐츠 강화 필요", "source": "시뮬레이터 기간 길이 비교"})
    else:
        du = enhance.duration_options(eng, rec, sim_r, None, False, changes=(14,), max_end=(out.get("planning_window") or {}).get("last_date"), max_days=182)
        for o in (du or {}).get("options", []):
            if o["added_days_vs_current_avg"] > 1 and "판단 불가" not in o["reliability"]:
                optional.append(f"선택: 2주 연장 시 {o['change_pct']:+.0f}% — {o['reading']}")
    wc = out.get("weekday_contribution") or {}
    if wc.get("least_loss_weekday"):
        optional.append(f"운영 인력이 부족하면 {wc['least_loss_weekday']}요일 추가 휴관의 손실이 가장 작음(하루 약 {wc['least_loss_per_closure_day']:,}명)")

    new = _metrics_a(eng, rec, sim_r, goal, use_t)
    adopted = [c for c in changes if c["recommended"] not in ("유지", "유지(연장으로는 부족)")]
    diff = lambda a, b: round(100 * (b / a - 1), 1) if a else None
    res = {"status": "COMPLETED", "tier": "A", "adopted_changes": len(adopted),
           "verdict": "현재안 유지 권장(검증 기준을 넘는 개선 없음)" if not adopted else f"{len(adopted)}개 항목 조정 권장",
           "recommended_plan": {"facility": rec["facility"], "start_date": rec["start_date"], "end_date": rec["end_date"],
                                "days_of_week": rec["days_of_week"], "closed_dates": rec["closed_dates"], "operating_days": new["operating_days"]},
           "changes": changes, "optional": optional, "actions": _actions(out),
           "result": {"current": cur, "recommended": new, "visitors_change_pct": diff(cur["visitors"], new["visitors"]),
                      "target_change_pct": diff(cur.get("target_visitors"), new.get("target_visitors")) if cur.get("target_visitors") else None},
           "notes": ["추천안 숫자는 같은 시뮬레이터로 다시 계산한 값이며 80% 범위를 함께 봐야 합니다.",
                     "휴관 규칙은 입력 그대로 새 기간에 적용했습니다.",
                     "콘텐츠·홍보 행동은 관람객 수 계산에 반영하지 않았습니다(효과 크기 검증 불가, 방향만 신뢰)."]}
    return res


def recommend_b(out: dict, tb, closed_text: str) -> dict:
    """Tier B (총람 참고 추정): period move only (duration what-if not validated for Tier B)."""
    ref, plan = out["reference_estimate"], out["plan"]
    ages = (((out.get("parsed_input") or {}).get("goal") or {}).get("target") or {}).get("ages")
    bw = out.get("best_windows") or {}
    top = (bw.get("top") or [None])[0]
    pick = lambda o: {"start_date": o["start"] if "start" in o else None, "visitors": o["period_visitors_reference"], "band80": o["band80"],
                      "operating_days": o["operating_days"],
                      "target_visitors": (o.get("target_reference") or {}).get("visitors_reference")}
    cur = {**pick(ref), "start_date": plan["start_date"], "end_date": plan["end_date"]}
    changes, rec = [], dict(plan)
    need = 20 if "HIGH 아님" in str(bw.get("validation_basis", "")) else 10   # Tier B windows: non-HIGH LG quality validated only for >= 20%
    if top and top["vs_current_pct"] >= need and top["reliability"] in ("순위 신뢰 가능", "우세 가능성") and top["start_date"] != plan["start_date"]:
        cl = _closed_for(closed_text, top["start_date"], top["end_date"])
        rec.update(start_date=top["start_date"], end_date=top["end_date"], days_of_week=cl["days_of_week"], closed_dates=cl["closed_dates"])
        changes.append({"item": "운영 기간", "current": f"{plan['start_date']}~{plan['end_date']}", "recommended": f"{top['start_date']}~{top['end_date']}",
                        "why": _gain_txt(bw, top["vs_current_pct"], ref=True),
                        "source": "참고 추정 기간 비교"})
    elif top:
        changes.append({"item": "운영 기간", "current": f"{plan['start_date']}~{plan['end_date']}", "recommended": "유지",
                        "why": "현재안이 가장 좋음" if top["start_date"] == plan["start_date"] or top["vs_current_pct"] < 0.5 else
                               f"가장 나은 기간 대안과 차이가 {top['vs_current_pct']:+.0f}%로 이동 기준({need}%) 미만이라 기간을 옮기지 않음",
                        "source": "참고 추정 기간 비교"})
    o = tb.estimate(ref["facility"], rec["start_date"], rec["end_date"], rec["days_of_week"], rec["closed_dates"], ages)
    if o.get("status") != "REFERENCE_ESTIMATE":
        return {"status": "NOT_AVAILABLE", "reason": "추천안 재계산 실패"}
    new = {**pick(o), "start_date": rec["start_date"], "end_date": rec["end_date"]}
    adopted = [c for c in changes if c["recommended"] != "유지"]
    return {"status": "COMPLETED", "tier": "B", "adopted_changes": len(adopted),
            "verdict": "현재안 유지 권장(검증 기준을 넘는 개선 없음)" if not adopted else f"{len(adopted)}개 항목 조정 권장",
            "recommended_plan": {"facility": ref["facility"], "start_date": rec["start_date"], "end_date": rec["end_date"],
                                 "days_of_week": rec["days_of_week"], "closed_dates": rec["closed_dates"], "operating_days": new["operating_days"]},
            "changes": changes, "optional": [], "actions": _actions(out),
            "result": {"current": cur, "recommended": new,
                       "visitors_change_pct": round(100 * (new["visitors"] / cur["visitors"] - 1), 1) if cur["visitors"] else None,
                       "target_change_pct": round(100 * (new["target_visitors"] / cur["target_visitors"] - 1), 1)
                       if cur.get("target_visitors") and new.get("target_visitors") else None},
            "notes": ["참고 추정(총람 연간 규모 × 달력 배분)이라 범위가 넓습니다.", "기간 길이 조정은 이 수준에서 검증되지 않아 제안하지 않습니다.",
                      "휴관 규칙은 입력 그대로 새 기간에 적용했습니다."]}


def markdown(r: dict) -> str:
    if not r or r.get("status") != "COMPLETED":
        return ""
    c, n = r["result"]["current"], r["result"]["recommended"]
    if "participants" in c:
        return (f"## 추천 기획안 · 예상 전시 참여자\n- 현재안 {c['start_date']}~{c['end_date']}: {c['participants']:,}명"
                f"\n- 추천안 {n['start_date']}~{n['end_date']}: {n['participants']:,}명")
    fmt80 = lambda m: (f" (80% 범위 {m['visitors_80'][0]:,}~{m['visitors_80'][1]:,}명)" if m.get("visitors_80") else
                       f" (80% 참고구간 {m['band80'][0]:,}~{m['band80'][1]:,}명)" if m.get("band80") else "")
    L = ["## 추천 기획안 (현재안 → 추천안, 다시 계산)", "", f"**판단: {r['verdict']}**", "",
         "| 항목 | 현재안 | 추천안 | 근거 |", "|---|---|---|---|"]
    for x in r["changes"]:
        L.append(f"| {x['item']} | {x['current']} | {x['recommended']} | {x['why']} |")
    L += ["", f"- 현재안: {c['start_date']}~{c['end_date']}, 운영 {c['operating_days']}일, 예상 {c['visitors']:,}명{fmt80(c)}",
          f"- 추천안: {n['start_date']}~{n['end_date']}, 운영 {n['operating_days']}일, 예상 {n['visitors']:,}명{fmt80(n)}"
          + (f" → **{r['result']['visitors_change_pct']:+.1f}%**" if r["result"].get("visitors_change_pct") else "")]
    if c.get("target_visitors") and n.get("target_visitors"):
        L.append(f"- 목표층: {c['target_visitors']:,}명 → {n['target_visitors']:,}명" + (f" ({r['result']['target_change_pct']:+.1f}%)" if r['result'].get('target_change_pct') is not None else ""))
    if c.get("goal_probability_pct") is not None:
        L.append(f"- 목표 달성 확률: {c['goal_probability_pct']}% → {n.get('goal_probability_pct')}%")
    if r.get("optional"):
        L += ["", "**선택 사항**"] + [f"- {x}" for x in r["optional"]]
    if r.get("actions"):
        L += ["", "**함께 할 일 (누구·어디·무엇)**"] + [f"- {a['area']}: {a['action']} — {a['source']}, {a['reliability']}" for a in r["actions"]]
    L += ["", "주의: " + " ".join(r["notes"])]
    return "\n".join(L)
