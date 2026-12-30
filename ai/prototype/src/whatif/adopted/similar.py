"""② 비슷한 과거 프로그램 사례 (Demo_pre_test ai/adopted_features/adopted/similar.py 이식, 2026-11-27)

비슷한 과거 프로그램 사례 — 공개 실적 자료에서 찾아 '실제 기록'을 보여 준다 (예측이 아님).

찾는 순서
  1) 후보: 같은 종류(공연/전시)에서 기획안 시작 전에 끝난 프로그램(전시는 국중박 특별전 + 예술의전당 전시, 공연은 예술의전당 공연장 전체).
     기획안과 같은 작품(재공연·재전시)은 뺀다.
  2) 내용이 비슷한 후보 40개: 제목·장르 글자 유사도(문자 2~3글자 조각 TF-IDF) + 같은 장르.
  3) Gemini 로 내용(주제·테마·장르·형식) 유사도 다시 매기기(선택): 기획안 제목·설명과 후보 제목·장르·공간·연도만 보낸다(공개 자료, LG 자료 없음).
     키가 없거나 실패하면 2)의 점수를 그대로 쓴다. 결과는 runtime 캐시에 저장해 같은 요청은 다시 부르지 않는다.
  4) 최종 점수 = 내용 0.55 + 같은 장르 0.15 + 같은 시설 0.08 + 같은 공간 0.07 + 같은 시기(시작 월 ±1) 0.08 + 비슷한 일정(기간 ±30%, 공연은 회차 규모) 0.07
     − 코로나 기간 0.1 − 오래된 사례. 점수로 유사도 3칸(≥0.72 / ≥0.5 / 그 밖)을 정하고, 같은 항목(장르·시설·공간·시기·일정)을 함께 돌려준다.
돌려주는 값은 모두 공개 자료의 실제 기록(제목·공간·기간·회차·관람객·같은 기간 시설 전체)과 출처.
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import unicodedata
import urllib.request
from functools import lru_cache

import numpy as np
import pandas as pd

from .. import config as C
from .label import gemini_call

GENRE_RULES = {
    "공연": [("뮤지컬", r"뮤지컬|musical"), ("오페라", r"오페라|opera"), ("무용·발레", r"발레|무용|댄스|ballet|dance|호두까기"),
             ("국악·전통 공연", r"국악|판소리|가야금|창극|전통|산조|정가"), ("연극", r"연극|극단|희곡|낭독극|소극장"),
             ("어린이·가족 공연", r"어린이|가족|키즈|유아|아이와"),
             ("클래식 공연", r"독주회|리사이틀|recital|교향|오케스트라|필하모닉|심포니|협주|실내악|콰르텟|트리오|앙상블|합창|피아노|바이올린|첼로|성악|연주회|음악회|콘서트|concert|symphony|orchestra"),
             ("대중음악·기타 공연", r"재즈|팝|밴드|가수|토크|쇼|마술|일루션")],
    "전시": [("서양 미술 전시", r"인상주의|모더니즘|르네상스|명화|유럽|비엔나|합스부르크|내셔널갤러리|미술관 소장|고흐|모네|피카소"),
             ("한국·아시아 전통 유물 전시", r"조선|고려|신라|백제|가야|삼국|청자|백자|토기|의궤|불교|왕실|서예|유물|문화재|칠기|탕평"),
             ("세계 문화 전시", r"인도|이집트|오세아니아|인디언|아메리카|아프리카|중국|일본|몽골|세계|스투파"),
             ("사진·디자인 전시", r"사진|디자인|포스터|건축|패션"), ("현대 미술 전시", r"현대|미디어|아트|작가|개인전|컨템포러리")],
}
GENRES = {k: [g for g, _ in v] + (["기타 공연"] if k == "공연" else ["기타 전시"]) for k, v in GENRE_RULES.items()}


def norm_title(t: str) -> str:
    t = unicodedata.normalize("NFKC", str(t or "")).lower()
    t = re.sub(r"20\d\d|19\d\d|제\s*\d+\s*회|\d+\s*주년|창단|기념|시즌\s*\d+|vol\.?\s*\d+|예술의전당|국립중앙박물관|sac|&|＆", " ", t)
    return re.sub(r"[\s<>《》〈〉()\[\]\"'`·:,.\-_~!?「」『』“”‘’|/]+", "", t)


SPACE_DEFAULT = [("자유소극장", "연극"), ("토월", "연극"), ("오페라극장", "오페라"), ("콘서트홀", "클래식 공연"), ("리사이틀홀", "클래식 공연"),
                 ("챔버홀", "클래식 공연"), ("인춘", "클래식 공연")]


def classify_genre(text: str, kind: str, venue: str | None = None) -> str:
    """제목·설명 단어 규칙 → 없으면 공간의 주된 장르(예: 자유소극장=연극, 콘서트홀=클래식) → 없으면 기타."""
    t = unicodedata.normalize("NFKC", str(text or "")).lower()
    for g, pat in GENRE_RULES.get(kind, []):
        if re.search(pat, t):
            return g
    for sp, g in SPACE_DEFAULT if kind == "공연" else []:
        if venue and sp in str(venue):
            return g
    return "기타 공연" if kind == "공연" else "기타 전시"


@lru_cache(maxsize=1)
def catalog() -> pd.DataFrame:
    c = pd.read_parquet(C.DATA / "adopted_program_catalog.parquet")
    c["start"], c["end"] = pd.to_datetime(c.start), pd.to_datetime(c.end)
    return c


@lru_cache(maxsize=4)
def _vectorizer(kind: str):
    from sklearn.feature_extraction.text import TfidfVectorizer
    c = catalog(); c = c[c.kind == kind]
    return TfidfVectorizer(analyzer="char_wb", ngram_range=(2, 3), min_df=1, sublinear_tf=True).fit(c.title.astype(str) + " " + c.genre.astype(str))


def _vkey(v) -> str:
    return re.sub(r"\s|예술의전당", "", str(v or ""))


def _vmatch(col: pd.Series, venue: str) -> pd.Series:
    """'자유소극장' 처럼 짧게 입력해도 '예술의전당 자유소극장' 과 같은 공간으로 본다."""
    k = _vkey(venue); return col.astype(str).map(_vkey).str.contains(re.escape(k)) if k else pd.Series(False, index=col.index)


def _month_gap(a: pd.Series, m: int) -> pd.Series:
    d = (a - m).abs(); return np.minimum(d, 12 - d)


# ---------------------------------------------------------------------- Gemini (선택)
def _env_key() -> str | None:
    from .label import _key
    return _key()


def _cache_dir():
    d = C.RUNTIME / "similar_llm_cache"
    d.mkdir(parents=True, exist_ok=True); return d


SYSTEM = ("너는 문화시설 기획 담당자를 돕는다. 새 기획안과 과거 프로그램 목록을 받아, 각 과거 프로그램이 새 기획안과 내용(주제·장르·형식·관객층)이 "
          "얼마나 비슷한지 0~10 정수로 매긴다. 같은 작품의 재공연 여부는 판단하지 않는다(이미 제외됨). 장소·시기·기간은 점수에 넣지 않는다. "
          "reason 은 무엇이 비슷한지 12자 이내 한국어 명사구(예: '창작 연극', '조선 왕실 유물'). 목록에 없는 프로그램을 만들지 않는다. "
          "JSON 만 출력: {\"query_genre\": 장르목록 중 하나, \"items\": [{\"id\": 정수, \"score\": 0~10, \"reason\": 문자열}]}")


def gemini_rerank(title: str, description: str | None, kind: str, cands: pd.DataFrame, timeout: float = 45.0) -> dict | None:
    """후보별 내용 유사도(0~1)와 이유. 키가 없거나 실패하면 None (규칙 점수를 그대로 씀)."""
    if os.getenv("WHATIF_SIMILAR_LLM", "1") == "0" or not _env_key():
        return None
    model = os.getenv("WHATIF_SIMILAR_MODEL") or os.getenv("WHATIF_GEMINI_MODEL", "gemini-3.5-flash-lite")
    rows = [{"id": i, "title": str(r.title)[:80], "genre": r.genre, "venue": str(r.venue), "year": int(r.start.year)} for i, r in enumerate(cands.itertuples())]
    user = json.dumps({"new_plan": {"kind": kind, "title": title[:100], "description": (description or "")[:600]},
                       "genre_list": GENRES[kind], "past_programs": rows}, ensure_ascii=False)
    h = hashlib.sha256((model + SYSTEM + user).encode()).hexdigest()[:24]; f = _cache_dir() / f"{h}.json"
    if f.exists():
        try:
            return json.loads(f.read_text(encoding="utf-8"))
        except Exception:  # noqa: BLE001
            pass
    body = {"systemInstruction": {"parts": [{"text": SYSTEM}]}, "contents": [{"role": "user", "parts": [{"text": user}]}],
            "generationConfig": {"temperature": 0, "responseMimeType": "application/json"}}
    try:
        r = gemini_call(model, body, timeout)
        txt = r["candidates"][0]["content"]["parts"][0]["text"]
        m = re.search(r"\{.*\}", txt, re.S); o = json.loads(m.group(0) if m else txt)
    except Exception:  # noqa: BLE001
        return None
    items = {}
    for it in o.get("items") or []:
        try:
            i = int(it["id"]); s = float(it["score"])
        except (KeyError, TypeError, ValueError):
            continue
        if 0 <= i < len(cands) and 0 <= s <= 10:
            items[i] = {"score": s / 10, "reason": re.sub(r"[^\w가-힣·\s/()-]", "", str(it.get("reason") or ""))[:20].strip()}
    if len(items) < max(3, len(cands) // 2):          # 절반 넘게 빠지면 쓰지 않음
        return None
    g = o.get("query_genre") if o.get("query_genre") in GENRES[kind] else None
    res = {"model": model, "query_genre": g, "items": {str(k): v for k, v in items.items()}}
    try:
        f.write_text(json.dumps(res, ensure_ascii=False), encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass
    return res


# ---------------------------------------------------------------------- 찾기
FAC_NAME = {"NMK": "국립중앙박물관", "SAC": "예술의전당", "SEJONG": "세종문화회관"}
# 최종 점수 가중치: 내용(주제·테마·장르·형식, Gemini 또는 규칙) 이 가장 크고, 시설·공간·시기·일정은 작은 가산점
W = {"content": 0.55, "genre": 0.15, "facility": 0.08, "venue": 0.07, "period": 0.08, "schedule": 0.07}
LEVEL_CUT = (0.72, 0.5)           # 유사도 3칸: 점수 ≥0.72 → 3칸, ≥0.5 → 2칸, 그 밖 → 1칸


def find(key: str, kind: str, title: str, start, end, description: str | None = None, venue: str | None = None,
         n_sessions: int | None = None, genre: str | None = None, k: int = 6, use_llm: bool = True, n_pool: int = 40) -> dict:
    """후보: 같은 종류(공연/전시)의 두 시설 프로그램 전체(전시는 국중박 특별전 + 예술의전당 전시, 공연은 예술의전당 공연장 전체)."""
    s, e = pd.Timestamp(start), pd.Timestamp(end)
    c = catalog(); nt = norm_title(title)
    cand = c[(c.kind == kind) & (c.end < s) & (c.nt != nt)].copy()      # 같은 작품(재공연·재전시) 제외
    if not len(cand):
        return {"status": "NO_CASES", "reason": "기획안 시작 전에 끝난 같은 종류의 다른 프로그램이 없습니다."}
    text = f"{title} {description or ''}"
    known = c[(c.facility_key == key) & (c.nt == nt)]
    g = genre or (known.genre.iloc[-1] if len(known) else None) or classify_genre(text, kind, venue)
    v = _vectorizer(kind)
    cos = (v.transform(cand.title.astype(str) + " " + cand.genre.astype(str)) @ v.transform([f"{text} {g}"]).T).toarray().ravel()
    age = np.minimum(0.2, 0.02 * np.maximum(0, (s - cand.end).dt.days / 365 - 3))
    cand["content_rule"] = 0.6 * cos + 0.4 * (cand.genre == g) - 0.1 * cand.covid_period - age
    pool = cand.sort_values("content_rule", ascending=False).head(n_pool).copy()
    llm = gemini_rerank(title, description, kind, pool) if use_llm else None
    if llm:
        if not genre and llm.get("query_genre"):
            g = llm["query_genre"]
        pool["content"] = [llm["items"].get(str(i), {}).get("score", np.nan) for i in range(len(pool))]
        pool["content_reason"] = [llm["items"].get(str(i), {}).get("reason", "") for i in range(len(pool))]
        pool = pool[pool.content.notna()]
    else:
        rng = pool.content_rule.max() - pool.content_rule.min()
        pool["content"] = (pool.content_rule - pool.content_rule.min()) / (rng or 1)
        pool["content_reason"] = ""
    dur = (e - s).days + 1; cdur = (pool.end - pool.start).dt.days + 1
    pool["m_genre"] = pool.genre == g
    pool["m_facility"] = pool.facility_key == key
    pool["m_venue"] = (_vmatch(pool.venue, venue) & pool.m_facility) if venue else False
    pool["m_period"] = _month_gap(pool.start.dt.month, s.month) <= 1
    sched = np.abs(np.log(cdur / dur)) <= np.log(1.3)
    if n_sessions and kind == "공연":
        sched = sched & (np.abs(np.log((pool.n_sessions.fillna(1) + 1) / (n_sessions + 1))) <= np.log(1.5))
    pool["m_schedule"] = sched
    pool["score"] = (W["content"] * pool.content + W["genre"] * pool.m_genre + W["facility"] * pool.m_facility + W["venue"] * pool.m_venue
                     + W["period"] * pool.m_period + W["schedule"] * pool.m_schedule - 0.1 * pool.covid_period - age.reindex(pool.index))
    pool["level"] = np.where(pool.score >= LEVEL_CUT[0], 3, np.where(pool.score >= LEVEL_CUT[1], 2, 1))
    pool = pool.sort_values("score", ascending=False)
    keep, seen = [], []                     # 같은 프로그램이 공간 이름만 달리 두 번 기록된 경우(제목 같고 기간 겹침) 하나만
    for i, r in pool.iterrows():
        if any(r.nt == t and r.start <= b and r.end >= a for t, a, b in seen):
            continue
        keep.append(i); seen.append((r.nt, r.start, r.end))
    pool = pool.loc[keep]
    top = pool.head(k)
    return {"status": "OK", "query_genre": g, "content_method": f"Gemini 내용 유사도({llm['model']})" if llm else "제목·장르 규칙(Gemini 미사용)",
            "cases": _cases(top, g),
            "match_summary": {"compared": int(len(pool)), "by_level": {f"유사도 {lv}칸": int((pool.level == lv).sum()) for lv in (3, 2, 1)},
                              "excluded_same_work": int(((c.kind == kind) & (c.end < s) & (c.nt == nt)).sum())},
            "weights": W,
            "method": "같은 종류의 과거 프로그램 중 주제·테마·장르(내용)를 가장 크게 보고, 같은 시설·공간·시기·일정을 조금 더해 정렬",
            "note": "과거 실제 기록입니다. 이 기획안의 예상 성과가 아닙니다."}



# ---------------------------------------------------------------------- 사례 공개 정보(2026-11-28)
# 서울시 문화행사 정보(OA-15486, 공공누리 제1유형) · KOPIS 공연 상세(공연예술통합전산망 Open API)에서 소개·출연·대상·요금과 대표 이미지 번호를 찾는다.
# 이미지는 백엔드가 웹 주소를 거절하므로 'seoul:파일번호' / 'kopis:파일명' 표식으로만 넘기고, 화면이 허용된 출처 주소로 조립한다.
_nt2 = lambda t: re.sub(r"[^0-9a-z가-힣]", "", unicodedata.normalize("NFKC", str(t or "")).lower())  # noqa: E731


@lru_cache(maxsize=1)
def _pub(name: str):
    p = C.DATA / name
    return pd.read_parquet(p) if p.exists() else None


def _pick(df, key: str, title: str, s, e):
    if df is None or not len(df):
        return None
    nt = _nt2(title); d = df[(df.fac == key) & (df.start <= e + pd.Timedelta(days=3)) & (df.end.fillna(df.start) >= s - pd.Timedelta(days=3))]
    if not len(d):
        return None
    same = d[d.nt == nt]
    if len(same):
        return same.iloc[0]
    part = d[d.nt.map(lambda x: len(nt) >= 6 and len(x) >= 6 and (nt in x or x in nt))]
    return part.iloc[0] if len(part) else None


def _IMAGES_ON() -> bool:
    """사례 이미지(파일의 이미지 번호 + 공개 API 실시간 조회). 2026-11-29 화면에서 이미지를 빼면서 기본 꺼짐 → 외부 호출(KOPIS·서울·e뮤지엄) 없음.
    다시 쓰려면 WHATIF_CASE_IMAGES=1."""
    return os.getenv("WHATIF_CASE_IMAGES", "0") == "1"


def case_info(key: str, title: str, s, e, kind: str | None = None) -> dict:
    out = {}
    r = _pick(_pub("adopted_seoul_events.parquet"), key, title, s, e)
    if r is not None:
        out["info"] = {k: v for k, v in {"소개": r.intro, "출연": r.cast, "관람 대상": r.target, "요금": r.fee}.items() if isinstance(v, str) and v.strip()}
        out["info_source"] = "서울문화포털"
        if _IMAGES_ON() and isinstance(r.img, str) and re.fullmatch(r"[0-9a-f]{32}", r.img):
            out["image"] = f"seoul:{r.img}"; out["image_source"] = "서울특별시 서울문화포털(공공누리 제1유형)"
    k = _pick(_pub("adopted_kopis_cases.parquet"), key, title, s, e)
    if k is not None:
        info = out.setdefault("info", {})
        for lab, col in (("출연", "cast"), ("요금", "price"), ("관람 연령", "age"), ("공연 시간", "runtime"), ("기획·제작", "producer"), ("소개", "story")):
            v = getattr(k, col, None)
            if isinstance(v, str) and v.strip() and lab not in info:
                info[lab] = v.strip()[:300]
        out["info_source"] = " · ".join(x for x in (out.get("info_source"), "KOPIS") if x)
        if _IMAGES_ON() and "image" not in out and isinstance(k.poster, str) and re.fullmatch(r"[A-Za-z0-9_.-]{5,80}", k.poster):
            out["image"] = f"kopis:{k.poster}"; out["image_source"] = "공연예술통합전산망(KOPIS)"
    if _IMAGES_ON() and "image" not in out:   # 미리 받아 둔 파일에 없으면 그때 공개 API에서 찾음(캐시) — live_cases
        from . import live_cases
        got = live_cases.lookup(key, title, s, e, kind)
        for k_, v in got.items():
            if k_ == "info":
                info = out.setdefault("info", {}); info.update({a: b for a, b in v.items() if a not in info})
                out["info_source"] = " · ".join(dict.fromkeys(x for x in (out.get("info_source"), got.get("info_source")) if x))
            elif k_ != "info_source":
                out.setdefault(k_, v)
    return out

def _cases(top, g) -> list[dict]:
    """사례 여러 건을 함께 만든다(파일에 없는 사례의 공개 API 조회가 겹쳐 돌도록)."""
    from concurrent.futures import ThreadPoolExecutor
    rows = list(top.itertuples())
    with ThreadPoolExecutor(max_workers=max(1, min(6, len(rows)))) as ex:
        return list(ex.map(lambda r: _case(r, g), rows))


def _case(r, g) -> dict:
    same = [lbl for f, lbl in [("m_genre", "같은 장르"), ("m_facility", "같은 시설"), ("m_venue", "같은 공간"), ("m_period", "같은 시기"), ("m_schedule", "비슷한 일정")]
            if bool(getattr(r, f))]
    if "같은 공간" in same:
        same.remove("같은 시설")
    out = {"title": r.title, "facility": FAC_NAME[r.facility_key], "venue": r.venue if FAC_NAME[r.facility_key] in str(r.venue) else f"{FAC_NAME[r.facility_key]} {r.venue}",
           "start_date": str(r.start.date()), "end_date": str(r.end.date()), "days": int(r.n_days),
           "sessions": int(r.n_sessions) if pd.notna(r.n_sessions) else None, "total_visitors": int(r.total),
           "per_unit": int(r.per_unit), "unit": r.unit, "facility_period_total": int(r.facility_period_total) if pd.notna(r.facility_period_total) else None,
           "share_of_facility_pct": round(r.total / r.facility_period_total * 100, 1) if pd.notna(r.facility_period_total) and r.facility_period_total else None,
           "genre": r.genre, "content_similarity": round(float(max(0.0, r.content)), 2), "content_reason": r.content_reason or None,
           "similarity": round(float(r.score), 3), "sim_level": int(r.level), "same": same, "source": r.source}
    try:
        out.update(case_info(r.facility_key, r.title, r.start, r.end, getattr(r, "kind", None)))
    except Exception:  # noqa: BLE001
        pass
    if r.covid_period:
        out["caution"] = "코로나 기간(관람 제한) 실적"
    elif getattr(r, "data_cut", False):
        out["caution"] = "2025-12-31 자료 마감까지만 집계"
    return out


# ---------------------------------------------------------------------- 사례 해설(2026-11-28)
EXPLAIN_SYS = ("너는 공공 문화시설의 기획 담당자를 돕는 선임 기획자다. 과거 프로그램 기록(제목·공간·기간·회차·결과 판정)과 "
               "공개 자료(소개·출연·관람 대상·요금·관람 연령)와 네이버 블로그·뉴스 검색 결과(web_search: 제목·요약)를 받아, 각 사례를 문화기획자가 바로 참고할 수 있게 정리한다. "
               "operation: 운영 특징(시기·기간·회차·요금·공간 규모 등 운영 방식), audience: 관객 특징(관람 대상·연령·누가 찾았을지), "
               "factors: 관람객이 많았다면 흥행 요소(출연자·작품의 인지도, 시기, 주제의 화제성 등), 적었다면 관객이 적었던 이유, "
               "subject: 어떤 주제·내용의 전시/공연이었는지(무엇을 보여 주거나 연주했는지), takeaway: 새 기획안이 이 사례에서 가져다 쓸 점. 마지막으로 advice: 사례들을 종합해 새 기획안이 검토할 방향 2~3개(각각 '무엇을 어떻게' 하라는 구체적 권고 한 문장).  기록·공개 자료·검색 결과에 있는 사실과, 출연자·작품에 대해 널리 알려진 사실만 쓴다. 검색 결과가 다른 행사(같은 이름의 다른 해·다른 장소)로 보이면 쓰지 않는다. "
               "모르는 것은 추측하지 말고 기록으로 알 수 있는 범위에서만 쓴다. 관람객 수·배수·비율 같은 숫자는 쓰지 않는다(결과는 result 판정을 그대로 따른다). 개발·통계 용어(모델, 데이터셋, 중앙값 등) 대신 '비슷한 프로그램 평균' 같은 쉬운 말을 쓴다. "
               "문장은 '~습니다'체, 각 항목 한두 문장. JSON 만 출력: {\"items\": [{\"id\": 정수, \"subject\": 문자열, \"operation\": 문자열, \"audience\": 문자열, \"factors\": 문자열, \"takeaway\": 문자열}], \"advice\": [문자열]}")


def explain(cases: list[dict], plan: dict, timeout: float = 50.0) -> dict | None:
    """사례별 흥행·저조 이유와 이번 기획 참고 사항(Gemini). 실패하면 None — 화면은 규칙 문장을 쓴다."""
    if not cases or os.getenv("WHATIF_SIMILAR_LLM", "1") == "0" or not _env_key():
        return None
    vals = sorted(c["per_unit"] for c in cases if c.get("per_unit"))
    med = vals[len(vals) // 2] if vals else None
    model = os.getenv("WHATIF_SIMILAR_MODEL") or os.getenv("WHATIF_GEMINI_MODEL", "gemini-3.5-flash-lite")
    def result(c):   # 배수 숫자를 주면 AI 가 '3배' 같은 틀린 숫자를 만든다(2026-11-28 확인) → 판정 문구만 준다
        if not med or not c.get("per_unit"):
            return "판정 불가"
        r = c["per_unit"] / med
        return "비슷한 프로그램들보다 관객이 많았음(흥행)" if r >= 1.3 else "비슷한 프로그램들보다 관객이 적었음" if r <= 0.7 else "비슷한 프로그램들과 비슷한 수준"
    # 네이버 블로그·뉴스 검색(2026-11-28): 사례마다 뉴스 2 + 블로그 2건의 제목·요약을 근거로 함께 준다
    from concurrent.futures import ThreadPoolExecutor
    from . import naver
    with ThreadPoolExecutor(4) as ex:
        webs = list(ex.map(lambda c: naver.case_snippets(c["title"], c.get("facility") or "", str(c["start_date"])[:4]), cases))
    for c, w in zip(cases, webs):
        c["web_count"] = len(w)
    rows = [{"id": i, "title": c["title"][:80], "venue": c["venue"], "period": f"{c['start_date']}~{c['end_date']}", "days": c["days"], "sessions": c.get("sessions"),
             "result": result(c), "genre": c.get("genre"), "similar_point": c.get("content_reason"), "public_info": c.get("info"),
             "web_search": [{k: x[k] for k in ("kind", "title", "text")} for x in webs[i]]} for i, c in enumerate(cases)]
    user = json.dumps({"new_plan": plan, "cases": rows}, ensure_ascii=False)
    h = hashlib.sha256((model + EXPLAIN_SYS + user).encode()).hexdigest()[:24]; f = _cache_dir() / f"x_{h}.json"
    if f.exists():
        try:
            return json.loads(f.read_text(encoding="utf-8"))
        except Exception:  # noqa: BLE001
            pass
    body = {"systemInstruction": {"parts": [{"text": EXPLAIN_SYS}]}, "contents": [{"role": "user", "parts": [{"text": user}]}],
            "generationConfig": {"temperature": 0.2, "responseMimeType": "application/json"}}
    try:
        r = gemini_call(model, body, timeout)
        txt = r["candidates"][0]["content"]["parts"][0]["text"]
        m = re.search(r"\{.*\}", txt, re.S); o = json.loads(m.group(0) if m else txt)
    except Exception:  # noqa: BLE001
        return None
    cl = lambda t: re.sub(r"https?://\S+|www\.\S+", "", str(t or "")).strip()[:180]  # noqa: E731
    items = {}
    for it in o.get("items") or []:
        try:
            i = int(it["id"])
        except (KeyError, TypeError, ValueError):
            continue
        if 0 <= i < len(cases):
            items[str(i)] = {k: cl(it.get(k)) for k in ("subject", "operation", "audience", "factors", "takeaway") if it.get(k)}
    res = {"model": model, "median_per_unit": med, "items": items, "advice": [cl(a) for a in (o.get("advice") or []) if isinstance(a, str) and a.strip()][:3]}
    try:
        f.write_text(json.dumps(res, ensure_ascii=False), encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass
    return res
