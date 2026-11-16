"""모든 경로와 설정을 한곳에서 관리합니다. 배포 환경에 맞게 환경변수로 바꿀 수 있습니다.

  (v3.2부터 원본 dataset/ 폴더가 필요 없습니다. 실행 데이터는 모두 assets/data/에 들어 있습니다.)
  WHATIF_RUNTIME_DIR   실행 중 파일을 쓰는 폴더: 인터뷰 응답 저장소, 비용 장부, 로그, 테스트 보고서 (기본: ai_prototype/runtime/)
  WHATIF_ENV_FILE      API 키 파일 (기본: ai_prototype/.env)
"""
from __future__ import annotations

import os
import sys
from pathlib import Path

VERSION = "3.2"            # model / logic version (v3.2 = v3.1 results, runs without the raw dataset/ folder)
API_VERSION = "1.0"        # backend contract version (whatif.api)

PKG = Path(__file__).resolve().parent      # src/whatif
SRC = PKG.parent                           # src
BASE = SRC.parent                          # ai_prototype

ASSETS = BASE / "assets"
DATA = ASSETS / "data"            # 실행 데이터 (읽기 전용)
MODELS = ASSETS / "models"        # 학습된 시뮬레이터 모델 (읽기 전용)
EVIDENCE = ASSETS / "evidence"    # 실행 중 읽는 검증 수치 (읽기 전용)
VENDOR = ASSETS / "vendor"        # lightgbm, holidays

RUNTIME = Path(os.getenv("WHATIF_RUNTIME_DIR") or (BASE / "runtime"))
CACHE = RUNTIME / "interview_cache"
LEDGER_FILE = RUNTIME / "openai_spend.json"
REPORTS = RUNTIME / "reports"
LOGS = RUNTIME / "logs"

# data files read at run time (all bundled; no raw LG U+ CSV is needed)
LGU_FST_JOINT = DATA / "lgu_fst_joint.parquet"          # LG U+ FST aggregated to facility x month x weekpart x sex x age
CULTURE_EVENTS = DATA / "seoul_culture_events.csv"      # 서울시 문화행사 정보 (서울 열린데이터광장 공개 데이터, cp949)
# LG U+ derived aggregates: private, NOT in git (.gitignore) -> delivered to team members separately, put in assets/data/
LGU_PRIVATE_FILES = [LGU_FST_JOINT, DATA / "lgu_monthly.parquet", DATA / "lgu_catchment.parquet", DATA / "lgu_dow.parquet"]
RUNTIME_DATA_FILES = [*LGU_PRIVATE_FILES, CULTURE_EVENTS]
ENV_FILE = Path(os.getenv("WHATIF_ENV_FILE") or (BASE / ".env"))

MODULE_DIRS = [PKG / d for d in ("pipeline", "simulator", "decision", "reference", "interview")]


def setup() -> None:
    """Put the bundled libraries and the internal module folders on sys.path (idempotent) and create runtime folders."""
    # joblib/loky probes physical cores through an external command on Windows and prints a noisy traceback when it
    # is unavailable; giving it the count up front keeps server logs clean (no effect on results)
    os.environ.setdefault("LOKY_MAX_CPU_COUNT", str(os.cpu_count() or 1))
    try:   # pre-fill loky's physical-core cache (Windows 11 has no 'wmic'; loky would print a traceback to stderr)
        from joblib.externals.loky.backend import context as _loky_ctx
        if getattr(_loky_ctx, "physical_cores_cache", None) is None:
            _loky_ctx.physical_cores_cache = os.cpu_count() or 1
    except Exception:  # noqa: BLE001
        pass
    import importlib.util
    # bundled lightgbm (assets/vendor) is a Windows build; on a server where lightgbm is pip-installed
    # (Linux: pip install lightgbm==4.5.0 holidays==0.108) the installed one is used and vendor goes last
    vendor = str(VENDOR)
    if vendor not in sys.path:
        if importlib.util.find_spec("lightgbm") is None:
            sys.path.insert(0, vendor)
        else:
            sys.path.append(vendor)
    for p in MODULE_DIRS:
        s = str(p)
        if s not in sys.path:
            sys.path.insert(0, s)
    for d in (RUNTIME, CACHE, REPORTS, LOGS):
        d.mkdir(parents=True, exist_ok=True)
