"""채택 기능 ①~⑨ 계산 (국립중앙박물관·예술의전당 공통 목록). 근거: assets/evidence/adopted_evidence.json, 실험 PLAN_C §22~32."""
from __future__ import annotations

import json
import re
from datetime import timedelta
from functools import lru_cache

import numpy as np
import pandas as pd

from whatif import config as C

from .facmodel import KIND, LG_ID, NAME, NMK, SAC, facility

EVID = C.EVIDENCE / "adopted_evidence.json"
ZL = {3: "오전(9~12시)", 4: "점심 무렵(12~15시)", 5: "늦은 오후(15~18시)", 6: "저녁(18~21시)", 7: "밤(21시 이후)"}
DOW = ["월", "화", "수", "목", "금", "토", "일"]
AMBIG = {"강서구", "중구"}
SIDO = {"11": "서울", "26": "부산", "27": "대구", "28": "인천", "29": "광주", "30": "대전", "31": "울산", "36": "세종", "41": "경기",
        "42": "강원", "51": "강원", "43": "충북", "44": "충남", "45": "전북", "52": "전북", "46": "전남", "47": "경북", "48": "경남", "50": "제주"}
EXH = {"미술관", "대형미술관", "기타전시/박물관", "대형전시/박물관", "소형갤러리"}
PERF = {"공연/연극/문화센터", "대형예술센터"}
r10 = lambda x: int(round(float(x), -1))  # noqa: E731


@lru_cache(maxsize=1)
def evidence() -> dict:
    return json.loads(EVID.read_text(encoding="utf-8"))


def _val(feature: str, key: str) -> str | None:
    return (evidence().get("validation", {}).get(feature) or {}).get(NAME[key])


def _norm(t: str) -> str:
    return re.sub(r"[\s<>《》〈〉()\[\]\"'`·:,.\-_~!?]|20\d\d|뮤지컬|연극|예술의전당", "", str(t or ""))


# ---------------------------------------------------------------------- ① 예상 관람객
def expected(key, s, e, open_days) -> dict:
    F = facility(key); p = F.predict(open_days); ly = F.actual(s - pd.DateOffset(years=1), e - pd.DateOffset(years=1))
    wk = p.resample("W-MON", label="left", closed="left").sum()
    lv, basis = F.level(s.year)
    return {"total": r10(p.sum()), "per_day": r10(p.mean()), "operating_days": int(len(p)),
            "weekly": [{"week_start": str(k.date()), "visitors": r10(v)} for k, v in wk.items()],
            "last_year_same_period": r10(ly.mean() * len(p)) if len(ly) else None,
            "scope": "시설 전체 관람객" if key == NMK else "예술의전당 공연장 전체 입장객(전시 건물·인춘아트홀 제외)",
            "level_basis": basis, "validation": _val("expected_visitors", key)}, p


# ---------------------------------------------------------------------- ② 붐비는 날 + 시간대 (LG)
@lru_cache(maxsize=1)
def _lg_dow():
    f = C.DATA / "lgu_dow.parquet"
    return pd.read_parquet(f).assign(FACL_ID=lambda x: x.FACL_ID.astype(str)) if f.exists() else None


@lru_cache(maxsize=1)
def _lg_sevn():
    f = C.DATA / "lgu_sevn.parquet"
    return pd.read_parquet(f).assign(FACL_ID=lambda x: x.FACL_ID.astype(str)) if f.exists() else None


def busy(key, p: pd.Series) -> dict:
    import holidays
    KR = holidays.KR(years=range(2010, 2030)); d = _lg_dow(); fid = LG_ID[key]
    if d is None or not len(p):
        return {"status": "UNAVAILABLE", "reason": "LG U+ 요일 집계 파일 없음"}
    d = d[d.FACL_ID == fid]; days = pd.Series(pd.date_range("2025-01-01", "2025-12-31")); cnt = days.groupby([days.dt.month, days.dt.weekday]).size()
    ix = d.set_index(["month", "dow"]); lg = ix.frth / cnt.reindex(ix.index).to_numpy()
    L1 = pd.Series([lg.get((x.month, 6 if x.date() in KR else x.weekday()), np.nan) for x in p.index], index=p.index).fillna(lg.mean())
    L2 = np.exp(0.5 * np.log(p / p.mean()) + 0.5 * np.log(L1 / L1.mean()))     # E97 L2: 시설 모델 × LG 월·요일 패턴 반반 결합
    k = max(1, int(round(0.1 * len(p))))
    top = L2.nlargest(k)
    out = {"status": "OK", "top_days": [{"date": str(x.date()), "weekday": DOW[x.weekday()], "holiday": x.date() in KR} for x in top.index],
           "method": "시설 모델 예측 × LG U+ 2025 같은 월·요일 방문 패턴(반반 결합), 기간 안 상위 10% 날",
           "validation": _val("busy_days", key), "note": "붐비는 '주' 표시는 국립중앙박물관에서 검증 실패로 제공하지 않음"}
    S = _lg_sevn()
    if S is not None:
        ms = sorted(set(p.index.month)); s = S[(S.FACL_ID == fid) & S.TMZN_CD.isin([3, 4, 5, 6, 7])]
        s2 = s[s.month.isin(ms)]; s = s2 if len(s2) else s
        sh = s.groupby(["dow", "TMZN_CD"]).visits.sum().unstack().fillna(0); sh = sh.div(sh.sum(1), axis=0)
        out["timeslot_by_weekday"] = [{"weekday": DOW[int(dw)], "peak": ZL[int(r.idxmax())],
                                       "shares_pct": {ZL[int(z)]: round(float(v) * 100) for z, v in r.items()}} for dw, r in sh.iterrows()]
        out["timeslot_note"] = ("LG U+ 2025 요일×시간대 방문 비중(기획 월). LG 에는 시설을 지나가는 사람도 포함되어 저녁 비중을 실제 관객보다 낮게 잡으므로 "
                                "'몇 %'보다 '언제 몰리나' 순서로 읽는다. 시간대 구간은 패턴으로 추정한 시각.")
        out["timeslot_validation"] = _val("timeslot", key)
    return out


# ---------------------------------------------------------------------- ③ 기간 비교
def duration(key, s, e, base_total, open_filter) -> list:
    F = facility(key); out = []
    for d in (14, -14):
        e2 = e + timedelta(d)
        if e2 <= s + timedelta(6):
            continue
        days = open_filter(pd.date_range(s, e2))
        t = float(F.predict(days, s.year).sum())
        out.append({"change_days": d, "end_date": str(e2.date()), "total": r10(t), "change_pct": round((t / base_total - 1) * 100, 1),
                    "per_day": r10(t / max(1, len(days)))})
    return [{"validation": _val("duration", key)}] + out if out else []


# ---------------------------------------------------------------------- ④ 참여 인원 + 80% 범위, ⑤ 관람 비율
@lru_cache(maxsize=1)
def _preds():
    d = pd.read_csv(C.DATA / "adopted_program_preds.csv"); d["start"], d["end"] = pd.to_datetime(d.start), pd.to_datetime(d.end)
    d["k"] = d.title.map(_norm); return d


@lru_cache(maxsize=1)
def _sac_caps():
    s = facility(SAC).model.s
    return s.groupby("space").total.quantile(0.99)


def participants(key, title, venue, s, e, n_sessions, fac_total) -> tuple[dict, dict]:
    P = _preds(); grp = NAME[key]
    q = P[(P.facility_group == grp) & (P.k == _norm(title)) & ((P.start - s).abs() <= pd.Timedelta(days=7))] if title else P.iloc[0:0]
    if venue:
        q2 = q[q.venue.astype(str).str.replace(" ", "").str.contains(re.sub(r"\s", "", venue))]
        q = q2 if len(q2) else q
    if not len(q):
        return ({"status": "NOT_AVAILABLE",
                 "reason": "검증된 프로그램 모델(E60, 2025 학습) 예측이 등록된 프로그램이 아닙니다. 새 기획안은 모델 재학습 환경(TabPFN)에서 계산해야 합니다.",
                 "validation": _val("program_participants", key)}, {"status": "NOT_AVAILABLE"})
    r = q.iloc[0]; n = float(n_sessions or r.n_sessions)
    pt, lo, hi = r.pred_unit * n, r.lo * n, r.hi * n
    ev = "참고" if key == NMK else "검증"
    part = {"status": "OK", "point": r10(pt), "range80": [r10(lo), r10(hi)], "unit": "전시 운영일" if key == NMK else "공연 회차",
            "n_units": int(n), "per_unit": r10(r.pred_unit), "model": "E60 (2025 학습, 공간·일정·속성·이력, TabPFN·앙상블)",
            "evidence_level": ev, "validation": _val("program_participants", key)}
    if key == NMK:
        ratio = {"status": "OK", "kind": "시설 방문객 대비 관람 비율", "pct": round(float(pt / fac_total * 100), 2) if fac_total else None,
                 "evidence_level": "참고", "validation": _val("attendance_ratio", key)}
    else:
        cap = float(_sac_caps().get(r.venue, np.nan))
        ratio = {"status": "OK" if np.isfinite(cap) else "NOT_AVAILABLE", "kind": "좌석 점유율(공간 수용 대용치 = 역대 99백분위 회차 관객)",
                 "pct": round(float(r.pred_unit / cap * 100), 1) if np.isfinite(cap) else None, "venue": r.venue,
                 "evidence_level": "검증(④ 오차를 따름)", "validation": _val("attendance_ratio", key)}
    return part, ratio


# ---------------------------------------------------------------------- ⑥ 목표 달성 3단계
def goal_level(key, total, goal, last_year) -> dict:
    pool = np.array(evidence().get("goal_pools_log_resid_28d", {}).get(NAME[key], []), float)
    g, basis = (goal, "입력한 목표") if goal else (last_year, "작년 같은 기간 실적(목표 미입력 시 기준)")
    if not g or not len(pool):
        return {"status": "NOT_AVAILABLE"}
    p = float((pool >= np.log(g / total)).mean())
    return {"status": "OK", "goal": r10(g), "goal_basis": basis, "level": "높음" if p >= 0.7 else ("낮음" if p < 0.3 else "반반"),
            "note": "확률(%)은 시간 순서 검증에서 보정이 맞지 않아 3단계로만 표시", "validation": _val("goal_level", key)}


# ---------------------------------------------------------------------- ⑦ 운영 중 갱신
def _runtime_actuals(key):
    f = C.RUNTIME / "actuals.csv"
    if not f.exists():
        return None
    try:
        a = pd.read_csv(f); a["date"] = pd.to_datetime(a.date)
        a = a[a.facility.astype(str).str.contains("국립중앙박물관|NMK" if key == NMK else "예술의전당|SAC")]
        return a.groupby("date").visitors.sum() if len(a) else None
    except Exception:  # noqa: BLE001
        return None


def in_season(key, s, e, p: pd.Series) -> dict:
    base = {"method": "개막 14일 실측 반영: 실측 + 남은 기간 예측 × (실측/예측)^0.5", "validation": _val("in_season_update", key)}
    if (e - s).days + 1 < 21:
        return {"status": "NOT_APPLICABLE", "reason": "기간이 3주 미만", **base}
    act = _runtime_actuals(key); src = "운영 중 실측(runtime/actuals.csv)"
    if act is None and e < pd.Timestamp.today().normalize():
        act = facility(key).actual(s, e); src = "과거 기간 실측 재생(시연용)"
    if act is None:
        return {"status": "WAITING_ACTUALS", "reason": "개막 후 일별 실측을 runtime/actuals.csv(facility,date,visitors)로 넣으면 갱신", **base}
    a14 = act[(act.index >= s) & (act.index <= s + timedelta(13))]; p14 = p[(p.index >= s) & (p.index <= s + timedelta(13))]
    if len(a14) < 7 or p14.sum() <= 0:
        return {"status": "WAITING_ACTUALS", "reason": "개막 후 실측 7일 미만", **base}
    rest = p[p.index > s + timedelta(13)].sum(); upd = float(a14.sum() + rest * (a14.sum() / p14.sum()) ** 0.5)
    out = {"status": "OK", "source": src, "prior_total": r10(p.sum()), "updated_total": r10(upd), "observed_14d": r10(a14.sum()), **base}
    full = act[(act.index >= s) & (act.index <= e)]
    if src.startswith("과거") and len(full) >= 0.9 * len(p):
        out["actual_total"] = r10(full.sum())
    return out


# ---------------------------------------------------------------------- ⑧ 홍보 우선 지역, ⑨ 지역별 분포 (LG)
class Region:
    def __init__(self):
        from scipy.optimize import minimize
        self.minimize = minimize
        L = pd.read_parquet(C.DATA / "lgu_monthly.parquet"); L["FACL_ID"] = L.FACL_ID.astype(str)
        self.fac = L.groupby("FACL_ID")[["FACL_NM", "FACL_MCLS_NM"]].first()
        y = L.groupby("FACL_ID")[["thrd_known", "thrd_outside"]].sum(); self.outside = y.thrd_outside / y.thrd_known
        self.Cc = pd.read_parquet(C.DATA / "lgu_catchment.parquet"); self.Cc["FACL_ID"] = self.Cc.FACL_ID.astype(str)
        S = pd.read_parquet(C.DATA / "seoul_survey_culture.parquet")
        S["exh"] = S.exhibition_visits + S.museum_visits; S["perf"] = S.popular_show_visits + S.theatre_visits + S.music_dance_visits
        geo = json.loads((C.DATA / "adopted_geo.json").read_text(encoding="utf-8"))
        self.cen = {k: tuple(v) for k, v in geo["gu_centroids"].items()}
        self.xy = {k: tuple(v) for k, v in json.loads((C.DATA / "lgu_facility_xy.json").read_text(encoding="utf-8"))["facility_xy"].items()}
        self.GU = sorted(g for g in self.cen if g not in AMBIG)
        self.Pot = {k: S.groupby("district").apply(lambda x, k=k: (x[k] * x.weight).sum()).reindex(self.GU) for k in ("exh", "perf")}
        cs = self.Cc[self.Cc.RESD_CCW_CD.astype(str).str.startswith("11")]
        self.cnt = cs.groupby(["FACL_ID", "RESD_CCW_NM"]).VIST_POPL_CNT.sum().unstack().reindex(columns=self.GU).fillna(0)
        self.w = {k: self._fit(k) for k in ("exh", "perf")}
        f = C.DATA / "lgu_catchment_monthly.parquet"
        self.cm = None
        if f.exists():
            cm = pd.read_parquet(f, filters=[("FACL_ID", "in", list(LG_ID.values()))]); cm["FACL_ID"] = cm.FACL_ID.astype(str)
            self.cm = cm[cm.RESD_CCW_CD != -1]

    @staticmethod
    def km(a, b):
        la1, lo1, la2, lo2 = map(np.radians, (a[0], a[1], b[0], b[1]))
        h = np.sin((la2 - la1) / 2) ** 2 + np.cos(la1) * np.cos(la2) * np.sin((lo2 - lo1) / 2) ** 2
        return float(6371 * 2 * np.arcsin(np.sqrt(h)))

    @staticmethod
    def softmax_rows(X, w):
        z = X @ w; z = z - z.max(axis=1, keepdims=True); e = np.exp(z); return e / e.sum(axis=1, keepdims=True)

    def _home(self, fid):
        return int(np.argmin([self.km(self.xy[fid], self.cen[g]) for g in self.GU]))

    def _X(self, fid, kind):
        d = [self.km(self.xy[fid], self.cen[g]) for g in self.GU]
        return np.c_[np.log(self.Pot[kind].to_numpy()), np.log1p(d), [float(v < 2.5) for v in d]]

    def _fit(self, kind):
        types = PERF if kind == "perf" else EXH
        fids = [f for f in self.cnt.index if f in self.xy and f in self.fac.index and self.fac.loc[f, "FACL_MCLS_NM"] in types and self.cnt.loc[f].sum() >= 3000]
        Xs, Ys = [], []
        for f in fids:
            k = np.arange(len(self.GU)) != self._home(f); Xs.append(self._X(f, kind)[k]); Ys.append(self.cnt.loc[f].to_numpy()[k])
        nll = lambda w: -sum(float((Y * np.log(self.softmax_rows(X[None], w)[0] + 1e-12)).sum()) for X, Y in zip(Xs, Ys)) / 1e4  # noqa: E731
        return self.minimize(nll, np.zeros(3), method="L-BFGS-B").x

    def promotion(self, key, months) -> dict:
        fid = LG_ID[key]; kind = "perf" if key == SAC else "exh"; h = self._home(fid); k = np.arange(len(self.GU)) != h
        G = [g for i, g in enumerate(self.GU) if k[i]]; exp = self.softmax_rows(self._X(fid, kind)[k][None], self.w[kind])[0]
        def idx(df):
            x = df[df.RESD_CCW_CD.astype(str).str.startswith("11")].groupby("RESD_CCW_NM").VIST_POPL_CNT.sum().reindex(G).fillna(0).to_numpy()
            return (x / x.sum()) / exp if x.sum() else None
        src = "연간"; ii = idx(self.Cc[self.Cc.FACL_ID == fid])
        if self.cm is not None:
            mi = idx(self.cm[(self.cm.FACL_ID == fid) & self.cm.month.isin(months)])
            if mi is not None:
                ii, src = mi, f"기획 월({', '.join(map(str, months))}월) 2025"
        pot = self.Pot[kind].to_numpy()[k]
        T = pd.DataFrame({"district": G, "penetration_index": ii, "expected_pct": exp * 100, "potential_index": pot / pot.mean()})
        gap = T[(T.expected_pct >= 2) & (T.penetration_index < 0.7)].sort_values("penetration_index")
        return {"status": "OK", "basis": src, "home_district_excluded": self.GU[h], "ambiguous_excluded": sorted(AMBIG),
                "priority_districts": [{"district": r.district, "penetration_index": round(float(r.penetration_index), 2),
                                        "expected_pct": round(float(r.expected_pct), 1), "potential_index": round(float(r.potential_index), 2)} for r in gap.head(5).itertuples()],
                "method": "구별 기대 유입(거리·잠재 관람 인구 모형) 대비 LG 실제 유입 비율 < 0.7, 기대 비중 2% 이상. 소재 구·동명 구 제외",
                "validation": _val("promotion_districts", key), "limit": "홍보 효과(홍보하면 늘어나는지)는 검증하지 않음"}

    def distribution(self, key) -> dict:
        fid = LG_ID[key]; c = self.Cc[self.Cc.FACL_ID == fid]; tot = c.VIST_POPL_CNT.sum()
        sh = c.groupby(["RESD_CCW_CD", "RESD_CCW_NM"]).VIST_POPL_CNT.sum() / tot
        unknown = float(sh[sh.index.get_level_values(0) == -1].sum()); known = sh[sh.index.get_level_values(0) != -1]
        seoul = float(known[known.index.get_level_values(0).astype(str).str.startswith("11")].sum())
        lab = lambda code, name: name if str(code).startswith("11") else f"{SIDO.get(str(code)[:2], '')} {name}".strip()  # noqa: E731
        top = known.drop(index=[i for i in known.index if i[1] in AMBIG], errors="ignore").sort_values(ascending=False).head(8)
        return {"status": "OK", "seoul_pct": round(seoul * 100, 1), "outside_seoul_pct": round((1 - seoul - unknown) * 100, 1),
                "unknown_pct": round(unknown * 100, 1), "top_regions": [{"region": lab(cd, nm), "pct": round(float(v) * 100, 1)} for (cd, nm), v in top.items()],
                "basis": "LG U+ 2025 연간 방문자 거주지", "evidence_level": "검증" if key == NMK else "LG 기준 값(비교할 실제 자료 없음)",
                "validation": _val("region_distribution", key)}


@lru_cache(maxsize=1)
def region() -> Region | None:
    need = ["lgu_monthly.parquet", "lgu_catchment.parquet", "lgu_facility_xy.json", "adopted_geo.json", "seoul_survey_culture.parquet"]
    return Region() if all((C.DATA / f).exists() for f in need) else None


EXCLUDED = [{"feature": "붐비는 주", "reason": "2025 자료만 학습하면 국립중앙박물관에서 실패(E95·E97)"},
            {"feature": "시작 시기·요일 비교", "reason": "국립중앙박물관 실패(E95)"},
            {"feature": "목표 달성 확률(%)", "reason": "시간 순서 검증에서 보정 실패 → 3단계로 대체(E74)"},
            {"feature": "LG 로 관람객 수 예측·프로그램 효과", "reason": "개선 없음(E49·E52·E59)"},
            {"feature": "관람객 나이 구성 수치", "reason": "LG 가 20대를 15~19%p 과소(E67·E81)"},
            {"feature": "가상인터뷰 흥행·참여 판별", "reason": "모든 방식 AUC≈0.5(E61~E98)"}]
