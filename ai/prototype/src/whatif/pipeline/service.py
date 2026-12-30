"""What-if U+ service entry point — accepts the user-facing input exactly as the screen collects it:

    facility : 서울 문화시설 이름 (예: "서울시립미술관 서소문본관", "북서울미술관", "국립중앙박물관", "서울역사박물관")
    period   : "26년 11월 14일 ~ 26년 12월 27일" | "2026년 11월 14일~2026년 12월 27일" | "2026.11.14~2026.12.27" | ISO
    closed   : 휴관 요일 "월요일, 화요일" | "월,화" | "매주 월요일" | "" (+ optional specific dates "12월 25일", "2026-12-25")
    goal     : (optional) "20대 방문객 증가", "가족 관람객 늘리기", "관람객 최대", "전시 효과 극대화" ...
    program_name / description / fee : (optional) plan text

run(...) -> parsed input (with APPLIED/STORED flags) + simulator + decision support + virtual interview + report.
Supported facilities (official daily attendance) get the full simulation; other Seoul culture facilities in
LG U+ Culture+ get an environment diagnosis (no visitor counts / effects).
"""
from __future__ import annotations

import json
import re
import sys
import uuid
from datetime import date, datetime
from pathlib import Path
from whatif import config as C  # noqa: E402  (all paths live in whatif/config.py)

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import pandas as pd  # noqa: E402

import advisor  # noqa: E402
import dss_extras as X  # noqa: E402
import engine as E  # noqa: E402

DAYS = {"월": "MON", "화": "TUE", "수": "WED", "목": "THU", "금": "FRI", "토": "SAT", "일": "SUN"}
ALIASES = {
    "SeMA_서소문본관": ["서울시립미술관 서소문본관", "서소문본관", "서울시립미술관 본관", "서울시립미술관", "서소문", "SeMA"],
    "SeMA_북서울미술관": ["서울시립 북서울미술관", "북서울미술관", "북서울"],
    "SeMA_남서울미술관": ["서울시립 남서울미술관", "남서울미술관", "남서울"],
    "SeMA_미술아카이브": ["서울시립 미술아카이브", "미술아카이브"],
    "SeMA_백남준기념관": ["백남준기념관", "백남준을 기억하는 집", "백남준"],
    "SeMA_사진미술관": ["서울시립 사진미술관", "사진미술관"],
    "NMK_국립중앙박물관": ["국립중앙박물관", "중앙박물관", "국중박"],
}
# words that name a category, not a facility -> ask for the facility name instead of guessing
UMBRELLA = {"서울시립미술관", "SeMA", "SEMA", "sema", "시립미술관"}
GENERIC = {"미술관", "박물관", "기념관", "전시관", "갤러리", "아트센터", "문화회관", "공연장", "아카이브", "서울", "서울시", "시립",
           "국립", "문화시설", "미술", "박물"}


def _nfkc(t: str) -> str:
    import unicodedata
    return unicodedata.normalize("NFKC", t or "")


# ---------------------------------------------------------------------- parsing
def parse_facility(text: str) -> dict:
    t = re.sub(r"\s", "", _nfkc(text))
    if len(t) < 2 or t in GENERIC:
        return {"status": "AMBIGUOUS", "facility": text,
                "reason": f"'{text}'은(는) 시설 종류 이름입니다. 정확한 시설명을 입력하세요(예: 북서울미술관, 서울역사박물관)."}
    best = None
    for fid, names in ALIASES.items():
        for nm in names:
            n = nm.replace(" ", "")
            if n == t or (len(n) >= 3 and n in t) or (len(t) >= 3 and t in n):
                # umbrella names ('서울시립미술관', 'SeMA') only win on an exact match: '북서울시립미술관' -> 북서울
                score = (len(n) if n not in UMBRELLA else 0.5) + (100 if n == t else 0)
                if not best or score > best[1]:
                    best = (fid, score)
    if best:
        out = {"status": "SUPPORTED", "facility": best[0], "name": E.FACILITIES[best[0]][0]}
        if t in UMBRELLA:
            out["note"] = (f"'{text.strip()}'은(는) 서울시립미술관 서소문본관으로 해석했습니다"
                           "(북서울·남서울·사진미술관 등 분관은 분관 이름으로 입력하세요).")
        return out
    import difflib
    names = {nm.replace(" ", ""): fid for fid, ns in ALIASES.items() for nm in ns if nm not in UMBRELLA and len(nm) >= 5}
    close = difflib.get_close_matches(t, list(names), n=1, cutoff=0.85) if len(t) >= 5 else []
    if close:
        fid = names[close[0]]
        return {"status": "SUPPORTED", "facility": fid, "name": E.FACILITIES[fid][0],
                "note": f"'{text.strip()}'을(를) 오타로 보고 '{E.FACILITIES[fid][0]}'(으)로 해석했습니다."}
    return {"status": "NOT_SUPPORTED", "facility": text}


def _ymd(m) -> date:
    y, mo, d = int(m[0]), int(m[1]), int(m[2])
    return date(y + 2000 if y < 100 else y, mo, d)


FMT = "운영기간은 'YY년 MM월 DD일 ~ YY년 MM월 DD일' 형식이어야 합니다."


def parse_period(text: str) -> dict:
    text = _nfkc(text)
    parts = re.split(r"\s*[~∼〜]\s*|\s+-\s+|부터|까지", text)
    nums = [re.findall(r"\d+", p) for p in parts if re.findall(r"\d+", p)]
    if len(nums) == 1 and len(nums[0]) >= 3:
        return {"status": "INVALID", "reason": "시작일과 종료일을 모두 입력하세요(하루만 운영하면 같은 날짜를 두 번). " + FMT}
    if len(nums) < 2 or len(nums[0]) < 3:
        return {"status": "INVALID", "reason": FMT + (" 연도가 필요합니다." if nums and len(nums[0]) == 2 else "")}
    try:
        s = _ymd(nums[0])
        e_raw = nums[1]
        e = _ymd(e_raw) if len(e_raw) >= 3 else date(s.year, int(e_raw[0]), int(e_raw[1]))   # "~12월 27일" (same year)
    except (ValueError, IndexError):
        return {"status": "INVALID", "reason": "존재하지 않는 날짜가 있습니다(예: 2월 30일). " + FMT}
    return {"status": "OK", "start_date": str(s), "end_date": str(e)}


def _holidays_in(start, end, pattern: str) -> list:
    if not (start and end):
        return []
    return [(str(d), n) for d, n in sorted(E.KR.items()) if start <= str(d) <= end and re.search(pattern, n)]


def parse_closed(text: str, year: int | None = None, start: str | None = None, end: str | None = None) -> dict:
    text = _nfkc(text)
    date_re = r"(?:(\d{2,4})[.\-/년]\s*)?(\d{1,2})\s*([.\-/월])\s*(\d{1,2})\s*일?"
    dates, hol = [], []
    for m in re.finditer(date_re, text):
        y = m.group(1)
        if y or m.group(3) in ("월", "/"):
            if y:
                yy = int(y) + 2000 if int(y) < 100 else int(y)
            else:   # no year: pick the year that puts the date inside the operating period (e.g. 1월 1일 in a Dec~Feb run)
                yy = year
                if start and end:
                    for cand in (int(start[:4]), int(end[:4])):
                        try:
                            if start <= str(date(cand, int(m.group(2)), int(m.group(4)))) <= end:
                                yy = cand
                                break
                        except ValueError:
                            pass
            try:
                dates.append(str(date(yy, int(m.group(2)), int(m.group(4)))))
            except (ValueError, TypeError):
                pass
    rest = re.sub(date_re, " ", text)                    # '25일' must not be read as 일요일
    cnotes = []
    cond = r"\(?\s*공휴일\s*(?:인|이면|일\s*경우|인\s*경우|과\s*겹치면|에\s*해당하면|이\s*겹치면)[^,)]*\)?|공휴일\s*다음\s*날"
    if re.search(cond, rest):        # '월요일(공휴일인 경우 다음날)' is a substitution rule, NOT 'closed on every holiday'
        rest = re.sub(cond, " ", rest)
        cnotes.append("'공휴일이면 다음날 휴관' 같은 대체 휴관 규칙은 반영하지 않았습니다(정기 휴관 요일만 적용, 영향은 연 1~3일 수준).")
    for word, pat in ((r"공휴일|법정\s*휴일|빨간\s*날", r"."), (r"설날|설\s*연휴|구정", r"설날"), (r"추석", r"추석")):
        if re.search(word, rest):
            hol += _holidays_in(start, end, pat)
            rest = re.sub(word, " ", rest)
    # 'N번째 X요일' (monthly closures such as 매월 첫째 월요일) -> concrete dates in the period
    nth = {"첫째": 1, "첫번째": 1, "둘째": 2, "두번째": 2, "셋째": 3, "세번째": 3, "넷째": 4, "네번째": 4, "마지막": -1}
    for m in re.finditer(r"(첫\s*번?째|두\s*번째|둘째|셋째|세\s*번째|넷째|네\s*번째|마지막)\s*(?:주\s*)?([월화수목금토일])(?:요일)?", rest):
        k = nth.get(re.sub(r"\s", "", m.group(1)), 1)
        wd = list(DAYS).index(m.group(2))
        if start and end:
            for ms in pd.date_range(start[:8] + "01", end, freq="MS"):
                ds = [d for d in pd.date_range(ms, ms + pd.offsets.MonthEnd(0)) if d.weekday() == wd]
                d = ds[k - 1] if k > 0 else ds[-1]
                if start <= str(d.date()) <= end:
                    dates.append(str(d.date()))
    rest = re.sub(r"(첫\s*번?째|두\s*번째|둘째|셋째|세\s*번째|넷째|네\s*번째|마지막)\s*(?:주\s*)?[월화수목금토일](?:요일)?", " ", rest)
    rest = re.sub(r"매월", " ", rest)
    dows = set()
    if re.search(r"주말", rest):
        dows |= {"SAT", "SUN"}
    if re.search(r"평일", rest):
        dows |= {"MON", "TUE", "WED", "THU", "FRI"}
    # runs of weekday letters not glued to another word ('매월', '휴일' are not weekdays; '월화' = 월+화)
    for run in re.findall(r"(?<![가-힣0-9])([월화수목금토일]+)(?=요일|[\s,·/및과와에]|$|휴관|휴무)", rest):
        dows |= {DAYS[c] for c in run}
    closed_dows = sorted(dows, key=list(DAYS.values()).index)
    dates = sorted(set(dates) | {d for d, _ in hol})
    return {"closed_weekdays": closed_dows, "closed_dates": dates,
            "closed_holidays": [f"{d} {n}" for d, n in hol],
            "days_of_week": [d for d in DAYS.values() if d not in closed_dows], "notes": cnotes}


def parse_goal(text: str) -> dict:
    """Rule-based goal -> target ages/sex + optimisation objective (deterministic; no LLM needed)."""
    t = _nfkc(text)
    ages, notes = set(), []
    for a, b in re.findall(r"(\d)0\s*[~\-]\s*(\d)0대", t):
        ages |= {f"{k}0대" for k in range(int(a), int(b) + 1)}
    for a in re.findall(r"(\d)0대\s*(?:이상|부터|\+)", t):
        ages |= {f"{k}0대" for k in range(int(a), 7)}
    ages |= {f"{a}0대" for a in re.findall(r"(\d)0대", t)}
    for a, b in re.findall(r"(?<!\d)([1-6])0([2-7])0(?![\d년.\-/])", t):   # '2030 여성' = 20~30대 (not a year)
        if int(b) > int(a):
            ages |= {f"{k}0대" for k in range(int(a), int(b) + 1)}
    ages = {("60대 이상" if a in ("60대", "70대", "80대") else "20대 미만" if a == "10대" else a) for a in ages}
    if re.search(r"청년|MZ|대학생", t):
        ages |= {"20대", "30대"}
    if re.search(r"청소년|학생|10대", t) and not re.search(r"대학생", t):
        ages |= {"20대 미만"}
    if re.search(r"가족|어린이|아이|키즈|부모", t):
        ages |= {"30대", "40대", "20대 미만"}
    if re.search(r"시니어|어르신|노인|중장년", t):
        ages |= {"50대", "60대 이상"}
    if re.search(r"외국인|관광객|해외", t):
        notes.append("외국인 목표층은 지원하지 않습니다(LG 외국인 신호와 실제 외국인 관람객 상관 0.07) — 총 관람객 기준으로 계산합니다.")
    ages = [a for a in E.AGES if a in ages]
    sex = "FEMALE" if re.search(r"여성|여자", t) else "MALE" if re.search(r"남성|남자", t) else None
    objective = ("target" if ages or sex else "delta" if re.search(r"효과|증가분|프로그램 효과", t) else "with_program")
    if t.strip() and not (ages or sex) and objective == "with_program" and not notes \
            and not re.search(r"최대|많이|늘리|증가|전\s*연령|전체", t):
        notes.append("목표를 해석하지 못해 총 관람객 기준으로 계산합니다(예: '20대', '가족', '시니어', '전시 효과 극대화').")
    # numeric goal ('3만 명', '50,000명', '2만5천명') -> goal achievement probability (enhance.goal_probability)
    goal_n = None
    m = re.search(r"(\d+(?:\.\d+)?)\s*(백만|십만|만)\s*(?:(\d+)\s*천)?\s*명?", t)
    m2 = re.search(r"(?<![\d.])(\d+(?:\.\d+)?)\s*천\s*명", t)
    if m:
        unit = {"백만": 1_000_000, "십만": 100_000, "만": 10_000}[m.group(2)]
        goal_n = int(float(m.group(1)) * unit + (int(m.group(3)) * 1000 if m.group(3) else 0))
    elif m2:
        goal_n = int(float(m2.group(1)) * 1000)
    else:
        m = re.search(r"(\d{1,3}(?:,\d{3})+|\d{3,})\s*명", t)
        goal_n = int(m.group(1).replace(",", "")) if m else None
    if goal_n and not (ages or sex) and objective == "with_program":
        notes = [n for n in notes if not n.startswith("목표를 해석하지")]
    if not goal_n and re.search(r"\d+(?:\.\d+)?\s*(?:%|퍼센트|프로)", t):
        notes.append("비율 목표(예: 10% 증가)는 비교할 기준 실적이 필요해 반영하지 않았습니다 — 목표 인원(예: '3만 명')으로 입력하면 달성 확률을 계산합니다.")
    return {"target": {"ages": ages or None, "sex": sex} if (ages or sex) else None, "objective": objective,
            "objective_label": {"target": "목표층 최대", "delta": "프로그램 효과 최대", "with_program": "총 관람객 최대"}[objective],
            "goal_visitors": goal_n, "notes": notes}


# ---------------------------------------------------------------------- pipeline
_ENG = _RET = _VI = _TB = None


def _safe_interview(fn) -> dict:
    """The virtual interview depends on an external LLM; its failure must never break the simulator / decision support."""
    import os
    import persona_interview as PI
    llm = PI.LLM()
    no_key = llm.provider == "mock" or (llm.provider == "openai" and not os.getenv("OPENAI_API_KEY"))         or (llm.provider == "gemini" and not os.getenv("GEMINI_API_KEY"))   # v5.1: 키 없이 호출하지 않음 (채택안: 기본 Gemini)
    if os.getenv("WHATIF_LLM_PROVIDER", "").lower() != "mock" and no_key:
        return {"status": "UNAVAILABLE", "reason": "가상인터뷰를 실행하지 못했습니다(LLM API 키 미설정: GEMINI_API_KEY 또는 OPENAI_API_KEY, .env 확인). "
                                                   "시뮬레이터·의사결정지원 결과는 정상입니다.", "n_personas": 0, "answers": [],
                "caveats": []}
    try:
        return fn()
    except Exception as ex:   # noqa: BLE001 - quota, network, budget, malformed output ...
        # v3.2: the response carries only a category + error id. Raw LLM error text (which can echo request details or a
        # masked key fragment) goes to runtime/logs/interview_errors.log only.
        cat, err_id = _interview_error_category(ex), uuid.uuid4().hex[:12]
        try:
            C.LOGS.mkdir(parents=True, exist_ok=True)
            with (C.LOGS / "interview_errors.log").open("a", encoding="utf-8") as f:
                f.write(json.dumps({"time": datetime.now().isoformat(timespec="seconds"), "error_id": err_id, "category": cat,
                                    "type": type(ex).__name__, "detail": str(ex)[:500]}, ensure_ascii=False) + "\n")
        except Exception:   # noqa: BLE001 - logging must never break the response
            pass
        return {"status": "UNAVAILABLE", "reason": f"가상인터뷰를 실행하지 못했습니다({cat}, 오류 ID {err_id}). "
                                                   "시뮬레이터·의사결정지원 결과는 정상입니다.", "n_personas": 0, "answers": [],
                "caveats": [], "error_id": err_id}


def _interview_error_category(ex: Exception) -> str:
    """Map an LLM failure to a short user-facing category (no raw provider text)."""
    name, msg = type(ex).__name__, str(ex)
    if name == "QuotaExceeded":
        return "LLM 사용 한도 초과"
    if name == "BudgetExceeded":
        return "LLM 예산 한도 도달"
    m = re.search(r"HTTP (\d{3})", msg)
    if m:
        code = int(m.group(1))
        if code in (401, 403):
            return "LLM 인증 오류: API 키 확인 필요"
        if code == 429:
            return "LLM 요청 한도 초과"
        return "LLM 서버 일시 장애" if code >= 500 else "LLM 요청 오류"
    if "network error" in msg or name in ("TimeoutError", "URLError", "ConnectionError"):
        return "LLM 네트워크 오류"
    if "retries exhausted" in msg:
        return "LLM 서버 응답 없음"
    return "LLM 호출 실패"


def _tierb_integrate(out, ref, plan, gl, eng, interview, n_personas, search_alternatives, fee):
    """Tier B facilities get the same linked outputs (alternatives, weekday profile, LG segments, interview, card)."""
    import integrate
    ages = (gl["target"] or {}).get("ages")
    name = ref["facility"]
    if search_alternatives:
        out["best_windows"] = _TB.windows(name, plan["start_date"], plan["end_date"], plan["days_of_week"],
                                          plan["closed_dates"], ages)
    out["weekday_contribution"] = _TB.weekday_profile(name, plan["start_date"], plan["end_date"], plan["days_of_week"],
                                                      plan["closed_dates"])
    lid = ref.get("lg_id")
    months = sorted({d.month for d in pd.date_range(plan["start_date"], plan["end_date"])})
    if lid:
        out["segments"] = integrate.segment_ranking(eng, lid, months)
        if interview:
            import persona_interview as PI
            global _VI
            _VI = _VI or PI.VirtualInterview()
            out["interview"] = _safe_interview(lambda: _VI.run({**plan, "fee_type": fee or plan.get("fee_type")}, lid, name,
                                                               n=n_personas, grounded=True))
    tr = ref.get("target_reference") or {}
    shim = {"tier": "B", "parsed_input": out.get("parsed_input"), "plan": plan, "best_windows": out.get("best_windows"), "weekday_contribution": out.get("weekday_contribution"),
            "segments": out.get("segments"), "interview": out.get("interview"),
            "diagnosis": out.get("diagnosis"),
            "simulation": {"summary": {"with_program_visitors": ref["period_visitors_reference"]},
                           "target_audience": {"visitor_weighted": {"with_program": tr.get("visitors_reference"),
                                                                    "share_pct": tr.get("share_pct")}} if tr else {}}}
    out["decision_card"] = integrate.build_card(shim, eng)


def arts_report(a: dict, diag: dict | None) -> str:
    L = [f"# {a['facility']} — 규모 벤치마크 (공연장)", "",
         f"- 근거: {a['source']}",
         f"- 연간 이용자 {a['annual_users_2024']:,}명 (공연 {a['performance_users_2024'] or 0:,}명, 공연 가동 {a['performance_days_2024'] or '-'}일)"
         if a.get("annual_users_2024") else "- 연간 이용자: 자료 없음",
         f"- 공연 가동일당 관객 약 {a['users_per_performance_day']:,}명" if a.get("users_per_performance_day") else None,
         f"- 서울 문예회관 {a['n_seoul_arts_centers']}곳 중 이용자 {a['rank_among_seoul_arts_centers']}위"]
    if diag and diag.get("status") == "DIAGNOSIS_ONLY":
        top = (diag.get("catchment") or {}).get("top_districts") or []
        if top:
            L += ["", "## 배후지·홍보 지역(LG U+)", "- " + ", ".join(f"{x['district']} {x['share_pct']}%" for x in top[:5])]
        au = diag.get("audience") or {}
        if au.get("suggestion"):
            L.append(f"- 목표층: {au['suggestion']} (LG 성·연령, 참고)")
    kp = a.get("kopis")
    if kp:
        r12 = kp["recent_12m"]
        L += ["", "## 최근 공연 실적 (KOPIS 예매)",
              f"- 최근 12개월({r12['from']}~{r12['to']}): 공연 {r12['performances']:,}건, 상연 {r12['shows']:,}회, 예매 관객 {r12['tickets']:,}명"]
        ps = kp.get("per_show")
        if ps:
            L += [f"- **공연 1회당 예매 관객 약 {ps['tickets_per_show']:,}명** (내년 80% 범위 {ps['range80_next_year'][0]:,}~{ps['range80_next_year'][1]:,}명"
                  + (f", 서울 공공 공연장 중 상위 {100 - ps['percentile_among_seoul_public_venues']}%" if ps.get("percentile_among_seoul_public_venues") is not None else "") + ")",
                  f"- 계획 예시: 10회 공연 시 예매 관객 약 {ps['example_10_shows'][1]:,}명 (범위 {ps['example_10_shows'][0]:,}~{ps['example_10_shows'][2]:,}명)",
                  f"- 검증: {ps['validation']}"]
        sm = kp.get("same_months_last_year")
        if sm:
            L.append(f"- 같은 달 실적({sm['year']}년 {', '.join(str(m) + '월' for m in sm['months'])}): 상연 {sm['shows']:,}회, 예매 관객 {sm['tickets']:,}명 — {sm['note']}")
        L.append(f"- 주의: {kp['caveat']}" + (f" 이 공연장은 2024년 총람 공연 관객 대비 {int(100 * kp['coverage_vs_chongram_2024'])}% 집계." if kp.get("coverage_vs_chongram_2024") is not None
                                             else " 이 공연장은 2024년 KOPIS 집계가 없습니다." if kp.get("kopis_2024_tickets") == 0 else ""))
    L += ["", "## 제공하지 않는 것", "- " + (kp["not_provided"] if kp else a["not_provided"]["period_visitors"]), "- " + a["not_provided"]["lg_based_counts"]]
    return "\n".join(x for x in L if x is not None)


def tierb_report(ref: dict, diag: dict | None) -> str:
    v, lv, hist = ref.get("validation", {}), ref["annual_level_used"], ref.get("history", {})
    b = v.get("band", {})
    L = [f"# {ref['facility']} — 참고 추정 (Tier B)", "",
         f"- 연간 규모: {lv['visitors']:,}명 ({lv['year']}년 기준, {lv['basis']})",
         "- 최근 실적(총람): " + ", ".join(f"{y}년 {n:,}명" for y, n in hist.items() if isinstance(y, int)),
         f"- 운영일 {ref['operating_days']}일 (정기휴관 추정: {', '.join(ref['assumed_regular_closure'])})",
         f"- **기간 관람객(참고): 약 {ref['period_visitors_reference']:,}명** "
         f"(80% 참고구간 {ref['band80'][0]:,}~{ref['band80'][1]:,}명, 연간의 {ref['share_of_year_pct']}%)",
         f"- 일평균 약 {ref['daily_avg_reference']:,}명 · 서울 {ref['kind']} 중 상위 {100 - ref['benchmark']['percentile_among_seoul_' + ref['kind']]}%"]
    for k in ("flag", "flag_repeat"):
        if hist.get(k):
            L.append(f"- ⚠ {hist[k]}")
    if ref.get("target_reference"):
        t = ref["target_reference"]
        L.append(f"- 목표층({'·'.join(t['ages'])}) 참고: 약 {t['visitors_reference']:,}명 (비중 {t['share_pct']}%, {t['method']})")
    L += ["", "## 월별(참고)"] + [f"- {m['month']}: {m['visitors']:,}명 ({m['days']}일)" for m in ref["monthly"]]
    if v:
        sh = v.get("period_split_median_err_pct", {})
        L += ["", "## 이 추정의 정확도(검증)",
              f"- 기간 배분({ref['profile_method']}): 공식 데이터가 있는 시설에 다른 해 기준으로 적용 시 오차 중앙값 "
              + ", ".join(f"{k}일 창 {x}%" for k, x in list(sh.items())[:3]),
              f"- 연간 규모 변동까지 포함한 예상 오차 중앙값 {b.get('median_abs_err_pct', v.get('end_to_end_median_err_pct'))}%, "
              f"30% 이내 {round(100 * b.get('within_30pct', v.get('within_30pct_share', 0)))}% "
              "(서울 박물관·미술관의 실제 연간 변동을 반영한 보수적 수치)",
              "- 정확한 숫자보다 '규모·시기 구성'을 보는 참고자료로 쓰세요"]
    if diag and diag.get("status") == "DIAGNOSIS_ONLY":
        top = (diag.get("catchment") or {}).get("top_districts") or []
        if top:
            L += ["", "## 배후지·홍보 지역(LG U+)", "- " + ", ".join(f"{x['district']} {x['share_pct']}%" for x in top[:5])]
        q = diag.get("signal_quality") or {}
        if q:
            L.append(f"- LG 신호 품질 {q.get('level')} (서울 외 거주 방문 비중 {q.get('outside_seoul_share_pct')}%)")
    L += ["", "## 제공하지 않는 것",
          "- 프로그램(전시) 포함/미포함 효과: 공식 일별 데이터가 없어 검증 불가",
          "- 일별 수치: 연간 총량을 나눈 값이라 월 단위까지만 참고",
          "- 공식 일별 관람 데이터를 확보하면(정보공개청구) 지원 시설과 같은 완전 시뮬레이션으로 전환 가능"]
    return "\n".join(L)


def _engine():
    global _ENG
    _ENG = _ENG or E.Engine()
    return _ENG


def planning_window(today=None):
    """Planning horizon, not model accuracy: tomorrow through 12 calendar months (Seoul).
    Holidays used by this prototype are explicitly provisioned through 2028.
    Historical simulator/backtest calls remain possible; recommendations are future-only.
    """
    from datetime import datetime, date, timedelta
    from zoneinfo import ZoneInfo
    import calendar
    today = today or datetime.now(ZoneInfo("Asia/Seoul")).date()
    last = date(today.year + 1, today.month, min(today.day, calendar.monthrange(today.year + 1, today.month)[1]))
    return today + timedelta(days=1), min(last, date(2028, 12, 31))


def run(facility: str, period: str, closed: str = "", goal: str = "", program_name: str | None = None,
        description: str | None = None, fee: str | None = None, interview: bool = True, n_personas: int = 8,
        search_alternatives: bool = True, include_program_attendance: bool = False) -> dict:
    eng = _engine()
    fac, per = parse_facility(facility), parse_period(period)
    parsed = {"facility": fac, "period": per}
    if fac["status"] == "AMBIGUOUS":
        return {"status": "INVALID_INPUT", "reason": fac["reason"], "parsed_input": parsed}
    if per["status"] != "OK":
        return {"status": "INVALID_INPUT", "reason": per["reason"], "parsed_input": parsed}
    cl = parse_closed(closed, int(per["start_date"][:4]), per["start_date"], per["end_date"])
    gl = parse_goal(goal)
    parsed.update({"closed": cl, "goal": gl, "closed_text": closed or ""})
    plan = {"facility": fac["facility"], "program_name": program_name or "신규 프로그램", "event_type": "EXHIBITION",
            "start_date": per["start_date"], "end_date": per["end_date"], "days_of_week": cl["days_of_week"],
            "closed_dates": cl["closed_dates"], "target": gl["target"]}
    if description:
        plan["description"] = description
    if fee:
        plan["fee_type"] = fee
    sim = eng.simulate(plan)
    out = {"status": sim["status"], "parsed_input": parsed, "plan": plan, "simulation": sim}
    if sim["status"] == "UNSUPPORTED":
        if eng.lgu is not None:
            ms = sorted({d.month for d in pd.date_range(plan["start_date"], plan["end_date"])})
            out["diagnosis"] = eng.lgu.diagnose(facility, ms, (gl["target"] or {}).get("ages"))
        # Tier B: annual scale from 문화기반시설총람 (public) x validated period split — reference only, no program effect
        global _TB
        if (C.DATA / "chongram_seoul.parquet").exists():
            import tierb
            _TB = _TB or tierb.TierB(eng.lgu)
            _TB.visit_w = getattr(eng, "visit_w", None)
            ref = _TB.estimate(facility, plan["start_date"], plan["end_date"], plan["days_of_week"], plan["closed_dates"],
                               (gl["target"] or {}).get("ages"))
            # an exact arts-center name beats a partial museum match ('세종문화회관' != '세종문화회관 미술관')
            _k = lambda x: re.sub(r"\(.*?\)|[\s·ㆍ.\-_'\"]", "", _nfkc(x))
            if ref.get("status") in ("REFERENCE_ESTIMATE", "NO_ANNUAL_DATA") and _k(ref.get("facility")) != _k(facility):
                _ac = _TB.arts_center(facility)
                if _ac.get("status") == "SCALE_BENCHMARK" and _k(_ac["facility"]) == _k(facility):
                    ref = {"status": "NOT_IN_CHONGRAM"}
            out["reference_estimate"] = ref
            if ref.get("lg_id") and eng.lgu is not None and out.get("diagnosis", {}).get("status") != "DIAGNOSIS_ONLY":
                out["diagnosis"] = eng.lgu.diagnose(ref["lg_id"], ms, (gl["target"] or {}).get("ages"))
            if ref["status"] == "NOT_IN_CHONGRAM":   # public arts center? -> annual scale benchmark only
                ac = _TB.arts_center(facility)
                if ac["status"] == "SCALE_BENCHMARK":
                    out["reference_estimate"] = ref = ac
                    ac["kopis"] = _TB.kopis(ac["facility"], plan["start_date"], plan["end_date"])   # v3: KOPIS 예매 실적
                    if ac.get("lg_id") and eng.lgu is not None and out.get("diagnosis", {}).get("status") != "DIAGNOSIS_ONLY":
                        out["diagnosis"] = eng.lgu.diagnose(ac["lg_id"], ms, (gl["target"] or {}).get("ages"))
                    out["status"] = "SCALE_BENCHMARK"
                    out["report"] = {"backend": "template", "text": arts_report(ac, out.get("diagnosis"))}
            if ref["status"] == "REFERENCE_ESTIMATE":
                out["status"] = "REFERENCE_ESTIMATE"
                _tierb_integrate(out, ref, plan, gl, eng, interview, n_personas, search_alternatives, fee)
                out["report"] = {"backend": "template", "text": tierb_report(ref, out.get("diagnosis"))}
                import integrate
                card_md = integrate.card_markdown(out.get("decision_card", {}))
                if card_md:
                    out["report"]["text"] += "\n\n" + card_md
                # v3: 추천 기획안 (re-estimated)
                import recommend
                out["recommended_plan"] = _safe_rec(lambda: recommend.recommend_b(out, _TB, closed))
                rmd = recommend.markdown(out["recommended_plan"])
                if rmd:
                    out["report"]["text"] += "\n\n" + rmd
        return out
    if sim["status"] != "COMPLETED":
        return out
    # Capture this plan before simulations for alternative dates replace the daily frame.
    _pa_est = _pa_upd = _pa_goal_p = None
    try:
        frame0, sched0 = getattr(eng, "_last_frame", None), getattr(eng, "_last_schedule", None)
        if frame0 is not None and sched0 is not None:
            pa = _program_attendance(eng)
            _pa_est = pa.estimate(plan["facility"], frame0, sched0, plan)
            names = [plan["facility"], E.FACILITIES[plan["facility"]][0], *ALIASES.get(plan["facility"], [])]
            if gl.get("goal_visitors") and not gl.get("target"):
                _pa_goal_p = pa.goal_probability(_pa_est, float(gl["goal_visitors"]))
            _pa_upd = pa.update(_pa_est, pa.load_actuals(), names)
    except Exception:  # noqa: BLE001  (실패해도 기존 결과는 그대로)
        # Optional goal or actuals processing must not erase the original point estimate.
        pass
    if include_program_attendance:
        out["program_attendance"] = None
        if _pa_est:
            from program_attendance import r10
            out["program_attendance"] = {
                "predicted": r10(_pa_est["point"]),
                "goal": gl["goal_visitors"] if _pa_goal_p is not None else None,
                "probability_pct": _pa_goal_p,
            }
    # v2: span-specific calibrated intervals + goal achievement probability (enhance.py, exp_intervals_v2.py)
    import enhance
    S_ = sim["summary"]
    sim["uncertainty"] = enhance.uncertainty_v2(plan["facility"], S_["baseline_visitors"], S_["with_program_visitors"],
                                                plan["start_date"], plan["end_date"], sim.get("uncertainty"))
    if gl.get("goal_visitors"):
        vw = (sim.get("target_audience") or {}).get("visitor_weighted") or {}
        if gl["target"] and vw.get("with_program"):
            out["goal_probability"] = enhance.goal_probability(plan["facility"], vw["with_program"], gl["goal_visitors"],
                                                               plan["start_date"], plan["end_date"], "목표층 인원")
        else:
            out["goal_probability"] = enhance.goal_probability(plan["facility"], S_["with_program_visitors"], gl["goal_visitors"],
                                                               plan["start_date"], plan["end_date"])
    from retrieval import Retriever
    global _RET, _VI
    _RET = _RET or Retriever()
    out["checks"] = eng.check_plan(plan, retriever=_RET)
    # v5.1 흥행 시나리오: '흥행 잠재력 높음'이면 참여 예측 인원 × 배수를 참고값으로 붙임(예상 숫자 자체는 그대로)
    _pp = (out.get("program_attendance") or {}).get("predicted")
    if _pp:
        from whatif.simulator import potential as POT
        for it in (out["checks"] or {}).get("items", []):
            if it.get("code") == POT.CODE:
                it.update(POT.scenario(_pp))
                it["message"] += POT.scenario_sentence(it)
    first, last = planning_window()
    out["planning_window"] = {"first_date": first.isoformat(), "last_date": last.isoformat(), "max_program_days": 182}
    exhibition_rec = None
    if include_program_attendance and _pa_est and gl["objective"] != "delta":
        import exhibition_planning
        windows, duration, exhibition_rec = exhibition_planning.compare(
            eng, pa, plan, closed, first, last, search_alternatives,
            gl.get("goal_visitors") if not gl.get("target") else None, sim, _pa_est, frame0)
        if _pa_goal_p is not None:
            out["goal_probability"] = {
                "goal": gl["goal_visitors"], "what": "전시 참여자", "predicted": windows["current"]["value"],
                "probability_pct": _pa_goal_p,
                "reading": "달성 가능성 높음" if _pa_goal_p >= 70 else "반반" if _pa_goal_p >= 40 else "달성 어려움",
                "method": "과거 전시 참여자 예측 오차 분포로 계산"}
        if search_alternatives:
            out["best_windows"] = windows
        out["duration_options"] = duration
    else:
        if search_alternatives:
            out["best_windows"] = eng.best_windows(plan, str(first), str(last),
                                                   objective=gl["objective"], step_days=14)
        # v3: duration what-if (same start, -4/-2/+2/+4 weeks), validated in exp_duration.py
        _use_t = bool(gl["target"] and ((sim.get("target_audience") or {}).get("visitor_weighted") or {}).get("with_program")
                      and gl.get("goal_visitors"))
        out["duration_options"] = enhance.duration_options(eng, plan, sim, gl.get("goal_visitors"), _use_t, max_end=str(last), max_days=182)
    out["explain"] = X.explain(eng, plan)
    out["sensitivity"] = X.sensitivity(eng, plan)
    out["scorecard"] = X.scorecard(eng, plan["facility"])
    if interview:
        import persona_interview as PI
        _VI = _VI or PI.VirtualInterview()
        out["interview"] = _safe_interview(lambda: _VI.run({**plan, "fee_type": fee or plan.get("fee_type")},
                                                           E.FACILITIES[plan["facility"]][1].lstrip("0"),
                                                           E.FACILITIES[plan["facility"]][0], n=n_personas, grounded=True))
    # integration: LG U+ links simulator, decision support and interview (integrate.py)
    import integrate
    months = sorted({d.month for d in pd.date_range(plan["start_date"], plan["end_date"])})
    out["weekday_contribution"] = integrate.weekday_contribution(eng, plan)
    out["segments"] = integrate.segment_ranking(eng, E.FACILITIES[plan["facility"]][1].lstrip("0"), months)
    out["decision_card"] = integrate.build_card(out, eng)
    if _pa_est and not exhibition_rec:   # v4: 기존 '목표 인원' 행의 문장에만 전시 기준 수치를 덧붙임(행·키 추가 없음)
        import program_attendance as PA
        for row in out["decision_card"].get("rows", []):
            if row.get("question") == "목표 인원을 달성할 수 있나" and isinstance(row.get("simulator"), str):
                row["simulator"] = row["simulator"] + " (시설 전체 기준)" + PA.card_sentence(_pa_est, _pa_upd, _pa_goal_p)
    facts = advisor.build_facts(sim, out["checks"], out.get("best_windows"), None, out.get("interview"), plan=out.get("plan"))   # v5: 체크리스트용 기획안
    facts["explain"] = out["explain"]["drivers"]
    facts["sensitivity"] = {"robustness": out["sensitivity"]["robustness"], "spread_pct": out["sensitivity"]["max_min_spread_pct"]}
    out["report"] = advisor.llm_report(facts)
    if _pa_est:   # v4: 전시 참여 추정을 시설 전체 결과보다 먼저 제시
        import program_attendance as PA
        md = PA.markdown(_pa_est, _pa_upd, gl.get("goal_visitors") if _pa_goal_p is not None else None, _pa_goal_p)
        t = out["report"].get("text") or ""
        out["report"]["text"] = md + "\n\n" + t
    card_md = integrate.card_markdown(out["decision_card"])
    if card_md:
        out["report"]["text"] = out["report"]["text"].rstrip() + "\n\n" + card_md
    # v3: 추천 기획안 — validated levers merged into one revised plan and re-simulated (recommend.py)
    import recommend
    out["recommended_plan"] = exhibition_rec or _safe_rec(lambda: recommend.recommend_a(out, eng, closed))
    out.setdefault("notices", []).append("미래 예측은 과거 관람 패턴과 평년 날씨에 기반한 참고값입니다. 장기 예측 정확도는 검증되지 않았습니다.")
    rmd = recommend.markdown(out["recommended_plan"])
    if rmd:
        out["report"]["text"] = out["report"]["text"].rstrip() + "\n\n" + rmd
    return out


_PA = None


def _program_attendance(eng):
    global _PA
    if _PA is None:
        import program_attendance as PA
        _PA = PA.ProgramAttendance(eng.progs, eng.fd)
    return _PA


def _safe_rec(fn):
    """A failure in the recommendation must never break the simulator / decision-support output."""
    try:
        return fn()
    except Exception as ex:  # noqa: BLE001
        return {"status": "NOT_AVAILABLE", "reason": f"추천 기획안을 만들지 못했습니다({type(ex).__name__}). 다른 결과는 정상입니다."}


_run_core = run


def _run_adopted(code, venue, event_type, time_, goal_visitors, genre, facility, period, closed="", goal="", program_name=None, description=None,
                 fee=None, interview=True, n_personas=8, search_alternatives=True, include_program_attendance=False) -> dict:
    """채택안(2026-11-27) 경로: 예술의전당·세종문화회관·국립중앙박물관 (whatif/adopted)."""
    from whatif.adopted import service as AS
    out = AS.run(code, facility, period, closed or "", goal or "", program_name, description, fee, venue, event_type, time_, goal_visitors,
                 parse_period, parse_closed, parse_goal, genre)
    if interview and out.get("status") == "COMPLETED":
        import persona_interview as PI
        global _VI
        _VI = _VI or PI.VirtualInterview()
        ad = out["adopted"]; v = AS.catalog.resolve_venue(code, ad["facility"]["venue"], out["plan"]["event_type"])
        ip = {**out["plan"], "fee_type": fee or out["plan"].get("fee_type")}
        if ad["inputs"]["recognition"] > 0:   # 보강2(E171 채택): 인지도 문장. 인지도 0 은 문장을 넣지 않음(중립)
            ip["description"] = ((ip.get("description") or "") + f"\n(대표 출연자·작품 인지도: {ad['inputs']['recognition_text']})").strip()
        out["interview"] = _safe_interview(lambda: _VI.run(ip, v["lg_facility_id"], f"{AS.catalog.NAMES[code]} {ad['facility']['venue']}", n=n_personas))
        AS.attach_interview(out, out["interview"])
    return out


def _interview_adopted(code, venue, event_type, goal_visitors, facility, period, closed="", goal="", program_name=None, description=None,
                       fee=None, interview=True, n_personas=8, **_ignored) -> dict:
    """인터뷰 전용(2026-11-29): _run_adopted 와 같은 인터뷰 입력(plan·홀·인지도 문구)으로 가상 인터뷰만 실행한다.
    TabPFN 예측·운영 조건·사례는 계산하지 않는다 — 인터뷰가 그 값들을 쓰지 않기 때문(인터뷰 서버의 예측 작업자 중복 제거)."""
    from whatif.adopted import service as AS
    out = AS.interview_context(code, period, closed or "", goal or "", program_name, description, fee, venue, event_type, goal_visitors,
                               parse_period, parse_closed, parse_goal)
    if out.get("status") != "COMPLETED":
        return out
    import persona_interview as PI
    global _VI
    _VI = _VI or PI.VirtualInterview()
    v0, rec, rtxt = out.pop("venue"), out.pop("recognition"), out.pop("recognition_text")
    v = AS.catalog.resolve_venue(code, v0["venue"], out["plan"]["event_type"])   # _run_adopted 와 같은 방식으로 홀을 다시 찾음
    ip = {**out["plan"], "fee_type": fee or out["plan"].get("fee_type")}
    if rec > 0:   # 보강2(E171 채택): 인지도 문장. 인지도 0 은 문장을 넣지 않음(중립) — _run_adopted 와 동일
        ip["description"] = ((ip.get("description") or "") + f"\n(대표 출연자·작품 인지도: {rtxt})").strip()
    out["interview"] = _safe_interview(lambda: _VI.run(ip, v["lg_facility_id"], f"{AS.catalog.NAMES[code]} {v['venue']}", n=n_personas))
    return out


def run_interview(*args, **kwargs) -> dict:
    """인터뷰 전용 입구(2026-11-29, POST /interview). 채택 시설(예술의전당·세종문화회관·국립중앙박물관)은 인터뷰만 계산하고,
    그 밖의 시설은 예전처럼 전체 실행(run)으로 인터뷰를 만든다."""
    venue, event_type, time_, goal_visitors, genre = (kwargs.pop(k, None) for k in ("venue", "event_type", "time", "goal_visitors", "genre"))
    from whatif.adopted import parse_facility as _adopted_facility
    code = _adopted_facility(kwargs.get("facility", args[0] if args else ""))
    if not code:
        return run(*args, venue=venue, event_type=event_type, time=time_, goal_visitors=goal_visitors, genre=genre, **kwargs)
    return _interview_adopted(code, venue, event_type, goal_visitors, *args, **kwargs)


def run(*args, **kwargs) -> dict:
    """Entry point. Adds input-interpretation notices (unsupported goal, holiday closures, closed dates) to the output
    and the report so the user sees exactly how the input was read."""
    venue, event_type, time_, goal_visitors, genre = (kwargs.pop(k, None) for k in ("venue", "event_type", "time", "goal_visitors", "genre"))
    from whatif.adopted import parse_facility as _adopted_facility
    code = _adopted_facility(kwargs.get("facility", args[0] if args else ""))
    out = _run_adopted(code, venue, event_type, time_, goal_visitors, genre, *args, **kwargs) if code else _run_core(*args, **kwargs)
    p = out.get("parsed_input", {})
    notes = ([p["facility"]["note"]] if (p.get("facility") or {}).get("note") else []) + list((p.get("goal") or {}).get("notes", []))         + list((p.get("closed") or {}).get("notes", []))
    per_ = p.get("period") or {}
    if per_.get("end_date") and per_["end_date"] < str(date.today()):
        notes.append(f"입력 기간({per_['start_date']}~{per_['end_date']})은 이미 지난 기간입니다. 결과는 모델 예측값이며 실제 실적과 다를 수 있습니다.")
    cl = p.get("closed") or {}
    if cl.get("closed_holidays"):
        notes.append("공휴일·명절 휴관으로 처리한 날: " + ", ".join(cl["closed_holidays"]))
    elif cl.get("closed_dates"):
        notes.append("지정 휴관일: " + ", ".join(cl["closed_dates"]))
    if (out.get("interview") or {}).get("status") == "UNAVAILABLE":
        notes.append(out["interview"]["reason"])
    out["notices"] = list(out.get("notices", [])) + notes
    if notes and out.get("report", {}).get("text"):
        out["report"]["text"] = "\n".join(["> 입력 해석 안내", *[f"> - {n}" for n in notes], ""]) + "\n" + out["report"]["text"]
    return out
