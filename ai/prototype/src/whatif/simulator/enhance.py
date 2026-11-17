"""v2 enhancements adopted after experiments (exp_intervals_v2.py):

  uncertainty_v2   span-specific split-conformal 80% intervals (7~182-day calibration buckets).
                   v1 used three levels (7/28/56 days) -> coverage 73~100% by span; v2 76~85% (nominal 80%), validated
                   out-of-sample up to 182-day periods.
  goal_probability P(period visitors >= goal) from the same calibrated distribution of log(actual / predicted).
                   Reliability on 8,855 held-out windows: ECE 0.013 (said 60% -> happened ~60%).
"""
from __future__ import annotations

import json
from functools import lru_cache
from pathlib import Path
from whatif import config as C  # noqa: E402  (all paths live in whatif/config.py)

import numpy as np
import pandas as pd

RES = C.EVIDENCE


@lru_cache(maxsize=1)
def _iv() -> dict:
    p = RES / "intervals_v2.json"
    return json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}


def _bucket(fac: str, start: str, end: str) -> tuple[str, dict]:
    grp = "NMK" if fac.startswith("NMK") else "SeMA"
    span = (pd.Timestamp(end) - pd.Timestamp(start)).days + 1
    pq = _iv().get("production_quantiles", {})
    spans = sorted(int(k.split("_")[1][:-1]) for k in pq if k.startswith(grp + "_"))
    if not spans:
        return "", {}
    n = min(spans, key=lambda s: abs(np.log(s) - np.log(max(span, 1))))
    key = f"{grp}_{n}d"
    return key, pq[key]


def uncertainty_v2(fac: str, B: float, P: float, start: str, end: str, old: dict | None = None) -> dict | None:
    key, q = _bucket(fac, start, end)
    if not q:
        return old
    lo, hi = q["q"]
    cov = _iv().get("coverage", {}).get(key, {})
    r = lambda x: int(round(float(x), -1))
    out = {"baseline_80": [r(B * lo), r(B * hi)], "with_program_80": [r(P * lo), r(P * hi)],
           "calibration": {"method": "split-conformal, 기간 길이별 log(실측/예측) 분위수 (v2)", "level": key, "nominal": 0.8,
                           "empirical_coverage": cov.get("v2"), "n_test": cov.get("n_test"),
                           "note": "v1(3단계) 대비 기간 길이별 보정 — 검증 적중률 76~85%, 최대 182일 기간까지 검증"}}
    if old and old.get("effect_error_reference"):
        out["effect_error_reference"] = old["effect_error_reference"]
    return out


def goal_probability(fac: str, predicted: float, goal: float, start: str, end: str, what: str = "총 관람객") -> dict | None:
    key, q = _bucket(fac, start, end)
    if not q or not predicted or not goal:
        return None
    lr = np.array(q["log_ratios"])
    p = float((lr >= np.log(goal / predicted)).mean())
    pct = int(round(100 * p))
    return {"goal": int(goal), "what": what, "predicted": int(round(predicted, -1)), "probability_pct": pct,
            "reading": ("달성 가능성 높음" if p >= 0.7 else "반반" if p >= 0.4 else "달성 어려움"),
            "method": f"검증 창 {len(lr)}개의 실측/예측 비율 분포({key})로 계산",
            "validation": "보유 기간 8,855개 창에서 확률 보정 오차(ECE) 0.013 — '60%'라고 하면 실제로 약 60% 달성",
            "note": "목표층 인원의 경우 LG 구성비 자체의 불확실성은 포함하지 않음" if what != "총 관람객" else None}


# ---------------------------------------------------------------- v3: duration what-if (exp_duration.py)
@lru_cache(maxsize=1)
def _dur() -> dict:
    p = RES / "duration_validation.json"
    return json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}


def _dur_reliability(sep: float) -> str:
    h = {k: v["hit_pct"] for k, v in _dur().get("efficiency_hit_by_predicted_separation", {}).items()}
    if sep >= 10:
        return f"판단 신뢰 높음(검증 적중 {h.get('>=10%', 95):.0f}%)"
    if sep >= 5:
        return f"우세 가능성(검증 적중 {h.get('5~10%', 83):.0f}%)"
    if sep >= 3:
        return f"약한 경향(검증 적중 {h.get('3~5%', 73):.0f}%)"
    return "운영일 수에 거의 비례(효율 차이 판단 불가)"


def duration_options(eng, plan: dict, cur: dict, goal: float | None = None, use_target: bool = False,
                     changes=(-28, -14, 14, 28), max_end=None, max_days=None) -> dict | None:
    """Same start date, shorter/longer end date -> period visitors, daily average, marginal efficiency of the added
    (or removed) days, optional goal probability.  Validated (baseline part) in exp_duration.py: gain error 10.8pp vs
    19.5pp for the 'proportional to days' rule; 'are the added days busier than now?' hit 80% (95% when the model
    separates >= 10%)."""
    if cur.get("status") != "COMPLETED":
        return None
    s0, e0 = pd.Timestamp(plan["start_date"]), pd.Timestamp(plan["end_date"])
    val = lambda o: ((o.get("target_audience") or {}).get("visitor_weighted") or {}).get("with_program") if use_target \
        else o["summary"]["with_program_visitors"]
    v0, n0 = val(cur), cur["program"]["operating_days"]
    if not v0 or not n0:
        return None
    what = "목표층 인원" if use_target else "총 관람객"
    V = _dur()
    opts = []
    for d in changes:
        e1 = e0 + pd.Timedelta(days=d)
        if (max_end is not None and e1 > pd.Timestamp(max_end)) or (max_days is not None and (e1-s0).days+1 > max_days):
            continue
        if (e1 - s0).days + 1 < 14 or (e1 - s0).days > 366:
            continue
        q = dict(plan, end_date=str(e1.date()), closed_dates=[x for x in plan.get("closed_dates", []) if pd.Timestamp(x) <= e1])
        o = eng.simulate(q)
        if o.get("status") != "COMPLETED":
            continue
        v1, n1 = val(o), o["program"]["operating_days"]
        if not v1 or n1 == n0:
            continue
        gain, naive = v1 / v0 - 1, n1 / n0 - 1
        marg = (v1 - v0) / (n1 - n0)                      # visitors per added (removed) operating day
        eff = marg / (v0 / n0)                            # vs the current daily average
        sep = 100 * abs(gain - naive) / (1 + naive)
        band = (V.get("gain_error_q10_q90_pp") or {}).get(str(d))
        row = {"change_days": d, "end_date": str(e1.date()), "operating_days": n1, "visitors": int(round(v1, -1)),
               "change_pct": round(100 * gain, 1), "proportional_rule_pct": round(100 * naive, 1),
               "added_days_per_day": int(round(marg, -1)), "added_days_vs_current_avg": round(eff, 2),
               "reading": (("늘어나는 기간" if d > 0 else "빠지는 기간") + "이 현재 평균보다 "
                           + ("붐빔" if eff > 1 else "한산함" if sep >= 3 else "비슷함")
                           + ((" → 연장 효율 좋음" if eff > 1 else " → 연장 효율 낮음") if d > 0 and sep >= 3 else
                              (" → 단축 손실 큼" if eff > 1 else " → 단축 손실 작음") if d < 0 and sep >= 3 else "")
                           + f" (하루 {int(round(marg, -1)):,}명 vs 현재 평균 {int(round(v0 / n0, -1)):,}명)"),
               "reliability": _dur_reliability(sep),
               "change_pct_80": [round(100 * gain + band[0], 1), round(100 * gain + band[1], 1)] if band else None}
        if goal:
            gp = goal_probability(plan["facility"], v1, goal, plan["start_date"], row["end_date"], what)
            row["goal_probability_pct"] = gp["probability_pct"] if gp else None
        opts.append(row)
    if not opts:
        return None
    out = {"what": what, "current": {"end_date": plan["end_date"], "operating_days": n0, "visitors": int(round(v0, -1)),
                                     "daily_avg": int(round(v0 / n0, -1))}, "options": opts,
           "validation": (f"보유 기간 {V['overall']['n']:,}개 사례: 연장·단축 시 증감 오차 {V['overall']['MAE_pp_model']}%p "
                          f"(운영일 비례 규칙 {V['overall']['MAE_pp_naive']}%p), 늘린 기간 붐빔/한산 판단 적중 {V['overall']['efficiency_sign_hit_pct']}%")
           if V else None,
           "note": "기준 관람 흐름(계절·요일·연휴) 검증값입니다. 프로그램 효과의 기간별 감소는 개막 22건 기반이라 방향만 참고하세요."}
    if goal:
        gp0 = goal_probability(plan["facility"], v0, goal, plan["start_date"], plan["end_date"], what)
        out["goal"] = int(goal)
        out["current"]["goal_probability_pct"] = gp0["probability_pct"] if gp0 else None
        cand = [(0, plan["end_date"], out["current"]["goal_probability_pct"] or 0)] + \
               [(r["change_days"], r["end_date"], r.get("goal_probability_pct") or 0) for r in opts]
        ok = sorted([c for c in cand if c[2] >= 70], key=lambda c: c[0])
        out["goal_advice"] = (f"목표 {int(goal):,}명: 현재 기간으로 달성 확률 {cand[0][2]}%"
                              + ("" if cand[0][2] >= 70 else
                                 (f" → {ok[0][1]}까지({ok[0][0]:+d}일) 운영하면 {ok[0][2]}%" if ok else " → 제공된 기간 대안으로도 70%에 못 미침(목표 조정 또는 홍보 강화 검토)"))
                              + ("" if cand[0][2] < 70 or not [c for c in ok if c[0] < 0] else
                                 f" (참고: {[c for c in ok if c[0] < 0][0][0]:+d}일 단축해도 {[c for c in ok if c[0] < 0][0][2]}%)"))
    return out
