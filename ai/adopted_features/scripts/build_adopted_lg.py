"""채택 기능(adopted)용 LG U+ 비공개 집계 만들기 — LG 원본 CSV(dataset/)에서 한 번 실행. 결과는 assets/data/lgu_* (git 제외, 팀 내부 전달).

  python -X utf8 scripts/build_adopted_lg.py <LG 원본 폴더> [<서울시 문화공간 정보.csv>]

  lgu_catchment_monthly.parquet  THRD → 시설×월×주중/주말×거주 구 (⑧ 기획 월 홍보 우선 지역)
  lgu_sevn.parquet               SEVN → 시설×월×요일×시간대 방문·체류 (② 시간대, 인터뷰 방문 시간)
  lgu_facility_xy.json           LG 시설명 ↔ 서울시 문화공간 정보(공개) 좌표 (⑧ 거리 모형)
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

import pandas as pd

BASE = Path(__file__).resolve().parents[2] / "prototype"; DD = BASE / "assets/data"   # LG 파생 파일은 서비스 자료 폴더(git 제외)에 만든다
DK = {"월요일": 0, "화요일": 1, "수요일": 2, "목요일": 3, "금요일": 4, "토요일": 5, "일요일": 6}


def main(raw: Path, culture_csv: Path | None):
    parts = []
    for ch in pd.read_csv(raw / "DATADNI197_YGH_HANSUNG_16TEAM_THRD_TBL.csv", chunksize=3_000_000, dtype={"FACL_ID": str}, encoding="utf-8-sig"):
        ch["FACL_ID"] = ch.FACL_ID.str.lstrip("0"); ch["month"] = (ch.P_YYYYMM % 100).astype(int)
        parts.append(ch.rename(columns={"BTWK_WKND_DIVS_NM": "wp"}).groupby(["FACL_ID", "month", "wp", "RESD_CCW_CD", "RESD_CCW_NM"], as_index=False).VIST_POPL_CNT.sum())
    pd.concat(parts).groupby(["FACL_ID", "month", "wp", "RESD_CCW_CD", "RESD_CCW_NM"], as_index=False).VIST_POPL_CNT.sum().to_parquet(DD / "lgu_catchment_monthly.parquet", index=False)
    parts = []
    for ch in pd.read_csv(raw / "DATADNI197_YGH_HANSUNG_16TEAM_SEVN_TBL.csv", chunksize=3_000_000, dtype={"FACL_ID": str}, encoding="utf-8-sig"):
        ch["FACL_ID"] = ch.FACL_ID.str.lstrip("0"); ch["month"] = (ch.P_YYYYMM % 100).astype(int); ch["dow"] = ch.DYBY_NM.map(DK)
        parts.append(ch[["FACL_ID", "month", "dow", "TMZN_CD", "VSIT_POPL_CNT", "AVG_STAY_TM"]])
    (pd.concat(parts).groupby(["FACL_ID", "month", "dow", "TMZN_CD"], as_index=False)
     .agg(visits=("VSIT_POPL_CNT", "sum"), stay=("AVG_STAY_TM", "median")).to_parquet(DD / "lgu_sevn.parquet", index=False))
    if culture_csv:
        norm = lambda s: re.sub(r"[\s()（）\[\]·.\-]", "", str(s))  # noqa: E731
        for enc in ("cp949", "utf-8-sig", "utf-8"):
            try:
                cs = pd.read_csv(culture_csv, encoding=enc); break
            except Exception:  # noqa: BLE001
                continue
        num = lambda s: pd.to_numeric(s.astype(str).str.extract(r"(\d+\.\d+)")[0], errors="coerce")  # noqa: E731
        cs["lat"], cs["lon"] = num(cs["위도"]), num(cs["경도"]); cs = cs[cs.lat.between(37.4, 37.75) & cs.lon.between(126.7, 127.3)]
        idx = dict(zip(cs["문화시설명"].map(norm), zip(cs.lat, cs.lon)))
        L = pd.read_parquet(DD / "lgu_monthly.parquet"); L["FACL_ID"] = L.FACL_ID.astype(str); fac = L.groupby("FACL_ID").FACL_NM.first()
        xy = {}
        for fid, nm in fac.items():
            n = norm(nm)
            if n in idx:
                xy[fid] = idx[n]; continue
            cand = [k for k in idx if len(k) >= 4 and (k in n or n in k)]
            if len(cand) == 1:
                xy[fid] = idx[cand[0]]
        xy.setdefault("99999996", xy.get("9650753", (37.4786, 127.0117)))
        (DD / "lgu_facility_xy.json").write_text(json.dumps({"source": "서울시 문화공간 정보(공개) 좌표", "facility_xy": {k: list(v) for k, v in xy.items()}},
                                                           ensure_ascii=False), encoding="utf-8")
    print("완료:", [p.name for p in DD.glob("lgu_*")])


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(Path(sys.argv[1]), Path(sys.argv[2]) if len(sys.argv) > 2 else None)
