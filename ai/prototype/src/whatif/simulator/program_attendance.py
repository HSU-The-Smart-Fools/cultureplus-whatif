"""v4 전시 프로그램 참여 인원 + 운영 중 갱신 (응답 필드는 추가하지 않음 — 보고서·판단표 '문장'으로만 제공).

질문: "이 전시 프로그램이 열리면, 그 전시에 참여(관람)하는 사람은 몇 명인가?"
기존 시뮬레이터의 숫자(with_program_visitors 등)는 **시설 전체** 관람객이다. 시설 숫자를 전시 관람객으로 읽으면
중앙 오차 252%(과대)이므로, 전시 단위 숫자를 따로 계산해 문장으로 붙인다.

서울시립미술관 (whatif_consulting_experiments/32_v4_build/validate_program32.py, 2023~2025 개막 전시 41건, 실제 서비스 엔진 예측)
  A  시설 예측 × 1/동시 전시 수(작년 일정 반복 + 이 전시)                         중앙 오차 29.2%
  D  sqrt(A × 분관 최근 해 전시 1일 평균 중앙값 × 운영일)                          중앙 오차 23.1% (logMAE −0.07, 95% [−0.14, −0.01])
  규칙 선택: 기획 연도가 기준 연도 다음 해 이내이고 기준 전시 5건 이상인 분관만 D (2년 전 기준값은 D 32.7% > A 29.2%)
  80% 범위: 같은 규칙의 실제 잔차 분위, 연도 하나 빼고 포함률 83~85%
국립중앙박물관: 과거 유료 특별전 점유율 중앙값(특별전 11건, 중앙 오차 50%, 포함률 73%) — 블록버스터 여부를 미리 알 수 없음
운영 중 갱신 (validate_update32.py): 서버 실측 파일 runtime/actuals.csv (facility,date,visitors[,program])
  시설 실측만: 시설 합 중앙 오차 18.1% → 7일 15.4% / 14일 10.8% / 28일 7.6%
  전시 실측  : 전시 참여 23.1% → 7일 14.0% / 14일 9.9% / 28일 5.7%
LG U+ 값은 쓰지 않는다(31번: 참여 인원 예측에 기여 없음).
"""
from __future__ import annotations

import json
import re

import numpy as np
import pandas as pd

from whatif import config as C

EVID = C.EVIDENCE / "program_attendance_v4.json"
r10 = lambda x: int(round(float(x), -1))  # noqa: E731
ACTUALS_NAME = "actuals.csv"


def _interp(k: float, knots: dict, key: str) -> float:
    """가중치를 달력일 k 에서 선형 보간 (0일 = 0, 28일 이후 = 28일 값)."""
    xs = [0] + sorted(int(x) for x in knots)
    ys = [0.0] + [float(knots[str(x)][key]) for x in xs[1:]]
    return float(np.interp(min(k, xs[-1]), xs, ys))


class ProgramAttendance:
    def __init__(self, progs: pd.DataFrame, fd: pd.DataFrame):
        self.ev = json.loads(EVID.read_text(encoding="utf-8"))
        self.resD = np.array(self.ev["sema_log_residuals"], float)
        self.resA = np.array(self.ev["sema_A_log_residuals"], float)
        self.resN = np.array(self.ev["nmk_log_residuals"], float)
        shares = []
        for _, p in progs[progs.facility.str.startswith("NMK") & progs.reported_total.notna()].iterrows():
            f = fd[(fd.facility == p.facility) & (fd.date >= p.start) & (fd.date <= p.end)]
            if len(f) and f.date.min() <= p.start + pd.Timedelta(days=3) and f.date.max() >= p.end - pd.Timedelta(days=3) and f.visitors.sum() > 0:
                shares.append(float(p.reported_total) / float(f.visitors.sum()))
        self.nmk_share = float(np.median(shares)) if shares else 0.047
        self.fd = fd

    # ------------------------------------------------------------------ helpers
    @staticmethod
    def concurrency_by_day(op: pd.DatetimeIndex, schedule: pd.DataFrame) -> np.ndarray:
        d = op.to_numpy()[:, None]
        act = (d >= schedule.start.to_numpy()[None, :]) & (d <= schedule.end.to_numpy()[None, :])
        masks = schedule.get("days_mask", pd.Series(127, index=schedule.index)).fillna(127).astype(int).to_numpy()
        act &= ((masks[None, :] >> op.weekday.to_numpy()[:, None]) & 1).astype(bool)
        return np.maximum(act.sum(1), 1)

    @staticmethod
    def _band(point: float, res: np.ndarray, alpha: float) -> tuple[float, float]:
        q1, q2 = np.quantile(res, [alpha, 1 - alpha])
        return point * float(np.exp(-q2)), point * float(np.exp(-q1))

    @staticmethod
    def _p_at_least(point: float, res: np.ndarray, goal: float) -> float:
        k = float((res <= np.log(point / goal)).sum()) if point > 0 and goal > 0 else 0.0
        return round(100 * (k + 0.5) / (len(res) + 1), 0)

    # ------------------------------------------------------------------ 사전 예측
    def estimate(self, fac: str, frame: pd.DataFrame, schedule: pd.DataFrame, plan: dict) -> dict:
        """frame: 시뮬레이터 일별 frame(date, with) / schedule: 배경 전시 + 새 전시. 내부용 dict(응답에 넣지 않음)."""
        op = pd.DatetimeIndex(frame.date)
        P = float(frame["with"].sum())
        n_op = len(op)
        if fac.startswith("NMK"):
            point = P * self.nmk_share
            res, alpha, rule = self.resN, 0.1, "N"
            acc = self.ev["nmk_accuracy"]
            how = f"같은 기간 시설 전체 예상 {r10(P):,}명 × 과거 유료 특별전 점유율 중앙값 {100 * self.nmk_share:.1f}%"
            val = f"과거 특별전 {acc['n']}건 중앙 오차 {acc['median_APE_pct']}%, 80% 범위 포함 {acc['coverage80_pct']}%"
            rel = "낮음(특별전 규모를 미리 알 수 없음)"
            obs = self.ev["nmk_share_pct_observed"]
            note = (f"과거 특별전 점유율은 {min(obs)}~{max(obs)}%였습니다. 해외 명품·대형 블록버스터급이면 범위 상단에 가깝습니다. "
                    "유료 특별전 기준이라 무료·소규모 전시에는 맞지 않을 수 있습니다.")
            K = None
        else:
            n_day = self.concurrency_by_day(op, schedule).astype(float)
            K = float(n_day.mean())
            A = P / K
            base = (self.ev["sema_hall_baseline"] or {}).get(fac)
            gap = pd.Timestamp(plan["start_date"]).year - int(base["year"]) if base else 99
            if base and base["n_exhibitions"] >= int(self.ev["sema_min_baseline_exhibitions"]) and gap <= 1:
                Cc = float(base["daily_median"]) * n_op
                point, res, alpha, rule = float(np.sqrt(A * Cc)), self.resD, float(self.ev["sema_interval_alpha"]), "D"
                acc = self.ev["sema_accuracy"]
                how = (f"(시설 전체 예상 {r10(P):,}명 ÷ 평균 동시 전시 {K:.1f}개 = {r10(A):,}명)과 "
                       f"({base['year']}년 이 분관 전시 1일 평균 중앙값 {base['daily_median']:,.0f}명 × 운영일 {n_op}일 = {r10(Cc):,}명)의 기하평균")
                rel = "보통"
            else:
                point, res, alpha, rule = A, self.resA, float(self.ev["sema_A_interval_alpha"]), "A"
                acc = self.ev["sema_A_accuracy"]
                how = f"같은 기간 시설 전체 예상 {r10(P):,}명 ÷ 평균 동시 전시 {K:.1f}개(작년 같은 시기 일정 반복 + 이 전시)"
                rel = "보통" if K >= 1.5 else "낮음"
            val = (f"과거 전시 {acc['n']}건(2023~2025, 실제 서비스 조건) 중앙 오차 {acc['median_APE_pct']}%, "
                   f"80% 범위 포함 {acc['coverage80_leave_year_out_pct']}%(연도 빼고 검증)")
            note = "같은 기간 함께 열리는 전시와 관람객을 나눠 갖는다고 보고 계산했습니다. 동시 전시 수는 작년 같은 시기 일정이 반복된다고 가정했습니다."
        lo, hi = self._band(point, res, alpha)
        return {"rule": rule, "point": point, "lo": lo, "hi": hi, "facility_total": P, "operating_days": n_op, "K": K,
                "how": how, "validation": val, "reliability": rel, "note": note, "res": res, "alpha": alpha,
                "program_name": plan.get("program_name") or "이 전시", "fac": fac,
                "start": op.min(), "end": op.max(), "frame": frame[["date", "with"]].copy(),
                "A_share": (1.0 / K) if K else self.nmk_share,
                "C_daily": (float(self.ev["sema_hall_baseline"][fac]["daily_median"]) if rule == "D" else None)}

    def goal_probability(self, est: dict, goal: float) -> float:
        return self._p_at_least(est["point"], est["res"], goal)

    # ------------------------------------------------------------------ 운영 중 갱신
    def load_actuals(self) -> pd.DataFrame | None:
        f = C.RUNTIME / ACTUALS_NAME
        if not f.exists():
            return None
        try:
            a = pd.read_csv(f, encoding="utf-8-sig", dtype={"facility": str, "program": str})
            a["date"] = pd.to_datetime(a["date"], errors="coerce")
            a["visitors"] = pd.to_numeric(a["visitors"], errors="coerce")
            a = a.dropna(subset=["date", "visitors"])
            a = a[a.visitors >= 0]
            if "program" not in a:
                a["program"] = ""
            a["program"] = a.program.fillna("").astype(str).str.strip()
            return a
        except Exception:  # noqa: BLE001  (잘못된 파일은 무시하고 사전 예측만 제공)
            return None

    def update(self, est: dict, actuals: pd.DataFrame | None, facility_aliases: list[str]) -> dict | None:
        """실측이 기획 기간 안에 있으면 갱신 결과(내부 dict). 없으면 None."""
        if actuals is None or actuals.empty:
            return None
        key = lambda s: re.sub(r"[\s·()\-_]", "", str(s))  # noqa: E731
        names = {key(n) for n in facility_aliases}
        a = actuals[actuals.facility.map(key).isin(names)]
        fr = est["frame"]
        a = a[(a.date >= fr.date.min()) & (a.date <= fr.date.max())]
        if a.empty:
            return None
        last = a.date.max()
        k = int((last - fr.date.min()).days) + 1
        knots = self.ev["update"]["weights"]
        out = {"last_date": last, "days_since_start": k}
        fa = a[a.program == ""].groupby("date").visitors.sum()
        pr = a[a.program.map(key) == key(est["program_name"])].groupby("date").visitors.sum() if est["program_name"] else pd.Series(dtype=float)
        obs_m = fr.date <= last
        P_obs, P_rem = float(fr.loc[obs_m, "with"].sum()), float(fr.loc[~obs_m, "with"].sum())
        n_rem = int((~obs_m).sum())
        if len(fa):
            seen = fr[obs_m & fr.date.isin(fa.index)]
            T_obs, P_seen = float(fa.reindex(seen.date).sum()), float(seen["with"].sum())
            if P_seen > 0 and T_obs > 0:
                r = T_obs / P_seen
                w = _interp(k, knots, "facility_w")
                F_new = T_obs + P_rem * r ** w + float(fr.loc[obs_m & ~fr.date.isin(fa.index), "with"].sum())
                kn = str(min((7, 14, 28), key=lambda x: abs(x - k)))
                q = knots[kn]["facility_resid_q"]
                out["facility"] = {"observed_days": int(len(seen)), "observed": T_obs, "ratio": r, "updated_total": F_new,
                                   "lo": F_new * float(np.exp(-q[1])), "hi": F_new * float(np.exp(-q[0])), "prior_total": est["facility_total"]}
        if len(pr):
            n_obs = int((pr > 0).sum())
            ext = float(pr.sum()) + (float(pr[pr > 0].mean()) if n_obs else 0.0) * n_rem
            if ext > 0:
                w = _interp(k, knots, "program_w")
                p_new = float(np.exp(w * np.log(ext) + (1 - w) * np.log(est["point"])))
                kn = str(min((7, 14, 28), key=lambda x: abs(x - k)))
                q = knots[kn]["program_resid_q"]
                out["program"] = {"basis": "전시 실측", "observed_days": n_obs, "observed": float(pr.sum()), "updated": p_new,
                                  "lo": p_new * float(np.exp(-q[1])), "hi": p_new * float(np.exp(-q[0]))}
        elif "facility" in out:
            f = out["facility"]["updated_total"] / est["facility_total"]
            A_new = est["facility_total"] * f * est["A_share"]
            p_new = float(np.sqrt(A_new * est["C_daily"] * est["operating_days"])) if est["rule"] == "D" else A_new
            g = p_new / est["point"]
            out["program"] = {"basis": "시설 실측으로 시설 예측 갱신 → 전시 몫 재계산", "updated": p_new,
                              "lo": est["lo"] * g, "hi": est["hi"] * g}
        return out if ("facility" in out or "program" in out) else None


# ---------------------------------------------------------------------- 문장 생성 (응답 필드 추가 없음)
def markdown(est: dict | None, upd: dict | None = None, goal: float | None = None, goal_p: float | None = None) -> str:
    if not est:
        return ""
    L = ["## 이 전시 프로그램 예상 참여 인원",
         f"- **{est['program_name']}: 약 {r10(est['point']):,}명** (80% 범위 {r10(est['lo']):,}~{r10(est['hi']):,}명, "
         f"운영일 {est['operating_days']}일, 하루 평균 약 {r10(est['point'] / max(est['operating_days'], 1)):,}명)",
         f"- 계산: {est['how']}",
         f"- 검증: {est['validation']} (시설 전체 숫자를 전시 참여 인원으로 읽으면 중앙 오차 252%)",
         f"- 신뢰도: {est['reliability']}",
         f"- {est['note']}"]
    if goal and goal_p is not None:
        L.append(f"- 목표 {int(goal):,}명을 **이 전시 참여 인원** 기준으로 보면 달성 확률 약 {goal_p:.0f}% (검증 잔차 분포 기준)")
    if upd:
        L.append(f"- **운영 중 갱신** ({upd['last_date']:%Y-%m-%d}까지 실측, 시작 후 {upd['days_since_start']}일)")
        f = upd.get("facility")
        if f:
            L.append(f"  - 시설 전체: 실측 {f['observed_days']}일 {r10(f['observed']):,}명(예측 대비 {100 * (f['ratio'] - 1):+.0f}%) → "
                     f"기간 전체 {r10(f['prior_total']):,}명에서 **{r10(f['updated_total']):,}명**으로 갱신 (80% 범위 {r10(f['lo']):,}~{r10(f['hi']):,}명)")
        p = upd.get("program")
        if p:
            L.append(f"  - 이 전시: **약 {r10(p['updated']):,}명**으로 갱신 (80% 범위 {r10(p['lo']):,}~{r10(p['hi']):,}명, 근거: {p['basis']})")
        L.append("  - 갱신 검증(서울시립미술관 과거 전시 41건): 시설 실측 14일 반영 시 시설 합계 중앙 오차 18.1%→10.8%, 전시 실측 14일 반영 시 "
                 "전시 참여 23.1%→9.9%" + (" — 국립중앙박물관은 같은 규칙을 적용했으나 별도 검증은 없습니다" if est["fac"].startswith("NMK") else ""))
    L.append("- 위의 '예상 관람객'·주별 흐름·기간 비교·목표 달성 확률 숫자는 **시설 전체** 관람객 기준입니다.")
    return "\n".join(L)


def card_sentence(est: dict | None, upd: dict | None = None, goal_p: float | None = None) -> str:
    if not est:
        return ""
    s = f" / 이 전시 참여 기준: 약 {r10(est['point']):,}명(80% {r10(est['lo']):,}~{r10(est['hi']):,}명)"
    if goal_p is not None:
        s += f", 달성 확률 약 {goal_p:.0f}%"
    if upd and upd.get("program"):
        s += f", 실측 갱신 후 약 {r10(upd['program']['updated']):,}명"
    return s
