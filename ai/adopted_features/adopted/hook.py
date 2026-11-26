"""서비스 응답에 채택 기능 블록(`result["adopted"]`)을 더한다. 기존 필드·상태는 바꾸지 않는다. 어떤 오류도 서비스 응답을 깨지 않는다."""
from __future__ import annotations

import os
import re
import unicodedata

import pandas as pd

from .facmodel import KIND, NAME, NMK, SAC

VERSION = "adopted-2026-11-26"
NMK_NAMES = ["국립중앙박물관", "중앙박물관", "국중박"]
SAC_NAMES = ["예술의전당", "예술의 전당", "오페라극장", "CJ토월극장", "토월극장", "자유소극장", "콘서트홀", "IBK기업은행챔버홀", "IBK챔버홀", "리사이틀홀"]
SAC_EXCLUDE = ["한가람", "디자인미술관", "서예박물관", "서울서예박물관", "인춘아트홀"]
WD = {"MON": 0, "TUE": 1, "WED": 2, "THU": 3, "FRI": 4, "SAT": 5, "SUN": 6}


def _k(t):
    return re.sub(r"\s", "", unicodedata.normalize("NFKC", t or ""))


def parse_adopted_facility(text: str) -> str | None:
    t = _k(text)
    if any(_k(x) in t for x in SAC_EXCLUDE):
        return None
    if any(_k(x) in t for x in NMK_NAMES) and "한글" not in t:
        return NMK
    if any(_k(x) in t for x in SAC_NAMES):
        return SAC
    return None


def _venue_from(text: str) -> str | None:
    for v in SAC_NAMES[2:]:
        if _k(v) in _k(text):
            return v
    return None


def attach(out: dict, facility: str, program_name: str | None = None, interview: bool = False, venue: str | None = None,
           n_sessions: int | None = None, n_personas: int = 8) -> dict:
    """out: service.run 결과(수정됨). 지원 시설이 아니면 아무것도 하지 않는다."""
    key = parse_adopted_facility(facility or "")
    if key is None:
        return out
    from . import final
    per = (out.get("parsed_input") or {}).get("period") or {}
    if per.get("status") != "OK":
        out["adopted"] = {"version": VERSION, "status": "INVALID_PERIOD"}; return out
    plan = out.get("plan") or {}
    dow = [WD[d] for d in plan.get("days_of_week") or [] if d in WD] or list(range(7))
    goal = ((out.get("parsed_input") or {}).get("goal") or {}).get("goal_visitors")
    block = final.build(key, program_name or "신규 프로그램", per["start_date"], per["end_date"], venue=venue or _venue_from(facility), n_sessions=n_sessions,
                        description=plan.get("description"), closed_weekdays=[d for d in range(7) if d not in dow], closed_dates=plan.get("closed_dates"), goal=goal)
    block["version"] = VERSION
    if interview and os.getenv("WHATIF_ADOPTED_INTERVIEW", "0") == "1":   # 가상인터뷰 v3 는 별도 시험 중(기본 꺼짐)
        from . import interview_v3 as V
        try:
            months = sorted({d.month for d in pd.date_range(per["start_date"], per["end_date"])})
            block["interview_v3"] = V.run(key, program_name or "신규 프로그램", pd.Timestamp(per["start_date"]), pd.Timestamp(per["end_date"]), venue, plan.get("description"), months, k=min(6, max(4, n_personas)))
        except Exception as ex:  # noqa: BLE001
            block["errors"].append({"feature": "interview_v3", "error": f"{type(ex).__name__}: {str(ex)[:160]}"})
    out["adopted"] = block
    return out
