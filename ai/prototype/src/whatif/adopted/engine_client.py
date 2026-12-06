"""채택 모델 작업자(scripts/adopted_worker.py) 관리 — 한 번 띄워 두고 요청마다 행렬을 보내 분위수를 받는다.

WHATIF_ADOPTED_PYTHON 이 없으면 같은 프로세스에서 tabpfn 을 바로 불러 본다(그 환경에 tabpfn·scikit-learn>=1.4 가 있을 때만).
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
import threading
from pathlib import Path

from .. import config as C

_LOCK = threading.Lock()
_PROC = None
_INPROC = None
WORKER = C.BASE / "scripts" / "adopted_worker.py"
READY_TIMEOUT = int(os.getenv("WHATIF_ADOPTED_READY_TIMEOUT", "300"))


class AdoptedModelUnavailable(RuntimeError):
    """채택 모델 실행 환경(가상환경·가중치·문맥 파일)이 준비되지 않음."""


def _env_python() -> str | None:
    p = os.getenv("WHATIF_ADOPTED_PYTHON")
    if not p and C.ENV_FILE.exists():
        for line in C.ENV_FILE.read_text(encoding="utf-8").splitlines():
            if line.strip().startswith("WHATIF_ADOPTED_PYTHON="):
                p = line.split("=", 1)[1].strip().strip('"').strip("'")
    if p and not Path(p).is_absolute():
        p = str((C.BASE / p).resolve())
    return p or None


def files_ready() -> list[str]:
    need = [C.DATA / "lgu_adopted_tabpfn_v2_ft.ckpt", C.DATA / "lgu_adopted_context.parquet", C.DATA / "lgu_adopted_profile.parquet",
            C.EVIDENCE / "adopted_meta.json", C.EVIDENCE / "adopted_calibration.json"]
    return [str(p.relative_to(C.BASE)) for p in need if not p.exists()]


def _start():
    global _PROC
    missing = files_ready()
    if missing:
        raise AdoptedModelUnavailable("채택 모델 파일 없음: " + ", ".join(missing))
    py = _env_python()
    if not py:
        return None
    if not Path(py).exists():
        raise AdoptedModelUnavailable("WHATIF_ADOPTED_PYTHON 경로가 없습니다")
    _PROC = subprocess.Popen([py, "-X", "utf8", str(WORKER)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                             text=True, encoding="utf-8", bufsize=1)
    box = {}
    t = threading.Thread(target=lambda: box.setdefault("line", _PROC.stdout.readline()), daemon=True); t.start(); t.join(READY_TIMEOUT)
    line = box.get("line")
    if not line or not json.loads(line).get("ok"):
        _PROC.kill(); _PROC = None
        raise AdoptedModelUnavailable("채택 모델 작업자가 시작되지 않았습니다" + (f": {json.loads(line).get('error')}" if line else "(시간 초과)"))
    return _PROC


def _inproc():
    global _INPROC
    if _INPROC is None:
        try:
            import importlib.util
            spec = importlib.util.spec_from_file_location("adopted_worker", WORKER)
            mod = importlib.util.module_from_spec(spec); spec.loader.exec_module(mod)
            _INPROC = mod._load()
        except Exception as ex:  # noqa: BLE001
            raise AdoptedModelUnavailable(f"채택 모델 실행 환경 없음(WHATIF_ADOPTED_PYTHON 미설정, 이 환경에서 tabpfn 불가: {type(ex).__name__})") from ex
    return _INPROC


def predict_quantiles(X: list[list[float]], quantiles: list[float]) -> list[list[float]]:
    """X: n×22 → n×len(quantiles) (로그 관람객)."""
    with _LOCK:
        proc = _PROC if (_PROC is not None and _PROC.poll() is None) else _start()
        if proc is None:
            mdl, np, _ = _inproc()
            q = mdl.predict(np.asarray(X, float), output_type="quantiles", quantiles=quantiles)
            return np.column_stack([np.asarray(v) for v in q]).tolist()
        proc.stdin.write(json.dumps({"op": "predict", "X": X, "quantiles": quantiles}) + "\n"); proc.stdin.flush()
        line = proc.stdout.readline()
        if not line:
            raise AdoptedModelUnavailable("채택 모델 작업자가 응답하지 않습니다")
        r = json.loads(line)
        if not r.get("ok"):
            raise RuntimeError("채택 모델 예측 실패: " + str(r.get("error")))
        return r["q"]


def warm() -> bool:
    try:
        predict_quantiles([[0.0] * 22], [0.5])
        return True
    except Exception:  # noqa: BLE001
        return False


def status() -> dict:
    missing = files_ready()
    return {"files_missing": missing, "worker_python": bool(_env_python()), "running": _PROC is not None and _PROC.poll() is None,
            "python": sys.version.split()[0]}
