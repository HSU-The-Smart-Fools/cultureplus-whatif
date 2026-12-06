"""기획안 → 채택 모델 22개 변수. 학습(E177)과 같은 정의: 장소·테마·시간대(범주 번호), 진행기간, 시작월, 유료, 인지도,
LG 시설×월 프로필 14개(없으면 시설 연평균), 운영일수."""
from __future__ import annotations

import re
from datetime import date, timedelta
from functools import lru_cache

import numpy as np
import pandas as pd

from .. import config as C
from .catalog import meta

DAYS = ["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"]
# 자동 라벨(event_type) → 학습 테마 (E173 어댑터와 같음)
THEME = {"클래식": "클래식·국악", "국악": "클래식·국악", "독주/독창회": "클래식·국악", "콘서트": "대중음악", "연극": "연극·뮤지컬",
         "뮤지컬/오페라": "연극·뮤지컬", "무용": "무용", "교육/체험": "교육·체험", "기타": "공연(장르 미확인)"}
EXH_THEME = {"개인전": "개인전(매체 미확인)", "아트페어·미술제": "아트페어·미술제"}
# 기획자가 고른 유형(프론트 선택 상자·백엔드 ai_options.genre) → (학습 테마, 행사 종류). 학습 데이터 테마 13개와 같음
GENRES = {"클래식": ("클래식·국악", "공연"), "독주·독창회": ("클래식·국악", "공연"), "국악": ("클래식·국악", "공연"),
          "대중음악·콘서트": ("대중음악", "공연"), "연극": ("연극·뮤지컬", "공연"), "뮤지컬·오페라": ("연극·뮤지컬", "공연"),
          "무용·발레": ("무용", "공연"), "기타 공연": ("공연(장르 미확인)", "공연"),
          "단체전·기획전": ("단체전·기획전", "전시"), "개인전(회화)": ("개인전(회화)", "전시"), "개인전(공예·디자인)": ("개인전(공예·디자인)", "전시"),
          "개인전(서예·서각)": ("개인전(서예·서각)", "전시"), "개인전(미디어아트)": ("개인전(미디어아트)", "전시"), "개인전(기타)": ("개인전(매체 미확인)", "전시"),
          "아트페어·미술제": ("아트페어·미술제", "전시"), "교육·체험": ("교육·체험", "교육")}
# 라벨이 없을 때: 과거 유사사례 장르 규칙 → 학습 테마
GENRE_THEME = {"클래식 공연": "클래식·국악", "국악·전통 공연": "클래식·국악", "연극": "연극·뮤지컬", "뮤지컬": "연극·뮤지컬", "오페라": "연극·뮤지컬",
               "무용·발레": "무용", "대중음악·기타 공연": "대중음악", "어린이·가족 공연": "공연(장르 미확인)", "기타 공연": "공연(장르 미확인)"}


@lru_cache(maxsize=1)
def profile() -> pd.DataFrame:
    return pd.read_parquet(C.DATA / "lgu_adopted_profile.parquet")


def time_slot(text: str | None, kind: str) -> tuple[str, str]:
    """'19:30~21:30' → 오전/오후/오전·오후 (E173 slot 규칙). 없으면 학습 다수값(공연 오후, 전시 오전·오후)."""
    if kind == "전시":
        return "오전·오후", "전시는 운영 시간 전체(오전·오후)로 계산"
    m = re.findall(r"(\d{1,2})\s*:\s*\d{2}", text or "")
    if len(m) >= 2:
        s, e = int(m[0]), int(m[1])
        return ("오전·오후" if s < 12 and e >= 14 else "오전" if s < 12 else "오후"), "입력한 운영 시간"
    if len(m) == 1:
        return ("오전" if int(m[0]) < 12 else "오후"), "입력한 시작 시각"
    return "오후", "운영 시간이 없어 공연 대부분의 시간대(오후)로 계산"


def operating_days(start: str, end: str, days_of_week: list[str], closed_dates: list[str]) -> list[str]:
    d0, d1 = date.fromisoformat(start), date.fromisoformat(end)
    closed = set(closed_dates or [])
    return [str(d0 + timedelta(k)) for k in range((d1 - d0).days + 1)
            if DAYS[(d0 + timedelta(k)).weekday()] in days_of_week and str(d0 + timedelta(k)) not in closed]


def lg_profile(fid: str, month: int) -> list[float]:
    P = profile(); cols = meta()["lg_profile_columns"]; p = P[(P.kind == "model_profile") & (P.fid == str(fid))]
    row = p[p.month == month]
    if not len(row):
        row = p[p.month == 0]
    return [float(row[c].iloc[0]) if len(row) and pd.notna(row[c].iloc[0]) else float("nan") for c in cols]


def row(venue: dict, theme: str, slot: str, start: str, end: str, paid: int, recognition: int, op_days: int) -> list[float]:
    M = meta(); cats = M["cats"]
    code = lambda c, v: float(cats[c].index(v)) if v in cats[c] else float("nan")  # noqa: E731
    d0, d1 = date.fromisoformat(start), date.fromisoformat(end)
    vals = {"장소": code("장소", venue["model_place"]), "테마": code("테마", theme), "시간대": code("시간대", slot),
            "진행기간": float((d1 - d0).days + 1), "시작월": float(d0.month), "유료": float(paid), "인지도": float(recognition),
            "운영일수": float(op_days)}
    lg = dict(zip(M["lg_profile_columns"], lg_profile(venue["lg_facility_id"], d0.month)))
    return [vals.get(c, lg.get(c, float("nan"))) for c in M["columns"]]


def months(start: str, end: str) -> list[int]:
    return sorted({d.month for d in pd.date_range(start, end)})


def nan_to_none(X: list[list[float]]) -> list[list[float | None]]:
    return [[None if (isinstance(v, float) and np.isnan(v)) else v for v in r] for r in X]
