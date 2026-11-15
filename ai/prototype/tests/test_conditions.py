"""Scenario tests: does the simulator behave correctly for every input condition, not only '20s'?

Part 1 (logic, PASS/FAIL): closures, weekdays, duration, timing, facility closed days, targets, invalid input,
       weekly sum = total, determinism, input_application flags.
Part 2 (accuracy vs actual, out-of-sample): does the forecast follow the REAL effect of each condition?
  - timing (month)   : NMK train<=2023 -> 2024 monthly shares; SeMA leave-one-month-out monthly totals
  - weekday/weekend  : same holdouts, weekend/weekday per-day ratio per facility
  - holidays         : holiday vs normal-day ratio (NMK 2024)
  - audience target  : Culture+ composition vs an outside reference is NOT available -> reported as unverified
"""
from __future__ import annotations

import json
import sys
import warnings
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "src"))
import whatif  # noqa: E402,F401  (sets up module paths)
from whatif import config as WCFG  # noqa: E402
import lightgbm as lgb  # noqa: E402
import numpy as np  # noqa: E402
import pandas as pd  # noqa: E402

import engine as E  # noqa: E402

warnings.filterwarnings("ignore")
eng = E.Engine()
R: dict = {"logic": [], "accuracy": {}}


def check(name, ok, detail=""):
    R["logic"].append({"test": name, "pass": bool(ok), "detail": detail})
    print(("PASS " if ok else "FAIL ") + name, detail)


def sim(**kw):
    base = {"facility": "SeMA_서소문본관", "start_date": "2026-04-01", "end_date": "2026-04-28", "event_type": "EXHIBITION"}
    return eng.simulate({**base, **kw})


# ------------------------------------------------------------------ Part 1: logic
a = sim()
b = sim(closed_dates=["2026-04-08", "2026-04-09", "2026-04-10"])
check("휴관일 추가 시 운영일·관람객 감소", b["program"]["operating_days"] == a["program"]["operating_days"] - 3
      and b["summary"]["baseline_visitors"] < a["summary"]["baseline_visitors"],
      f'{a["program"]["operating_days"]}일 {a["summary"]["baseline_visitors"]:,} → {b["program"]["operating_days"]}일 {b["summary"]["baseline_visitors"]:,}')
mon = sim(closed_dates=[], days_of_week=["MON"])
check("시설 정기휴관(월) 자동 제외", mon["status"] == "INVALID_INPUT", mon.get("reason", ""))
wd = sim(days_of_week=["TUE", "WED", "THU", "FRI"])
we = sim(days_of_week=["SAT", "SUN"])
al = sim()
check("요일 분할 합 = 전체(±2%)", abs(wd["summary"]["baseline_visitors"] + we["summary"]["baseline_visitors"]
                                    - al["summary"]["baseline_visitors"]) <= 0.02 * al["summary"]["baseline_visitors"],
      f'평일 {wd["summary"]["baseline_visitors"]:,} + 주말 {we["summary"]["baseline_visitors"]:,} vs 전체 {al["summary"]["baseline_visitors"]:,}')
for fac in E.FACILITIES:
    tot = [eng.simulate({"facility": fac, "start_date": "2026-05-01", "end_date": f"2026-05-{d:02d}"})["summary"]
           for d in (7, 14, 21, 28)]
    base = [t["baseline_visitors"] for t in tot]
    check(f"기간 연장 시 관람객 증가 [{fac}]", all(x < y for x, y in zip(base, base[1:])),
          "기준 " + " < ".join(f"{x:,}" for x in base) + " | 증감 " + ", ".join(f'{t["delta_pct"]:+.1f}%' for t in tot))
ups = []
for fac in E.FACILITIES:
    for m in range(1, 13):
        o = eng.simulate({"facility": fac, "start_date": f"2026-{m:02d}-03", "end_date": f"2026-{m:02d}-28"})
        ups.append(dict(facility=fac, month=m, base=o["summary"]["baseline_visitors"], delta_pct=o["summary"]["delta_pct"]))
ups = pd.DataFrame(ups)
check("모든 시설·월에서 포함 ≥ 미포함", (ups.delta_pct >= 0).all(),
      f"증감 범위 {ups.delta_pct.min():+.1f}% ~ {ups.delta_pct.max():+.1f}%, 중앙값 {ups.delta_pct.median():+.1f}%")
o = sim()
check("주차별 합 = 전체", abs(sum(w["baseline"] for w in o["weekly"]) - o["summary"]["baseline_visitors"]) <= 10 * len(o["weekly"]))
check("같은 입력 → 같은 결과(결정적)", sim() == sim())
ages = {g: sim(target={"ages": [g]})["target_audience"]["baseline"] for g in E.AGES}
allp = sim(target={"ages": E.AGES})["target_audience"]
f, m_ = sim(target={"ages": E.AGES, "sex": "FEMALE"})["target_audience"], sim(target={"ages": E.AGES, "sex": "MALE"})["target_audience"]
check("연령별 합 = 전 연령", abs(sum(ages.values()) - allp["baseline"]) <= 60, f"{ages}")
check("여성+남성 ≤ 전 연령(성별 미상 제외)", f["baseline"] + m_["baseline"] <= allp["baseline"] + 20,
      f'여 {f["baseline"]:,} 남 {m_["baseline"]:,} 전체(성·연령 판별) {allp["baseline"]:,} / 총 {o["summary"]["baseline_visitors"]:,}')
c = sim(target={"ages": ["20대", "30대"], "sex": "FEMALE"})["target_audience"]
check("복합 목표(20·30대 여성)", c["baseline"] > 0, f'{c["label"]} {c["share_pct"]}% → {c["baseline"]:,}')
check("잘못된 입력: 종료<시작", sim(start_date="2026-05-01", end_date="2026-04-01")["status"] == "INVALID_INPUT")
check("잘못된 입력: 미지원 시설", sim(facility="X")["status"] == "UNSUPPORTED")
check("잘못된 입력: 연령 오타", sim(target={"ages": ["20살"]})["status"] == "INVALID_INPUT")
ia = sim(event_type="PERFORMANCE", fee_type="PAID", operating_hours="14:00-20:00")["input_application"]
check("미반영 입력은 STORED 표시", ia["event_type"]["status"] == "STORED" and ia["fee_type"]["status"] == "STORED"
      and ia["operating_hours"]["status"] == "STORED", json.dumps(ia, ensure_ascii=False))
R["uplift_by_facility_month"] = ups.pivot(index="facility", columns="month", values="delta_pct").round(1).to_dict()

# ------------------------------------------------------------------ Part 2: accuracy of condition effects (out-of-sample)
df = eng.fd.merge(eng.cal, on="date", how="left")
df["month"] = df.date.dt.month
doy = df.date.dt.dayofyear
df["doy_sin"], df["doy_cos"] = np.sin(2 * np.pi * doy / 365.25), np.cos(2 * np.pi * doy / 365.25)
df = df[(df.visitors > 0) & ~((df.date >= E.COVID[0]) & (df.date <= E.COVID[1]))].reset_index(drop=True)
df[E.PROG] = E.program_features(df, eng.progs)
df[E.CALX] = E.calx(df.date).to_numpy()
df.loc[(df.facility.str.startswith("NMK")) & (df.date < "2022-10-01"), E.PROG] = np.nan
df["fac"] = pd.Categorical(df.facility, categories=list(E.FACILITIES))
df["y"] = np.log1p(df.visitors)
pred = []
nmk = df[df.facility.str.startswith("NMK")]
tr, te = nmk[nmk.date.dt.year <= 2023], nmk[nmk.date.dt.year == 2024].copy()
te["p"] = E.predict_base(E.fit_base(tr[E.CAL + E.CALX + E.PROG], tr.visitors), te)  # v3 baseline
pred.append(te)
sema = df[df.facility.str.startswith("SeMA")]
F = ["fac"] + E.CAL + E.CALX + E.PROG
for m in range(1, 13):
    tr, te = sema[sema.month != m], sema[sema.month == m].copy()
    te["p"] = E.predict_base(E.fit_base(tr[F], tr.visitors), te)
    pred.append(te)
P = pd.concat(pred)
P["weekend"] = P.dow >= 5
acc = {}
for fac, g in P.groupby("facility"):
    mo = g.groupby("month")[["visitors", "p"]].sum()
    per = g.groupby("weekend")[["visitors", "p"]].mean()
    hol = g[g.dow < 5].groupby("holiday")[["visitors", "p"]].mean()
    acc[fac] = {
        "월별(시기) 분포 상관": round(float(np.corrcoef(mo.visitors, mo.p)[0, 1]), 2),
        "월별 합계 WAPE%": round(100 * float((mo.visitors - mo.p).abs().sum() / mo.visitors.sum()), 1),
        "주말/평일 비율 실제": round(float(per.visitors[True] / per.visitors[False]), 2),
        "주말/평일 비율 예측": round(float(per.p[True] / per.p[False]), 2),
        "평일공휴일/평일 비율 실제": round(float(hol.visitors.get(1, np.nan) / hol.visitors[0]), 2) if 1 in hol.index else None,
        "평일공휴일/평일 비율 예측": round(float(hol.p.get(1, np.nan) / hol.p[0]), 2) if 1 in hol.index else None,
    }
R["accuracy"] = acc
print(pd.DataFrame(acc).T.to_string())

# audience composition sanity: Culture+ 20s share of the 7 facilities
aud = eng.aud.reset_index()
s20 = aud[aud.age == "20대"].groupby("FACL_ID").share.mean()
R["culture_plus_20s_share_pct"] = {k: round(100 * float(s20.get(v[1], np.nan)), 1) for k, v in E.FACILITIES.items()}
print("Culture+ 20대 비중(연평균):", R["culture_plus_20s_share_pct"])
(WCFG.REPORTS / "condition_tests.json").write_text(json.dumps(R, ensure_ascii=False, indent=2, default=str), encoding="utf-8")
print(f'\nlogic: {sum(t["pass"] for t in R["logic"])}/{len(R["logic"])} PASS')
