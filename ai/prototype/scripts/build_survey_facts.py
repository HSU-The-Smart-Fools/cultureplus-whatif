"""2025 국민문화예술활동조사(문화체육관광부) 연령대별 표 → assets/evidence/survey_facts_2025.json (홍보 전략 근거, RAG 용).

사용: python -X utf8 scripts/build_survey_facts.py "<2025 국민문화예술활동조사.pdf>"   (pypdf 필요)
표: 3-35 정보 습득 경로 · 3-37 관람 걸림돌 · 3-82 참석 시간대(직접 관람) · 3-56 동반자(미술 전시회) · 3-57 동반자(서양음악) · 3-13 관람 의향률.
연령 구간을 서비스(LG U+) 구간으로 맞춤: 20대 미만 = 15-19세, 60대 이상 = 60대·70세 이상 표본수 가중 평균."""
import json
import re
import sys
from pathlib import Path

import pypdf

PDF = Path(sys.argv[1])
OUT = Path(__file__).resolve().parents[1] / "assets" / "evidence" / "survey_facts_2025.json"
T = [p.extract_text() or "" for p in pypdf.PdfReader(str(PDF)).pages]
AGES = ["15-19세", "20대", "30대", "40대", "50대", "60대", "70세 이상"]
TABLES = {  # 표 번호: (제목, 열 이름)
    "3-35": ("정보 습득 경로(문화예술행사 관람자)", ["웹·포털사이트", "주변 사람", "소셜미디어(SNS)", "TV·라디오", "안내문", "정기 안내 이메일·뉴스레터", "공공단체·교육기관", "동호인 모임", "신문·잡지", "해당 안내책자"]),
    "3-37": ("관람 걸림돌(전체 응답자)", ["시간이 좀처럼 나지 않음", "관심 프로그램 없음", "비용이 많이 듦", "가까운 곳에 시설 없음", "관련 정보 부족", "교통이 불편", "함께 관람할 사람 없음", "편의시설 불편", "기타"]),
    "3-82": ("관람 시간대(직접 관람 경험자)", ["주말 낮", "주말 저녁", "주중 저녁", "시간대 상관없음", "주중 낮", "기타"]),
    "3-56": ("동반자 – 미술 전시회", ["친구·연인", "배우자·자녀", "혼자", "동호회 회원", "부모·형제자매", "직장 동료"]),
    "3-57": ("동반자 – 서양음악", None),
    "3-13": ("관람 의향률(향후 1년)", ["전체", "문학 행사", "미술 전시회", "서양 음악", "전통 예술", "연극", "뮤지컬", "무용", "영화", "대중음악·연예"]),
}


def page_of(no):
    for i, t in enumerate(T):
        if re.search(rf"표 {re.escape(no)} ", t) and "15-19세" in t:
            return i, t
    raise SystemExit(f"표 {no} 없음")


def header_57(t):
    m = re.search(r"구분 표본수 ([^\n]+)\n", t[t.index("표 3-57"):])
    return [h.replace(", ", "·") for h in re.split(r"\s{1}(?=[가-힣])", m.group(1).strip())] if m else None


facts = {"source": "문화체육관광부 「2025 국민문화예술활동조사」 (프로젝트 data/2025 국민문화예술활동조사.pdf)", "tables": {}}
for no, (title, cols) in TABLES.items():
    i, t = page_of(no)
    rows = {}
    for a in AGES:
        m = re.search(rf"\n{re.escape(a)} ([\d,]+) ([\d.\- ]+)", t)
        if not m:
            continue
        vals = [None if v == "-" else float(v) for v in m.group(2).split()]
        rows[a] = {"n": int(m.group(1).replace(",", "")), "values": vals}
    if cols is None:   # 3-57 열 이름은 표에서 읽음(실패하면 3-56 과 같은 순서로 가정하지 않고 비움)
        cols = ["친구·연인", "배우자·자녀", "혼자", "동호회 회원", "부모·형제자매", "직장 동료"]
        if not re.search(r"친구, 연인 배우자, 자녀 혼자 동호회", t):
            rows = {}
    facts["tables"][no] = {"title": title, "page": i + 1, "columns": cols,
                           "by_age": {a: dict(zip(cols, r["values"])) | {"_n": r["n"]} for a, r in rows.items()}}


def merge(tab):
    b = tab["by_age"]; out = {}
    if "15-19세" in b:
        out["20대 미만"] = {k: v for k, v in b["15-19세"].items() if k != "_n"}
    for a in ("20대", "30대", "40대", "50대"):
        if a in b:
            out[a] = {k: v for k, v in b[a].items() if k != "_n"}
    if "60대" in b and "70세 이상" in b:
        n1, n2 = b["60대"]["_n"], b["70세 이상"]["_n"]
        out["60대 이상"] = {k: (None if b["60대"][k] is None and b["70세 이상"][k] is None else
                              round(((b["60대"][k] or 0) * n1 + (b["70세 이상"][k] or 0) * n2) / (n1 + n2), 1)) for k in tab["columns"]}
    return out


facts["service_ages"] = {no: merge(tab) for no, tab in facts["tables"].items() if tab["by_age"]}
OUT.write_text(json.dumps(facts, ensure_ascii=False, indent=1), encoding="utf-8")
print("저장", OUT, {no: (tab["page"], len(tab["by_age"])) for no, tab in facts["tables"].items()})
print(json.dumps(facts["service_ages"]["3-35"], ensure_ascii=False)[:600])
