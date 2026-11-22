"""컨셉 테스트 응답 로드·가중 + 가상인터뷰 페르소나 ↔ 응답자(donor) 연결.
연결 순서(완화 단계 기록): 0 성·연령·거주지 → 1 성·연령 → 2 연령 → 3 전체. 같은 응답자를 한 패널에서 되도록 중복하지 않는다."""
from __future__ import annotations

import os
from pathlib import Path

import numpy as np
import pandas as pd

from whatif import config as C

from .aggregate import by_segment
from .raking import lg_targets, rake, res_group
from .schema import plan_key, validate

LEVELS = ["성·연령·거주지", "성·연령", "연령", "전체"]
_NOTE = {"text": None}


def last_note() -> str | None:
    """직전 load() 의 안내(이름 불일치 후보 등) — caveats 에 붙일 문장."""
    return _NOTE["text"]


def _norm(s: str) -> str:
    import re, unicodedata
    return re.sub(r"[^0-9a-z가-힣]", "", unicodedata.normalize("NFKC", str(s)).lower())


def find_file(fid: str, program_name: str | None) -> tuple[Path | None, str | None]:
    """{plan_id}.csv 찾기: ① 정확히 같은 이름 ② 띄어쓰기·기호·대소문자·유니코드 표기를 무시하고 같은 이름(같은 시설)
    ③ 그래도 없으면 비슷한 이름 후보를 안내만 하고 연결하지 않음(잘못된 실측 연결 방지)."""
    import difflib
    d = concept_dir()
    pid = plan_key(fid, program_name)
    f = d / f"{pid}.csv"
    if f.exists():
        return f, None
    if not d.exists():
        return None, None
    files = [x for x in d.glob(f"{fid}_*.csv") if not x.stem.endswith(("_summary",))]
    want = _norm(program_name or "")
    same = [x for x in files if _norm(x.stem[len(str(fid)) + 1:]) == want]
    if len(same) == 1:
        return same[0], None
    near = sorted(((difflib.SequenceMatcher(None, want, _norm(x.stem[len(str(fid)) + 1:])).ratio(), x.name) for x in files), reverse=True)
    near = [n for r, n in near if r >= 0.6][:3]
    return None, (f"[실측 파일 이름 불일치] '{pid}.csv' 가 없습니다. 비슷한 파일: {', '.join(near)} — program_name 을 파일 이름과 같게 맞추면 실측이 반영됩니다." if near else None)


def concept_dir() -> Path:
    return Path(C.RUNTIME) / "concept_tests" if hasattr(C, "RUNTIME") else Path(os.getenv("WHATIF_RUNTIME_DIR", "runtime")) / "concept_tests"


def load(fid: str, program_name: str | None, months: list[int] | None = None, allow_synthetic: bool | None = None) -> dict | None:
    """{plan_id}.csv 를 읽어 검증·가중·집계. 실측(SYNTHETIC 아닌 행)이 없으면 None."""
    pid = plan_key(fid, program_name)
    f, note = find_file(fid, program_name)
    _NOTE["text"] = note
    if f is None:
        return None
    allow = allow_synthetic if allow_synthetic is not None else os.getenv("WHATIF_CONCEPT_ALLOW_SYNTHETIC", "0") == "1"
    d, issues = validate(pd.read_csv(f, dtype=str))
    if not allow:
        d = d[d.source.astype(str).str.upper() != "SYNTHETIC"]
    d = d[d.variant.astype(str) == "base"] if (d.variant.astype(str) == "base").any() else d
    if "plan_id" in d and d.plan_id.notna().any() and not (d.plan_id.dropna().astype(str).map(_norm) == _norm(pid)).all():
        _NOTE["text"] = f"[실측 파일 확인 필요] {f.name} 안의 plan_id 가 '{pid}' 와 다른 행이 있어 반영하지 않았습니다."
        return None
    if len(d) < 30:
        _NOTE["text"] = f"[실측 응답 부족] {f.name} 유효 응답 {len(d)}명(30명 미만)이라 반영하지 않았습니다."
        return None
    t = lg_targets(fid, months) or {}
    if t and os.getenv("WHATIF_CONCEPT_RAKE_RESIDENCE", "0") != "1":   # 거주지 마진은 기본 제외(LG 거주지 = 주변 방문인구, 가중 손실 큼)
        t = {**t, "res4": None}
    d = rake(d, t) if t else d.assign(w=1.0, res4=[res_group(a, b, None) for a, b in zip(d.sido, d.sigungu)])
    from .raking import fit_report
    return {"plan_id": pid, "file": f.name, "df": d, "issues": issues, "segments": by_segment(d), "synthetic": bool((d.source.str.upper() == "SYNTHETIC").any()),
            "targets_used": bool(t), "fit": fit_report(d, t) if t else {}}


def match(persona: dict, df: pd.DataFrame, home_district: str | None, used: set, seed: int = 0) -> tuple[dict | None, int | None]:
    sx = {"MALE": "남성", "FEMALE": "여성"}.get(str(persona.get("sex")), persona.get("sex"))
    district = persona.get("district")
    pres = "시설과 같은 자치구" if (home_district and district == home_district) else (
        "서울 다른 자치구" if persona.get("region") == "서울" or str(district or "").endswith("구") else None)
    conds = [(df.sex == sx) & (df.age_band == persona.get("age")) & (df.res4 == pres) if pres else None,
             (df.sex == sx) & (df.age_band == persona.get("age")), (df.age_band == persona.get("age")), pd.Series(True, index=df.index)]
    rng = np.random.default_rng(seed)
    for lv, m in enumerate(conds):
        if m is None:
            continue
        c = df[m & ~df.respondent_id.isin(used)]
        c = c if len(c) else df[m]
        if len(c):
            r = c.iloc[int(rng.choice(len(c), p=(c.w / c.w.sum()).to_numpy()))]
            used.add(r.respondent_id)
            return r.to_dict(), lv
    return None, None


def donor_text(r: dict) -> str:
    from .schema import INTENT, INTEREST
    return (f"[실측 근거: 이 기획안 컨셉 테스트 응답자 1명] 관심도 '{INTEREST.get(int(r['interest']), r['interest'])}', 방문 의향 '{INTENT.get(int(r['intent']), r['intent'])}', "
            f"동반 '{r.get('companion') or '무응답'}', 끌리는 점 {', '.join(r.get('appeals_l') or []) or '없음'}, 걸림돌 {', '.join(r.get('barriers_l') or []) or '없음'}"
            + (f", 자유응답 \"{str(r.get('free_text'))[:150]}\"" if (os.getenv("WHATIF_CONCEPT_SEND_FREETEXT", "0") == "1"
                                                                   and isinstance(r.get("free_text"), str) and r.get("free_text").strip()) else ""))
    # 자유응답 원문은 기본적으로 LLM 에 보내지 않음(설문 원자료 전송 금지 원칙). 범주형 응답만 근거로 사용.
