"""시설별 정확도 (v3.2): 완전 시뮬레이션 7개 시설의 오차를 시설마다 따로 잽니다. 학습에 쓰지 않은 기간만 평가합니다.

  서울시립미술관 6개 관 : 2025년 월 하나씩 빼고 학습 -> 뺀 달 예측 (leave-one-month-out, 원래 검증과 같은 방식)
  국립중앙박물관        : 그 해 이전 데이터로만 학습 -> 그 해 예측 (2018, 2019, 2023, 2024, 2025)
지표: 일·주·월 WAPE(%), 예측합/실제합(편향), 주말·평일 비율. 모델 설정은 서비스 엔진과 동일(fit_base, clip_spikes).
결과: runtime/reports/accuracy_by_branch.json

  python -X utf8 tests/accuracy_by_branch.py
"""
from __future__ import annotations

import json
import sys
import time
from datetime import timedelta
from pathlib import Path

import numpy as np
import pandas as pd

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "src"))
import whatif  # noqa: E402,F401
from whatif import config as WCFG  # noqa: E402
import engine as E  # noqa: E402


def wape(y, p):
    y, p = np.asarray(y, float), np.asarray(p, float)
    return float(100 * np.abs(y - p).sum() / y.sum())


t0 = time.time()
eng = E.Engine()
df = eng.fd.merge(eng.cal, on="date", how="left")
df["month"] = df.date.dt.month
doy = df.date.dt.dayofyear
df["doy_sin"], df["doy_cos"] = np.sin(2 * np.pi * doy / 365.25), np.cos(2 * np.pi * doy / 365.25)
df = df[(df.visitors > 0) & ~((df.date >= E.COVID[0]) & (df.date <= E.COVID[1]))].reset_index(drop=True)
df[E.PROG] = E.program_features(df, eng.progs)
for fac, since in E.SCHEDULE_KNOWN_FROM.items():
    df.loc[(df.facility == fac) & (df.date < since), E.PROG] = np.nan
df[E.CALX] = E.calx(df.date).to_numpy()
df["fac"] = pd.Categorical(df.facility, categories=list(E.FACILITIES))
df["y_clip"] = E.clip_spikes(df)

out = {"method": __doc__.strip().splitlines()[0], "facilities": {}}

# ---------------------------------------------------------------- SeMA: leave-one-month-out (2025)
sema = df[df.facility.str.startswith("SeMA")]
F = ["fac"] + E.CAL + E.CALX + E.PROG
pred = pd.Series(np.nan, index=sema.index)
for m in range(1, 13):
    tr, te = sema[sema.month != m], sema[sema.month == m]
    pred[te.index] = E.predict_base(E.fit_base(tr[F], tr.y_clip), te[F])
s = sema.assign(p=pred.values)
s["wk"] = s.date.dt.isocalendar().week.astype(int)


def metrics(g):
    wk = g.groupby("wk")[["visitors", "p"]].sum()
    mo = g.groupby("month")[["visitors", "p"]].sum()
    we = (g.dow >= 5) | (g.holiday == 1)
    ra = g[we].visitors.mean() / g[~we].visitors.mean()
    rp = g[we].p.mean() / g[~we].p.mean()
    return {"days": int(len(g)), "mean_daily_visitors": round(float(g.visitors.mean())),
            "daily_WAPE": round(wape(g.visitors, g.p), 1), "weekly_WAPE": round(wape(wk.visitors, wk.p), 1),
            "monthly_WAPE": round(wape(mo.visitors, mo.p), 1), "pred_over_actual": round(float(g.p.sum() / g.visitors.sum()), 3),
            "weekend_ratio_actual_vs_pred": [round(float(ra), 2), round(float(rp), 2)]}


for fac, g in s.groupby("facility"):
    out["facilities"][fac] = {"protocol": "2025 leave-one-month-out", **metrics(g)}
allwk = s.groupby(["facility", "wk"])[["visitors", "p"]].sum()
out["SeMA_pooled"] = {"weekly_WAPE": round(wape(allwk.visitors, allwk.p), 1), "daily_WAPE": round(wape(s.visitors, s.p), 1),
                      "reference_v3_accuracy_json": 19.0}

# ---------------------------------------------------------------- NMK: forward by year
nmk = df[df.facility.str.startswith("NMK")]
Fn = E.CAL + E.CALX + E.PROG
years = {}
for yr in (2018, 2019, 2023, 2024, 2025):
    tr, te = nmk[nmk.date.dt.year < yr], nmk[nmk.date.dt.year == yr]
    if te.empty or tr.empty:
        continue
    g = te.assign(p=E.predict_base(E.fit_base(tr[Fn], tr.y_clip), te[Fn]))
    g["wk"] = g.date.dt.isocalendar().week.astype(int)
    years[str(yr)] = metrics(g)
excl25 = [v["weekly_WAPE"] for k, v in years.items() if k != "2025"]
out["facilities"]["NMK_국립중앙박물관"] = {"protocol": "forward: train < year -> year", "by_year": years,
                                        "weekly_WAPE_mean_excl2025": round(float(np.mean(excl25)), 1),
                                        "reference_v3_nmk_years_json": 18.9}
out["seconds"] = round(time.time() - t0)

print(f"{'시설':<16}{'일 WAPE':>9}{'주 WAPE':>9}{'월 WAPE':>9}{'예측/실제':>10}  주말비(실제/예측)  하루평균")
for fac, v in out["facilities"].items():
    if "by_year" in v:
        for yr, m in v["by_year"].items():
            print(f"{fac + ' ' + yr:<16}{m['daily_WAPE']:>9}{m['weekly_WAPE']:>9}{m['monthly_WAPE']:>9}{m['pred_over_actual']:>10}  "
                  f"{m['weekend_ratio_actual_vs_pred']}  {m['mean_daily_visitors']}")
    else:
        print(f"{fac:<16}{v['daily_WAPE']:>9}{v['weekly_WAPE']:>9}{v['monthly_WAPE']:>9}{v['pred_over_actual']:>10}  "
              f"{v['weekend_ratio_actual_vs_pred']}  {v['mean_daily_visitors']}")
print("SeMA 6개 관 합산 주 WAPE:", out["SeMA_pooled"]["weekly_WAPE"], "(기존 기록 19.0)")
print("NMK 2025 제외 연평균 주 WAPE:", out["facilities"]["NMK_국립중앙박물관"]["weekly_WAPE_mean_excl2025"], "(기존 기록 18.9)")
WCFG.REPORTS.mkdir(parents=True, exist_ok=True)
(WCFG.REPORTS / "accuracy_by_branch.json").write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
