"""Tier B 참고 추정 — 공식 일별 관람 데이터가 없는 서울 박물관·미술관 (문화기반시설총람 연간 관람인원 기반)

    기간 관람객(참고) = 총람 연간 관람인원(2024 실적) x 기간 배분율 x [80% 참고구간]
    기간 배분율 = Σ_운영일 w(d) / Σ_연간개관일 w(d),  w(d) = 월 계수 x 요일 계수 (공휴일은 주말 수준 x 공휴일 계수)
    계수 = 검증 시설 7곳의 계수 평균 (exp_tierb.py E1에서 선택된 방법; LG 자기 패턴은 다른 해 검증에서 이득이 없으면 미사용)

제공하지 않는 것: 프로그램(전시) 효과, 일별 수치. 모든 수치는 '참고 추정'이며 검증 오차·구간을 함께 표시.
"""
from __future__ import annotations

import json
import sys
from pathlib import Path
from whatif import config as C  # noqa: E402  (all paths live in whatif/config.py)

# bundled libraries are put on sys.path by whatif.config.setup()
import holidays  # noqa: E402
import numpy as np
import pandas as pd

HERE = Path(__file__).resolve().parent
D, RES = C.DATA, C.EVIDENCE
KR = holidays.KR(years=range(2015, 2031))
DAYS = {"MON": 0, "TUE": 1, "WED": 2, "THU": 3, "FRI": 4, "SAT": 5, "SUN": 6}


def _is_hol(dates) -> np.ndarray:
    return np.array([x in KR for x in dates])


def factors_from_daily(r: pd.Series) -> dict:
    """month index, weekday index (non-holiday days), weekday-holiday level relative to the weekend level."""
    r = r.dropna()
    r = r / r.mean()
    d = r.index
    hol = _is_hol(d)
    base = r[~hol]
    m = base.groupby(base.index.month).mean()
    w = (base / m.reindex(base.index.month).to_numpy()).groupby(base.index.weekday).mean()
    wk_hol = hol & (d.weekday < 5)
    rel = r / m.reindex(d.month).to_numpy()
    h = float(rel[wk_hol].mean() / w.iloc[5:].mean()) if wk_hol.any() and len(w) == 7 else 1.0
    return {"m": m / m.mean(), "w": w / w.mean(), "h": h}


def pool(fs: list[dict]) -> dict:
    gm = lambda xs: np.exp(np.log(pd.concat(xs, axis=1).clip(lower=1e-3)).mean(axis=1))
    return {"m": gm([f["m"] for f in fs]), "w": gm([f["w"] for f in fs]),
            "h": float(np.exp(np.mean([np.log(max(f["h"], 1e-3)) for f in fs])))}


def blend(a: dict, b: dict) -> dict:
    return {"m": np.sqrt(a["m"] * b["m"]), "w": np.sqrt(a["w"] * b["w"]), "h": a["h"]}


def apply_factors(F: dict, dates: pd.DatetimeIndex) -> pd.Series:
    m = F["m"].reindex(dates.month).fillna(1).to_numpy()
    w = F["w"].reindex(dates.weekday).fillna(1).to_numpy()
    wkend = float(F["w"].reindex([5, 6]).mean())
    hol = _is_hol(dates) & (dates.weekday < 5)
    return pd.Series(m * np.where(hol, wkend * F.get("h", 1.0), w), index=dates)


def lg_factors(g, lid: str | None) -> dict | None:
    if lid is None or lid not in g.fac.index:
        return None
    days = pd.date_range("2025-01-01", "2025-12-31")
    m = g.L[g.L.FACL_ID == lid].groupby("month").frth.sum()
    m = (m / pd.Series(days.month).value_counts().reindex(m.index)).reindex(range(1, 13))
    dw = g.dow[g.dow.FACL_ID == lid].groupby("dow").frth.sum()
    dw = (dw / pd.Series(days.weekday).value_counts().reindex(dw.index)).reindex(range(7))
    if m.isna().any() or dw.isna().any():
        return None
    return {"m": m / m.mean(), "w": dw / dw.mean()}


class TierB:
    """Reference estimate for Seoul museums / art museums in 문화기반시설총람 without official daily data."""

    def __init__(self, lgu=None):
        self.C = pd.read_parquet(D / "chongram_seoul.parquet")
        self.lgu = lgu
        fd = pd.read_parquet(D / "facility_daily.parquet")
        fd["date"] = pd.to_datetime(fd.date)
        p = fd[fd.date.dt.year == 2025].pivot(index="date", columns="facility", values="visitors")
        self.F = pool([factors_from_daily(p[c].where(p[c] > 0)) for c in p.columns])
        v = json.loads((RES / "tierb_validation.json").read_text(encoding="utf-8")) if (RES / "tierb_validation.json").exists() else {}
        self.val = v
        self.method = v.get("E1_shape", {}).get("best_method_cross_year", "S1")
        lv = RES / "level2025_validation.json"
        self.lv = json.loads(lv.read_text(encoding="utf-8")) if lv.exists() else {}
        k = D / "level_2025_known.csv"
        self.known25 = pd.read_csv(k).set_index("chongram_name") if k.exists() else pd.DataFrame()
        pp = D / "chongram_panel.parquet"
        self.panel = pd.read_parquet(pp) if pp.exists() else None
        self.own = self._own_monthly()

    @staticmethod
    def _own_monthly() -> dict:
        """v2 (exp_tierb_plus.py): facilities with multi-year OFFICIAL monthly admissions (관광지점 입장객통계) use their
        own monthly pattern (mean share of the last 3 normal years) — cross-year split error 15.8% vs 22.6% (SQ)."""
        import re
        f = D / "tour_seoul_monthly_2015_2025.csv"
        if not f.exists():
            return {}
        T = pd.read_csv(f)
        T = T[T.nf == "합계"].assign(y=lambda x: x.ym // 100, m=lambda x: x.ym % 100)
        out = {}
        for site in ("서대문자연사박물관", "서대문형무소역사관", "서울약령시 한의약박물관"):
            M = T[T.name == site].pivot_table(index="y", columns="m", values="v", aggfunc="sum")
            M = M[(M > 0).all(axis=1)].loc[lambda d: d.index.isin([2017, 2018, 2019, 2023, 2024, 2025])].tail(3)
            if len(M) < 2:
                continue
            share = M.div(M.sum(axis=1), axis=0).mean()
            days = pd.Series(pd.date_range("2025-01-01", "2025-12-31").month).value_counts().sort_index()
            m = share / days.reindex(share.index)
            out[re.sub(r"[\s()]", "", site)] = {"m": m / m.mean(), "years": [int(y) for y in M.index]}
        return out

    # ------------------------------------------------------------------ lookup
    def find(self, name: str) -> pd.Series | None:
        import re
        q = re.sub(r"[\s()]", "", name or "")
        if len(q) < 2:
            return None
        n = self.C.name.str.replace(r"[\s()]", "", regex=True)
        hit = self.C[n == q]
        if hit.empty:
            hit = self.C[n.str.contains(re.escape(q)) | n.map(lambda x: len(x) >= 4 and x in q)]
            hit = hit.iloc[(hit.name.str.len() - len(q)).abs().argsort()[:1]] if len(hit) else hit
        return hit.iloc[0] if len(hit) else None

    def _profile(self, row) -> tuple[dict, str]:
        import re
        own = self.own.get(re.sub(r"[\s()]", "", row["name"]))
        if own is not None:
            return ({"m": own["m"], "w": self.F["w"], "h": self.F["h"]},
                    f"자기 시설 월별 공식 실적({'·'.join(map(str, own['years']))}) x 검증시설 요일·공휴일 계수")
        if self.method == "SQ":
            hi = self.lgu is not None and isinstance(row.lg_id, str) and float(self.lgu.outside.get(row.lg_id, 0)) >= 0.42
            lf = lg_factors(self.lgu, row.lg_id) if hi else None
            return (blend(self.F, lf), "S3(LG 품질 HIGH)") if lf is not None else (self.F, "S1(검증시설 평균 패턴)")
        if self.method in ("S2", "S3") and self.lgu is not None and isinstance(row.lg_id, str):
            lf = lg_factors(self.lgu, row.lg_id)
            if lf is not None:
                return (blend(self.F, lf) if self.method == "S3" else {**lf, "h": self.F["h"]}), self.method
        return self.F, "S1"

    @staticmethod
    def usual_closed(open_days: float) -> set[int]:
        """총람 개관일수로 정기휴관 요일 추정: 300~330일 -> 월요일 휴관, >=350 -> 휴관 없음."""
        if open_days >= 350:
            return set()
        return {0}

    def _interval(self, horizon_years: int, annual: float) -> tuple[list[float], dict]:
        """80% band = cross-year period-split error x facility-level annual drift (Seoul museum/art panel 2023->2024)."""
        h = min(max(horizon_years, 1), 2)
        key = f"h{h}_panel" + ("_large" if annual >= 50000 else "")
        b = self.lv.get("L6_interval", {}).get(key)
        if b:
            return b["band80_ratio"], {**b, "band_key": key}
        e3 = self.val.get("E3_end_to_end", {}).get("observed_cross_year", {})
        b = e3.get(str(h)) or {}
        return b.get("band80_ratio", [0.6, 1.4]), b

    def level(self, row) -> dict:
        """연간 규모: 2025 실적(공개 통계·보도자료)이 있으면 2024 총람 x 2025/2024 비율, 없으면 2024 총람."""
        import re
        key = re.sub(r"[\s()]", "", row["name"])
        if len(self.known25) and key in self.known25.index:
            k = self.known25.loc[key]
            if pd.notna(k.get("abs_2025")):
                return {"annual": float(k.abs_2025), "year": 2025, "basis": f"2025 실적({k.basis})",
                        "confidence": k.confidence, "source": k.source}
            return {"annual": float(row.visitors_2024) * float(k.ratio_2025_over_2024), "year": 2025,
                    "basis": f"총람 2024 x 2025 증감({k.basis})", "confidence": k.confidence, "source": k.source}
        return {"annual": float(row.visitors_2024), "year": 2024, "basis": "총람 2025판(2024 실적)",
                "confidence": "-", "source": "문화기반시설총람"}

    def history(self, row) -> dict:
        if self.panel is None:
            return {}
        import re
        k = re.sub(r"\(.*?\)|[\s·ㆍ.\-_'\"]", "", row["name"])
        h = self.panel[(self.panel.key == k) & (self.panel.kind == row.kind)].set_index("year").visitors.dropna()
        out = {int(y): int(v) for y, v in h.items()}
        if len(h) >= 2:
            ch = h.pct_change().dropna()
            out["max_yoy_change_pct"] = round(float(100 * ch.abs().max()), 1)
            if h.duplicated().any():
                out["flag_repeat"] = "총람 연도별 값이 똑같이 반복됨 — 갱신 누락 의심(수치 신뢰도 낮음)"
            if ch.abs().max() > 0.5:
                out["flag"] = "최근 3년 중 연 50% 이상 변동 — 리모델링·휴관·대형전시 등 확인 필요(참고 추정 신뢰도 낮음)"
        return out

    # ------------------------------------------------------------------ main
    def estimate(self, name: str, start: str, end: str, days_of_week=None, closed_dates=(), target_ages=None) -> dict:
        row = self.find(name)
        if row is None:
            return {"status": "NOT_IN_CHONGRAM", "reason": "문화기반시설총람(박물관·미술관)에서 찾지 못했습니다."}
        if row.status != "OK":
            return {"status": "NO_ANNUAL_DATA", "facility": row["name"], "reason": "총람에 관람인원이 없거나 휴관 시설입니다."}
        s, e = pd.Timestamp(start), pd.Timestamp(end)
        uc = self.usual_closed(row.open_days)
        dows = {DAYS[d] for d in (days_of_week or DAYS)}
        closed = {pd.Timestamp(x) for x in closed_dates}
        F, used = self._profile(row)
        # annual level: year with the facility's usual closures; scale = visitors / Σ w over usual open days
        yr = pd.date_range(f"{s.year}-01-01", f"{s.year}-12-31")
        yopen = yr[~yr.weekday.isin(list(uc)) & ~((yr.month == 1) & (yr.day == 1))]
        w_year = apply_factors(F, yopen)
        lvl = self.level(row)
        per_w = lvl["annual"] / float(w_year.sum())
        days = pd.date_range(s, e)
        op = days[days.weekday.isin(list(dows)) & ~days.weekday.isin(list(uc)) & ~days.isin(list(closed))
                  & ~((days.month == 1) & (days.day == 1))]
        if len(op) == 0:
            return {"status": "INVALID_INPUT", "reason": "운영일이 0일입니다(요일·휴관일·시설 정기휴관 확인)."}
        w = apply_factors(F, op)
        point = per_w * w.sum()
        horizon = max(s.year - lvl["year"], 1)
        (lo, hi), band_info = self._interval(horizon, lvl["annual"])
        monthly = (w * per_w).groupby(op.to_period("M")).agg(["sum", "size"])
        r = lambda x: int(round(float(x), -1 if x < 10000 else -2))
        out = {"status": "REFERENCE_ESTIMATE", "tier": "B", "facility": row["name"], "kind": row.kind, "gu": row.gu,
               "lg_id": row.lg_id if isinstance(row.lg_id, str) else None,
               "source": "문화기반시설총람 2025(2024년 관람 실적) — 문화빅데이터플랫폼 무료 공개 통계",
               "annual_visitors_2024": int(row.visitors_2024), "open_days_2024": int(row.open_days),
               "annual_level_used": {"visitors": int(round(lvl["annual"], -2)), "year": lvl["year"], "basis": lvl["basis"],
                                     "confidence": lvl["confidence"], "source": lvl["source"]},
               "history": self.history(row),
               "assumed_regular_closure": [["월", "화", "수", "목", "금", "토", "일"][i] for i in sorted(uc)] or ["없음"],
               "operating_days": int(len(op)),
               "period_visitors_reference": r(point), "band80": [r(point * lo), r(point * hi)],
               "daily_avg_reference": r(point / len(op)),
               "monthly": [{"month": str(k), "days": int(v["size"]), "visitors": r(v["sum"])} for k, v in monthly.iterrows()],
               "share_of_year_pct": round(100 * w.sum() / w_year.sum(), 1),
               "profile_method": used,
               "validation": {**self._validation_text(horizon), "band": band_info},
               "not_provided": {"program_effect": "공식 일별 데이터가 없는 시설은 전시 효과 검증 불가 — '프로그램 포함' 수치는 제공하지 않음",
                                "daily_numbers": "연간 총량을 나눈 값이라 일별 수치는 의미가 약함(월 단위까지만 표시)"}}
        out["benchmark"] = self.benchmark(row)
        if target_ages and self.lgu is not None and isinstance(row.lg_id, str):
            tr = self.target_share(row.lg_id, op, target_ages)
            if tr:
                tr["visitors_reference"] = r(point * tr["share_pct"] / 100)
                out["target_reference"] = tr
        return out

    def target_share(self, lid: str, op: pd.DatetimeIndex, ages: list[str], visit_w: dict | None = None) -> dict | None:
        """LG 연령 구성(성·연령 미상 제외 분모)을 운영일의 월x주중/주말 비중으로 가중. visit_w(서울서베이 관람성향)가
        있으면 관람객 가중 비중도 함께. 참고값."""
        AG = ["20대 미만", "20대", "30대", "40대", "50대", "60대 이상"]
        L = self.lgu.L[self.lgu.L.FACL_ID == lid].set_index(["month", "wp"])
        if L.empty:
            return None
        key = pd.Series([(d.month, "주말" if d.weekday() >= 5 else "주중") for d in op]).value_counts()
        A = L[[f"age_{a}" for a in AG]].mul(L.frth, axis=0)
        A.columns = AG
        A = A.reindex(key.index).mul(key.to_numpy() / L.frth.reindex(key.index).to_numpy(), axis=0).sum()
        if A.sum() <= 0:
            return None
        sh = float(A[ages].sum() / A.sum())
        out = {"ages": ages, "share_pct": round(100 * sh, 1), "method": "LG U+ 시설 주변 유동인구 연령 구성(미상 제외)"}
        vw = visit_w if visit_w is not None else getattr(self, "visit_w", None)
        if vw:
            w = pd.Series({a: np.mean([vw.get((a, s), np.nan) for s in ("MALE", "FEMALE")]) for a in AG}).fillna(0)
            B = A * w
            out["visitor_weighted_share_pct"] = round(100 * float(B[ages].sum() / B.sum()), 1)
            out["share_pct"] = out["visitor_weighted_share_pct"]
            out["method"] += " x 서울서베이 연령별 관람 성향"
        out["note"] = "실제 관람객 연령 구성과 다를 수 있는 참고값"
        return out

    def _validation_text(self, horizon: int) -> dict:
        v = self.val
        if not v:
            return {}
        e1 = v["E1_shape"]["cross_year_by_window_days"]
        k = str(min(max(horizon, 1), 2))
        e3 = v["E3_end_to_end"]["observed_cross_year"].get(k) or v["E3_end_to_end"]["observed_cross_year"].get(int(k))
        return {"period_split_median_err_pct": {L: round(100 * x[self.method], 1) for L, x in e1.items()},
                "end_to_end_median_err_pct": e3["median_abs_err_pct"], "within_30pct_share": e3["within_30pct"],
                "band80_ratio": e3["band80_ratio"], "horizon_years_from_2024": horizon,
                "basis": "공식 데이터가 있는 박물관·미술관(국립중앙박물관 다년도, 관광지점 월별 4곳)에 같은 방법을 적용해 실제와 비교"}

    def weekday_profile(self, name: str, start: str, end: str, days_of_week=None, closed_dates=()) -> dict:
        """요일별 1일 평균(참고) — Tier B 배분 계수 기준."""
        o = self.estimate(name, start, end, days_of_week, closed_dates)
        if o.get("status") != "REFERENCE_ESTIMATE":
            return {}
        row = self.find(name)
        F, _ = self._profile(row)
        uc = self.usual_closed(row.open_days)
        days = pd.date_range(start, end)
        dows = {DAYS[d] for d in (days_of_week or DAYS)}
        op = days[days.weekday.isin(list(dows)) & ~days.weekday.isin(list(uc)) & ~days.isin([pd.Timestamp(x) for x in closed_dates])]
        w = apply_factors(F, op)
        per = w.groupby(op.weekday).mean()
        scale = o["period_visitors_reference"] / w.sum()
        wk = per[per.index < 5]
        return {"per_day": {["월", "화", "수", "목", "금", "토", "일"][d]: int(round(v * scale)) for d, v in per.items()},
                "weekend_vs_weekday_per_day": round(float(per[per.index >= 5].mean() / wk.mean()), 2) if len(wk) and (per.index >= 5).any() else None,
                "least_loss_weekday": ["월", "화", "수", "목", "금", "토", "일"][int(wk.idxmin())] if len(wk) else None,
                "least_loss_per_closure_day": int(round(wk.min() * scale)) if len(wk) else None}

    def windows(self, name: str, start: str, end: str, days_of_week=None, closed_dates=(), target_ages=None, top: int = 3) -> dict:
        """같은 길이의 다른 기간(2주 간격, 같은 해) 비교 — 총 관람객 또는 목표층 기준.
        검증(exp_tierb_windows): LG 품질 HIGH 시설 순위상관 0.70·차이 20%+ 94% / 그 외 0.51·85%."""
        cur = self.estimate(name, start, end, days_of_week, closed_dates, target_ages)
        if cur.get("status") != "REFERENCE_ESTIMATE":
            return {}
        s, e = pd.Timestamp(start), pd.Timestamp(end)
        L = (e - s).days
        key = (lambda o: (o.get("target_reference") or {}).get("visitors_reference")) if target_ages else (lambda o: o["period_visitors_reference"])
        cv = key(cur)
        if not cv:
            return {}
        cands = []
        for st in pd.date_range(f"{s.year}-01-01", f"{s.year}-12-31", freq="14D"):
            en = st + pd.Timedelta(days=L)
            if en.year != s.year:
                continue
            o = self.estimate(name, str(st.date()), str(en.date()), days_of_week, (), target_ages)
            if o.get("status") == "REFERENCE_ESTIMATE" and key(o):
                cands.append({"start_date": str(st.date()), "end_date": str(en.date()), "objective_value": key(o),
                              "period_visitors_reference": o["period_visitors_reference"],
                              "vs_current_pct": round(100 * (key(o) / cv - 1), 1)})   # % difference (same as engine)
        cands.sort(key=lambda x: -x["objective_value"])
        v = _load_json(RES / "tierb_windows_validation.json")
        hi = "LG 품질 HIGH" in cur["profile_method"]
        span = L + 1
        trust, likely = (50, 30) if span <= 3 else (50, 20) if span <= 10 else (30, 20) if span <= 21 else (20, 10)   # exp_window_spans.py
        for c in cands:
            gap = abs(c["vs_current_pct"])
            c["reliability"] = ("순위 신뢰 가능" if gap >= trust else ("우세 가능성" if gap >= likely else "차이 불확실"))
        return {"status": "COMPLETED", "objective": "target" if target_ages else "with_program",
                "objective_label": "목표층 참고값" if target_ages else "총 관람객 참고값",
                "current": {"start_date": start, "value": cv}, "top": cands[:top], "n_candidates": len(cands),
                "validation": (v.get("daily_NMK_8week") if hi else v.get("monthly_tour_2month")),
                "validation_basis": "LG 품질 HIGH 시설 기준(국립중앙박물관 다년도)" if hi else "LG 품질 HIGH 아님(관광지점 4곳 기준) — 차이 20% 이상일 때만 의미"}

    def arts_center(self, name: str) -> dict:
        """서울 문예회관(총람): 공연 일정이 관객을 좌우해 기간 추정은 검증 불가 -> 연간 규모 벤치마크만 제공."""
        import re
        f = D / "chongram_arts_center.parquet"
        if not f.exists():
            return {"status": "NOT_IN_CHONGRAM"}
        A = pd.read_parquet(f)
        q = re.sub(r"\(.*?\)|[\s·ㆍ.\-_'\"]", "", name or "")
        hit = A[A.key == q]
        if hit.empty and len(q) >= 3:
            hit = A[A.key.str.contains(re.escape(q)) | A.key.map(lambda x: len(x) >= 4 and x in q)]
        if hit.empty and len(q) >= 4:   # name inside parentheses, e.g. '종로문화체육센터(광화문아트홀)'
            inner = A.name.map(lambda n: [re.sub(r"[\s·ㆍ.\-_'\"]", "", x) for x in re.findall(r"\((.*?)\)", n)])
            hit = A[inner.map(lambda xs: any(q == x or (len(x) >= 4 and (x in q or q in x)) for x in xs))]
        if hit.empty and len(q) >= 4 and (D / "kopis_link.csv").exists():   # KOPIS venue name as alias (e.g. 성수아트홀)
            Lk = pd.read_csv(D / "kopis_link.csv")
            kk = Lk.kopis_name.map(lambda n: re.sub(r"\(.*?\)|\[.*?\]|[\s·ㆍ.\-_'\"]", "", n))
            m = Lk[(kk == q) | kk.map(lambda x: len(x) >= 4 and (x in q or q in x))]
            if len(m):
                hit = A[A.name == m.chongram_name.iat[0]]
        if hit.empty:
            return {"status": "NOT_IN_CHONGRAM"}
        r = hit.iloc[0]
        ok = A[A.visitors > 0]
        per_day = float(r.perf_users / r.perf_days) if r.perf_days and r.perf_days > 0 and pd.notna(r.perf_users) else None
        seats = int(np.nansum([r.seats_large, r.seats_mid, r.seats_small]))
        return {"status": "SCALE_BENCHMARK", "tier": "B-arts", "facility": r["name"], "gu": r.gu,
                "lg_id": r.lg_id if isinstance(r.lg_id, str) else None,
                "source": "문화기반시설총람 2025판(2024 실적) 문예회관",
                "annual_users_2024": int(r.visitors) if pd.notna(r.visitors) else None,
                "performance_users_2024": int(r.perf_users) if pd.notna(r.perf_users) else None,
                "performance_days_2024": int(r.perf_days) if pd.notna(r.perf_days) else None,
                "users_per_performance_day": int(round(per_day)) if per_day else None,
                "seats_total": seats or None,
                "rank_among_seoul_arts_centers": int((ok.visitors > r.visitors).sum() + 1), "n_seoul_arts_centers": int(len(ok)),
                "not_provided": {"period_visitors": "공연장은 관객이 공연 일정·작품에 좌우되어 달력 기반 기간 추정을 검증할 수 없음",
                                 "lg_based_counts": "LG 신호와 문예회관 연간 이용자 순위상관 0.08(21곳) — LG로 규모 추정 불가"}}

    def kopis(self, chongram_name: str, start: str | None = None, end: str | None = None) -> dict | None:
        """KOPIS(공연예술통합전산망, 공개 API) 예매 실적으로 공연장 보강 (exp_kopis.py, exp_kopis_pershow.py).
        Validated: audience per show is stable year to year (median error 16% vs 33% pooled; 80% range x0.67~1.5).
        Rejected : calendar period estimates / best months (period-share error 166~195%, month ranking 50~65%)."""
        lf, mf = D / "kopis_link.csv", D / "kopis_monthly.parquet"
        if not (lf.exists() and mf.exists()):
            return None
        L = pd.read_csv(lf)
        hit = L[L.chongram_name == chongram_name]
        if hit.empty:
            return None
        kn = hit.kopis_name.iat[0]
        M = pd.read_parquet(mf)
        V = _load_json(RES / "kopis_validation.json") or {}
        last = M.month.max()
        win = [str(p) for p in pd.period_range(pd.Period(last) - 11, pd.Period(last), freq="M")]
        g = M[(M.facility == kn) & M.month.isin(win)]
        t, sh = int(g.tickets.sum()), int(g.shows.sum())
        out = {"source": "KOPIS 공연예술통합전산망 예매 실적(공개 API)", "kopis_venue": kn,
               "recent_12m": {"from": win[0], "to": win[-1], "tickets": t, "shows": sh, "performances": int(g.performances.sum())}}
        t6 = V.get("T6_per_show_tickets", {})
        if sh >= 20:
            ps = t / sh
            lo, hi = (t6.get("per_show_q10_q90_ratio_own") or [0.67, 1.5])
            allv = M[M.month.isin(win) & M.facility.isin(L.kopis_name)].groupby("facility").agg(t=("tickets", "sum"), s=("shows", "sum"))
            allv = allv[allv.s >= 20]
            pct = float((allv.t / allv.s < ps).mean()) if len(allv) else None
            out["per_show"] = {"tickets_per_show": int(round(ps)), "range80_next_year": [int(round(ps * lo)), int(round(ps * hi))],
                               "example_10_shows": [int(round(10 * ps * lo, -1)), int(round(10 * ps, -1)), int(round(10 * ps * hi, -1))],
                               "percentile_among_seoul_public_venues": round(100 * pct) if pct is not None else None,
                               "validation": f"공연 1회당 예매 관객의 전년 기반 예측 오차 중앙값 {t6.get('median_ape_own_prev_year_pct', 16)}% "
                                             f"(공연장 평균값 사용 시 {t6.get('median_ape_pooled_pct', 33)}%), {t6.get('venues', 24)}곳 검증"}
        else:
            out["per_show"] = None
        if start and end:
            ms = sorted({(d.month) for d in pd.date_range(start, end)})
            yr = int(last[:4]) if all(f"{last[:4]}-{m:02d}" <= last for m in ms) else int(last[:4]) - 1
            same = M[(M.facility == kn) & M.month.isin([f"{yr}-{m:02d}" for m in ms])]
            out["same_months_last_year"] = {"year": yr, "months": ms, "tickets": int(same.tickets.sum()), "shows": int(same.shows.sum()),
                                            "note": "실적(사실)이며 예측이 아님 — 공연장 관객은 편성 작품이 좌우해 달력 기반 기간 추정은 검증 실패"}
        c = self.arts_center_row(chongram_name)
        if c is not None and c.perf_users and c.perf_users > 0:
            k24 = int(M[(M.facility == kn) & M.month.str.startswith("2024")].tickets.sum())
            out["coverage_vs_chongram_2024"] = round(k24 / float(c.perf_users), 2) if k24 > 0 else None
            out["kopis_2024_tickets"] = k24
        cov = (V.get("T7_link_and_coverage") or {}).get("coverage_median")
        out["caveat"] = (f"KOPIS는 예매 시스템으로 판매된 공연만 집계합니다(서울 문예회관 중앙값으로 총람 공연 관객의 약 {int(100 * cov) if cov else 59}%). "
                         "무료·대관 행사는 빠질 수 있습니다.")
        t2 = (V.get("T2_period_share_error_pct") or {}).get("arts_centers", {})
        out["not_provided"] = (f"기간별 관객 추정·좋은 달 추천: 검증 실패(기간 배분 오차 {t2.get('N3_own_shrunk', 184)}%, 월 순위 적중 50~65%) — 공연은 작품·편성이 좌우")
        return out

    def arts_center_row(self, name: str):
        f = D / "chongram_arts_center.parquet"
        if not f.exists():
            return None
        A = pd.read_parquet(f)
        h = A[A.name == name]
        return h.iloc[0] if len(h) else None

    def benchmark(self, row) -> dict:
        peers = self.C[(self.C.kind == row.kind) & (self.C.status == "OK")]
        pct = float((peers.daily_avg_2024 < row.daily_avg_2024).mean())
        same_gu = peers[peers.gu == row.gu].sort_values("visitors_2024", ascending=False)
        return {"daily_avg_2024": int(row.daily_avg_2024), "percentile_among_seoul_" + row.kind: round(100 * pct),
                "n_peers": int(len(peers)),
                "same_district_top": same_gu[["name", "visitors_2024"]].head(5).astype({"visitors_2024": int}).to_dict("records")}


if __name__ == "__main__":
    from lgu_insights import LGInsights
    tb = TierB(LGInsights())
    for nm in ["서울역사박물관", "국립현대미술관 서울관", "서울공예박물관", "한성백제박물관", "리움미술관"]:
        o = tb.estimate(nm, "2026-07-01", "2026-08-31", ["TUE", "WED", "THU", "FRI", "SAT", "SUN"], target_ages=["20대"])
        print(json.dumps({k: o.get(k) for k in ("status", "facility", "operating_days", "period_visitors_reference", "band80",
                                                 "share_of_year_pct", "profile_method", "target_reference")}, ensure_ascii=False))


def _load_json(p: Path) -> dict:
    return json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}
