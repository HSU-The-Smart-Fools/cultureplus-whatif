"""흥행 잠재력 등급의 시간 상한: LLM 이 느리거나 실패해도 예측(/simulate)을 붙잡지 않는다. LLM·네트워크 호출 없음.

  python -X utf8 tests/test_potential_timeout.py
"""
import os
import sys
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "src"))
import whatif.config  # noqa: E402,F401  (internal module paths)
import persona_interview as PI  # noqa: E402
from whatif.simulator import potential as POT  # noqa: E402


class FakeLLM:
    provider, meaningful = "openai", True
    mode = "fast"

    def json(self, system, user, temperature=0.7, tag=""):
        if FakeLLM.mode == "slow":
            time.sleep(30)
        if FakeLLM.mode == "fail":
            raise RuntimeError("openai network error")
        return {"recognition": 2, "blockbuster": 2}


class PotentialTimeoutTest(unittest.TestCase):
    def setUp(self):
        self._llm, PI.LLM = PI.LLM, FakeLLM
        os.environ["WHATIF_POTENTIAL"], os.environ["WHATIF_POTENTIAL_TIMEOUT"] = "1", "1"

    def tearDown(self):
        PI.LLM = self._llm
        os.environ.pop("WHATIF_POTENTIAL", None)
        os.environ.pop("WHATIF_POTENTIAL_TIMEOUT", None)

    def test_fast_llm_grades_high(self):
        FakeLLM.mode = "fast"
        g = POT.grade("루브르 특별전", None, "국립중앙박물관")
        self.assertEqual((g["high"], g["runs"]), (True, 3))

    def test_slow_llm_is_dropped_within_limit(self):
        FakeLLM.mode = "slow"
        t = time.monotonic()
        self.assertIsNone(POT.grade("느린 응답 특별전", None, "국립중앙박물관"))
        self.assertLess(time.monotonic() - t, 3.0)

    def test_failing_llm_is_skipped(self):
        FakeLLM.mode = "fail"
        self.assertIsNone(POT.grade("실패 응답 특별전", None, "국립중앙박물관"))


if __name__ == "__main__":
    unittest.main()
