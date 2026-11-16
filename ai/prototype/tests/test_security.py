"""보안 점검 (v3.2): LLM 오류 원문 미노출, OpenAI 자동 대체 기본 꺼짐, /health 경로·키 미노출, 저장소 내 키 문자열 없음.

  python -X utf8 tests/test_security.py
실제 LLM은 호출하지 않습니다(가짜 예외로 시험). 실행 중 파일은 임시 runtime 폴더에만 씁니다.
"""
from __future__ import annotations

import json
import os
import re
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
os.environ["WHATIF_RUNTIME_DIR"] = tempfile.mkdtemp(prefix="whatif_sec_")
sys.path.insert(0, str(ROOT / "src"))
import whatif  # noqa: E402
from whatif import config as WCFG  # noqa: E402
import persona_interview as PI  # noqa: E402
import service as S  # noqa: E402

results = []


def check(cond: bool, name: str) -> None:
    results.append(bool(cond))
    print(("PASS " if cond else "FAIL ") + name)


# 1) LLM error text never reaches the response (only a category + error id)
FAKE = "sk-proj-ABCD****************************WXYZ"
cases = [(RuntimeError(f"openai HTTP 401: b'Incorrect API key provided: {FAKE}'"), "인증 오류"),
         (PI.QuotaExceeded("gemini daily/plan quota exceeded"), "사용 한도 초과"),
         (PI.BudgetExceeded("budget"), "예산 한도"),
         (RuntimeError("gemini HTTP 503: b'overloaded'"), "일시 장애"),
         (RuntimeError("gemini network error: <urlopen error timed out>"), "네트워크 오류")]
saved = os.environ.get("WHATIF_LLM_PROVIDER")
os.environ["WHATIF_LLM_PROVIDER"] = "mock"   # bypass the no-key short-circuit so the exception path runs
for exc, want in cases:
    def boom(exc=exc):
        raise exc
    r = S._safe_interview(boom)
    leak = any(s in r["reason"] for s in ("sk-", "WXYZ", "HTTP", "Incorrect", "urlopen"))
    check(r["status"] == "UNAVAILABLE" and want in r["reason"] and not leak and r.get("error_id"),
          f"인터뷰 오류 → 분류만 응답 ({want})")
log = (WCFG.LOGS / "interview_errors.log").read_text(encoding="utf-8")
check("Incorrect API key" in log, "오류 원문은 서버 로그에만 기록")
if saved is None:
    os.environ.pop("WHATIF_LLM_PROVIDER", None)
else:
    os.environ["WHATIF_LLM_PROVIDER"] = saved

# 2) OpenAI fallback is OFF by default, even when OPENAI_API_KEY exists
fb_saved = os.environ.pop("WHATIF_LLM_FALLBACK", None)
key_saved = os.environ.get("OPENAI_API_KEY")
os.environ["OPENAI_API_KEY"] = key_saved or "dummy-not-a-key"
llm = PI.LLM(provider="gemini")
calls = []


def quota(*a, **k):
    calls.append(llm.provider)
    raise PI.QuotaExceeded("gemini daily/plan quota exceeded")


llm._call = quota
try:
    llm.json("s", f"security-test-{os.getpid()}", 0.0, "security_test")
    check(False, "OpenAI 자동 대체 기본 꺼짐")
except PI.QuotaExceeded:
    check(llm.provider == "gemini" and llm.fallback_from is None and calls == ["gemini"], "OpenAI 자동 대체 기본 꺼짐")
if key_saved is None:
    os.environ.pop("OPENAI_API_KEY", None)
if fb_saved is not None:
    os.environ["WHATIF_LLM_FALLBACK"] = fb_saved

# 3) /health exposes no paths and no key values
h = json.dumps(whatif.health(), ensure_ascii=False)
check('"dir"' not in h and "Users" not in h and not re.search(r"[A-Za-z]:\\\\", h), "/health 응답에 서버 경로 없음")
secrets = [v for k, v in os.environ.items() if k.endswith("_API_KEY") and v and len(v) >= 8]
check(not any(s in h for s in secrets), "/health 응답에 키 값 없음")

# 4) no key-like strings anywhere in the shipped folder
pat = re.compile(r"(sk-[A-Za-z0-9_-]{20,}|AIza[0-9A-Za-z_-]{30,})")
hits = []
for p in ROOT.rglob("*"):
    if p.is_file() and p.suffix in {".py", ".md", ".json", ".html", ".txt", ".toml", ".example", ".csv"} and "__pycache__" not in p.parts:
        if p.name == "test_security.py":
            continue
        try:
            if pat.search(p.read_text(encoding="utf-8", errors="ignore")):
                hits.append(str(p.relative_to(ROOT)))
        except OSError:
            pass
check(not hits and not (ROOT / ".env").exists(), "폴더 안에 키 문자열·.env 없음" + (f" {hits[:3]}" if hits else ""))

print(f"\n{sum(results)}/{len(results)} PASS")
sys.exit(0 if all(results) else 1)
