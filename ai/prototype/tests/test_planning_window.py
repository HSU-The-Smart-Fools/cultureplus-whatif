"""Planning-range regression; no private data or LLM calls."""
import unittest
from datetime import date
import whatif.config  # configures the existing internal module paths
from service import planning_window

class PlanningWindowTest(unittest.TestCase):
    def test_current_twelve_months(self):
        self.assertEqual((date(2026,11,19),date(2027,11,18)),planning_window(date(2026,11,18)))
    def test_leap_day(self):
        self.assertEqual((date(2028,3,1),date(2028,12,31)),planning_window(date(2028,2,29)))

if __name__ == '__main__':
    unittest.main()
