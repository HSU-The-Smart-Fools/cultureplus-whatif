"""Decision-support layer: simulator numbers + rule checks + retrieved evidence -> explanation (ref. ⑥ modular DSS).

Separation of roles (one AI model never decides everything):
  engine.Engine        quantitative prediction (validated)        -> numbers
  engine.check_plan    operating-constraint rules                 -> PASS/WARN items
  engine.best_windows  window search over the same model          -> alternatives
  retrieval.Retriever  similar programs / concurrent events (RAG) -> evidence text
  advisor              writes the explanation ONLY from the above "facts"

LLM backends (no paid API, per project rule):
  - "template" (default): deterministic Korean report, always available.
  - "local": any OpenAI-compatible local server (Ollama / LM Studio / llama.cpp), e.g.
        set WHATIF_LLM_URL=http://localhost:11434/v1/chat/completions
        set WHATIF_LLM_MODEL=exaone3.5:7.8b      (LG AI Research EXAONE 3.5; check its non-commercial license)
    The LLM output passes a NUMBER GUARD: every number it writes must exist in the facts; otherwise the
    template report is returned and the violation is recorded.
"""
from __future__ import annotations

import json
import os
import re
import urllib.request

SYSTEM_PROMPT = """너는 문화시설 프로그램 기획 의사결정을 돕는 분석가다.
규칙:
1. 아래 FACTS JSON에 있는 숫자만 쓴다. 새 숫자를 계산·추정·반올림해 만들지 않는다.
2. 예측은 인과효과가 아니라 과거 패턴 기반 예측이라고 밝힌다.
3. 경고(warnings)와 신뢰도(confidence)가 있으면 반드시 언급한다.
4. summary의 관람객 수와 증감은 시설 전체 기준이라고 명시한다. target_audience가 null이면 목표층을 제시하지 않는다. 방문층(연령·성별) 수치는 '참고'로만 표현한다.
5. 구성: ① 한 줄 결론 ② 예상 효과와 범위 ③ 운영 조건 점검 ④ 대안 기간 ⑤ 유사 사례 ⑥ 주의사항. 8~14문장."""

NUM = re.compile(r"(?<![\w.])[-+]?\d[\d,]*(?:\.\d+)?")


def _numbers(obj) -> set[str]:
    """All numbers that appear in the facts, in the formats a writer may legitimately use."""
    out: set[str] = set()

    def add(x: float):
        for v in {x, round(x), round(x, 1), abs(x), round(abs(x)), round(abs(x), 1)}:
            v = float(v)
            out.add(f"{v:g}")
            if v == int(v):
                out.add(str(int(v)))

    def walk(o):
        if isinstance(o, dict):
            for v in o.values():
                walk(v)
        elif isinstance(o, (list, tuple)):
            for v in o:
                walk(v)
        elif isinstance(o, bool):
            return
        elif isinstance(o, (int, float)):
            add(float(o))
        elif isinstance(o, str):
            for m in NUM.findall(o):
                add(float(m.replace(",", "")))
    walk(obj)
    return out


def guard(text: str, facts: dict) -> list[str]:
    """Numbers in `text` that do not exist in `facts` (list markers 1-9 and 만/천 units allowed)."""
    allowed = _numbers(facts)
    bad = []
    for m in NUM.findall(text):
        v = float(m.replace(",", ""))
        key = f"{abs(v):g}"
        if key in allowed or (v == int(v) and 1 <= abs(v) <= 9):
            continue
        # "1.9만 명" style: allow if value*10,000 rounds to a fact (within 1%)
        if any(abs(float(a) - abs(v) * 1e4) <= 0.01 * abs(v) * 1e4 for a in allowed if a.replace(".", "").isdigit()):
            continue
        bad.append(m)
    return bad


# ------------------------------------------------------------------ facts
CHECK_ITEMS = {   # v5 기획 점검 체크리스트 — 34번 트랙 C 코드북의 변별 테마(동반·공간·매체·체험 등)와 대응
    "동반·가족": r"아이|가족|아들|딸|친구|혼자|같이|함께|동반",
    "공간·편의": r"주차|휴식|의자|좌석|화장실|카페|편의|쉴|공간",
    "접근성": r"멀|거리|교통|지하철|버스|가까|이동|오기 힘",
    "가격": r"비용|가격|유료|무료|요금|입장료|비싸|돈",
    "설명·안내": r"설명|안내|해설|정보|이해|어렵|도슨트|라벨",
    "체험 요소": r"체험|참여|만들|인터랙|직접|해 보|만져",
    "혼잡": r"붐비|혼잡|사람이 많|줄 서|북적|대기",
    "매체": r"영상|미디어|디지털|앱|SNS|인스타|사진|화면",
}


def checklist(plan: dict | None, f: dict, interview: dict | None) -> list[dict]:
    """항목마다 [데이터 근거(출처 라벨)] + [페르소나 의견(연령별, 가설)]. 숫자는 데이터에서만."""
    plan = plan or {}
    desc = f"{plan.get('program_name') or ''} {plan.get('description') or ''}"
    fee = str(plan.get("fee_type") or "")
    iv = (interview or {}).get("summary") or {}
    bp = iv.get("barrier_pct") or {}
    cav = " ".join(str(c) for c in ((interview or {}).get("caveats") or []))
    measured = "[실측 반응 있음]" in cav
    bsrc = ("실측" if "[걸림돌 출처: 실측]" in cav else "실측+설문 기준" if "[걸림돌 출처: 실측+설문 기준]" in cav
            else "설문 기준(표 49, 전국값)" if "[걸림돌 출처: 설문 기준]" in cav else "가상 응답 합산")
    wp = iv.get("when_pct") or {}
    go = 100 - wp.get("가지 않음", 0)
    we = round(100 * sum(v for k, v in wp.items() if k.startswith("주말")) / go) if go > 0 else None
    lg = f.get("lgu") or {}
    top3 = round(sum(d.get("share_pct", 0) for d in (lg.get("top_districts") or [])[:3]), 1) if lg.get("top_districts") else None
    weekly = f.get("weekly") or []
    peak = max(weekly, key=lambda w: w.get("with_program") or 0) if weekly else None
    mean_w = (sum(w.get("with_program") or 0 for w in weekly) / len(weekly)) if weekly else None
    data = {
        "동반·가족": (f"방문자 중 주말 {we}% [LG]" if we is not None else "-") + (" · 기획안 목표층 " + "·".join((plan.get("target") or {}).get("ages") or []) if (plan.get("target") or {}).get("ages") else ""),
        "공간·편의": "휴게·편의 정보가 기획안에 " + ("있음" if re.search(CHECK_ITEMS["공간·편의"], desc) else "없음 → 점검 필요") + " [기획안]",
        "접근성": (f"상위 3개 거주지 비중 {top3}%, 서울 거주 {lg.get('seoul_share_pct')}% [LG]" if top3 is not None else "-")
                + (f" · '거리' 걸림돌 {bp.get('가까운 곳에 시설이 없다(거리)')}% [{bsrc}]" if bp.get("가까운 곳에 시설이 없다(거리)") is not None else ""),
        "가격": (f"요금 {fee or '미기재'} [기획안]") + (f" · '비용' 걸림돌 {bp.get('비용이 많이 든다')}% [{bsrc}]" if bp.get("비용이 많이 든다") is not None else ""),
        "설명·안내": (f"'정보 부족' 걸림돌 {bp.get('정보가 부족하다')}% [{bsrc}]" if bp.get("정보가 부족하다") is not None else "-")
                   + " · 해설·안내 계획 " + ("있음" if re.search(r"해설|도슨트|안내|오디오", desc) else "기획안에 없음") + " [기획안]",
        "체험 요소": "체험·참여 요소 " + ("있음" if re.search(CHECK_ITEMS["체험 요소"], desc) else "기획안에 없음") + " [기획안]",
        "혼잡": (f"가장 붐비는 주 {peak.get('start')}~{peak.get('end')} 예상 {peak.get('with_program'):,}명(주 평균의 {peak.get('with_program') / mean_w:.1f}배) [데이터 모델]"
               if peak and mean_w else "-"),
        "매체": "영상·디지털 요소 " + ("있음" if re.search(CHECK_ITEMS["매체"], desc) else "기획안에 없음") + " [기획안]",
    }
    ans = (interview or {}).get("answers") or []
    out = []
    for item, pat in CHECK_ITEMS.items():
        ops = []
        for a in ans:
            if a.get("violations"):
                continue
            txt = f"{a.get('comment') or ''} {a.get('would_change_mind') or ''}"
            if re.search(pat, txt):
                ops.append(f"[{a.get('age')} {a.get('sex')}] {str(a.get('comment') or a.get('would_change_mind'))[:90]}")
        out.append({"item": item, "data": data[item], "persona": ops[:2], "persona_n": len(ops)})
    return out


def build_facts(sim: dict, checks: dict | None = None, windows: dict | None = None, rag: dict | None = None,
                interview: dict | None = None, plan: dict | None = None) -> dict:
    s = sim["summary"]
    f = {
        "facility": sim["facility"]["name"], "program": sim["program"],
        "summary": s, "range_80": sim.get("uncertainty"),
        "target_audience": {**{k: sim["target_audience"][k] for k in ("label", "share_pct", "baseline", "with_program")},
                            "visitor_weighted": sim["target_audience"].get("visitor_weighted")} if sim.get("target_audience") else None,
        "confidence": sim["evidence"]["effect_confidence"],
        "weekly": [{k: w[k] for k in ("week", "start", "end", "baseline", "with_program", "delta_pct")} for w in sim["weekly"]],
        "warnings": sim["warnings"],
    }
    lg = sim.get("lgu_insights")
    if lg:
        f["lgu"] = {"signal_quality": lg["signal_quality"]["level"],
                    "top_districts": lg["catchment"]["top_districts"][:5],
                    "seoul_share_pct": lg["catchment"]["seoul_share_pct"],
                    "weekend_origins": lg["catchment"]["weekend_leisure_origins"][:3],
                    "under_reached": lg["promotion_gaps"]["under_reached"][:3],
                    "strong_areas": lg["promotion_gaps"]["strong_areas"][:3],
                    "target_by_weekpart": lg["audience"]}
    if checks:
        f["checks"] = checks["items"]
    if windows:
        f["alternatives"] = windows
    if interview and interview.get("status") == "COMPLETED":
        sm = interview["summary"]
        f["virtual_interview"] = {
            "panel": interview["panel_source"], "n": interview["n_personas"], "provider": interview["provider"],
            "intent_pct": sm.get("intent_pct"), "interest_mean": sm.get("interest_mean"),
            "barrier_pct": sm.get("barrier_pct"), "when_pct": sm.get("when_pct"), "channel_pct": sm.get("channel_pct"),
            "quotes": sm.get("quotes", [])[:4], "change_mind": sm.get("change_mind", [])[:3],
            "non_visitors": ({"n": interview["non_visitor_panel"]["n"],
                              "barrier_pct": interview["non_visitor_panel"]["summary"].get("barrier_pct"),
                              "channel_pct": interview["non_visitor_panel"]["summary"].get("channel_pct"),
                              "change_mind": interview["non_visitor_panel"]["summary"].get("change_mind", [])[:3]}
                             if interview.get("non_visitor_panel") else None),
            "target_panel": ({"ages": interview["target_panel"]["ages"],
                              "intent_pct": interview["target_panel"]["summary"].get("intent_pct"),
                              "barrier_pct": interview["target_panel"]["summary"].get("barrier_pct"),
                              "quotes": interview["target_panel"]["summary"].get("quotes", [])[:2]}
                             if interview.get("target_panel") else None),
            "caveats": interview["caveats"],
            "visit_probability_mean": sm.get("visit_probability_mean"),
            "measured": any("[실측 반응 있음]" in str(c) for c in interview["caveats"])}
        f["checklist"] = checklist(plan, f, interview)
    if rag:
        f["similar_cases"] = rag
    return f


def template_report(f: dict) -> str:
    s, c = f["summary"], f["confidence"]
    L = [f"## {f['facility']} · {f['program']['name'] or '신규 프로그램'} ({f['program']['period']}, 운영 {f['program']['operating_days']}일)"]
    L.append(f"**결론:** 프로그램 운영 기간의 시설 전체 예상 관람객 {s['with_program_visitors']:,}명으로, 미포함 {s['baseline_visitors']:,}명 대비 "
             f"{s['delta']:+,}명({s['delta_pct']:+.1f}%)입니다. 효과 신뢰도는 {c['level']}입니다(이 시설의 검증된 과거 개막 {c['validated_openings_at_facility']}건).")
    if f.get("range_80"):
        u = f["range_80"]
        L.append(f"- 미포함 관람객 80% 예측구간: {u['baseline_80'][0]:,} ~ {u['baseline_80'][1]:,}명 (실측 포함률 검증 {u['calibration']['empirical_coverage']:.0%})")
        L.append(f"- 포함 시 80% 예측구간: {u['with_program_80'][0]:,} ~ {u['with_program_80'][1]:,}명")
        e = u["effect_error_reference"]
        L.append(f"- 증가율 정확도 참고: 과거 개막 효과 재현 시 평균 오차 {e['opening_effect_MAE_pp']}%p, 증감 방향 일치 {e['direction_hit_pct']}%")
    ta = f["target_audience"]
    if ta and ta["share_pct"] is not None:
        L.append(f"- 목표층({ta['label']}) 참고값: {ta['baseline']:,} → {ta['with_program']:,}명 (Culture+ 구성비 {ta['share_pct']}%, 실제 관람객 구성과 다를 수 있음)")
        vw = ta.get("visitor_weighted")
        if vw:
            L.append(f"  · 관람 성향 보정 시(서울서베이 성·연령별 전시·박물관 관람 횟수 가중): 비중 {vw['share_pct']}% → {vw['baseline']:,} → {vw['with_program']:,}명")
    best = max(f["weekly"], key=lambda w: w["delta_pct"])
    L.append(f"- 효과가 가장 큰 주: {best['week']}주차({best['start']}~{best['end']}) {best['delta_pct']:+.1f}%")
    if f.get("explain"):
        L.append("**왜 이 숫자인가 (요인별 기여, 요인 제거 비교)**")
        L.append("- " + ", ".join(f"{d['driver']} {d['visitors']:+,}명({d['pct_of_baseline']:+.1f}%)" for d in f["explain"]))
    if f.get("sensitivity"):
        L.append(f"- 민감도: 날씨·효과 크기 시나리오 간 차이 최대 {f['sensitivity']['spread_pct']}% → 결과 견고성 {f['sensitivity']['robustness']}")
    if f.get("lgu"):
        g = f["lgu"]
        L.append("**방문객 배후지·홍보 (LG U+ Culture+)**")
        L.append("- 주요 유입 지역: " + ", ".join(f"{d['district']} {d['share_pct']}%" for d in g["top_districts"]) + f" (서울 거주 {g['seoul_share_pct']}%)")
        if g.get("weekend_origins"):
            L.append("- 주말 여가 유입이 두드러진 지역(주말 홍보 후보): " + ", ".join(
                f"{d['district']}(주말 {d['weekend_pct']}% / 주중 {d['weekday_pct']}%)" for d in g["weekend_origins"]))
        if g["under_reached"]:
            L.append("- 같은 유형 시설 대비 덜 오는 지역(거리 미보정, 참고): " + ", ".join(
                f"{d['district']}({d['this_pct']}% vs 평균 {d['same_type_avg_pct']}%)" for d in g["under_reached"]))
        a = g["target_by_weekpart"]
        if a.get("suggestion"):
            L.append(f"- 목표층({a['target']}) 비중 주말 {a['share_pct_by_weekpart'].get('주말')}% / 주중 {a['share_pct_by_weekpart'].get('주중')}% → {a['suggestion']} (참고)")
    if f.get("checks"):
        L.append("**운영 조건 점검**")
        L += [f"- [{i['level']}] {i['message']}" for i in f["checks"]]
    if f.get("alternatives") and f["alternatives"].get("top"):
        A = f["alternatives"]
        L.append(f"**대안 기간(같은 길이, 목표: {A['objective_label']})**")
        for a in A["top"]:
            obj = (f"{A['objective_label']} {a['objective_value']:,}명, " if A.get("objective") != "with_program" and "objective_value" in a else "")
            L.append(f"- {a['start_date']} ~ {a['end_date']}: {obj}총 관람객(포함) {a['with_program_visitors']:,}명 ({a['delta_pct']:+.1f}%) — "
                     f"현재안 대비 {A['objective_label']} {a['vs_current_pct']:+.1f}% [{a['reliability']}]")
    if f.get("similar_cases"):
        sc = f["similar_cases"]
        if sc.get("official"):
            L.append("**공식 관람 데이터가 있는 유사 전시**")
            L += [f"- {x['title']} ({x['facility']}, {x['period']}) 개막 후 28일 변화 "
                  + (f"{x['observed_opening_change_pct']:+.1f}%" if x["observed_opening_change_pct"] is not None else "측정 불가") for x in sc["official"]]
        if sc.get("portal"):
            L.append("**서울시 문화행사 중 유사 사례(참고, 관람객 수 없음)**")
            L += [f"- {x['title']} · {x['place']} · {x['period']} · {x['fee']}" for x in sc["portal"]]
    if f.get("virtual_interview"):
        v = f["virtual_interview"]
        top = lambda d: ", ".join(f"{k} {x}%" for k, x in list((d or {}).items())[:3])
        cav = " ".join(str(c) for c in (v.get("caveats") or []))
        v41 = "[걸림돌 출처: 설문 기준]" in cav or "[걸림돌 출처: 실측" in cav
        lgw = "[방문 시기 출처: LG U+]" in cav
        bsrc_all = ("실측" if "[걸림돌 출처: 실측]" in cav else "실측+설문 기준(패널별, 주의 문구 참고)" if "[걸림돌 출처: 실측+설문 기준]" in cav
                    else "설문 기준: 국민조사 표 49, 전국값·패널 성연령 가중" if "[걸림돌 출처: 설문 기준]" in cav else "가상 응답 합산")
        meas = v.get("measured")
        bsrc = bsrc_all
        if f.get("checklist"):   # v5: 기획 점검 체크리스트를 먼저
            L.append("**기획 점검 체크리스트** (항목별 데이터 근거 → 페르소나 의견은 보조 설명·가설)")
            for c in f["checklist"]:
                L.append(f"- **{c['item']}**: {c['data']}" + (f" / 페르소나(가설): " + " · ".join(c["persona"]) if c["persona"] else ""))
        L.append("**[데이터 수치]**")
        if v.get("visit_probability_mean") is not None:
            L.append(f"- 예상 관람층 방문 가능성 평균 {v['visit_probability_mean']}% [데이터 모델: 서울서베이 실제 응답 + LG 거주지 접근성, AUC 0.76]")
        L.append(f"- 걸림돌: {top(v['barrier_pct'])} [{bsrc}]")
        L.append(f"- 방문 시기: {top(v['when_pct'])} [{'LG U+ 구성' + (' + AI 보정(제한 폭)' if 'AI 보정' in cav else '') if lgw else '가상 응답 합산'}]")
        if v.get("non_visitors"):
            nv = v["non_visitors"]
            L.append(f"- 주변 비관람층 걸림돌: {top(nv['barrier_pct'])} [{bsrc}]")
        L.append("**[실측 반응]**")
        if meas:
            L.append(f"- 방문 의향: {top(v['intent_pct'])} · 관심도 평균 {v['interest_mean']}/5 [실측: 컨셉 테스트, LG 구성으로 가중]")
            if v.get("target_panel"):
                t = v["target_panel"]
                L.append(f"- 목표층({'·'.join(t['ages'])}) 의향: {top(t['intent_pct'])} [실측(표본이 충분할 때) 또는 가상 응답 합산 — caveats 참고]")
        else:
            L.append("- 이 기획안의 컨셉 테스트(실측) 응답이 없어 반응 수치(의향·관심도)는 표시하지 않습니다.")
        L.append("**[AI 가설]** (실제 응답이 아닌 합성 서술 — 확인이 필요한 가설)")
        L += [f"- \"{q}\"" for q in v["quotes"][:3]]
        if v.get("change_mind"):
            L.append("- 이렇게 바뀌면 가겠다(가설): " + " / ".join(v["change_mind"][:3]))
        if v.get("non_visitors") and v["non_visitors"].get("change_mind"):
            L.append("- 비관람층이 와 볼 조건(가설): " + " / ".join(v["non_visitors"]["change_mind"]))
        L.append(f"- 접할 경로(참고: 가상 응답 합산): {top(v['channel_pct'])}")
        L.append("- " + v["caveats"][0])
        if len(v["caveats"]) > 4:
            L.append("- " + v["caveats"][4])
        L.append("- " + v["caveats"][2])
    L.append("**주의:** 과거 패턴 기반 예측이며 인과효과가 아닙니다.")
    L += [f"- {w}" for w in f["warnings"]]
    return "\n".join(L)


def llm_report(f: dict, url: str | None = None, model: str | None = None, timeout: int = 120) -> dict:
    url, model = url or os.getenv("WHATIF_LLM_URL"), model or os.getenv("WHATIF_LLM_MODEL", "exaone3.5:7.8b")
    tmpl = template_report(f)
    # v5.1: WHATIF_LLM_URL now also serves the virtual interview (RunPod). The report stays the deterministic template unless
    # the LLM report is explicitly requested (WHATIF_REPORT_LLM=1), so report.text is unchanged by the interview setting.
    if not url or os.getenv("WHATIF_REPORT_LLM", "0") != "1":
        return {"backend": "template", "text": tmpl, "guard": None}
    body = {"model": model, "temperature": 0.1,
            "messages": [{"role": "system", "content": SYSTEM_PROMPT},
                         {"role": "user", "content": "FACTS:\n" + json.dumps(f, ensure_ascii=False)}]}
    try:
        req = urllib.request.Request(url, json.dumps(body).encode(), {"Content-Type": "application/json"})
        text = json.loads(urllib.request.urlopen(req, timeout=timeout).read())["choices"][0]["message"]["content"]
    except Exception as ex:  # server down -> deterministic report
        return {"backend": "template", "text": tmpl, "guard": {"error": str(ex)[:200]}}
    bad = guard(text, f)
    if bad:
        return {"backend": "template", "text": tmpl, "guard": {"passed": False, "unsupported_numbers": bad[:20]}}
    return {"backend": f"local:{model}", "text": text, "guard": {"passed": True}}
