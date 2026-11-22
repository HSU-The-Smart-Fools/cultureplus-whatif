"""Run against the AI API with the shipped models and the mock interview provider."""
import os
import sys
from pathlib import Path

os.environ["WHATIF_LLM_PROVIDER"] = "mock"
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))
import whatif


def test_demo_result_scopes():
    for facility in ("북서울미술관", "서울시립 미술아카이브", "남서울미술관", "국립중앙박물관", "서소문본관"):
        request = dict(facility=facility, period="2026.12.1~2026.12.13", interview=False,
                       goal="관람객 10000명", include_program_attendance=True)
        response = whatif.run(request)
        assert response.get("status") == "COMPLETED", (facility, response.get("error"))
        result = response["result"]
        attendance = result["program_attendance"]
        recommendation = result["recommended_plan"]
        current = recommendation["result"]["current"]
        assert current["participants"] == attendance["predicted"] == result["goal_probability"]["predicted"]
        assert current["participants"] == result["best_windows"]["current"]["value"]
        assert current["participants"] == result["duration_options"]["current"]["visitors"]
        assert result["best_windows"]["objective"] == "program_participants"
        assert result["duration_options"]["what"] == "전시 참여자"
        assert "lg_comparison" not in recommendation
        assert 0 < attendance["predicted"] < result["simulation"]["summary"]["with_program_visitors"]
        assert attendance["goal"] == 10000 and 0 <= attendance["probability_pct"] <= 100
        assert f"{attendance['predicted']:,}명" in result["report"]["text"]
        assert f"달성 확률 약 {attendance['probability_pct']:.0f}%" in result["report"]["text"]
        assert result["plan"]["target"] is None and result["simulation"]["target_audience"] is None
        assert result["simulation"]["lgu_insights"]["audience"]["target"] is None
        assert result["recommended_plan"]["result"]["current"]["target_visitors"] is None
        assert result["segments"]["all"] and result["best_windows"]["top"] and result["duration_options"]["options"]

        specific = whatif.run({**request, "goal": "30대 관람객 10000명"})["result"]
        assert specific["best_windows"]["top"] == result["best_windows"]["top"]
        assert "lg_comparison" in specific["recommended_plan"]
        assert specific["simulation"]["target_audience"]["label"] == "30대"
        assert specific["goal_probability"]["what"] == "목표층 인원"
        assert specific["program_attendance"] == {**attendance, "goal": None, "probability_pct": None}
        print(f"{facility}: {attendance['predicted']:,} / {attendance['probability_pct']:.0f}%", flush=True)

    legacy = whatif.run({**request, "include_program_attendance": False})["result"]
    assert "program_attendance" not in legacy
    assert legacy["simulation"]["summary"] == result["simulation"]["summary"]


if __name__ == "__main__":
    test_demo_result_scopes()
