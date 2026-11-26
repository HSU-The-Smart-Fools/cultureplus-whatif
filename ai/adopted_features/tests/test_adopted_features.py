"""채택 기능 폴더 단독 점검 (서비스와 연결하지 않음). LLM 호출 없음.

  python -X utf8 ai/adopted_features/tests/test_adopted_features.py
필요: ai/prototype 실행 자료(assets/data, LG 집계 lgu_* 포함), Python 3.11 + ai/prototype/requirements.txt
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
import pandas as pd  # noqa: E402

from adopted import extra, features as F  # noqa: E402
from adopted.facmodel import facility  # noqa: E402

checks = []


def ok(name, cond, detail=""):
    checks.append(bool(cond)); print(("PASS " if cond else "FAIL ") + name, detail)


def main():
    for key, s, e, lab in (("NMK", "2024-06-18", "2024-10-09", 19.9), ("SAC", "2024-04-10", "2024-05-12", -0.8)):
        s, e = pd.Timestamp(s), pd.Timestamp(e); Fm = facility(key); act = Fm.actual(s, e); p = Fm.predict(act.index, s.year)
        err = (p.sum() / act.sum() - 1) * 100
        ok(f"{key} ① 실험실 재현", abs(err - lab) <= 3, f"{err:.1f}% (실험실 {lab}%)")
        days = pd.date_range(s, e); of = lambda idx: pd.DatetimeIndex(list(idx))  # noqa: E731
        ev, pp = F.expected(key, s, e, days)
        ok(f"{key} ③ 기간 비교", len(F.duration(key, s, e, float(pp.sum()), of)) >= 2)
        ok(f"{key} ⑥ 목표 3단계", F.goal_level(key, float(pp.sum()), None, ev["last_year_same_period"]).get("level") in ("높음", "반반", "낮음"))
        x = extra.run(key, s, e, of)
        ok(f"{key} 시작 시기 비교", x["start_timing"]["status"] == "OK" and len(x["start_timing"]["top"]) == 3, json.dumps(x["recommend_start"].get("message"), ensure_ascii=False))
        ok(f"{key} 요일 비중 합 100%", abs(sum(r["share_pct"] for r in x["weekday_share"]["rows"]) - 100) < 1, x["weekday_share"]["basis"])
    print(f"{sum(checks)}/{len(checks)} 통과"); return 0 if all(checks) else 1


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8"); sys.exit(main())
