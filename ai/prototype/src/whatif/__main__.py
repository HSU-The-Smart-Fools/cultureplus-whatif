"""명령줄 실행 (파이썬이 아닌 백엔드도 하위 프로세스로 호출 가능). stdout에는 JSON만 출력합니다.

  python -m whatif run '{"facility": "북서울미술관", "period": "2027.11.13~2027.12.26", "interview": false}'
  echo '{"facility": ...}' | python -m whatif run           # 표준입력으로 요청 JSON
  python -m whatif run @examples/request_example.json       # 파일(UTF-8)에서 요청 JSON (Windows 권장: 한글 깨짐 없음)
  python -m whatif health                                   # 실행 환경 점검
  python -m whatif warmup                                   # 모델·데이터 적재 확인
  python -m whatif serve --host 127.0.0.1 --port 8000       # HTTP 서버
종료 코드: 0 = ok, 1 = 오류 응답(ok=false), 2 = 사용법 오류
"""
from __future__ import annotations

import contextlib
import json
import sys


def main(argv: list[str]) -> int:
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass
    if not argv or argv[0] in ("-h", "--help", "help"):
        print(__doc__, file=sys.stderr)
        return 2
    cmd = argv[0]
    if cmd == "serve":
        from .server import main as serve
        return serve(argv[1:])
    import whatif
    with contextlib.redirect_stdout(sys.stderr):            # any library print goes to stderr, stdout stays pure JSON
        if cmd == "run":
            text = argv[1] if len(argv) > 1 else sys.stdin.read()
            if text.startswith("@"):                    # @path: read the request from a UTF-8 file (no shell quoting issues)
                from pathlib import Path
                try:
                    text = Path(text[1:]).read_text(encoding="utf-8-sig")
                except OSError as ex:
                    text = None
                    resp = {"ok": False, "api_version": whatif.API_VERSION if hasattr(whatif, "API_VERSION") else "1.0",
                            "error": {"code": "BAD_REQUEST", "message": f"요청 파일을 읽지 못했습니다: {ex.strerror}"}}
            if text is not None:
                resp = json.loads(whatif.run_json(text))
        elif cmd == "health":
            resp = whatif.health()
        elif cmd == "warmup":
            resp = whatif.warmup()
        else:
            print(__doc__, file=sys.stderr)
            return 2
    sys.stdout.write(json.dumps(resp, ensure_ascii=False, allow_nan=False) + "\n")
    return 0 if resp.get("ok") else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))


def _entry() -> None:          # console script 'whatif' (pip install -e .)
    sys.exit(main(sys.argv[1:]))
