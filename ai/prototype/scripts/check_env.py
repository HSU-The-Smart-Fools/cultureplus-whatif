"""배포 전 환경 점검: 파이썬·라이브러리 버전, 실행 데이터 파일, 모델 로드, runtime 쓰기 권한, 인터뷰 키 설정 여부.

  python -X utf8 scripts/check_env.py            # 점검만
  python -X utf8 scripts/check_env.py --warmup   # 점검 + 실제 계산 1회 (약 30초)
종료 코드 0 = 준비 완료, 1 = 문제 있음 (무엇이 문제인지 출력)
"""
from __future__ import annotations

import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "src"))
import whatif  # noqa: E402
from whatif import config as WCFG  # noqa: E402  (local paths are shown here only, never in /health)


def main() -> int:
    h = whatif.health()
    c = h["checks"]
    line = lambda ok, text: print(("  [OK]   " if ok else "  [문제] ") + text)
    print(f"What-if U+ AI 모듈 v{h['model_version']} (API {h['api_version']}) 환경 점검")
    line(c["python"]["match"], f"Python {c['python']['version']} (필요: 3.11.x)")
    for m, v in c["libraries"].items():
        line(v["match"], f"{m} {v['version']} (필요: {v['expected']})")
    line(c["data_files"]["ok"], f"실행 데이터 {WCFG.DATA} " + ", ".join(f"{k} {'있음' if ok else '없음'}" for k, ok in c["data_files"]["files"].items()))
    lg_missing = [p.name for p in WCFG.LGU_PRIVATE_FILES if not c["data_files"]["files"].get(p.name)]
    if lg_missing:
        print(f"         → LG 집계 파일 {len(lg_missing)}개 없음: git에 올리지 않는 비공개 파일입니다. "
              "담당자에게 받아 assets/data/ 에 넣으세요 (README 5절).")
    line(c["assets"]["ok"], "assets (data, models, evidence)")
    line(c["model_load"]["ok"], "모델 로드" + ("" if c["model_load"]["ok"] else f" — {c['model_load'].get('error')}"))
    line(c["runtime_writable"]["ok"], f"runtime 쓰기 권한 {WCFG.RUNTIME}")
    li = c["interview_llm"]
    line(li["ok"], f"가상인터뷰 키: Gemini {'설정됨' if li['gemini_key_set'] else '없음'}, OpenAI 자동 대체 {'켜짐' if os.getenv('WHATIF_LLM_FALLBACK', 'none').lower().startswith('openai') and li['openai_key_set'] else '꺼짐'}"
                   + ("" if li["ok"] else " — 인터뷰만 UNAVAILABLE, 나머지 기능은 정상"))
    if "--warmup" in sys.argv:
        w = whatif.warmup()
        line(w["ok"], f"실제 계산 확인 {w['checked']} ({w['elapsed_sec']}초)")
        h["ok"] = h["ok"] and w["ok"]
    print("결과:", "준비 완료" if h["ok"] else "문제 있음 — 위 [문제] 항목을 확인하세요")
    return 0 if h["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
