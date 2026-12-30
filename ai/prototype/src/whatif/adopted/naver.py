"""NAVER API HUB 검색(블로그·뉴스) — 과거 유사 사례 해설의 근거 자료(2026-11-28).

키: NAVER_CLIENT_ID / NAVER_CLIENT_SECRET (WHATIF_ENV_FILE 또는 환경변수). 키가 없거나 실패하면 빈 목록(해설은 기록만으로 작성).
보내는 것: 공개 프로그램 제목·시설 이름뿐(LG 자료·사용자 입력 설명은 보내지 않음). 결과는 runtime 캐시에 저장.
반환 문장에서 웹 주소·HTML 태그는 지운다(백엔드가 웹 주소를 거절)."""
from __future__ import annotations

import hashlib
import html
import json
import os
import re
import urllib.parse
import urllib.request

from .. import config as C

HOST = "https://naverapihub.apigw.ntruss.com/search/v1/"


def _keys() -> tuple[str, str] | None:
    k = {n: os.environ.get(n) for n in ("NAVER_CLIENT_ID", "NAVER_CLIENT_SECRET")}
    if not all(k.values()) and C.ENV_FILE.exists():
        for line in C.ENV_FILE.read_text(encoding="utf-8").splitlines():
            n, _, v = line.partition("=")
            if n.strip() in k and v.strip():
                k[n.strip()] = v.strip().strip('"').strip("'")
    return (k["NAVER_CLIENT_ID"], k["NAVER_CLIENT_SECRET"]) if all(k.values()) else None


def _clean(t: str, n: int) -> str:
    t = html.unescape(re.sub(r"<[^>]+>", "", str(t or "")))
    return re.sub(r"https?://\S+|www\.\S+|\s+", " ", t).strip()[:n]


def _year(d: str):
    m = re.search(r"(20\d\d)", str(d)); return int(m.group(1)) if m else None


def search(query: str, kind: str = "blog", display: int = 3, timeout: float = 8.0) -> list[dict]:
    if os.getenv("WHATIF_NAVER_SEARCH", "1") == "0" or kind not in ("blog", "news"):
        return []
    keys = _keys()
    if not keys:
        return []
    d = C.RUNTIME / "naver_cache"; d.mkdir(parents=True, exist_ok=True)
    f = d / (hashlib.sha256(f"{kind}|{display}|{query}".encode()).hexdigest()[:24] + ".json")
    if f.exists():
        try:
            return json.loads(f.read_text(encoding="utf-8"))
        except Exception:  # noqa: BLE001
            pass
    url = HOST + kind + "?" + urllib.parse.urlencode({"query": query, "display": display, "sort": "sim"})
    req = urllib.request.Request(url, headers={"X-NCP-APIGW-API-KEY-ID": keys[0], "X-NCP-APIGW-API-KEY": keys[1]})
    try:
        items = json.loads(urllib.request.urlopen(req, timeout=timeout).read()).get("items") or []
    except Exception:  # noqa: BLE001
        return []
    out = [{"kind": "뉴스" if kind == "news" else "블로그", "title": _clean(i.get("title"), 80), "text": _clean(i.get("description"), 180),
            "year": _year(i.get("postdate") or i.get("pubDate") or "")} for i in items]
    try:
        f.write_text(json.dumps(out, ensure_ascii=False), encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass
    return out


def case_snippets(title: str, place: str, year: str) -> list[dict]:
    """한 사례의 뉴스 2건 + 블로그 2건. 제목의 핵심(쉼표·콜론 앞)에 시설·연도를 붙여 같은 이름의 다른 해·다른 장소 행사와 섞이지 않게 한다."""
    t = re.sub(r"[\[\]()<>『』「」\"']", " ", title).strip()
    core = re.split(r"[,:：|]| - | – ", t)[0].strip()
    core = core if len(core) >= 4 else t
    q = f"{core} {place} {year}".strip()
    toks = [w for w in re.findall(r"[0-9A-Za-z가-힣]{2,}", core)] or [core]
    def related(x):   # 사례 제목 핵심 단어의 절반 이상이 들어간 글만(다른 전시·공연 기사 제외)
        body = (x["title"] + " " + x["text"]).replace(" ", "")
        near = x.get("year") is None or not str(year).isdigit() or abs(x["year"] - int(year)) <= 1   # 사례가 열린 해 ±1년 글만
        return near and sum(w in body for w in toks) >= max(1, (len(toks) + 1) // 2)
    return [x for x in search(q, "news", 10) if related(x)][:2] + [x for x in search(q, "blog", 10) if related(x)][:2]
