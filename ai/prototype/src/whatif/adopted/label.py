"""프로그램 이름 → 인지도(0·1·2)·장르 자동 라벨 (E173 과 같은 질문, Gemini). 공개 정보(이름·장소)만 보내고 LG 자료는 보내지 않는다.

키가 없거나 실패하면 인지도 0, 장르는 제목 규칙으로 정한다(label_source 로 알림). 결과는 runtime 캐시에 저장.
WHATIF_ADOPTED_LABEL_LLM=0 이면 호출하지 않는다. 모델: WHATIF_LABEL_MODEL (기본 gemini-3.1-flash-lite, E173 라벨 모델)."""
from __future__ import annotations

import hashlib
import json
import os
import re
import urllib.request

from .. import config as C

EVENT_TYPES = ["클래식", "국악", "독주/독창회", "콘서트", "연극", "뮤지컬/오페라", "무용", "전시/미술", "교육/체험", "기타"]
EXH_TYPES = ["개인전", "단체전·기획전", "아트페어·미술제"]
SYS = "너는 한국 문화시설 프로그램 분석가다. 주어진 정보만으로 판단하고 반드시 JSON 으로만 답한다."
RECOG_TXT = {2: "대표 출연자·작품을 한국 일반 성인 대부분이 아는 수준", 1: "관심 있는 사람들 사이에서는 알려진 수준", 0: "일반에 널리 알려지지 않은 수준"}


def _key() -> str | None:
    if not os.environ.get("GEMINI_API_KEY") and C.ENV_FILE.exists():
        for line in C.ENV_FILE.read_text(encoding="utf-8").splitlines():
            if line.strip().startswith("GEMINI_API_KEY=") and line.split("=", 1)[1].strip():
                os.environ["GEMINI_API_KEY"] = line.split("=", 1)[1].strip().strip('"').strip("'")
    return os.environ.get("GEMINI_API_KEY") or None


def gemini_call(model: str, body: dict, timeout: float = 40.0, tries: int = 4) -> dict:
    """Gemini generateContent 호출. 분당 한도(429)·일시 과부하(503)·시간 초과면 4·8·16초 쉬고 다시 시도(2026-11-28: 무료 등급 한도로 동시 호출이 실패)."""
    import time
    import urllib.error
    req = urllib.request.Request(f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent", json.dumps(body).encode(),
                                 {"Content-Type": "application/json", "x-goog-api-key": os.environ["GEMINI_API_KEY"]})
    for k in range(tries):
        try:
            return json.loads(urllib.request.urlopen(req, timeout=timeout).read())
        except urllib.error.HTTPError as ex:
            if ex.code not in (429, 500, 503) or k == tries - 1:
                raise
        except (TimeoutError, OSError):
            if k == tries - 1:
                raise
        time.sleep(4 * 2 ** k)


def _known() -> dict:
    """assets/evidence/adopted_label_known.json: [프로그램명, 공간, 종류, 설명] → 이전에 Gemini 가 판단한 인지도(공개 정보만)."""
    global _KNOWN
    if _KNOWN is None:
        p = C.EVIDENCE / "adopted_label_known.json"
        try:
            _KNOWN = json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}
        except Exception:  # noqa: BLE001
            _KNOWN = {}
    return _KNOWN


_KNOWN = None


def label(program_name: str, venue: str, kind: str, description: str | None = None, timeout: float = 40.0) -> dict:
    """→ {'event_type', 'recognition', 'exh_type', 'source'}"""
    if not program_name or os.getenv("WHATIF_ADOPTED_LABEL_LLM", "1") == "0" or not _key():
        return {"event_type": None, "recognition": 0, "exh_type": None, "source": "규칙(자동 라벨 미사용: 인지도 0으로 계산)"}
    known = _known().get(json.dumps([program_name, venue, kind, description or ""], ensure_ascii=False))
    if known and known.get("recognition") in (0, 1, 2):   # 2026-11-28: 한 번 판단한 기획안은 같은 인지도를 계속 씀(Gemini 한도·재시작과 무관하게 같은 결과)
        return {"event_type": None, "recognition": int(known["recognition"]), "exh_type": None, "source": "자동 라벨(gemini-3.1-flash-lite, 고정 기록)"}
    model = os.getenv("WHATIF_LABEL_MODEL", "gemini-3.1-flash-lite")
    line = f'0. [{kind}] {program_name} (장소: {venue})' + (f' — {description[:120]}' if description else "")
    user = ("다음 문화 프로그램 각각의 속성을 판단하라. 관람객 수·흥행 결과는 추정하지 말고 제목·장소·소개로 알 수 있는 성격만 답하라.\n" + line + "\n"
            "각 항목에 대해 JSON 배열로 답한다. 원소 키: \"no\"(번호), "
            f"\"event_type\"({json.dumps(EVENT_TYPES, ensure_ascii=False)} 중 하나; 전시는 '전시/미술'), "
            "\"recognition\": 0|1|2 (대표 작가·인물·유물·출연자·소장처를 한국 일반 성인이 아는 정도: 2=대부분 앎, 1=관심층만, 0=거의 모름), "
            f"\"exh_type\"(전시일 때만 {json.dumps(EXH_TYPES, ensure_ascii=False)} 중 하나, 공연은 null)")
    cache_dir = C.RUNTIME / "adopted_label_cache"; cache_dir.mkdir(parents=True, exist_ok=True)
    f = cache_dir / (hashlib.sha256((model + user).encode()).hexdigest()[:24] + ".json")
    if f.exists():
        try:
            return json.loads(f.read_text(encoding="utf-8"))
        except Exception:  # noqa: BLE001
            pass
    body = {"systemInstruction": {"parts": [{"text": SYS}]}, "contents": [{"role": "user", "parts": [{"text": user}]}],
            "generationConfig": {"temperature": 0, "responseMimeType": "application/json"}}
    try:
        r = gemini_call(model, body, timeout)
        txt = re.sub(r"^```(?:json)?\s*|\s*```$", "", r["candidates"][0]["content"]["parts"][0]["text"].strip())
        o = json.loads(txt)
        if isinstance(o, dict):
            o = next((v for v in o.values() if isinstance(v, list)), [o])
        o = o[0]
        rec = int(o.get("recognition", 0))
        out = {"event_type": o.get("event_type") if o.get("event_type") in EVENT_TYPES else None, "recognition": rec if rec in (0, 1, 2) else 0,
               "exh_type": o.get("exh_type") if o.get("exh_type") in EXH_TYPES else None, "source": f"자동 라벨({model})"}
    except Exception as ex:  # noqa: BLE001
        return {"event_type": None, "recognition": 0, "exh_type": None, "source": f"규칙(자동 라벨 실패 {type(ex).__name__}: 인지도 0으로 계산)"}
    try:
        f.write_text(json.dumps(out, ensure_ascii=False), encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass
    return out
