"""백엔드용 고정 인터페이스 (API_VERSION 1.0).

    run(request: dict) -> dict        요청 검증 → 실행 → JSON 안전 변환. 절대 예외를 던지지 않습니다.
    run_json(text: str) -> str        JSON 문자열 입출력 (다른 언어의 백엔드, 명령줄용)
    warmup() -> dict                  모델·데이터·검색기 적재 (서버 시작 시 1회)
    health() -> dict                  실행 환경 점검 (버전, 데이터, 모델, 키 설정 여부, 쓰기 권한)

응답 형식
    성공  {"ok": true,  "api_version", "model_version", "status", "elapsed_sec", "warnings": [...], "result": {...}}
    실패  {"ok": false, "api_version", "error": {"code": "BAD_REQUEST" | "INTERNAL_ERROR", "message", "fields"?, "error_id"?}}
    입력이 잘못된 경우(예: 모호한 시설명)는 ok=true, status="INVALID_INPUT", result.reason 으로 옵니다.

동시 요청: 내부 상태(캐시된 모델, 인터뷰 저장소)를 보호하려고 실행을 한 번에 하나씩 처리합니다(잠금).
"""
from __future__ import annotations

import datetime as _dt
import json
import math
import threading
import time
import traceback
import uuid

from . import config as C

_LOCK = threading.RLock()

FIELDS = {"facility": str, "period": str, "closed": str, "goal": str, "program_name": str, "description": str,
          "fee": str, "interview": bool, "n_personas": int, "include_program_attendance": bool,
          "venue": str, "event_type": str, "time": str, "goal_visitors": int, "genre": str}   # genre: 기획안 세부 유형(adopted.features.GENRES)   # 채택안(2026-11-27): 홀·행사 종류(EXHIBITION/PERFORMANCE)·운영 시간·목표 인원
REQUIRED = ("facility", "period")
MAX_TEXT = 1000


def _validate(req) -> tuple[dict, list[str], list[str]]:
    errors, warnings, kwargs = [], [], {}
    if not isinstance(req, dict):
        return {}, ["요청 본문은 JSON 객체여야 합니다."], []
    for k in REQUIRED:
        if not (isinstance(req.get(k), str) and req.get(k).strip()):
            errors.append(f"'{k}'는 필수 문자열입니다.")
    for k, v in req.items():
        if k not in FIELDS:
            warnings.append(f"알 수 없는 항목 '{k}'는 무시했습니다.")
            continue
        if v is None:
            continue
        t = FIELDS[k]
        if t is bool and not isinstance(v, bool):
            errors.append(f"'{k}'는 true/false 여야 합니다.")
        elif t is int and (isinstance(v, bool) or not isinstance(v, int)):
            errors.append(f"'{k}'는 정수여야 합니다.")
        elif t is str and not isinstance(v, str):
            errors.append(f"'{k}'는 문자열이어야 합니다.")
        elif t is str and len(v) > MAX_TEXT:
            errors.append(f"'{k}'가 너무 깁니다({MAX_TEXT}자 이하).")
        else:
            kwargs[k] = v
    if "goal_visitors" in kwargs and not 1 <= kwargs["goal_visitors"] <= 1_000_000_000:
        errors.append("'goal_visitors'는 1 이상이어야 합니다.")
    if "event_type" in kwargs and kwargs["event_type"].upper() not in ("EXHIBITION", "PERFORMANCE", "EXPERIENCE", "EDUCATION"):
        errors.append("'event_type'은 EXHIBITION·PERFORMANCE·EXPERIENCE·EDUCATION 중 하나여야 합니다.")
    if "n_personas" in kwargs and not 4 <= kwargs["n_personas"] <= 24:
        errors.append("'n_personas'는 4~24 사이여야 합니다.")
    return kwargs, errors, warnings


def _clean(o):
    """numpy/pandas scalars -> python, NaN/inf -> None, tuples -> lists, dates -> ISO strings (strict JSON for any client)."""
    if isinstance(o, dict):
        return {str(k): _clean(v) for k, v in o.items()}
    if isinstance(o, (list, tuple, set)):
        return [_clean(v) for v in o]
    if isinstance(o, bool) or o is None or isinstance(o, str):
        return o
    if isinstance(o, int):
        return int(o)
    if isinstance(o, float):
        return None if (math.isnan(o) or math.isinf(o)) else float(o)
    if hasattr(o, "item") and callable(o.item):          # numpy scalar
        return _clean(o.item())
    if isinstance(o, (_dt.date, _dt.datetime)) or hasattr(o, "isoformat"):
        return o.isoformat()
    return str(o)


def _log_error(err_id: str, request, tb: str) -> None:
    try:
        C.LOGS.mkdir(parents=True, exist_ok=True)
        with (C.LOGS / "errors.log").open("a", encoding="utf-8") as f:
            f.write(json.dumps({"time": _dt.datetime.now().isoformat(timespec="seconds"), "error_id": err_id,
                                "request": request, "traceback": tb}, ensure_ascii=False, default=str) + "\n")
    except Exception:  # noqa: BLE001
        pass


def run(request: dict) -> dict:
    t0 = time.time()
    kwargs, errors, warnings = _validate(request)
    if errors:
        return {"ok": False, "api_version": C.API_VERSION,
                "error": {"code": "BAD_REQUEST", "message": " ".join(errors), "fields": errors}, "warnings": warnings}
    try:
        import service  # internal module (whatif/pipeline/service.py)
        with _LOCK:
            out = service.run(**kwargs)
        result = _clean(out)
        if result.get("status") == "INVALID_INPUT" and not result.get("reason"):   # contract: the message is always result.reason
            result["reason"] = (result.get("simulation") or {}).get("reason") or "입력을 해석하지 못했습니다."
        json.dumps(result, ensure_ascii=False, allow_nan=False)      # guarantee strict JSON
        return {"ok": True, "api_version": C.API_VERSION, "model_version": C.VERSION, "status": result.get("status"),
                "elapsed_sec": round(time.time() - t0, 2), "warnings": warnings, "result": result}
    except Exception:  # noqa: BLE001
        err_id = uuid.uuid4().hex[:12]
        _log_error(err_id, request, traceback.format_exc())
        return {"ok": False, "api_version": C.API_VERSION,
                "error": {"code": "INTERNAL_ERROR", "message": f"요청을 처리하는 중 내부 오류가 발생했습니다. 오류 ID: {err_id}",
                          "error_id": err_id}, "warnings": warnings}


def run_interview(request: dict) -> dict:
    """POST /interview (2026-11-29): run() 과 같은 요청·같은 응답 봉투로, 가상 인터뷰만 계산한다(result.plan · result.interview).
    채택 시설은 TabPFN 예측 없이 인터뷰만 — 인터뷰 서버가 예측 작업자를 중복으로 띄우지 않게 한다."""
    t0 = time.time()
    kwargs, errors, warnings = _validate({**request, "interview": True})
    if errors:
        return {"ok": False, "api_version": C.API_VERSION,
                "error": {"code": "BAD_REQUEST", "message": " ".join(errors), "fields": errors}, "warnings": warnings}
    try:
        import service  # internal module (whatif/pipeline/service.py)
        with _LOCK:
            out = service.run_interview(**kwargs)
        result = _clean(out)
        if result.get("status") == "INVALID_INPUT" and not result.get("reason"):
            result["reason"] = "입력을 해석하지 못했습니다."
        json.dumps(result, ensure_ascii=False, allow_nan=False)
        return {"ok": True, "api_version": C.API_VERSION, "model_version": C.VERSION, "status": result.get("status"),
                "elapsed_sec": round(time.time() - t0, 2), "warnings": warnings, "result": result}
    except Exception:  # noqa: BLE001
        err_id = uuid.uuid4().hex[:12]
        _log_error(err_id, request, traceback.format_exc())
        return {"ok": False, "api_version": C.API_VERSION,
                "error": {"code": "INTERNAL_ERROR", "message": f"요청을 처리하는 중 내부 오류가 발생했습니다. 오류 ID: {err_id}",
                          "error_id": err_id}, "warnings": warnings}


def warmup_interview() -> dict:
    """인터뷰 전용 서버의 예열(2026-11-29): 인터뷰 패널·방문 가능성 모델만 적재한다. LLM 호출·TabPFN 작업자 없음."""
    t0 = time.time()
    try:
        import service
        import persona_interview as PI
        with _LOCK:
            service._VI = service._VI or PI.VirtualInterview()
        ok = True
    except Exception:  # noqa: BLE001
        ok = False
    return {"ok": ok, "elapsed_sec": round(time.time() - t0, 1), "checked": ["interview"]}


def run_json(text: str) -> str:
    try:
        req = json.loads(text)
    except (json.JSONDecodeError, TypeError) as ex:
        resp = {"ok": False, "api_version": C.API_VERSION, "error": {"code": "BAD_REQUEST", "message": f"JSON 형식이 아닙니다: {ex}"}}
    else:
        resp = run(req)
    return json.dumps(resp, ensure_ascii=False, allow_nan=False)


def warmup() -> dict:
    """Load the simulator, the event retriever and the reference-estimate tables once (first request is then fast)."""
    t0 = time.time()
    r1 = run({"facility": "국립중앙박물관", "period": "2027.7.1~2027.7.14", "interview": False})
    r2 = run({"facility": "서울역사박물관", "period": "2027.7.1~2027.7.14", "interview": False})
    try:   # 채택안: r1(국립중앙박물관)이 채택 모델 작업자를 띄움. 예술의전당 홀도 한 번 확인
        run({"facility": "예술의전당", "venue": "콘서트홀", "event_type": "PERFORMANCE", "period": "2027.7.1~2027.7.1", "interview": False})
    except Exception:  # noqa: BLE001
        pass
    return {"ok": bool(r1.get("ok") and r2.get("ok")), "elapsed_sec": round(time.time() - t0, 1),
            "checked": [r1.get("status"), r2.get("status")]}


def health() -> dict:
    import importlib
    import os
    import platform
    import sys
    checks, ok = {}, True
    pinned = {"numpy": "1.26.4", "pandas": "2.1.4", "sklearn": "1.2.2", "scipy": "1.11.4", "pyarrow": "14.0.2",
              "lightgbm": "4.5.0", "holidays": "0.108"}
    libs = {}
    for mod, want in pinned.items():
        try:
            v = importlib.import_module(mod).__version__
            libs[mod] = {"version": v, "expected": want, "match": v == want}
        except Exception as ex:  # noqa: BLE001
            libs[mod] = {"version": None, "expected": want, "match": False, "error": str(ex)[:80]}
    checks["python"] = {"version": platform.python_version(), "expected": "3.11.x", "match": sys.version_info[:2] == (3, 11)}
    checks["libraries"] = libs
    # sklearn / numpy must match exactly: the saved model is a pickle of these versions
    critical_libs = all(libs[m]["match"] for m in ("numpy", "pandas", "sklearn", "lightgbm"))
    ds = {p.name: p.exists() for p in C.RUNTIME_DATA_FILES}
    checks["data_files"] = {"files": ds, "ok": all(ds.values())}   # v3.2: no server paths in the response
    assets = {"data": C.DATA.exists(), "models": (C.MODELS / "models.pkl").exists(), "evidence": C.EVIDENCE.exists()}
    checks["assets"] = {**assets, "ok": all(assets.values())}
    try:
        import pickle
        pickle.loads((C.MODELS / "models.pkl").read_bytes())
        checks["model_load"] = {"ok": True}
    except Exception as ex:  # noqa: BLE001
        checks["model_load"] = {"ok": False, "error": f"{type(ex).__name__}: {str(ex)[:120]}"}
    try:
        p = C.RUNTIME / ".write_test"
        p.write_text("ok")
        p.unlink()
        checks["runtime_writable"] = {"ok": True}
    except Exception as ex:  # noqa: BLE001
        checks["runtime_writable"] = {"ok": False, "error": type(ex).__name__}
    try:
        import persona_interview as PI  # loads .env (keys are never returned)
        prov = PI.LLM().provider
    except Exception:  # noqa: BLE001
        prov = None
    checks["interview_llm"] = {"gemini_key_set": bool(os.getenv("GEMINI_API_KEY")), "openai_key_set": bool(os.getenv("OPENAI_API_KEY")),
                               "provider": prov, "ok": prov not in (None, "mock"),
                               "note": "키가 없으면 가상인터뷰만 UNAVAILABLE로 응답하고 나머지 기능은 정상입니다."}
    ok = (critical_libs and checks["data_files"]["ok"] and checks["assets"]["ok"] and checks["model_load"]["ok"]
          and checks["runtime_writable"]["ok"])
    return {"ok": ok, "interview_ready": checks["interview_llm"]["ok"], "api_version": C.API_VERSION, "model_version": C.VERSION,
            "checks": checks}
