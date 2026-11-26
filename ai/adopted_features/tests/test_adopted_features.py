"""확정 기능 묶음 단독 점검 (서비스와 연결하지 않음, LLM 호출 없음).

  python -X utf8 ai/adopted_features/tests/test_adopted_features.py
필요: ai/prototype 실행 자료(assets/data, LG 집계 lgu_dow 포함), Python 3.11 + ai/prototype/requirements.txt
"""
from __future__ import annotations

import json
import os
import sys
from pathlib import Path

os.environ.setdefault("WHATIF_LLM_PROVIDER", "mock")
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "prototype" / "src")); sys.path.insert(0, str(ROOT / "adopted_features"))
from whatif import config as C  # noqa: E402

C.setup()
from adopted import final  # noqa: E402
from adopted.facmodel import facility  # noqa: E402

checks = []


def ok(name, cond, detail=""):
    checks.append(bool(cond)); print(("PASS " if cond else "FAIL ") + name, detail)


def main():
    cases = [("NMK", "우리가 인디언으로 알던 사람들", "2024-06-18", "2024-10-09", dict(closed_dates=["2024-09-17"]), 19.9),
             ("SAC", "실종법칙", "2024-04-10", "2024-05-12", dict(venue="자유소극장", n_sessions=34), -0.8)]
    for key, title, s, e, kw, lab in cases:
        o = final.build(key, title, s, e, **kw); f = o["features"]
        ok(f"{key} 오류 없음", not o["errors"], json.dumps(o["errors"], ensure_ascii=False)[:200])
        act = facility(key).actual(s, e); p = facility(key).predict(act.index, int(s[:4])); err = (p.sum() / act.sum() - 1) * 100
        ok(f"{key} 예상 시설 방문량 실험실 재현", abs(err - lab) <= 3, f"{err:.1f}% (실험실 {lab}%)")
        ok(f"{key} 의미 표기(시설 전체)", "참여 인원이 아님" in f["expected_visitors"].get("meaning", ""))
        ok(f"{key} 붐비는 날(시간대 표 없음)", f["busy_days"]["status"] == "OK" and "timeslot_by_weekday" not in f["busy_days"])
        ok(f"{key} 시작 시기 + 그 시기 과거 프로그램", f["start_timing"]["status"] == "OK" and "past_programs_then" in f["start_timing"]["top"][0])
        ok(f"{key} 목표 판정 규칙", (f["goal_level"]["status"] == "HOLD") if key == "NMK" else f["goal_level"].get("level") in ("높음", "반반", "낮음"))
        sc = o["similar_cases"]
        ok(f"{key} 비슷한 과거 사례", sc["status"] == "OK" and sc["cases"] and all(c["start_date"] < s for c in sc["cases"]), sc["cases"][0]["title"] if sc.get("cases") else "")
        ids = [d["id"] for d in o["decision_points"]]
        ok(f"{key} 결정 포인트", {"scale", "timing", "duration", "busy", "goal", "cases"} <= set(ids), ",".join(ids))
        ok(f"{key} 제거 기능 출력 없음", not ({"weekday_share", "recommend_start", "promotion_districts", "region_distribution", "program_participants"} & set(f)))
    print(f"{sum(checks)}/{len(checks)} 통과"); return 0 if all(checks) else 1


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8"); sys.exit(main())
