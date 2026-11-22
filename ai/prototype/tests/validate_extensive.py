"""정밀 검증 — 사용자 입력(시설 / 운영기간 / 휴관일 / 목표)을 다양하게 넣어 시뮬레이터·의사결정지원·가상인터뷰가
의도대로 동작하는지 확인한다. 정답을 모르는 부분은 '독립 계산'과 '메타모픽(조건을 바꾸면 결과가 맞는 방향으로 움직이는가)'으로 검증.

  A 입력 해석     : 기간·휴관·목표·시설 표현 60여 개 -> 기대값과 일치
  B 완전 시뮬레이션: 7개 시설 x 다양한 기간·휴관·목표 -> 불변식 + 메타모픽 + 재현성 + 수준 타당성
  C 참고 추정     : Tier B 시설(국립·사립·소규모·반복값·2025 실적·LG 미연결) -> 불변식 + 메타모픽
  D 기타 경로     : 공연장 벤치마크, LG 진단, 미등록, 모호한 이름, 잘못된 입력 -> 상태·안내 문구
  E 가상인터뷰    : 응답 형식, 인물 구성이 LG 배후지와 일치, 원본 수치 비전송, 판단표 연결
-> results/validation_extensive.json, results/validation_extensive.md
"""
from __future__ import annotations

import json
import os
import re
import sys
import time
import traceback
from pathlib import Path

import numpy as np
import pandas as pd

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "src"))
import whatif  # noqa: E402,F401  (sets up module paths)
from whatif import config as WCFG  # noqa: E402
import engine as E  # noqa: E402
import service as S  # noqa: E402

RES = WCFG.REPORTS
NAMES = ["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"]
IV_ON = not os.getenv("NO_INTERVIEW")
results = []


def _nokey(iv) -> bool:
    """No GEMINI key on this machine: the interview must be reported UNAVAILABLE (never a fake answer)."""
    return bool(iv) and iv.get("status") == "UNAVAILABLE" and "API 키" in (iv.get("reason") or "")


def _nokey_checks(iv) -> dict:
    return {"iv_nokey_unavailable": iv.get("status") == "UNAVAILABLE", "iv_nokey_no_answers": not iv.get("answers"),
            "iv_nokey_reason": "API 키" in (iv.get("reason") or "")}


def record(group, name, checks, info=None, sec=None, error=None):
    ok = error is None and all(checks.values())
    results.append({"group": group, "case": name, "pass": ok, "seconds": sec, "checks": checks, "info": info or {},
                    "error": error})
    bad = {k: v for k, v in checks.items() if not v}
    print(("PASS " if ok else "FAIL ") + f"[{group}] {name}" + (f" ({sec:.0f}s)" if sec else "") + (f" {bad}" if bad else "")
          + (f" ERROR {error[:200]}" if error else ""))


# ====================================================================== A. parsing
PERIOD = [
    ("26년 4월 1일 ~ 26년 5월 31일", ("2026-04-01", "2026-05-31")), ("2026년 4월 1일~2026년 5월 31일", ("2026-04-01", "2026-05-31")),
    ("2026.07.01~2026.08.31", ("2026-07-01", "2026-08-31")), ("2026-07-01 ~ 2026-08-31", ("2026-07-01", "2026-08-31")),
    ("26.7.1~26.8.31", ("2026-07-01", "2026-08-31")), ("2026/7/1~2026/8/31", ("2026-07-01", "2026-08-31")),
    ("26년 7월 1일부터 26년 8월 31일까지", ("2026-07-01", "2026-08-31")), ("2026년 7월 1일 - 2026년 8월 31일", ("2026-07-01", "2026-08-31")),
    ("26년 11월 1일~12월 31일", ("2026-11-01", "2026-12-31")), ("26년7월1일~26년8월31일", ("2026-07-01", "2026-08-31")),
    ("26 년 7 월 1 일 ~ 26 년 8 월 31 일", ("2026-07-01", "2026-08-31")), ("２６년 ７월 １일～２６년 ８월 ３１일", ("2026-07-01", "2026-08-31")),
    ("2026년 12월 15일 ~ 2027년 2월 15일", ("2026-12-15", "2027-02-15")), ("2028년 2월 29일~2028년 3월 10일", ("2028-02-29", "2028-03-10")),
    ("2026년 7월 1일 ~ 2026년 7월 1일", ("2026-07-01", "2026-07-01")),
    ("7월 1일~8월 31일", None), ("2026년 7월 1일", None), ("26년 2월 30일~26년 3월 5일", None), ("2026년 여름", None), ("", None),
]
CLOSED = [  # (text, period, expected weekdays, expected dates subset, expected n dates or None)
    ("", ("2026-09-01", "2026-11-30"), [], [], 0), ("월요일", ("2026-09-01", "2026-11-30"), ["MON"], [], 0),
    ("월,화", ("2026-09-01", "2026-11-30"), ["MON", "TUE"], [], 0), ("월화", ("2026-09-01", "2026-11-30"), ["MON", "TUE"], [], 0),
    ("매주 월요일", ("2026-09-01", "2026-11-30"), ["MON"], [], 0), ("월·화", ("2026-09-01", "2026-11-30"), ["MON", "TUE"], [], 0),
    ("화요일 및 목요일", ("2026-09-01", "2026-11-30"), ["TUE", "THU"], [], 0), ("토요일, 일요일", ("2026-09-01", "2026-11-30"), ["SAT", "SUN"], [], 0),
    ("월요일/수요일", ("2026-09-01", "2026-11-30"), ["MON", "WED"], [], 0), ("월요일 휴관", ("2026-09-01", "2026-11-30"), ["MON"], [], 0),
    ("매주 월요일과 화요일", ("2026-09-01", "2026-11-30"), ["MON", "TUE"], [], 0), ("휴관 없음", ("2026-09-01", "2026-11-30"), [], [], 0),
    ("월요일, 화요일, 12월 25일", ("2026-11-14", "2026-12-27"), ["MON", "TUE"], ["2026-12-25"], 1),
    ("12월 25일, 1월 1일", ("2026-12-15", "2027-02-15"), [], ["2026-12-25", "2027-01-01"], 2),
    ("2026-12-25", ("2026-12-01", "2026-12-31"), [], ["2026-12-25"], 1), ("12/25", ("2026-12-01", "2026-12-31"), [], ["2026-12-25"], 1),
    ("25일", ("2026-12-01", "2026-12-31"), [], [], 0),
    ("공휴일", ("2026-09-01", "2026-10-31"), [], ["2026-09-25", "2026-10-03", "2026-10-09"], None),
    ("월요일, 공휴일", ("2026-09-01", "2026-10-31"), ["MON"], ["2026-09-25", "2026-10-09"], None),
    ("설날, 추석", ("2026-09-01", "2027-02-28"), [], ["2026-09-25", "2027-02-07"], 7),
    ("매월 첫째 월요일", ("2026-09-01", "2026-11-30"), [], ["2026-09-07", "2026-10-05", "2026-11-02"], 3),
    ("월요일, 매월 셋째 주 화요일", ("2026-09-01", "2026-11-30"), ["MON"], ["2026-09-15", "2026-10-20", "2026-11-17"], 3),
    ("매월 마지막 수요일", ("2026-09-01", "2026-11-30"), [], ["2026-09-30", "2026-10-28", "2026-11-25"], 3),
    ("주말", ("2026-09-01", "2026-11-30"), ["SAT", "SUN"], [], 0),
]
GOALS = [
    ("", None, None, "with_program"), ("20대", ["20대"], None, "target"), ("20~30대 여성", ["20대", "30대"], "FEMALE", "target"),
    ("가족 관람객 늘리기", ["20대 미만", "30대", "40대"], None, "target"), ("시니어", ["50대", "60대 이상"], None, "target"),
    ("청소년", ["20대 미만"], None, "target"), ("10대", ["20대 미만"], None, "target"), ("50대 이상", ["50대", "60대 이상"], None, "target"),
    ("남성 40대", ["40대"], "MALE", "target"), ("MZ세대", ["20대", "30대"], None, "target"),
    ("관람객 최대", None, None, "with_program"), ("전시 효과 극대화", None, None, "delta"),
    ("외국인 관광객", None, None, "with_program"),
]
FACS = [("서울시립미술관", "SUPPORTED"), ("북서울", "SUPPORTED"), ("국중박", "SUPPORTED"), ("국립 중앙 박물관", "SUPPORTED"),
        ("백남준 기념관", "SUPPORTED"), ("SeMA", "SUPPORTED"), ("서울역사박물관", "NOT_SUPPORTED"), ("미술관", "AMBIGUOUS"),
        ("서울", "AMBIGUOUS"), ("박물관", "AMBIGUOUS")]

t = time.time()
ck = {}
for txt, exp in PERIOD:
    try:
        r = S.parse_period(txt)
        ck[f"period:{txt!r}"] = (r["status"] == "INVALID") if exp is None else (r.get("start_date"), r.get("end_date")) == exp
        if exp is None:
            ck[f"period_reason:{txt!r}"] = bool(r.get("reason"))
    except Exception as ex:   # noqa: BLE001
        ck[f"period:{txt!r}"] = False
for txt, (a, b), wd, ds, nd in CLOSED:
    r = S.parse_closed(txt, int(a[:4]), a, b)
    good = r["closed_weekdays"] == wd and set(ds) <= set(r["closed_dates"]) and (nd is None or len(r["closed_dates"]) == nd)
    good = good and all(a <= d <= b for d in r["closed_dates"])
    ck[f"closed:{txt!r}"] = good
for txt, ages, sex, obj in GOALS:
    r = S.parse_goal(txt)
    tg = r["target"] or {}
    ck[f"goal:{txt!r}"] = tg.get("ages") == ages and tg.get("sex") == sex and r["objective"] == obj
ck["goal_notice_foreigner"] = bool(S.parse_goal("외국인 관광객")["notes"])
for txt, st in FACS:
    ck[f"facility:{txt!r}"] = S.parse_facility(txt)["status"] == st
record("A 입력 해석", f"{len(ck)}개 표현", ck, sec=time.time() - t)

# ====================================================================== helpers
eng = S._engine()
fd = pd.read_parquet(WCFG.DATA / "facility_daily.parquet")
fd["date"] = pd.to_datetime(fd.date)


def ind_days(fac_closed: set, start, end, closed_w, closed_d):
    d = pd.date_range(start, end)
    return int(sum(1 for x in d if NAMES[x.weekday()] not in closed_w and str(x.date()) not in closed_d
                   and x.weekday() not in fac_closed and (x.month, x.day) != (1, 1)))


def hist_per_day(fac, months):
    h = fd[(fd.facility == fac) & (fd.date.dt.year == 2025) & fd.date.dt.month.isin(months) & (fd.visitors > 0)]
    return float(h.visitors.mean()) if len(h) else np.nan


def sim_only(fac_id, start, end, dows, cdates, target=None):
    p = {"facility": fac_id, "start_date": start, "end_date": end, "days_of_week": dows, "closed_dates": cdates,
         "target": target or {"ages": ["20대"]}}
    return eng.simulate(p)


# ====================================================================== B. supported facilities
B = [
    dict(facility="서울시립미술관 서소문본관", period="26년 4월 1일 ~ 26년 5월 31일", closed="월요일", goal="20대 방문객 증가",
         program_name="봄 기획전", description="동시대 회화 기획전", fee="무료", interview=IV_ON),
    dict(facility="북서울미술관", period="2026년 11월 14일~2026년 12월 27일", closed="월요일, 화요일, 12월 25일", goal="가족 관람객 늘리기",
         program_name="미디어아트 체험전", description="미디어아트와 사운드 설치 중심의 체험형 전시", fee="무료", interview=IV_ON),
    dict(facility="국립중앙박물관", period="2026.07.01~2026.08.31", closed="", goal="관람객 최대", interview=IV_ON,
         program_name="여름 특별전", fee="유료"),
    dict(facility="남서울미술관", period="26년 10월 3일~26년 10월 18일", closed="월,화,수,목,금", goal="전시 효과 극대화"),
    dict(facility="서울시립 사진미술관", period="26년 11월 1일~12월 31일", closed="매주 월요일", goal="20~30대 여성"),
    dict(facility="미술아카이브", period="2026년 12월 15일 ~ 2027년 2월 15일", closed="월요일, 1월 1일", goal=""),
    dict(facility="백남준기념관", period="2026-05-01 ~ 2026-05-31", closed="월요일", goal="시니어"),
    dict(facility="국립중앙박물관", period="2026년 9월 1일~2026년 10월 31일", closed="공휴일", goal="외국인 관광객"),
    dict(facility="국립중앙박물관", period="2027년 1월 1일~2027년 12월 31일", closed="", goal="20대"),
    dict(facility="북서울", period="2026년 7월 1일 ~ 2026년 7월 1일", closed="", goal=""),
    dict(facility="서소문", period="26년 7월 20일~26년 8월 30일", closed="월요일, 매월 첫째 화요일", goal="청소년"),
    dict(facility="국중박", period="2028년 2월 1일~2028년 3월 31일", closed="설날", goal="남성 40대"),
    dict(facility="남서울", period="2026년 3월 1일~2026년 6월 30일", closed="토요일, 일요일", goal="50대 이상"),
    dict(facility="사진미술관", period="２６년 ９월 １일～２６년 ９월 ３０일", closed="월화", goal="MZ세대"),
    dict(facility="북서울미술관", period="2026년 11월 14일~2026년 12월 27일", closed="월요일, 화요일", goal="관람객 6만명"),
    dict(facility="국립중앙박물관", period="2026년 9월 1일~2026년 11월 30일", closed="", goal="20대 15만 명"),
]
for c in B:
    name = f"{c['facility']} | {c['period']} | 휴관 '{c['closed']}' | 목표 '{c['goal']}'"
    t = time.time()
    try:
        o = S.run(**{**c, "interview": c.get("interview", False)})
        sec = time.time() - t
        ck = {"status": o["status"] == "COMPLETED"}
        p, sim, plan = o["parsed_input"], o["simulation"], o["plan"]
        s = sim["summary"]
        fac = plan["facility"]
        fc = eng.closed_dow.get(fac, set())
        nind = ind_days(fc, plan["start_date"], plan["end_date"], p["closed"]["closed_weekdays"], p["closed"]["closed_dates"])
        ck["operating_days_independent"] = sim["program"]["operating_days"] == nind
        ck["with_ge_base_gt0"] = s["with_program_visitors"] >= s["baseline_visitors"] > 0
        ck["uplift_le_cap"] = s["with_program_visitors"] <= s["baseline_visitors"] * eng.uplift_cap * 1.01 + 10
        ck["weekly_sum"] = abs(sum(w["baseline"] for w in sim["weekly"]) - s["baseline_visitors"]) <= 10 * len(sim["weekly"])
        ck["interval_contains"] = sim["uncertainty"]["baseline_80"][0] <= s["baseline_visitors"] <= sim["uncertainty"]["baseline_80"][1]
        ck["interval_v2_span_level"] = "(v2)" in sim["uncertainty"]["calibration"]["method"]
        if p["goal"].get("goal_visitors"):
            gp = o.get("goal_probability") or {}
            ck["goal_prob_present"] = 0 <= gp.get("probability_pct", -1) <= 100
            ck["goal_in_card"] = any(r["question"].startswith("목표 인원") for r in o["decision_card"]["rows"])
            # metamorphic: a higher goal can never be more likely
            import enhance
            hi_ = enhance.goal_probability(fac, gp["predicted"], gp["goal"] * 1.3, plan["start_date"], plan["end_date"])
            ck["meta_goal_monotone"] = hi_["probability_pct"] <= gp["probability_pct"]
        # v3 duration what-if: shorter -> fewer, longer -> more; operating days independent; goal prob monotone in length
        du = o.get("duration_options")
        span = (pd.Timestamp(plan["end_date"]) - pd.Timestamp(plan["start_date"])).days + 1
        if span >= 28 and span <= 300:
            ck["duration_present"] = bool(du and du["options"])
        if du and du.get("options"):
            cur_v = du["current"]["visitors"]
            ck["duration_monotone"] = all((x["visitors"] > cur_v) == (x["change_days"] > 0) for x in du["options"])
            ck["duration_opdays_independent"] = all(
                x["operating_days"] == ind_days(fc, plan["start_date"], x["end_date"], p["closed"]["closed_weekdays"],
                                                [d_ for d_ in p["closed"]["closed_dates"] if d_ <= x["end_date"]])
                for x in du["options"])
            ck["duration_in_card"] = any(r["question"].startswith("기간을") for r in o["decision_card"]["rows"])
            if du["current"].get("goal_probability_pct") is not None:
                seq = sorted([(0, du["current"]["goal_probability_pct"])] + [(x["change_days"], x["goal_probability_pct"]) for x in du["options"]])
                ck["duration_goal_prob_monotone"] = all(a[1] <= b[1] for a, b in zip(seq, seq[1:]))
        # v3 추천 기획안: re-simulated independently, never worse on its objective, user's closure rule kept
        rp = o.get("recommended_plan") or {}
        bw = o.get("best_windows") or {}
        if bw.get("top"):
            ck["rec_present"] = rp.get("status") == "COMPLETED"
        if rp.get("status") == "COMPLETED":
            R_ = rp["recommended_plan"]
            q_ = dict(plan, start_date=R_["start_date"], end_date=R_["end_date"], days_of_week=R_["days_of_week"], closed_dates=R_["closed_dates"])
            o_ = eng.simulate(q_)
            ck["rec_resim_independent"] = o_["summary"]["with_program_visitors"] == rp["result"]["recommended"]["visitors"]
            ck["rec_opdays_independent"] = rp["result"]["recommended"]["operating_days"] == ind_days(
                fc, R_["start_date"], R_["end_date"], p["closed"]["closed_weekdays"],
                S.parse_closed(c.get("closed", ""), int(R_["start_date"][:4]), R_["start_date"], R_["end_date"])["closed_dates"])
            ck["rec_closure_rule_kept"] = set(R_["days_of_week"]) == set(plan["days_of_week"])
            moved = any(x["item"] == "운영 기간" and x["recommended"] != "유지" for x in rp["changes"])
            if bw.get("objective") == "delta":
                ck["rec_no_move_on_effect_size"] = not moved
            if moved:
                t0 = bw["top"][0]
                ck["rec_move_rule"] = t0["vs_current_pct"] >= 10 and t0["reliability"] in ("순위 신뢰 가능", "우세 가능성")
                key_ = "target_visitors" if bw.get("objective") == "target" else "visitors"
                ck["rec_not_worse"] = (rp["result"]["recommended"].get(key_) or 0) >= (rp["result"]["current"].get(key_) or 0)
            if rp["result"]["current"].get("goal_probability_pct") is not None:
                ck["rec_goal_prob_not_lower"] = (rp["result"]["recommended"].get("goal_probability_pct") or 0) >= rp["result"]["current"]["goal_probability_pct"]
            ck["rec_in_report"] = "## 추천 기획안" in o["report"]["text"]
        months = sorted({d.month for d in pd.date_range(plan["start_date"], plan["end_date"])})
        hp = hist_per_day(fac, months)
        per = s["baseline_visitors"] / max(nind, 1)
        ck["level_plausible_0.3x_3x_of_2025"] = bool(np.isnan(hp) or 0.3 * hp <= per <= 3 * hp)
        ta = sim.get("target_audience") or {}
        vw = ta.get("visitor_weighted") or {}
        ck["target_le_total"] = (vw.get("with_program") or 0) <= s["with_program_visitors"]
        if (plan.get("target") or {}).get("ages") and set(plan["target"]["ages"]) == set(E.AGES) and not plan["target"].get("sex"):
            ck["all_ages_share_100"] = abs(vw.get("share_pct", 100) - 100) < 1
        bw = o["best_windows"]
        vals = [x["objective_value"] for x in bw["top"]]
        ck["windows_sorted"] = vals == sorted(vals, reverse=True)
        _sp = (pd.Timestamp(plan["end_date"]) - pd.Timestamp(plan["start_date"])).days + 1          # span-specific rule (exp_window_spans.py)
        _t, _l = (50, 30) if _sp <= 3 else (50, 20) if _sp <= 10 else (30, 20) if _sp <= 21 else (20, 10)
        ck["windows_reliability_rule"] = all(
            x["reliability"] == ("순위 신뢰 가능" if abs(x["vs_current_pct"]) >= _t else "우세 가능성" if abs(x["vs_current_pct"]) >= _l
                                 else "차이 불확실") for x in bw["top"])
        ck["windows_pct_matches_values"] = all(abs(100 * (x["objective_value"] / bw["current"]["value"] - 1) - x["vs_current_pct"]) < 0.6
                                               for x in bw["top"]) if bw["current"]["value"] else True
        when_row = next((r for r in o["decision_card"]["rows"] if r["question"].startswith("언제")), None)
        if when_row and bw["top"] and abs(bw["top"][0]["vs_current_pct"]) >= 10:
            ck["card_period_pct_matches"] = f"{bw['top'][0]['vs_current_pct']:+.0f}%" in when_row["answer"]
        ck["explain_5"] = len(o["explain"]["drivers"]) == 5
        ck["sensitivity_6"] = len(o["sensitivity"]["scenarios"]) == 6
        sp = o["sensitivity"]["max_min_spread_pct"]
        ck["robustness_label"] = o["sensitivity"]["robustness"] == ("높음" if sp < 15 else "보통" if sp < 35 else "낮음")
        wc = o["weekday_contribution"]
        ck["weekday_sum"] = abs(sum(r["visitors"] for r in wc["rows"]) - s["with_program_visitors"]) <= 10 * len(wc["rows"])
        ck["weekday_only_operating"] = {r["weekday"] for r in wc["rows"]} <= {"월화수목금토일"[NAMES.index(d)] for d in plan["days_of_week"]}
        seg = o.get("segments", {})
        ck["segments_sum_100"] = abs(sum(x["expected_visitor_share_pct"] for x in seg.get("all", [])) - 100) < 1.5
        card = o["decision_card"]
        ck["card_rows"] = len(card["rows"]) >= 3
        ck["report_guard"] = o["report"]["backend"] == "template" or o["report"]["guard"]["passed"]
        ck["report_has_numbers"] = f"{s['with_program_visitors']:,}" in o["report"]["text"]
        if p["goal"]["notes"]:
            ck["notice_in_report"] = all(n[:15] in o["report"]["text"] for n in p["goal"]["notes"])
        if p["closed"].get("closed_holidays"):
            ck["holiday_notice"] = "공휴일·명절 휴관" in o["report"]["text"]
        # metamorphic tests on the simulator (fast, engine only)
        dw = plan["days_of_week"]
        base = sim_only(fac, plan["start_date"], plan["end_date"], dw, plan["closed_dates"])
        in_period = {NAMES[x.weekday()] for x in pd.date_range(plan["start_date"], plan["end_date"])}
        extra = [d for d in dw if d not in ("SAT", "SUN") and NAMES.index(d) not in fc and d in in_period]
        if len(dw) > 1 and extra:
            fewer = sim_only(fac, plan["start_date"], plan["end_date"], [d for d in dw if d != extra[0]], plan["closed_dates"])
            if fewer["status"] == "COMPLETED":
                ck["meta_extra_closure_lowers"] = (fewer["program"]["operating_days"] < base["program"]["operating_days"]
                                                   and fewer["summary"]["baseline_visitors"] < base["summary"]["baseline_visitors"])
        longer = sim_only(fac, plan["start_date"], str((pd.Timestamp(plan["end_date"]) + pd.Timedelta(days=14)).date()), dw, plan["closed_dates"])
        if longer["status"] == "COMPLETED" and (pd.Timestamp(plan["end_date"]) - pd.Timestamp(plan["start_date"])).days < 350:
            ck["meta_longer_period_more"] = longer["summary"]["baseline_visitors"] >= base["summary"]["baseline_visitors"]
        a20 = sim_only(fac, plan["start_date"], plan["end_date"], dw, plan["closed_dates"], {"ages": ["20대"]})
        a2030 = sim_only(fac, plan["start_date"], plan["end_date"], dw, plan["closed_dates"], {"ages": ["20대", "30대"]})
        a20f = sim_only(fac, plan["start_date"], plan["end_date"], dw, plan["closed_dates"], {"ages": ["20대"], "sex": "FEMALE"})
        g = lambda o_: (o_["target_audience"].get("visitor_weighted") or {}).get("with_program", 0)
        ck["meta_target_monotone"] = g(a20f) <= g(a20) <= g(a2030)
        again = sim_only(fac, plan["start_date"], plan["end_date"], dw, plan["closed_dates"])
        ck["deterministic"] = again["summary"] == base["summary"]
        if _nokey(o.get("interview")):
            ck.update(_nokey_checks(o["interview"]))
        elif o.get("interview"):
            iv = o["interview"]
            A = pd.DataFrame(iv["answers"])
            ck["iv_panels"] = iv["n_personas"] > 0 and iv.get("non_visitor_panel", {}).get("n", 0) > 0
            ck["iv_fields_valid"] = A.intent.isin(["가겠다", "잘 모르겠다", "안 가겠다", "기타"]).all() and A.interest.between(1, 5).all()
            lgd = set(eng.lgu.share[eng.lgu.share.FACL_ID == E.FACILITIES[fac][1]].RESD_CCW_NM.str.replace(r"\(.*\)", "", regex=True))
            ck["iv_personas_from_LG_catchment"] = A.district.isin(lgd).mean() >= 0.99
            ck["iv_persona_fields_categorical_only"] = set(A.columns) >= {"age", "sex", "district", "weekpart"} and not any(
                re.search(r"\d{3,}", str(x)) for x in A.district)
            ck["iv_caveats"] = any("주말 쏠림" in x for x in iv["caveats"]) and any("반영되지 않습니다" in x for x in iv["caveats"])
            ck["iv_in_card"] = any(r.get("interview") not in (None, "-") for r in card["rows"])
            ck["iv_visit_probability"] = A.visit_probability.notna().mean() >= 0.9 and A.visit_probability.between(0, 100).all()
            ck["iv_prob_summary"] = iv["summary"].get("visit_probability_mean") is not None
            # v3 reliability layer: rule check on every answer, stability-gated top barrier/channel, CI on probability
            chk = iv["summary"].get("answer_check") or {}
            ck["iv_answer_check"] = chk.get("n") == len(A) and 0 <= chk.get("passed", -1) <= chk["n"] and "violations" in A
            bt = iv["summary"].get("barrier_top") or {}
            ck["iv_barrier_gated"] = "stable" in bt and 0 <= bt.get("support_pct", -1) <= 100
            ci = iv["summary"].get("visit_probability_ci80")
            ck["iv_prob_ci_contains_mean"] = bool(ci) and ci[0] - 0.5 <= iv["summary"]["visit_probability_mean"] <= ci[1] + 0.5 \
                if chk.get("passed") == chk.get("n") else True
            ck["iv_card_gating_text"] = any(("재표본 지지" in str(r.get("answer")) or "판단 보류" in str(r.get("answer")))
                                            for r in card["rows"] if r["question"].startswith("무엇이 걸림돌"))
            # metamorphic: an injected contradictory answer must be caught by the guard
            import persona_interview as PI_
            ck["iv_guard_catches_injected"] = set(PI_.answer_guard(
                {"evidence": "지난 1년 전시회 9회", "visit_probability": 10, "intent": "가겠다", "interest": 1,
                 "barrier": "비용이 많이 든다"}, {"exhibition": 0, "museum": 0}, "무료")) == {"근거_불일치", "의향_확률_모순", "기획안_조건_위반"}
        info = {"operating_days": nind, "baseline": s["baseline_visitors"], "with_program": s["with_program_visitors"],
                "delta_pct": s["delta_pct"], "target": vw.get("with_program"), "best_window": bw["top"][0]["start_date"] if bw["top"] else None}
        record("B 완전 시뮬레이션", name, ck, info, sec)
    except Exception:   # noqa: BLE001
        record("B 완전 시뮬레이션", name, {}, error=traceback.format_exc()[-600:], sec=time.time() - t)

# ====================================================================== C. Tier B
import tierb  # noqa: E402

C = [
    dict(facility="서울역사박물관", period="26년 7월 1일~26년 8월 31일", closed="월요일", goal="20대 방문객 증가", interview=IV_ON, fee="무료"),
    dict(facility="국립민속박물관", period="26년 4월 1일~26년 6월 30일", closed="", goal="가족"),
    dict(facility="국립현대미술관 서울관", period="26년 11월 14일 ~ 26년 12월 27일", closed="12월 25일", goal="20~30대 여성"),
    dict(facility="리움미술관", period="2026.04.01~2026.04.30", closed="월,화,수,목,금", goal=""),
    dict(facility="서울공예박물관", period="2026년 12월 15일 ~ 2027년 2월 15일", closed="월요일, 설날", goal="시니어"),
    dict(facility="한성백제박물관", period="2026-05-01 ~ 2026-05-31", closed="월요일", goal="청소년"),
    dict(facility="가회민화박물관", period="26년 9월 1일~26년 10월 31일", closed="월요일, 추석", goal=""),
    dict(facility="서대문형무소역사관", period="26년 8월 1일~26년 8월 31일", closed="월요일", goal="20대"),
    dict(facility="국립고궁박물관", period="2027년 3월 1일~2027년 5월 31일", closed="", goal="50대 이상"),
]
for c in C:
    name = f"{c['facility']} | {c['period']} | 휴관 '{c['closed']}' | 목표 '{c['goal']}'"
    t = time.time()
    try:
        o = S.run(**{**c, "interview": c.get("interview", False)})
        sec = time.time() - t
        ref = o.get("reference_estimate", {})
        ck = {"status": o["status"] == "REFERENCE_ESTIMATE"}
        p, plan = o["parsed_input"], o["plan"]
        uc = S._TB.usual_closed(S._TB.find(c["facility"]).open_days)
        nind = ind_days(uc, plan["start_date"], plan["end_date"], p["closed"]["closed_weekdays"], p["closed"]["closed_dates"])
        ck["operating_days_independent"] = ref["operating_days"] == nind
        ck["band_contains"] = ref["band80"][0] <= ref["period_visitors_reference"] <= ref["band80"][1]
        ck["monthly_sum"] = abs(sum(m["visitors"] for m in ref["monthly"]) - ref["period_visitors_reference"]) <= 100 * len(ref["monthly"])
        lvl = ref["annual_level_used"]["visitors"]
        ck["period_le_annual"] = ref["period_visitors_reference"] <= lvl * 1.05
        ck["no_program_effect_numbers"] = "with_program_visitors" not in json.dumps(ref, ensure_ascii=False)
        if ref.get("target_reference"):
            ck["target_le_total"] = ref["target_reference"]["visitors_reference"] <= ref["period_visitors_reference"]
        bw = o.get("best_windows") or {}
        if bw.get("top"):
            vals = [x["objective_value"] for x in bw["top"]]
            ck["windows_sorted"] = vals == sorted(vals, reverse=True)
            ck["windows_pct_matches_values"] = all(abs(100 * (x["objective_value"] / bw["current"]["value"] - 1) - x["vs_current_pct"]) < 0.6
                                                   for x in bw["top"])
        ck["card_tier_b"] = o.get("decision_card", {}).get("tier") == "B" and "참고 추정" in o["report"]["text"]
        rp = o.get("recommended_plan") or {}
        if bw.get("top"):
            ck["rec_b_present"] = rp.get("status") == "COMPLETED" and rp.get("tier") == "B"
        if rp.get("status") == "COMPLETED":
            R_ = rp["recommended_plan"]
            e_ = S._TB.estimate(c["facility"], R_["start_date"], R_["end_date"], R_["days_of_week"], R_["closed_dates"],
                                (p["goal"].get("target") or {}).get("ages"))
            ck["rec_b_reestimate_independent"] = e_["period_visitors_reference"] == rp["result"]["recommended"]["visitors"]
            ck["rec_b_no_duration_change"] = (pd.Timestamp(R_["end_date"]) - pd.Timestamp(R_["start_date"])).days == \
                (pd.Timestamp(plan["end_date"]) - pd.Timestamp(plan["start_date"])).days
            if any(x["item"] == "운영 기간" and x["recommended"] != "유지" for x in rp["changes"]):
                need = 20 if "HIGH 아님" in str(bw.get("validation_basis", "")) else 10
                ck["rec_b_move_rule"] = bw["top"][0]["vs_current_pct"] >= need
        ck["history_present"] = len([k for k in ref.get("history", {}) if isinstance(k, int)]) >= 1
        if c["facility"] in ("서대문형무소역사관", "서대문자연사박물관"):
            ck["own_history_profile"] = "자기 시설 월별 공식 실적" in ref["profile_method"]
        # metamorphic: one more closed weekday lowers the estimate; longer period raises it
        dw = plan["days_of_week"]
        e0 = S._TB.estimate(c["facility"], plan["start_date"], plan["end_date"], dw, plan["closed_dates"])
        in_period = {NAMES[x.weekday()] for x in pd.date_range(plan["start_date"], plan["end_date"])}
        extra = [d for d in dw if d not in ("SAT", "SUN") and NAMES.index(d) not in uc and d in in_period]
        if len(dw) > 1 and extra:
            e1 = S._TB.estimate(c["facility"], plan["start_date"], plan["end_date"], [d for d in dw if d != extra[0]], plan["closed_dates"])
            ck["meta_extra_closure_lowers"] = e1["period_visitors_reference"] < e0["period_visitors_reference"]
        e2 = S._TB.estimate(c["facility"], plan["start_date"], str((pd.Timestamp(plan["end_date"]) + pd.Timedelta(days=14)).date()), dw,
                            plan["closed_dates"])
        ck["meta_longer_period_more"] = e2["period_visitors_reference"] >= e0["period_visitors_reference"]
        if c.get("interview"):
            iv = o.get("interview", {})
            if _nokey(iv):
                ck.update(_nokey_checks(iv))
            else:
                ck["iv_ran_on_LG_panel"] = iv.get("n_personas", 0) > 0
        info = {"operating_days": nind, "estimate": ref["period_visitors_reference"], "band80": ref["band80"],
                "level": ref["annual_level_used"]["year"], "flags": [k for k in ref.get("history", {}) if str(k).startswith("flag")]}
        record("C 참고 추정", name, ck, info, sec)
    except Exception:   # noqa: BLE001
        record("C 참고 추정", name, {}, error=traceback.format_exc()[-600:], sec=time.time() - t)

# ====================================================================== D. other paths
D = [
    ("공연장 벤치마크", dict(facility="마포아트센터", period="26년 9월 1일~26년 10월 31일", closed="", goal="30대"), "SCALE_BENCHMARK"),
    ("공연장 벤치마크", dict(facility="세종문화회관", period="26년 9월 1일~26년 10월 31일", closed="월요일", goal=""), "SCALE_BENCHMARK"),
    ("공연장 벤치마크", dict(facility="광화문아트홀", period="26년 12월 1일~26년 12월 31일", closed="월요일", goal=""), "SCALE_BENCHMARK"),
    ("공연장 벤치마크", dict(facility="성수아트홀", period="27년 3월 1일~27년 4월 30일", closed="", goal=""), "SCALE_BENCHMARK"),
    ("공연장 벤치마크", dict(facility="노원문화예술회관", period="26년 12월 1일~26년 12월 31일", closed="", goal=""), "SCALE_BENCHMARK"),
    ("LG 진단만", dict(facility="예술의전당", period="26년 7월 1일~26년 8월 31일", closed="", goal="20대"), "UNSUPPORTED"),
    ("미등록 시설", dict(facility="가상의미술관123", period="26년 7월 1일~26년 8월 31일"), "UNSUPPORTED"),
    ("모호한 이름", dict(facility="미술관", period="26년 7월 1일~26년 8월 31일"), "INVALID_INPUT"),
    ("모호한 이름", dict(facility="서울", period="26년 7월 1일~26년 8월 31일"), "INVALID_INPUT"),
    ("잘못된 입력", dict(facility="북서울미술관", period="26년 8월 31일~26년 7월 1일"), "INVALID_INPUT"),
    ("잘못된 입력", dict(facility="북서울미술관", period="26년 7월 1일~26년 7월 31일", closed="월,화,수,목,금,토,일"), "INVALID_INPUT"),
    ("잘못된 입력", dict(facility="북서울미술관", period="2026년 여름"), "INVALID_INPUT"),
    ("잘못된 입력", dict(facility="국립중앙박물관", period="26년 1월 1일~27년 6월 30일"), "INVALID_INPUT"),
    ("잘못된 입력", dict(facility="국립중앙박물관", period="26년 2월 30일~26년 3월 5일"), "INVALID_INPUT"),
    ("잘못된 입력", dict(facility="북서울미술관", period="7월 1일~8월 31일"), "INVALID_INPUT"),
    ("잘못된 입력", dict(facility="북서울미술관", period="26년 7월 6일~26년 7월 7일", closed="월요일, 화요일"), "INVALID_INPUT"),
]
for label, c, st in D:
    t = time.time()
    try:
        o = S.run(**c, interview=False)
        ck = {"status": o["status"] == st}
        if st == "INVALID_INPUT":
            msg = o.get("reason") or o.get("simulation", {}).get("reason") or ""
            ck["korean_reason"] = bool(re.search(r"[가-힣]", msg))
        if st == "SCALE_BENCHMARK":
            ck["has_users"] = (o["reference_estimate"].get("annual_users_2024") or 0) > 0
            ck["no_period_numbers"] = "period_visitors_reference" not in o["reference_estimate"]
            # v3 KOPIS block: recomputed independently from the monthly table; range contains the point; honest limits
            kp = o["reference_estimate"].get("kopis")
            ck["kopis_present"] = bool(kp)
            if kp:
                KM = pd.read_parquet(WCFG.DATA / "kopis_monthly.parquet")
                r12 = kp["recent_12m"]
                ind = KM[(KM.facility == kp["kopis_venue"]) & (KM.month >= r12["from"]) & (KM.month <= r12["to"])]
                ck["kopis_12m_independent"] = int(ind.tickets.sum()) == r12["tickets"] and int(ind.shows.sum()) == r12["shows"]
                if kp.get("per_show"):
                    ps = kp["per_show"]
                    ck["kopis_per_show_in_range"] = ps["range80_next_year"][0] <= ps["tickets_per_show"] <= ps["range80_next_year"][1]
                    ck["kopis_per_show_math"] = abs(ps["tickets_per_show"] - r12["tickets"] / r12["shows"]) <= 1
                ck["kopis_limits_stated"] = "검증 실패" in kp["not_provided"] and "예매" in kp["caveat"]
                ck["kopis_in_report"] = "KOPIS" in o["report"]["text"] and "%" in o["report"]["text"]
        if c["facility"] == "예술의전당":
            ck["diagnosis_only"] = o.get("diagnosis", {}).get("status") == "DIAGNOSIS_ONLY"
            ck["diag_no_counts"] = "visitor_counts" in o.get("diagnosis", {}).get("not_provided", {})
        record(f"D {label}", f"{c['facility']} | {c['period']} | 휴관 '{c.get('closed', '')}'", ck,
               {"status": o["status"], "reason": (o.get("reason") or o.get("simulation", {}).get("reason") or "")[:80]}, time.time() - t)
    except Exception:   # noqa: BLE001
        record(f"D {label}", c["facility"], {}, error=traceback.format_exc()[-600:])

# ====================================================================== E. failure isolation
class _Boom:
    def run(self, *a, **k):
        raise RuntimeError("simulated LLM outage (quota exceeded)")


_saved = S._VI
S._VI = _Boom()
t = time.time()
try:
    for fac_ in ("북서울미술관", "서울역사박물관"):
        o = S.run(fac_, "2026년 11월 14일~2026년 12월 27일", "월요일", "가족", interview=True)
        ck = {"status_ok": o["status"] in ("COMPLETED", "REFERENCE_ESTIMATE"),
              "interview_unavailable": (o.get("interview") or {}).get("status") == "UNAVAILABLE",
              "report_still_present": bool(o.get("report", {}).get("text")),
              "notice_explains": any("가상인터뷰를 실행하지 못했습니다" in n for n in o.get("notices", [])),
              "card_still_present": len(o.get("decision_card", {}).get("rows", [])) >= 3}
        record("E 장애 대응", f"LLM 장애 시 {fac_}", ck, sec=time.time() - t)
finally:
    S._VI = _saved

# ====================================================================== summary
n_ok = sum(r["pass"] for r in results)
n_ck = sum(len(r["checks"]) for r in results)
n_ck_ok = sum(sum(bool(v) for v in r["checks"].values()) for r in results)
print(f"\n{n_ok}/{len(results)} cases PASS, checks {n_ck_ok}/{n_ck}")
(RES / "validation_extensive.json").write_text(json.dumps(results, ensure_ascii=False, indent=2, default=str), encoding="utf-8")
md = ["# 정밀 검증 결과", "", f"- 케이스 {n_ok}/{len(results)} 통과, 점검 항목 {n_ck_ok}/{n_ck} 통과", "",
      "| 그룹 | 케이스 | 결과 | 시간(초) | 주요 수치 / 실패 항목 |", "|---|---|---|---|---|"]
for r in results:
    bad = [k for k, v in r["checks"].items() if not v]
    info = ", ".join(f"{k}={v}" for k, v in r["info"].items()) if r["info"] else ""
    md.append(f"| {r['group']} | {r['case']} | {'통과' if r['pass'] else '실패'} | {r['seconds'] and round(r['seconds'])} | "
              f"{'실패: ' + ', '.join(bad) if bad else info}{' ERROR' if r['error'] else ''} |")
(RES / "validation_extensive.md").write_text("\n".join(md), encoding="utf-8")
