"""통합 판단표 — 시뮬레이터 · 의사결정지원 · 가상인터뷰를 LG U+ 데이터로 연결해 질문별로 근거를 모은다.

원칙 (모두 실험 결과에 근거):
  * 숫자(관람객·목표층 인원·기간 비교)는 시뮬레이터 + LG U+ (+서울서베이 보정)에서만 나온다.
  * '언제(주중/주말)'는 LG U+ 실제 구성으로 판단한다. 가상인터뷰의 시기 응답은 주말 선호를 4~13배 과장
    (exp_interview_timing.py: 면접 주말/평일 1일당 비 5~18 vs LG 1.38) -> 근거로 쓰지 않음.
  * '어느 층이 더 반응하나'는 서울서베이 관람 성향 x LG 구성(집단 순위 상관 0.72)으로 계산하고,
    인터뷰는 그 이유(걸림돌·바뀌면 갈 조건·채널)를 설명하는 데 쓴다(인터뷰 집단 순위는 모델별 0.06~0.71로 불안정).
  * 경쟁 시설 경고(배후지가 겹치는 시설 행사)는 실험에서 효과 없음 -> 넣지 않음.
  * 인터뷰 응답이 기획안 조건이나 LG 사실과 어긋나면 '불일치'로 표시해 사용자가 걸러 보게 한다.
"""
from __future__ import annotations

import json
from pathlib import Path
from whatif import config as C  # noqa: E402  (all paths live in whatif/config.py)

import numpy as np
import pandas as pd

HERE = Path(__file__).resolve().parent
D, RES = C.DATA, C.EVIDENCE
DOW = ["월", "화", "수", "목", "금", "토", "일"]
AGES = ["20대 미만", "20대", "30대", "40대", "50대", "60대 이상"]
SEG_MIN_SAMPLE = 2000   # LG FST 인원 합계(시설·기간). 7개 시설 중 서소문본관 1~4월(455~1,233)만 미달, 나머지는 월 2,500 이상


def _load(name):
    p = RES / name
    return json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}


VAL = {"timing": _load("interview_timing_validation.json"), "integration": _load("integration_validation.json"),
       "dow": _load("dow_accuracy.json")}


# ---------------------------------------------------------------------- building blocks
def weekday_contribution(eng, plan: dict) -> dict:
    """요일별 관람객·목표층 기여 (시뮬레이터 일별 x LG 목표층 비중). 단축 운영 시 손실이 가장 작은 요일 제안."""
    sim = eng.simulate(plan)
    if sim.get("status") != "COMPLETED":
        return {}
    f = eng._last_frame.copy()
    f["dow"] = f.date.dt.weekday
    f["target"] = f["with"] * f.vs.fillna(f.s20).fillna(0)
    g = f.groupby("dow").agg(days=("date", "size"), visitors=("with", "sum"), target=("target", "sum"))
    g["per_day"] = g.visitors / g.days
    g["target_per_day"] = g.target / g.days
    tot = g.visitors.sum()
    rows = [{"weekday": DOW[d], "days": int(r.days), "visitors": int(round(r.visitors, -1)),
             "share_pct": round(100 * r.visitors / tot, 1), "per_day": int(round(r.per_day)),
             "target_per_day": int(round(r.target_per_day))} for d, r in g.iterrows()]
    wk = g[g.index < 5]
    least = wk.per_day.idxmin() if len(wk) else None
    acc = VAL["dow"]
    return {"rows": rows,
            "least_loss_weekday": DOW[least] if least is not None else None,
            "least_loss_per_closure_day": int(round(wk.per_day.min())) if len(wk) else None,
            "weekend_vs_weekday_per_day": round(float(g[g.index >= 5].per_day.mean() / wk.per_day.mean()), 2) if len(wk) and (g.index >= 5).any() else None,
            "validation": (f"요일 구성 오차 중앙 {acc.get('weekday_share_abs_err_pp_median')}%p "
                           "(시뮬레이터 교차검증, 7개 시설)") if acc else None}


def segment_ranking(eng, fid: str, months, top: int = 4) -> dict:
    """어느 성·연령층이 가장 많이 올까: LG 같은 시설·기간 성·연령 인원 x 서울서베이 연간 전시·박물관 관람 횟수.
    집단 순위 근거: 서울서베이 성·연령 관람 성향의 집단 순위상관 0.72 (실제 응답자 144명, exp_integration X1)."""
    ja = pd.read_parquet(D / "lgu_fst_joint.parquet")
    ja = ja[ja.FACL_ID == fid]
    j = ja[ja.month.isin(list(months))]
    vw = getattr(eng, "visit_w", None)
    if j.empty or not vw:
        return {}
    # always the full 12 groups (6 ages x 2 sexes); a group with no LG presence is 0% (v3.2: was dropped -> 11 rows)
    full = pd.MultiIndex.from_product([AGES, ["FEMALE", "MALE"]], names=["age", "sex"])
    c = j.groupby(["age", "sex"]).cnt.sum().reindex(full, fill_value=0.0)
    w = pd.Series({k: vw.get(k, np.nan) for k in c.index})
    e = (c * w).fillna(0.0)
    if e.sum() <= 0:
        return {}
    e = e / e.sum()
    # v5.1: 같은 시설 1년 평균(12개월) 대비 차이(%p) — 기획 기간이 평소와 어떻게 다른지. 같은 계산식, 기간만 다름
    ya = (ja.groupby(["age", "sex"]).cnt.sum().reindex(full, fill_value=0.0) * w).fillna(0.0)
    ya = ya / ya.sum() if ya.sum() > 0 else None
    n = float(c.sum())
    lab = {"MALE": "남성", "FEMALE": "여성"}
    seg = [{"segment": f"{a} {lab.get(s, s)}", "expected_visitor_share_pct": round(100 * float(v), 1),
            "lg_presence_share_pct": round(100 * float(c[(a, s)] / c.sum()), 1),
            **({"vs_facility_year_pp": round(100 * float(v - ya[(a, s)]), 1)} if ya is not None else {})}
           for (a, s), v in e.sort_values(ascending=False).items()]
    low = n < SEG_MIN_SAMPLE
    return {"top": seg[:top], "all": seg,
            "sample_quality": "LOW" if low else "OK",   # LG 인원 수 자체는 응답에 넣지 않음
            "sample_note": ("이 시설·기간은 LG 성·연령 표본이 작아 구성비가 소수 인원에 좌우될 수 있습니다. "
                            "참고용으로만 보세요.") if low else None,
            "method": "LG U+ 같은 시설·기간 성·연령 인원 x 서울서베이 2025 성·연령별 연간 전시·박물관 관람 횟수",
            "validation": "성·연령 집단별 관람 성향 순위상관 0.72(실제 응답자 144명) — 인터뷰 LLM(0.06~0.71)보다 안정적"}


def _pct(d: dict, key: str) -> float:
    return float(sum(v for k, v in (d or {}).items() if key in k))


# ---------------------------------------------------------------------- the card
def _top_txt(label: str, top: dict | None, dist: dict) -> str:
    """Barrier text: name the #1 only when it is stable under re-sampling of personas (validated, exp_interview_ssr.py)."""
    if top and top.get("stable"):
        return f"{label}: {top['value']} {dist.get(top['value'], '')}% (재표본 지지 {top['support_pct']}%)"
    return f"{label}: 1위 판단 보류 — 후보 " + ", ".join(f"{k} {v}%" for k, v in list(dist.items())[:2])


def _mark(iv: dict, key: str) -> bool:
    """v5: caveats 의 고정 표지로 출처 판별(문장이 바뀌어도 표지는 고정, persona_interview.MARK)."""
    import persona_interview as PI
    m = PI.MARK[key]
    return any(m in str(c) for c in (iv.get("caveats") or []))


def _when_from_lg(iv: dict) -> bool:
    return _mark(iv, "when_lg")


def _survey_barrier_txt(label: str, dist: dict, top: dict | None, iv: dict) -> str:
    """v5: 걸림돌 분포와 1위(barrier_top)는 같은 출처(설문 기준 또는 실측). 가상 응답 출처면 기존 문장."""
    survey, measured = _mark(iv, "barrier_survey"), _mark(iv, "barrier_measured") or _mark(iv, "barrier_mixed")
    if not (survey or measured):
        return _top_txt(label, top, dist)
    head = ", ".join(f"{k} {v}%" for k, v in list(dist.items())[:3])
    sup = ((f", 1위 재표본 지지 {top['support_pct']}%" + ("" if top.get("stable") else "(불안정)")) if top and top.get("value") else "") if measured else ""
    src = "실측(컨셉 테스트)·설문 기준 — caveats 참고" if measured else "국민조사 표 49 전국값 기준(패널 성·연령 가중)"
    return f"{label}: {head} — {src}{sup}"


def _check_txt(iv: dict) -> list[str]:
    out = []
    for lab, sm in (("예상관람층", iv.get("summary") or {}), ("비관람층", ((iv.get("non_visitor_panel") or {}).get("summary") or {}))):
        c = sm.get("answer_check")
        if c:
            # v4: 위반 유형을 파이썬 dict 표기 그대로 쓰던 표시 오류 수정 → "의향_확률_모순 3건, ..." (문자열 값만 변경)
            bt = ", ".join(f"{k} {v}건" for k, v in (c["by_type"] or {}).items())
            out.append(f"{lab} 답변 규칙 점검 {c['passed']}/{c['n']} 통과" + (f" (제외: {bt})" if bt else ""))
    return out


def build_card(out: dict, eng) -> dict:
    sim, plan = out.get("simulation", {}), out.get("plan", {})
    lg = sim.get("lgu_insights") or out.get("diagnosis") or {}
    iv = out.get("interview") or {}
    bw = out.get("best_windows") or {}
    rows = []
    tier_b = out.get("tier") == "B"
    simlab = "참고 추정(총람 연간 규모 x 배분)" if tier_b else "시뮬레이터"
    q = (lg.get("signal_quality") or {}).get("level") if isinstance(lg, dict) else None

    # Q1 기간 -------------------------------------------------------------
    if bw.get("top"):
        b = bw["top"][0]
        gap = b.get("vs_current_pct", 0)   # % difference vs current plan
        rows.append({"question": "언제 여는 것이 좋은가(기간)",
                     "answer": (f"현재안 유지 가능" if gap < 10 else
                                f"{b['start_date']}~{b['end_date']}가 {bw.get('objective_label')} 기준 {gap:+.0f}%"),
                     "simulator": f"현재안 {bw['current']['value']:,} vs 최선 대안 {b['objective_value']:,} ({b['reliability']})",
                     "lg": "목표층 기준이면 LG 월·주중/주말 성·연령 구성으로 기간별 목표층 인원 계산" if bw.get("objective") == "target" else "-",
                     "interview": "사용 안 함(시기 응답 검증 실패)",
                     "reliability": b["reliability"]})

    # Q1b 목표 달성 가능성 (numeric goal)
    gp = out.get("goal_probability")
    if gp:
        rows.append({"question": "목표 인원을 달성할 수 있나",
                     "answer": f"{gp['what']} {gp['goal']:,}명 목표 → 달성 확률 약 {gp['probability_pct']}% ({gp['reading']}, 예측 {gp['predicted']:,}명)",
                     "simulator": gp["method"], "lg": "목표층이면 LG 성·연령 구성 x 서울서베이 보정 인원 기준" if gp["what"] == "목표층 인원" else "-",
                     "interview": "-", "reliability": "과거 전시 오차 기반 참고값" if gp["what"] == "전시 참여자" else "확률 보정 검증 ECE 0.013"})

    # Q1c 기간 길이 (v3, exp_duration.py) ----------------------------------
    du = out.get("duration_options")
    if du and du.get("options"):
        ext = [o for o in du["options"] if o["change_days"] > 0]
        shr = [o for o in du["options"] if o["change_days"] < 0]
        parts = []
        if ext:
            e = ext[0]
            parts.append(f"{e['change_days'] // 7}주 연장 시 {e['change_pct']:+.0f}%({e['visitors']:,}명), {e['reading']}")
        if shr:
            s_ = shr[-1]
            parts.append(f"{-s_['change_days'] // 7}주 단축 시 {s_['change_pct']:+.0f}%")
        rows.append({"question": "기간을 늘리거나 줄이면",
                     "answer": du.get("goal_advice") or " / ".join(parts),
                     "simulator": " / ".join(parts) if du.get("goal_advice") else (du.get("validation") or "-"),
                     "lg": "목표층 기준이면 LG 성·연령 구성으로 기간별 목표층 인원 계산" if du["what"] == "목표층 인원" else "-",
                     "interview": "-",
                     "reliability": (ext[0]["reliability"] if ext else shr[0]["reliability"]) + " · " + du["note"]})

    # Q2 요일 (주중/주말) --------------------------------------------------
    wc = out.get("weekday_contribution") or {}
    user_target = ((out.get("parsed_input") or {}).get("goal") or {}).get("target")   # only what the user asked for
    aud = ((lg.get("audience") or {}) if isinstance(lg, dict) else {}) if user_target else {}
    iv_we = None
    if iv.get("summary"):
        wp = iv["summary"].get("when_pct", {})
        goers = 100 - wp.get("가지 않음", 0)
        iv_we = round(100 * _pct(wp, "주말") / goers, 0) if goers > 0 else None
    t = VAL["timing"]
    if wc or aud:
        ans = []
        if aud.get("suggestion"):
            ans.append(aud["suggestion"])
        if wc.get("least_loss_weekday"):
            ans.append(f"평일을 하루 더 쉰다면 {wc['least_loss_weekday']}요일 손실이 가장 작음(하루 약 {wc['least_loss_per_closure_day']:,}명)")
        rows.append({"question": "어느 요일에 힘을 줄까(주중/주말)",
                     "answer": " / ".join(ans) or "-",
                     "simulator": (f"주말 1일 관람객 = 평일의 {wc['weekend_vs_weekday_per_day']}배" if wc.get("weekend_vs_weekday_per_day") else "-"),
                     "lg": (f"목표층 비중 주말/주중 {aud.get('weekend_vs_weekday_ratio')}배" if aud.get("weekend_vs_weekday_ratio") else "-"),
                     "interview": ((f"방문 시기 구성 중 주말 {iv_we:.0f}% — LLM 응답이 아니라 LG U+ 같은 시설·같은 달 구성에 기획안 특성 조정"
                                    f"(±10%p 이내)만 더한 값(v4.1)" if _when_from_lg(iv) else
                                    f"응답자 중 주말 선호 {iv_we:.0f}% — 시기 응답은 검증 실패(LG 실제 주말/평일 1일당 "
                                    f"{t.get('truth_overall_ratio')}배인데 인터뷰는 모델·조건에 따라 5~18배로 흔들림), 판단에 쓰지 않음")
                                   if iv_we is not None else "-"),
                     "reliability": ("참고(요일 구성은 검증시설 평균·LG 패턴 기반)" if tier_b else
                                     "높음(시뮬레이터 요일 구성 오차 0.4%p)") + (
                         " / LG 신호 품질 LOW — 목표층 주중·주말 비중은 주변 직장인·거주자 영향이 섞일 수 있음" if q == "LOW" else
                         " / LG 신호 품질 HIGH — 주말비 공식 대비 1.70 vs 1.69 수준" if q == "HIGH" else "")})

    # Q3 누구 -------------------------------------------------------------
    seg = out.get("segments") or {}
    ta = (sim.get("target_audience") or {}).get("visitor_weighted") or {}
    if seg or ta:
        top = ", ".join(f"{s['segment']}({s['expected_visitor_share_pct']}%)" for s in seg.get("top", [])[:3])
        tpanel = iv.get("target_panel", {}).get("summary", {})
        vpanel = iv.get("summary", {})
        rel = None
        if tpanel and vpanel and tpanel.get("visit_probability_mean") is not None and vpanel.get("visit_probability_mean") is not None:
            import persona_interview as PI
            ok = lambda L: [a.get("visit_probability") for a in L if not a.get("violations")]
            dc = PI.diff_ci(ok(iv.get("target_panel", {}).get("answers", [])), ok(iv.get("answers", [])))
            tp_, vp_ = tpanel["visit_probability_mean"], vpanel["visit_probability_mean"]
            verdict = (dc or {}).get("verdict", "판단 보류(차이가 패널 표본 오차 안)")
            rel = (f"방문 가능성(데이터 모델) 목표층 패널 {tp_}% vs 전체 예상관람층 {vp_}%"
                   + (f" (차이 80% 범위 {dc['ci80'][0]:+.1f}~{dc['ci80'][1]:+.1f}%p)" if dc else "") + " — "
                   + ("목표층 반응이 더 좋음" if verdict == "높음" else "목표층 반응이 더 낮음 → 목표층 맞춤 요소 보강 검토"
                      if verdict == "낮음" else "차이 판단 보류(패널 표본 오차 안)")
                   + " (패널 간 상대 비교, 실제 서울시민 응답 기반 모델: 관람 여부 판별 AUC 0.76, 반복 패널 검증에서 범위 기준 판단은 충돌 0%)")
        elif tpanel and vpanel and tpanel.get("interest_mean") is not None:
            ti, vi = tpanel["interest_mean"], vpanel.get("interest_mean")
            rel = (f"관심도(1~5) 목표층 패널 {ti} vs 전체 예상관람층 {vi} — "
                   + ("목표층 반응이 더 좋음" if ti - vi >= 0.3 else "목표층 반응이 더 낮음 → 목표층 맞춤 요소 보강 검토"
                      if vi - ti >= 0.3 else "비슷함") + " (상대 비교만, 가상 응답)")
        rows.append({"question": "누가 올까 / 목표층 규모",
                     "answer": (f"목표층 약 {ta['with_program']:,}명(비중 {ta['share_pct']}%)" if ta else "") +
                               (f" · 가장 많이 올 층: {top}" if top else ""),
                     "simulator": f"전체 {sim.get('summary', {}).get('with_program_visitors', 0):,}명 x 목표층 비중",
                     "lg": "같은 시설·기간 성·연령 구성 (x 서울서베이 관람 성향 보정)",
                     "interview": rel or "-",
                     "reliability": "낮음(이 기간 LG 성·연령 표본이 작아 구성비는 참고용)" if seg.get("sample_quality") == "LOW"
                     else "중간(규모는 참고값, 층 간 순위는 검증 0.72)"})

    # Q4 어디에 알릴까 -----------------------------------------------------
    cat = lg.get("catchment") or {}
    gaps = (lg.get("promotion_gaps") or {}).get("under_reached") or []
    if cat:
        top_d = ", ".join(f"{d['district']} {d['share_pct']}%" for d in cat.get("top_districts", [])[:3])
        wl = ", ".join(x.get("district", "") for x in (cat.get("weekend_leisure_origins") or [])[:3])
        ch = ""
        if iv.get("answers"):
            A = pd.DataFrame(iv["answers"])
            if "region" in A and "channel" in A:
                ch = "; ".join(f"{r}: {g.channel.mode().iat[0]}" for r, g in A.groupby("region") if len(g))
        chs = (iv.get("summary") or {}).get("channel_top") or {}
        if chs:
            ch = (f"참고(가상 응답 합산): 주된 정보 경로 {chs['value']}(재표본 지지 {chs['support_pct']}%)" if chs.get("stable") else
                  f"주된 정보 경로 판단 보류 — 후보 {', '.join(chs.get('candidates', []))}(패널 {chs['n']}명으로는 1위가 불안정)")
        rows.append({"question": "어디에·무엇으로 알릴까",
                     "answer": f"핵심 배후지 {top_d}" + (f" / 주말에 더 오는 지역 {wl}" if wl else "") +
                               (f" / 상대적으로 덜 오는 지역 {', '.join(g.get('district', '') for g in gaps[:3])}" if gaps else ""),
                     "simulator": "-",
                     "lg": "거주지 분포(상·하반기 안정성 0.99), 동일 유형 시설 대비 유입 지수",
                     "interview": ch or "-",
                     "reliability": "높음(지역) / 참고(채널: 가상 응답)"})

    # Q5 걸림돌 -----------------------------------------------------------
    if iv.get("summary"):
        vb = iv["summary"].get("barrier_pct", {})
        nb = (iv.get("non_visitor_panel") or {}).get("summary", {}).get("barrier_pct", {})
        flags = []
        fee = str(plan.get("fee_type") or "")
        if ("무료" in fee or fee.upper() == "FREE") and _pct(vb, "비용") >= 25:
            flags.append("기획안은 무료인데 '비용'이 걸림돌로 많이 나옴 → 인터뷰 응답 신뢰 낮음")
        near = cat.get("top3_concentration_pct")
        if near and near >= 60 and _pct(vb, "거리") >= 25:
            flags.append(f"LG상 방문자 {near}%가 상위 3개 지역 거주 — '거리' 응답은 원거리 잠재층 이야기로 해석")
        rows.append({"question": "무엇이 걸림돌인가 / 무엇을 바꿀까",
                     "answer": (_survey_barrier_txt("예상관람층", vb, iv["summary"].get("barrier_top"), iv) +
                                (" / " + _survey_barrier_txt("비관람층", nb, ((iv.get("non_visitor_panel") or {}).get("summary") or {}).get("barrier_top"), iv)
                                 if nb else "")),
                     "simulator": ("민감도: " + str(out["sensitivity"]["robustness"])) if (out.get("sensitivity") or {}).get("robustness") else "-",
                     "lg": "인터뷰 대상자 구성(성·연령·거주지·주중/주말) = LG 같은 시설·기간",
                     "interview": "; ".join(iv["summary"].get("change_mind", [])[:2]) or "-",
                     "consistency": (flags or ["기획안 조건·LG 사실과 어긋나는 응답 없음"]) + _check_txt(iv),
                     "reliability": "참고(정성 의견)"})   # v4.1: 범주값은 그대로(걸림돌 출처 설명은 answer 문장에)
    for r in rows:   # label the numeric source honestly for Tier B
        r["source_label"] = simlab
    return {"rows": rows, "tier": "B" if tier_b else "A",
            "principles": ["숫자는 시뮬레이터·LG U+(·서울서베이)에서만 나옵니다.",
                           "언제(주중/주말)는 LG U+ 실제 구성으로 판단합니다(인터뷰 시기 응답은 검증 실패).",
                           "가상인터뷰는 이유·조건·채널을 설명하는 근거로만 씁니다.",
                           "가상인터뷰 결론은 재표본으로 안정적일 때만 단정하고, 규칙 점검(실제 근거·기획안 조건·답변 일관성)을 통과한 답변만 씁니다.",
                           "배후지가 겹치는 시설의 행사 경고는 검증에서 효과가 없어 넣지 않았습니다."]}


def card_markdown(card: dict) -> str:
    if not card.get("rows"):
        return ""
    L = [("## 통합 판단표 (참고 추정 · LG U+ · 가상인터뷰)" if card.get("tier") == "B"
          else "## 통합 판단표 (시뮬레이터 · LG U+ · 가상인터뷰)"), ""]
    for r in card["rows"]:
        L.append(f"### {r['question']}")
        L.append(f"- **판단:** {r['answer']}")
        for k, lab in (("simulator", r.get("source_label", "시뮬레이터")), ("lg", "LG U+"), ("interview", "가상인터뷰")):
            if r.get(k) and r[k] != "-":
                L.append(f"- {lab}: {r[k]}")
        for c in r.get("consistency", []):
            L.append(f"- 일치 점검: {c}")
        L.append(f"- 신뢰도: {r['reliability']}")
        L.append("")
    L += ["원칙: " + " ".join(card["principles"])]
    return "\n".join(L)
