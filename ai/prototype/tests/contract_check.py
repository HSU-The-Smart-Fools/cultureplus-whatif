"""응답 값 무결성 검사기 (v5) — API 응답 1건을 받아 '잘못된 값·이상한 값·서로 안 맞는 값' 목록을 돌려준다(빈 목록 = 통과).
백엔드·프론트 계약(contracts/AI_API.md, docs/ai_결과_API_명세_연동가이드.md 6-8, docs/v5_화면_가이드.md)을 값 수준에서 확인한다."""
from __future__ import annotations

import json
import math

AGES = ["20대 미만", "20대", "30대", "40대", "50대", "60대 이상"]
INTENT = ["가겠다", "잘 모르겠다", "안 가겠다"]
OTHER = "기타"          # _clean 이 보기 밖 응답에 붙이는 값(기존 동작)
MARK = {"virtual": "[가상 응답]", "measured": "[실측 반응 있음]", "no_measured": "[실측 응답 없음]",
        "vp_model": "[방문 가능성 출처: 데이터 모델]", "rank": "[주의: 순위 판단 금지]",
        "when_lg": "[방문 시기 출처: LG U+]", "when_llm": "[방문 시기 출처: 가상 응답]",
        "barrier": ("[걸림돌 출처: 설문 기준]", "[걸림돌 출처: 실측]", "[걸림돌 출처: 실측+설문 기준]", "[걸림돌 출처: 가상 응답]")}


def _num(x) -> bool:
    return isinstance(x, (int, float)) and not isinstance(x, bool) and math.isfinite(x)


def _dist(name, d, allowed, problems, need_sum=True, tol=1.2):
    if not isinstance(d, dict):
        problems.append(f"{name}: dict 아님({type(d).__name__})"); return
    bad = [k for k in d if k not in allowed]
    if bad:
        problems.append(f"{name}: 보기 밖 키 {bad}")
    for k, v in d.items():
        if not _num(v) or v < 0 or v > 100:
            problems.append(f"{name}[{k}]: 값 이상 {v!r}")
    if need_sum and d and abs(sum(v for v in d.values() if _num(v)) - 100) > tol:
        problems.append(f"{name}: 합 {sum(v for v in d.values() if _num(v)):.1f} ≠ 100")


def _top(name, top, dist, problems):
    if not dist:
        return
    if not isinstance(top, dict) or not top:
        problems.append(f"{name}: 비어 있음(분포는 있음)"); return
    v = top.get("value")
    if v not in dist:
        problems.append(f"{name}.value '{v}' 가 분포 키에 없음 {list(dist)}")
    elif dist[v] < max(dist.values()) - 0.11:
        problems.append(f"{name}.value '{v}'({dist[v]}) 가 분포 1위({max(dist, key=dist.get)} {max(dist.values())})와 다름")
    if not (isinstance(top.get("support_pct"), int) and 0 <= top["support_pct"] <= 100):
        problems.append(f"{name}.support_pct 이상 {top.get('support_pct')!r}")
    if not isinstance(top.get("stable"), bool):
        problems.append(f"{name}.stable bool 아님")
    if any(c not in dist for c in (top.get("candidates") or [])):
        problems.append(f"{name}.candidates 가 분포 키 밖 {top.get('candidates')}")
    if not (isinstance(top.get("n"), int) and top["n"] > 0):
        problems.append(f"{name}.n 이상 {top.get('n')!r}")


def check_interview(iv: dict, PI) -> list[str]:
    p = []
    if iv.get("status") != "COMPLETED":
        return p if iv.get("status") == "UNAVAILABLE" else [f"interview.status 이상 {iv.get('status')!r}"]
    cav = iv.get("caveats")
    if not (isinstance(cav, list) and len(cav) == 5 and all(isinstance(c, str) and c.strip() for c in cav)):
        p.append(f"caveats: 5개의 비어 있지 않은 문자열이어야 함 ({len(cav) if isinstance(cav, list) else cav!r})"); return p
    if not cav[0].startswith(MARK["virtual"]): p.append("caveats[0] 표지 없음")
    if (MARK["measured"] in cav[0]) == (MARK["no_measured"] in cav[0]): p.append("caveats[0]: 실측 있음/없음 표지가 정확히 하나여야 함")
    if not cav[1].startswith(MARK["vp_model"]): p.append("caveats[1] 표지 없음")
    if not cav[2].startswith(MARK["rank"]): p.append("caveats[2] 표지 없음")
    when_lg = cav[3].startswith(MARK["when_lg"])
    if not (when_lg or cav[3].startswith(MARK["when_llm"])): p.append("caveats[3] 표지 없음")
    if not any(cav[4].startswith(m) for m in MARK["barrier"]): p.append("caveats[4] 표지 없음")
    measured = MARK["measured"] in cav[0]
    if measured and not (cav[4].startswith("[걸림돌 출처: 실측")): p.append("실측 있음인데 걸림돌 출처 표지가 실측 아님")
    if not measured and cav[4].startswith("[걸림돌 출처: 실측"): p.append("실측 없음인데 걸림돌 출처가 실측")
    panels = [("summary", iv.get("summary"), iv.get("answers"))]
    if iv.get("non_visitor_panel"):
        panels.append(("non_visitor_panel", iv["non_visitor_panel"].get("summary"), iv["non_visitor_panel"].get("answers")))
    if iv.get("target_panel"):
        panels.append(("target_panel", iv["target_panel"].get("summary"), iv["target_panel"].get("answers")))
    if iv.get("n_personas") != len(iv.get("answers") or []):
        p.append(f"n_personas {iv.get('n_personas')} ≠ answers {len(iv.get('answers') or [])}")
    for nm, s, ans in panels:
        if not isinstance(s, dict):
            p.append(f"{nm}: summary 없음"); continue
        _dist(f"{nm}.barrier_pct", s.get("barrier_pct"), PI.BARRIERS + [OTHER], p)
        _top(f"{nm}.barrier_top", s.get("barrier_top"), s.get("barrier_pct") or {}, p)
        _dist(f"{nm}.when_pct", s.get("when_pct"), PI.WHEN + [OTHER], p)
        _dist(f"{nm}.intent_pct", s.get("intent_pct"), INTENT + [OTHER], p)
        _dist(f"{nm}.channel_pct", s.get("channel_pct"), PI.CHANNELS + [OTHER], p)
        _top(f"{nm}.channel_top", s.get("channel_top"), s.get("channel_pct") or {}, p)
        im = s.get("interest_mean")
        if im is not None and not (_num(im) and 1 <= im <= 5): p.append(f"{nm}.interest_mean 이상 {im!r}")
        vp = s.get("visit_probability_mean")
        if vp is not None and not (_num(vp) and 0 <= vp <= 100): p.append(f"{nm}.visit_probability_mean 이상 {vp!r}")
        ci = s.get("visit_probability_ci80")
        if ci is not None and not (isinstance(ci, list) and len(ci) == 2 and all(_num(x) for x in ci) and ci[0] <= ci[1] and 0 <= ci[0] and ci[1] <= 100):
            p.append(f"{nm}.visit_probability_ci80 이상 {ci!r}")
        if when_lg:
            w = s.get("when_pct") or {}
            if set(w) != set(PI.WHEN): p.append(f"{nm}.when_pct: LG 기반이면 WHEN 5개 키 {sorted(w)}")
            if vp is not None and abs(w.get("가지 않음", -999) - (100 - vp)) > 1.0:
                p.append(f"{nm}.when_pct['가지 않음'] {w.get('가지 않음')} ≠ 100 − visit_probability_mean {vp}")
        for i, a in enumerate(ans or []):
            tag = f"{nm}.answers[{i}]"
            if a.get("age") not in AGES: p.append(f"{tag}.age {a.get('age')!r}")
            if a.get("sex") not in ("남성", "여성"): p.append(f"{tag}.sex {a.get('sex')!r}")
            v = a.get("visit_probability")
            if v is not None and not (_num(v) and 0 <= v <= 100): p.append(f"{tag}.visit_probability {v!r}")
            it = a.get("interest")
            if it is not None and not (isinstance(it, int) and 1 <= it <= 5): p.append(f"{tag}.interest {it!r}")
            for k, allowed in (("intent", INTENT), ("barrier", PI.BARRIERS), ("when", PI.WHEN), ("channel", PI.CHANNELS)):
                if a.get(k) not in allowed + [OTHER]: p.append(f"{tag}.{k} {a.get(k)!r}")
            if not isinstance(a.get("comment"), (str, type(None))): p.append(f"{tag}.comment 타입")
            if not _num(a.get("weight")) or a["weight"] <= 0: p.append(f"{tag}.weight {a.get('weight')!r}")
    return p


def check_response(resp: dict, PI) -> list[str]:
    p = []
    try:
        json.dumps(resp, allow_nan=False, ensure_ascii=False)
    except ValueError as ex:
        p.append(f"엄격 JSON 아님(NaN/Infinity): {ex}")
    r = resp.get("result") or {}
    if resp.get("ok") is not True:
        return p
    if r.get("interview"):
        p += check_interview(r["interview"], PI)
    for row in ((r.get("decision_card") or {}).get("rows") or []):
        for k in ("question", "answer"):
            if not isinstance(row.get(k), str) or not row[k].strip():
                p.append(f"decision_card.{row.get('question')}.{k} 비어 있음")
    iv = r.get("interview") or {}
    c4 = str((iv.get("caveats") or [""] * 5)[4]) if len(iv.get("caveats") or []) > 4 else ""
    for a in ((r.get("recommended_plan") or {}).get("actions") or []):
        if a.get("area") in ("걸림돌 대응", "신규층 유입"):
            if c4.startswith("[걸림돌 출처: 설문 기준]"):
                p.append(f"recommended_plan: 걸림돌 출처가 설문 기준(전국값)인데 패널 걸림돌 제안이 있음 ({a.get('source')})")
            if "실측" in str(a.get("source")) and "[실측 반응 있음]" not in str((iv.get("caveats") or [""])[0]):
                p.append("recommended_plan: 실측 없음인데 실측 출처 제안")
    txt = (r.get("report") or {}).get("text") or ""
    for bad in ("None", "nan", "NaN", "undefined", "{'", "[]%"):
        if bad in txt:
            p.append(f"report.text 에 '{bad}' 포함")
    for row in ((r.get("decision_card") or {}).get("rows") or []):
        s = json.dumps(row, ensure_ascii=False)
        if "None" in s or "nan" in s.replace("nanum", ""):
            p.append(f"decision_card 행에 None/nan: {row.get('question')}")
    return p
