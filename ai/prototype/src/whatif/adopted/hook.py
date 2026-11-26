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
    from . import features as F
    block = {"version": VERSION, "facility": NAME[key], "facility_key": key, "kind": KIND[key],
             "rule": "수치 모델은 2025 자료만 학습, 직전 해 실제 수준은 입력으로만 사용(다른 해 실제로 검증한 방식)", "features": {}, "errors": []}
    out["adopted"] = block
    per = (out.get("parsed_input") or {}).get("period") or {}
    if per.get("status") != "OK":
        block["status"] = "INVALID_PERIOD"; return out
    s, e = pd.Timestamp(per["start_date"]), pd.Timestamp(per["end_date"])
    plan = out.get("plan") or {}
    dow = [WD[d] for d in plan.get("days_of_week") or [] if d in WD] or list(range(7))
    closed = set(pd.to_datetime(plan.get("closed_dates") or []))
    open_filter = lambda idx: pd.DatetimeIndex([d for d in idx if d.weekday() in dow and d not in closed])  # noqa: E731
    days = open_filter(pd.date_range(s, e))
    if not len(days):
        block["status"] = "NO_OPEN_DAYS"; return out
    venue = venue or _venue_from(facility)
    goal = ((out.get("parsed_input") or {}).get("goal") or {}).get("goal_visitors")
    f = block["features"]

    def safe(name, fn):
        try:
            return fn()
        except Exception as ex:  # noqa: BLE001
            block["errors"].append({"feature": name, "error": f"{type(ex).__name__}: {str(ex)[:200]}"})
            return None

    res = safe("expected_visitors", lambda: F.expected(key, s, e, days))
    if res:
        f["expected_visitors"], p = res
        f["busy_days"] = safe("busy_days", lambda: F.busy(key, p))
        f["duration_compare"] = safe("duration_compare", lambda: F.duration(key, s, e, float(p.sum()), open_filter))
        pr = safe("program_participants", lambda: F.participants(key, program_name, venue, s, e, n_sessions, float(p.sum())))
        if pr:
            f["program_participants"], f["attendance_ratio"] = pr
        f["goal_level"] = safe("goal_level", lambda: F.goal_level(key, float(p.sum()), goal, f["expected_visitors"].get("last_year_same_period")))
        f["in_season_update"] = safe("in_season_update", lambda: F.in_season(key, s, e, p))
    R = safe("region", F.region)
    months = sorted(set(days.month))
    if R is not None:
        f["promotion_districts"] = safe("promotion_districts", lambda: R.promotion(key, months))
        f["region_distribution"] = safe("region_distribution", lambda: R.distribution(key))
    else:
        block["errors"].append({"feature": "region", "error": "LG U+ 거주지 집계 또는 좌표 파일 없음"})
    if interview and os.getenv("WHATIF_ADOPTED_INTERVIEW", "0") != "1":
        block["interview_v3"] = {"status": "DISABLED", "reason_code": "NOT_ENABLED",
                                "reason": "WHATIF_ADOPTED_INTERVIEW=1 이면 켜짐(기본 꺼짐: 기존 가상인터뷰 대기 시간 보호, 켜면 LLM 호출 약 20회·7초 추가)"}
    elif interview:
        from . import interview_v3 as V
        block["interview_v3"] = safe("interview_v3", lambda: V.run(key, program_name or "신규 프로그램", s, e, venue,
                                                                  plan.get("description"), months, k=min(6, max(4, n_personas))))
    block["excluded_features"] = F.EXCLUDED
    block["status"] = "OK" if not block["errors"] else "PARTIAL"
    return out
