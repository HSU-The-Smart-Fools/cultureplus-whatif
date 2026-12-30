"""지원 시설·홀과 모델 메타정보(assets/evidence/adopted_meta.json)."""
from __future__ import annotations

import json
import re
import unicodedata
from functools import lru_cache

from .. import config as C

# 백엔드 OfficialFacilityMapping.KEYS 의 값과 같아야 한다(plan.facility · simulation.facility.id 로 되돌려 보냄)
KEYS = {"SAC": "SAC_예술의전당", "SEJONG": "SEJONG_세종문화회관", "NMK": "NMK_국립중앙박물관"}
NAMES = {"SAC": "예술의전당", "SEJONG": "세종문화회관", "NMK": "국립중앙박물관"}
ALIASES = {"SAC": ["예술의전당", "예술의 전당", "SAC", "Seoul Arts Center"], "SEJONG": ["세종문화회관", "Sejong Center"],
           "NMK": ["국립중앙박물관", "국중박", "NMK"]}
VERSION = "adopted-2026-11-27"


def _n(t: str) -> str:
    return re.sub(r"\s", "", unicodedata.normalize("NFKC", str(t or ""))).lower()


@lru_cache(maxsize=1)
def meta() -> dict:
    m = json.loads((C.EVIDENCE / "adopted_meta.json").read_text(encoding="utf-8"))
    for h in m["facilities"].values():
        for v in h["venues"]:
            v["venue"] = v["venue"].replace("CJ 토월극장", "CJ토월극장")
    return m


def parse_facility(text: str) -> str | None:
    """시설 이름 → 'SAC' | 'SEJONG' | 'NMK' | None. 정확히 같거나 이름을 포함할 때만(예: '세종문화회관 미술관'은 제외)."""
    t = _n(text)
    if not t:
        return None
    for code, names in ALIASES.items():
        for nm in names:
            n = _n(nm)
            if t == n or (t.startswith(n) and not re.search(r"미술관|갤러리|박물관$", t[len(n):])):
                return code
    return None


def venues(code: str) -> list[dict]:
    return meta()["facilities"][code]["venues"]


def resolve_venue(code: str, text: str | None, event_type: str | None) -> dict | None:
    """홀 이름 → 홀 정보. 없으면 국중박만 행사 종류로 고른다(전시 → 전시실, 공연 → 극장 용)."""
    vs = venues(code)
    t = _n(text).replace(_n(NAMES[code]), "")
    if t:
        for v in vs:
            keys = {_n(v["venue"]), *(_n(s).replace(_n(NAMES[code]), "") for s in v["spellings"])}
            if t in keys or any(len(t) >= 3 and (t in k or k in t) for k in keys if k):
                return v
        return None
    if code == "NMK":
        want = "공연" if (event_type or "").upper() == "PERFORMANCE" else "전시"
        return next((v for v in vs if v["kind"] == want), vs[0])
    return None
