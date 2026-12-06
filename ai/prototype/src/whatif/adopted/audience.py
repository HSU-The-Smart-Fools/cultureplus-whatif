"""⑤ 타깃 관객 적합도 + 홍보 대상 제안 — 시설·기간 LG U+ 방문인구 구성 ÷ 같은 유형 시설 평균(지수).

예측 숫자에는 쓰지 않는다(구성비의 관람객 수 기여 ≈ 0, E177b). 화면에는 단계(평균보다 많음/비슷/적음)만 낸다.
검증 E179(안정성·변별력·이용대상 타당성·잔차 연결)는 아직 하지 않았다."""
from __future__ import annotations

from .features import profile

AGE_COL = {"20대 미만": "LG_연령_20대미만", "20대": "LG_연령_20대", "30대": "LG_연령_30대", "40대": "LG_연령_40대", "50대": "LG_연령_50대",
           "60대 이상": "LG_연령_60대이상"}
HH = {"LG_가구_1인가구": "1인 가구", "LG_가구_2인가구": "2인 가구", "LG_가구_시니어": "시니어 가구", "LG_가구_중년_1인": "중년 1인 가구",
      "LG_가구_중년_2인": "중년 2인 가구", "LG_가구_중년_자녀동거_자녀": "자녀와 사는 가구(자녀)", "LG_가구_중년_자녀동거_중년": "자녀와 사는 가구(부모)",
      "LG_가구_키즈맘_미취학": "미취학 자녀 가구", "LG_가구_키즈맘_초등생": "초등생 자녀 가구", "LG_가구_키즈맘_중학생": "중학생 자녀 가구"}
FAMILY = ["LG_가구_키즈맘_미취학", "LG_가구_키즈맘_초등생", "LG_가구_키즈맘_중학생", "LG_가구_중년_자녀동거_자녀", "LG_가구_중년_자녀동거_중년"]


def _lv(idx: float | None) -> str | None:
    if idx is None:
        return None
    return "평균보다 많음" if idx >= 1.2 else "평균보다 적음" if idx <= 0.8 else "평균과 비슷"


def fit(fid: str, months: list[int], target: dict | None) -> dict:
    P = profile(); C = P[P.kind == "composition"]
    f = C[(C.fid == str(fid)) & (C.month.isin(months))]
    if not len(f):
        return {"status": "NOT_AVAILABLE", "reason": "이 시설의 LG U+ 구성 자료가 없습니다."}
    grp = f.group.iloc[0]; r = C[(C.fid == f"REF:{grp}") & (C.month.isin(months))]
    cols = [c for c in C.columns if c.startswith("LG_") and c in r.columns]
    fm, rm = f[cols].mean(), r[cols].mean()
    idx = {c: (float(fm[c] / rm[c]) if rm[c] and rm[c] == rm[c] and fm[c] == fm[c] else None) for c in cols}
    male_idx = float((1 - fm["LG_여성비중"]) / (1 - rm["LG_여성비중"])) if "LG_여성비중" in fm else None
    ages = {a: _lv(idx.get(c)) for a, c in AGE_COL.items()}
    hh = sorted([(c, idx[c]) for c in HH if idx.get(c) is not None], key=lambda kv: -kv[1])
    out = {"status": "OK", "reference": f"같은 유형 시설 평균({grp})", "months": months,
           "age_levels": ages, "sex_levels": {"여성": _lv(idx.get("LG_여성비중")), "남성": _lv(male_idx)},
           "main_groups": [a for a, c in sorted(AGE_COL.items(), key=lambda kv: -(idx.get(kv[1]) or 0)) if (idx.get(c) or 0) >= 1.2][:2],
           "main_households": [HH[c] for c, v in hh if v >= 1.2][:2],
           "outside_seoul": _lv(idx.get("LG_서울외거주비중")), "foreigners": _lv(idx.get("LG_외국인비중"))}
    # 그래프용 숫자: 같은 유형 시설 평균 = 1.0 인 상대 지수(LG 원값·인원 아님), 연령대별 주말·여성 비중(이 시설·기간)
    r2 = lambda v: round(float(v), 2) if v is not None else None  # noqa: E731
    out["age_index"] = {a: r2(idx.get(c)) for a, c in AGE_COL.items()}
    out["sex_index"] = {"여성": r2(idx.get("LG_여성비중")), "남성": r2(male_idx)}
    out["other_index"] = {"서울 밖 거주": r2(idx.get("LG_서울외거주비중")), "외국인": r2(idx.get("LG_외국인비중"))}
    out["household_index"] = {HH[c]: r2(v) for c, v in hh}
    # 2026-11-28 화면: '배' 대신 실제 비중(%)을 나란히 보여 줌 — 이 시설(기획 기간과 같은 달) vs 같은 유형 시설 평균
    pc = lambda v: round(float(v) * 100, 1) if v is not None and v == v else None  # noqa: E731
    out["age_share"] = {a: pc(fm.get(c)) for a, c in AGE_COL.items()}
    out["age_ref_share"] = {a: pc(rm.get(c)) for a, c in AGE_COL.items()}
    out["household_share"] = {HH[c]: pc(fm.get(c)) for c in HH if c in fm}
    out["household_ref_share"] = {HH[c]: pc(rm.get(c)) for c in HH if c in rm}
    out["other_share"] = {"여성": pc(fm.get("LG_여성비중")), "서울 밖 거주": pc(fm.get("LG_서울외거주비중")), "외국인": pc(fm.get("LG_외국인비중"))}
    out["other_ref_share"] = {"여성": pc(rm.get("LG_여성비중")), "서울 밖 거주": pc(rm.get("LG_서울외거주비중")), "외국인": pc(rm.get("LG_외국인비중"))}
    out["reference_group"] = grp
    ap = P[(P.kind == "age_profile") & (P.fid == str(fid)) & (P.month.isin(months))]
    if len(ap):
        g = ap.groupby("age")[["weekend_share", "female_share"]].mean()
        out["age_detail"] = {a: {"weekend_pct": round(float(g.loc[a, "weekend_share"]) * 100), "female_pct": round(float(g.loc[a, "female_share"]) * 100)}
                             for a in AGE_COL if a in g.index and g.loc[a].notna().all()}
        out["facility_weekend_pct"] = round(float((fm.get("LG_주말비중") or 0) * 100)) if "LG_주말비중" in fm else None
    if not out["main_groups"]:
        out["main_groups_note"] = "평균보다 두드러지게 많이 오는 연령층은 없습니다."
    # 타깃 적합도
    t_ages = (target or {}).get("ages") or []; t_sex = (target or {}).get("sex")
    if t_ages or t_sex:
        a_cols = [AGE_COL[a] for a in t_ages if a in AGE_COL] or list(AGE_COL.values())
        fs, rs = float(fm[a_cols].sum()), float(rm[a_cols].sum())
        if t_sex in ("FEMALE", "MALE"):
            sf = fm["LG_여성비중"] if t_sex == "FEMALE" else 1 - fm["LG_여성비중"]; sr = rm["LG_여성비중"] if t_sex == "FEMALE" else 1 - rm["LG_여성비중"]
            fs, rs = fs * float(sf), rs * float(sr)
        ti = fs / rs if rs else None
        lvl = "높음" if ti and ti >= 1.2 else "낮음" if ti and ti <= 0.8 else "보통"
        tl = " ".join(t_ages) + (" " + {"FEMALE": "여성", "MALE": "남성"}[t_sex] if t_sex in ("FEMALE", "MALE") else "")
        out["target_fit"] = {"target": tl.strip(), "level": lvl, "reading": {
            "높음": f"타깃({tl.strip()})이 이 시설 방문인구에서 같은 유형 시설 평균보다 많습니다.",
            "보통": f"타깃({tl.strip()})이 이 시설 방문인구에서 같은 유형 시설 평균과 비슷합니다.",
            "낮음": f"타깃({tl.strip()})이 이 시설 방문인구에서 같은 유형 시설 평균보다 적습니다. 타깃 대상 외부 채널 홍보 비중을 높이거나 홀·시설 선택을 다시 검토해 보세요."}[lvl]}
    else:
        out["target_fit"] = {"target": None, "level": None, "reading": "타깃층을 입력하면 이 시설 방문인구와 맞는지 알려 드립니다."}
    promo = []
    if out["outside_seoul"] == "평균보다 많음":
        promo.append({"signal": "서울 밖 거주 방문인구가 많음", "suggestion": "교통·관광 연계 채널, 원거리 방문객용 일정 안내"})
    if out["foreigners"] == "평균보다 많음":
        promo.append({"signal": "외국인 방문인구가 많음", "suggestion": "다국어 안내, 외국인 대상 채널"})
    if any((idx.get(c) or 0) >= 1.2 for c in FAMILY):
        promo.append({"signal": "자녀가 있는 가구가 많음", "suggestion": "주말·가족 패키지, 학부모 커뮤니티"})
    if (idx.get("LG_연령_20대") or 0) >= 1.2 or (idx.get("LG_연령_30대") or 0) >= 1.2:
        promo.append({"signal": "20~30대가 많음", "suggestion": "SNS 중심 홍보"})
    if (idx.get("LG_연령_60대이상") or 0) >= 1.2 or (idx.get("LG_가구_시니어") or 0) >= 1.2:
        promo.append({"signal": "60대 이상·시니어 가구가 많음", "suggestion": "오프라인·지역 매체 중심 홍보"})
    out["promotion"] = promo
    out["caution"] = ("LG U+ 시설 방문인구 구성(프로그램 관객 구성 아님)을 같은 유형 시설 평균과 비교한 참고 정보입니다. 예측 인원에는 쓰지 않으며, "
                      "홍보 제안은 규칙에 따른 제안으로 효과가 검증되지 않았습니다(검증 E179 진행 전).")
    return out
