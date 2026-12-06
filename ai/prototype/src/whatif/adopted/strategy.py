"""관객층별 홍보 전략 (2026-11-28) — 근거 검색(RAG) + Gemini 문장화.

근거(검색 대상):
  ① LG U+ 시설 방문 구성: 연령대별 '동일 유형 시설 평균 대비' 수준(많음/비슷/적음)과 주말 집중 여부 — 외부 API 에는 단계 표현만 보내고 숫자(LG 원값·지수)는 보내지 않는다.
  ② 2025 국민문화예술활동조사(assets/evidence/survey_facts_2025.json) 연령대별 정보 습득 경로·관람 걸림돌·관람 시간대·동반자·장르 관람 의향(공개 통계).
대상 층: 주요 방문층(지수 상위) · 방문이 적은 층(지수 하위) · 기획자가 입력한 목표층.
Gemini 가 없거나 실패하면 같은 근거로 규칙 문장을 만든다(내용은 같고 문장만 단순)."""
from __future__ import annotations

import hashlib
import json
import os
import re
import urllib.request
from functools import lru_cache

from .. import config as C
from .label import _key, gemini_call

GENRE_COL = {"클래식·국악": "서양 음악", "대중음악": "대중음악·연예", "연극·뮤지컬": "뮤지컬", "무용": "무용", "공연(장르 미확인)": None, "교육·체험": None}
SHORT = {"20대 미만": "10대 이하", "60대 이상": "60대 이상"}


@lru_cache(maxsize=1)
def facts() -> dict:
    p = C.EVIDENCE / "survey_facts_2025.json"
    return json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}


def _top(d: dict | None, k: int = 2, skip=("기타",)) -> list[tuple[str, float]]:
    return sorted([(a, v) for a, v in (d or {}).items() if v is not None and a not in skip], key=lambda kv: -kv[1])[:k]


def _age_facts(age: str, kind: str, theme: str) -> dict:
    S = facts().get("service_ages", {})
    col = "미술 전시회" if kind == "전시" else GENRE_COL.get(theme)
    intent = (S.get("3-13", {}).get(age) or {})
    return {"channels": _top(S.get("3-35", {}).get(age), 3), "barriers": _top(S.get("3-37", {}).get(age), 3),
            "times": _top(S.get("3-82", {}).get(age), 2), "companions": _top(S.get("3-56", {}).get(age), 2) if kind == "전시" else [],
            "intent_genre": (col, intent.get(col)) if col and intent.get(col) is not None else None,
            "intent_all": intent.get("전체")}


def segments(af: dict, target_ages: list[str]) -> list[dict]:
    idx = {a: v for a, v in (af.get("age_index") or {}).items() if v is not None}
    if not idx:
        lv = af.get("age_levels") or {}
        idx = {a: {"평균보다 많음": 1.3, "평균과 비슷": 1.0, "평균보다 적음": 0.7}.get(v, 1.0) for a, v in lv.items()}
    if not idx:
        return []
    # 2026-11-28: 화면이 연령대별로 나눠 보여 주므로 6개 연령대 모두 전략을 만든다
    order = ["20대 미만", "20대", "30대", "40대", "50대", "60대 이상"]
    segs = [{"age": a, "role": "목표 관객" if a in target_ages else "주요 방문층" if idx[a] >= 1.15 else "방문이 적은 층" if idx[a] <= 0.85 else "평균 수준"}
            for a in order if a in idx]
    for s in segs:
        a = s["age"]; v = idx[a]; d = (af.get("age_detail") or {}).get(a); fw = af.get("facility_weekend_pct")
        s["level"] = "비슷한 시설보다 많이 찾음" if v >= 1.15 else "비슷한 시설보다 적게 찾음" if v <= 0.85 else "비슷한 시설과 비슷하게 찾음"
        s["weekend"] = (None if not d or fw is None else "주말 집중" if d["weekend_pct"] >= fw + 5 else "평일 중심" if d["weekend_pct"] <= fw - 5 else "평일·주말 고름")
        s["is_target"] = a in target_ages
        s["level_role"] = "주요 방문층" if v >= 1.15 else "방문이 적은 층" if v <= 0.85 else "평균 수준"
    return segs


SYS = ("너는 공공 문화시설의 홍보 전략 담당자다. 주어진 근거(통신 데이터 기반 시설 방문 구성 단계, 국가 승인 통계 수치)만 써서 연령층별 홍보 전략을 만든다. "
       "근거에 없는 수치·사실·매체 이름을 지어내지 않는다. 채널은 근거의 정보 습득 경로 이름 중에서 고른다. 문장은 '~습니다'체, 각 항목 1~2문장, 과장 금지. "
       "읽는 사람은 공연장·박물관의 문화기획자다. 마케팅·개발 용어(타겟팅, 타겟, 유입, 전환, 도달, 접근성, 세그먼트, 채널 믹스, 인게이지먼트, 니즈, 페르소나, 데이터 기반 등)를 쓰지 말고, "
       "'○○대에게 알리려면', '주말 낮 공연을 앞세워'처럼 기획자가 바로 실행할 수 있는 쉬운 말로 쓴다. JSON 만 출력.")


def _llm(plan: dict, segs: list[dict], timeout: float = 45.0) -> dict | None:
    if os.getenv("WHATIF_STRATEGY_LLM", "1") == "0" or not _key():
        return None
    model = os.getenv("WHATIF_STRATEGY_MODEL") or os.getenv("WHATIF_LABEL_MODEL", "gemini-3.1-flash-lite")
    user = json.dumps({"기획안": plan, "연령층": [{k: s[k] for k in ("age", "role", "level", "weekend", "is_target", "facts")} for s in segs],
                       "출력 형식": {"segments": [{"age": "입력 연령 그대로", "why": "이 층이 많이/적게 오는 이유 추정(근거 수치 인용)", "strategy": "핵심 전략",
                                                 "channels": ["근거의 정보 습득 경로 이름 1~2개"], "timing": "홍보·회차 시점", "message": "홍보 메시지 예시 한 줄"}],
                                  "summary": "전체 홍보 방향 한 문장"}}, ensure_ascii=False)
    f = C.RUNTIME / "strategy_llm_cache"; f.mkdir(parents=True, exist_ok=True)
    f = f / (hashlib.sha256((model + SYS + user).encode()).hexdigest()[:24] + ".json")
    if f.exists():
        try:
            return json.loads(f.read_text(encoding="utf-8"))
        except Exception:  # noqa: BLE001
            pass
    body = {"systemInstruction": {"parts": [{"text": SYS}]}, "contents": [{"role": "user", "parts": [{"text": user}]}],
            "generationConfig": {"temperature": 0.3, "responseMimeType": "application/json"}}
    try:
        r = gemini_call(model, body, timeout)
        txt = r["candidates"][0]["content"]["parts"][0]["text"]
        m = re.search(r"\{.*\}", txt, re.S); o = json.loads(m.group(0) if m else txt)
        o["model"] = model
    except Exception:  # noqa: BLE001
        return None
    try:
        f.write_text(json.dumps(o, ensure_ascii=False), encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass
    return o


PLAIN = [("타겟층", "대상층"), ("타깃층", "대상층"), ("타겟", "대상"), ("타깃", "대상"), ("세그먼트", "관객층"), ("니즈", "바라는 점"), ("인게이지먼트", "참여")]   # 뜻이 그대로 통하는 명사만(나머지는 지시문으로 막음)
def _clean(t, n=160):
    t = re.sub(r"https?://\S+|www\.\S+|[\w.+-]+@[\w-]+\.[\w.]+", "", str(t or "")).strip()
    for a, b in PLAIN:
        t = t.replace(a, b)
    return t[:n]


def _rule(s: dict) -> dict:   # Gemini 를 못 쓸 때의 기본 문장(문화기획자용 쉬운 말)
    f = s["facts"]; ch = [c for c, _ in f["channels"][:2]]; b = f["barriers"][:1]; t = f["times"][:1]
    lr = s.get("level_role") or s.get("role")
    wk = {"주말 집중": " 주로 주말에 옵니다.", "평일 중심": " 평일 방문이 많습니다.", "평일·주말 고름": " 평일과 주말에 고르게 옵니다."}.get(s.get("weekend") or "", "")
    if lr == "방문이 적은 층":
        why = f"이 시설을 비슷한 시설보다 덜 찾는 연령대입니다. 공연·전시를 망설이는 가장 큰 이유는 '{b[0][0]}'({b[0][1]}%)입니다." if b else "이 시설을 비슷한 시설보다 덜 찾는 연령대입니다."
        strat = f"'{b[0][0]}' 부담을 덜어 줄 안내나 혜택을 앞세워 알립니다." if b else "이 연령대가 자주 보는 경로로 따로 알립니다."
    elif lr == "주요 방문층":
        why = "이 시설을 비슷한 시설보다 많이 찾는 연령대입니다." + wk
        strat = "이미 시설을 찾는 연령대이므로 현장 안내물과 다음 관람 안내에 힘을 싣습니다."
    else:
        why = "비슷한 시설과 비슷한 정도로 찾는 연령대입니다." + wk
        strat = "평소 소식을 접하는 경로로 꾸준히 알립니다."
    return {"age": s["age"], "why": why, "strategy": strat, "channels": ch, "timing": f"{t[0][0]} 관람이 가장 많습니다({t[0][1]}%)." if t else "", "message": ""}

def build(af: dict, plan: dict, kind: str, theme: str, target_ages: list[str]) -> dict:
    if not facts() or af.get("status") != "OK":
        return {"status": "NOT_AVAILABLE"}
    segs = segments(af, target_ages)
    for s in segs:
        s["facts"] = _age_facts(s["age"], kind, theme)
    if not segs:
        return {"status": "NOT_AVAILABLE"}
    o = _llm(plan, segs)
    by = {x.get("age"): x for x in (o or {}).get("segments", []) if isinstance(x, dict)}
    valid_ch = set(facts()["tables"]["3-35"]["columns"])
    out = []
    for s in segs:
        g = by.get(s["age"]); base = _rule(s)
        if g:
            chs = [c for c in (g.get("channels") or []) if c in valid_ch][:2] or base["channels"]
            base = {"age": s["age"], "why": _clean(g.get("why")) or base["why"], "strategy": _clean(g.get("strategy")) or base["strategy"],
                    "channels": chs, "timing": _clean(g.get("timing"), 100) or base["timing"], "message": _clean(g.get("message"), 80)}
        f = s["facts"]
        out.append({**base, "role": s["role"], "level_role": s.get("level_role"), "label": SHORT.get(s["age"], s["age"]), "level": s["level"], "weekend": s.get("weekend"),
                    "is_target": s["is_target"],
                    # 백엔드 adopted 깊이 제한(6단계) 때문에 근거는 문장 값으로 편다
                    "evidence": {"channels": " · ".join(f"{c} {v}%" for c, v in f["channels"]), "barriers": " · ".join(f"{c} {v}%" for c, v in f["barriers"]),
                                 "times": " · ".join(f"{c} {v}%" for c, v in f["times"]), "companions": " · ".join(f"{c} {v}%" for c, v in f["companions"]) or None,
                                 "intent_genre": f"{f['intent_genre'][0]} 관람 의향 {f['intent_genre'][1]}%" if f["intent_genre"] else None}})
    return {"status": "OK", "segments": out, "summary": _clean((o or {}).get("summary"), 200) or None,
            "method": f"근거 검색(LG U+ 방문 구성 단계 + 2025 국민문화예술활동조사 연령대별 표) 후 {'Gemini(' + o['model'] + ') 문장화' if o else '규칙 문장'}",
            "source": "문화체육관광부 2025 국민문화예술활동조사 표 3-13·3-35·3-37·3-56·3-82, LG U+ 시설 방문 구성(동일 유형 시설 평균 대비)"}
