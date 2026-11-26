"""가상인터뷰 v3 (채택: E89·E92·E93·E94·E100B) — 숫자로 말할 수 없는 '왜, 무엇을 바꾸면'.

구성: LG 패널(기획 월) → 인물 생활 형태(LG 세그먼트)·방문 시간대·체류(LG 요일×시간대) → 기획안 정보·장르(LLM 1회)
→ 같은 시설·장르·3년 안 끝난 과거 프로그램 관람 후기(없으면 '근거 없음') → 자기소개식 인물 + 기획안 정보 + 과거 비교 질문(중립 지시문)
→ 걸림돌·동행자 비율은 코드 계산(국민문화예술활동조사 × LG 구성) → 대표 응답을 조사 비율에 맞게 고르기.
흥행·참여 예측용이 아님(검증 실패). LG 원본 수치는 LLM 에 보내지 않는다(인물 문장에는 나이·성별·구·시간대 말만).
"""
from __future__ import annotations

import json
import zlib
from concurrent.futures import ThreadPoolExecutor
from functools import lru_cache

import numpy as np
import pandas as pd

from whatif import config as C

from .facmodel import KIND, LG_ID, NAME, NMK

SYS_N = ("너는 한국에 사는 아래 인물이다. 그 사람의 생활 조건(나이, 성별, 거주지와 시설까지의 거리, 시간 여유, 평소 관람 습관)을 기준으로 "
         "솔직하게 답한다. 과장된 호의나 홍보 문구처럼 말하지 않는다. 반드시 요청한 JSON 형식으로만 답한다.")
SYS_A = "너는 공연·전시 기획 정보 정리 담당자다. JSON 으로만 답한다."
GENRES = {"전시": ["서양 미술 전시", "한국·아시아 전통 유물 전시", "세계 문화 전시", "근현대·현대 미술 전시", "기타 전시"],
          "공연": ["연극", "뮤지컬", "클래식 공연", "무용·발레", "국악·전통 공연", "대중음악·기타 공연"]}
ZL = {3: "오전", 4: "점심 무렵", 5: "늦은 오후", 6: "저녁", 7: "밤 늦게"}
SEXK = {"남성": "남자", "여성": "여자"}
OPTS = ["시간이 좀처럼 나지 않는다", "관심 있는 프로그램이 없다", "비용이 많이 든다", "가까운 곳에 시설이 없다", "관련 정보가 부족하다",
        "교통이 불편하다", "함께 관람할 사람이 없다", "편의시설이 불편하다", "기타"]
_T = {"전체": [20.3, 19.6, 16.4, 15.7, 14.0, 5.5, 5.0, 3.5, 0.1], "남성": [23.1, 20.7, 14.9, 14.6, 13.9, 4.9, 4.6, 3.3, 0.1],
      "여성": [17.5, 18.5, 17.8, 16.7, 14.1, 6.0, 5.5, 3.7, 0.1], "20대 미만": [23.6, 14.7, 30.8, 12.4, 9.2, 4.5, 2.1, 2.9, 0.0],
      "20대": [14.4, 18.4, 25.7, 18.5, 10.1, 5.6, 3.0, 4.3, 0.0], "30대": [26.6, 18.7, 16.4, 16.5, 11.2, 3.5, 2.8, 4.5, 0.0],
      "40대": [28.8, 20.7, 13.0, 14.0, 13.3, 3.3, 2.9, 3.9, 0.0], "50대": [26.7, 18.9, 13.8, 14.5, 14.8, 3.8, 4.7, 2.8, 0.1],
      "60대 이상": list((1721 * np.array([15.4, 20.8, 14.3, 16.1, 18.1, 6.3, 6.1, 2.8, 0.1]) + 1494 * np.array([6.0, 21.6, 12.6, 16.3, 17.1, 11.3, 11.7, 3.2, 0.2])) / 3215)}
T49 = {k: np.array(v, float) / np.sum(v) for k, v in _T.items()}     # 2025 국민문화예술활동조사 표49 걸림돌(단일 응답)
SEG = {"seg_1인가구": ("혼자 사는 1인 가구", ["20대", "30대", "40대", "50대"], None, "1인 가구"),
       "seg_2인가구": ("배우자·동거인과 둘이 사는 2인 가구", ["20대", "30대", "40대", "50대", "60대 이상"], None, "2인 가구"),
       "seg_시니어": ("은퇴 연령대의 시니어 가구", ["60대 이상"], None, None),
       "seg_중년_1인": ("혼자 사는 중년", ["40대", "50대"], None, "1인 가구"),
       "seg_중년_2인": ("자녀 없이 둘이 사는 중년", ["40대", "50대"], None, "2인 가구"),
       "seg_중년_자녀동거_중년": ("자녀와 함께 사는 중년 부모", ["40대", "50대"], None, "3인 이상 가구"),
       "seg_중년_자녀동거_자녀": ("부모와 함께 사는 성인 자녀", ["20대", "30대"], None, "3인 이상 가구"),
       "seg_키즈맘_미취학": ("미취학 자녀를 둔 엄마", ["30대", "40대"], "여성", "3인 이상 가구"),
       "seg_키즈맘_초등생": ("초등학생 자녀를 둔 엄마", ["30대", "40대"], "여성", "3인 이상 가구"),
       "seg_키즈맘_중학생": ("중학생 자녀를 둔 엄마", ["40대"], "여성", "3인 이상 가구")}
WK = {"주중": [0, 1, 2, 3, 4], "주말": [5, 6]}


@lru_cache(maxsize=1)
def _data():
    L = pd.read_parquet(C.DATA / "lgu_monthly.parquet"); L["FACL_ID"] = L.FACL_ID.astype(str)
    seg = [c for c in L.columns if c.startswith("seg_")]
    segw = {f: (g[seg].mul(g.frth, axis=0).sum() / g.frth.sum()) for f, g in L[L.FACL_ID.isin(LG_ID.values())].groupby("FACL_ID")}
    S = pd.read_parquet(C.DATA / "lgu_sevn.parquet", filters=[("FACL_ID", "in", list(LG_ID.values()))]); S["FACL_ID"] = S.FACL_ID.astype(str)
    P = pd.read_csv(C.DATA / "adopted_programs.csv", parse_dates=["start", "end"]); P["fid"] = P.fid.astype(str)
    rf = C.DATA / "private_reviews.json"
    RV = json.loads(rf.read_text(encoding="utf-8")) if rf.exists() else {}
    comp = json.loads((C.EVIDENCE / "adopted_evidence.json").read_text(encoding="utf-8"))["companion_tables"]
    return segw, S, P, RV, comp


def _enrich(fid, p, months, rng, segw, S):
    q = dict(p)
    cand = {k: v for k, v in segw.get(fid, pd.Series(dtype=float)).items() if k in SEG and p["age"] in SEG[k][1] and SEG[k][2] in (None, p["sex"]) and v > 0}
    if p["age"] == "20대 미만":
        q["life"], q["hh"] = "부모와 함께 사는 학생", "3인 이상 가구"
    elif cand:
        ks = list(cand); w = np.array([cand[k] for k in ks]); k = ks[rng.choice(len(ks), p=w / w.sum())]
        q["life"], q["hh"] = SEG[k][0], SEG[k][3]
    else:
        q["life"], q["hh"] = None, None
    s = S[(S.FACL_ID == fid) & S.dow.isin(WK.get(p["weekpart"], range(7))) & S.TMZN_CD.isin([3, 4, 5, 6, 7])]
    s2 = s[s.month.isin(months)]; s = s2 if len(s2) else s
    g = s.groupby("TMZN_CD").agg(v=("visits", "sum"), stay=("stay", "median"))
    if len(g):
        z = int(rng.choice(g.index, p=(g.v / g.v.sum()).to_numpy())); m = float(g.loc[z, "stay"])
        q["slot"], q["stay"] = ZL[z], ("한 시간 남짓" if m < 75 else ("한 시간 반쯤" if m < 105 else "두 시간 넘게"))
    return q


def _intro(q):
    t = f"저는 {q['age']} {SEXK.get(q['sex'], q['sex'])}이고 {q['district']}에 살아요."
    t += f" 이런 곳은 보통 {q['weekpart']} {q['slot']}에 가게 되고, 가면 {q['stay']} 머물러요." if q.get("slot") else f" 보통 {q['weekpart']}에 여유가 있어요."
    return t + (f" 집에서는 {q['life']}예요." if q.get("life") else "")


def _select_quotes(rows, table_rows, solo_idx, k=6, per_hh=True):
    df = pd.DataFrame(rows); out = []
    w = df.hh.fillna("기타").value_counts(normalize=True)
    for hh, share in w.items():
        n = max(1, int(round(k * share))); g = df[df.hh.fillna("기타") == hh]
        rate = (table_rows.get(hh) if per_hh and hh in table_rows else table_rows["전체"])[solo_idx]
        n_solo = int(round(n * rate)); solo, other = g[g.solo], g[~g.solo]
        pick = pd.concat([solo.head(n_solo), other.head(n - min(n_solo, len(solo)))]).head(n)
        out += pick.assign(target_solo=round(float(rate), 3)).to_dict("records")
    return out[:k]


def run(key: str, title: str, s: pd.Timestamp, e: pd.Timestamp, venue: str | None, description: str | None, months: list,
        n: int = 20, k: int = 6) -> dict:
    import persona_interview as PI
    llm = PI.LLM()
    if not llm.meaningful:
        return {"status": "UNAVAILABLE", "reason_code": "LLM_NOT_CONFIGURED", "reason": "LLM 이 설정되지 않아 가상인터뷰 v3 를 만들지 않았습니다(가짜 응답 없음)."}
    segw, S, P, RV, comp = _data(); fid = LG_ID[key]; kind = KIND[key]; fac = NAME[key]
    place = f"{fac} {venue}" if venue else fac
    desc = f" | 설명: {description[:300]}" if description else ""
    at = llm.json(SYS_A, f"[프로그램] {title} | {place} | {s:%Y-%m-%d}~{e:%Y-%m-%d}{desc}\n[질문] 기획안 정보로 쓸 속성을 짧게. JSON 키: \"장르\", \"주제\", \"시대·양식\", \"대상층\", \"특징\", "
                                f"\"장르분류\"({', '.join(GENRES[kind])} 중 하나)", tag="adopted_v3_attr") or {}
    genre = str(at.pop("장르분류", "")).strip()
    from .features import _norm
    known = P[(P.fid == fid) & (P.title.map(_norm) == _norm(title)) & ((P.start - s).abs() <= pd.Timedelta(days=7))]
    if len(known):   # 등록된 과거 프로그램은 미리 분류한 장르(E92)를 쓴다
        genre = str(known.genre.iloc[0])
    at_txt = " / ".join(f"{a}: {b}" for a, b in at.items())
    sim = P[(P.fid == fid) & (P.genre == genre) & (P.end < s) & (P.start >= s - pd.Timedelta(days=3 * 365))]
    names = list(dict.fromkeys(sim.title.tolist())); pool = [r for t, st in zip(sim.title, sim.start) for r in RV.get(f"{t}|{st:%Y-%m-%d}", [])]
    ps = PI.PanelBuilder().facility_panel(fid, months, n=n, seed=94) or PI.PanelBuilder().facility_panel(fid, None, n=n, seed=94)
    jobs = []
    for i, p in enumerate(ps):
        rng = np.random.default_rng(zlib.crc32(f"94|{title}|{i}".encode())); q = _enrich(fid, p, months, rng, segw, S)
        snip = [pool[j] for j in rng.choice(len(pool), min(6, len(pool)), replace=False)] if pool else []
        rev = ("[비슷한 과거 프로그램 관람 후기 일부]\n" + "\n".join(f"- {x['t']}: {x['d'][:120]}" for x in snip) + "\n(후기를 그대로 옮기지 말고 판단)\n\n") if snip else ""
        u = (f"[자기소개]\n{_intro(q)}\n(자기 상황은 판단의 배경일 뿐이다. 실제 사람처럼 관련 있을 때만 말한다.)\n\n" + rev +
             f"[기획안] {place} {kind} '{title}' ({s:%Y-%m-%d}~{e:%Y-%m-%d}, 기획 단계 — 아직 열리지 않았다고 가정)\n[기획안 정보] {at_txt}\n"
             f"[질문] 이 사람이 이 {kind}를 보러 갈지 고민할 때 실제로 신경 쓸 점(좋을 것 같은 점과 망설이는 점)을 이 사람의 말투로 2~3문장."
             + (" 비슷한 과거 프로그램과 비교해 이 기획안만의 다른 점이 판단에 어떻게 작용하는지 포함." if snip else "") +
             " JSON 키: \"thoughts\", \"change\"(무엇이 바뀌면 보러 갈지 한 문장)")
        jobs.append((q, u))
    def ask(j):
        try:
            return llm.json(SYS_N, j[1], tag="adopted_v3")
        except Exception:  # noqa: BLE001
            return None
    with ThreadPoolExecutor(PI.llm_concurrency(llm)) as ex:
        res = list(ex.map(ask, jobs))
    rows = [{"age": q["age"], "sex": q["sex"], "district": q["district"], "hh": q.get("hh"), "life": q.get("life"), "slot": q.get("slot"),
             "thoughts": str((o or {}).get("thoughts", "")), "change": str((o or {}).get("change", "")), "solo": "혼자" in str((o or {}).get("thoughts", ""))}
            for (q, _), o in zip(jobs, res) if o]
    if not rows:
        return {"status": "UNAVAILABLE", "reason_code": "PROVIDER_UNAVAILABLE", "reason": "LLM 응답을 받지 못했습니다."}
    tb = comp["전시" if kind == "전시" else "연극"]; cols = tb["cols"]; TR = {a: np.array(v) for a, v in tb["rows"].items()}
    use_rows = kind == "전시"     # 연극 성·연령 행은 검증 실패(E84) → 전국 행
    sel = _select_quotes(rows, TR, cols.index("혼자"), k, use_rows)
    cellB = lambda a, x: (lambda v: v / v.sum())(T49[a] * T49[x] / T49["전체"])  # noqa: E731
    bar = sum(cellB(r["age"], r["sex"]) for r in rows) / len(rows)
    if use_rows:
        cellC = lambda a, x: (lambda v: v / v.sum())(TR[a if a in TR else "전체"] * TR[x] / TR["전체"])  # noqa: E731
        compv = sum(cellC(r["age"], r["sex"]) for r in rows) / len(rows)
    else:
        compv = TR["전체"]
    return {"status": "COMPLETED", "provider": f"{llm.provider}:{llm.model}", "n_personas": len(rows), "genre": genre or None, "plan_attributes": at,
            "similar_past_programs": names[:8], "evidence_reviews": len(pool), "grounded": bool(pool),
            "panel_top_groups": pd.Series([f"{r['age']} {r['sex']}" for r in rows]).value_counts().head(5).to_dict(),
            "barriers_pct": dict(sorted(zip(OPTS, np.round(bar * 100, 1).tolist()), key=lambda t: -t[1])[:4]),
            "companions_pct": dict(zip(cols, np.round(compv * 100, 1).tolist())), "companions_basis": "성·연령 결합" if use_rows else "전국 기준(연극 성·연령 행 미검증)",
            "quotes": [{x: r[x] for x in ("age", "sex", "hh", "life", "slot", "thoughts", "change")} for r in sel],
            "numbers_from": "걸림돌·동행자 비율은 국민문화예술활동조사 × LG 구성(코드 계산), 문장은 LLM",
            "not_for": "흥행·참여 예측(검증 실패) — 홍보 문구·운영 방식 참고용", "disclaimer": "AI 가 생성한 가상 응답이며 실제 설문이 아닙니다."}
