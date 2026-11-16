"""Decision-support extras (deferred enhancements):

  explain(eng, plan)        "왜 이 숫자인가" — drivers of the baseline by ablation (holidays, school vacation, weather,
                            weekday/weekend) + the program effect; each driver = baseline - baseline_without_driver
  sensitivity(eng, plan)    how robust is the result? weather (+-3 C, rain x2), effect size at the validated error band
                            (opening-effect MAE 20%p), holiday under-prediction correction
  scorecard(eng, facility)  per-facility validation report card (accuracy, intervals, openings, confidence)
  post_evaluate(eng, plan, actual)  after the program: predicted vs actual (WAPE, bias) logged to
                            results/post_eval_log.jsonl; suggests a level correction once >= 3 evaluations agree
"""
from __future__ import annotations

import json
from contextlib import contextmanager
from pathlib import Path
from whatif import config as C  # noqa: E402  (all paths live in whatif/config.py)

import numpy as np
import pandas as pd

HERE = Path(__file__).resolve().parent
RES = C.EVIDENCE
LOG = C.RUNTIME / "post_eval_log.jsonl"


@contextmanager
def overrides(eng, **cols):
    old = getattr(eng, "overrides", None)
    eng.overrides = cols
    try:
        yield
    finally:
        eng.overrides = old


def _base(eng, plan):
    o = eng.simulate(plan)
    return o, o["summary"]["baseline_visitors"], o["summary"]["with_program_visitors"]


def explain(eng, plan: dict) -> dict:
    o, B, P = _base(eng, plan)
    if o["status"] != "COMPLETED":
        return {"status": o["status"]}
    wk = lambda f: np.where(f.dow >= 5, 2, 0)
    drivers = {
        "공휴일·연휴": dict(holiday=0, bridge=0, major_hol=0, major_near=0, pre_off=0, hol_block=wk),
        "방학": dict(vacation=0),
        "날씨(기온·강수·눈)": dict(tmax=18.0, precip=lambda f: np.full(len(f), 3.5), snow=0.0),
        "주말 효과": dict(dow=lambda f: np.where(f.dow >= 5, 2, f.dow), hol_block=0),
    }
    rows = []
    for name, cols in drivers.items():
        with overrides(eng, **cols):
            b2 = eng.simulate(plan)["summary"]["baseline_visitors"]
        rows.append({"driver": name, "visitors": int(B - b2), "pct_of_baseline": round(100 * (B - b2) / B, 1)})
    rows.append({"driver": "신규 프로그램(전시 효과)", "visitors": int(P - B), "pct_of_baseline": round(100 * (P - B) / B, 1)})
    return {"status": "COMPLETED", "baseline": B, "with_program": P, "drivers": rows,
            "method": "요인 제거 비교: 해당 요인이 없다고 가정한 예측과의 차이(요인끼리 겹치는 부분이 있어 합은 정확히 일치하지 않음)",
            "note": "공휴일 효과는 검증상 실제의 약 95% 수준으로 약간 과소추정"}


def sensitivity(eng, plan: dict) -> dict:
    o, B, P = _base(eng, plan)
    if o["status"] != "COMPLETED":
        return {"status": o["status"]}
    sc = []

    def run(label, **cols):
        with overrides(eng, **cols):
            s = eng.simulate(plan)["summary"]
        sc.append({"scenario": label, "baseline": s["baseline_visitors"], "with_program": s["with_program_visitors"],
                   "delta_pct": s["delta_pct"], "vs_base_pct": round(100 * (s["with_program_visitors"] / P - 1), 1)})

    run("기준(평년 날씨)")
    run("기온 +3°C(폭염·따뜻한 겨울)", tmax=lambda f: f.tmax + 3)
    run("기온 -3°C(한파·선선한 여름)", tmax=lambda f: f.tmax - 3)
    run("강수 2배(장마·궂은 날 많음)", precip=lambda f: f.precip * 2)
    mae = eng.metrics["C_opening_test"]["M2_pct"]["MAE_pp"]
    d = o["summary"]["delta_pct"]
    lo, hi = max(d - mae, 0.0), d + mae
    sc.append({"scenario": f"전시 효과 하한(재현오차 -{mae:.0f}%p)", "baseline": B, "with_program": int(round(B * (1 + lo / 100), -1)),
               "delta_pct": round(lo, 1), "vs_base_pct": round(100 * (B * (1 + lo / 100) / P - 1), 1)})
    sc.append({"scenario": f"전시 효과 상한(재현오차 +{mae:.0f}%p)", "baseline": B, "with_program": int(round(B * (1 + hi / 100), -1)),
               "delta_pct": round(hi, 1), "vs_base_pct": round(100 * (B * (1 + hi / 100) / P - 1), 1)})
    spread = max(s["with_program"] for s in sc) / min(s["with_program"] for s in sc) - 1
    return {"status": "COMPLETED", "scenarios": sc,
            "robustness": "높음" if spread < 0.15 else "보통" if spread < 0.35 else "낮음",
            "max_min_spread_pct": round(100 * spread, 1),
            "reading": "날씨는 관람객을 수% 바꾸는 반면 전시 효과 크기의 불확실성(±MAE)이 결과를 가장 크게 흔듭니다"
                       if any("효과" in s["scenario"] for s in sc) else ""}


def scorecard(eng, facility: str) -> dict:
    ct = json.loads((RES / "condition_tests.json").read_text(encoding="utf-8")) if (RES / "condition_tests.json").exists() else {}
    acc = ct.get("accuracy", {}).get(facility, {})
    n_open = int(eng.n_openings.get(facility, 0))
    dec = eng.decision or {}
    grp = "NMK" if facility.startswith("NMK") else "SeMA"
    cov = {k: v["empirical"] for k, v in dec.get("intervals", {}).get("coverage_test", {}).items() if k.startswith(grp + "_") and "stress" not in k}
    return {"facility": facility, "official_data": "2015~2025 일별" if grp == "NMK" else "2025 일별(1년)",
            "monthly_pattern_corr": acc.get("월별(시기) 분포 상관"), "monthly_WAPE_pct": acc.get("월별 합계 WAPE%"),
            "weekend_ratio_actual_vs_pred": [acc.get("주말/평일 비율 실제"), acc.get("주말/평일 비율 예측")],
            "holiday_ratio_actual_vs_pred": [acc.get("평일공휴일/평일 비율 실제"), acc.get("평일공휴일/평일 비율 예측")],
            "validated_openings": n_open, "effect_confidence": "HIGH" if n_open >= 5 else "MEDIUM" if n_open >= 3 else "LOW",
            "interval_coverage_80": cov,
            "weekly_WAPE_pct": (eng.v3 or {}).get("sema_weekly_WAPE_pct" if grp == "SeMA" else "nmk_forward_weekly_WAPE_pct_5yr_mean", {}).get("v3")}


def post_evaluate(eng, plan: dict, actual_daily: dict) -> dict:
    """actual_daily: {'YYYY-MM-DD': visitors} for the program's operating days (after it ended)."""
    o = eng.simulate(plan)
    if o["status"] != "COMPLETED":
        return {"status": o["status"]}
    fr = eng._last_frame.set_index("date")
    a = pd.Series({pd.Timestamp(k): float(v) for k, v in actual_daily.items()}).reindex(fr.index).dropna()
    if a.empty:
        return {"status": "NO_OVERLAP"}
    p = fr.loc[a.index, "with"]
    rec = {"facility": plan["facility"], "program": plan.get("program_name"), "period": o["program"]["period"],
           "days": int(len(a)), "actual": int(a.sum()), "predicted_with_program": int(p.sum()),
           "WAPE_daily_pct": round(100 * float((p - a).abs().sum() / a.sum()), 1),
           "bias_pct": round(100 * float(p.sum() / a.sum() - 1), 1),
           "inside_80_interval": bool(o["uncertainty"]["with_program_80"][0] <= a.sum() * len(fr) / len(a) <= o["uncertainty"]["with_program_80"][1])
           if o.get("uncertainty") else None}
    with LOG.open("a", encoding="utf-8") as fh:
        fh.write(json.dumps(rec, ensure_ascii=False) + "\n")
    hist = [json.loads(x) for x in LOG.read_text(encoding="utf-8").splitlines() if x.strip()]
    hist = [h for h in hist if h["facility"] == plan["facility"]]
    sug = None
    if len(hist) >= 3:
        b = np.median([h["bias_pct"] for h in hist[-5:]])
        if abs(b) >= 10 and all(np.sign(h["bias_pct"]) == np.sign(b) for h in hist[-3:]):
            sug = f"최근 {min(len(hist), 5)}건 모두 같은 방향으로 {b:+.0f}% 어긋남 → 이 시설 수준 보정계수 {1 / (1 + b / 100):.2f} 적용 권장"
    return {"status": "COMPLETED", **rec, "n_evaluations_at_facility": len(hist), "recalibration_suggestion": sug}
