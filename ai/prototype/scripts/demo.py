"""What-if U+ AI 프로토타입 — 시연 실행 스크립트.

  python -X utf8 scripts/demo.py              # 5개 시연 시나리오 (가상인터뷰 포함)
  python -X utf8 scripts/demo.py --fast       # 가상인터뷰 없이 (시나리오당 약 15초)
  python -X utf8 scripts/demo.py --only 1     # 1번 시나리오만

결과: output/<번호>_<시설>.md (보고서), output/<번호>_<시설>.json (백엔드가 받는 응답과 같은 형식: ok, status, result ...)
같은 입력을 다시 실행하면 가상인터뷰는 저장된 응답(runtime/interview_cache)을 재사용해 즉시 나온다.
"""
from __future__ import annotations

import json
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "src"))
import whatif  # noqa: E402,F401  (sets up module paths)
from whatif import config as WCFG  # noqa: E402

SCENARIOS = [
    ("완전 시뮬레이션 — 목표 미달 → 추천 기획안",
     dict(facility="북서울미술관", period="2027년 11월 13일~2027년 12월 26일", closed="월요일, 화요일, 12월 25일",
          goal="30대 40대 3만명", program_name="미디어아트 체험전",
          description="미디어아트와 사운드 설치 중심의 체험형 전시", fee="무료")),
    ("완전 시뮬레이션 — 현재안이 이미 좋은 경우",
     dict(facility="국립중앙박물관", period="2027년 7월 1일~2027년 8월 31일", closed="", goal="관람객 최대",
          program_name="여름 특별전: 고대 지중해 문명", description="해외 박물관 소장 유물 200여 점을 소개하는 유료 특별전",
          fee="유료(성인 18,000원)")),
    ("완전 시뮬레이션 — 목표 인원과 명절 휴관",
     dict(facility="서울시립미술관 서소문본관", period="2027년 1월 12일~2027년 2월 21일", closed="월요일, 설날",
          goal="관람객 12만명", program_name="겨울 기획전", fee="무료")),
    ("참고 추정 — 일별 데이터가 없는 박물관",
     dict(facility="서울역사박물관", period="2027년 1월 12일~2027년 2월 21일", closed="월요일", goal="20대",
          program_name="서울 근대 생활사 특별전", fee="무료")),
    ("공연장 — KOPIS 예매 실적 기반 벤치마크",
     dict(facility="마포아트센터", period="2027년 12월 1일~2027년 12월 31일", closed="월요일", goal="")),
]


def main():
    fast = "--fast" in sys.argv
    only = int(sys.argv[sys.argv.index("--only") + 1]) if "--only" in sys.argv else None
    out_dir = WCFG.BASE / "output"
    out_dir.mkdir(exist_ok=True)
    for i, (title, kw) in enumerate(SCENARIOS, 1):
        if only and i != only:
            continue
        t = time.time()
        resp = whatif.run({**kw, "interview": not fast})       # same API and response envelope the backend uses
        o = resp.get("result") or {"status": "ERROR", "reason": str(resp.get("error"))}
        sec = time.time() - t
        name = f"{i}_{kw['facility'].replace(' ', '')}"
        (out_dir / f"{name}.md").write_text(f"<!-- {title} -->\n" + o.get("report", {}).get("text", o.get("reason", "")), encoding="utf-8")
        (out_dir / f"{name}.json").write_text(json.dumps(resp, ensure_ascii=False, indent=1), encoding="utf-8")
        rp = o.get("recommended_plan") or {}
        print(f"[{i}] {title}\n    상태 {o['status']} · 추천: {rp.get('verdict', '-')} · 인터뷰: {(o.get('interview') or {}).get('status', '끔')}"
              f" · {sec:.0f}초 → output/{name}.md")


if __name__ == "__main__":
    main()
