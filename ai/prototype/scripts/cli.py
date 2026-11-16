"""명령줄 실행 (설치 없이 바로). stdout에는 JSON만 출력합니다.

  python -X utf8 scripts/cli.py run '{"facility": "마포아트센터", "period": "2027.12.1~2027.12.31", "interview": false}'
  echo '{...}' | python -X utf8 scripts/cli.py run
  python -X utf8 scripts/cli.py run @examples/request_example.json   # 파일에서 (Windows 권장)
  python -X utf8 scripts/cli.py health | warmup | serve --port 8000
종료 코드: 0 = ok, 1 = 오류 응답, 2 = 사용법 오류
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "src"))
from whatif.__main__ import main  # noqa: E402

if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
