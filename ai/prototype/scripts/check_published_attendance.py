"""Replay named exhibition counts. Historical cases overlap model training; 2026 cases are later.
Run with the AI environment: python scripts/check_published_attendance.py
"""
import sys
from pathlib import Path
from statistics import median

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))
import whatif  # activates the simulator module paths
import engine
from program_attendance import ProgramAttendance, r10

# Seoul Metropolitan Council, SeMA 2025-07-31 progress report, appendix A0069645.
# North Seoul is the cumulative exhibition count at the reporting date.
HISTORICAL = [
    ("SeMA_북서울미술관", "크리스찬 히다카", "2025-06-05", "2025-07-31", 33216, "SeMA_북서울미술관#20"),
    ("SeMA_미술아카이브", "우리는 끊임없이 다른 강에 스며든다", "2025-03-06", "2025-07-27", 37902, "SeMA_미술아카이브#11"),
    ("SeMA_남서울미술관", "건축의 장면", "2024-11-22", "2025-06-01", 27735, "SeMA_남서울미술관#3"),
    ("SeMA_서소문본관", "강명희 - 방문 Visit", "2025-03-04", "2025-06-08", 89178, "SeMA_서소문본관#14"),
    ("SeMA_서소문본관", "말하는 머리들", "2025-05-01", "2025-07-06", 29059, "SeMA_서소문본관#20"),
]
# SeMA press release 1606187 and exhibition 1529410.
# NMK final count reported by Newsis, NISX20260915_0003790626.
LATER = [
    ("SeMA_서소문본관", "유영국: 산은 내 안에 있다", "2026-05-19", "2026-10-25", 457082, None),
    ("NMK_국립중앙박물관", "어메이징 타일랜드", "2026-06-23", "2026-09-06", 82674, None),
]


def replay():
    eng = engine.Engine()
    programs = eng.progs
    pa = ProgramAttendance(programs, eng.fd)
    ratios = []
    for fac, title, start, end, actual, old_id in HISTORICAL + LATER:
        # The engine adds the submitted plan once; remove its historical copy first.
        if old_id:
            assert (programs.program_id == old_id).sum() == 1
        eng.progs = programs[programs.program_id != old_id] if old_id else programs
        plan = dict(facility=fac, program_name=title, start_date=start, end_date=end)
        result = eng.simulate(plan)
        assert result["status"] == "COMPLETED", result
        est = pa.estimate(fac, eng._last_frame, eng._last_schedule, plan)
        point = r10(est["point"])
        error = 100 * (point / actual - 1)
        print(title, point, actual, f"{error:+.1f}%", [r10(est["lo"]), r10(est["hi"])])
        if old_id:
            ratios.append(actual / point)
        elif fac.startswith("SeMA"):
            # Experimental correction learned only from the five earlier SeMA rows.
            corrected = r10(point * median(ratios))
            print("Historical median ratio:", median(ratios), "adjusted:", corrected,
                  f"error: {100 * (corrected / actual - 1):+.1f}%")
    # Annual model target vs official front-door counts, appendix A0071322, p. 7.
    for facility, entries in [("SeMA_북서울미술관", 254025), ("SeMA_미술아카이브", 118053),
                              ("SeMA_남서울미술관", 52085), ("SeMA_서소문본관", 406314)]:
        rows = eng.fd[(eng.fd.facility == facility) & (eng.fd.date.dt.year == 2025)]
        print(facility, "2025 training series:", int(rows.visitors.sum()), "official entries:", entries)


if __name__ == "__main__":
    replay()
