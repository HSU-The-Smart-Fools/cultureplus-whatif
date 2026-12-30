"""채택안(2026-11-27) 단독 점검.

  python -X utf8 tests/test_adopted_v2.py
LG 파생 자산(assets/data/lgu_adopted_*)이 없으면 그 항목은 건너뛴다. 모델까지 돌리려면 WHATIF_ADOPTED_PYTHON(작업자 가상환경)을 지정한다.
외부 LLM 은 부르지 않는다(WHATIF_ADOPTED_LABEL_LLM=0, WHATIF_SIMILAR_LLM=0, WHATIF_LLM_PROVIDER=mock).
"""
import os
import sys
import unittest
from pathlib import Path

BASE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(BASE / "src"))
for k, v in (("WHATIF_ADOPTED_LABEL_LLM", "0"), ("WHATIF_SIMILAR_LLM", "0"), ("WHATIF_LLM_PROVIDER", "mock")):
    os.environ.setdefault(k, v)
from whatif import config as C  # noqa: E402
C.setup()
from whatif.adopted import catalog, features, forecast, interview_split, schedule  # noqa: E402
from whatif.adopted.service import _weekly  # noqa: E402

ASSETS = (C.DATA / "lgu_adopted_profile.parquet").exists() and (C.EVIDENCE / "adopted_meta.json").exists()


class Catalog(unittest.TestCase):
    def test_facility(self):
        self.assertEqual(catalog.parse_facility("예술의전당"), "SAC")
        self.assertEqual(catalog.parse_facility("국중박"), "NMK")
        self.assertEqual(catalog.parse_facility("세종문화회관"), "SEJONG")
        self.assertIsNone(catalog.parse_facility("세종문화회관 미술관"))
        self.assertIsNone(catalog.parse_facility("북서울미술관"))

    @unittest.skipUnless(ASSETS, "채택 자산 없음")
    def test_venue(self):
        self.assertEqual(catalog.resolve_venue("SAC", "콘서트홀", "PERFORMANCE")["venue"], "콘서트홀")
        self.assertEqual(catalog.resolve_venue("SAC", "예술의전당 IBK기업은행 챔버홀", None)["venue"], "IBK기업은행챔버홀")
        self.assertIsNone(catalog.resolve_venue("SAC", None, "PERFORMANCE"))
        self.assertEqual(catalog.resolve_venue("NMK", None, "PERFORMANCE")["venue"], "극장 용")
        self.assertEqual(catalog.resolve_venue("NMK", None, "EXHIBITION")["kind"], "전시")


class Pieces(unittest.TestCase):
    def test_slot_and_days(self):
        self.assertEqual(features.time_slot("19:30~21:30", "공연")[0], "오후")
        self.assertEqual(features.time_slot("10:00~16:00", "공연")[0], "오전·오후")
        self.assertEqual(features.time_slot(None, "전시")[0], "오전·오후")
        op = features.operating_days("2027-06-01", "2027-06-14", ["TUE", "WED", "THU", "FRI", "SAT", "SUN"], ["2027-06-06"])
        self.assertEqual(len(op), 11)

    def test_weekly_sums(self):
        op = features.operating_days("2027-06-01", "2027-06-20", ["TUE", "WED", "THU", "FRI", "SAT", "SUN"], [])
        w = _weekly("2027-06-01", "2027-06-20", op, 23120)
        self.assertEqual(sum(x["with_program"] for x in w), 23120)
        self.assertTrue(all(x["with_program"] % 10 == 0 and x["baseline"] == 0 for x in w))

    @unittest.skipUnless(ASSETS, "채택 자산 없음")
    def test_forecast(self):
        import numpy as np
        q = list(np.log1p(np.linspace(500, 2000, 99)))
        s = forecast.summarize(q, 1, 1500)
        self.assertTrue(s["range_80"][0] <= s["visitors"] <= s["range_80"][1])
        self.assertTrue(1 <= s["goal"]["probability_pct"] <= 99)
        self.assertEqual(s["visitors"] % 10, 0)

    def test_schedule_candidates(self):
        self.assertEqual(schedule.candidates("2027-06-01", "2027-06-03", ["MON"], []), [])
        c = schedule.candidates("2027-06-01", "2027-06-30", ["TUE", "WED", "THU", "FRI", "SAT", "SUN"], [])
        self.assertTrue(c[0]["current"] and len(c) == 8)

    def test_interview_split(self):
        iv = {"status": "COMPLETED", "answers": [{"age": "30대", "sex": "여성", "intent": "가겠다", "interest": 5, "comment": "좋아요", "when": "주말 낮"},
                                                 {"age": "50대", "sex": "남성", "intent": "안 가겠다", "interest": 1, "comment": "멀어요", "barrier": "거리"}],
              "non_visitor_panel": {"answers": []}}
        s = interview_split.split(iv)
        self.assertEqual(len(s["positive"]), 1); self.assertEqual(len(s["negative"]), 1)
        self.assertNotIn("%", str(s["positive"]) + str(s["negative"]))


@unittest.skipUnless(ASSETS and os.getenv("WHATIF_ADOPTED_PYTHON"), "작업자 가상환경(WHATIF_ADOPTED_PYTHON) 없음")
class EndToEnd(unittest.TestCase):
    def test_sac(self):
        from whatif import api
        r = api.run({"facility": "예술의전당", "venue": "콘서트홀", "event_type": "PERFORMANCE", "period": "2027.5.10~2027.5.10",
                     "program_name": "교향곡 연주회", "goal_visitors": 2000, "interview": False})
        self.assertTrue(r["ok"]); res = r["result"]; a = res["adopted"]
        self.assertEqual(res["status"], "COMPLETED")
        self.assertEqual(res["simulation"]["summary"]["baseline_visitors"], 0)
        self.assertEqual(res["program_attendance"]["predicted"], res["simulation"]["summary"]["with_program_visitors"])
        for k in ("forecast", "similar_cases", "schedule_design", "audience_fit", "interview_split"):
            self.assertIn(k, a)
        self.assertIn("goal", a["forecast"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
