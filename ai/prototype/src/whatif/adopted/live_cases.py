"""과거 유사 사례의 대표 이미지·운영 정보를 필요할 때 공개 API에서 찾는다(2026-11-28).

순서: 미리 받아 둔 파일(similar.case_info)에서 못 찾은 사례만 여기서 조회 → 결과(못 찾은 경우 포함)를 runtime 캐시에 저장.
- 공연: KOPIS 공연목록 API(공연예술통합전산망, https://kopis.or.kr) — 포스터 파일 이름
- 서울 행사: 서울 열린데이터광장 문화행사 정보 API(OA-15486, 공공누리 제1유형, http://openapi.seoul.go.kr:8088) — 대표 이미지 번호·소개
- 국립중앙박물관 전시: e뮤지엄 소장품 API(https://www.emuseum.go.kr/openapi) — 전시 주제와 관련된 대표 유물 사진(공공누리 제1유형 glsv=1 만).
  전시 포스터가 아니므로 image_source 에 '관련 유물'이라고 밝힌다. 사진 주소의 토큰은 바뀔 수 있어 캐시는 12시간만 쓴다.
키: KOPIS_KEY / SEOUL_OPENAPI_KEY / EMUSEUM_SERVICE_KEY (WHATIF_ENV_FILE 또는 환경변수). 키가 없거나 실패·시간 초과면 빈 결과(화면은 '이미지 없음').
보내는 것: 공개 프로그램 제목·기간뿐(LG 자료·사용자 입력은 보내지 않음). 반환에는 웹 주소를 넣지 않는다(표식 'kopis:파일명' / 'seoul:번호').
시연 환경은 외부 접속이 HTTPS_PROXY(허용 목록 CONNECT 중계)뿐이므로, http 주소도 CONNECT 터널로 보낸다."""
from __future__ import annotations

import hashlib
import http.client
import json
import os
import re
import unicodedata
import urllib.parse
import xml.etree.ElementTree as ET

import pandas as pd

from .. import config as C

FAC_PLACE = {"SAC": "예술의전당", "NMK": "국립중앙박물관", "SEJONG": "세종문화회관"}
TIMEOUT = float(os.getenv("WHATIF_CASE_LIVE_TIMEOUT", "4"))
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"   # KOPIS 는 기본 파이썬 UA 를 거절함
_nt = lambda t: re.sub(r"[^0-9a-z가-힣]", "", unicodedata.normalize("NFKC", str(t or "")).lower())  # noqa: E731


def _keys() -> dict:
    k = {n: os.environ.get(n) for n in ("KOPIS_KEY", "SEOUL_OPENAPI_KEY", "EMUSEUM_SERVICE_KEY")}
    if not all(k.values()) and C.ENV_FILE.exists():
        for line in C.ENV_FILE.read_text(encoding="utf-8").splitlines():
            n, _, v = line.partition("=")
            if n.strip() in k and not k[n.strip()] and v.strip():
                k[n.strip()] = v.strip().strip('"').strip("'")
    return k


def _get(url: str, accept: str = "*/*") -> bytes:
    """GET. 프록시(HTTPS_PROXY)가 있으면 http/https 모두 CONNECT 터널로 보낸다(허용 목록 중계가 CONNECT 만 받음)."""
    u = urllib.parse.urlsplit(url)
    port = u.port or (443 if u.scheme == "https" else 80)
    path = u.path + ("?" + u.query if u.query else "")
    px = os.environ.get("HTTPS_PROXY") or os.environ.get("https_proxy")
    Conn = http.client.HTTPSConnection if u.scheme == "https" else http.client.HTTPConnection
    if px:
        p = urllib.parse.urlsplit(px)
        c = Conn(p.hostname, p.port or 80, timeout=TIMEOUT); c.set_tunnel(u.hostname, port)
    else:
        c = Conn(u.hostname, port, timeout=TIMEOUT)
    try:
        c.request("GET", path, headers={"User-Agent": UA, "Accept": accept})
        r = c.getresponse()
        if r.status != 200:
            raise OSError(f"HTTP {r.status}")
        return r.read()
    finally:
        c.close()


def _cache(kind: str, q: str):
    d = C.RUNTIME / "case_live_cache"; d.mkdir(parents=True, exist_ok=True)
    return d / (hashlib.sha256(f"{kind}|{q}".encode()).hexdigest()[:24] + ".json")


def _core(title: str) -> str:
    t = re.sub(r"\[[^\]]*\]|\([^)]*\)|[<>『』「」\"']", " ", str(title)).strip()
    c = re.split(r"[,:：|]| - | – ", t)[0].strip()
    return c if len(c) >= 2 else t


def _match(title: str, other: str) -> bool:
    a, b = _nt(title), _nt(other)
    return bool(a and b) and (a == b or (min(len(a), len(b)) >= 4 and (a in b or b in a)))


def kopis(key: str, title: str, s, e) -> dict:
    k = _keys().get("KOPIS_KEY")
    if not k:
        return {}
    q = _core(title)
    s0, e0 = (pd.Timestamp(s) - pd.Timedelta(days=3)).strftime("%Y%m%d"), (pd.Timestamp(e) + pd.Timedelta(days=3)).strftime("%Y%m%d")
    url = "https://kopis.or.kr/openApi/restful/pblprfr?" + urllib.parse.urlencode({"service": k, "stdate": s0, "eddate": e0, "cpage": 1, "rows": 30, "shprfnm": q})
    root = ET.fromstring(_get(url))
    place = FAC_PLACE.get(key, "")
    for db in root.iter("db"):
        nm, fc, po = db.findtext("prfnm") or "", db.findtext("fcltynm") or "", db.findtext("poster") or ""
        if place and place not in fc:
            continue
        if not _match(title, nm):
            continue
        f = po.rsplit("/", 1)[-1]
        if re.fullmatch(r"[A-Za-z0-9_.-]{5,80}", f):
            return {"image": f"kopis:{f}", "image_source": "공연예술통합전산망(KOPIS)"}
    return {}


def seoul(key: str, title: str, s, e) -> dict:
    k = _keys().get("SEOUL_OPENAPI_KEY")
    if not k:
        return {}
    q = _core(title)
    url = f"http://openapi.seoul.go.kr:8088/{urllib.parse.quote(k)}/json/culturalEventInfo/1/30/%20/{urllib.parse.quote(q)}"
    rows = (json.loads(_get(url)).get("culturalEventInfo") or {}).get("row") or []
    place, s, e = FAC_PLACE.get(key, ""), pd.Timestamp(s), pd.Timestamp(e)
    for r in rows:
        if place and place not in (r.get("PLACE") or "") + (r.get("ORG_NAME") or ""):
            continue
        if not _match(title, r.get("TITLE")):
            continue
        try:
            rs, re_ = pd.Timestamp(str(r.get("STRTDATE"))[:10]), pd.Timestamp(str(r.get("END_DATE"))[:10])
            if rs > e + pd.Timedelta(days=3) or re_ < s - pd.Timedelta(days=3):
                continue
        except Exception:  # noqa: BLE001
            pass
        out = {}
        m = re.search(r"atchFileId=([0-9a-f]{32})", r.get("MAIN_IMG") or "")
        if m:
            out.update(image=f"seoul:{m.group(1)}", image_source="서울특별시 서울문화포털(공공누리 제1유형)")
        clean = lambda t, n: re.sub(r"https?://\S+|www\.\S+|\s+", " ", str(t or "")).strip()[:n]  # noqa: E731
        info = {lab: clean(r.get(col), n) for lab, col, n in (("소개", "PROGRAM", 400), ("출연", "PLAYER", 150), ("관람 대상", "USE_TRGT", 100), ("요금", "USE_FEE", 150)) if clean(r.get(col), n)}
        if info:
            out.update(info=info, info_source="서울문화포털")
        return out
    return {}


JOSA = re.compile(r"(와|과|의|및|을|를|이|가|은|는|에서|으로|로)$")


def _keywords(title: str) -> list[str]:
    """전시 제목 → 유물 검색어 후보(뒤쪽 부제의 명사가 유물 이름에 가까움). 예: '…: 상형토기와 토우장식토기' → 상형토기, 토우장식토기"""
    t = re.sub(r"\[[^\]]*\]|\([^)]*\)|[<>『』「」\"']", " ", str(title))
    parts = [x.strip() for x in re.split(r"[,:：|·]| - | – ", t) if x.strip()]
    words = []
    for part in reversed(parts):
        for w in re.findall(r"[가-힣A-Za-z0-9]{2,}", part):
            w = JOSA.sub("", w) if len(w) > 3 else w
            if len(w) >= 2 and not re.fullmatch(r"\d+년?", w) and w not in words and w not in ("특별전", "이야기", "특별한", "신비로운", "영원한", "우리", "그", "의미", "기념"):
                words.append(w)
    return sorted(words, key=len, reverse=True)[:3]


def _emuseum_pick(items: list[dict]) -> dict:
    for it in items:
        if str(it.get("glsv")) != "1" or "국립중앙박물관" not in str(it.get("museumName2", "")):
            continue
        u = it.get("imgThumUriM") or it.get("imgThumUriL") or it.get("imgUri") or ""
        m = re.search(r"serviceKey=([A-Za-z0-9%+/=]{8,120})&imageId=([A-Za-z0-9%+/=]{8,400})", u)
        if m:
            return {"image": f"emuseum:{m.group(1)}~{m.group(2)}", "image_source": f"관련 유물 「{str(it.get('nameKr') or it.get('name') or '')[:30]}」 · 국립중앙박물관 e뮤지엄(공공누리 제1유형)"}
    return {}


def emuseum(key: str, title: str, s, e) -> dict:
    k = _keys().get("EMUSEUM_SERVICE_KEY")
    if not k or key != "NMK":
        return {}
    for w in _keywords(title):
        url = "https://www.emuseum.go.kr/openapi/relic/list?" + urllib.parse.urlencode({"serviceKey": urllib.parse.unquote(k), "name": w, "numOfRows": 20})
        d = json.loads(_get(url, accept="application/json"))
        if str(d.get("resultCode")) != "0000":
            raise OSError(f"emuseum {d.get('resultCode')}")   # 키 미등록 등: 캐시하지 않고 다음에 다시 시도
        got = _emuseum_pick(d.get("list") or [])
        if got:
            return got
    return {}


def lookup(key: str, title: str, s, e, kind: str | None = None) -> dict:
    """파일에 없던 사례 하나를 공개 API에서 찾는다. 캐시(못 찾은 결과 포함) → 서울 문화행사 → (공연이면) KOPIS."""
    if os.getenv("WHATIF_CASE_LIVE", "1") == "0":
        return {}
    f = _cache("case", f"{key}|{title}|{str(s)[:10]}|{str(e)[:10]}")
    if f.exists() and (key != "NMK" or __import__("time").time() - f.stat().st_mtime < 12 * 3600):
        try:
            return json.loads(f.read_text(encoding="utf-8"))
        except Exception:  # noqa: BLE001
            pass
    out, failed = {}, False
    for fn in ((seoul, kopis) if kind != "전시" else (seoul, emuseum)):
        try:
            got = fn(key, title, s, e)
        except Exception:  # noqa: BLE001  — 시간 초과·접속 실패는 이번엔 건너뛰고 캐시하지 않음(다음에 다시 시도)
            failed = True; continue
        for k_, v in got.items():
            if k_ == "info":
                out.setdefault("info", {}).update({a: b for a, b in v.items() if a not in out.get("info", {})})
            else:
                out.setdefault(k_, v)
        if "image" in out:
            break
    if not failed or out:
        try:
            f.write_text(json.dumps(out, ensure_ascii=False), encoding="utf-8")
        except Exception:  # noqa: BLE001
            pass
    return out
