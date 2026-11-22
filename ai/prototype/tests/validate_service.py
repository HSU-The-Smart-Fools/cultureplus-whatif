"""End-to-end validation against the target input spec:
   서울 문화시설 / 운영일 (YY년 MM월 DD일 ~ YY년 MM월 DD일) / 휴관일 (x요일, x요일, ...) [+ 목표]
Checks parsing, closed-day handling (independent day count), simulator outputs, decision support, virtual interview,
report, unsupported/invalid handling.  -> results/service_validation.json
"""
import json
import sys
import time
from pathlib import Path

import pandas as pd

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "src"))
import whatif  # noqa: E402,F401  (sets up module paths)
from whatif import config as WCFG  # noqa: E402
import engine as E  # noqa: E402
import service as S  # noqa: E402

CASES = [
    dict(name="서소문 봄, 월 휴관, 20대 목표", facility="서울시립미술관 서소문본관", period="26년 4월 1일 ~ 26년 5월 31일",
         closed="월요일", goal="20대 방문객 증가", program_name="봄 기획전", description="동시대 회화 기획전", interview=True,
         expect=dict(start="2026-04-01", end="2026-05-31", closed=["MON"], ages=["20대"])),
    dict(name="북서울 겨울, 월·화 휴관 + 성탄절", facility="북서울미술관", period="2026년 11월 14일~2026년 12월 27일",
         closed="월요일, 화요일, 12월 25일", goal="가족 관람객 늘리기", program_name="미디어아트 체험전",
         description="미디어아트와 사운드 설치 중심의 체험형 전시", interview=True,
         expect=dict(start="2026-11-14", end="2026-12-27", closed=["MON", "TUE"], dates=["2026-12-25"], ages=["20대 미만", "30대", "40대"])),
    dict(name="국립중앙박물관 여름, 휴관 없음", facility="국립중앙박물관", period="2026.07.01~2026.08.31", closed="",
         goal="관람객 최대", interview=False, expect=dict(start="2026-07-01", end="2026-08-31", closed=[])),
    dict(name="남서울 단기 주말전", facility="남서울미술관", period="26년 10월 3일~26년 10월 18일", closed="월,화,수,목,금",
         goal="전시 효과 극대화", interview=False, expect=dict(start="2026-10-03", end="2026-10-18", closed=["MON", "TUE", "WED", "THU", "FRI"])),
    dict(name="사진미술관 연말, 끝 연도 생략", facility="서울시립 사진미술관", period="26년 11월 1일~12월 31일", closed="매주 월요일",
         goal="20~30대 여성", interview=False, expect=dict(start="2026-11-01", end="2026-12-31", closed=["MON"], ages=["20대", "30대"])),
    dict(name="아카이브 해넘김", facility="미술아카이브", period="2026년 12월 15일 ~ 2027년 2월 15일", closed="월요일, 1월 1일",
         goal="", interview=False, expect=dict(start="2026-12-15", end="2027-02-15", closed=["MON"], dates=["2027-01-01"])),
    dict(name="백남준 소규모", facility="백남준기념관", period="2026-05-01 ~ 2026-05-31", closed="월요일", goal="시니어",
         interview=False, expect=dict(start="2026-05-01", end="2026-05-31", closed=["MON"], ages=["50대", "60대 이상"])),
    # unsupported / invalid
    dict(name="Tier B: 서울역사박물관", facility="서울역사박물관", period="26년 7월 1일~26년 8월 31일", closed="월요일",
         goal="20대", expect=dict(status="REFERENCE_ESTIMATE", diag="DIAGNOSIS_ONLY", tierb=dict(start="2026-07-01", end="2026-08-31",
         closed=["MON"], usual={0}))),
    dict(name="Tier B: 국립현대미술관 서울관(이름 불일치, 정기휴관 없음)", facility="국립현대미술관 서울관",
         period="26년 11월 14일 ~ 26년 12월 27일", closed="12월 25일", goal="가족",
         expect=dict(status="REFERENCE_ESTIMATE", diag="DIAGNOSIS_ONLY", tierb=dict(start="2026-11-14", end="2026-12-27",
         closed=[], dates=["2026-12-25"], usual=set()))),
    dict(name="Tier B: 리움 주말만", facility="리움미술관", period="2026.04.01~2026.04.30", closed="월,화,수,목,금",
         expect=dict(status="REFERENCE_ESTIMATE", tierb=dict(start="2026-04-01", end="2026-04-30",
         closed=["MON", "TUE", "WED", "THU", "FRI"], usual={0}))),
    dict(name="Tier B: 국립민속박물관(2025 실적 반영)", facility="국립민속박물관", period="26년 7월 1일~26년 8월 31일",
         closed="월요일", goal="20대", expect=dict(status="REFERENCE_ESTIMATE", level_year=2025, tierb=dict(start="2026-07-01",
         end="2026-08-31", closed=["MON"], usual=set()))),
    dict(name="공연장 벤치마크: 마포아트센터", facility="마포아트센터", period="26년 9월 1일~26년 10월 31일", closed="",
         goal="30대", expect=dict(status="SCALE_BENCHMARK")),
    dict(name="미지원(총람 없음): 예술의전당", facility="예술의전당", period="26년 7월 1일~26년 8월 31일", closed="",
         expect=dict(status="UNSUPPORTED", diag="DIAGNOSIS_ONLY")),
    dict(name="미지원: 목록에 없는 시설", facility="가상의미술관123", period="26년 7월 1일~26년 8월 31일", closed="",
         expect=dict(status="UNSUPPORTED", diag="NOT_FOUND")),
    dict(name="오류: 종료<시작", facility="북서울미술관", period="26년 8월 31일~26년 7월 1일", closed="", expect=dict(status="INVALID_INPUT")),
    dict(name="오류: 모든 요일 휴관", facility="북서울미술관", period="26년 7월 1일~26년 7월 31일", closed="월,화,수,목,금,토,일",
         expect=dict(status="INVALID_INPUT")),
    dict(name="오류: 기간 형식", facility="북서울미술관", period="2026년 여름", closed="", expect=dict(status="INVALID_INPUT")),
    dict(name="오류: 1년 초과", facility="국립중앙박물관", period="26년 1월 1일~27년 6월 30일", closed="", expect=dict(status="INVALID_INPUT")),
]


def independent_days(fac, start, end, closed_dows, closed_dates, eng):
    days = pd.date_range(start, end)
    names = ["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"]
    fac_closed = eng.closed_dow.get(fac, set())
    ok = [d for d in days if names[d.weekday()] not in closed_dows and str(d.date()) not in closed_dates
          and d.weekday() not in fac_closed and (d.month, d.day) != (1, 1)]
    return len(ok)


results = []
t0 = time.time()
for c in CASES:
    exp = c.pop("expect")
    name = c.pop("name")
    t = time.time()
    try:
        o = S.run(**c)
    except Exception as ex:   # a crash is a failed check, not an aborted run
        results.append({"case": name, "pass": False, "checks": {"no_exception": False}, "error": repr(ex)[:300]})
        print("FAIL", name, repr(ex)[:200])
        continue
    ck = {}
    if "tierb" in exp:
        tb, ref = exp["tierb"], o.get("reference_estimate", {})
        days = pd.date_range(tb["start"], tb["end"])
        names = ["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"]
        n_ind = sum(1 for d in days if names[d.weekday()] not in tb["closed"] and d.weekday() not in tb["usual"]
                    and str(d.date()) not in tb.get("dates", []) and (d.month, d.day) != (1, 1))
        ck["tierb_operating_days_independent"] = ref.get("operating_days") == n_ind
        ck["tierb_band_contains_point"] = ref["band80"][0] <= ref["period_visitors_reference"] <= ref["band80"][1]
        ck["tierb_monthly_sums"] = abs(sum(m["visitors"] for m in ref["monthly"]) - ref["period_visitors_reference"]) <= 100 * len(ref["monthly"])
        ck["tierb_share_le_100"] = 0 < ref["share_of_year_pct"] <= 100
        ck["tierb_no_program_effect"] = "program_effect" in ref["not_provided"] and "with_program" not in str(ref)
        ck["tierb_validation_attached"] = bool(ref.get("validation"))
        ck["tierb_report"] = "참고 추정" in o["report"]["text"] and "제공하지 않는 것" in o["report"]["text"]
        card = o.get("decision_card", {})
        ck["tierb_card_labeled_reference"] = card.get("tier") == "B" and "참고 추정" in o["report"]["text"]
        if o.get("best_windows"):
            ck["tierb_windows_have_reliability"] = all("reliability" in x for x in o["best_windows"]["top"])
        if "level_year" in exp:
            ck["tierb_level_year"] = ref["annual_level_used"]["year"] == exp["level_year"]
    if exp.get("status") == "SCALE_BENCHMARK":
        ref = o.get("reference_estimate", {})
        ck["arts_has_users"] = (ref.get("annual_users_2024") or 0) > 0
        ck["arts_no_period_numbers"] = "period_visitors_reference" not in ref
        ck["arts_report"] = "규모 벤치마크" in o["report"]["text"]
    if "status" in exp:
        ck["status"] = o["status"] == exp["status"]
        if "diag" in exp:
            ck["diagnosis"] = o.get("diagnosis", {}).get("status") == exp["diag"]
            if exp["diag"] == "DIAGNOSIS_ONLY":
                d = o["diagnosis"]
                ck["diag_has_catchment_audience_pattern"] = all(k in d for k in ("catchment", "audience", "pattern", "promotion_gaps"))
                ck["diag_no_counts"] = "visitor_counts" in d.get("not_provided", {})
    else:
        p = o["parsed_input"]
        ck["parse_period"] = (p["period"].get("start_date"), p["period"].get("end_date")) == (exp["start"], exp["end"])
        ck["parse_closed_weekdays"] = p["closed"]["closed_weekdays"] == exp["closed"]
        if "dates" in exp:
            ck["parse_closed_dates"] = set(exp["dates"]) <= set(p["closed"]["closed_dates"])
        ck["status_completed"] = o["status"] == "COMPLETED"
        sim = o["simulation"]
        if o["status"] == "COMPLETED":
            fac = o["plan"]["facility"]
            n_ind = independent_days(fac, exp["start"], exp["end"], exp["closed"], p["closed"]["closed_dates"], S._engine())
            ck["operating_days_match_independent_count"] = sim["program"]["operating_days"] == n_ind
            s = sim["summary"]
            ck["with_ge_without"] = s["with_program_visitors"] >= s["baseline_visitors"] > 0
            ck["weekly_sum_ok"] = abs(sum(w["baseline"] for w in sim["weekly"]) - s["baseline_visitors"]) <= 10 * len(sim["weekly"])
            ck["interval_contains_point"] = sim["uncertainty"]["baseline_80"][0] <= s["baseline_visitors"] <= sim["uncertainty"]["baseline_80"][1]
            if exp.get("ages"):
                ck["goal_to_target"] = o["plan"]["target"]["ages"] == exp["ages"]
            target = sim.get("target_audience")
            ck["target_visitor_weighted"] = (target or {}).get("visitor_weighted") is not None if p["goal"]["target"] else target is None
            ck["best_windows_objective"] = o["best_windows"]["objective"] == p["goal"]["objective"] and len(o["best_windows"]["top"]) > 0
            ck["checks_present"] = len(o["checks"]["items"]) >= 3
            ck["explain_drivers"] = len(o["explain"]["drivers"]) == 5
            ck["sensitivity_scenarios"] = len(o["sensitivity"]["scenarios"]) == 6
            ck["scorecard"] = o["scorecard"]["validated_openings"] is not None
            ck["lgu_insights"] = sim.get("lgu_insights") is not None
            ck["report_guard_ok"] = o["report"]["backend"] == "template" or o["report"]["guard"]["passed"]
            card = o.get("decision_card", {})
            rows = {r["question"]: r for r in card.get("rows", [])}
            ck["card_rows_ge_4"] = len(rows) >= 4
            wc = o.get("weekday_contribution", {})
            ck["weekday_sum_matches_total"] = abs(sum(r["visitors"] for r in wc.get("rows", [])) - s["with_program_visitors"]) <= 10 * len(wc.get("rows", [1]))
            vw = (target or {}).get("visitor_weighted") or {}
            who = next((r for q, r in rows.items() if q.startswith("누가")), None)
            ck["card_target_number_from_simulator"] = who is not None and (f"{vw['with_program']:,}명" in who["answer"] if vw else "목표층 약" not in who["answer"])
            when = next((r for q, r in rows.items() if q.startswith("언제")), None)
            ck["card_period_not_from_interview"] = when is not None and "사용 안 함" in when["interview"]
            ck["segments_sum_100"] = abs(sum(x["expected_visitor_share_pct"] for x in o.get("segments", {}).get("all", [])) - 100) < 1.5
            ck["card_in_report"] = "통합 판단표" in o["report"]["text"]
            if c.get("interview") and (o["interview"].get("status") == "UNAVAILABLE" and "API 키" in (o["interview"].get("reason") or "")):
                iv = o["interview"]   # no GEMINI key on this machine: must be UNAVAILABLE, never a fake answer
                ck["interview_nokey_unavailable"] = not iv.get("answers")
                ck["interview_nokey_notice"] = any("API 키" in n for n in o.get("notices", []))
            elif c.get("interview"):
                iv = o["interview"]
                ck["interview_timing_caveat"] = any("주말 쏠림" in x for x in iv["caveats"])
                ck["interview_panels"] = iv["n_personas"] > 0 and iv.get("non_visitor_panel", {}).get("n", 0) > 0
                ck["interview_grounded"] = iv["version"] == "v2-grounded"
                ck["interview_in_report"] = "가상 인터뷰" in o["report"]["text"]
                ck["interview_not_in_numbers"] = "관람객 수 예측(시뮬레이터)에는 반영되지 않습니다." in iv["caveats"]
    ok = all(ck.values())
    results.append({"case": name, "pass": ok, "seconds": round(time.time() - t, 1), "checks": ck,
                    "summary": o.get("simulation", {}).get("summary"), "status": o["status"]})
    print(("PASS " if ok else "FAIL ") + name, f"({time.time() - t:.0f}s)", {k: v for k, v in ck.items() if not v})
    if name.startswith("북서울 겨울"):
        (WCFG.REPORTS / "service_example_report.md").write_text(o["report"]["text"], encoding="utf-8")
n_pass = sum(r["pass"] for r in results)
print(f"\n{n_pass}/{len(results)} cases PASS, {sum(len(r['checks']) for r in results)} checks, {time.time() - t0:.0f}s")
(WCFG.REPORTS / "service_validation.json").write_text(json.dumps(results, ensure_ascii=False, indent=2, default=str), encoding="utf-8")
