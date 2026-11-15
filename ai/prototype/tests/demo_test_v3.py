"""Demo-readiness functional test of v3 (originally written against the v3 freeze snapshot).

Focus = what can go wrong IN A DEMO (beyond validate_extensive's numeric correctness):
  P  input interpretation: natural variants a planner might type (period / closed / goal / facility names)
  R  report hygiene: no nan/None/inf/'-0%'/raw dict/'{' / empty sections, Korean text, numbers in the report = JSON
  X  cross-consistency: card vs recommendation vs simulation vs goal probability
  M  metamorphic: more closures -> fewer days & visitors; longer period -> more visitors; target <= total
  D  determinism: same input twice -> identical numbers
  T  latency per call (simulation path) for demo pacing
Interview runs are in a separate block (INTERVIEW=1), they call the LLM.
-> results/demo_test_v3.json, results/demo_test_v3.md
"""
from __future__ import annotations

import json
import os
import re
import sys
import time
import traceback
from pathlib import Path

import pandas as pd

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "src"))
import whatif  # noqa: E402,F401  (sets up module paths)
from whatif import config as WCFG  # noqa: E402
import service as S  # noqa: E402

RES = WCFG.REPORTS
ROWS = []
BAD_TXT = [(r"\bnan\b", "nan"), (r"\bNone\b", "None"), (r"\binf\b", "inf"), (r"[+-]-?0%(?!\d)|−0%|-0%p", "-0%"),
           (r"\{'|'\}|\[\{", "raw dict"), (r"\+-|-\+", "+-"), (r"%%", "%%"), (r"\(\)", "()"), (r"NaT", "NaT"),
           (r"Traceback|Error\b", "error text")]


def hygiene(text: str) -> list[str]:
    bad = [lab for pat, lab in BAD_TXT if re.search(pat, text)]
    lines = text.splitlines()
    for i, l in enumerate(lines[:-1]):
        if l.startswith("## ") and (i + 1 >= len(lines) or (lines[i + 1].strip() == "" and (i + 2 >= len(lines) or lines[i + 2].startswith("## ")))):
            bad.append(f"empty section {l[:20]}")
    if not re.search(r"[가-힣]", text):
        bad.append("no Korean")
    return bad


def rec(group, name, checks, info=None, sec=None, err=None):
    fails = [k for k, v in checks.items() if not v]
    ok = not fails and not err
    ROWS.append({"group": group, "case": name, "ok": ok, "fails": fails, "info": info or {}, "sec": round(sec or 0, 1), "error": err})
    print(("PASS " if ok else "FAIL ") + f"[{group}] {name} ({sec or 0:.0f}s) " + (str(fails) if fails else "") + (" ERR " + err[-300:] if err else ""), flush=True)


def common_checks(o: dict) -> dict:
    ck = {}
    t = (o.get("report") or {}).get("text", "")
    if o["status"] in ("COMPLETED", "REFERENCE_ESTIMATE", "SCALE_BENCHMARK"):
        h = hygiene(t)
        ck["report_hygiene"] = not h
        if h:
            ck["_hyg"] = h  # informational (truthy -> not a failure)
    if o["status"] == "COMPLETED":
        s = o["simulation"]["summary"]
        ck["report_has_total"] = f"{s['with_program_visitors']:,}" in t
        rp = o.get("recommended_plan") or {}
        ck["rec_ok"] = rp.get("status") == "COMPLETED"
        if rp.get("status") == "COMPLETED":
            ck["rec_current_matches_sim"] = rp["result"]["current"]["visitors"] == s["with_program_visitors"]
            # card Q1 and recommendation agree on the period decision
            bw = o.get("best_windows") or {}
            moved = any(c["item"] == "운영 기간" and c["recommended"] != "유지" for c in rp["changes"])
            if bw.get("top") and bw.get("objective") != "delta":
                t0 = bw["top"][0]
                should = t0["reliability"] in ("순위 신뢰 가능", "우세 가능성") and t0["vs_current_pct"] >= 10 and t0["start_date"] != o["plan"]["start_date"]
                ck["card_rec_period_consistent"] = moved == should
            gp = o.get("goal_probability")
            if gp and rp["result"]["current"].get("goal_probability_pct") is not None:
                ck["goal_prob_card_eq_rec"] = gp["probability_pct"] == rp["result"]["current"]["goal_probability_pct"]
            ck["rec_in_report"] = "## 추천 기획안" in t
        if o.get("goal_probability"):
            ck["goal_prob_range"] = 0 <= o["goal_probability"]["probability_pct"] <= 100
        u = o["simulation"]["uncertainty"]["with_program_80"]
        ck["interval_contains"] = u[0] <= s["with_program_visitors"] <= u[1]
    return ck


def run_case(group, name, info_keys=(), **kw):
    t0 = time.time()
    try:
        o = S.run(**{"interview": False, **kw})
        sec = time.time() - t0
        ck = common_checks(o)
        hyg = ck.pop("_hyg", None)
        p = o.get("parsed_input") or {}
        info = {"status": o["status"], "facility": (p.get("facility") or {}).get("facility") or (o.get("reference_estimate") or {}).get("facility"),
                "period": (p.get("period") or {}).get("start_date", "") + "~" + (p.get("period") or {}).get("end_date", ""),
                "closed": {k: (p.get("closed") or {}).get(k) for k in ("closed_weekdays", "closed_holidays")},
                "closed_dates_n": len((p.get("closed") or {}).get("closed_dates") or []),
                "goal": {k: (p.get("goal") or {}).get(k) for k in ("target", "goal_visitors", "objective")},
                "reason": o.get("reason") or (o.get("simulation") or {}).get("reason"), "hygiene": hyg,
                "notices": o.get("notices")}
        return o, ck, info, sec
    except Exception:  # noqa: BLE001
        rec(group, name, {}, err=traceback.format_exc(), sec=time.time() - t0)
        return None, None, None, None


# ============================================================ P. input interpretation (expected readings)
P = [
    # facility variants
    ("시설", dict(facility="국중박", period="2026.7.1~2026.8.31"), dict(status="COMPLETED", fac="NMK_국립중앙박물관")),
    ("시설", dict(facility="국립 중앙 박물관", period="2026.7.1~2026.8.31"), dict(status="COMPLETED", fac="NMK_국립중앙박물관")),
    ("시설", dict(facility="서울시립미술관", period="2026.7.1~2026.8.31"), dict(status_in=("COMPLETED", "INVALID_INPUT"))),
    ("시설", dict(facility="SeMA 북서울", period="2026.7.1~2026.8.31"), dict(status="COMPLETED", fac="SeMA_북서울미술관")),
    ("시설", dict(facility="북서울시립미술관", period="2026.7.1~2026.8.31"), dict(status="COMPLETED", fac="SeMA_북서울미술관")),
    ("시설", dict(facility="서울시립 북서울미술관", period="2026.7.1~2026.8.31"), dict(status="COMPLETED", fac="SeMA_북서울미술관")),
    ("시설", dict(facility="국립중앙박물관 ", period="2026.7.1~2026.8.31"), dict(status="COMPLETED")),
    ("시설", dict(facility="국립현대미술관", period="2026.7.1~2026.8.31"), dict(status_in=("REFERENCE_ESTIMATE", "INVALID_INPUT"))),
    ("시설", dict(facility="국립현대미술관 서울관", period="2026.7.1~2026.8.31"), dict(status="REFERENCE_ESTIMATE")),
    ("시설", dict(facility="서울역사박물관", period="2026.7.1~2026.8.31"), dict(status="REFERENCE_ESTIMATE")),
    ("시설", dict(facility="리움미술관", period="2026.7.1~2026.8.31"), dict(status_in=("REFERENCE_ESTIMATE", "UNSUPPORTED"))),
    ("시설", dict(facility="국립중앙박물간", period="2026.7.1~2026.8.31"), dict(status="COMPLETED", fac="NMK_국립중앙박물관")),
    ("시설", dict(facility="국립중앙도서관", period="2026.7.1~2026.8.31"), dict(status_in=("UNSUPPORTED", "REFERENCE_ESTIMATE"))),
    ("시설", dict(facility="예술의전당", period="2026.7.1~2026.8.31"), dict(status="UNSUPPORTED")),
    ("시설", dict(facility="충무아트센터", period="2026.7.1~2026.8.31"), dict(status="SCALE_BENCHMARK")),
    ("시설", dict(facility="", period="2026.7.1~2026.8.31"), dict(status="INVALID_INPUT")),
    # period variants
    ("기간", dict(facility="북서울미술관", period="26.7.1~8.31"), dict(status="COMPLETED", per="2026-07-01~2026-08-31")),
    ("기간", dict(facility="북서울미술관", period="2026년 7월 1일부터 8월 31일까지"), dict(status="COMPLETED", per="2026-07-01~2026-08-31")),
    ("기간", dict(facility="북서울미술관", period="2026/07/01 - 2026/08/31"), dict(status="COMPLETED", per="2026-07-01~2026-08-31")),
    ("기간", dict(facility="북서울미술관", period="2026-07-01 ~ 2026-08-31"), dict(status="COMPLETED", per="2026-07-01~2026-08-31")),
    ("기간", dict(facility="북서울미술관", period="26년12월20일~27년1월10일"), dict(status="COMPLETED", per="2026-12-20~2027-01-10")),
    ("기간", dict(facility="북서울미술관", period="2028년 2월 1일~2028년 2월 29일"), dict(status="COMPLETED", per="2028-02-01~2028-02-29")),
    ("기간", dict(facility="북서울미술관", period="2027년 2월 29일~2027년 3월 10일"), dict(status="INVALID_INPUT")),
    ("기간", dict(facility="북서울미술관", period="2026년 7월"), dict(status_in=("COMPLETED", "INVALID_INPUT"))),
    ("기간", dict(facility="북서울미술관", period="2024년 7월 1일~2024년 8월 31일"), dict(status_in=("COMPLETED", "INVALID_INPUT"))),
    ("기간", dict(facility="국립중앙박물관", period="2026년 1월 1일~2026년 12월 31일"), dict(status="COMPLETED")),
    ("기간", dict(facility="국립중앙박물관", period="2030년 5월 1일~2030년 5월 31일"), dict(status="COMPLETED")),
    # closed variants
    ("휴관", dict(facility="북서울미술관", period="2026.7.1~2026.7.31", closed="매주 월·화"), dict(status="COMPLETED", cw={"MON", "TUE"})),
    ("휴관", dict(facility="북서울미술관", period="2026.7.1~2026.7.31", closed="월요일 휴관"), dict(status="COMPLETED", cw={"MON"})),
    ("휴관", dict(facility="북서울미술관", period="2026.7.1~2026.7.31", closed="연중무휴"), dict(status="COMPLETED", cw=set())),
    ("휴관", dict(facility="북서울미술관", period="2026.7.1~2026.7.31", closed="휴관 없음"), dict(status="COMPLETED", cw=set())),
    ("휴관", dict(facility="북서울미술관", period="2026.7.1~2026.7.31", closed="없음"), dict(status="COMPLETED", cw=set())),
    ("휴관", dict(facility="북서울미술관", period="2026.7.1~2026.7.31", closed="주말"), dict(status="COMPLETED", cw={"SAT", "SUN"})),
    ("휴관", dict(facility="북서울미술관", period="2026.7.1~2026.7.31", closed="월요일, 7월 15일, 7월 16일"), dict(status="COMPLETED", cw={"MON"}, cd=2)),
    ("휴관", dict(facility="북서울미술관", period="2026.9.1~2026.10.31", closed="월요일, 추석 연휴"), dict(status="COMPLETED", cw={"MON"}, cdmin=3)),
    ("휴관", dict(facility="북서울미술관", period="2026.9.1~2026.10.31", closed="월요일(공휴일인 경우 다음날)"), dict(status="COMPLETED", cw={"MON"}, cd=0)),
    ("휴관", dict(facility="북서울미술관", period="2026.7.1~2026.7.31", closed="매월 마지막 수요일"), dict(status="COMPLETED", cw=set(), cd=1)),
    ("휴관", dict(facility="북서울미술관", period="2026.7.1~2026.7.31", closed="일요일"), dict(status="COMPLETED", cw={"SUN"})),
    # goal variants
    ("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="20대 여성 5만명"), dict(status="COMPLETED", ages=["20대"], sex="FEMALE", gv=50000)),
    ("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="관람객 200만"), dict(status="COMPLETED", gv=2000000)),
    ("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="2백만 명"), dict(status="COMPLETED")),
    ("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="가족 단위"), dict(status="COMPLETED")),
    ("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="어린이"), dict(status="COMPLETED")),
    ("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="직장인"), dict(status="COMPLETED")),
    ("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="작년보다 10% 증가"), dict(status="COMPLETED")),
    ("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="30~40대"), dict(status="COMPLETED", ages=["30대", "40대"])),
    ("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="2030 여성"), dict(status="COMPLETED", sex="FEMALE", ages=["20대", "30대"])),
    ("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="60대 이상 3천명"), dict(status="COMPLETED", ages=["60대 이상"], gv=3000)),
]
P += [("목표", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="작년보다 10% 증가"), dict(status="COMPLETED", note="비율 목표")),
      ("기간", dict(facility="북서울미술관", period="2024년 7월 1일~2024년 7월 31일"), dict(status="COMPLETED", note="이미 지난 기간")),
      ("시설", dict(facility="서울시립미술관", period="2026.7.1~2026.8.31"), dict(status="COMPLETED", note="서소문본관으로 해석")),
      ("휴관", dict(facility="북서울미술관", period="2026.9.1~2026.10.31", closed="월요일(공휴일인 경우 다음날)"), dict(status="COMPLETED", note="대체 휴관 규칙"))]
for grp, kw, exp in P:
    name = " | ".join(f"{k}={v}" for k, v in kw.items())
    o, ck, info, sec = run_case("P 입력해석", name, **kw)
    if o is None:
        continue
    st = o["status"]
    if "status" in exp:
        ck["status"] = st == exp["status"]
    if "status_in" in exp:
        ck["status_in"] = st in exp["status_in"]
    p = o.get("parsed_input") or {}
    if "fac" in exp:
        ck["facility"] = (p.get("facility") or {}).get("facility") == exp["fac"]
    if "per" in exp:
        ck["period"] = info["period"] == exp["per"]
    cl = p.get("closed") or {}
    if "cw" in exp:
        ck["closed_weekdays"] = set(cl.get("closed_weekdays") or []) == exp["cw"]
    if "cd" in exp:
        ck["closed_dates_n"] = len(cl.get("closed_dates") or []) == exp["cd"]
    if "cdmin" in exp:
        ck["closed_dates_min"] = len(cl.get("closed_dates") or []) >= exp["cdmin"]
    g = p.get("goal") or {}
    if "ages" in exp:
        ck["ages"] = sorted((g.get("target") or {}).get("ages") or []) == sorted(exp["ages"])
    if "sex" in exp:
        ck["sex"] = (g.get("target") or {}).get("sex") == exp["sex"]
    if "note" in exp:
        ck["notice_shown"] = any(exp["note"] in n for n in (o.get("notices") or [])) and exp["note"][:4] in o["report"]["text"]
    if "gv" in exp:
        ck["goal_visitors"] = g.get("goal_visitors") == exp["gv"]
    rec("P " + grp, name, ck, info, sec)

# ============================================================ D. determinism + T. latency (demo scenarios)
DEMO = [
    dict(facility="북서울미술관", period="2026년 11월 14일~2026년 12월 27일", closed="월요일, 화요일, 12월 25일", goal="30대 40대 3만명",
         program_name="미디어아트 체험전", description="미디어아트와 사운드 설치 중심의 체험형 전시", fee="무료"),
    dict(facility="국립중앙박물관", period="26년7월1일~26년8월31일", closed="", goal="관람객 최대", program_name="여름 특별전", fee="유료"),
    dict(facility="서울역사박물관", period="26년 1월 6일~26년 2월 15일", closed="월요일", goal="20대"),
    dict(facility="마포아트센터", period="26년 12월 1일~26년 12월 31일", closed="월요일", goal=""),
    dict(facility="서소문본관", period="26년 1월 6일~26년 2월 15일", closed="월요일, 설날", goal="관람객 12만명"),
]
for kw in DEMO:
    name = f"{kw['facility']} | {kw['period']} | {kw['goal']}"
    o1, ck, info, sec = run_case("D 시연시나리오", name, **kw)
    if o1 is None:
        continue
    t0 = time.time()
    o2 = S.run(**{"interview": False, **kw})
    sec2 = time.time() - t0
    strip = lambda o: json.dumps({k: o.get(k) for k in ("simulation", "reference_estimate", "best_windows", "recommended_plan", "goal_probability",
                                                        "duration_options")}, ensure_ascii=False, default=str)
    ck["deterministic"] = strip(o1) == strip(o2)
    ck["report_identical"] = o1["report"]["text"] == o2["report"]["text"]
    ck["latency_under_60s"] = sec < 60 and sec2 < 60
    info["sec_first_second"] = [round(sec, 1), round(sec2, 1)]
    rec("D 시연시나리오", name, ck, info, sec)

# ============================================================ M. metamorphic (simulation path)
base = dict(facility="북서울미술관", period="2026.9.1~2026.10.31", closed="월요일", goal="")
o_b = S.run(**base, interview=False)
B = o_b["simulation"]["summary"]["with_program_visitors"]; Bd = o_b["simulation"]["program"]["operating_days"]
for lab, kw, rel in [("휴관 추가", dict(base, closed="월요일, 화요일"), "less"), ("기간 연장", dict(base, period="2026.9.1~2026.11.30"), "more"),
                     ("기간 단축", dict(base, period="2026.9.1~2026.9.30"), "less"), ("휴관 날짜 추가", dict(base, closed="월요일, 9월 15일, 9월 16일"), "less"),
                     ("공휴일 휴관", dict(base, closed="월요일, 공휴일"), "less")]:
    o = S.run(**kw, interview=False)
    v, d = o["simulation"]["summary"]["with_program_visitors"], o["simulation"]["program"]["operating_days"]
    ck = {"visitors_" + rel: (v < B) if rel == "less" else (v > B), "days_" + rel: (d < Bd) if rel == "less" else (d > Bd)}
    rec("M 변형관계", lab, ck, {"base": [B, Bd], "new": [v, d]})
for kw in [dict(base, goal="20대"), dict(base, goal="20대 여성"), dict(base, goal="60대 이상 남성")]:
    o = S.run(**kw, interview=False)
    vw = o["simulation"]["target_audience"]["visitor_weighted"]
    rec("M 변형관계", f"목표층 ≤ 전체 ({kw['goal']})", {"target_le_total": vw["with_program"] <= o["simulation"]["summary"]["with_program_visitors"],
                                                     "share_0_100": 0 < vw["share_pct"] <= 100}, {"target": vw["with_program"], "share": vw["share_pct"]})
o20, o20f = S.run(**dict(base, goal="20대"), interview=False), S.run(**dict(base, goal="20대 여성"), interview=False)
rec("M 변형관계", "20대 여성 ≤ 20대", {"sub_le": o20f["simulation"]["target_audience"]["visitor_weighted"]["with_program"]
                                     <= o20["simulation"]["target_audience"]["visitor_weighted"]["with_program"]})
og1, og2 = S.run(**dict(base, goal="관람객 3만명"), interview=False), S.run(**dict(base, goal="관람객 6만명"), interview=False)
rec("M 변형관계", "목표 2배 → 확률 낮거나 같음", {"goal_monotone": og2["goal_probability"]["probability_pct"] <= og1["goal_probability"]["probability_pct"]},
    {"p3만": og1["goal_probability"]["probability_pct"], "p6만": og2["goal_probability"]["probability_pct"]})

# ============================================================ E. edge cases in recommendation / output
EDGE = [
    ("목표 이미 충분", dict(facility="국립중앙박물관", period="2026.7.1~2026.8.31", goal="관람객 1만명")),
    ("목표 불가능", dict(facility="사진미술관", period="2026.7.1~2026.7.31", goal="관람객 100만명")),
    ("연말 걸침", dict(facility="북서울미술관", period="2026.12.1~2027.1.31", closed="월요일", goal="관람객 5만명")),
    ("주말만 운영", dict(facility="남서울미술관", period="2026.10.1~2026.11.30", closed="월,화,수,목,금", goal="")),
    ("1일 행사", dict(facility="북서울미술관", period="2026.10.3~2026.10.3", closed="", goal="")),
    ("1주", dict(facility="국립중앙박물관", period="2026.10.1~2026.10.7", closed="", goal="관람객 20만명")),
    ("1년 전체", dict(facility="국립중앙박물관", period="2027.1.1~2027.12.31", closed="", goal="20대")),
    ("미래 먼 연도", dict(facility="서소문본관", period="2029.5.1~2029.6.30", closed="월요일", goal="")),
    ("참고추정+목표인원", dict(facility="서울역사박물관", period="2026.7.1~2026.8.31", closed="월요일", goal="관람객 10만명")),
    ("참고추정 연말", dict(facility="서대문형무소역사관", period="2026.12.1~2026.12.31", closed="월요일", goal="")),
    ("공연장 목표", dict(facility="세종문화회관", period="2026.7.1~2026.8.31", closed="", goal="관람객 5만명")),
    ("효과 극대화", dict(facility="북서울미술관", period="2026.7.1~2026.8.31", closed="월요일", goal="전시 효과 극대화")),
]
for lab, kw in EDGE:
    o, ck, info, sec = run_case("E 경계조건", lab, **kw)
    if o is None:
        continue
    ck["not_crash_status"] = o["status"] in ("COMPLETED", "REFERENCE_ESTIMATE", "SCALE_BENCHMARK", "UNSUPPORTED", "INVALID_INPUT")
    rp = o.get("recommended_plan") or {}
    if lab == "목표 이미 충분":
        ck["no_needless_change"] = not any(c["item"] == "운영 길이" and "연장" in c["recommended"] for c in rp.get("changes", []))
    if lab == "효과 극대화":
        ck["no_move_on_effect"] = not any(c["item"] == "운영 기간" and c["recommended"] != "유지" for c in rp.get("changes", []))
    if lab == "공연장 목표":
        ck["no_period_estimate"] = "period_visitors_reference" not in (o.get("reference_estimate") or {})
        ck["goal_not_silently_used"] = "goal_probability" not in o
    bw = o.get("best_windows") or {}
    sp = (pd.Timestamp(o["plan"]["end_date"]) - pd.Timestamp(o["plan"]["start_date"])).days + 1 if o.get("plan") else 99
    if bw.get("top") and sp <= 10:   # short plans: '순위 신뢰 가능' only at >= 50% gap (exp_window_spans.py)
        ck["short_span_reliability"] = all(x["reliability"] != "순위 신뢰 가능" or abs(x["vs_current_pct"]) >= 50 for x in bw["top"])
    if lab in ("목표 이미 충분",) or "%" in kw.get("goal", ""):
        pass
    info["rec_verdict"] = rp.get("verdict")
    info["goal_prob"] = (o.get("goal_probability") or {}).get("probability_pct")
    rec("E 경계조건", lab, ck, info, sec)

# ============================================================ I. interview (LLM) — optional
if os.getenv("INTERVIEW", "1") == "1":
    IV = [dict(DEMO[0], interview=True, n_personas=8), dict(facility="서울역사박물관", period="26년 7월 1일~26년 8월 31일", closed="월요일", goal="20대",
                                                       program_name="서울 근대 생활사 특별전", fee="무료", interview=True, n_personas=8)]
    for kw in IV:
        t0 = time.time()
        try:
            o = S.run(**kw)
            sec = time.time() - t0
            iv = o.get("interview") or {}
            if iv.get("status") == "UNAVAILABLE" and "API 키" in (iv.get("reason") or ""):
                # no GEMINI key on this machine: must be UNAVAILABLE with no fake answers; the rest of the result intact
                ck = {"iv_nokey_unavailable": not iv.get("answers"),
                      "iv_nokey_rest_ok": o["status"] in ("COMPLETED", "REFERENCE_ESTIMATE") and len(o["decision_card"]["rows"]) >= 3}
            else:
                ck = {"iv_completed": iv.get("status") == "COMPLETED"}
            if iv.get("status") == "COMPLETED":
                sm = iv["summary"]
                ck["answer_check"] = (sm.get("answer_check") or {}).get("n") == iv["n_personas"]
                ck["prob_ci"] = bool(sm.get("visit_probability_ci80"))
                ck["target_panel"] = "target_panel" in iv
                ck["non_visitor_panel"] = "non_visitor_panel" in iv
                ck["no_weekend_in_card_decision"] = all("판단에 쓰지 않음" in r["interview"] for r in o["decision_card"]["rows"]
                                                         if r["question"].startswith("어느 요일") and r.get("interview") not in (None, "-"))
                rp = o.get("recommended_plan") or {}
                ck["rec_has_iv_actions"] = any("가상인터뷰" in a["source"] for a in rp.get("actions", []))
                ck["report_hygiene"] = not hygiene(o["report"]["text"])
                RAW = {"FACL_ID", "VIST_POPL_CNT", "RESD_CCW_CD", "RESD_CD", "CELL_ID"}   # LG raw fields / codes
                ck["no_raw_lg_in_answers"] = all(not (RAW & set(a)) and not re.search(r"\d{8,}", json.dumps({k: v for k, v in a.items() if k != "weight"}, ensure_ascii=False))
                                                 for a in iv["answers"])
            info = {"provider": iv.get("provider"), "sec": round(sec, 1), "reason": iv.get("reason"),
                    "check": (iv.get("summary") or {}).get("answer_check"), "hyg": hygiene(o["report"]["text"])}
            rec("I 가상인터뷰", kw["facility"], ck, info, sec)
        except Exception:  # noqa: BLE001
            rec("I 가상인터뷰", kw["facility"], {}, err=traceback.format_exc())

# ============================================================ summary
R = pd.DataFrame(ROWS)
summ = {"cases": int(len(R)), "pass": int(R.ok.sum()), "fail": int((~R.ok).sum()),
        "by_group": R.groupby("group").ok.agg(["sum", "count"]).astype(int).to_dict("index"),
        "fails": R[~R.ok][["group", "case", "fails", "error", "info"]].to_dict("records"),
        "latency_demo_sec": [r["info"].get("sec_first_second") for r in ROWS if r["group"] == "D 시연시나리오"]}
(RES / "demo_test_v3.json").write_text(json.dumps({"summary": summ, "rows": ROWS}, ensure_ascii=False, indent=1, default=str), encoding="utf-8")
print(f"\n{summ['pass']}/{summ['cases']} PASS")
