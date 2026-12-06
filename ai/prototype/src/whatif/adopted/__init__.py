"""채택안(2026-11-27): TabPFN v2 + LG 시설 프로필 − 좌석 모델과 5개 채택 기능.

지원 시설: 예술의전당·세종문화회관(홀 선택)·국립중앙박물관(전시실·극장 용). 그 밖의 시설은 기존 v3.2 경로를 그대로 쓴다.
모델 실행은 별도 작업자(scripts/adopted_worker.py, WHATIF_ADOPTED_PYTHON)에서 한다 — engine_client.py 참고.
"""
from .catalog import KEYS, NAMES, VERSION, parse_facility  # noqa: F401
from .features import GENRES  # noqa: F401
