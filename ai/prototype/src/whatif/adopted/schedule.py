"""④ 운영 일정 설계 — 휴관 요일 후보별 모델 재예측(운영일수만 바꿈) + LG 요일·시간대 시설 방문 비중.

두 근거가 같은 방향일 때만 '추천'(모델이 가장 덜 줄어드는 요일이 LG 방문 비중도 가장 낮은 두 요일 안에 있을 때).
주의: 학습 자료 대부분이 하루짜리 공연이라 운영일수 변화에 대한 모델 반응은 참고값이다."""
from __future__ import annotations

import pandas as pd

from .features import DAYS, operating_days, profile

KO = {"MON": "월", "TUE": "화", "WED": "수", "THU": "목", "FRI": "금", "SAT": "토", "SUN": "일"}


def candidates(start: str, end: str, days_of_week: list[str], closed_dates: list[str]) -> list[dict]:
    period = (pd.Timestamp(end) - pd.Timestamp(start)).days + 1
    if period < 7:
        return []
    cur = [d for d in DAYS if d not in days_of_week]
    out = [{"label": "현재 일정" + (f"(매주 {'·'.join(KO[d] for d in cur)}요일 휴관)" if cur else "(휴관 요일 없음)"), "closed_weekdays": cur, "current": True}]
    if cur:
        out.append({"label": "휴관 요일 없음", "closed_weekdays": [], "current": False})
    for d in DAYS:
        if [d] != cur:
            out.append({"label": f"매주 {KO[d]}요일 휴관", "closed_weekdays": [d], "current": False})
    for c in out:
        dw = [d for d in DAYS if d not in c["closed_weekdays"]]
        c["operating_days"] = len(operating_days(start, end, dw, closed_dates))
    return out


def _lg_weekday(fid: str, months: list[int]) -> dict | None:
    P = profile(); w = P[(P.kind == "weekday_share") & (P.fid == str(fid)) & (P.month.isin(months))]
    if not len(w):
        return None
    m = w[[f"dow_{i}" for i in range(7)]].mean()
    return {DAYS[i]: float(m[f"dow_{i}"]) for i in range(7)}


def _lg_time(fid: str, months: list[int]) -> dict | None:
    P = profile(); p = P[(P.kind == "model_profile") & (P.fid == str(fid)) & (P.month.isin(months))]
    if not len(p):
        return None
    m = p[["LG_오전비중", "LG_오후비중", "LG_저녁비중"]].mean()
    return {"오전": float(m["LG_오전비중"]), "오후": float(m["LG_오후비중"]), "저녁": float(m["LG_저녁비중"])}


def design(cands: list[dict], medians: list[float], fid: str, months: list[int], slot: str) -> dict:
    if not cands:
        return {"status": "NOT_APPLICABLE", "reason": "운영 기간이 1주보다 짧아 휴관 요일 비교를 하지 않습니다."}
    base = medians[0]
    wd = _lg_weekday(fid, months)
    rows = []
    for c, v in zip(cands, medians):
        r = {"label": c["label"], "closed_weekdays": [KO[d] for d in c["closed_weekdays"]], "operating_days": c["operating_days"],
             "visitors": int(round(v / 10.0) * 10), "change_pct": round((v / base - 1) * 100, 1) if base else None, "current": c["current"]}
        if wd is not None:
            r["lg_weekly_share_closed_pct"] = round(sum(wd[d] for d in c["closed_weekdays"]) * 100, 1)
        rows.append(r)
    singles = [r for r, c in zip(rows, cands) if len(c["closed_weekdays"]) == 1]
    rec = None
    if singles and wd is not None:
        low2 = sorted(wd, key=wd.get)[:2]
        spread = max(r["change_pct"] for r in singles) - min(r["change_pct"] for r in singles)
        if spread <= 0.5:   # 모델에는 요일 변수가 없어(운영일수만) 하루 쉬는 요일끼리는 예측이 같다 → 요일 선택은 LG 비중으로만, 모델은 반대하지 않음
            rec = {"label": f"매주 {KO[low2[0]]}요일 휴관", "basis": "LG",
                   "why": f"모델은 어느 요일을 쉬어도 예측 변화가 같습니다(운영일수만 반영). LG U+ 시설 방문 비중이 가장 낮은 요일은 {KO[low2[0]]}요일입니다."}
        else:
            best = max(singles, key=lambda r: r["visitors"])
            bd = next(d for d, k in KO.items() if k == best["closed_weekdays"][0])
            rec = ({"label": best["label"], "basis": "모델+LG", "why": f"모델 예측이 가장 덜 줄고, LG U+ 시설 방문 비중도 낮은 요일({KO[bd]}요일)입니다."}
                   if bd in low2 else
                   {"label": None, "basis": None, "why": "모델과 LG U+ 요일 비중이 서로 다른 요일을 가리켜 추천하지 않습니다(두 근거가 같을 때만 추천)."})
    tm = _lg_time(fid, months)
    time_note = None
    if tm:
        top = max(tm, key=tm.get)
        hit = (slot == "오전" and top == "오전") or (slot == "오후" and top in ("오후", "저녁")) or slot == "오전·오후"
        time_note = {"busiest": top, "selected_slot": slot, "matches": bool(hit),
                     "reading": f"이 시설 방문인구가 가장 많은 시간대는 {top}입니다." + ("" if hit else f" 선택한 {slot} 시간대와 다릅니다.")}
    return {"status": "OK", "rows": rows, "recommendation": rec, "lg_weekday_share_pct": {KO[d]: round(v * 100, 1) for d, v in (wd or {}).items()} or None,
            "time_of_day": time_note,
            "caution": "휴관 요일 효과는 과거 패턴상 차이이며 원인 효과가 아닙니다. 학습 자료 대부분이 하루짜리 공연이라 운영일수 변화에 대한 반응은 참고값입니다. "
                       "LG U+ 비중은 시설 전체 방문인구 기준(프로그램 관객 아님)입니다."}
