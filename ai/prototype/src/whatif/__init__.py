"""What-if U+ AI 모듈.

백엔드에서 쓰는 함수 (자세한 내용은 whatif/api.py, docs/팀_인계서.html):
    import whatif
    whatif.warmup()                      # 서버 시작 시 1회 (모델·데이터 적재)
    resp = whatif.run({"facility": "북서울미술관", "period": "2027.11.13~2027.12.26", ...})
    resp["ok"], resp["result"]           # 결과 dict (JSON 변환 가능)
    whatif.health()                      # 실행 환경 점검

명령줄:  python -m whatif run '<요청 JSON>'   |   python -m whatif serve --port 8000   |   python -m whatif health
"""
from . import config

config.setup()

__version__ = config.VERSION


def run(request: dict) -> dict:
    from .api import run as _run
    return _run(request)


def run_json(text: str) -> str:
    from .api import run_json as _rj
    return _rj(text)


def warmup() -> dict:
    from .api import warmup as _w
    return _w()


def health() -> dict:
    from .api import health as _h
    return _h()


__all__ = ["run", "run_json", "warmup", "health", "config", "__version__"]
