"""조건 조합 검증 (v3.2): 완전 시뮬레이션 7개 시설을 모두 같은 양의 조건 조합으로 시험합니다.

  G  격자     : 시설마다 계절 4 x 기간 길이 4(1일·2주·2개월·6개월) = 16건, 휴관 8종·목표 6종을 돌려 가며 배정
                -> 응답 형식, 합계 일치, 80% 범위, 목표·확률 범위, 성·연령 12집단, 추천안·판단표·보고서, 수준 타당성
  M  방향성   : 시설마다 휴관 추가 -> 감소, 기간 연장 -> 증가, 시설 정기휴관과 같은 요일 입력 -> 변화 없음,
                여성 한정 목표 <= 전체 목표, 목표 인원을 키우면 확률 감소, 같은 입력 2회 -> 같은 결과
가상인터뷰는 끕니다(LLM 호출 없음, 비용 0). 결과: runtime/reports/validate_grid.json

  python -X utf8 tests/validate_grid.py [--only 북서울미술관]
"""
from __future__ import annotations

import json
import re
import sys
import time
from datetime import date, timedelta
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "src"))
import whatif  # noqa: E402
from whatif import config as WCFG  # noqa: E402
import engine as E  # noqa: E402

FAC = {"SeMA_서소문본관": "서울시립미술관 서소문본관", "SeMA_북서울미술관": "북서울미술관", "SeMA_남서울미술관": "남서울미술관",
       "SeMA_미술아카이브": "미술아카이브", "SeMA_백남준기념관": "백남준기념관", "SeMA_사진미술관": "사진미술관",
       "NMK_국립중앙박물관": "국립중앙박물관"}
SEASONS = [("봄", date(2027, 3, 2)), ("여름", date(2027, 6, 15)), ("가을", date(2027, 9, 1)), ("겨울", date(2027, 12, 1))]
DURS = [("1일", 1), ("2주", 14), ("2개월", 61), ("6개월", 182)]
CLOSED = ["", "월요일", "월요일, 화요일", "공휴일", "설날, 추석", "매월 첫째 화요일", "토요일, 일요일", "월요일, 12월 25일"]
GOALS = ["", "20대", "관람객 5000명", "30대 여성", "가족 관람객 늘리기", "40대 3000명"]
BAD = ("nan", "None", "inf", "{'", "-0%")

results = []


def record(group, name, checks, info=None, sec=None, error=None):
    ok = error is None and all(checks.values())
    results.append({"group": group, "case": name, "pass": ok, "seconds": sec, "checks": checks, "info": info or {}, "error": error})
    bad = [k for k, v in checks.items() if not v]
    print(("PASS " if ok else "FAIL ") + f"[{group}] {name}" + (f" ({sec:.0f}s)" if sec else "") + (f" {bad}" if bad else "")
          + (f" ERROR {error[:200]}" if error else ""), flush=True)


def call(fac, start, end, closed="", goal=""):
    t = time.time()
    r = whatif.run({"facility": FAC[fac], "period": f"{start:%Y년 %m월 %d일}~{end:%Y년 %m월 %d일}", "closed": closed,
                    "goal": goal, "interview": False})
    return r, time.time() - t


# historical daily mean of open days per facility x calendar month (2025 = the year every facility has)
eng = E.Engine()
fd = eng.fd[(eng.fd.date.dt.year == 2025) & (eng.fd.visitors > 0)]
# drop each facility's first 90 open days: a new building's opening rush is not its normal level (사진미술관 opened 2025-05;
# same rule as the engine's effect model)
first = fd.groupby("facility").date.transform("min")
opened_2025 = first > "2025-02-01"     # only a facility that really opened in 2025 (data simply starts on 1 Jan for the rest)
fd = fd[~opened_2025 | ((fd.date - first).dt.days >= 90)]
HIST = fd.assign(m=fd.date.dt.month).groupby(["facility", "m"]).visitors.mean().to_dict()


def plausible(fac, start, end, base, days):
    ms = sorted({(start + timedelta(i)).month for i in range((end - start).days + 1)})
    refs = [HIST[(fac, m)] for m in ms if (fac, m) in HIST]
    if not refs:   # no normal-level 2025 record for these months (사진미술관 opened 2025-05) -> nothing to compare, not a failure
        return None, True
    ratio = (base / days) / (sum(refs) / len(refs)) if days else None
    return ratio, ratio is not None and 1 / 3 <= ratio <= 3


def grid_checks(fac, start, end, closed, goal, r):
    res = r.get("result") or {}
    sim = res.get("simulation") or {}
    s, prog = sim.get("summary") or {}, sim.get("program") or {}
    B, P, days = s.get("baseline_visitors") or 0, s.get("with_program_visitors") or 0, prog.get("operating_days") or 0
    wk = sim.get("weekly") or []
    lo, hi = ((sim.get("uncertainty") or {}).get("baseline_80") or [None, None])[:2]
    ta = sim.get("target_audience") or {}
    gp = res.get("goal_probability") or {}
    seg = (res.get("segments") or {}).get("all") or []
    rp = res.get("recommended_plan") or {}
    rep = (res.get("report") or {}).get("text") or ""
    ratio, plaus = plausible(fac, start, end, B, days)
    calendar_days = (end - start).days + 1
    c = {
        "ok_completed": r.get("ok") is True and r.get("status") == "COMPLETED",
        "days_in_range": 0 < days <= calendar_days,
        "days_identity": days + prog.get("excluded_facility_closed_days", 0) + prog.get("excluded_user_closed_days", 0) == calendar_days,
        "visitors_positive": B > 0 and P >= B,
        "weekly_sum_matches": bool(wk) and abs(sum(w["baseline"] for w in wk) - B) <= max(10 * len(wk), 0.01 * B),
        "weekly_days_sum": sum(w["days"] for w in wk) == days,
        "interval_contains": lo is not None and lo <= B <= hi,
        "target_le_total": ta.get("baseline") is None or ta["baseline"] <= B,
        "goal_prob_range": not gp or gp.get("probability_pct") is None or 0 <= gp["probability_pct"] <= 100,
        "segments_12_sum100": len(seg) == 12 and abs(sum(x.get("expected_visitor_share_pct") or 0 for x in seg) - 100) < 1.0,
        "segments_quality_flag": (res.get("segments") or {}).get("sample_quality") in ("OK", "LOW"),
        "recommended_plan": rp.get("status") in ("COMPLETED", "UNAVAILABLE", "NOT_APPLICABLE") and bool(rp.get("verdict")),
        "decision_card": bool((res.get("decision_card") or {}).get("rows")),
        "best_windows": (res.get("best_windows") or {}).get("status") is not None,
        "report_clean": len(rep) > 200 and not any(b in rep for b in BAD),
        "level_plausible": plaus,
    }
    if "명" in goal:
        c["goal_number_parsed"] = gp.get("goal") == int(re.search(r"(\d+)\s*명", goal).group(1))
    info = {"days": days, "baseline": B, "with": P, "ratio_vs_2025": round(ratio, 2) if ratio else None,
            "target": ta.get("baseline"), "seg_quality": (res.get("segments") or {}).get("sample_quality"), "goal_prob": gp.get("probability_pct"), "verdict": rp.get("verdict")}
    return c, info


def run_grid(fac, fi):
    for si, (sname, s0) in enumerate(SEASONS):
        for di, (dname, n) in enumerate(DURS):
            i = si * 4 + di
            start = s0
            closed = CLOSED[(i + fi) % len(CLOSED)]
            if n == 1:   # one-day run: pick an open Saturday so the single day is never a closed day
                while start.weekday() != 5 or start in E.KR:
                    start += timedelta(1)
                closed = ""
            end = start + timedelta(n - 1)
            goal = GOALS[(i + 2 * fi) % len(GOALS)]
            name = f"{FAC[fac]} {sname}·{dname} 휴관='{closed}' 목표='{goal}'"
            try:
                r, sec = call(fac, start, end, closed, goal)
                c, info = grid_checks(fac, start, end, closed, goal, r)
                record("G 격자", name, c, info, sec)
            except Exception as ex:  # noqa: BLE001
                record("G 격자", name, {}, error=f"{type(ex).__name__}: {ex}")


def summ(r):
    sim = (r.get("result") or {}).get("simulation") or {}
    return (sim.get("summary") or {}).get("baseline_visitors"), (sim.get("program") or {}).get("operating_days"), sim


def run_meta(fac):
    s, e = date(2027, 9, 1), date(2027, 10, 31)
    try:
        base, _ = call(fac, s, e)
        B0, D0, sim0 = summ(base)
        # facility's own weekly closed day typed again -> nothing changes; another weekday -> fewer days & visitors
        own = sorted(eng.closed_dow.get(fac, set()))
        names = ["월요일", "화요일", "수요일", "목요일", "금요일", "토요일", "일요일"]
        extra = next(d for d in (2, 3, 1) if d not in own)     # 수/목/화
        r1, _ = call(fac, s, e, names[extra])
        B1, D1, _ = summ(r1)
        c = {"closure_fewer_days": D1 < D0, "closure_fewer_visitors": B1 < B0}
        if own:
            r2, _ = call(fac, s, e, names[own[0]])
            B2, D2, _ = summ(r2)
            c["same_as_facility_closed_no_change"] = (B2, D2) == (B0, D0)
        r3, _ = call(fac, s, date(2027, 11, 30))
        B3, D3, _ = summ(r3)
        c["longer_more_days"] = D3 > D0
        c["longer_more_visitors"] = B3 > B0
        r4, _ = call(fac, s, e)
        c["deterministic"] = json.dumps(r4["result"], sort_keys=True) == json.dumps(base["result"], sort_keys=True)
        a, _ = call(fac, s, e, goal="30대")
        f, _ = call(fac, s, e, goal="30대 여성")
        ta, tf = (summ(a)[2].get("target_audience") or {}).get("baseline"), (summ(f)[2].get("target_audience") or {}).get("baseline")
        c["female_subset_le_all"] = ta is not None and tf is not None and tf <= ta
        g1, _ = call(fac, s, e, goal="관람객 1000명")
        g2, _ = call(fac, s, e, goal=f"관람객 {max(1000, int(B0 * 2))}명")
        p1, p2 = (g1["result"].get("goal_probability") or {}).get("probability_pct"), (g2["result"].get("goal_probability") or {}).get("probability_pct")
        c["bigger_goal_lower_prob"] = p1 is not None and p2 is not None and p2 <= p1
        record("M 방향성", FAC[fac], c, {"base": B0, "days": D0, "extra_closed": B1, "longer": B3, "target_30s": ta,
                                       "target_30s_f": tf, "p_small": p1, "p_big": p2})
    except Exception as ex:  # noqa: BLE001
        record("M 방향성", FAC[fac], {}, error=f"{type(ex).__name__}: {ex}")


if __name__ == "__main__":
    only = sys.argv[sys.argv.index("--only") + 1] if "--only" in sys.argv else None
    t0 = time.time()
    for fi, fac in enumerate(FAC):
        if only and only not in FAC[fac]:
            continue
        run_grid(fac, fi)
        run_meta(fac)
    n, ok = len(results), sum(r["pass"] for r in results)
    checks = sum(len(r["checks"]) for r in results)
    good = sum(sum(r["checks"].values()) for r in results)
    print(f"\n{ok}/{n} cases PASS, checks {good}/{checks}, {time.time() - t0:.0f}s")
    WCFG.REPORTS.mkdir(parents=True, exist_ok=True)
    (WCFG.REPORTS / "validate_grid.json").write_text(json.dumps(results, ensure_ascii=False, indent=1, default=str), encoding="utf-8")
    sys.exit(0 if ok == n else 1)
