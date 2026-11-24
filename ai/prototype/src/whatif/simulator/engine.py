"""What-if U+ simulator engine (prototype v2).

"If this program runs at this facility in this period, how many visitors with vs without it?"

  - Target: official daily visitors (SeMA branches, National Museum of Korea).
  - Model: LightGBM on calendar + holidays + weather(climatology for future) + program life-cycle features,
    validated in run_models.py (opening test corr 0.77 / direction 91%; SeMA weekly WAPE 20.3%).
  - Without program = model with the facility's known schedule; with program = schedule + new program.
  - Audience (20s) = visitors x LG U+ Culture+ 20s share of the same facility/month/weekpart (2025).

    python -X utf8 engine.py      # trains (cached) and runs demo plans
"""
from __future__ import annotations

import json
import pickle
import sys
import warnings
from datetime import date, timedelta
from pathlib import Path
from whatif import config as C  # noqa: E402  (all paths live in whatif/config.py)

HERE = Path(__file__).resolve().parent
# bundled libraries are put on sys.path by whatif.config.setup()
import holidays  # noqa: E402
import lightgbm as lgb  # noqa: E402
import numpy as np  # noqa: E402
import pandas as pd  # noqa: E402

warnings.filterwarnings("ignore")
DATA, RES, MOD = C.DATA, C.EVIDENCE, C.MODELS
MOD.mkdir(exist_ok=True)
ROOT = HERE.parent
CAL = ["dow", "month", "doy_sin", "doy_cos", "holiday", "bridge", "vacation", "tmax", "precip", "snow"]
CALX = ["hol_block", "pre_off", "major_hol", "major_near", "culture_day"]
PROG = ["n_active", "fresh_days", "n_open_14", "n_open_42", "n_close_14", "any_active"]
PROG_ACTIVE = PROG  # program features actually fed to the model (selected in exp_uplift.py)
# Effect model (selected in exp_uplift.py): life-cycle features with monotone constraints.
EFF = ["fresh_days", "n_open_14", "n_open_42", "n_close_14"]
EFF_MONO = {"fresh_days": -1, "n_open_14": 1, "n_open_42": 1, "n_close_14": 1}  # adding a program never lowers visitors
LGB = dict(n_estimators=600, learning_rate=0.03, num_leaves=15, min_child_samples=20, subsample=0.8,
           subsample_freq=1, colsample_bytree=0.8, reg_lambda=1.0, verbose=-1, random_state=7)
COVID = (pd.Timestamp("2020-02-23"), pd.Timestamp("2022-04-30"))
SCHEDULE_KNOWN_FROM = {"NMK_국립중앙박물관": pd.Timestamp("2022-10-01")}
# official facility -> (display name, LG U+ Culture+ FACL_ID)
FACILITIES = {
    "SeMA_서소문본관": ("서울시립미술관 서소문본관", "7287479"),
    "SeMA_북서울미술관": ("서울시립 북서울미술관", "16644156"),
    "SeMA_남서울미술관": ("서울시립 남서울미술관", "7287478"),
    "SeMA_미술아카이브": ("서울시립 미술아카이브", "1985007"),
    "SeMA_백남준기념관": ("백남준기념관(백남준을 기억하는 집)", "18919700"),
    "SeMA_사진미술관": ("서울시립 사진미술관", "99999994"),
    "NMK_국립중앙박물관": ("국립중앙박물관", "7232906"),
}
KR = holidays.KR(years=range(2015, 2029))
AGES = ["20대 미만", "20대", "30대", "40대", "50대", "60대 이상"]


def calendar_frame(dates) -> pd.DataFrame:
    d = pd.DataFrame({"date": pd.to_datetime(list(dates))})
    py = d.date.dt.date
    d["dow"], d["month"] = d.date.dt.weekday, d.date.dt.month
    doy = d.date.dt.dayofyear
    d["doy_sin"], d["doy_cos"] = np.sin(2 * np.pi * doy / 365.25), np.cos(2 * np.pi * doy / 365.25)
    d["holiday"] = py.map(lambda x: int(x in KR))
    d["bridge"] = py.map(lambda x: int(x not in KR and x.weekday() < 5 and
                                       ((x - timedelta(1)) in KR or (x - timedelta(1)).weekday() >= 5) and
                                       ((x + timedelta(1)) in KR or (x + timedelta(1)).weekday() >= 5)))
    d["vacation"] = py.map(lambda x: int(x.month in (1, 2) or (x.month, x.day) >= (12, 22)
                                         or (7, 21) <= (x.month, x.day) <= (8, 20)))
    d[CALX] = calx(d.date).to_numpy()
    return d


def calx(dates) -> pd.DataFrame:
    """v3 calendar features (exp_v3_accuracy.py): day-off block length, pre-holiday, Seollal/Chuseok, culture day."""
    d = pd.to_datetime(pd.Series(list(dates)))
    days = pd.date_range(d.min() - timedelta(15), d.max() + timedelta(15))
    off = pd.Series([(x.weekday() >= 5) or (x.date() in KR) for x in days], index=days)
    blk = (off != off.shift()).cumsum()
    blen = off.groupby(blk).transform("size").where(off, 0)
    pre = (~off) & off.shift(-1, fill_value=False)
    name = pd.Series([KR.get(x.date(), "") or "" for x in days], index=days)
    major = name.str.contains("설날|추석|Seollal|Chuseok|Lunar New Year|Harvest")
    major_near = major.rolling(5, center=True, min_periods=1).max().astype(bool)
    last_wed = pd.Series([(x.weekday() == 2) and ((x + timedelta(7)).month != x.month) for x in days], index=days)
    return pd.DataFrame({"hol_block": blen.reindex(d).to_numpy(), "pre_off": pre.reindex(d).astype(int).to_numpy(),
                         "major_hol": major.reindex(d).astype(int).to_numpy(),
                         "major_near": major_near.reindex(d).astype(int).to_numpy(),
                         "culture_day": last_wed.reindex(d).astype(int).to_numpy()})


def fit_base(X: pd.DataFrame, y) -> dict:
    """v3 baseline = mean of LightGBM(Poisson) and HistGradientBoosting(log) — selected in exp_v3_accuracy.py /
    exp_v3_nmk_years.py (SeMA weekly WAPE 20.3 -> 19.0, NMK 5-year forward 19.3 -> 18.9, holiday bias 0.85 -> 0.95)."""
    from sklearn.ensemble import HistGradientBoostingRegressor
    kw = dict(LGB, objective="poisson")
    cat = ["fac"] if "fac" in X else "auto"
    m = lgb.LGBMRegressor(**kw).fit(X, y, categorical_feature=cat)
    Xh = X.assign(fac=X.fac.cat.codes) if "fac" in X else X
    h = HistGradientBoostingRegressor(max_iter=400, learning_rate=0.05, max_leaf_nodes=15, random_state=7,
                                      categorical_features=["fac"] if "fac" in X else None).fit(Xh, np.log1p(y))
    return {"lgb": m, "hgb": h, "cols": list(X.columns)}


def clip_spikes(g: pd.DataFrame, k: float = 2.5) -> pd.Series:
    """Winsorise one-off spikes (e.g. 2025-11-14/15 art-book fair at 북서울, 7-9x normal) at k x the 28-day centred
    median of the same weekpart, so single-year seasonality features do not replay them every year.
    Accuracy-neutral in exp_v3_oneyear.py (NMK 1-year->next-year 20.1 vs 20.3, SeMA LOMO 19.0 vs 19.0)."""
    out = g.visitors.astype(float).copy()
    for fac, h in g.groupby("facility"):
        h = h.sort_values("date")
        wk = (h.dow >= 5) | (h.holiday == 1)
        for flag in (True, False):
            s = h[wk == flag].set_index("date").visitors
            med = s.rolling("28D", center=True, min_periods=3).median()
            out.loc[h.index[wk == flag]] = np.minimum(s.values, k * med.values)
    return out


def predict_base(b: dict, X: pd.DataFrame) -> np.ndarray:
    X = X[b["cols"]]
    Xh = X.assign(fac=X.fac.cat.codes) if "fac" in X else X
    return 0.5 * b["lgb"].predict(X) + 0.5 * np.expm1(b["hgb"].predict(Xh))


def program_features(frame: pd.DataFrame, p: pd.DataFrame) -> pd.DataFrame:
    out = np.zeros((len(frame), len(PROG)))
    for fac, idx in frame.groupby("facility").groups.items():
        pr = p[p.facility == fac]
        d = frame.loc[idx, "date"].to_numpy()[:, None]
        if pr.empty:
            continue
        s, e = pr.start.to_numpy()[None, :], pr.end.to_numpy()[None, :]
        act = (d >= s) & (d <= e)
        if "days_mask" in pr:  # programs that only run on some weekdays
            dows = pd.DatetimeIndex(frame.loc[idx, "date"]).weekday.to_numpy()[:, None]
            mask = np.array([[(m >> int(w)) & 1 for m in pr.days_mask.fillna(127).astype(int)] for w in dows[:, 0]])
            act &= mask.astype(bool)
        since = (d - s) / np.timedelta64(1, "D")
        until = (e - d) / np.timedelta64(1, "D")
        fresh = np.where(act, since, np.inf).min(axis=1)
        out[idx] = np.c_[act.sum(1), np.minimum(fresh, 180), ((since >= 0) & (since < 14)).sum(1),
                         ((since >= 0) & (since < 42)).sum(1), (act & (until < 14)).sum(1), act.any(1)]
    return pd.DataFrame(out, columns=PROG, index=frame.index)


class Engine:
    def __init__(self):
        self.progs = pd.read_parquet(DATA / "programs.parquet")
        self.progs["start"], self.progs["end"] = pd.to_datetime(self.progs.start), pd.to_datetime(self.progs.end)
        fd = pd.read_parquet(DATA / "facility_daily.parquet")
        fd["date"] = pd.to_datetime(fd.date)
        self.fd = fd
        cal = pd.read_parquet(DATA / "calendar.parquet")
        cal["date"] = pd.to_datetime(cal.date)
        self.cal = cal
        clim = cal.dropna(subset=["tmax"]).assign(doy=lambda x: x.date.dt.dayofyear)
        self.climate = clim.groupby("doy")[["tmax", "precip", "snow"]].mean()
        # weekly closed days: weekday with >= 80% zero-visitor days
        z = fd[fd.date.dt.year == 2025].assign(dow=lambda x: x.date.dt.weekday, zero=lambda x: x.visitors == 0)
        self.closed_dow = {f: set(g.groupby("dow").zero.mean().loc[lambda s: s >= 0.8].index)
                           for f, g in z.groupby("facility")}
        self.metrics = json.loads((RES / "metrics.json").read_text(encoding="utf-8"))
        self.models = self._train()
        # safety rails from the opening test: cap at the 90th pct of observed opening effects,
        # confidence by number of validated openings at the facility
        ot = pd.read_csv(RES / "opening_test.csv").drop_duplicates(["facility", "actual_pct"])
        self.uplift_cap = 1 + float(ot.actual_pct.quantile(0.9)) / 100
        self.n_openings = ot.groupby("facility").size().to_dict()
        self.aud = self._audience()
        # 서울서베이 2025 (free): exhibition+museum visits per person by age x sex -> "likely visitor" weighting of the
        # LG audience mix (validated direction in exp_interview_v2.py E2: 20~30대 28~31% -> 32~42%; surveys 60~70%)
        self.visit_w = None
        sv = DATA / "seoul_survey_culture.parquet"
        if sv.exists():
            ss = pd.read_parquet(sv)
            g = ss.groupby(["age", "sex"]).apply(lambda x: np.average(x.exhibition_visits + x.museum_visits, weights=x.weight))
            self.visit_w = {(a, {"남성": "MALE", "여성": "FEMALE"}[sx]): float(v) for (a, sx), v in g.items()}
        acc = RES / "v3_accuracy.json"
        self.v3 = None
        if acc.exists():
            a = json.loads(acc.read_text(encoding="utf-8"))
            yrs = json.loads((RES / "v3_nmk_years.json").read_text(encoding="utf-8"))
            self.v3 = {"sema_weekly_WAPE_pct": {"v2": round(a["V0_log"]["SeMA_weekly_WAPE"], 1),
                                                "v3": round(a["V6_ens_poisson_hgb"]["SeMA_weekly_WAPE"], 1)},
                       "nmk_forward_weekly_WAPE_pct_5yr_mean": {"v2": yrs["V0_log"]["mean_weekly_excl2025"],
                                                                "v3": yrs["V6_ens_poisson_hgb"]["mean_weekly_excl2025"]},
                       "holiday_pred_over_actual": {"v2": round(a["V0_log"]["holiday_pred_over_actual"], 2),
                                                    "v3": round(a["V6_ens_poisson_hgb"]["holiday_pred_over_actual"], 2)}}
        try:
            from lgu_insights import LGInsights
            self.lgu = LGInsights() if (DATA / "lgu_monthly.parquet").exists() else None
        except Exception:  # LG derived tables not built -> simulator still works
            self.lgu = None
        dec = RES / "v3_decision.json"
        self.decision = json.loads(dec.read_text(encoding="utf-8")) if dec.exists() else None
        # historical daily peaks (crowding check)
        pos = fd[fd.visitors > 0]
        self.peak = pos.groupby("facility").visitors.quantile(0.95).to_dict()
        self.peak99 = pos.groupby("facility").visitors.quantile(0.99).to_dict()

    # -------------------------------------------------------------- training (validated configs)
    def _train(self):
        path = MOD / "models.pkl"
        if path.exists():
            return pickle.loads(path.read_bytes())
        df = self.fd.merge(self.cal, on="date", how="left")
        df["month"] = df.date.dt.month
        doy = df.date.dt.dayofyear
        df["doy_sin"], df["doy_cos"] = np.sin(2 * np.pi * doy / 365.25), np.cos(2 * np.pi * doy / 365.25)
        df = df[(df.visitors > 0) & ~((df.date >= COVID[0]) & (df.date <= COVID[1]))].reset_index(drop=True)
        df[PROG] = program_features(df, self.progs)
        for fac, since in SCHEDULE_KNOWN_FROM.items():
            df.loc[(df.facility == fac) & (df.date < since), PROG] = np.nan
        df[CALX] = calx(df.date).to_numpy()
        df["fac"] = pd.Categorical(df.facility, categories=list(FACILITIES))
        df["y_clip"] = clip_spikes(df)
        models = {}
        sema = df[df.facility.str.startswith("SeMA")]
        models["SeMA"] = fit_base(sema[["fac"] + CAL + CALX + PROG], sema.y_clip)
        nmk = df[df.facility.str.startswith("NMK")]
        models["NMK"] = fit_base(nmk[CAL + CALX + PROG], nmk.y_clip)
        # effect model excludes each facility's first 90 open days (a new building's opening is not a program effect)
        first = df.groupby("facility").date.transform("min")
        keep = (df.date - first).dt.days >= 90
        sema = sema[keep.loc[sema.index]]
        nmk = nmk[keep.loc[nmk.index]]
        mono = dict(LGB)
        mono["monotone_constraints"] = [0] + [0] * len(CAL) + [EFF_MONO[c] for c in EFF]
        models["SeMA_eff"] = lgb.LGBMRegressor(**mono).fit(sema[["fac"] + CAL + EFF], np.log1p(sema.visitors),
                                                           categorical_feature=["fac"])
        mono["monotone_constraints"] = [0] * len(CAL) + [EFF_MONO[c] for c in EFF]
        models["NMK_eff"] = lgb.LGBMRegressor(**mono).fit(nmk[CAL + EFF], np.log1p(nmk.visitors))
        # level anchor: recent 8 weeks actual / model (handles level shifts such as NMK 2025)
        anchors = {}
        for fac, g in df.groupby("facility"):
            g = g[g.date > g.date.max() - timedelta(56)]
            m = models["SeMA"] if fac.startswith("SeMA") else models["NMK"]
            anchors[fac] = float(g.y_clip.sum() / predict_base(m, g).sum())
        out = {"models": models, "anchors": anchors}
        path.write_bytes(pickle.dumps(out))
        return out

    def _audience(self):
        # v3.2: read the bundled aggregate instead of the raw LG U+ FST CSV. lgu_fst_joint.parquet is the same FST
        # table summed to facility x month x weekpart x sex x age over rows with known sex AND age (unknown rows are
        # sometimes up to 17x the known rows in a facility-month, which shrank target shares to ~0.3% before the
        # 2026-11-13 fix). Verified equal to the raw-CSV computation on all 2,004 cells (max diff 1e-16).
        ids = {v[1].lstrip("0"): v[1] for v in FACILITIES.values()}
        fst = pd.read_parquet(C.LGU_FST_JOINT)
        fst = fst[fst.FACL_ID.isin(ids)].rename(columns={"wp": "BTWK_WKND_DIVS_NM"})
        fst["FACL_ID"] = fst.FACL_ID.map(ids)
        tot = fst.groupby(["FACL_ID", "month", "BTWK_WKND_DIVS_NM"]).cnt.transform("sum")
        fst["share"] = fst.cnt / tot
        return fst.groupby(["FACL_ID", "month", "BTWK_WKND_DIVS_NM", "sex", "age"]).share.sum()

    # -------------------------------------------------------------- prediction
    def _predict(self, fac: str, dates: pd.DatetimeIndex, schedule: pd.DataFrame, effect: bool = False) -> np.ndarray:
        f = calendar_frame(dates)
        f["facility"] = fac
        hist = self.cal.set_index("date")[["tmax", "precip", "snow"]]
        clim = self.climate.reindex(f.date.dt.dayofyear).to_numpy()
        obs = hist.reindex(f.date).to_numpy()
        f[["tmax", "precip", "snow"]] = np.where(np.isnan(obs), clim, obs)
        f[PROG] = program_features(f, schedule)
        f["fac"] = pd.Categorical([fac] * len(f), categories=list(FACILITIES))
        # scenario hooks (dss_extras.explain / sensitivity): {column: value | callable(frame)} applied before predicting
        for col, v in (getattr(self, "overrides", None) or {}).items():
            f[col] = v(f) if callable(v) else v
        grp = "SeMA" if fac.startswith("SeMA") else "NMK"
        if effect:
            cols = (["fac"] if fac.startswith("SeMA") else []) + CAL + EFF
            return np.expm1(self.models["models"][grp + "_eff"].predict(f[cols]))
        return predict_base(self.models["models"][grp], f) * self.models["anchors"][fac]

    @staticmethod
    def _application(plan: dict) -> dict:
        """API-contract style: which inputs changed the numbers (APPLIED) and which were only stored."""
        st = lambda reason: {"status": "STORED", "reason_code": reason}
        ap = {"status": "APPLIED"}
        out = {"facility": ap, "start_date": ap, "end_date": ap, "days_of_week": ap, "closed_dates": ap}
        if plan.get("target"):
            out["target"] = {"status": "APPLIED", "note": "방문층 규모 계산에만 반영(프로그램이 구성비를 바꾸지는 않음)"}
        out["event_type"] = ap if plan.get("event_type", "EXHIBITION") == "EXHIBITION" else st("TYPE_NOT_VALIDATED")
        for k, reason in [("fee_type", "NO_FEE_DATA_IN_TRAINING"), ("operating_hours", "DAILY_GRAIN_ONLY"),
                          ("indoor_outdoor", "NOT_VALIDATED"), ("description", "TEXT_NOT_USED_IN_MODEL")]:
            if k in plan:
                out[k] = st(reason)
        return out

    def simulate(self, plan: dict) -> dict:
        fac = plan["facility"]
        if fac not in FACILITIES:
            out = {"status": "UNSUPPORTED", "reason": "공식 일별 관람 데이터로 검증된 시설이 아닙니다.",
                   "supported_facilities": {k: v[0] for k, v in FACILITIES.items()}}
            if self.lgu is not None:   # Tier B: LG U+ environment diagnosis (no counts, no effects)
                try:
                    ms = sorted({d.month for d in pd.date_range(plan["start_date"], plan["end_date"])})
                except Exception:
                    ms = None
                tg = (plan.get("target") or {}).get("ages")
                out["diagnosis"] = self.lgu.diagnose(plan.get("facility_name") or fac, ms, tg)
            return out
        try:
            start, end = pd.Timestamp(plan["start_date"]), pd.Timestamp(plan["end_date"])
        except (KeyError, ValueError):
            return {"status": "INVALID_INPUT", "reason": "start_date/end_date(YYYY-MM-DD)가 필요합니다."}
        if end < start:
            return {"status": "INVALID_INPUT", "reason": "종료일이 시작일보다 빠릅니다."}
        if (end - start).days > 366:
            return {"status": "INVALID_INPUT", "reason": "운영기간은 1년 이내만 지원합니다."}
        dmap = {"MON": 0, "TUE": 1, "WED": 2, "THU": 3, "FRI": 4, "SAT": 5, "SUN": 6}
        dw = plan.get("days_of_week")
        if dw is not None and len(dw) == 0:   # every weekday closed (an empty list must not mean "all days")
            return {"status": "INVALID_INPUT", "reason": "운영 요일이 없습니다(모든 요일이 휴관으로 입력됨)."}
        dows = {dmap[d] for d in (dw or dmap)}
        closed = {pd.Timestamp(x) for x in plan.get("closed_dates", [])}
        days = pd.date_range(start, end)
        fac_closed = [d for d in days if d.weekday() in self.closed_dow.get(fac, set()) or (d.month, d.day) == (1, 1)]
        op = pd.DatetimeIndex([d for d in days if d.weekday() in dows and d not in closed and d not in fac_closed])
        # days removed by the user's input only (closed weekdays + dates), not already a facility closed day:
        # operating + facility closed + user closed = calendar days (v3.2: a holiday on a closed Monday was counted twice)
        fac_set = set(fac_closed)
        user_closed = [d for d in days if d not in fac_set and (d.weekday() not in dows or d in closed)]
        if len(op) == 0:
            return {"status": "INVALID_INPUT", "reason": "운영일이 0일입니다(요일·휴관일·시설 정기휴관 확인)."}
        mask = sum(1 << d for d in dows)
        background = self.progs[self.progs.facility == fac].assign(days_mask=127)
        last_obs = self.fd[self.fd.facility == fac].date.max()
        if start > last_obs:
            # Future: the "without program" schedule = the facility's last observed year repeated
            # (same exhibitions, same seasons). An empty schedule never occurs in the training data.
            k = start.year - last_obs.year + (1 if start.year == last_obs.year else 0)
            ref = background[(background.end >= pd.Timestamp(last_obs.year, 1, 1)) & (background.start <= last_obs)].copy()
            ref["start"] = ref.start.clip(lower=pd.Timestamp(last_obs.year, 1, 1)) + pd.DateOffset(years=k)
            ref["end"] = ref.end.clip(upper=last_obs) + pd.DateOffset(years=k)
            background = ref
        new = pd.DataFrame([dict(facility=fac, start=start, end=end, days_mask=mask, title=plan.get("program_name"))])
        both = pd.concat([background, new], ignore_index=True)
        without = self._predict(fac, op, background)                       # baseline forecaster
        ratio = self._predict(fac, op, both, effect=True) / self._predict(fac, op, background, effect=True)
        capped = bool((ratio > self.uplift_cap).any())
        withp = without * np.minimum(ratio, self.uplift_cap)               # effect model (monotone life-cycle), capped
        # target audience (any age groups x optional sex), share of the same facility/month/weekpart
        fid = FACILITIES[fac][1]
        tgt = plan.get("target") or {}
        ages, sex = tgt.get("ages") or AGES, tgt.get("sex")
        bad = [a for a in ages if a not in AGES]
        if bad or sex not in (None, "FEMALE", "MALE"):
            return {"status": "INVALID_INPUT", "reason": f"target.ages는 {AGES}, target.sex는 FEMALE/MALE/null 입니다."}
        share = np.full(len(op), np.nan)
        vshare = np.full(len(op), np.nan)
        if tgt:
            aud = self.aud.reset_index()
            aud = aud[aud.age.isin(ages) & ((aud.sex == sex) if sex else True)]
            aud = aud[aud.FACL_ID == fid].groupby(["month", "BTWK_WKND_DIVS_NM"]).share.sum()
            share = np.array([aud.get((d.month, "주말" if d.weekday() >= 5 else "주중"), np.nan) for d in op])
        if tgt and self.visit_w:
            a2 = self.aud.reset_index()
            a2 = a2[a2.FACL_ID == fid].copy()
            a2["w"] = [self.visit_w.get((a, x), np.nan) for a, x in zip(a2.age, a2.sex)]
            a2 = a2.dropna(subset=["w"]).assign(sw=lambda x: x.share * x.w)
            m_ = a2.age.isin(ages) & ((a2.sex == sex) if sex else True)
            k_ = ["month", "BTWK_WKND_DIVS_NM"]
            vs = a2[m_].groupby(k_).sw.sum() / a2.groupby(k_).sw.sum()
            vshare = np.array([vs.get((d.month, "주말" if d.weekday() >= 5 else "주중"), np.nan) for d in op])
        frame = pd.DataFrame({"date": op, "base": without, "with": withp, "s20": share, "vs": vshare})
        frame["week"] = (frame.date - start).dt.days // 7 + 1
        wk = frame.groupby("week").agg(start=("date", "min"), end=("date", "max"), days=("date", "size"),
                                        base=("base", "sum"), with_=("with", "sum")).reset_index()
        B, P = frame.base.sum(), frame["with"].sum()
        s20 = np.nanmean(share) if np.isfinite(share).any() else np.nan
        r = lambda x: int(round(float(x), -1))
        self._last_frame = frame
        self._last_schedule = both          # v4: 전시 참여 인원(동시 전시 수) 계산용 내부 값 — 응답에는 넣지 않음
        A, C = self.metrics["A_sema_leave_one_month_out"], self.metrics["C_opening_test"]
        warnings_ = []
        if plan.get("event_type", "EXHIBITION") != "EXHIBITION":
            warnings_.append("검증된 프로그램 유형은 전시(EXHIBITION)입니다. 다른 유형은 전시와 같은 방식으로 계산됩니다.")
        n_open = int(self.n_openings.get(fac, 0))
        confidence = "HIGH" if n_open >= 5 else "MEDIUM" if n_open >= 3 else "LOW"
        if confidence == "LOW":
            warnings_.append(f"이 시설은 검증 가능한 과거 개막 사례가 {n_open}건이라 프로그램 효과의 신뢰도가 낮습니다.")
        if capped:
            warnings_.append(f"일부 날짜의 효과가 과거 관측 상위 10%(+{100 * (self.uplift_cap - 1):.0f}%)를 넘어 상한을 적용했습니다.")
        warnings_.append("방문층 비중은 LG Culture+(시설 주변 유동인구) 구성이며 실제 관람객 구성과 다를 수 있습니다"
                         "(예: 미술관 관람객 조사 20~30대 60~70% vs Culture+ 약 20%).")
        if fac.startswith("NMK"):
            warnings_.append("국립중앙박물관은 2025년 급증(전년 대비 +72%)이 있어 최근 8주 수준으로 보정했습니다.")
        return {
            "status": "COMPLETED",
            "facility": {"id": fac, "name": FACILITIES[fac][0], "culture_plus_id": fid},
            "program": {"name": plan.get("program_name"), "event_type": plan.get("event_type", "EXHIBITION"),
                        "period": f"{start.date()} ~ {end.date()}", "operating_days": len(op),
                        "excluded_facility_closed_days": len(fac_closed), "excluded_user_closed_days": len(user_closed)},
            "summary": {"baseline_visitors": r(B), "with_program_visitors": r(P), "delta": r(P - B),
                        "delta_pct": round(100 * (P - B) / B, 1)},
            "weekly": [{"week": int(w.week), "start": str(w.start.date()), "end": str(w.end.date()), "days": int(w.days),
                        "baseline": r(w.base), "with_program": r(w.with_),
                        "delta_pct": round(100 * (w.with_ - w.base) / w.base, 1)} for w in wk.itertuples()],
            "target_audience": {"label": ("·".join(ages) if ages != AGES else "전 연령") + {None: "", "FEMALE": " 여성", "MALE": " 남성"}[sex],
                                "share_pct": round(100 * float(np.nansum(frame.base * frame.s20) / B), 1) if np.isfinite(s20) else None,
                                "baseline": r(np.nansum(frame.base * frame.s20)),
                                "with_program": r(np.nansum(frame["with"] * frame.s20)),
                                "share_changes_with_program": False,
                                "source": "LG U+ Culture+ FST 2025 같은 시설·월·주중/주말 비중(성별·연령 판별 인원 기준)",
                                "visitor_weighted": ({
                                    "share_pct": round(100 * float(np.nansum(frame.base * frame.vs) / B), 1),
                                    "baseline": r(np.nansum(frame.base * frame.vs)),
                                    "with_program": r(np.nansum(frame["with"] * frame.vs)),
                                    "method": "LG 성·연령 구성 × 같은 성·연령 서울시민의 연간 전시·박물관 관람 횟수(서울서베이 2025, 34,184명) 가중",
                                    "validation": "보정 방향 확인: 미술관 4곳 20~30대 비중 28~31% → 32~42% (관람객 조사 60~70%에는 못 미침, 부분 보정)"}
                                    if np.isfinite(frame.vs).any() else None)} if tgt else None,
            "uncertainty": self._uncertainty(fac, B, P, len(op)),
            "lgu_insights": (self.lgu.for_plan(self.lgu.lg_id(fid), sorted({d.month for d in op}), tgt.get("ages"))
                             if self.lgu is not None else None),
            "input_application": self._application(plan),
            "evidence": {
                "unit": "공식 관람객 수(기관 집계)",
                "model": "기준선 앙상블(LightGBM Poisson + HistGB; 달력·연휴 길이·명절·방학·날씨 평년값·전시 일정) × 효과 LightGBM(전시 생애주기, 단조 제약) 비율",
                "baseline_v3_validation": self.v3,
                "baseline_schedule": "미래 기간은 시설의 최근 1년 전시 일정이 반복된다고 가정",
                "validation": {
                    "sema_weekly_WAPE_pct": {"without_program_features": round(A["weekly_WAPE"]["M1"], 1),
                                             "with_program_features": round(A["weekly_WAPE"]["M2"], 1),
                                             "placebo": round(min(A["weekly_WAPE"][k] for k in ("P0", "P1", "P2")), 1)},
                    "opening_effect_test": {"n_openings": C["openings"],
                                            "corr_with_actual": round(C["M2_pct"]["corr_with_actual"], 2),
                                            "direction_hit_pct": round(100 * C["M2_pct"]["direction_hit"]),
                                            "MAE_pp": round(C["M2_pct"]["MAE_pp"], 1)}},
                "effect_confidence": {"level": confidence, "validated_openings_at_facility": n_open,
                                      "uplift_cap_pct": round(100 * (self.uplift_cap - 1), 1)},
                "is_causal_effect": False,
            },
            "warnings": warnings_,
        }

    # -------------------------------------------------------------- decision support (validated in exp_v3_decision.py)
    def _uncertainty(self, fac, B, P, n_days):
        """Split-conformal 80% interval of the period total + reference range of the uplift %.
        Interval quantiles and their measured coverage come from exp_v3_decision.py."""
        if not self.decision:
            return None
        grp = "NMK" if fac.startswith("NMK") else "SeMA"
        span = n_days * 7 / 6 if not fac.startswith("NMK") else n_days   # operating days -> calendar span (closed Mon)
        lv = "7d" if span <= 14 else "28d" if span <= 42 else "56d"
        lo, hi = self.decision["intervals"]["quantiles"][f"{grp}_{lv}"]
        cov = self.decision["intervals"]["coverage_test"][f"{grp}_{lv}"]
        r = lambda x: int(round(float(x), -1))
        C = self.metrics["C_opening_test"]["M2_pct"]
        return {"baseline_80": [r(B * lo), r(B * hi)], "with_program_80": [r(P * lo), r(P * hi)],
                "calibration": {"method": "split-conformal, log(실측/예측) 분위수", "level": f"{grp}_{lv}",
                                "nominal": 0.8, "empirical_coverage": cov["empirical"], "n_test": cov["n_test"]},
                "effect_error_reference": {"opening_effect_MAE_pp": round(C["MAE_pp"], 1),
                                           "direction_hit_pct": round(100 * C["direction_hit"]),
                                           "note": "증가율 자체의 통계적 구간은 검증 사례(22건)가 적어 제시하지 않고, 과거 개막 효과 재현 오차만 표시"}}

    def check_plan(self, plan: dict, retriever=None) -> dict:
        """Operating-constraint and context checks (rules, not ML). Levels: OK / INFO / WARN."""
        sim = self.simulate(plan)   # also sets self._last_frame (daily values) for the crowding check
        if sim["status"] != "COMPLETED":
            return {"status": sim["status"], "items": []}
        fac = plan["facility"]
        start, end = pd.Timestamp(plan["start_date"]), pd.Timestamp(plan["end_date"])
        items = []
        add = lambda lvl, code, msg: items.append({"level": lvl, "code": code, "message": msg})
        p = sim["program"]
        add("INFO", "OPERATING_DAYS", f"운영 {p['operating_days']}일 (시설 정기휴관 {p['excluded_facility_closed_days']}일, "
                                      f"입력 휴관 {p['excluded_user_closed_days']}일 제외)")
        # overlap with the facility's existing / repeated-year schedule
        last_obs = self.fd[self.fd.facility == fac].date.max()
        bg = self.progs[self.progs.facility == fac]
        shift = 0
        if start > last_obs:
            shift = start.year - last_obs.year + (1 if start.year == last_obs.year else 0)
        s0, e0 = start - pd.DateOffset(years=shift), end - pd.DateOffset(years=shift)
        ov = bg[(bg.start <= e0) & (bg.end >= s0)]
        if len(ov):
            names = ", ".join(ov.title.astype(str).head(4))
            add("WARN" if len(ov) >= 3 else "INFO", "SCHEDULE_OVERLAP",
                f"{'작년 같은 기간' if shift else '같은 기간'} 기존 전시 {len(ov)}건과 겹칩니다({names}). "
                "검증 결과 기존 전시와 겹치는 기간보다 공백기를 채울 때 효과가 큽니다.")
        else:
            add("OK", "SCHEDULE_GAP", "기존 전시 공백기와 겹쳐 신규 전시 효과가 크게 나타나는 조건입니다.")
        # crowding: predicted daily peak vs historical p95/p99
        fr = self._last_frame if hasattr(self, "_last_frame") else None
        if fr is not None and len(fr):
            pk = float(fr["with"].max())
            day = fr.loc[fr["with"].idxmax(), "date"].date()
            if pk > self.peak99[fac]:
                add("WARN", "CROWDING", f"최대 예상 일 관람객 {pk:,.0f}명({day})이 과거 상위 1% 수준({self.peak99[fac]:,.0f}명)을 넘습니다. 회차·정원 관리가 필요합니다.")
            elif pk > self.peak[fac]:
                add("INFO", "CROWDING", f"최대 예상 일 관람객 {pk:,.0f}명({day})이 과거 상위 5% 수준({self.peak[fac]:,.0f}명)입니다.")
            else:
                add("OK", "CROWDING", f"최대 예상 일 관람객 {pk:,.0f}명으로 과거 상위 5%({self.peak[fac]:,.0f}명) 이내입니다.")
        hol = [d for d in pd.date_range(start, end) if d.date() in KR]
        if hol:
            add("INFO", "HOLIDAYS", f"기간 내 공휴일 {len(hol)}일({', '.join(str(d.date()) for d in hol[:5])}). 공휴일 관람객은 과소추정 경향이 있습니다.")
        if (end - start).days < 14:
            add("INFO", "SHORT_PERIOD", "운영기간이 2주 미만입니다. 전시 효과는 개막 후 서서히 쌓이므로 증가율이 작게 나올 수 있습니다.")
        if retriever is not None:
            ev = retriever.facility_events(fac, start, end, ref_year_shift=None if start <= pd.Timestamp("2026-12-31") else 1)
            ev = ev[ev.category != "전시/미술"]
            if len(ev):
                add("INFO", "FACILITY_EVENTS", f"같은 시설 같은 기간 교육·행사 {len(ev)}건(서울시 문화행사 정보): "
                    + ", ".join(ev.title.astype(str).str.replace(r"^\[[^\]]*\]\s*", "", regex=True).head(3)))
            prev = retriever.facility_events(fac, start, end, ref_year_shift=1)
            prev = prev[prev.basis.str.contains("년 전") & prev.category.str.startswith("축제")]
            if len(prev):
                add("INFO", "LAST_YEAR_BIG_EVENT", "작년 같은 기간 이 시설에서 대형 행사가 있었습니다("
                    + ", ".join(prev.title.astype(str).head(2)) + "). 기준선은 일회성 급증을 제외하고 계산하므로, "
                    "올해도 열리면 실제 관람객이 더 많을 수 있습니다.")
            de = retriever.district_events(fac, start, end)
            cats = ", ".join(f"{k} {v}" for k, v in list((de.get("by_category") or {}).items())[:5])
            add("INFO", "DISTRICT_EVENTS", f"{de['district']} 같은 기간 문화행사 {de['n_events']}건" + (f" ({cats})" if cats else ""))
        # v5.1 흥행 잠재력(AI 참고 등급): '높음'일 때만 참고 항목 추가. 숫자는 바꾸지 않음. LLM 이 없거나 꺼져 있으면 항목 없음
        from whatif.simulator import potential as POT
        g = POT.grade(plan.get("program_name"), plan.get("description"), FACILITIES[fac][0])
        if g and g["high"]:
            add("INFO", POT.CODE, POT.message(g))
        return {"status": "COMPLETED", "items": items}

    def _gap_threshold(self):
        if self.decision and self.decision["ranking"]["gap_threshold_for_80pct"] is not None:
            return float(self.decision["ranking"]["gap_threshold_for_80pct"])
        return 0.20

    def _reliability(self, gap: float) -> str:
        """Pairwise order accuracy measured in exp_v3_decision.py (28-day windows, same facility):
        <10% gap ~53-62% (coin flip), 10-20% ~73%, >=20% ~87-98%."""
        g = abs(gap)
        if g >= self._gap_threshold():
            return "순위 신뢰 가능"
        return "우세 가능성" if g >= 0.10 else "차이 불확실"

    # span-specific thresholds (exp_window_spans.py: pairwise order accuracy by gap bucket, held-out data)
    #   label '순위 신뢰 가능' only where bucket accuracy >= 80%, '우세 가능성' where >= 70%
    SPAN_RULES = [(3, 0.50, 0.30, "1일"), (10, 0.50, 0.20, "1주"), (21, 0.30, 0.20, "2주")]   # (max span days, trust, likely, label)

    def _span_rule(self, span: int):
        for mx, t, l, lab in self.SPAN_RULES:
            if span <= mx:
                return t, l, lab
        return self._gap_threshold(), 0.10, "4주 이상"

    def _reliability_span(self, gap: float, span: int) -> str:
        t, l, _ = self._span_rule(span)
        g = abs(gap)
        return "순위 신뢰 가능" if g >= t else "우세 가능성" if g >= l else "차이 불확실"

    def _objective(self, o, objective):
        if objective == "delta":
            return o["summary"]["delta"]
        if objective == "target":   # likely-visitor weighted target audience when available
            vw = o["target_audience"].get("visitor_weighted")
            return vw["with_program"] if vw else o["target_audience"]["with_program"]
        return o["summary"]["with_program_visitors"]

    def best_windows(self, plan: dict, search_from: str, search_to: str, objective: str = "with_program",
                     step_days: int = 7, top: int = 3) -> dict:
        """Slide the same-length plan over [search_from, search_to] and rank start dates (ref. ② Barcelona scheduling).
        objective: with_program (총 관람객) | delta (프로그램 효과) | target (목표층 참고값)."""
        if objective == "target" and not plan.get("target"):
            return {"status": "INVALID_INPUT", "reason": "비교할 목표층을 지정해 주세요.", "top": []}
        cur = self.simulate(plan)
        if cur["status"] != "COMPLETED":
            return {"status": cur["status"], "top": []}
        dur = pd.Timestamp(plan["end_date"]) - pd.Timestamp(plan["start_date"])
        rows = []
        for s in pd.date_range(search_from, pd.Timestamp(search_to) - dur, freq=f"{step_days}D"):
            q = dict(plan, start_date=str(s.date()), end_date=str((s + dur).date()),
                     closed_dates=[d for d in plan.get("closed_dates", []) if s <= pd.Timestamp(d) <= s + dur])
            o = self.simulate(q)
            if o["status"] == "COMPLETED":
                rows.append((q, o))
        span = dur.days + 1
        thr, lik, span_lab = self._span_rule(span)
        base = self._objective(cur, objective)
        rows.sort(key=lambda x: -self._objective(x[1], objective))
        lab = {"with_program": "총 예상 관람객", "delta": "프로그램 증가분", "target": "목표층 참고값"}[objective]
        out = []
        for q, o in rows[:top]:
            v = self._objective(o, objective)
            gap = v / base - 1 if base else 0
            out.append({"start_date": q["start_date"], "end_date": q["end_date"], "operating_days": o["program"]["operating_days"],
                        "baseline_visitors": o["summary"]["baseline_visitors"], "with_program_visitors": o["summary"]["with_program_visitors"],
                        "delta_pct": o["summary"]["delta_pct"], "objective_value": int(v), "vs_current_pct": round(100 * gap, 1),
                        "reliability": self._reliability_span(gap, span)})
        return {"status": "COMPLETED", "objective": objective, "objective_label": lab, "n_candidates": len(rows),
                "current": {"start_date": plan["start_date"], "value": base},
                "rule": (f"현재안 대비 예측 차이 {100 * thr:.0f}% 이상: 순위 신뢰 가능 / {100 * lik:.0f}~{100 * thr:.0f}%: 우세 가능성 / "
                         f"{100 * lik:.0f}% 미만: 차이 불확실 (기간 길이 {span_lab} 기준, 보유 기간 검증에서 각각 적중 80%·70% 이상)"),
                "validation": {k: v for k, v in self.decision["best_window"].items() if k != "by_facility_year"} if self.decision else None, "top": out}

    def compare(self, plans: list[dict], objective: str = "with_program") -> dict:
        """A/B/C what-if comparison on a common baseline model (ref. ④ Amazon Forecast what-if)."""
        if objective == "target" and any(not p.get("target") for p in plans):
            return {"status": "INVALID_INPUT", "reason": "각 기획안에 비교할 목표층을 지정해 주세요.", "ranking": []}
        sims = [self.simulate(p) for p in plans]
        ok = [(i, s) for i, s in enumerate(sims) if s["status"] == "COMPLETED"]
        ok.sort(key=lambda x: -self._objective(x[1], objective))
        thr = self._gap_threshold()
        table = []
        for rank, (i, s) in enumerate(ok, 1):
            v = self._objective(s, objective)
            best = self._objective(ok[0][1], objective)
            table.append({"rank": rank, "plan_index": i, "label": plans[i].get("label", chr(65 + i)),
                          "period": s["program"]["period"], "operating_days": s["program"]["operating_days"],
                          "baseline": s["summary"]["baseline_visitors"], "with_program": s["summary"]["with_program_visitors"],
                          "delta_pct": s["summary"]["delta_pct"],
                          "per_operating_day": int(round(s["summary"]["with_program_visitors"] / s["program"]["operating_days"], -1)),
                          "gap_to_best_pct": round(100 * (v / best - 1), 1) if best else 0.0,
                          "vs_best": "1위" if rank == 1 else {"순위 신뢰 가능": "1위가 확실히 우세", "우세 가능성": "1위가 우세할 가능성",
                                                               "차이 불확실": "1위와 차이 불확실"}[self._reliability(v / best - 1)],
                          "confidence": s["evidence"]["effect_confidence"]["level"]})
        return {"status": "COMPLETED", "objective": objective, "ranking": table,
                "rule": f"1위와 예측 차이 {100 * thr:.0f}% 이상이면 순위 신뢰 가능, 10% 미만이면 차이 불확실(과거 검증 순서 정확도 기준)",
                "failed": [{"plan_index": i, "status": s["status"], "reason": s.get("reason")} for i, s in enumerate(sims) if s["status"] != "COMPLETED"]}


DEMOS = [
    {"program_name": "주말 미디어아트 특별전", "event_type": "EXHIBITION", "facility": "SeMA_북서울미술관",
     "start_date": "2026-11-14", "end_date": "2026-11-29", "days_of_week": ["SAT", "SUN"]},
    {"program_name": "봄 기획전", "event_type": "EXHIBITION", "facility": "SeMA_서소문본관",
     "start_date": "2026-04-01", "end_date": "2026-05-31"},
    {"program_name": "여름 특별전", "event_type": "EXHIBITION", "facility": "NMK_국립중앙박물관",
     "start_date": "2026-07-01", "end_date": "2026-08-31", "closed_dates": ["2026-07-15"]},
]

if __name__ == "__main__":
    eng = Engine()
    out = [eng.simulate(p) for p in DEMOS]
    (C.REPORTS / "demo_simulations.json").write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
    for o in out:
        s, a = o["summary"], o["target_audience"]
        print(f"\n■ {o['program']['name']} @ {o['facility']['name']} ({o['program']['period']}, 운영 {o['program']['operating_days']}일)")
        print(f"  미포함 {s['baseline_visitors']:,} → 포함 {s['with_program_visitors']:,} ({s['delta']:+,}, {s['delta_pct']:+.1f}%)")
        if a:
            print(f"  {a['label']}(비중 {a['share_pct']}%): {a['baseline']:,} → {a['with_program']:,}")
        for w in o["weekly"][:6]:
            print(f"   {w['week']}주차 {w['start']}~{w['end']} ({w['days']}일): {w['baseline']:,} → {w['with_program']:,} ({w['delta_pct']:+.1f}%)")
        print("  ", o["warnings"])
