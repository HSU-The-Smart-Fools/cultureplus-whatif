"""백엔드 연동 테스트 — 백엔드가 실제로 부르는 세 가지 방식과 실패 상황을 모두 시험합니다.

  A  파이썬 API   whatif.run(): 상태 5종, 엄격한 JSON(NaN 없음), 응답 형식, 결과 필수 블록
  B  요청 검증    필수값 누락·형식 오류·범위 초과·알 수 없는 항목·잘못된 JSON → BAD_REQUEST (예외 없음)
  C  동시 요청    스레드 4개 동시 호출 → 모두 성공, 순차 실행과 같은 결과
  D  명령줄       python -m whatif run/health (인자·표준입력) → stdout은 JSON만, 종료 코드
  E  HTTP 서버    /health, /simulate, /jobs(비동기 접수→조회), 400/404/413 처리
  F  키 없는 서버  가상인터뷰만 UNAVAILABLE, 나머지 결과 정상 (가짜 응답을 내보내지 않음)
  G  키 있는 서버  가상인터뷰 COMPLETED (저장된 응답 재사용)
-> runtime/reports/test_api.json
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
import threading
import time
import traceback
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
BASE = HERE.parent
sys.path.insert(0, str(BASE / "src"))
import whatif  # noqa: E402
from whatif import config as C  # noqa: E402

ROWS = []
PY = sys.executable


def rec(group, name, checks, info=None, err=None):
    fails = [k for k, v in checks.items() if not v]
    ok = not fails and not err
    ROWS.append({"group": group, "case": name, "ok": ok, "fails": fails, "info": info or {}, "error": err})
    print(("PASS " if ok else "FAIL ") + f"[{group}] {name} " + (str(fails) if fails else "") + (" ERR " + err[-400:] if err else ""), flush=True)


def strict(o) -> bool:
    try:
        json.loads(json.dumps(o, ensure_ascii=False, allow_nan=False))
        return True
    except (TypeError, ValueError):
        return False


def case(group, name, fn):
    try:
        fn()
    except Exception:  # noqa: BLE001
        rec(group, name, {}, err=traceback.format_exc())


SIM = {"facility": "북서울미술관", "period": "2027년 11월 13일~2027년 12월 26일", "closed": "월요일, 화요일, 12월 25일",
       "goal": "30대 40대 3만명", "program_name": "미디어아트 체험전", "fee": "무료", "interview": False}
ENVELOPE = {"ok", "api_version", "model_version", "status", "elapsed_sec", "warnings", "result"}

# ------------------------------------------------------------------ A
h = whatif.health()
rec("A 파이썬 API", "health", {"ok": h["ok"], "strict_json": strict(h), "no_key_values": "AIza" not in json.dumps(h) and "sk-" not in json.dumps(h)})
w = whatif.warmup()
rec("A 파이썬 API", "warmup", {"ok": w["ok"]}, {"sec": w["elapsed_sec"]})


def a_sim():
    t = time.time()
    r = whatif.run(SIM)
    res = r.get("result") or {}
    rec("A 파이썬 API", "COMPLETED (완전 시뮬레이션)", {
        "ok": r["ok"], "status": r["status"] == "COMPLETED", "envelope": set(r) == ENVELOPE, "strict_json": strict(r),
        "blocks": all(k in res for k in ("simulation", "goal_probability", "best_windows", "duration_options", "decision_card",
                                         "recommended_plan", "report", "parsed_input", "notices")),
        "rec_ok": res.get("recommended_plan", {}).get("status") == "COMPLETED",
        "interview_off": "interview" not in res}, {"sec": round(time.time() - t, 1)})


case("A 파이썬 API", "COMPLETED", a_sim)
for name, req, st in [("참고 추정", {"facility": "서울역사박물관", "period": "2027.1.12~2027.2.21", "closed": "월요일", "goal": "20대", "interview": False}, "REFERENCE_ESTIMATE"),
                      ("공연장", {"facility": "마포아트센터", "period": "2027.12.1~2027.12.31", "interview": False}, "SCALE_BENCHMARK"),
                      ("LG 진단만", {"facility": "예술의전당", "period": "2027.7.1~2027.8.31", "interview": False}, "UNSUPPORTED"),
                      ("입력 오류(모호한 이름)", {"facility": "미술관", "period": "2027.7.1~2027.8.31"}, "INVALID_INPUT"),
                      ("입력 오류(날짜 역전)", {"facility": "북서울미술관", "period": "2027.8.31~2027.7.1"}, "INVALID_INPUT")]:
    def f(name=name, req=req, st=st):
        r = whatif.run(req)
        ck = {"ok": r["ok"], "status": r.get("status") == st, "strict_json": strict(r), "envelope": set(r) == ENVELOPE}
        if st == "INVALID_INPUT":
            ck["reason_korean"] = any("가" <= ch <= "힣" for ch in (r["result"].get("reason") or ""))
        rec("A 파이썬 API", name, ck)
    case("A 파이썬 API", name, f)

# ------------------------------------------------------------------ B
BAD = [("본문이 객체가 아님", ["북서울미술관"]), ("facility 누락", {"period": "2027.7.1~2027.8.31"}),
       ("period 누락", {"facility": "북서울미술관"}), ("빈 문자열", {"facility": " ", "period": "2027.7.1~2027.8.31"}),
       ("형식 오류(숫자)", {"facility": "북서울미술관", "period": 20270701}),
       ("interview 형식", {"facility": "북서울미술관", "period": "2027.7.1~2027.8.31", "interview": "yes"}),
       ("n_personas 범위", {"facility": "북서울미술관", "period": "2027.7.1~2027.8.31", "n_personas": 100}),
       ("n_personas bool", {"facility": "북서울미술관", "period": "2027.7.1~2027.8.31", "n_personas": True}),
       ("너무 긴 입력", {"facility": "북" * 2000, "period": "2027.7.1~2027.8.31"})]
for name, req in BAD:
    def f(name=name, req=req):
        r = whatif.run(req)
        rec("B 요청 검증", name, {"not_ok": r["ok"] is False, "code": r.get("error", {}).get("code") == "BAD_REQUEST",
                                 "korean_message": any("가" <= ch <= "힣" for ch in r.get("error", {}).get("message", "")), "strict_json": strict(r)})
    case("B 요청 검증", name, f)


def b_unknown():
    r = whatif.run({"facility": "마포아트센터", "period": "2027.12.1~2027.12.31", "foo": 1, "interview": False})
    rec("B 요청 검증", "알 수 없는 항목은 경고만", {"ok": r["ok"], "warning": any("foo" in x for x in r["warnings"])})


def b_json():
    r = json.loads(whatif.run_json("{facility: 북서울"))
    rec("B 요청 검증", "잘못된 JSON 문자열", {"not_ok": r["ok"] is False, "code": r["error"]["code"] == "BAD_REQUEST"})


def b_null():
    r = whatif.run({"facility": "마포아트센터", "period": "2027.12.1~2027.12.31", "goal": None, "closed": None, "interview": False})
    rec("B 요청 검증", "선택 항목 null 허용", {"ok": r["ok"], "status": r["status"] == "SCALE_BENCHMARK"})


case("B 요청 검증", "unknown", b_unknown)
case("B 요청 검증", "json", b_json)
case("B 요청 검증", "null", b_null)


# ------------------------------------------------------------------ C
def c_concurrent():
    reqs = [SIM, {"facility": "국립중앙박물관", "period": "2027.7.1~2027.8.31", "interview": False},
            {"facility": "서울역사박물관", "period": "2027.1.12~2027.2.21", "closed": "월요일", "interview": False},
            {"facility": "마포아트센터", "period": "2027.12.1~2027.12.31", "interview": False}]
    seq = [whatif.run(r) for r in reqs]
    out = [None] * len(reqs)
    ths = [threading.Thread(target=lambda i=i: out.__setitem__(i, whatif.run(reqs[i]))) for i in range(len(reqs))]
    t = time.time()
    [th.start() for th in ths]
    [th.join() for th in ths]
    strip = lambda r: json.dumps({k: v for k, v in r["result"].items()}, ensure_ascii=False, sort_keys=False)
    rec("C 동시 요청", "스레드 4개 동시 호출", {"all_ok": all(o and o["ok"] for o in out),
                                           "same_as_sequential": all(strip(a) == strip(b) for a, b in zip(seq, out))},
        {"sec": round(time.time() - t, 1)})


case("C 동시 요청", "concurrent", c_concurrent)


# ------------------------------------------------------------------ D
def cli(args, stdin=None, env=None):
    p = subprocess.run([PY, "-X", "utf8", str(BASE / "scripts" / "cli.py"), *args], input=stdin, capture_output=True, cwd=str(BASE),
                       env={**os.environ, **(env or {})}, timeout=600, encoding="utf-8")
    return p.returncode, p.stdout, p.stderr


def d_cli():
    req = json.dumps({"facility": "마포아트센터", "period": "2027.12.1~2027.12.31", "interview": False}, ensure_ascii=False)
    code, out, _ = cli(["run", req])
    r = json.loads(out)
    rec("D 명령줄", "run (인자)", {"exit0": code == 0, "stdout_json_only": out.strip().startswith("{") and out.strip().endswith("}"),
                                 "ok": r["ok"], "status": r["status"] == "SCALE_BENCHMARK"})
    code, out, _ = cli(["run"], stdin=req)
    rec("D 명령줄", "run (표준입력)", {"exit0": code == 0, "ok": json.loads(out)["ok"]})
    code, out, _ = cli(["run", '{"period": "x"}'])
    rec("D 명령줄", "run 잘못된 요청 → 종료 코드 1", {"exit1": code == 1, "bad_request": json.loads(out)["error"]["code"] == "BAD_REQUEST"})
    code, out, _ = cli(["health"])
    rec("D 명령줄", "health", {"exit0": code == 0, "ok": json.loads(out)["ok"]})
    code, out, _ = cli([])
    rec("D 명령줄", "사용법 오류 → 종료 코드 2", {"exit2": code == 2, "stdout_empty": out.strip() == ""})


case("D 명령줄", "cli", d_cli)


# ------------------------------------------------------------------ E
def http(method, url, body=None, raw=None):
    data = raw if raw is not None else (json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None)
    req = urllib.request.Request(url, data=data, method=method, headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=600) as r:
            return r.status, json.loads(r.read().decode("utf-8") or "{}")
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode("utf-8") or "{}")


def e_http():
    from whatif.server import make_server
    srv = make_server("127.0.0.1", 0)
    port = srv.server_address[1]
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    u = f"http://127.0.0.1:{port}"
    s, b = http("GET", u + "/health")
    rec("E HTTP 서버", "GET /health", {"200": s == 200, "ok": b["ok"]})
    s, b = http("POST", u + "/simulate", {"facility": "서울역사박물관", "period": "2027.1.12~2027.2.21", "closed": "월요일", "interview": False})
    rec("E HTTP 서버", "POST /simulate", {"200": s == 200, "ok": b["ok"], "status": b.get("status") == "REFERENCE_ESTIMATE", "strict_json": strict(b)})
    s, b = http("POST", u + "/simulate", {"facility": "미술관", "period": "2027.7.1~2027.8.31"})
    rec("E HTTP 서버", "POST /simulate 입력 오류 → 200 + INVALID_INPUT", {"200": s == 200, "invalid": b.get("status") == "INVALID_INPUT"})
    s, b = http("POST", u + "/simulate", {"period": "2027.7.1~2027.8.31"})
    rec("E HTTP 서버", "POST /simulate 필수값 누락 → 400", {"400": s == 400, "code": b["error"]["code"] == "BAD_REQUEST"})
    s, b = http("POST", u + "/simulate", raw=b"{not json")
    rec("E HTTP 서버", "잘못된 JSON → 400", {"400": s == 400})
    s, b = http("POST", u + "/simulate", raw=b'{"facility":"' + b"a" * 70000 + b'"}')
    rec("E HTTP 서버", "본문 과대 → 413", {"413": s == 413})
    s, b = http("GET", u + "/nope")
    rec("E HTTP 서버", "없는 경로 → 404", {"404": s == 404})
    s, b = http("GET", u + "/jobs/unknown")
    rec("E HTTP 서버", "없는 작업 → 404", {"404": s == 404})
    s, b = http("POST", u + "/jobs", {"facility": "x"})
    rec("E HTTP 서버", "POST /jobs 잘못된 요청 → 400", {"400": s == 400})
    s1, j1 = http("POST", u + "/jobs", SIM)
    s2, j2 = http("POST", u + "/jobs", {"facility": "마포아트센터", "period": "2027.12.1~2027.12.31", "interview": False})
    states = set()
    t = time.time()
    done = {}
    while time.time() - t < 600 and len(done) < 2:
        for jid in (j1["job_id"], j2["job_id"]):
            s, b = http("GET", f"{u}/jobs/{jid}")
            states.add(b["status"])
            if b["status"] == "done":
                done[jid] = b
        time.sleep(1)
    rec("E HTTP 서버", "POST /jobs → 202, 조회 → done (2건 순차 처리)", {
        "202": s1 == 202 and s2 == 202, "both_done": len(done) == 2,
        "responses_ok": all(d["response"]["ok"] for d in done.values()),
        "first_status": done.get(j1["job_id"], {}).get("response", {}).get("status") == "COMPLETED"},
        {"states_seen": sorted(states), "sec": round(time.time() - t, 1)})
    srv.shutdown()


case("E HTTP 서버", "http", e_http)


# ------------------------------------------------------------------ F, G
def f_nokey():
    req = json.dumps({**SIM, "interview": True}, ensure_ascii=False)
    code, out, err = cli(["run", req], env={"GEMINI_API_KEY": "", "OPENAI_API_KEY": "", "WHATIF_ENV_FILE": str(BASE / "no_such.env")})
    r = json.loads(out)
    iv = r["result"].get("interview") or {}
    rec("F 키 없는 서버", "인터뷰만 UNAVAILABLE", {"ok": r["ok"], "status": r["status"] == "COMPLETED",
                                              "interview_unavailable": iv.get("status") == "UNAVAILABLE",
                                              "no_mock_answers": not iv.get("answers"), "reason_mentions_key": "API 키" in (iv.get("reason") or ""),
                                              "rec_ok": r["result"]["recommended_plan"]["status"] == "COMPLETED"})


def g_key():
    r = whatif.run({"facility": "북서울미술관", "period": "2026년 11월 14일~2026년 12월 27일", "closed": "월요일, 화요일, 12월 25일",
                    "goal": "30대 40대 3만명", "program_name": "미디어아트 체험전", "description": "미디어아트와 사운드 설치 중심의 체험형 전시",
                    "fee": "무료", "interview": True, "n_personas": 8})
    iv = r["result"].get("interview") or {}
    rec("G 키 있는 서버", "인터뷰 COMPLETED", {"ok": r["ok"], "interview_completed": iv.get("status") == "COMPLETED",
                                            "answer_check": (iv.get("summary") or {}).get("answer_check", {}).get("passed") == iv.get("n_personas"),
                                            "strict_json": strict(r)}, {"provider": iv.get("provider"), "sec": r.get("elapsed_sec")})


case("F 키 없는 서버", "nokey", f_nokey)
if whatif.health()["interview_ready"]:
    case("G 키 있는 서버", "key", g_key)

n_ok = sum(r["ok"] for r in ROWS)
C.REPORTS.mkdir(parents=True, exist_ok=True)
(C.REPORTS / "test_api.json").write_text(json.dumps({"pass": n_ok, "cases": len(ROWS), "rows": ROWS}, ensure_ascii=False, indent=1, default=str), encoding="utf-8")
print(f"\n{n_ok}/{len(ROWS)} PASS")
