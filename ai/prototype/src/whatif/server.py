"""HTTP 서버 (파이썬 표준 라이브러리만 사용, 추가 설치 없음).

  python -m whatif serve --host 127.0.0.1 --port 8000 [--no-warmup]

  GET  /health            실행 환경 점검
  POST /simulate          요청 JSON → 응답 JSON (동기. 인터뷰 끄면 약 15~20초)
  POST /interview         같은 요청 → 가상 인터뷰만(result.plan · result.interview). 2026-11-29 인터뷰 전용 입구
  환경변수 WHATIF_SERVER_ROLE=interview 이면 예열을 인터뷰 패널만 한다(TabPFN 예측 작업자를 띄우지 않음)
  POST /jobs              요청 JSON → {"job_id"} (비동기. 인터뷰 포함 요청에 권장)
  GET  /jobs/{job_id}     {"status": queued|running|done, "response": ...}

HTTP 상태: 200 성공(ok=true, INVALID_INPUT 포함) / 400 BAD_REQUEST / 404 / 413 본문 과대 / 500 INTERNAL_ERROR / 202 작업 접수
작업은 한 개의 작업자 스레드가 순서대로 처리합니다(모듈 내부 상태 보호). 완료된 작업은 최근 500개까지 보관합니다.
환경변수 WHATIF_CORS_ORIGIN 을 지정하면 해당 출처에 CORS 헤더를 붙입니다(브라우저에서 직접 호출할 때만 필요).
"""
from __future__ import annotations

import argparse
import collections
import json
import os
import queue
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from . import api

MAX_BODY = 64 * 1024
JOBS: "collections.OrderedDict[str, dict]" = collections.OrderedDict()
JOBS_LOCK = threading.Lock()
Q: "queue.Queue[str]" = queue.Queue()


def _worker():
    while True:
        jid = Q.get()
        with JOBS_LOCK:
            job = JOBS.get(jid)
            if job is None:
                continue
            job.update(status="running", started=time.time())
        resp = api.run(job["request"])
        with JOBS_LOCK:
            job.update(status="done", finished=time.time(), response=resp)
            while len(JOBS) > 500:
                JOBS.popitem(last=False)


class Handler(BaseHTTPRequestHandler):
    server_version = "whatif/" + api.C.API_VERSION

    def _send(self, code: int, obj: dict):
        body = json.dumps(obj, ensure_ascii=False, allow_nan=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        origin = os.getenv("WHATIF_CORS_ORIGIN")
        if origin:
            self.send_header("Access-Control-Allow-Origin", origin)
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.end_headers()
        self.wfile.write(body)

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n > MAX_BODY:
            return None, (413, {"ok": False, "error": {"code": "PAYLOAD_TOO_LARGE", "message": "요청 본문이 너무 큽니다(64KB 이하)."}})
        try:
            return json.loads(self.rfile.read(n).decode("utf-8") or "null"), None
        except (json.JSONDecodeError, UnicodeDecodeError) as ex:
            return None, (400, {"ok": False, "error": {"code": "BAD_REQUEST", "message": f"JSON 형식이 아닙니다: {ex}"}})

    def do_OPTIONS(self):  # noqa: N802
        self._send(204 if os.getenv("WHATIF_CORS_ORIGIN") else 404, {})

    def do_GET(self):  # noqa: N802
        if self.path == "/health":
            return self._send(200, api.health())
        if self.path.startswith("/jobs/"):
            jid = self.path.split("/", 2)[2]
            with JOBS_LOCK:
                job = JOBS.get(jid)
                if job is None:
                    return self._send(404, {"ok": False, "error": {"code": "NOT_FOUND", "message": "작업을 찾을 수 없습니다."}})
                pos = list(Q.queue).index(jid) + 1 if job["status"] == "queued" and jid in list(Q.queue) else None
                out = {"job_id": jid, "status": job["status"], "queue_position": pos,
                       "elapsed_sec": round((job.get("finished") or time.time()) - job["created"], 1)}
                if job["status"] == "done":
                    out["response"] = job["response"]
            return self._send(200, out)
        self._send(404, {"ok": False, "error": {"code": "NOT_FOUND", "message": "GET /health, GET /jobs/{id} 만 지원합니다."}})

    def do_POST(self):  # noqa: N802
        if self.path not in ("/simulate", "/jobs", "/interview"):
            return self._send(404, {"ok": False, "error": {"code": "NOT_FOUND", "message": "POST /simulate, POST /interview, POST /jobs 만 지원합니다."}})
        req, err = self._body()
        if err:
            return self._send(*err)
        if self.path == "/jobs":
            kwargs, errors, _ = api._validate(req)
            if errors:
                return self._send(400, {"ok": False, "error": {"code": "BAD_REQUEST", "message": " ".join(errors), "fields": errors}})
            jid = uuid.uuid4().hex
            with JOBS_LOCK:
                JOBS[jid] = {"status": "queued", "created": time.time(), "request": req}
            Q.put(jid)
            return self._send(202, {"ok": True, "job_id": jid, "status": "queued", "poll": f"/jobs/{jid}"})
        resp = api.run_interview(req) if self.path == "/interview" else api.run(req)
        code = 200 if resp.get("ok") else (400 if resp.get("error", {}).get("code") == "BAD_REQUEST" else 500)
        self._send(code, resp)

    def log_message(self, fmt, *args):   # one line per request on stderr
        import sys
        sys.stderr.write("[whatif] %s - %s\n" % (self.address_string(), fmt % args))


def make_server(host: str = "127.0.0.1", port: int = 8000) -> ThreadingHTTPServer:
    threading.Thread(target=_worker, daemon=True, name="whatif-jobs").start()
    return ThreadingHTTPServer((host, port), Handler)


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="python -m whatif serve")
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8000)
    ap.add_argument("--no-warmup", action="store_true")
    a = ap.parse_args(argv)
    if not a.no_warmup:
        import sys
        w = api.warmup_interview() if os.getenv("WHATIF_SERVER_ROLE") == "interview" else api.warmup()
        sys.stderr.write(f"[whatif] warmup {'ok' if w['ok'] else 'FAILED'} ({w['elapsed_sec']}s)\n")
    srv = make_server(a.host, a.port)
    import sys
    sys.stderr.write(f"[whatif] serving on http://{a.host}:{a.port}  (POST /simulate, POST /interview, POST /jobs, GET /jobs/{{id}}, GET /health)\n")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    return 0
