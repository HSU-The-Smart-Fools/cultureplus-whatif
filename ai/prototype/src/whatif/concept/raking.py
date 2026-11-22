"""사후 층화 가중(raking, 반복 비례 조정): 패널 응답자 구성을 LG U+ 같은 시설·기간 방문인구 구성에 맞춘다.
마진 2개: 성×연령(12칸, lgu_fst_joint) · 거주지 4구분(lgu_catchment: 시설과 같은 자치구 / 서울 다른 자치구 / 수도권 / 비수도권).
가중치 상한(기본 평균의 5배)으로 자르고, 유효 표본 수(Kish)를 함께 낸다. LG 값은 이 계산 안에서만 쓰고 LLM 으로 보내지 않는다."""
from __future__ import annotations

import re

import numpy as np
import pandas as pd

from whatif import config as C

RES4 = ["시설과 같은 자치구", "서울 다른 자치구", "수도권(경기·인천)", "비수도권"]
_FST = _CAT = None


def _load():
    global _FST, _CAT
    if _FST is None:
        _FST = pd.read_parquet(C.DATA / "lgu_fst_joint.parquet").assign(FACL_ID=lambda x: x.FACL_ID.astype(str))
        _CAT = pd.read_parquet(C.DATA / "lgu_catchment.parquet").assign(FACL_ID=lambda x: x.FACL_ID.astype(str))
    return _FST, _CAT


def lg_targets(fid: str, months: list[int] | None = None) -> dict | None:
    """{'sex_age': {(성, 연령): 비율}, 'res4': {구분: 비율}, 'home_district': 이름} — 없으면 None."""
    F, Cc = _load()
    f = F[F.FACL_ID == str(fid)]
    if months:
        f = f[f.month.isin(months)] if f.month.isin(months).any() else f
    if f.empty:
        return None
    sx = {"MALE": "남성", "FEMALE": "여성"}
    sa = f.assign(sex=f.sex.map(sx)).groupby(["sex", "age"]).cnt.sum()
    sa = (sa / sa.sum()).to_dict()
    c = Cc[(Cc.FACL_ID == str(fid)) & (Cc.RESD_CCW_CD != -1)]
    res, home_nm = None, None
    if len(c):
        g = c.groupby(["RESD_CCW_CD", "RESD_CCW_NM"]).VIST_POPL_CNT.sum()
        home = int(g.groupby(level=0).sum().idxmax()); home_nm = re.sub(r"\(.*\)", "", str(g.loc[home].index[0])).split()[-1]
        cls = lambda code: (RES4[0] if code == home else RES4[1] if str(code).startswith("11") else RES4[2] if str(code).startswith(("41", "28")) else RES4[3])  # noqa: E731
        v = g.groupby(lambda ix: cls(ix[0])).sum()
        res = {k: float(v.get(k, 0) / v.sum()) for k in RES4}
    return {"sex_age": sa, "res4": res, "home_district": home_nm}


def res_group(sido: str | None, sigungu: str | None, home_district: str | None) -> str | None:
    s, g = str(sido or ""), str(sigungu or "").strip()
    if not s and not g:
        return None
    if "서울" in s or (g.endswith("구") and not s):
        return RES4[0] if (home_district and g == home_district) else RES4[1]
    if re.search(r"경기|인천", s):
        return RES4[2]
    return RES4[3]


def rake(df: pd.DataFrame, targets: dict, cap: float = 5.0, iters: int = 100, tol: float = 1e-6) -> pd.DataFrame:
    """df 에 'w'(가중치, 평균 1) 열을 붙여 돌려준다. 성별·연령·거주지가 비어 있는 응답자는 해당 마진에서 가중 1 유지."""
    d = df.copy()
    d["sa"] = list(zip(d.sex, d.age_band))
    d["res4"] = [res_group(a, b, targets.get("home_district")) for a, b in zip(d.sido, d.sigungu)]
    w = np.ones(len(d))
    margins = [("sa", targets.get("sex_age") or {})] + ([("res4", targets["res4"])] if targets.get("res4") else [])
    for _ in range(iters):
        w_old = w.copy()
        for col, tgt in margins:
            m = d[col].isin(list(tgt))
            if not m.any():
                continue
            tot = w[m.values].sum()
            cur = pd.Series(w[m.values], index=d.index[m]).groupby(d.loc[m, col]).sum() / tot
            for k, share in tgt.items():
                if k in cur.index and cur[k] > 0 and share > 0:
                    idx = (d[col] == k).values & m.values
                    w[idx] *= share / cur[k]
        w = np.clip(w / w.mean(), 1 / cap, cap)
        if np.abs(w - w_old).max() < tol:
            break
    d["w"] = w / w.mean()
    return d


def kish_n(w) -> float:
    w = np.asarray(w, float)
    return float(w.sum() ** 2 / (w ** 2).sum()) if len(w) else 0.0


def fit_report(d: pd.DataFrame, targets: dict) -> dict:
    """마진별 가중 전/후 최대 절대 차이(%p) — 가중치 상한 때문에 다 맞추지 못한 정도를 그대로 보여 준다."""
    out = {}
    for col, tgt in (("sa", targets.get("sex_age") or {}), ("res4", targets.get("res4") or {})):
        if not tgt or col not in d:
            continue
        m = d[col].isin(list(tgt))
        if not m.any():
            continue
        uw = d[m][col].value_counts(normalize=True)
        ww = d[m].groupby(col).w.sum() / d[m].w.sum()
        ks = list(tgt)
        out[col] = {"before_max_pp": round(100 * max(abs(uw.get(k, 0) - tgt[k]) for k in ks), 1),
                    "after_max_pp": round(100 * max(abs(ww.get(k, 0) - tgt[k]) for k in ks), 1)}
    return out
