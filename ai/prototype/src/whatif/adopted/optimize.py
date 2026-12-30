"""조건 조정 시뮬레이션 (E182, 2026-11-28) — 기획자가 바꿀 수 있는 조건을 하나씩 바꿔 같은 모델로 다시 예측하고,
효과가 있는 조건을 모아 '추천 조합'을 한 번 더 예측한다.

조정 항목: 시간대(공연) · 유료/무료 · 개막 시기(같은 기간 길이로 −2~+2개월) · 운영 기간(14일 이상, ×0.5~×1.5) · 주 1일 휴관 유무.
홀 변경은 제외(E182: 홀 규모·프로그램 성격이 섞인 차이).
고정: 테마·인지도(기획 내용), LG 프로필은 바뀐 개막 월의 값.

표시 규칙(PREREG E182):
  - 대안은 학습 지지도가 있을 때만: 같은 장소 학습 행 ≥5, 장소 학습이 15행 미만이면 같은 테마 전 시설 ≥20행(‘다른 시설 기록 기반’ 표시).
  - 항목별 최대 |변화| <2% 면 '예측 차이 없음'.
  - 추천: 목표가 있으면 목표 달성 확률 최대 → 범위가 좁은 쪽 → 바꾸는 항목이 적은 쪽. 목표가 없으면 기준 예측 최대 → 같은 순서.
모델 시뮬레이션 비교일 뿐 실제 효과(원인)는 검증 전이다(PLAN_C 감사)."""
from __future__ import annotations

import re
from functools import lru_cache

import pandas as pd

from .. import config as C
from . import catalog, features, forecast

LEVER_NAMES = {"slot": "시간대", "fee": "요금", "month": "개막 시기", "length": "운영 기간", "venue": "공간(홀)", "closed": "휴관"}
MIN_EFFECT = 2.0


@lru_cache(maxsize=1)
def _ctx() -> pd.DataFrame:
    return pd.read_parquet(C.DATA / "lgu_adopted_context.parquet")


def _code(col: str, val):
    cats = catalog.meta()["cats"][col]
    return float(cats.index(val)) if val in cats else None


def _support(place: str, theme: str, mask_fn, n_train: int) -> tuple[int, str]:
    """(근거 사례 수, 근거 종류). 같은 공간 ≥5 → 근거 충분. 장소 학습 <15 이면 같은 테마 전 시설 ≥20 도 충분.
    2026-11-28 사용자 요청: 근거가 적은 조건도 '참고 조건'으로 보여 줌(같은 공간 1건 이상 또는 같은 테마 5건 이상). 추천은 근거 충분한 조건에서만."""
    d = _ctx(); pc, tc = _code("장소", place), _code("테마", theme)
    same = d[d["장소"] == pc] if pc is not None else d.iloc[0:0]
    n = int(mask_fn(same).sum())
    if n >= 5:
        return n, "같은 공간 기록"
    m = int(mask_fn(d[d["테마"] == tc]).sum()) if tc is not None else 0
    if n_train < 15 and m >= 20:
        return m, "다른 시설의 같은 테마 기록"
    if n >= 1 or m >= 5:
        return max(n, m), "참고(과거 사례 적음)"
    return n, ""


def _opdays(code: str, s: str, e: str, dow: list[str], closed: list[str]) -> int:
    op = features.operating_days(s, e, dow, closed)
    return len([d for d in op if not (code == "NMK" and d[5:] == "01-01")])


def _md(d: str) -> str:
    t = pd.Timestamp(d); return f"{t.month}.{t.day}"


def variants(code: str, v: dict, theme: str, slot: str, s: str, e: str, paid: int, rec: int, dow: list[str], closed: list[str], kind: str) -> list[dict]:
    """단일 항목 대안 목록. 각 항목: lever, label, change(무엇을 바꿨는지), params, support."""
    L = (pd.Timestamp(e) - pd.Timestamp(s)).days + 1
    base = {"venue": v, "slot": slot, "s": s, "e": e, "paid": paid, "dow": list(dow)}
    out = []

    def add(lever, label, change, mask, n_train=v["n_train"], **kw):
        p = {**base, **kw}
        n, src = _support(p["venue"]["model_place"], theme, mask, n_train) if mask is not None else (n_train, "같은 공간 기록")
        if src:
            out.append({"lever": lever, "label": label, "change": change, "params": p, "support_rows": n, "support_basis": src, "reference": src.startswith("참고")})

    if kind == "공연":
        for alt in ("오전", "오후", "오전·오후"):
            if alt != slot:
                c = _code("시간대", alt)
                add("slot", f"{alt} 회차", f"시간대 {slot} → {alt}", lambda d, c=c: d["시간대"] == c, slot=alt)
    add("fee", "무료 운영" if paid else "유료 운영", f"요금 {'유료 → 무료' if paid else '무료 → 유료'}", lambda d: d["유료"] == float(1 - paid), paid=1 - paid)
    for k in (-2, -1, 1, 2):
        s2 = (pd.Timestamp(s) + pd.DateOffset(months=k)).date(); e2 = s2 + pd.Timedelta(days=L - 1)
        s2, e2 = str(s2), str(e2.date() if hasattr(e2, "date") else e2)
        mo = pd.Timestamp(s2).month
        lab = f"{mo}월 공연 ({_md(s2)})" if L == 1 else f"{mo}월 개막 ({_md(s2)}~{_md(e2)})"
        add("month", lab, f"{'공연일' if L == 1 else '개막'} {abs(k)}개월 {'앞당김' if k < 0 else '늦춤'}", lambda d, mo=mo: d["시작월"] == float(mo), s=s2, e=e2)
    if L >= 14:
        for f in (0.5, 0.75, 1.25, 1.5):
            L2 = int(round(L * f))
            if L2 < 7 or L2 > 182 or L2 == L:
                continue
            e2 = str((pd.Timestamp(s) + pd.Timedelta(days=L2 - 1)).date())
            add("length", f"{L2}일 운영 (~{_md(e2)})", f"운영 기간 {L}일 → {L2}일", lambda d, L2=L2: d["진행기간"].between(L2 * 0.7, L2 * 1.3), e=e2)
    # 홀 변경은 넣지 않음(E182: 홀 차이 중앙 +102% — 홀 규모와 프로그램 성격이 섞인 차이라 '옮기면 늘어난다'로 읽히면 안 됨)
    if L >= 7:
        cur_closed = [d for d in features.DAYS if d not in dow]
        if cur_closed:
            add("closed", "휴관 요일 없음", f"매주 {'·'.join(_KO[d] for d in cur_closed)}요일 휴관 → 휴관 없음",
                lambda d: d["운영일수"] >= L * 0.9, dow=list(features.DAYS))
        else:
            add("closed", "매주 월요일 휴관", "휴관 없음 → 매주 월요일 휴관", lambda d: d["운영일수"].between(L * 0.7, L * 0.95),
                dow=[d for d in features.DAYS if d != "MON"])
    return out


_KO = {"MON": "월", "TUE": "화", "WED": "수", "THU": "목", "FRI": "금", "SAT": "토", "SUN": "일"}


def row_of(code: str, p: dict, theme: str, rec: int, closed: list[str]) -> tuple[list[float], int]:
    op = _opdays(code, p["s"], p["e"], p["dow"], closed)
    return features.row(p["venue"], theme, p["slot"], p["s"], p["e"], p["paid"], rec, max(op, 1)), op


def _summ(q, op, goal):
    f = forecast.summarize(q, op, goal)
    return {"visitors": f["visitors"], "range_80": f["range_80"], "goal_pct": (f.get("goal") or {}).get("probability_pct")}


def _key(r, goal):   # 2026-11-28: 목표 도달 가능성(확률)은 쓰지 않음 — 예상 관람객이 큰 쪽, 같으면 결과 폭이 좁고 바꾸는 조건이 적은 쪽
    w = r["range_80"][1] / max(r["range_80"][0], 1)
    return (r["visitors"], -w, -r.get("n_changes", 1))


def assemble(base_q, base_op: int, vs: list[dict], vq: list, goal: int | None, combo: dict | None = None) -> dict:
    base = {**_summ(base_q, base_op, goal), "label": "입력한 조건", "n_changes": 0}
    rows = []
    for v, q in zip(vs, vq):
        r = {**_summ(q, v["op"], goal), "lever": v["lever"], "lever_name": LEVER_NAMES[v["lever"]], "label": v["label"], "change": v["change"],
             "support_rows": v["support_rows"], "support_basis": v["support_basis"], "reference": v.get("reference", False), "n_changes": 1}
        r["change_pct"] = round((r["visitors"] / base["visitors"] - 1) * 100, 1) if base["visitors"] else None
        rows.append(r)
    levers = []
    for lv in LEVER_NAMES:
        rs = [r for r in rows if r["lever"] == lv]
        if not rs:
            continue
        mx = max(abs(r["change_pct"] or 0) for r in rs)
        best = max(rs, key=lambda r: _key(r, goal))
        levers.append({"lever": lv, "name": LEVER_NAMES[lv], "n_options": len(rs), "max_abs_change_pct": mx, "effect": mx >= MIN_EFFECT,
                       "best_label": best["label"], "best_change_pct": best["change_pct"]})
    cands = [base] + [r for r in rows if abs(r["change_pct"] or 0) >= MIN_EFFECT and not r.get("reference")]
    if combo:
        cands.append(combo)
    rec = max(cands, key=lambda r: _key(r, goal))
    refs = [r for r in rows if r.get("reference") and (r["change_pct"] or 0) >= MIN_EFFECT and r["visitors"] > rec["visitors"]]
    best_ref = max(refs, key=lambda r: _key(r, goal)) if refs else None
    return {"status": "OK", "goal": goal, "base": base, "rows": rows, "levers": levers, "combo": combo,
            "recommended": {k: rec.get(k) for k in ("label", "change", "changes", "visitors", "range_80", "goal_pct", "n_changes", "lever_name")},
            "recommended_is_base": rec is base,
            "best_reference": {k: best_ref.get(k) for k in ("label", "change", "visitors", "range_80", "change_pct", "lever_name", "support_rows")} if best_ref else None,
            "rule": "예상 관람객이 가장 많은 조건(같으면 결과 폭이 좁고 바꾸는 조건이 적은 쪽). 근거 사례가 충분한 조건만 추천하고, 사례가 적은 조건은 참고로만 표시. 2% 미만 차이는 '차이 없음'.",
            "caution": "같은 모델로 조건만 바꿔 다시 예측한 비교값입니다. 과거 기록의 경향을 따른 것이며 조건을 바꿨을 때의 실제 효과는 검증 전입니다."}


def combo_params(base_p: dict, vs: list[dict], vq: list, base_q, base_op: int, goal: int | None) -> dict | None:
    """항목별 최선 대안(2% 이상 개선)만 모은 조합. 같은 항목에서는 하나만."""
    base_v = _summ(base_q, base_op, goal)
    best = {}
    for v, q in zip(vs, vq):
        if v.get("reference"):
            continue
        r = _summ(q, v["op"], goal); ch = (r["visitors"] / base_v["visitors"] - 1) * 100 if base_v["visitors"] else 0
        better = (r["goal_pct"] or 0) > (base_v["goal_pct"] or 0) if goal else ch >= MIN_EFFECT
        if ch >= MIN_EFFECT and better and (v["lever"] not in best or _key({**r, "n_changes": 1}, goal) > _key({**best[v["lever"]][1], "n_changes": 1}, goal)):
            best[v["lever"]] = (v, r)
    if len(best) < 2:
        return None
    p = dict(base_p)
    if "month" in best and "length" in best:   # 개막 이동 후 같은 비율로 기간 조정
        L2 = (pd.Timestamp(best["length"][0]["params"]["e"]) - pd.Timestamp(base_p["s"])).days
        s2 = best["month"][0]["params"]["s"]; p.update({"s": s2, "e": str((pd.Timestamp(s2) + pd.Timedelta(days=L2)).date())})
        used = ["month", "length"]
    else:
        used = []
    for lv, (v, _) in best.items():
        if lv in used:
            continue
        for k in ("venue", "slot", "paid", "dow") if lv != "month" and lv != "length" else ("s", "e"):
            if v["params"][k] != base_p[k]:
                p[k] = v["params"][k]
    return {"params": p, "changes": [best[lv][0]["change"] for lv in best], "label": "추천 조합", "n_changes": len(best)}


# ---------------------------------------------------------------------- 운영 일정 최적화(2026-11-28 사용자 설계)
# 입력한 기획안에서 개막 시기·운영 기간을 바꾼 후보를 같은 모델로 시뮬레이션하고, 세 지표를 '입력안 대비'로 합쳐 상위 3개 안을 고른다.
#   예상 관람객(모델, 50%) · 목표층 비율(그 시기 시설 방문객 중 목표 연령대, LG U+, 30%) · 과거 흥행 시기(같은 시설·종류 과거 프로그램의
#   개막 달별 성과, 20%). 목표층이 없으면 50:30 을 관람객:흥행 시기 = 62.5:37.5 로 나눔. 인과 효과는 검증 전(화면에 표시).
WEIGHTS = {"visitors": 0.5, "target": 0.3, "season": 0.2}
_WD_CODES = ["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"]


@lru_cache(maxsize=8)
def _season_table(code: str, kind: str, venue_key: str) -> dict:
    """개막 달 → (그 달 개막 과거 프로그램 성과 중앙값 ÷ 전체 중앙값), 표본 적으면 1 쪽으로 당김(k=3)."""
    from . import similar
    c = similar.catalog(); d = c[(c.facility_key == code) & (c.kind == kind)]
    if venue_key:
        dv = d[d.venue.astype(str).str.replace(" ", "").str.contains(venue_key)]
        d = dv if len(dv) >= 30 else d
    if not len(d):
        return {}
    allm = float(d.per_unit.median()); out = {}
    for m, g in d.groupby(pd.to_datetime(d.start).dt.month):
        n = len(g); r = float(g.per_unit.median()) / allm if allm else 1.0
        out[int(m)] = round((r * n + 1.0 * 3) / (n + 3), 3)
    return out


def schedule_candidates(s: str, e: str, dow: list[str], kind: str) -> list[dict]:
    L = (pd.Timestamp(e) - pd.Timestamp(s)).days + 1; out = []
    for k in (-2, -1, 1, 2):
        s2 = pd.Timestamp(s) + pd.DateOffset(months=k); e2 = s2 + pd.Timedelta(days=L - 1)
        out.append({"kind": "month", "s": str(s2.date()), "e": str(e2.date()), "dow": list(dow),
                    "label": f"{'공연일' if L == 1 else '개막'} {abs(k)}개월 {'앞당김' if k < 0 else '늦춤'}"})
    if L >= 14:
        for f in (0.75, 1.25):
            L2 = int(round(L * f))
            if 7 <= L2 <= 182:
                out.append({"kind": "length", "s": s, "e": str((pd.Timestamp(s) + pd.Timedelta(days=L2 - 1)).date()), "dow": list(dow),
                            "label": f"운영 기간 {L2}일로 {'단축' if f < 1 else '연장'}"})
        for k in (-1, 1):   # 개막 시기와 기간을 함께 바꾼 안
            s2 = pd.Timestamp(s) + pd.DateOffset(months=k); L2 = int(round(L * 1.25))
            if L2 <= 182:
                out.append({"kind": "combo", "s": str(s2.date()), "e": str((s2 + pd.Timedelta(days=L2 - 1)).date()), "dow": list(dow),
                            "label": f"개막 {abs(k)}개월 {'앞당김' if k < 0 else '늦춤'} + 기간 {L2}일"})
    return out


def target_share(fid: str, months: list[int], ages: list[str]) -> float | None:
    from . import audience
    if not ages:
        return None
    a = audience.fit(fid, months, {"ages": ages})
    sh = a.get("age_share") or {}
    v = [sh.get(x) for x in ages if sh.get(x) is not None]
    return round(float(sum(v)), 1) if v else None


def schedule_plans(code: str, v: dict, theme: str, slot: str, s: str, e: str, paid: int, rec: int, dow: list[str], closed: list[str],
                   kind: str, target_ages: list[str], predict) -> dict:
    """predict: X(list) → 분위수 목록. 입력안 + 후보 전부 시뮬레이션 → 점수 상위 3개 안."""
    from . import features as F
    cands = [{"kind": "base", "s": s, "e": e, "dow": list(dow), "label": "입력한 기획안"}] + schedule_candidates(s, e, dow, kind)
    X, ops = [], []
    for c in cands:
        op = _opdays(code, c["s"], c["e"], c["dow"], closed); ops.append(op)
        X.append(F.row(v, theme, slot, c["s"], c["e"], paid, rec, max(op, 1)))
    Q = predict(F.nan_to_none(X))
    vk = re.sub(r"\s", "", v.get("model_place", "")).replace("예술의전당", "").replace("세종문화회관", "") if kind == "공연" else ""
    season = _season_table(code, "전시" if kind == "전시" else "공연", vk)
    rows = []
    for c, q, op in zip(cands, Q, ops):
        f = forecast.summarize(q, op, None); ms = F.months(c["s"], c["e"])
        rows.append({**{k: c[k] for k in ("kind", "label", "s", "e")}, "days_of_week": c["dow"], "operating_days": op,
                     "visitors": f["visitors"], "range_80": f["range_80"], "target_share": target_share(v["lg_facility_id"], ms, target_ages),
                     "season_index": season.get(int(pd.Timestamp(c["s"]).month), 1.0), "open_month": int(pd.Timestamp(c["s"]).month)})
    b = rows[0]; w = dict(WEIGHTS)
    if b["target_share"] is None:
        w = {"visitors": 0.625, "target": 0.0, "season": 0.375}
    for r in rows:
        dv = (r["visitors"] / b["visitors"] - 1) if b["visitors"] else 0.0
        dt = ((r["target_share"] / b["target_share"] - 1) if r["target_share"] and b["target_share"] else 0.0)
        ds = (r["season_index"] / b["season_index"] - 1) if b["season_index"] else 0.0
        r["delta"] = {"visitors_pct": round(dv * 100, 1), "target_pp": round((r["target_share"] or 0) - (b["target_share"] or 0), 1) if b["target_share"] is not None else None,
                      "season_pct": round(ds * 100, 1)}
        cap = lambda x: max(-0.3, min(0.3, x))   # 한 지표가 점수를 독차지하지 않게(예: 국중박 흥행 시기 표본 13건이라 +100%% 이상 튐)  # noqa: E731
        r["score"] = round((w["visitors"] * cap(dv) + w["target"] * cap(dt) + w["season"] * cap(ds)) * 100, 2)
    alts = sorted(rows[1:], key=lambda r: -r["score"])[:3]
    plans = [b] + alts
    best = max(range(len(plans)), key=lambda i: plans[i]["score"])
    return {"status": "OK", "plans": plans, "best_index": best, "weights": w, "n_candidates": len(rows) - 1,
            "season_note": "같은 시설·종류 과거 프로그램의 개막 달별 성과(전체 중간값 = 1)",
            "caution": "일정만 바꿔 같은 방식으로 시뮬레이션한 비교입니다. 과거 경향에 따른 값이며 실제 효과를 보장하지는 않습니다."}
