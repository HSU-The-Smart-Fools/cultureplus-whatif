"""③ 가상 인터뷰 긍정·부정 나누기 — 기존 가상인터뷰(v2-grounded) 응답을 의향으로 묶어 화면에 반씩 보여 준다.

긍정: 의향 '가겠다' 또는 관심 4~5. 부정: 의향 '안 가겠다' 또는 관심 1~2, 그리고 비관람층 패널의 걸림돌.
수치(비율·확률)는 내지 않는다(가상 인터뷰의 수치 예측은 검증 실패: E66·E162)."""
from __future__ import annotations


def _who(a: dict) -> str:
    return " ".join(x for x in (a.get("age"), a.get("sex")) if x)   # 거주지는 내지 않음(백엔드 인터뷰 공개 규칙과 같게)


def _pos(a: dict) -> bool:
    return a.get("intent") == "가겠다" or (isinstance(a.get("interest"), (int, float)) and a["interest"] >= 4)


def _neg(a: dict) -> bool:
    return a.get("intent") == "안 가겠다" or (isinstance(a.get("interest"), (int, float)) and a["interest"] <= 2)


# '무엇이 바뀌면 오겠나' 답을 주제로 묶음(키워드, 한 답이 여러 주제에 들어갈 수 있음)
LEVER_THEMES = [("요금·할인", ("입장료", "무료", "할인", "비용", "가격", "요금", "부담")), ("전시·공연 내용 소개", ("소개", "내용", "대표", "이야기", "설명", "작품", "후기")),
                ("체험·연계 프로그램", ("체험", "프로그램", "굿즈", "이벤트", "해설", "강연")), ("교통·접근성", ("교통", "거리", "가기 편", "가까", "주차", "동선")),
                ("시간·일정", ("시간", "주말", "저녁", "주중", "야간", "평일")), ("함께 갈 사람", ("친구", "가족", "아이", "함께", "같이", "연인"))]


def split(iv: dict | None, k: int = 3) -> dict:
    if not iv or iv.get("status") != "COMPLETED":
        return {"status": (iv or {}).get("status", "NOT_REQUESTED"), "reason": (iv or {}).get("reason")}
    ans = list(iv.get("answers") or []); nv = list(((iv.get("non_visitor_panel") or {}).get("answers")) or [])
    pos = [a for a in ans if _pos(a) and a.get("comment")]
    neg = [a for a in ans if _neg(a) and not _pos(a) and a.get("comment")] + [a for a in nv if a.get("comment")]
    item = lambda a, side: {"who": _who(a), "comment": a.get("comment"),  # noqa: E731
                            "point": (a.get("would_change_mind") if side == "pos" else a.get("barrier")) or None}
    def uniq(xs, key):
        seen, out = set(), []
        for x in xs:
            v = x.get(key)
            if v and v not in seen:
                seen.add(v); out.append(v)
        return out
    # 2026-11-28 화면 개편: 응답자별 카드(아바타·나이·성별)와 설문형 집계. 화면은 interview 블록이 COMPLETED(백엔드 품질 검사 통과)일 때만 쓴다.
    def grp(a):   # 응답자가 고른 의향이 우선, 의향이 없을 때만 관심도
        it = a.get("intent")
        return {"가겠다": "긍정", "안 가겠다": "부정", "잘 모르겠다": "망설임"}.get(it) or ("긍정" if _pos(a) else "부정" if _neg(a) else "망설임")
    none = lambda t: (not t) or any(w in str(t) for w in ("특별히 없음", "특별한 걸림돌 없음", "없음"))  # noqa: E731
    people = [{"who": _who(a), "age": a.get("age"), "sex": a.get("sex"), "group": grp(a), "intent": a.get("intent"), "interest": a.get("interest"),
               "visit_pct": round(float(a["visit_probability"])) if isinstance(a.get("visit_probability"), (int, float)) else None,
               "barrier": None if none(a.get("barrier")) else a.get("barrier"), "channel": a.get("channel"),
               "comment": a.get("comment"), "change": None if none(a.get("would_change_mind")) else a.get("would_change_mind"),
               "basis": (a.get("evidence") or None)} for a in ans if a.get("comment")]
    cnt = lambda key: {k: sum(1 for x in people if x.get(key) == k) for k in dict.fromkeys(x.get(key) for x in people if x.get(key))}  # noqa: E731
    iv_n = len(people)
    stats = {"n": iv_n, "group": {g: sum(1 for x in people if x["group"] == g) for g in ("긍정", "망설임", "부정")},
             "intent": cnt("intent"), "barrier": dict(sorted(cnt("barrier").items(), key=lambda kv: -kv[1])),
             "channel": dict(sorted(cnt("channel").items(), key=lambda kv: -kv[1])),
             "interest_mean": round(sum(x["interest"] for x in people if isinstance(x.get("interest"), (int, float))) / max(1, sum(1 for x in people if isinstance(x.get("interest"), (int, float)))), 2),
             "visit_pct_median": (lambda v: v[len(v) // 2] if v else None)(sorted(x["visit_pct"] for x in people if x["visit_pct"] is not None)),
             "levers": [x["change"] for x in people if x.get("change")][:8]}
    themes = {}
    for x in people:
        t = x.get("change") or ""
        for name, keys in LEVER_THEMES:
            if any(k in t for k in keys):
                themes[name] = themes.get(name, 0) + 1
    stats["lever_themes"] = dict(sorted(themes.items(), key=lambda kv: -kv[1]))
    return {"status": "OK", "people": people, "stats": stats,
            "positive": [item(a, "pos") for a in pos[:k]], "negative": [item(a, "neg") for a in neg[:k]],
            "positive_points": [w for w in uniq(pos, "when") if w != "가지 않음"][:3], "negative_points": uniq(neg, "barrier")[:3],
            "note": "AI가 만든 가상 응답입니다. 긍정·부정을 나눠 보여 줄 뿐, 실제 관람 의향 비율이 아닙니다."}
