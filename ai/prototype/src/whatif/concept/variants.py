"""변형안(what-if) 테스트: "무료로 바꾸면", "평일 저녁이면" 등.
기준값 = 실측(컨셉 테스트 가중 집계)이 있으면 실측, 없으면 걸림돌만 설문 기준(표 49)·의향 수치는 표시하지 않음.
LLM 은 변경 내용에 따른 조정만, 항목별 제한 폭(기본 의향 ±5%p, 걸림돌 ±5%p) 안에서. 조정 전후를 함께 내고 라벨을 붙인다.
같은 응답자가 변형안을 직접 본 실측(variant 열 = 이름)이 있으면 그 값을 우선(라벨 '실측(변형안)')."""
from __future__ import annotations

import json

LABEL = {"measured": "실측", "measured_variant": "실측(변형안)", "survey": "설문 기준(국민조사 표 49, 전국값)", "ai": "AI 보정(제한 폭)", "hypothesis": "가설(AI 서술)"}


def whatif(llm, plan_txt: str, variant: dict, base: dict, cap_intent: float = 5.0, cap_barrier: float = 5.0, tag: str = "") -> dict:
    """base: {'source': 'measured'|'survey', 'intent_top2_pct': float|None, 'barrier_pct': {보기: %}}"""
    has_intent = base.get("intent_top2_pct") is not None
    user = (f"[기획안]\n{plan_txt}\n[변경안: {variant['name']}] {variant['change']}\n"
            f"[기준값({LABEL[base['source']]})] " + json.dumps({k: base[k] for k in ("intent_top2_pct", "barrier_pct") if base.get(k) is not None}, ensure_ascii=False)
            + f"\n[지시] 이 변경이 기준값을 어떻게 바꿀지 조정 폭만 답하라. 의향(상위 2개 응답 비율) 변화는 -{cap_intent:g}~+{cap_intent:g}%p, "
              f"걸림돌 보기별 변화는 -{cap_barrier:g}~+{cap_barrier:g}%p 정수. 근거가 약하면 0. '특별한 걸림돌 없음'이 늘어나는 것도 정상적인 답이다.\n"
              "JSON: {\"intent_shift_pp\": 정수, \"barrier_shift_pp\": {\"보기\": 정수}, \"why\": \"한두 문장\"}")
    try:
        o = llm.json("너는 문화 기획 분석가다. 반드시 JSON 으로만 답한다.", user, temperature=0.3, tag=f"whatif|{variant['name']}{tag}",
                     mock_fn=lambda: {"intent_shift_pp": 0, "barrier_shift_pp": {}, "why": "(mock)"})
    except Exception as ex:  # noqa: BLE001
        o = {"intent_shift_pp": 0, "barrier_shift_pp": {}, "why": f"(LLM 실패: {str(ex)[:60]})"}
    clip = lambda v, c: max(-c, min(c, float(v or 0)))  # noqa: E731
    out = {"variant": variant["name"], "change": variant["change"], "base_source": LABEL[base["source"]], "why": {"text": str(o.get("why", ""))[:300], "label": LABEL["hypothesis"]}}
    if has_intent:
        s = clip(o.get("intent_shift_pp"), cap_intent)
        out["intent_top2_pct"] = {"before": base["intent_top2_pct"], "after": round(min(100, max(0, base["intent_top2_pct"] + s)), 1), "shift_pp": s,
                                  "before_label": LABEL[base["source"]], "after_label": LABEL["ai"]}
    else:
        out["intent_top2_pct"] = {"note": "실측 응답이 없어 의향 수치는 표시하지 않음"}
    bs = (o.get("barrier_shift_pp") or {}) if isinstance(o.get("barrier_shift_pp"), dict) else {}
    after = {k: max(0.0, v + clip(bs.get(k, 0), cap_barrier)) for k, v in (base.get("barrier_pct") or {}).items()}
    tot = sum(after.values()) or 1.0
    out["barrier_pct"] = {"before": base.get("barrier_pct"), "after": {k: round(100 * v / tot, 1) for k, v in sorted(after.items(), key=lambda t: -t[1])},
                          "before_label": LABEL[base["source"]], "after_label": LABEL["ai"]}
    return out
