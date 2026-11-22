"""LG U+ Culture+ insights for the simulator / decision support (validated in exp_lgu_signal.py, exp_lgu_features.py).

What LG data is used for (and not):
  USED   catchment / promotion areas (THRD; split-half stability 0.994 vs 0.245 between facilities)
  USED   'captured vs potential' promotion gaps vs same-type facilities (Placer.ai-style, reference)
  USED   signal-quality label: share of visitors from outside Seoul predicts whether LG tracks real visitors
         (Spearman 0.68 over only 9 facilities with official counts -> provisional)
  USED   audience age/sex by month x weekpart (reference; levels differ from visitor surveys)
  USED   relative month / weekday pattern for facilities WITHOUT official data, only when quality is HIGH
  NOT    absolute visitor counts (official/LG ratio varies 0.016-6.3 across facilities)
  NOT    program effects (openings do not change LG composition/dwell/catchment: p >= 0.35;
         effect transfer from LG-similar facilities worse than pooled average: MAE 31 vs 22 %p)
  NOT    foreigners target (FITH vs official foreign admissions r = 0.07), household-segment targets (fail face validity)
"""
from __future__ import annotations

import re
from pathlib import Path
from whatif import config as C  # noqa: E402  (all paths live in whatif/config.py)

import numpy as np
import pandas as pd

HERE = Path(__file__).resolve().parent
D = C.DATA
QUALITY_OUTSIDE = 0.42       # PROVISIONAL: separates the 2 facilities where LG tracked official monthly visitors (r>=0.8,
                             # outside share 0.45/0.58) from the 7 where it did not (<=0.38). Only 9 validation facilities.
AGES = ["20대 미만", "20대", "30대", "40대", "50대", "60대 이상"]


class LGInsights:
    def __init__(self):
        self.L = pd.read_parquet(D / "lgu_monthly.parquet")
        self.cat = pd.read_parquet(D / "lgu_catchment.parquet")
        self.dow = pd.read_parquet(D / "lgu_dow.parquet")
        self.fac = self.L.groupby("FACL_ID")[["FACL_NM", "FACL_MCLS_NM"]].first()
        y = self.L.groupby("FACL_ID")[["frth", "thrd_known", "thrd_outside"]].sum()
        self.outside = y.thrd_outside / y.thrd_known
        # district shares per facility (year, both weekparts)
        c = self.cat.groupby(["FACL_ID", "RESD_CCW_CD", "RESD_CCW_NM"]).VIST_POPL_CNT.sum().reset_index()
        c["share"] = c.VIST_POPL_CNT / c.groupby("FACL_ID").VIST_POPL_CNT.transform("sum")
        self.share = c
        self._profile = None

    # ------------------------------------------------------------------ lookup
    def find(self, name: str, k: int = 5) -> list[dict]:
        q = re.sub(r"\s", "", name)
        hit = self.fac[self.fac.FACL_NM.str.replace(" ", "").str.contains(re.escape(q))]
        return [{"lg_id": i, "name": r.FACL_NM, "type": r.FACL_MCLS_NM} for i, r in hit.head(k).iterrows()]

    # ------------------------------------------------------------------ building blocks
    def quality(self, fid: str) -> dict:
        o = float(self.outside.get(fid, np.nan))
        lvl = "HIGH" if o >= QUALITY_OUTSIDE else "LOW"
        return {"level": lvl, "outside_seoul_share_pct": round(100 * o, 1),
                "rule": f"서울 외 거주 방문자 비중 {100 * QUALITY_OUTSIDE:.0f}% 이상이면 LG 월·요일 패턴이 실제 관람객과 잘 맞음"
                        "(잠정 기준: 공식 관람 데이터가 있는 9개 시설로만 검증, 지표-추적 순위상관 0.68)",
                "meaning": "HIGH: 월·요일 상대 패턴 참고 가능 / LOW: 시설 주변 거주·직장인 비중이 커서 패턴도 참고 수준"}

    def catchment(self, fid: str, top: int = 8) -> dict:
        s = self.share[self.share.FACL_ID == fid].sort_values("share", ascending=False)
        seoul = s[s.RESD_CCW_CD.astype(str).str.startswith("11")].share.sum()
        amb = s[s.RESD_CCW_CD == -1].share.sum()
        return {"top_districts": [{"district": r.RESD_CCW_NM, "code": int(r.RESD_CCW_CD), "share_pct": round(100 * r.share, 1)}
                                  for r in s.head(top).itertuples()],
                "seoul_share_pct": round(100 * seoul, 1), "outside_seoul_share_pct": round(100 * (1 - seoul - amb), 1),
                "same_name_district_unknown_city_pct": round(100 * amb, 1),
                "top3_concentration_pct": round(100 * s.head(3).share.sum(), 1),
                "weekend_leisure_origins": self._weekend_origins(fid),
                "stability": "월 홀짝 분할 상관 0.994(시설 고유 특성으로 안정적)"}

    def _weekend_origins(self, fid: str, top: int = 5, min_share: float = 0.005) -> list[dict]:
        """Districts whose share is higher on weekends than weekdays = leisure-trip origins (not commuters)."""
        c = self.cat[self.cat.FACL_ID == fid]
        w = c.pivot_table(index="RESD_CCW_NM", columns="wp", values="VIST_POPL_CNT", aggfunc="sum").fillna(0)
        if not {"주말", "주중"} <= set(w.columns):
            return []
        w = w / w.sum()
        w = w[w["주말"] >= min_share]
        w["lift"] = w["주말"] / w["주중"].replace(0, np.nan)
        w = w.sort_values("lift", ascending=False).head(top)
        return [{"district": k, "weekend_pct": round(100 * r["주말"], 1), "weekday_pct": round(100 * r["주중"], 1),
                 "weekend_lift": round(float(r.lift), 2)} for k, r in w.iterrows()]

    def promo_gaps(self, fid: str, top: int = 5, min_peer_share: float = 0.01) -> dict:
        """Captured vs potential: districts that send many visitors to same-type facilities but few to this one."""
        typ = self.fac.loc[fid, "FACL_MCLS_NM"]
        peers = self.fac[(self.fac.FACL_MCLS_NM == typ)].index.difference([fid])
        p = self.share[self.share.FACL_ID.isin(peers)].groupby(["RESD_CCW_CD", "RESD_CCW_NM"]).share.sum() / len(peers)
        me = self.share[self.share.FACL_ID == fid].set_index(["RESD_CCW_CD", "RESD_CCW_NM"]).share
        g = pd.DataFrame({"peer": p, "me": me}).fillna(0)
        g = g[g.peer >= min_peer_share]
        g["index"] = g.me / g.peer
        under = g.sort_values("index").head(top)
        strong = g[g.me >= 0.01].sort_values("index", ascending=False).head(3)
        f = lambda d: [{"district": k[1], "this_pct": round(100 * r.me, 1), "same_type_avg_pct": round(100 * r.peer, 1),
                        "index": round(float(r["index"]), 2)} for k, r in d.iterrows()]
        return {"facility_type": typ, "n_same_type": int(len(peers)),
                "under_reached": f(under), "strong_areas": f(strong),
                "note": "같은 유형 시설 평균 대비 유입 비율(index<1: 덜 오는 지역, >1: 강세 지역). 거리 차이는 보정하지 않았으므로 "
                        "먼 지역이 낮게 나오는 것은 자연스러움 — 가까운데 낮은 지역을 우선 검토. 홍보 효과 자체는 검증되지 않음"}

    def audience(self, fid: str, months=None, ages=None) -> dict:
        """Age shares by weekpart and the weekpart where the target is relatively larger (reference)."""
        g = self.L[self.L.FACL_ID == fid]
        if months is not None:
            g = g[g.month.isin(list(months))]
        allage = g.groupby("wp").apply(lambda h: {a: round(100 * float(np.average(h[f"age_{a}"], weights=h.frth)), 1) for a in AGES})
        if not ages:
            return {"target": None, "age_mix_pct_by_weekpart": allage.to_dict()}
        cols = [f"age_{a}" for a in ages]
        w = g.groupby("wp").apply(lambda h: np.average(h[cols].sum(1), weights=h.frth))
        out = {"target": "·".join(ages), "share_pct_by_weekpart": {k: round(100 * float(v), 1) for k, v in w.items()},
               "age_mix_pct_by_weekpart": allage.to_dict(),
               "note": "LG 성·연령 구성(성·연령 미상 포함 분모). 수준은 관람객 조사와 다르므로 비교·방향 참고용"}
        if {"주말", "주중"} <= set(w.index):
            r = w["주말"] / w["주중"]
            out["weekend_vs_weekday_ratio"] = round(float(r), 2)
            out["suggestion"] = ("목표층 비중이 주말에 더 높습니다" if r > 1.05 else
                                 "목표층 비중이 주중에 더 높습니다" if r < 0.95 else "목표층 비중은 주중·주말 비슷합니다")
        return out

    def pattern(self, fid: str) -> dict:
        """Relative month / weekday index (1.0 = average) — shown as reliable only for HIGH quality."""
        m = self.L[self.L.FACL_ID == fid].groupby("month").frth.sum()
        d = self.dow[self.dow.FACL_ID == fid].groupby("dow").frth.sum()
        days = pd.Series(pd.date_range("2025-01-01", "2025-12-31").weekday).value_counts().sort_index()
        d = d / days.reindex(d.index)
        mdays = pd.Series(pd.date_range("2025-01-01", "2025-12-31").month).value_counts().sort_index()
        m = m / mdays.reindex(m.index)
        q = self.quality(fid)
        return {"month_index": {int(k): round(float(v / m.mean()), 2) for k, v in m.items()},
                "weekday_index": {["월", "화", "수", "목", "금", "토", "일"][int(k)]: round(float(v / d.mean()), 2) for k, v in d.items()},
                "best_months": [int(k) for k in m.sort_values(ascending=False).index[:3]],
                "reliability": q["level"],
                "validation": "HIGH 시설(국립중앙박물관·서대문형무소역사관)은 공식 관람객과 월 상관 0.80~0.92, 주말/평일 비 1.70 vs 실제 1.69"}

    def profile(self) -> pd.DataFrame:
        if self._profile is None:
            L = self.L
            y = L.groupby(["FACL_ID", "wp"]).frth.sum().unstack()
            p = pd.DataFrame({"weekend_ratio": (y["주말"] / 104) / (y["주중"] / 261), "outside": self.outside})
            p = p.join(L.groupby("FACL_ID")[[f"age_{a}" for a in AGES]].mean())
            self._profile = (p - p.mean()) / p.std()
        return self._profile

    def peers(self, fid: str, k: int = 5, same_type: bool = False) -> list[dict]:
        """Facilities with a similar visitor profile (for evidence/benchmarking only — not for effect transfer)."""
        P = self.profile().dropna()
        if same_type:
            P = P[self.fac.loc[P.index, "FACL_MCLS_NM"] == self.fac.loc[fid, "FACL_MCLS_NM"]]
        d = ((P.drop(index=fid, errors="ignore") - P.loc[fid]) ** 2).sum(1).nsmallest(k)
        return [{"lg_id": i, "name": self.fac.loc[i, "FACL_NM"], "type": self.fac.loc[i, "FACL_MCLS_NM"],
                 "distance": round(float(v), 2)} for i, v in d.items()]

    # ------------------------------------------------------------------ outputs used by engine / API
    def lg_id(self, culture_plus_id: str) -> str:
        return str(culture_plus_id).lstrip("0")

    def for_plan(self, fid: str, months, ages) -> dict:
        return {"lg_id": fid, "name": self.fac.loc[fid, "FACL_NM"], "signal_quality": self.quality(fid),
                "catchment": self.catchment(fid), "promotion_gaps": self.promo_gaps(fid),
                "audience": self.audience(fid, months, ages), "peers": self.peers(fid, 5, same_type=True),
                "source": "LG U+ Culture+ 2025 (FST·THRD·FRTH), 집계값만 사용"}

    def diagnose(self, name_or_id: str, months=None, ages=None) -> dict:
        """Tier B for facilities WITHOUT official attendance: environment diagnosis, no visitor counts or effects."""
        fid = name_or_id if name_or_id in self.fac.index else (self.find(name_or_id) or [{}])[0].get("lg_id")
        if fid is None:
            return {"status": "NOT_FOUND", "reason": "LG U+ Culture+ 문화시설 목록에서 찾지 못했습니다."}
        out = {"status": "DIAGNOSIS_ONLY", **self.for_plan(fid, months, ages), "pattern": self.pattern(fid),
               "not_provided": {"visitor_counts": "LG 신호와 실제 관람객의 비율이 시설마다 0.016~6.3배로 달라 절대 인원 추정 불가",
                                "program_effect": "공식 관람 데이터가 없는 시설로의 효과 이전 검증 실패(LOFO 방향 일치 45%)"}}
        return out


if __name__ == "__main__":
    import json

    g = LGInsights()
    n_high = int((g.outside >= QUALITY_OUTSIDE).sum())
    print(f"culture facilities: {len(g.fac)}, LG quality HIGH: {n_high}")
    print(g.find("서울역사박물관"), g.find("국립현대미술관"))
    d = g.diagnose("서울역사박물관", months=[7, 8], ages=["20대", "30대"])
    print(json.dumps(d, ensure_ascii=False, indent=1)[:3500])
    hi = g.fac.loc[g.outside[g.outside >= QUALITY_OUTSIDE].index]
    (C.REPORTS / "lgu_quality_high.json").write_text(json.dumps(
        {"n_culture_facilities": len(g.fac), "n_high": n_high,
         "by_type": hi.FACL_MCLS_NM.value_counts().to_dict(),
         "examples": hi.FACL_NM.head(40).tolist()}, ensure_ascii=False, indent=2), encoding="utf-8")
