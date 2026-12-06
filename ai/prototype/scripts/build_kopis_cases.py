"""KOPIS(공연예술통합전산망 Open API) 예술의전당 공연 목록·상세 → assets/data/adopted_kopis_cases.parquet (과거 유사 사례의 포스터·출연·가격·관람 연령).

사용(실험실 PC, 네트워크 필요):
    python -X utf8 scripts/build_kopis_cases.py <KOPIS 목록 캐시 json(E185)> <상세 캐시 json> <KOPIS 키 파일> [최대 상세 호출 수]
- 공연 카탈로그(adopted_program_catalog.parquet, 예술의전당 공연)와 제목·기간이 맞는 KOPIS 공연만 남긴다.
- 상세는 캐시에 없는 것만 호출하고(초당 약 3건, 400 응답은 잠시 쉬고 재시도), 매 100건마다 캐시를 저장한다. 다시 실행하면 이어서 받는다.
- 출처 표기: 공연예술통합전산망(KOPIS). 웹 주소는 저장하지 않는다(포스터는 파일 이름만)."""
import json, re, socket, sys, time, unicodedata, urllib.parse, urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

import pandas as pd

socket.setdefaulttimeout(20)
ROOT = Path(__file__).resolve().parents[1]
LIST, DETAIL, KEYF = Path(sys.argv[1]), Path(sys.argv[2]), Path(sys.argv[3])
MAXCALL = int(sys.argv[4]) if len(sys.argv) > 4 else 100000
KEY = [l.split("=", 1)[1].strip().strip('"') for l in KEYF.read_text(encoding="utf-8").splitlines() if l.startswith("KOPIS_KEY")][0]
norm = lambda t: re.sub(r"[^0-9a-z가-힣]", "", unicodedata.normalize("NFKC", str(t or "")).lower())  # noqa: E731
clean = lambda t, n: re.sub(r"https?://\S+|www\.\S+|&#13;|\s+", " ", str(t or "")).strip()[:n]  # noqa: E731

kop = pd.DataFrame(json.loads(LIST.read_text(encoding="utf-8")))
kop["nt"] = kop.prfnm.map(norm); kop["st"] = pd.to_datetime(kop.prfpdfrom.str.replace(".", "-")); kop["en"] = pd.to_datetime(kop.prfpdto.str.replace(".", "-"))
kop = kop.drop_duplicates("mt20id")
cat = pd.read_parquet(ROOT / "assets" / "data" / "adopted_program_catalog.parquet")
cat = cat[(cat.facility_key == "SAC") & (cat.kind == "공연")].copy(); cat["start"] = pd.to_datetime(cat.start); cat["end"] = pd.to_datetime(cat.end); cat["n"] = cat.title.map(norm)
by_year = {y: g for y, g in kop.groupby(kop.st.dt.year)}
rows = []
for r in cat.itertuples():
    pool = pd.concat([by_year.get(r.start.year, kop.iloc[0:0]), by_year.get(r.start.year - 1, kop.iloc[0:0])])
    if not len(pool):
        continue
    pool = pool[(pool.st <= r.end + pd.Timedelta(days=3)) & (pool.en >= r.start - pd.Timedelta(days=3))]
    same = pool[pool.nt == r.n]
    if not len(same):
        same = pool[pool.nt.map(lambda x: len(r.n) >= 6 and len(x) >= 6 and (r.n in x or x in r.n))]
    if len(same):
        k = same.iloc[0]
        rows.append({"fac": "SAC", "title": r.title, "nt": r.n, "start": r.start, "end": r.end, "mt20id": k.mt20id,
                     "poster": (k.poster or "").rsplit("/", 1)[-1] if isinstance(k.poster, str) else None})
M = pd.DataFrame(rows).drop_duplicates(["nt", "start"])
print("카탈로그 공연", len(cat), "→ KOPIS 매칭", len(M), flush=True)

det = json.loads(DETAIL.read_text(encoding="utf-8")) if DETAIL.exists() else {}
calls = 0
for mid in M.mt20id.unique():
    if mid in det or calls >= MAXCALL:
        continue
    for _ in range(4):
        try:
            x = urllib.request.urlopen(urllib.request.Request(f"https://www.kopis.or.kr/openApi/restful/pblprfr/{mid}?" + urllib.parse.urlencode({"service": KEY}), headers={"User-Agent": "Mozilla/5.0"}), timeout=20).read()
            d = ET.fromstring(x).find("db")
            det[mid] = {k: (d.findtext(k) if d is not None else None) for k in ("prfcast", "pcseguidance", "prfage", "prfruntime", "entrpsnm", "sty", "genrenm")}
            break
        except Exception:  # noqa: BLE001
            time.sleep(3)
    calls += 1; time.sleep(0.3)
    if calls % 100 == 0:
        DETAIL.write_text(json.dumps(det, ensure_ascii=False), encoding="utf-8"); print("상세", len(det), flush=True)
DETAIL.write_text(json.dumps(det, ensure_ascii=False), encoding="utf-8")
for col, src, n in (("cast", "prfcast", 150), ("price", "pcseguidance", 120), ("age", "prfage", 40), ("runtime", "prfruntime", 40), ("producer", "entrpsnm", 80), ("story", "sty", 300)):
    M[col] = M.mt20id.map(lambda m: clean((det.get(m) or {}).get(src), n) or None)
M.to_parquet(ROOT / "assets" / "data" / "adopted_kopis_cases.parquet", index=False)
print("저장", len(M), "행, 상세 있음", int(M.cast.notna().sum()), flush=True)
