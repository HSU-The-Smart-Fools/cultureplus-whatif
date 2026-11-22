"""컨셉 테스트 응답 CSV 스키마 (surveys/concept_test_v1.md 문항과 1:1).
파일 위치(서버 쪽): {WHATIF_RUNTIME_DIR}/concept_tests/{plan_id}.csv  — plan_id = plan_key(시설 ID, 프로그램명)
한 행 = 응답자 1명. 복수 선택은 ';' 로 구분. 개인 식별 정보(이름·연락처)는 넣지 않는다."""
from __future__ import annotations

import re

import pandas as pd

AGES = ["20대 미만", "20대", "30대", "40대", "50대", "60대 이상"]
SEXES = ["남성", "여성"]
INTEREST = {5: "매우 관심 있다", 4: "관심 있는 편", 3: "보통", 2: "관심 없는 편", 1: "전혀 관심 없다"}
INTENT = {5: "꼭 가겠다", 4: "아마 가겠다", 3: "잘 모르겠다", 2: "아마 안 갈 것 같다", 1: "가지 않겠다"}
COMPANION = ["혼자", "친구·연인", "가족(어린이 동반)", "가족(성인만)", "단체·모임", "가지 않음"]
APPEALS = ["주제·소재", "작가·작품", "체험·참여 요소", "사진·SNS 공유", "아이와 함께하기 좋음", "무료·저렴한 가격", "가까움·교통 편리",
           "기간 한정·희소성", "특별히 없음"]
# 걸림돌 보기는 서비스 BARRIERS 와 같은 9개(실측 → barrier_pct 로 바로 쓰기 위해)
BARRIERS = ["시간이 없다", "관심 있는 프로그램이 없다", "비용이 많이 든다", "가까운 곳에 시설이 없다(거리)", "정보가 부족하다",
            "함께 갈 사람이 없다", "건강·체력 문제", "문화예술 자체에 관심이 없다", "특별한 걸림돌 없음"]
SOURCES = ["PANEL", "MEMBER", "ONSITE", "SYNTHETIC"]
COLUMNS = {
    "respondent_id": "응답자 일련번호(익명)", "plan_id": "기획안 ID", "variant": "보여 준 기획안 버전(base·A·B…)",
    "interest": "관심도 1~5", "intent": "방문 의향 1~5", "companion": f"누구와 갈지(단일) {COMPANION}",
    "appeals": f"끌리는 점(복수, ';') {APPEALS}", "barriers": f"걸림돌(복수, ';') {BARRIERS}", "free_text": "자유응답(선택)",
    "sex": f"{SEXES} 또는 빈칸", "age_band": f"{AGES}", "sido": "거주 시·도(예: 서울특별시)", "sigungu": "거주 시·군·구(예: 노원구)",
    "consent": "Y(동의한 응답만)", "source": f"{SOURCES}", "completed_at": "응답 완료 시각(ISO)",
}


def plan_key(fid: str, program_name: str | None) -> str:
    """기획안 ID: 시설 ID + 프로그램명(공백·특수문자 → '_'). 요청 필드 추가 없이 파일을 찾기 위한 규칙."""
    name = re.sub(r"[^0-9A-Za-z가-힣]+", "_", str(program_name or "program")).strip("_")[:40]
    return f"{fid}_{name}"


def _split(x) -> list[str]:
    return [s.strip() for s in str(x).split(";") if s.strip()] if isinstance(x, str) else []


def validate(df: pd.DataFrame) -> tuple[pd.DataFrame, list[str]]:
    """규칙에 맞지 않는 행을 빼고(사유 기록) 정리된 표를 돌려준다. 동의(Y) 없는 행은 항상 제외."""
    issues, d = [], df.copy()
    miss = [c for c in ("respondent_id", "interest", "intent", "sex", "age_band", "consent") if c not in d]
    if miss:
        return d.iloc[0:0], [f"필수 열 없음: {miss}"]
    for c in ("variant", "companion", "appeals", "barriers", "free_text", "sido", "sigungu", "source", "plan_id", "completed_at"):
        if c not in d:
            d[c] = None
    d["variant"] = d.variant.fillna("base")
    d["source"] = d.source.fillna("PANEL")
    keep = (d.consent.astype(str).str.upper() == "Y")
    issues += [f"동의 없음 {int((~keep).sum())}행 제외"] if (~keep).any() else []
    for c, lo, hi in (("interest", 1, 5), ("intent", 1, 5)):
        v = pd.to_numeric(d[c], errors="coerce"); bad = ~v.between(lo, hi)
        issues += [f"{c} 범위 밖 {int((bad & keep).sum())}행 제외"] if (bad & keep).any() else []
        keep &= ~bad; d[c] = v
    bad = ~d.age_band.isin(AGES)
    issues += [f"age_band 보기 밖 {int((bad & keep).sum())}행 제외"] if (bad & keep).any() else []
    keep &= ~bad
    d["sex"] = d.sex.where(d.sex.isin(SEXES))
    d["appeals_l"] = d.appeals.map(lambda x: [a for a in _split(x) if a in APPEALS])
    d["barriers_l"] = d.barriers.map(lambda x: [b for b in _split(x) if b in BARRIERS])
    d["companion"] = d.companion.where(d.companion.isin(COMPANION))
    return d[keep].reset_index(drop=True), issues
