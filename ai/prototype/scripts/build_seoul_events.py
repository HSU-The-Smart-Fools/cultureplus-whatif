"""서울시 문화행사 정보(서울 열린데이터광장 OA-15486, 공공누리 제1유형, 출처: 서울특별시·서울문화포털) → assets/data/adopted_seoul_events.parquet
과거 유사 사례의 운영 정보(소개·출연·대상·요금)와 대표 이미지 번호를 찾는 데 쓴다(예술의전당·세종문화회관·국립중앙박물관 행사만).
사용: python -X utf8 scripts/build_seoul_events.py "<서울시 문화행사 정보.csv>" """
import re, sys, unicodedata
from pathlib import Path
import pandas as pd
OUT = Path(__file__).resolve().parents[1] / "assets" / "data" / "adopted_seoul_events.parquet"
norm = lambda t: re.sub(r"[^0-9a-z가-힣]", "", unicodedata.normalize("NFKC", str(t or "")).lower())  # noqa: E731
clean = lambda t, n: re.sub(r"https?://\S+|www\.\S+|\s+", " ", str(t if isinstance(t, str) else "")).strip()[:n]  # noqa: E731
d = pd.read_csv(sys.argv[1], encoding="cp949", encoding_errors="replace")
d = d[d["장소"].astype(str).str.contains("예술의전당|국립중앙박물관|세종문화회관")].copy()
d["fac"] = d["장소"].astype(str).map(lambda x: "NMK" if "국립중앙박물관" in x else "SEJONG" if "세종문화회관" in x else "SAC")
out = pd.DataFrame({"fac": d.fac, "title": d["공연/행사명"].astype(str), "nt": d["공연/행사명"].map(norm), "venue": d["장소"].astype(str),
                    "start": pd.to_datetime(d["시작일"], errors="coerce"), "end": pd.to_datetime(d["종료일"], errors="coerce"),
                    "kind": d["분류"].astype(str), "intro": d["프로그램소개"].map(lambda t: clean(t, 400)), "cast": d["출연자정보"].map(lambda t: clean(t, 150)),
                    "target": d["이용대상"].map(lambda t: clean(t, 80)), "fee": d["이용요금"].map(lambda t: clean(t, 120)),
                    "img": d["대표이미지"].astype(str).str.extract(r"atchFileId=([0-9a-f]{32})")[0]})
out = out[out.start.notna() & (out.nt != "")]
out.to_parquet(OUT, index=False); print(len(out), "rows ->", OUT, out.fac.value_counts().to_dict())
