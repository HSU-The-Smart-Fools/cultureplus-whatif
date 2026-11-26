"""비슷한 과거 프로그램 사례 — 공개 실적 자료에서 찾아 '실제 기록'을 보여 준다 (예측이 아님).

검색(배포 고려: 외부 호출 없이 동작, 장르 판단에만 LLM 을 선택적으로 쓸 수 있음)
  1) 후보: 같은 시설, 기획안 시작 전에 끝난 프로그램. 예술의전당은 같은 종류(공연/전시).
  2) 점수(3년보다 오래된 사례는 해마다 −0.02, 최대 −0.2) = 제목·설명 글자 유사도(문자 2~3글자 조각, TF-IDF 코사인) 0.35 + 같은 장르 0.25 + 같은 계절(시작 월 차이) 0.15
           + 기간 길이 비슷 0.10 + 같은 공간 0.10 + 회차 규모 비슷 0.05, 같은 작품 재공연(제목 같음) +0.30, 코로나 기간 −0.15
  3) 이유(같은 공간·같은 장르·같은 계절·같은 작품·기간 비슷)를 함께 돌려준다.
'같은 시기 사례': 같은 시설에서 지난해들 같은 달·날짜 범위에 열렸던 프로그램(시설 방문 환경 맥락).
돌려주는 값은 모두 공개 자료의 실제 기록(제목·공간·기간·회차·관람객·같은 기간 시설 전체)과 출처.
"""
from __future__ import annotations

import re
import unicodedata
from functools import lru_cache

import numpy as np
import pandas as pd

from .paths import AD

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
    c = pd.read_parquet(AD / "program_catalog.parquet")
    c["start"], c["end"] = pd.to_datetime(c.start), pd.to_datetime(c.end)
    return c


@lru_cache(maxsize=4)
def _vectorizer(key: str, kind: str):
    from sklearn.feature_extraction.text import TfidfVectorizer
    c = catalog(); c = c[(c.facility_key == key) & (c.kind == kind)]
    v = TfidfVectorizer(analyzer="char_wb", ngram_range=(2, 3), min_df=1, sublinear_tf=True).fit(c.title.astype(str) + " " + c.genre.astype(str))
    return v


def _vkey(v) -> str:
    return re.sub(r"\s|예술의전당", "", str(v or ""))


def _vmatch(col: pd.Series, venue: str) -> pd.Series:
    """'자유소극장' 처럼 짧게 입력해도 '예술의전당 자유소극장' 과 같은 공간으로 본다."""
    k = _vkey(venue); return col.astype(str).map(_vkey).str.contains(re.escape(k)) if k else pd.Series(False, index=col.index)


def _month_gap(a: pd.Series, m: int) -> pd.Series:
    d = (a - m).abs(); return np.minimum(d, 12 - d)


def find(key: str, kind: str, title: str, start, end, description: str | None = None, venue: str | None = None,
         n_sessions: int | None = None, genre: str | None = None, k: int = 5, llm_genre=None) -> dict:
    """llm_genre: 선택. (text, kind) -> 장르 를 돌려주는 함수(LLM 등). 없으면 제목 규칙."""
    s, e = pd.Timestamp(start), pd.Timestamp(end)
    c = catalog(); cand = c[(c.facility_key == key) & (c.kind == kind) & (c.end < s)].copy()
    if not len(cand):
        return {"status": "NO_CASES", "reason": "같은 시설·종류에서 기획안 시작 전에 끝난 프로그램이 없습니다."}
    text = f"{title} {description or ''}"
    known = c[(c.facility_key == key) & (c.nt == norm_title(title))]          # 같은 작품이 이전에 있었으면 그 장르
    g = genre or (llm_genre(text, kind) if llm_genre else None) or (known.genre.iloc[-1] if len(known) else None) or classify_genre(text, kind, venue)
    v = _vectorizer(key, kind)
    q = v.transform([f"{title} {g}"]); X = v.transform(cand.title.astype(str) + " " + cand.genre.astype(str))
    cos = (X @ q.T).toarray().ravel()
    dur = (e - s).days + 1; cdur = (cand.end - cand.start).dt.days + 1
    same_work = cand.nt == norm_title(title)
    mg = _month_gap(cand.start.dt.month, s.month)
    sc = (0.35 * cos + 0.25 * (cand.genre == g) + 0.15 * (1 - mg / 6) + 0.10 * np.exp(-np.abs(np.log(cdur / dur)))
          + 0.10 * (_vmatch(cand.venue, venue) if venue else 0) + 0.30 * same_work - 0.15 * cand.covid_period
          - np.minimum(0.2, 0.02 * np.maximum(0, (s - cand.end).dt.days / 365 - 3)))      # 3년보다 오래된 사례는 조금씩 감점
    if n_sessions and kind == "공연":
        sc = sc + 0.05 * np.exp(-np.abs(np.log((cand.n_sessions.fillna(1) + 1) / (n_sessions + 1))))
    cand = cand.assign(score=sc, text_sim=cos, month_gap=mg, same_work=same_work).sort_values("score", ascending=False)
    top = cand.head(k)
    return {"status": "OK", "query_genre": g, "genre_source": "LLM" if (llm_genre and not genre) else ("입력" if genre else "제목·설명 규칙"),
            "cases": [_case(r, g, venue, dur) for r in top.itertuples()],
            "same_period_cases": same_period(key, kind, s, e, venue),
            "method": "같은 시설·종류, 시작 전에 끝난 프로그램 중 제목·장르·계절·기간·공간·규모가 비슷한 순",
            "note": "과거 실제 기록입니다. 이 기획안의 예상 성과가 아닙니다(유사 사례 실적으로 예측을 보정하는 방법은 검증에서 채택되지 않음)."}


def _case(r, g, venue, dur) -> dict:
    why = []
    if r.same_work:
        why.append("같은 작품(재공연·재전시)")
    if venue and _vkey(venue) in _vkey(r.venue):
        why.append("같은 공간")
    if r.genre == g:
        why.append(f"같은 장르({g})")
    if r.month_gap <= 1:
        why.append("같은 계절(시작 월 ±1)")
    if abs(np.log(((r.end - r.start).days + 1) / dur)) < 0.4:
        why.append("기간 길이 비슷")
    out = {"title": r.title, "venue": r.venue, "start_date": str(r.start.date()), "end_date": str(r.end.date()), "days": int(r.n_days),
           "sessions": int(r.n_sessions) if pd.notna(r.n_sessions) else None, "total_visitors": int(r.total),
           "per_unit": int(r.per_unit), "unit": r.unit, "facility_period_total": int(r.facility_period_total) if pd.notna(r.facility_period_total) else None,
           "share_of_facility_pct": round(r.total / r.facility_period_total * 100, 1) if pd.notna(r.facility_period_total) and r.facility_period_total else None,
           "genre": r.genre, "why_similar": why or ["제목·내용 글자 유사"], "similarity": round(float(r.score), 3), "source": r.source}
    if r.covid_period:
        out["caution"] = "코로나 기간(관람 제한) 실적"
    return out


def same_period(key: str, kind: str, s, e, venue: str | None = None, years: int = 3, k: int = 3) -> list:
    """같은 시설에서 지난 몇 해의 '같은 날짜 범위'와 겹쳤던 프로그램(관람객 많은 순)."""
    c = catalog(); out = []
    for y in range(1, years + 1):
        a, b = s - pd.DateOffset(years=y), e - pd.DateOffset(years=y)
        x = c[(c.facility_key == key) & (c.kind == kind) & (c.start <= b) & (c.end >= a)]
        if venue:
            x2 = x[_vmatch(x.venue, venue)]; x = x2 if len(x2) else x
        for r in x.sort_values("total", ascending=False).head(k).itertuples():
            out.append({"year": int(a.year), "title": r.title, "venue": r.venue, "start_date": str(r.start.date()), "end_date": str(r.end.date()),
                        "total_visitors": int(r.total), "per_unit": int(r.per_unit), "unit": r.unit, "source": r.source})
    return out
