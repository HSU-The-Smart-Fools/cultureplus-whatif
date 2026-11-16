"""HTTP 서버 실행 (설치 없이 바로).

  python -X utf8 scripts/serve.py --host 127.0.0.1 --port 8000 [--no-warmup]
엔드포인트: POST /simulate, POST /jobs, GET /jobs/{id}, GET /health  (자세한 내용: docs/팀_인계서.html 6장)
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "src"))
from whatif.server import main  # noqa: E402

if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
