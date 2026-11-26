"""채택 기능용 시설 모델 — 2025 자료만 학습 (실험 E90·E95·E101 과 같은 절차).

국립중앙박물관: 서비스 엔진과 같은 학습 절차(기준선 모델 + 최근 8주 수준값)를 2025 자료에만 적용.
예술의전당 공연장: 하루 입장객 HistGB(달력 + 그날 회차 수), 예술의전당 공개 입장객 자료(sac_sessions.parquet).
기준 수준: 기획 연도 직전 해의 실제 관람 기록 ÷ 모델 예측 (직전 해 2022 는 코로나 이후 5~12월만).
"""
from __future__ import annotations

from datetime import timedelta
from functools import lru_cache

import numpy as np
import pandas as pd

from whatif import config as C

A25, B25 = pd.Timestamp(2025, 1, 1), pd.Timestamp(2026, 1, 1)
COVID = (pd.Timestamp("2020-02-23"), pd.Timestamp("2022-04-30"))
NMK, SAC = "NMK", "SAC"
LG_ID = {NMK: "7232906", SAC: "99999996"}
NAME = {NMK: "국립중앙박물관", SAC: "예술의전당"}
KIND = {NMK: "전시", SAC: "공연"}


# ---------------------------------------------------------------------- 국립중앙박물관
class NMKModel:
    fac = "NMK_국립중앙박물관"

    def __init__(self):
        C.setup()
        import engine as EN
        self.EN = EN
        self.progs = pd.read_parquet(C.DATA / "programs.parquet")
        self.progs["start"], self.progs["end"] = pd.to_datetime(self.progs.start), pd.to_datetime(self.progs.end)
        fd = pd.read_parquet(C.DATA / "facility_daily.parquet"); fd["date"] = pd.to_datetime(fd.date)
        self.fd = fd[fd.facility == self.fac]
        cal = pd.read_parquet(C.DATA / "calendar.parquet"); cal["date"] = pd.to_datetime(cal.date); self.cal = cal
        self._train()

    def _train(self):
        EN = self.EN
        fd = self.fd[(self.fd.date >= A25) & (self.fd.date < B25)]
        df = fd.merge(self.cal, on="date", how="left"); df["month"] = df.date.dt.month
        doy = df.date.dt.dayofyear; df["doy_sin"], df["doy_cos"] = np.sin(2 * np.pi * doy / 365.25), np.cos(2 * np.pi * doy / 365.25)
        df = df[df.visitors > 0].reset_index(drop=True)
        df[EN.PROG] = EN.program_features(df, self.progs)
        for fac, since in EN.SCHEDULE_KNOWN_FROM.items():
            df.loc[(df.facility == fac) & (df.date < since), EN.PROG] = np.nan
        df[EN.CALX] = EN.calx(df.date).to_numpy()
        df["fac"] = pd.Categorical(df.facility, categories=list(EN.FACILITIES)); df["y_clip"] = EN.clip_spikes(df)
        cols = EN.CAL + EN.CALX + EN.PROG
        self.m = EN.fit_base(df[cols], df.y_clip)
        g = df[df.date > df.date.max() - timedelta(56)]
        self.anchor = float(g.y_clip.sum() / EN.predict_base(self.m, g).sum())
        self.clim = self.cal[self.cal.date < B25].dropna(subset=["tmax"]).assign(doy=lambda x: x.date.dt.dayofyear).groupby("doy")[["tmax", "precip", "snow"]].mean()

    def raw(self, dates) -> pd.Series:
        EN = self.EN; dates = pd.DatetimeIndex(dates)
        f = EN.calendar_frame(dates); f["facility"] = self.fac
        f[["tmax", "precip", "snow"]] = self.clim.reindex(f.date.dt.dayofyear).to_numpy()     # 기획 단계: 실제 날씨 대신 평년값
        f[EN.PROG] = EN.program_features(f, self.progs); f["fac"] = pd.Categorical([self.fac] * len(f), categories=list(EN.FACILITIES))
        return pd.Series(EN.predict_base(self.m, f) * self.anchor, index=dates)

    def actual(self, a, b) -> pd.Series:
        s = self.fd[(self.fd.date >= pd.Timestamp(a)) & (self.fd.date <= pd.Timestamp(b))].set_index("date").visitors
        return s[s > 0]


# ---------------------------------------------------------------------- 예술의전당 공연장
class SACModel:
    def __init__(self):
        C.setup()
        import holidays
        from sklearn.ensemble import HistGradientBoostingRegressor
        self.KR = holidays.KR(years=range(2010, 2030))
        s = pd.read_parquet(C.DATA / "sac_sessions.parquet"); sp = s.space.astype(str)
        hall = ~sp.str.contains("서예|한가람|디자인|미술관|박물관|갤러리|인춘")
        self.s = s[hall & (s.total > 0)].copy()
        self.y = self.s.groupby("date").total.sum()
        self.sess = self.s.groupby("date").size(); self.last_data = self.s.date.max()
        X, y = self.frame(pd.date_range("2011-01-01", "2025-12-31"))
        keep = (y > 0) & ~((y.index >= COVID[0]) & (y.index <= COVID[1])); tr = keep & (y.index >= A25)
        self.m = HistGradientBoostingRegressor(max_iter=400, learning_rate=0.05, max_leaf_nodes=31, random_state=7).fit(X[tr], np.log1p(y[tr]))
        last = tr & (y.index >= y.index[tr].max() - timedelta(55))
        self.anchor = float(y[last].sum() / np.expm1(self.m.predict(X[last])).sum())

    def calendar(self, dates) -> pd.DataFrame:
        d = pd.DataFrame({"date": pd.DatetimeIndex(dates)}); py = d.date.dt.date; KR = self.KR
        off = lambda x: x.weekday() >= 5 or x in KR  # noqa: E731
        d["dow"], d["month"] = d.date.dt.weekday, d.date.dt.month
        doy = d.date.dt.dayofyear; d["doy_s"], d["doy_c"] = np.sin(2 * np.pi * doy / 365.25), np.cos(2 * np.pi * doy / 365.25)
        d["hol"] = py.map(lambda x: int(x in KR))
        d["bridge"] = py.map(lambda x: int(not off(x) and off(x - timedelta(1)) and off(x + timedelta(1))))
        d["vac"] = py.map(lambda x: int(x.month in (1, 2) or (x.month, x.day) >= (12, 22) or (7, 21) <= (x.month, x.day) <= (8, 20)))
        name = py.map(lambda x: KR.get(x, "") or "")
        d["major"] = name.str.contains("설날|추석|Seollal|Chuseok|Lunar|Harvest").astype(int)
        d["culture_day"] = py.map(lambda x: int(x.weekday() == 2 and (x + timedelta(7)).month != x.month))
        blk, run = [], 0
        for x in py:
            run = run + 1 if off(x) else 0; blk.append(run)
        d["off_run"] = blk
        return d

    def sessions(self, dates) -> np.ndarray:
        """그날 공연장 회차 수(기획 시점에 아는 대관·공연 일정). 자료가 끝난 뒤 날짜는 같은 요일 52주 전 일정으로 대신한다."""
        out = []
        for d in pd.DatetimeIndex(dates):
            k = d
            while k > self.last_data:
                k = k - timedelta(364)
            out.append(int(self.sess.get(k, 0)))
        return np.array(out)

    def frame(self, dates):
        dates = pd.DatetimeIndex(dates)
        X = self.calendar(dates).set_index("date"); X["sessions"] = self.sessions(dates)
        return X, self.y.reindex(dates, fill_value=0)

    def raw(self, dates) -> pd.Series:
        X, _ = self.frame(dates)   # 공연이 없는 날(회차 0)은 입장객 0 — 학습·검증도 공연 있는 날만 사용
        return pd.Series(np.expm1(self.m.predict(X)) * self.anchor * (X.sessions.to_numpy() > 0), index=pd.DatetimeIndex(dates))

    def actual(self, a, b) -> pd.Series:
        y = self.y[(self.y.index >= pd.Timestamp(a)) & (self.y.index <= pd.Timestamp(b))]
        return y[(y > 0) & ~((y.index >= COVID[0]) & (y.index <= COVID[1]))]


# ---------------------------------------------------------------------- 공통
class Facility:
    def __init__(self, key: str):
        self.key = key; self.model = NMKModel() if key == NMK else SACModel(); self._lv = {}

    def level(self, year: int) -> tuple[float, str]:
        """직전 해 실제 ÷ 예측. 직전 해 자료가 없으면 마지막 자료 연도(2025) 기준."""
        if year in self._lv:
            return self._lv[year]
        py = min(year - 1, 2025)
        a = pd.Timestamp(2022, 5, 1) if py == 2022 else pd.Timestamp(py, 1, 1)
        act = self.model.actual(a, pd.Timestamp(py, 12, 31))
        if len(act) < 60:
            self._lv[year] = (1.0, "직전 해 기록 부족 — 2025 수준 그대로")
        else:
            self._lv[year] = (float(act.sum() / self.model.raw(act.index).sum()), f"{py}년 실제 관람 기록으로 수준 보정")
        return self._lv[year]

    def predict(self, dates, plan_year: int | None = None) -> pd.Series:
        """기획 기간 전체에 '시작 연도의 직전 해' 수준 하나를 쓴다(기획 시점에 아는 정보만, 실험 E90·E101 과 같음)."""
        dates = pd.DatetimeIndex(dates)
        if not len(dates):
            return pd.Series(dtype=float)
        return self.model.raw(dates) * self.level(plan_year or int(dates[0].year))[0]

    def actual(self, a, b) -> pd.Series:
        return self.model.actual(a, b)


@lru_cache(maxsize=2)
def facility(key: str) -> Facility:
    return Facility(key)
