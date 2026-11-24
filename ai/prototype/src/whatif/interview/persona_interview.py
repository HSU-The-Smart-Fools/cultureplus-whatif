"""Virtual interview with LG U+ Culture+ grounded personas (decision-support add-on, NOT a visitor-count model).

Design (benchmarks: Park et al. 2024 generative agents; Argyle et al. silicon sampling; PersonaCite evidence-grounded
personas; NN/g synthetic-user guidance; SiMUSation museum personas):
  1. WHO  : personas are quota-sampled from the facility's LG U+ Culture+ audience
            (FST sex x age joint for the plan's months/weekpart, THRD residence district, weekday/weekend share)
  2. FACTS: optional national survey facts (2024 국민문화예술활동조사 press release) as shared context
  3. ASK  : the LLM answers in character, JSON only (interest, intent, when, barrier, channel, comment)
  4. AGG  : answers are aggregated with the LG population weights; results are labelled as synthetic opinions and
            never change the simulator numbers.
Privacy: only categorical persona attributes (age band, sex, district name, weekpart) and the plan text leave the PC —
no LG U+ counts or shares are sent to the LLM provider.

LLM providers (env WHATIF_LLM_PROVIDER, auto by default):
  gemini  GEMINI_API_KEY (Google AI Studio free tier), model WHATIF_GEMINI_MODEL (default gemini-3.5-flash-lite; 3.8-flash returned 503/timeouts on the free tier)
  openai  OPENAI_API_KEY (paid — only when explicitly selected with WHATIF_LLM_PROVIDER=openai), model WHATIF_OPENAI_MODEL
          (v5.1 default gpt-6-luna: no temperature, reasoning_effort=none, store=false). Spend capped by WHATIF_LLM_BUDGET_USD.
          v5.1 adopted route for the interview (external LLM use of first-processed data approved 2026-11-24).
  local   WHATIF_LLM_URL (OpenAI-compatible: Ollama / LM Studio / vLLM on our own rented GPU, e.g. RunPod), model WHATIF_LLM_MODEL.
          Optional: WHATIF_LLM_API_KEY (Bearer, for a vLLM --api-key server), WHATIF_LLM_NO_THINK=1 (Qwen3 on vLLM: thinking off),
          WHATIF_LLM_TIMEOUT (seconds, default 120). v5.1: when WHATIF_LLM_URL is set, auto mode prefers local over gemini
          (persona prompts carry LG-derived categories and visit probabilities, never LG counts or raw files).
  mock    deterministic fake answers for pipeline tests (auto when no key) — results are meaningless
All responses are cached in results/interview_cache/ (reproducible, saves free quota).
"""
from __future__ import annotations

import hashlib
import json
import os
import random
import re
import threading
import time
import zlib
import urllib.error
import urllib.request
from pathlib import Path
from whatif import config as C  # noqa: E402  (all paths live in whatif/config.py)

import numpy as np
import pandas as pd

HERE = Path(__file__).resolve().parent
D, RES = C.DATA, C.EVIDENCE
CACHE = C.CACHE
CACHE.mkdir(parents=True, exist_ok=True)
AGES = ["20대 미만", "20대", "30대", "40대", "50대", "60대 이상"]
SEX = {"M": "남성", "F": "여성", "1": "남성", "2": "여성", "MALE": "남성", "FEMALE": "여성"}
BARRIERS = ["시간이 없다", "관심 있는 프로그램이 없다", "비용이 많이 든다", "가까운 곳에 시설이 없다(거리)",
            "정보가 부족하다", "함께 갈 사람이 없다", "건강·체력 문제", "문화예술 자체에 관심이 없다", "특별한 걸림돌 없음"]
CHANNELS = ["인스타그램 등 SNS", "포털 검색·블로그", "유튜브", "지인 추천", "현수막·지하철 광고", "문자·카카오 알림", "기관 홈페이지", "뉴스·기사"]
WHEN = ["주중 낮", "주중 저녁", "주말 낮", "주말 저녁", "가지 않음"]
NATIONAL_FACTS = ("[참고: 2024 국민문화예술활동조사(만 15세 이상 10,103명)] 지난 1년 문화예술행사 직접 관람률 63.0%, "
                  "분야별로 영화 57.0%, 대중음악 14.6%, 뮤지컬 6.4%, 연극 5.9%, 미술(전시) 5.6%. "
                  "관람을 어렵게 하는 요인: 시간이 나지 않음 23%, 관심 있는 프로그램 없음 17.3%, 비용 17.1%, 가까운 곳에 시설 없음 17%.")
# v5: 프롬프트용 참고 사실에서 걸림돌 비율을 뺐다(37번: 걸림돌 순위를 그대로 따라 고르는 유도 방지 — 걸림돌 수치는 설문 기준값으로 따로 계산).
NATIONAL_FACTS_V5 = ("[참고: 2024 국민문화예술활동조사(만 15세 이상 10,103명)] 지난 1년 문화예술행사 직접 관람률 63.0%, "
                     "분야별로 영화 57.0%, 대중음악 14.6%, 뮤지컬 6.4%, 연극 5.9%, 미술(전시) 5.6%. 전시를 거의 보지 않는 사람이 대부분이다.")
REAL_BARRIERS_2024 = {"시간이 없다": 23.0, "관심 있는 프로그램이 없다": 17.3, "비용이 많이 든다": 17.1,
                      "가까운 곳에 시설이 없다(거리)": 17.0}   # remaining 25.6% = other categories combined


# ====================================================================== LLM client
def _load_env_file():
    """Read KEY=VALUE lines from whatif_v2/.env (keys stay local; never printed)."""
    f = C.ENV_FILE
    if f.exists():
        for line in f.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.strip().startswith("#"):
                k, v = line.split("=", 1)
                if not os.environ.get(k.strip()):   # v5.1: 비어 있는 환경값(예: compose 기본값 "")은 없는 것으로 보고 키 파일 값을 씀
                    os.environ[k.strip()] = v.strip().strip('"').strip("'")


_load_env_file()


class LLM:
    def __init__(self, provider: str | None = None, model: str | None = None, min_interval: float | None = None):
        p = provider or os.getenv("WHATIF_LLM_PROVIDER")
        if not p:
            p = "local" if os.getenv("WHATIF_LLM_URL") else "gemini" if os.getenv("GEMINI_API_KEY") else "mock"
        self.provider = p
        self.model = model or {"gemini": os.getenv("WHATIF_GEMINI_MODEL", "gemini-3.5-flash-lite"),
                               "openai": os.getenv("WHATIF_OPENAI_MODEL", "gpt-6-luna"),
                               "local": os.getenv("WHATIF_LLM_MODEL", "exaone3.5:7.8b"), "mock": "mock"}[p]
        self.min_interval = float(min_interval if min_interval is not None else os.getenv("WHATIF_LLM_MIN_INTERVAL", 4.5 if p == "gemini" else 0))
        self._last = 0.0
        self.calls = self.cache_hits = 0
        self.fallback_from = None

    @property
    def meaningful(self) -> bool:
        return self.provider != "mock"

    def _key(self, system, user, temperature, tag):
        h = hashlib.sha256(json.dumps([self.provider, self.model, system, user, temperature, tag], ensure_ascii=False).encode()).hexdigest()
        return CACHE / f"{h[:32]}.json"

    def json(self, system: str, user: str, temperature: float = 0.7, tag: str = "", mock_fn=None) -> dict:
        path = self._key(system, user, temperature, tag)
        if path.exists():
            self.cache_hits += 1
            return json.loads(path.read_text(encoding="utf-8"))
        if self.provider == "mock":
            out = mock_fn() if mock_fn else {}
        else:
            try:
                text = self._call(system, user, temperature)
            except (QuotaExceeded, RuntimeError) as ex:
                # free-tier quota or outage -> optionally switch once to a fallback backend. v3.2: OFF by default so a
                # stray OPENAI_API_KEY (e.g. a system environment variable) never triggers paid calls; opt in with
                # WHATIF_LLM_FALLBACK=openai:gpt-5.4-mini (still budget-guarded by the spend ledger)
                fb = os.getenv("WHATIF_LLM_FALLBACK", "none")
                if fb == "none" or self.fallback_from or ":" not in fb or isinstance(ex, BudgetExceeded):
                    raise
                prov, model = fb.split(":", 1)
                if prov == self.provider or (prov == "openai" and not os.getenv("OPENAI_API_KEY")):
                    raise
                self.fallback_from = f"{self.provider}:{self.model} ({str(ex)[:60]})"
                self.provider, self.model, self.min_interval = prov, model, 0.0
                return self.json(system, user, temperature, tag, mock_fn)
            out = _parse_json(text)
        path.write_text(json.dumps(out, ensure_ascii=False), encoding="utf-8")
        return out

    def _call(self, system, user, temperature, retries=6) -> str:
        for k in range(retries):
            wait = self.min_interval - (time.time() - self._last)
            if wait > 0:
                time.sleep(wait)
            self._last = time.time()
            try:
                self.calls += 1
                if self.provider == "gemini":
                    url = f"https://generativelanguage.googleapis.com/v1beta/models/{self.model}:generateContent"
                    body = {"systemInstruction": {"parts": [{"text": system}]},
                            "contents": [{"role": "user", "parts": [{"text": user}]}],
                            "generationConfig": {"temperature": temperature, "responseMimeType": "application/json"}}
                    hdr = {"Content-Type": "application/json", "x-goog-api-key": os.environ["GEMINI_API_KEY"]}
                    r = _post(url, body, hdr)
                    return r["candidates"][0]["content"]["parts"][0]["text"]
                url = ("https://api.openai.com/v1/chat/completions" if self.provider == "openai" else os.environ["WHATIF_LLM_URL"])
                hdr = {"Content-Type": "application/json"}
                body = {"model": self.model, "response_format": {"type": "json_object"},
                        "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}]}
                if self.provider == "openai" and self.model.startswith("gpt-6"):
                    # v5.1: GPT-6 family (backend OPENAI_INTERVIEW.md와 같은 형식) — temperature 미전송, 생각 단계 없음
                    body["reasoning_effort"] = os.getenv("WHATIF_REASONING_EFFORT", "none")
                elif self.model.startswith(("gpt-5", "o3", "o4")):   # reasoning models: fixed temperature, low effort keeps cost down
                    body["reasoning_effort"] = os.getenv("WHATIF_REASONING_EFFORT", "low")
                else:
                    body["temperature"] = temperature
                if self.provider == "openai":
                    hdr["Authorization"] = "Bearer " + os.environ["OPENAI_API_KEY"]
                    body["store"] = False                                  # v5.1: 응답 저장(Stored completions) 안 함
                    LEDGER.check(self.model)
                timeout = 120
                if self.provider == "local":   # v5.1: our own vLLM/Ollama server (e.g. RunPod) — key and options from env only
                    if os.getenv("WHATIF_LLM_API_KEY"):
                        hdr["Authorization"] = "Bearer " + os.environ["WHATIF_LLM_API_KEY"]
                    hdr["User-Agent"] = "cultureplus-whatif-ai/5.1 (virtual-interview)"   # proxy (Cloudflare) rejects the default Python UA
                    if os.getenv("WHATIF_LLM_NO_THINK", "0") == "1":
                        body["chat_template_kwargs"] = {"enable_thinking": False}
                    timeout = float(os.getenv("WHATIF_LLM_TIMEOUT", "120"))
                r = _post(url, body, hdr, timeout=timeout)
                if self.provider == "openai":
                    LEDGER.add(self.model, r.get("usage", {}))
                return r["choices"][0]["message"]["content"]
            except urllib.error.HTTPError as e:
                body_txt = e.read()[:400]
                if e.code == 429 and re.search(rb"quota|billing|exceeded", body_txt, re.I):
                    raise QuotaExceeded(f"{self.provider} daily/plan quota exceeded") from None   # never wait on a quota
                if e.code in (429, 500, 502, 503) and k < retries - 1:
                    time.sleep(min(60, 5 * 2 ** k))
                    continue
                raise RuntimeError(f"{self.provider} HTTP {e.code}: {body_txt[:300]!r}") from None
            except (TimeoutError, urllib.error.URLError, ConnectionError) as e:
                if k < retries - 1:
                    time.sleep(min(60, 5 * 2 ** k))
                    continue
                raise RuntimeError(f"{self.provider} network error: {e}") from None
        raise RuntimeError("LLM retries exhausted")


class QuotaExceeded(RuntimeError):
    """Provider quota exhausted (e.g. Gemini free daily limit) — fail fast, never sleep-retry."""


class BudgetExceeded(RuntimeError):
    pass


class Ledger:
    """Paid-API spend ledger (results/openai_spend.json). Cost from the usage the API returns x list prices
    (USD per 1M tokens, 2026: gpt-6-luna 0.10/0.50, gpt-6.1-terra 1.00/5.00, gpt-4.1-mini 0.40/1.60, gpt-5.4-mini 0.75/4.50,
    gpt-5.4 2.50/15). Reasoning tokens are billed as output and are included in completion_tokens. A call is refused if the
    spend would pass the budget. v5.1: thread-safe (persona questions are sent concurrently)."""
    PRICE = {"gpt-6-luna": (0.10, 0.50), "gpt-6.1-terra": (1.00, 5.00),
             "gpt-4.1-mini": (0.40, 1.60), "gpt-4o-mini": (0.15, 0.60), "gpt-4.1": (2.0, 8.0), "gpt-5.4-mini": (0.75, 4.50),
             "gpt-5.4": (2.50, 15.0), "gpt-5-mini": (0.25, 2.0), "gpt-5.4-nano": (0.20, 1.25)}
    SAFETY_PER_CALL = 0.05   # worst-case reserve for the next call

    def __init__(self, path: Path, budget: float):
        self.path, self.budget = path, budget
        self._lock = threading.Lock()
        self.d = json.loads(path.read_text(encoding="utf-8")) if path.exists() else {"spent_usd": 0.0, "by_model": {}}

    def _price(self, model):
        for k in sorted(self.PRICE, key=len, reverse=True):
            if model.startswith(k):
                return self.PRICE[k]
        return (5.0, 20.0)   # unknown model -> assume expensive

    def check(self, model):
        with self._lock:
            if self.d["spent_usd"] + self.SAFETY_PER_CALL > self.budget:
                raise BudgetExceeded(f"budget ${self.budget:.2f} reached (spent ${self.d['spent_usd']:.4f})")

    def add(self, model, usage):
        with self._lock:
            self._add(model, usage)

    def _add(self, model, usage):
        pi, po = self._price(model)
        cost = (usage.get("prompt_tokens", 0) * pi + usage.get("completion_tokens", 0) * po) / 1e6
        m = self.d["by_model"].setdefault(model, {"calls": 0, "prompt_tokens": 0, "completion_tokens": 0, "usd": 0.0})
        m["calls"] += 1
        m["prompt_tokens"] += usage.get("prompt_tokens", 0)
        m["completion_tokens"] += usage.get("completion_tokens", 0)
        m["usd"] = round(m["usd"] + cost, 6)
        self.d["spent_usd"] = round(self.d["spent_usd"] + cost, 6)
        self.path.write_text(json.dumps(self.d, indent=2), encoding="utf-8")


LEDGER = Ledger(C.LEDGER_FILE, float(os.getenv("WHATIF_LLM_BUDGET_USD", "6.80")))


def _post(url, body, hdr, timeout=120):
    req = urllib.request.Request(url, json.dumps(body).encode(), hdr)
    return json.loads(urllib.request.urlopen(req, timeout=timeout).read())


def _parse_json(text: str) -> dict:
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        m = re.search(r"\{.*\}", text, re.S)
        return json.loads(m.group(0)) if m else {"_raw": text[:500]}


# ====================================================================== personas from LG U+
def _fst_joint() -> pd.DataFrame:
    # v3.2: bundled aggregate only (built once from the raw LG U+ FST table; the raw CSV is not shipped)
    return pd.read_parquet(C.LGU_FST_JOINT)


def _quota(weights: pd.Series, n: int) -> pd.Series:
    """Largest-remainder allocation of n personas to cells (stable, low-variance sampling)."""
    w = weights / weights.sum() * n
    base = np.floor(w).astype(int)
    rem = (w - base).sort_values(ascending=False)
    base[rem.index[: n - base.sum()]] += 1
    return base[base > 0]


def _region(code: int, name: str, home_code) -> str:
    if code == -1:
        return "알 수 없음"
    if home_code is not None and code == home_code:
        return "시설과 같은 자치구(가까움)"
    s = str(code)
    if s.startswith("11"):
        return "서울 다른 자치구"
    if s.startswith(("41", "28")):
        return "수도권(경기·인천)"
    return "비수도권"


class PanelBuilder:
    def __init__(self):
        self.joint = _fst_joint()
        self.cat = pd.read_parquet(D / "lgu_catchment.parquet")
        self.L = pd.read_parquet(D / "lgu_monthly.parquet")

    def facility_panel(self, fid: str, months=None, n: int = 8, seed: int = 0, ages=None, propensity: dict | None = None) -> list[dict]:
        """Quota sample of personas from the facility's LG audience. `ages` restricts to a target group (optional).
        propensity {(age, 'MALE'|'FEMALE'): visits/person} turns the 'people around the facility' mix into a
        'likely visitors' mix (서울서베이 exhibition+museum visits; validated direction in exp_interview_v2.py E2)."""
        rng = random.Random(seed)
        j = self.joint[self.joint.FACL_ID == fid]
        if months:
            j = j[j.month.isin(list(months))]
        if ages:
            j = j[j.age.isin(ages)]
        if j.empty:
            return []
        cells = j.groupby(["wp", "sex", "age"]).cnt.sum()
        if propensity:
            cells = (cells * np.array([propensity.get((a, str(x)), np.nan) for _, x, a in cells.index])).dropna()
        alloc = _quota(cells, n)
        c = self.cat[self.cat.FACL_ID == fid]
        home = c.groupby("RESD_CCW_CD").VIST_POPL_CNT.sum().drop(index=-1, errors="ignore").idxmax() if len(c) else None
        out = []
        for (wp, sex, age), k in alloc.items():
            res = c[c.wp == wp].groupby(["RESD_CCW_CD", "RESD_CCW_NM"]).VIST_POPL_CNT.sum()
            for _ in range(int(k)):
                (code, name) = rng.choices(list(res.index), weights=list(res.values))[0] if len(res) else (-1, "알 수 없음")
                out.append({"age": age, "sex": SEX.get(str(sex), str(sex)), "district": re.sub(r"\(.*\)", "", name),
                            "region": _region(int(code), name, home), "weekpart": wp,
                            "weight": float(cells[(wp, sex, age)] / cells.sum() / k)})
        tot = sum(p["weight"] for p in out)
        for i, p in enumerate(out):
            p["weight"] /= tot
            p["id"] = f"P{i + 1:02d}"
        return out

    @staticmethod
    def generic_panel(n: int = 8, seed: int = 0) -> list[dict]:
        """Generic Korean adults (approx. 2024 resident population 15+, no facility information)."""
        ages = {"20대 미만": 0.05, "20대": 0.14, "30대": 0.14, "40대": 0.16, "50대": 0.18, "60대 이상": 0.33}
        regions = {"서울": 0.18, "수도권(경기·인천)": 0.32, "비수도권 대도시": 0.2, "비수도권 중소도시·읍면": 0.30}
        cells = pd.Series({(a, s): w / 2 for a, w in ages.items() for s in ("남성", "여성")})
        alloc = _quota(cells, n)
        rng = random.Random(seed)
        out = []
        for (a, s), k in alloc.items():
            for _ in range(int(k)):
                r = rng.choices(list(regions), weights=list(regions.values()))[0]
                out.append({"age": a, "sex": s, "district": r, "region": r, "weekpart": rng.choice(["주중", "주말"]),
                            "weight": 1.0 / n})
        for i, p in enumerate(out):
            p["id"] = f"G{i + 1:02d}"
        return out


# ====================================================================== grounding (v2)
class Grounding:
    """Attach evidence to an LG persona (literature: real-answer grounded agents >> demographic-only personas).
    twin      : a REAL 서울서베이 2025 respondent with the same age band, sex and district (fallback: same age, sex)
    narrative : an NVIDIA Nemotron-Personas-Korea persona (CC BY 4.0) with the same age band, sex, district
    Validated in exp_interview_v2.py E1: LLM + real answers AUC 0.725 vs demographics-only 0.572; after Platt
    calibration Brier 0.0885 (best; logistic 0.0956, prevalence 0.0991)."""

    def __init__(self):
        self.S = pd.read_parquet(D / "seoul_survey_culture.parquet") if (D / "seoul_survey_culture.parquet").exists() else None
        self.N = pd.read_parquet(D / "nemotron_personas.parquet") if (D / "nemotron_personas.parquet").exists() else None
        v = RES / "interview_v2_validation.json"
        self.calib = None
        if v.exists():
            e = json.loads(v.read_text(encoding="utf-8"))["E1_twin_test"]["C4_llm_demo_real_answers"]
            self.calib = {"factor": round(e["actual_pct"] / e["mean_pred_pct"], 3), "llm_mean_pct": e["mean_pred_pct"],
                          "real_pct": e["actual_pct"]}

    def propensity(self):
        if self.S is None:
            return None
        g = self.S.groupby(["age", "sex"]).apply(lambda x: np.average(x.exhibition_visits + x.museum_visits, weights=x.weight))
        return {(a, {"남성": "MALE", "여성": "FEMALE"}[s]): float(v) + 1e-3 for (a, s), v in g.items()}

    def enrich(self, p: dict, seed: int, mode: str = "visitors") -> dict:
        """mode 'visitors': the real twin is drawn with probability proportional to (exhibition+museum visits) x survey
        weight = how often such people actually appear among visitors (size-biased sampling).
        mode 'non_visitors': twin drawn among residents with 0 exhibition/museum visits (barrier insights).
        mode 'residents': plain survey-weighted draw (general population of the catchment)."""
        p = dict(p)
        if self.S is not None:
            base = self.S[(self.S.age == p["age"]) & (self.S.sex == p["sex"])]
            c = base[base.district == p["district"]]
            vis = lambda d: d[(d.exhibition_visits + d.museum_visits) > 0]
            if mode == "visitors":
                c = vis(c) if len(vis(c)) >= 3 else vis(base)
                w = (c.exhibition_visits + c.museum_visits) * c.weight
            elif mode == "non_visitors":
                c = c[c.visited_exh_or_museum == 0] if len(c[c.visited_exh_or_museum == 0]) else base[base.visited_exh_or_museum == 0]
                w = c.weight
            else:
                c = c if len(c) else base
                w = c.weight
            if len(c):
                t = c.iloc[int(np.random.default_rng(seed).choice(len(c), p=(w / w.sum()).values))]
                sat = {1: "매우 불만족", 2: "다소 불만족", 3: "보통", 4: "다소 만족", 5: "매우 만족"}
                p["twin"] = {"rid": t.rid, "exhibition": int(t.exhibition_visits), "museum": int(t.museum_visits),
                             "film": int(t.film_visits), "popular_show": int(t.popular_show_visits),
                             "theatre": int(t.theatre_visits), "leisure_weekday": t.leisure_weekday,
                             "leisure_weekend": t.leisure_weekend, "edu": t.edu, "income": t.income, "job": t.job,
                             "marital": t.marital, "culture_sat": sat.get(t.sat_facility, "무응답"),
                             "visited_exh_or_museum": int(t.visited_exh_or_museum)}
        if self.N is not None:
            c = self.N[(self.N.age_band == p["age"]) & (self.N.sex == p["sex"]) & (self.N.gu == p["district"])]
            if c.empty:
                c = self.N[(self.N.age_band == p["age"]) & (self.N.sex == p["sex"])]
            if len(c):
                n = c.iloc[seed % len(c)]
                p["narrative"] = {"occupation": n.occupation, "persona": n.persona, "arts": n.arts_persona}
        return p


# ====================================================================== v4 visit-probability model (numbers from data, not the LLM)
ANSWER_KEYS = ("interest", "intent", "when", "barrier", "channel", "comment", "would_change_mind", "evidence", "visit_probability")
_SURVEY_CAT = ["sex", "age", "district", "edu", "income", "marital", "job", "leisure_weekday", "leisure_weekend"]
_SURVEY_NUM = ["film_visits", "popular_show_visits", "theatre_visits", "music_dance_visits", "sat_facility", "sat_program", "sat_cost"]
POP = {"서울": 9.39e6, "수도권(경기·인천)": 16.7e6, "비수도권": 25.1e6}      # 2025 주민등록 인구(근사, 공개 통계)


class VisitModel:
    """v4: 인물별 '이 기간 방문 가능성'을 LLM 대신 데이터로 계산 (whatif_consulting_experiments/32_v4_build/validate_interview32.py).
      μ  = 포아송 회귀(서울서베이 2025, 인구통계 + 다른 문화 관람·여가·만족도; 전시·박물관 횟수는 특성 제외)
           실제 횟수를 가린 시험: 서울서베이 34,184명 5겹 교차검증 AUC 0.76(대표값; 참고로 31번 200명 소표본 비교는 0.82 vs LLM 0.65~0.71)
      λ  = 감마-포아송 축소: 연결된 실제 응답자의 지난 1년 전시+박물관 횟수 c 와 μ 결합 (산포 a≈0.41)
      p  = 1 − ((a/μ+1) / (a/μ+1+t))^(a+c),  t = 기간(일)/365 × 거주지 접근성(LG U+ 거주지 분포 ÷ 인구, LG 방문자 가중 평균 = 1)
    LG 인원값은 LLM 으로 보내지 않는다(확률 숫자 1개만 전달)."""

    def __init__(self, S: pd.DataFrame | None, catchment: pd.DataFrame | None):
        self.ok = False
        self.cat = catchment
        self._acc = {}
        if S is None or len(S) < 1000:
            return
        try:
            from sklearn.linear_model import PoissonRegressor
            from sklearn.preprocessing import OneHotEncoder
            self.S = S.set_index("rid", drop=False)
            self.enc = OneHotEncoder(handle_unknown="ignore", min_frequency=20, sparse_output=False)
            X = self._X(S, fit=True)
            y = (S.exhibition_visits + S.museum_visits).clip(upper=60).to_numpy(float)
            self.m = PoissonRegressor(alpha=1e-3, max_iter=600).fit(X, y, sample_weight=S.weight)
            mu = self.m.predict(X)
            self.a = float(np.sum(mu ** 2) / max(np.sum((y - mu) ** 2 - mu), 1e-6))
            w = S.weight / S.weight.sum()
            self.gu_pop = (w.groupby(S.district).sum() * POP["서울"]).to_dict()
            self.mu_by_as = pd.Series(mu, index=S.index).groupby([S.age, S.sex]).mean().to_dict()
            self.ok = True
        except Exception:  # noqa: BLE001
            self.ok = False

    def _X(self, d: pd.DataFrame, fit: bool = False):
        c = d[_SURVEY_CAT].astype(str)
        Xc = self.enc.fit_transform(c) if fit else self.enc.transform(c)
        return np.hstack([Xc, np.log1p(d[_SURVEY_NUM].clip(lower=0).fillna(0).to_numpy(float))])

    def access(self, fid: str) -> dict:
        """거주지 범주별 상대 접근성 = (LG 방문자 비중 / 인구 비중), LG 방문자 가중 평균이 1이 되게 정규화."""
        if fid in self._acc:
            return self._acc[fid]
        out = {}
        try:
            c = self.cat[(self.cat.FACL_ID == fid) & (self.cat.RESD_CCW_CD != -1)]
            g = c.groupby(["RESD_CCW_CD", "RESD_CCW_NM"]).VIST_POPL_CNT.sum()
            if len(g):
                home = int(g.groupby(level=0).sum().idxmax())
                home_nm = re.sub(r"\(.*\)", "", str(g.loc[home].index[0]))
                cls = lambda code: ("시설과 같은 자치구(가까움)" if code == home else "서울 다른 자치구" if str(code).startswith("11")
                                    else "수도권(경기·인천)" if str(code).startswith(("41", "28")) else "비수도권")
                v = g.groupby(lambda ix: cls(ix[0])).sum()
                hp = float(self.gu_pop.get(home_nm, POP["서울"] / 25))
                pop = {"시설과 같은 자치구(가까움)": hp, "서울 다른 자치구": POP["서울"] - hp,
                       "수도권(경기·인천)": POP["수도권(경기·인천)"], "비수도권": POP["비수도권"]}
                share_v = v / v.sum()
                ratio = {k: float(share_v.get(k, 0)) / (pop[k] / sum(pop.values())) for k in pop}
                norm = sum(float(share_v.get(k, 0)) * ratio[k] for k in pop) or 1.0
                out = {k: max(ratio[k] / norm, 0.02) for k in pop}
        except Exception:  # noqa: BLE001
            out = {}
        self._acc[fid] = out
        return out

    def prob(self, persona: dict, days: int, fid: str | None) -> float | None:
        if not self.ok:
            return None
        tw = persona.get("twin") or {}
        rid = tw.get("rid")
        if rid is not None and rid in self.S.index:
            row = self.S.loc[[rid]]
            mu = float(self.m.predict(self._X(row))[0])
            c = float(min(int(row.exhibition_visits.iloc[0]) + int(row.museum_visits.iloc[0]), 60))
        else:
            mu = float(self.mu_by_as.get((persona.get("age"), persona.get("sex")), np.mean(list(self.mu_by_as.values()))))
            c = 0.0 if persona.get("_mode") == "non_visitors" else None
        acc = self.access(fid).get(persona.get("region"), 1.0) if fid else 1.0
        t = max(days, 1) / 365.0 * acc
        b = self.a / max(mu, 1e-4) + 1
        if c is None:                                   # 실제 응답자 없음: 사전분포 예측
            p = 1 - (self.a / (self.a + mu * t)) ** self.a
        else:
            p = 1 - (b / (b + t)) ** (self.a + c)
        return round(float(min(max(p, 0.0), 0.95)) * 100, 1)


_VM = None


def visit_model() -> VisitModel:
    global _VM
    if _VM is None:
        S = pd.read_parquet(D / "seoul_survey_culture.parquet") if (D / "seoul_survey_culture.parquet").exists() else None
        cat = pd.read_parquet(D / "lgu_catchment.parquet") if (D / "lgu_catchment.parquet").exists() else None
        if cat is not None:
            cat = cat.assign(FACL_ID=cat.FACL_ID.astype(str))
        _VM = VisitModel(S, cat)
    return _VM


def _barrier_dist(o: dict) -> dict | None:
    """LLM 이 준 '상위 3개 + 확률'을 보기 분포로 정규화(27·30번: 단일 선택 대비 분포 오차 절반)."""
    top = o.get("barrier_top3")
    if not isinstance(top, list):
        return None
    d = {}
    for t in top:
        if not isinstance(t, dict):
            continue
        v = str(t.get("barrier") or t.get("value") or "")
        v = v if v in BARRIERS else next((b for b in BARRIERS if b[:4] in v or (len(v) >= 2 and v in b)), None)
        try:
            p = float(t.get("prob", t.get("probability", 0)))
        except (TypeError, ValueError):
            p = 0.0
        if v and p > 0:
            d[v] = d.get(v, 0.0) + p
    s = sum(d.values())
    return {k: v / s for k, v in d.items()} if s > 0 else None


# ====================================================================== v4.1 survey-first barrier / LG-first timing
# 34번 트랙 B: 같은 집단 설문 ≈ 정답, 설문 기준값 + LLM 보정만 소폭 개선, LLM 단독·페르소나 합산은 오차 큼 → 걸림돌 비율은 설문 값.
# 33·27번: '언제' 응답은 LLM 이 주말을 과장 → 방문 시기 구성은 LG U+ 에서 코드로 계산, LLM 은 기획안 특성 조정만(폭 제한).
_T49 = None
_LGW = None


def _t49() -> dict | None:
    global _T49
    if _T49 is None:
        f = RES / "barrier_prior_t49.json"
        _T49 = json.loads(f.read_text(encoding="utf-8")) if f.exists() else {}
    return _T49 or None


def _t49_vectors(personas: list[dict]):
    """인물별 표 49 걸림돌 분포(합 1)와 가중치. 없으면 None."""
    P = _t49()
    if not P or not personas:
        return None
    rows = {k: np.asarray(v, float) for k, v in P["rows"].items()}
    tot, smap = rows["전체"], P["service_map"]
    V, W = [], []
    for p in personas:
        ages = P["age_map"].get(p.get("age"))
        age_row = np.mean([rows[r] for r in ages], axis=0) if ages else tot
        sx = SEX.get(str(p.get("sex")), p.get("sex"))
        r = np.clip(age_row + (rows[sx] - tot if sx in rows else 0), 0, None)
        v = np.array([sum(r[i] for i in idx) for idx in smap.values()])
        if v.sum() <= 0:
            continue
        V.append(v / v.sum()); W.append(float(p.get("weight") or 1.0))
    if not V or sum(W) <= 0:
        return None
    return list(smap), np.array(V), np.array(W)


def survey_barrier_prior(personas: list[dict]) -> dict | None:
    """2025 국민문화예술활동조사 표 49(전국)를 패널 성·연령 구성으로 가중한 걸림돌 분포(%) — LLM 미사용.
    표 49 에 관람층/비관람층/타깃층 구분이 없어 세 패널 모두 '전국값 기준'(구성만 다름)."""
    tv = _t49_vectors(personas)
    if tv is None:
        return None
    labels, V, W = tv
    acc = (V * W[:, None]).sum(axis=0) / W.sum()
    return {k: round(100 * float(x), 1) for k, x in sorted(zip(labels, acc), key=lambda t: -t[1])}


def dist_top(dist: dict, boot_dists: list[dict], n: int, need: float = 0.8) -> dict:
    """barrier_top 형식({value, support_pct, stable, candidates, n})을 분포와 같은 출처로 만든다.
    value = 분포의 1위, support_pct = 재표본 분포에서 같은 보기가 1위인 비율."""
    if not dist:
        return {}
    top = max(dist, key=dist.get)
    sup = float(np.mean([max(b, key=b.get) == top for b in boot_dists if b])) if boot_dists else 1.0
    return {"value": top, "support_pct": round(100 * sup), "stable": sup >= need,
            "candidates": [k for k, _ in sorted(dist.items(), key=lambda t: -t[1])[:2]], "n": int(n)}


def survey_barrier_top(personas: list[dict], shift: dict | None = None, n_boot: int = 300) -> dict:
    """표 49 기준 걸림돌 1위 — 인물 재추출로 지지율(서비스의 다른 '재표본 지지'와 같은 방식). shift: LLM 보정분(%p)."""
    tv = _t49_vectors(personas)
    if tv is None:
        return {}
    labels, V, W = tv
    rng = np.random.default_rng(12345)

    def dist(idx):
        a = (V[idx] * W[idx][:, None]).sum(axis=0) / W[idx].sum() * 100
        d = {k: max(0.0, float(x) + float((shift or {}).get(k, 0.0))) for k, x in zip(labels, a)}
        return d
    full = dist(np.arange(len(W)))
    boots = [dist(rng.integers(0, len(W), len(W))) for _ in range(n_boot)]
    return dist_top(full, boots, len(W))


LEVELS_TXT = ["성·연령·거주지 일치", "성·연령 일치", "연령 일치", "전체에서"]
# v5: caveats 고정 표지 — 프론트·백엔드는 문장 대신 이 표지로 판별(docs/v5_화면_가이드.md). 바꾸면 tests/test_v5_contract_values.py 가 실패한다.
MARK = {"virtual": "[가상 응답]", "measured": "[실측 반응 있음]", "no_measured": "[실측 응답 없음]", "synthetic": "[SYNTHETIC 포함 — 시험용 가상 샘플, 실측 아님]",
        "vp_model": "[방문 가능성 출처: 데이터 모델]", "rank": "[주의: 순위 판단 금지]",
        "when_lg": "[방문 시기 출처: LG U+]", "when_llm": "[방문 시기 출처: 가상 응답]",
        "barrier_survey": "[걸림돌 출처: 설문 기준]", "barrier_measured": "[걸림돌 출처: 실측]", "barrier_mixed": "[걸림돌 출처: 실측+설문 기준]",
        "barrier_llm": "[걸림돌 출처: 가상 응답]", "followup": "[꼬리질문 적용]"}


def barrier_factors(plan: dict) -> list[str]:
    """v5: 걸림돌에 직접 영향을 주는 기획안 요소(가격·운영 요일·운영 시간)가 있는지 — 있을 때만 LLM 보정을 허용."""
    f = []
    fee = str(plan.get("fee_type") or plan.get("fee") or "")
    if fee and not re.search(r"무료|free", fee, re.I):
        f.append(f"요금 {fee}")
    if plan.get("days_of_week") and len(set(plan["days_of_week"])) < 7:
        f.append("운영 요일 " + ",".join(plan["days_of_week"]))
    if re.search(r"야간|저녁|밤|[0-9]{1,2}\s*시|오전|오후|운영\s*시간", str(plan.get("description") or "")):
        f.append("운영 시간 관련 내용")
    return f


def adjust_barrier(llm, prior: dict, panel_desc: str, plan_txt: str, cap: float = 5.0, tag: str = "") -> tuple[dict, str | None]:
    """옵션(기본 꺼짐, WHATIF_BARRIER_LLM_ADJUST=1): 설문 기준값을 주고 LLM 이 기획안·패널 특성으로 항목별 ±cap%p 안에서만 조정.
    LG 수치는 보내지 않는다(기준값은 공개 국민조사 수치). mock·실패 시 기준값 그대로."""
    if not prior or not llm.meaningful:
        return prior, None
    user = ("[설문 기준값] 2025 국민문화예술활동조사 표 49(전국, 이 패널의 성·연령 구성으로 가중) 문화예술행사 관람 걸림돌 비율(%): "
            + json.dumps(prior, ensure_ascii=False) + f"\n[패널] {panel_desc}\n[기획안]\n{plan_txt}\n"
            f"[지시] 이 기획안·시설·패널 특성 때문에 기준값과 달라질 것으로 보이는 항목만 조정하라. 각 항목 변화는 -{cap:g}~+{cap:g}%p 정수, "
            "근거가 약하면 0. 기준값에 없는 보기는 추가하지 마라.\nJSON: {\"adjust_pp\": {\"보기\": 정수, ...}, \"reason\": \"한 문장\"}")
    try:
        o = llm.json("너는 조사 분석가다. 반드시 JSON 으로만 답한다.", user, temperature=0.3, tag=f"barrier_adj{tag}", mock_fn=lambda: {"adjust_pp": {}})
    except Exception:  # noqa: BLE001
        return prior, None
    adj = (o.get("adjust_pp") or {}) if isinstance(o, dict) else {}
    out = {}
    for k, v in prior.items():
        try:
            d = float(adj.get(k, 0) or 0)
        except (TypeError, ValueError):
            d = 0.0
        out[k] = max(0.0, v + max(-cap, min(cap, d)))
    s = sum(out.values()) or 1.0
    out = {k: round(100 * v / s, 1) for k, v in sorted(out.items(), key=lambda t: -t[1])}
    return out, (str(o.get("reason"))[:120] if isinstance(o, dict) and o.get("reason") else None)


DOW = {"MON": 0, "TUE": 1, "WED": 2, "THU": 3, "FRI": 4, "SAT": 5, "SUN": 6}
_LGD = None


def _lg_when(fid: str | None, months: list[int], open_days: list | None = None) -> dict | None:
    """LG U+ 2025 같은 시설·같은 달(월만 일치)의 주말 비중과 주중/주말별 낮 비중(시간대 경계 추정).
    v5: 기획안 운영 요일(open_days, MON~SUN)이 일부뿐이면 LG 요일별 방문(lgu_dow)에서 운영 요일만 합산해 주말 비중을 다시 계산(코드, LLM 아님)."""
    global _LGW
    if not fid:
        return None
    try:
        if _LGW is None:
            M = pd.read_parquet(D / "lgu_monthly.parquet", columns=["FACL_ID", "month", "wp", "frth"])
            T = pd.read_parquet(D / "lgu_timeslot.parquet") if (D / "lgu_timeslot.parquet").exists() else None
            _LGW = (M.assign(FACL_ID=M.FACL_ID.astype(str)), T)
        M, T = _LGW
        m = M[(M.FACL_ID == str(fid)) & M.month.isin(months)]
        if m.empty:
            m = M[M.FACL_ID == str(fid)]
        if m.empty:
            return None
        tot = m.groupby("wp").frth.sum()
        we = float(tot.get("주말", 0) / tot.sum()) if tot.sum() > 0 else None
        day = {"주중": 0.85, "주말": 0.85}
        if T is not None:
            t = T[(T.FACL_ID == str(fid)) & T.month.isin(months)]
            t = t if len(t) else T[T.FACL_ID == str(fid)]
            if len(t):
                mm = t.merge(m[["month", "wp", "frth"]], on=["month", "wp"], how="left").fillna({"frth": 1.0})
                for wp in day:
                    g = mm[mm.wp == wp]
                    if len(g) and g.frth.sum() > 0:
                        day[wp] = float(np.average(g.day_share, weights=g.frth))
        closed = None
        if open_days:
            od = sorted({DOW[d] for d in open_days if d in DOW})
            if od and len(od) < 7:
                global _LGD
                if _LGD is None:
                    _LGD = pd.read_parquet(D / "lgu_dow.parquet").assign(FACL_ID=lambda x: x.FACL_ID.astype(str))
                w = _LGD[(_LGD.FACL_ID == str(fid)) & _LGD.month.isin(months)]
                w = w if len(w) else _LGD[_LGD.FACL_ID == str(fid)]
                w = w[w.dow.isin(od)]
                if len(w) and w.frth.sum() > 0:
                    we = float(w[w.dow >= 5].frth.sum() / w.frth.sum())
                    closed = [k for k, v in DOW.items() if v not in od]
        return {"weekend_share": we, "day_share": day, "closed_days": closed} if we is not None else None
    except Exception:  # noqa: BLE001
        return None


def when_adjust(llm, plan_txt: str, facility_name: str, cap: float = 5.0) -> tuple[float, float, str | None]:
    """기획안 특성(야간 개장·평일 단체·어린이 대상 등)에 따른 방문 시기 조정(주말 비중·저녁 비중 %p, ±cap). LG 수치는 보내지 않는다."""
    if not llm.meaningful:
        return 0.0, 0.0, None
    user = (f"[시설] {facility_name}\n[기획안]\n{plan_txt}\n"
            "[질문] 이 시설의 평소 방문 시기 구성(주중/주말, 낮/저녁)은 따로 데이터로 정해져 있다(수치는 주지 않음). "
            "휴관 요일은 이미 코드로 반영했으니 다시 반영하지 마라. 이 기획안의 특성(운영 시간, 야간 개장, 대상층, 단체·학교 프로그램 등) 때문에 평소보다 주말 비중과 저녁 비중이 "
            f"몇 %p 달라질지만 답하라. 각 -{cap:g}~+{cap:g} 정수, 특별한 근거가 없으면 0.\n"
            "JSON: {\"weekend_shift_pp\": 정수, \"evening_shift_pp\": 정수, \"reason\": \"한 문장\"}")
    try:
        o = llm.json("너는 문화시설 운영 분석가다. 반드시 JSON 으로만 답한다.", user, temperature=0.3, tag="when_adj",
                     mock_fn=lambda: {"weekend_shift_pp": 0, "evening_shift_pp": 0})
    except Exception:  # noqa: BLE001
        return 0.0, 0.0, None
    f = lambda k: max(-cap, min(cap, float(o.get(k, 0) or 0))) if isinstance(o, dict) else 0.0  # noqa: E731
    try:
        return f("weekend_shift_pp"), f("evening_shift_pp"), (str(o.get("reason"))[:120] if o.get("reason") else None)
    except (TypeError, ValueError):
        return 0.0, 0.0, None


def lg_when_pct(base: dict, no_go_pct: float, we_shift: float = 0.0, eve_shift: float = 0.0) -> dict:
    """when_pct = '가지 않음'(100 − 데이터 모델 방문 가능성 평균) + 나머지를 LG 주말 비중·낮 비중(+기획안 조정)으로 분배."""
    s = min(0.98, max(0.02, base["weekend_share"] + we_shift / 100))
    go = max(0.0, 100.0 - no_go_pct)
    out = {}
    for wp, share in (("주중", 1 - s), ("주말", s)):
        d = min(0.98, max(0.02, base["day_share"][wp] - eve_shift / 100))
        out[f"{wp} 낮"] = go * share * d
        out[f"{wp} 저녁"] = go * share * (1 - d)
    out["가지 않음"] = no_go_pct
    return {k: round(float(v), 1) for k, v in sorted(out.items(), key=lambda t: -t[1])}


# ====================================================================== interview
def persona_text(p: dict, facility_name: str | None) -> str:
    t = f"나이대 {p['age']}, {p['sex']}, 거주지 {p['district']}"
    if facility_name and p["region"] not in ("서울", "비수도권 대도시", "비수도권 중소도시·읍면", "수도권(경기·인천)") or p["region"] != p["district"]:
        t += f" ({p['region']})"
    t += f", 주로 {p['weekpart']}에 외출·여가 시간을 냄"
    if p.get("twin"):
        w = p["twin"]
        t += (f"\n[실제 근거: 같은 성·연령·거주구 서울시민 1명의 2025 서울서베이 응답] 학력 {w['edu']}, 가구소득 {w['income']}, "
              f"직업 {w['job']}, 혼인 {w['marital']}. 지난 1년 오프라인 관람: 전시회 {w['exhibition']}회, 박물관 {w['museum']}회, "
              f"영화 {w['film']}회, 대중공연 {w['popular_show']}회, 연극 {w['theatre']}회. 평일 여가 '{w['leisure_weekday']}', "
              f"주말 여가 '{w['leisure_weekend']}'. 동네 문화시설 만족도 {w['culture_sat']}.")
    if p.get("narrative"):
        n = p["narrative"]
        t += f"\n[생활 배경(통계 기반 합성 인물)] 직업 {n['occupation']}. {n['persona']} 문화·예술 성향: {n['arts']}"
    return t


NONVISITOR_ORDER = ("[질문 순서] 이 인물은 지난 1년 동안 전시·박물관에 가지 않았다. ① 먼저 평소 잘 안 가는 이유를 떠올리고"
                    "(특별한 이유가 없거나 관심이 없으면 그대로 답한다), ② 그다음 이 기획안이라면 달라지는지 답하라.\n\n")
FOLLOWUP_Q = ("[꼬리질문] 위 답의 각 항목(관심도·의향·시기·걸림돌·의견·바뀌면 갈 조건)이 이 인물의 근거 정보(서베이 응답·생활 배경·데이터 추정)로 "
              "실제로 뒷받침되는지 점검하라. 근거 없이 짐작했거나 과장한 이유는 빼거나 고쳐라('특별한 걸림돌 없음', '특별히 없음', '잘 모르겠다'도 가능). "
              "근거로 설명되는 답은 그대로 둔다. [데이터 추정]의 방문 가능성 숫자는 바꾸지 않는다. "
              "이전 답과 같은 JSON 키로 최종 답을 다시 쓰고, 하나라도 고쳤으면 \"changed\": true, 아니면 false 를 추가하라.")


def followup_on() -> bool:
    return os.getenv("WHATIF_IV_FOLLOWUP", "0").strip().lower() in ("1", "on", "true", "yes")


SYSTEM = ("너는 한국에 사는 아래 인물이다. 그 사람의 생활 조건(나이, 성별, 거주지와 시설까지의 거리, 시간 여유)을 기준으로 "
          "솔직하게 답한다. 전시를 자주 보지 않는 사람이 많다는 현실을 반영하고, 과장된 호의나 홍보 문구처럼 말하지 않는다. "
          "'특별한 이유 없음', '관심 없음', '잘 모르겠다'도 정상적인 답이다 — 억지로 구체적인 이유(비용·어색함 등)를 만들지 않는다. "
          "반드시 요청한 JSON 형식으로만 답한다.")


def _mock_interview(seed):
    r = random.Random(seed)            # 원본 mock 과 같은 난수 순서(구조 비교용), 걸림돌 2·3위만 별도 난수
    o = {"interest": r.randint(1, 5), "intent": r.choice(["가겠다", "잘 모르겠다", "안 가겠다"]), "when": r.choice(WHEN)}
    b1 = r.choice(BARRIERS)
    o.update({"channel": r.choice(CHANNELS), "comment": "(mock 응답)", "would_change_mind": "(mock)"})
    rest = random.Random(seed + 1).sample([b for b in BARRIERS if b != b1], 2)
    o["barrier_top3"] = [{"barrier": b1, "prob": 60}, {"barrier": rest[0], "prob": 25}, {"barrier": rest[1], "prob": 15}]
    return o


# v5.1: 인터뷰 LLM 보완(채택 경로 OpenAI gpt-6-luna, 실험 경로 RunPod Qwen3 local) — 응답 키·필드는 그대로, 질문 문장 일부와 호출 방식만.
#   실측(2026-11-24, 서비스 경로): 의향이 방문 가능성과 관계없이 '잘 모르겠다' 82~100% 로 쏠림, 8명 81~94초(차례 호출).
INTENT_GUIDE = (" 의향(intent)은 이 가능성에 맞춰 고르라: 약 40% 이상이면 '가겠다', 15% 미만이면 '안 가겠다', "
                "그 사이일 때만 '잘 모르겠다'. 관심도(interest)도 이 가능성과 앞뒤가 맞게 답하라.")


V51_AUTO_PROVIDERS = ("openai", "local")   # v5.1 보완을 기본으로 켜는 공급자(실측: OpenAI gpt-6-luna, RunPod Qwen3-14B)


def _v51_auto(llm) -> bool:
    return llm is not None and llm.provider in V51_AUTO_PROVIDERS


def intent_guide_on(llm) -> bool:
    """(가) 질문 보완: WHATIF_IV_INTENT_GUIDE = auto(기본: openai·local 공급자) | 1 | 0. Gemini 경로 질문은 v5 그대로."""
    v = os.getenv("WHATIF_IV_INTENT_GUIDE", "auto").strip().lower()
    return _v51_auto(llm) if v == "auto" else v in ("1", "on", "true", "yes")


def intent_from_prob_on(llm=None) -> bool:
    """(나) 의향을 LLM 답 대신 데이터 모델 방문 가능성 구간으로 정함. WHATIF_IV_INTENT_FROM_PROB = auto(기본: openai·local 공급자) | 1 | 0.
    실측(RunPod Qwen3-14B): 질문 보완만으로는 '가겠다' 0%, 이 방식은 가능성에 맞게 분포. Gemini 경로는 v5 그대로(LLM 답)."""
    v = os.getenv("WHATIF_IV_INTENT_FROM_PROB", "auto").strip().lower()
    if v == "auto":
        return _v51_auto(llm)
    return v in ("1", "on", "true", "yes")


def intent_from_prob(vp: float) -> str:
    return "가겠다" if vp >= 40 else "안 가겠다" if vp < 15 else "잘 모르겠다"


# v5.1 I2: 기준값 + 조정(openai·local 기본). 데이터 모델 값을 '평범한 전시 기준값'으로 주고, 기획안 내용에 따라 LLM이 p_go 로 올리거나 내림(0.3~3배로 제한).
#   실측 RunPod Qwen3-14B(백엔드 경유 8명 × 9건): 관심도-의향 어긋남 10/48 → 0/72, 요금·내용에 반응.
#   실측 OpenAI gpt-6-luna(37개 전시 × 24명): 어긋남 0/888, 국중박 '가겠다' 순위상관 −0.48 → 0.28·관심도 0.30 → 0.52(I2 끔 대비).
I2_ANCHOR = ("[데이터 기준값] 이 시설의 평범한 전시라면 이 인물이 이 기간 안에 보러 갈 가능성: 약 {vp:.0f}%. "
             "이 기획안의 내용(프로그램·소개·요금·운영 요일·기간)이 이 인물에게 평범한 전시보다 더 끌리면 올리고 덜 끌리면 내려서 "
             "p_go(0~100 정수)를 정하라(기준값의 0.3배~3배 안). 의향(intent)은 p_go 에 맞춰 고르라: 약 40% 이상이면 '가겠다', "
             "15% 미만이면 '안 가겠다', 그 사이일 때만 '잘 모르겠다'. 관심도(interest)는 p_go 가 40% 이상이면 3~5, 15% 미만이면 1~2, 그 사이면 2~3에서 고르라. 한마디(comment)와 바뀌면 갈 조건(would_change_mind)도 같은 방향으로 쓰라: 40% 이상이면 가 볼 생각과 끌리는 점이 드러나게(걸림돌은 '다만 …'으로 덧붙일 수 있음), 15% 미만이면 가지 않을 이유 중심으로, 그 사이면 끌리는 점과 망설이는 이유를 함께. 의향과 반대 방향의 한마디는 쓰지 말라. 40% 이상인 사람의 한마디는 '가 볼 생각'이 분명히 드러나야 하며 '망설여진다·안 갈 것 같다·지나칠 것 같다'처럼 가지 않는 쪽으로 끝내지 말라. 한마디는 이 인물의 생활과 이 기획안의 구체적인 내용(주제·요금·요일·기간)에 맞춰 사람마다 다르게 쓰라.\n\n")


def baseline_adjust_on(llm) -> bool:
    """WHATIF_IV_BASELINE_ADJUST = auto(기본: openai·local 공급자) | 1 | 0. Gemini·mock 경로는 데이터 모델 값 그대로."""
    v = os.getenv("WHATIF_IV_BASELINE_ADJUST", "auto").strip().lower()
    return _v51_auto(llm) if v == "auto" else v in ("1", "on", "true", "yes")


def adjust_prob(vp: float, p_go) -> float:
    try:
        g = float(p_go)
    except (TypeError, ValueError):
        return vp
    return float(min(100.0, max(0.3 * vp, min(3.0 * vp, g))))


def llm_concurrency(llm) -> int:
    """동시 호출 수: WHATIF_LLM_CONCURRENCY(기본 openai·local 16, 그 밖 1). 실측(백엔드 경유, gpt-6-luna): 24명 8개 동시 20초 초과 → 16개 19초. 호출 간격 제한(min_interval)이 있으면 항상 1."""
    if getattr(llm, "min_interval", 0) > 0 or llm.provider == "mock":
        return 1
    try:
        return max(1, int(os.getenv("WHATIF_LLM_CONCURRENCY", "16" if _v51_auto(llm) else "1")))
    except ValueError:
        return 1


class VirtualInterview:
    def __init__(self, llm: LLM | None = None, builder: PanelBuilder | None = None):
        self.llm = llm or LLM()
        self.pb = builder or PanelBuilder()

    def ask(self, persona: dict, plan: dict, facility_name: str, grounded: bool = True, rep: int = 0) -> dict:
        prog = (f"시설: {facility_name}\n프로그램: {plan.get('program_name') or '신규 전시'} ({plan.get('event_type', 'EXHIBITION')})\n"
                f"기간: {plan['start_date']} ~ {plan['end_date']}\n"
                + (f"운영 요일: {', '.join(plan['days_of_week'])}\n" if plan.get("days_of_week") else "")
                + (f"요금: {plan['fee_type']}\n" if plan.get("fee_type") else "")
                + (f"소개: {plan['description']}\n" if plan.get("description") else ""))
        # v4: 방문 가능성은 데이터 모델이 계산해 '사실'로 주고(LLM 은 숫자를 만들지 않음), 이유만 묻는다.
        #     앵커 문장에는 숫자만 쓴다(28번: 이유를 함께 쓰면 그 이유를 걸림돌로 과다 선택).
        days = (pd.Timestamp(plan["end_date"]) - pd.Timestamp(plan["start_date"])).days + 1
        vp = visit_model().prob(persona, days, getattr(self, "_fid", None))
        anchor = (f"[데이터 추정] 이 인물이 이 기간 안에 이 전시를 보러 갈 가능성: 약 {vp:.0f}%. "
                  "이 숫자는 이미 정해진 값이니 다시 추정하지 말고, 의향·걸림돌·의견을 이 숫자와 앞뒤가 맞게 답하라.\n\n") if vp is not None else ""
        if vp is not None and intent_guide_on(self.llm):
            anchor = anchor[:-2] + INTENT_GUIDE + "\n\n"
        i2 = vp is not None and baseline_adjust_on(self.llm)
        if i2:
            anchor = I2_ANCHOR.format(vp=vp)
        cd = persona.get("concept_donor")
        nv = persona.get("_mode") == "non_visitors"                     # v5: 비관람층은 '평소 왜 안 가나 → 이 기획안이면 달라지나' 순서
        from whatif.concept import donors as _CD
        user = (f"[인물]\n{persona_text(persona, facility_name)}\n" + (_CD.donor_text(cd) + "\n" if cd else "") + "\n"
                + ((NATIONAL_FACTS if os.getenv("WHATIF_IV_FACTS_BARRIERS", "0") == "1" else NATIONAL_FACTS_V5) + "\n\n" if grounded else "") + anchor
                + (NONVISITOR_ORDER if nv else "")
                + f"[기획안]\n{prog}\n[질문] 이 인물로서 답하라. JSON 키:\n"
                + ('"p_go": 위 기준으로 정한 이 인물의 방문 가능성(0~100 정수), ' if i2 else '')
                + ('' if vp is not None else
                   f'"visit_probability": 이 기간 안에 실제로 이 전시를 보러 갈 확률(0~100 정수, 대부분의 사람은 낮다는 현실 반영), ')
                + f'"interest": 1~5 정수(관심도), "intent": "가겠다"|"잘 모르겠다"|"안 가겠다", '
                f'"when": {json.dumps(WHEN, ensure_ascii=False)} 중 하나, '
                f'"barrier_top3": 이 인물에게 걸림돌이 될 가능성이 큰 순서로 3개와 각 확률(합 100) '
                f'[{{"barrier": 보기, "prob": 정수}}, ...], 보기 {json.dumps(BARRIERS, ensure_ascii=False)}, '
                f'"channel": 이 소식을 접할 가능성이 가장 높은 경로 {json.dumps(CHANNELS, ensure_ascii=False)} 중 하나, '
                + (f'"comment": 평소 전시·박물관에 잘 안 가는 이유(딱히 없거나 관심이 없으면 그대로)와, 이 기획안이면 달라지는지 한두 문장, '
                   f'"would_change_mind": 이 기획안의 무엇이 바뀌면 와 볼지 한 문장(없으면 \'특별히 없음\'), '
                   f'"evidence": 위 답에 가장 크게 작용한 인물 정보 한 문장' if (nv and not cd) else
                   f'"comment": 이 인물이 왜 그렇게 반응하는지 위 실측 응답(관심도·의향·끌리는 점·걸림돌·자유응답)을 근거로 한두 문장(특별한 이유가 없으면 그렇게), '
                   f'"would_change_mind": 실측 응답의 걸림돌·끌리는 점에 비추어 무엇이 바뀌면 가겠는지 한 문장(없으면 \'특별히 없음\'), '
                   f'"evidence": 위 답의 근거가 된 실측 응답 항목 또는 인물 정보 한 문장' if cd else
                   f'"comment": 이 기획안에 대한 솔직한 한두 문장(특별한 이유가 없으면 그렇게), "would_change_mind": 무엇이 바뀌면 더 가고 싶어질지 한 문장(없으면 \'특별히 없음\'), '
                   f'"evidence": 위 답에 가장 크게 작용한 인물 정보(예: 지난 1년 전시 0회, 주말 휴식 위주) 한 문장'))
        out = self.llm.json(SYSTEM, user, temperature=0.8, tag=f"rep{rep}",
                            mock_fn=lambda: _mock_interview(zlib.crc32(f"{persona['id']}|{rep}|{plan.get('program_name')}".encode()) % 10 ** 6))
        out = dict(_as_dict(out))
        # v5 꼬리질문(WHATIF_IV_FOLLOWUP=1, 기본 꺼짐): 첫 답을 보여 주고 근거로 뒷받침되는지 자기 점검 → 고친 답을 최종 답으로.
        #   38번 시험: 영국 비관람 이유 분포 오차 9.4→6.7%p·'이유 없음' 과보정 80→44%, 서울 의향·걸림돌은 변화 없음, 호출 2배.
        #   응답 키·필드는 그대로(ANSWER_KEYS), 데이터 모델 방문 가능성은 바꾸지 않는다.
        if followup_on() and self.llm.meaningful and out:
            first = {k: out.get(k) for k in ("interest", "intent", "when", "barrier_top3", "channel", "comment", "would_change_mind", "evidence") if k in out}
            fu_user = (user + "\n\n[이전 답변] " + json.dumps(first, ensure_ascii=False) + "\n" + FOLLOWUP_Q)
            try:
                o2 = self.llm.json(SYSTEM, fu_user, temperature=0.3, tag=f"fu{rep}", mock_fn=lambda: {**first, "changed": False})
            except Exception:  # noqa: BLE001  — 꼬리질문 실패 시 첫 답 유지(인터뷰 전체를 실패시키지 않음)
                o2 = None
            o2 = _as_dict(o2) if o2 is not None else {}
            st = getattr(self, "_fu", None)
            if st is not None:
                st["asked"] += 1
            if o2:
                if st is not None and o2.get("changed") is True:
                    st["changed"] += 1
                out = {**out, **{k: o2[k] for k in first if k in o2 and o2[k] not in (None, "")}}
        bd = _barrier_dist(out)
        if bd and not out.get("barrier"):
            out["barrier"] = max(bd, key=bd.get)                                    # 답의 걸림돌 = 확률 1위
        if vp is not None and i2:
            vp = adjust_prob(vp, out.get("p_go"))                                   # I2: 조정값(0.3~3배)을 이 인물의 방문 가능성으로
        if vp is not None:
            out["visit_probability"] = vp
            if intent_from_prob_on(self.llm):                                       # v5.1 (나): 의향 = 방문 가능성 구간(local 기본)
                out["intent"] = intent_from_prob(vp)
        out = {k: out[k] for k in ANSWER_KEYS if k in out}                          # 응답 키를 기존 목록으로 고정
        keep = ("id", "age", "sex", "district", "region", "weekpart", "weight")
        extra = {"twin_visited_exh_or_museum": persona["twin"]["visited_exh_or_museum"]} if persona.get("twin") else {}
        a = {**{k: persona[k] for k in keep}, **extra, **_clean(out)}
        a["violations"] = answer_guard(a, persona.get("twin"), plan.get("fee_type") or "")
        if bd:
            a["_bd"] = bd                                                           # 집계용 내부 값(응답 전 제거)
        return a

    def _ask_all(self, ps: list[dict], plan: dict, facility_name: str, grounded: bool) -> list[dict]:
        """v5.1: 인물별 질문을 동시에 보냄(기본 openai·local 16개). 순서·결과는 차례 실행과 같음(인물마다 독립 호출·캐시).
        호출 간격 제한이 있는 공급자(gemini 등, min_interval > 0)·mock 은 지금처럼 차례로."""
        w = llm_concurrency(self.llm)
        if w <= 1 or len(ps) <= 1:
            return [self.ask(p, plan, facility_name, grounded) for p in ps]
        from concurrent.futures import ThreadPoolExecutor
        visit_model()                                       # 공유 모델을 먼저 불러 둠(스레드에서 중복 초기화 방지)
        with ThreadPoolExecutor(max_workers=min(w, len(ps))) as ex:
            return list(ex.map(lambda p: self.ask(p, plan, facility_name, grounded), ps))

    def run(self, plan: dict, fid: str, facility_name: str, n: int = 10, grounded: bool = True, seed: int = 0,
            n_non_visitors: int | None = None) -> dict:
        """Two grounded panels from the facility's LG U+ audience:
          visitors      likely visitors: LG mix x 서울서베이 visit propensity; each persona gets a real resident who
                        visits exhibitions/museums (size-biased) -> reactions to the plan, improvement ideas
          non_visitors  people around the facility who did not visit any exhibition/museum last year
                        -> barriers, what would bring them (reach / promotion insights)
        plus an optional target-group panel (plan['target']['ages'])."""
        months = sorted({d.month for d in pd.date_range(plan["start_date"], plan["end_date"])})
        tgt = (plan.get("target") or {}).get("ages")
        G = Grounding() if grounded else None
        prop = G.propensity() if G else None
        n_nv = n_non_visitors if n_non_visitors is not None else max(4, n // 2)

        self._fid = fid
        # v4.1: 걸림돌 = 설문(표 49) 기준값, 방문 시기 = LG U+ 구성 + 기획안 조정(폭 제한). 응답 키·필드 수는 그대로.
        plan_txt = (f"프로그램: {plan.get('program_name') or '신규 전시'} ({plan.get('event_type', 'EXHIBITION')}), 기간 {plan['start_date']} ~ {plan['end_date']}"
                    + (f", 운영 요일 {', '.join(plan['days_of_week'])}" if plan.get("days_of_week") else "")
                    + (f", 요금 {plan['fee_type']}" if plan.get("fee_type") else "")
                    + (f"\n소개: {plan['description']}" if plan.get("description") else ""))
        bfac = barrier_factors(plan)
        badj_on = os.getenv("WHATIF_BARRIER_LLM_ADJUST", "0").strip().lower() in ("1", "on", "true", "yes") and bool(bfac)   # v5: 가격·운영시간 요소가 있을 때만
        badj_cap = float(os.getenv("WHATIF_BARRIER_ADJUST_CAP", "5"))
        wbase = _lg_when(fid, months, plan.get("days_of_week"))
        wadj_on = os.getenv("WHATIF_WHEN_LLM_ADJUST", "0").strip().lower() in ("1", "on", "true", "yes")   # v5: 기본 꺼짐
        wshift = (when_adjust(self.llm, plan_txt, facility_name, float(os.getenv("WHATIF_WHEN_MAX_SHIFT", "5")))
                  if (wbase and wadj_on) else (0.0, 0.0, None))
        self._v41 = {"barrier_adjust": badj_on, "when_base": wbase, "when_shift": wshift, "barrier_reasons": {}, "barrier_src": {}}
        # v5: 컨셉 테스트 실측(runtime/concept_tests/{plan_id}.csv)이 있으면 반응 기준값·donor 로 사용
        from whatif.concept import donors as CD, aggregate as CA, raking as CR
        try:
            concept = CD.load(fid, plan.get("program_name"), months)
        except Exception as ex:  # noqa: BLE001
            concept, self._concept_error = None, str(ex)[:120]
        concept_note = CD.last_note()
        self._concept = concept
        clevels, used = [], set()
        self._fu = {"asked": 0, "changed": 0} if followup_on() else None
        home = (CR.lg_targets(fid, months) or {}).get("home_district") if concept else None

        def mk(ps, mode):
            ps = [G.enrich(p, zlib.crc32(f"{fid}|{p['id']}|{seed}|{mode}".encode()), mode) for p in ps] if G else ps
            ps = [{**p, "_mode": mode} for p in ps]
            if concept:
                df0 = concept["df"]
                pool = df0
                if mode == "non_visitors" and "past_visits_12m" in df0 and (df0.past_visits_12m.astype(str) == "0").sum() >= 5:
                    pool = df0[df0.past_visits_12m.astype(str) == "0"]
                for p in ps:
                    r, lv = CD.match(p, pool, home, used, seed=zlib.crc32(f"{p['id']}|{mode}".encode()))
                    if r is not None:
                        p["concept_donor"] = r
                        clevels.append(lv)
            return ps

        # v5.1: 세 패널(관람층·비관람층·목표층)의 인물을 v5 와 같은 순서로 먼저 만들고, 질문은 한 번에 동시 전송.
        #       집계는 v5 와 같은 순서·같은 코드(패널별). 차례 실행(gemini·mock)이면 결과·호출 순서가 v5 와 같음.
        specs = [("vis", self.pb.facility_panel(fid, months, n=n, seed=seed, propensity=prop), "visitors", "예상 관람층(관람 경험자)")]
        if grounded and n_nv:
            specs.append(("nv", self.pb.facility_panel(fid, months, n=n_nv, seed=seed + 2), "non_visitors", "비관람층(지난 1년 전시·박물관 0회)"))
        if tgt:
            specs.append(("tgt", self.pb.facility_panel(fid, months, n=max(4, n // 2), seed=seed + 1, ages=tgt, propensity=prop), "visitors",
                          f"목표층({'·'.join(tgt)})"))
        built = [(key, mk(ps, mode), mode, label) for key, ps, mode, label in specs]
        flat_ps = [p for _, ps, _, _ in built for p in ps]
        flat_ans = self._ask_all(flat_ps, plan, facility_name, grounded)
        answers_by, k0 = {}, 0
        for key, ps, _, _ in built:
            answers_by[key] = flat_ans[k0:k0 + len(ps)]
            k0 += len(ps)

        def panel(key, mode, label="예상 관람층(관람 경험자)"):
            ans = answers_by[key]
            summ = aggregate(ans, G.calib if (G and mode == "residents") else None)
            for a in ans:
                a.pop("_bd", None)
            ok = [a for a in ans if not a.get("violations")] or ans
            # v5: 데이터 수치(걸림돌 기준값·1위, 방문 시기 '가지 않음')는 패널 전체(LG 구성)로 — LLM 답 품질에 따라 흔들리지 않게
            pri = survey_barrier_prior(ans)
            src = "llm"
            if pri:
                base = dict(pri)
                if badj_on:
                    comp = pd.Series([f"{a.get('age')} {SEX.get(str(a.get('sex')), a.get('sex'))}" for a in ans]).value_counts()
                    desc = f"{label}, 구성 " + ", ".join(f"{k} {v}명" for k, v in comp.items())
                    pri, why = adjust_barrier(self.llm, pri, desc + " / 걸림돌에 직접 영향을 주는 기획안 요소: " + ", ".join(bfac), plan_txt, badj_cap, tag=f"|{label}")
                    if why:
                        self._v41["barrier_reasons"][label] = why
                summ["barrier_pct"] = pri
                bt = survey_barrier_top(ans, {k: pri.get(k, 0) - base.get(k, 0) for k in base} if badj_on else None)
                if bt:
                    summ["barrier_top"] = bt
                src = "survey"
            if concept:                                           # v5: 실측 반응 기준값(가중 집계)으로 교체
                df = concept["df"]
                if mode == "non_visitors":
                    sub = df[df.past_visits_12m.astype(str) == "0"] if "past_visits_12m" in df else df.iloc[0:0]
                elif label.startswith("목표층") and tgt:
                    sub = df[df.age_band.isin(tgt)]
                else:
                    sub = df
                if len(sub) and CR.kish_n(sub.w) >= 30:
                    m = CA.summarize(sub, B=100)
                    summ["intent_pct"], summ["interest_mean"] = m["intent_pct"], m["interest_mean"]
                    if m["barrier_dist_pct"]:
                        summ["barrier_pct"] = m["barrier_dist_pct"]
                        summ["barrier_top"] = CA.barrier_top(sub)
                        src = "measured"
                    self._v41.setdefault("measured_panels", []).append(f"{label} n={m['n']}(유효 {m['eff_n']:.0f})")
            self._v41["barrier_src"][label] = src
            if wbase:
                vps = [(a["visit_probability"], a.get("weight") or 1.0) for a in (ans if visit_model().ok else ok) if a.get("visit_probability") is not None]
                no_go = (100.0 - float(np.average([v for v, _ in vps], weights=[q for _, q in vps]))) if vps else \
                    float((summ.get("when_pct") or {}).get("가지 않음", 0.0))
                summ["when_pct"] = lg_when_pct(wbase, no_go, wshift[0], wshift[1])
            return {"n": len(ans), "summary": summ, "answers": ans}

        vis = panel("vis", "visitors")
        out = {"status": "COMPLETED", "version": "v2-grounded" if grounded else "v1",
               "provider": f"{self.llm.provider}:{self.llm.model}" + (f" (대체: {self.llm.fallback_from})" if self.llm.fallback_from else ""),
               "meaningful": self.llm.meaningful,
               "panel_source": "LG U+ Culture+ 2025 같은 시설·기간의 성·연령·거주지·주중/주말 구성",
               "grounding": ("각 인물에 같은 성·연령·거주구 실제 서울시민 응답(서울서베이 2025)과 통계 기반 생활 배경"
                             "(NVIDIA Nemotron-Personas-Korea, CC BY 4.0)을 부여" if grounded else None),
               "n_personas": vis["n"], "summary": vis["summary"], "answers": vis["answers"],
               "panels": {"visitors": "예상 관람층(LG 구성 × 관람 성향, 실제 관람 경험자 응답 기반) — 기획안 반응·개선 아이디어",
                          "non_visitors": "시설 주변 비관람층(지난 1년 전시·박물관 0회 실제 응답 기반) — 걸림돌·유입 조건"},
               "caveats": [MARK["virtual"] + " 합성 의견이며 실제 설문이 아닙니다. 기획안의 우려·개선 아이디어 발굴용입니다. "
                           "의향·정보 경로 비율(intent_pct·channel_pct)은 가상 응답 합산 참고값입니다. "
                           "AI 서술은 구체적 이유(비용·어색함)를 과대, '이유 없음'을 과소로 말하는 경향이 있습니다.",
                           (MARK["vp_model"] + " visit_probability 는 서울서베이 실제 응답과 LG U+ 거주지 분포로 계산한 기준값(관람 여부 판별 AUC 0.76, "
                            "3.4만 명 교차검증)을 LLM이 기획안 내용(주제·요금·요일·기간)에 따라 기준값의 0.3~3배 안에서 조정한 값입니다. "
                            "패널 비교용이며 관람객 수 예측이 아닙니다." if baseline_adjust_on(self.llm) else
                            MARK["vp_model"] + " visit_probability 는 LLM이 아니라 서울서베이 실제 응답과 LG U+ 거주지 분포로 계산한 값입니다"
                            "(관람 여부 판별 AUC 0.76, 3.4만 명 교차검증). 패널 비교용이며 관람객 수 예측이 아닙니다."),
                           MARK["rank"] + " 전시 간 흥행 순위 판단에 쓰지 마세요(검증 실패: 과거 전시 43건 순위상관 0.10). 관람객 수 예측(시뮬레이터)에는 반영되지 않습니다.",
                           ((MARK["when_lg"] + " when_pct 는 같은 시설·같은 달의 주중/주말·낮/저녁 구성(시간대 경계 추정)"
                             + (f", 휴관 요일 {'·'.join(wbase['closed_days'])} 제외" if wbase.get("closed_days") else "")
                             + "로 계산하고 '가지 않음' = 100 − 방문 가능성 평균입니다. 방문자 중 비율은 '가지 않음'을 빼고 보세요. "
                             + (f"기획안 특성 AI 보정(±{os.getenv('WHATIF_WHEN_MAX_SHIFT', '5')}%p, LG 수치 미전송): 주말 {wshift[0]:+.0f}%p, 저녁 {wshift[1]:+.0f}%p. "
                                if wadj_on else "")
                             + "개별 응답(answers[].when)은 주말이 과장됩니다.")
                            if wbase else
                            MARK["when_llm"] + " when_pct 는 가상 응답 합산이며 주말 쏠림이 과장됩니다(LG 1.38배 vs 인터뷰 5~18배). 시기 판단은 LG U+ 구성을 쓰세요."),
                           ""]}
        if grounded and n_nv:
            out["non_visitor_panel"] = panel("nv", "non_visitors", "비관람층(지난 1년 전시·박물관 0회)")
        if tgt:
            tp = panel("tgt", "visitors", f"목표층({'·'.join(tgt)})")
            out["target_panel"] = {"ages": tgt, **tp}
        # v5: 실측(컨셉 테스트) 유무·걸림돌 출처를 기존 caveats 문장에 고정 표지로 표시(항목 수 5개 유지, 필드 추가 없음)
        mp = self._v41.get("measured_panels") or []
        if concept and mp:
            lv = pd.Series([LEVELS_TXT[i] for i in clevels]).value_counts().to_dict() if clevels else {}
            out["caveats"][0] += (f" {MARK['measured']} 컨셉 테스트 {len(concept['df'])}명(LG U+ 구성으로 사후 가중) — 실측 값: " + "; ".join(mp)
                                  + ". 인물 근거 연결: " + (", ".join(f"{k} {v}명" for k, v in lv.items()) or "없음") + ".")
            if concept.get("synthetic"):
                out["caveats"][0] += " " + MARK["synthetic"]
        else:
            out["caveats"][0] += (f" {MARK['no_measured']} 반응 수치(의향·관심도)는 표시하지 않습니다(intent_pct·interest_mean 은 가상 응답 합산 참고값)."
                                  + (f" {concept_note}" if concept_note else ""))
        if self._fu and self._fu["asked"]:
            out["caveats"][0] += (f" {MARK['followup']} 꼬리질문(근거 자기 점검)으로 {self._fu['asked']}명 중 {self._fu['changed']}명이 답을 고쳤습니다"
                                  "(근거 없는 이유·과장 제거). 수치(방문 가능성·걸림돌·방문 시기)는 데이터에서 나오므로 바뀌지 않습니다.")
        srcs = set(self._v41["barrier_src"].values())
        bmark = (MARK["barrier_measured"] if srcs == {"measured"} else MARK["barrier_mixed"] if "measured" in srcs
                 else MARK["barrier_survey"] if srcs == {"survey"} else MARK["barrier_llm"])
        lab = {"measured": "실측(컨셉 테스트)", "survey": "설문 기준(표 49)", "llm": "가상 응답 합산"}
        detail = ", ".join(f"{k} {lab[v]}" for k, v in self._v41["barrier_src"].items())
        out["caveats"][4] = (bmark + f" barrier_pct·barrier_top 출처 — {detail}. "
                             + ("설문 기준은 2025 국민문화예술활동조사 표 49 전국값을 패널 성·연령으로 가중한 값이며(관람층·비관람층 구분 없음), "
                                "표에 없는 보기(건강·무관심·걸림돌 없음)는 비어 있습니다." if "survey" in srcs else "")
                             + (f" AI 보정 켜짐(항목별 ±{badj_cap:g}%p)." if badj_on else ""))
        return out


def _clean(o) -> dict:
    o = dict(_as_dict(o))
    try:
        o["interest"] = int(o.get("interest"))
    except (TypeError, ValueError):
        o["interest"] = None
    try:
        o["visit_probability"] = float(min(100, max(0, float(o.get("visit_probability")))))
    except (TypeError, ValueError):
        o["visit_probability"] = None
    for k, allowed in (("intent", ["가겠다", "잘 모르겠다", "안 가겠다"]), ("when", WHEN), ("barrier", BARRIERS), ("channel", CHANNELS)):
        v = str(o.get(k, ""))
        o[k] = v if v in allowed else next((a for a in allowed if a[:4] in v), "기타")
    return o


def _as_dict(o) -> dict:
    if isinstance(o, list):
        o = o[0] if o and isinstance(o[0], dict) else {}
    return o if isinstance(o, dict) else {}


def _unused():
    o = {}
    return o


# ====================================================================== v3 reliability layer (exp_interview_ssr.py)
_NUM = re.compile(r"(전시(?:회)?|박물관)[^0-9\n]{0,6}?(\d+)\s*(?:회|번)")


def answer_guard(a: dict, twin: dict | None, fee: str = "") -> list[str]:
    """Rule check of one LLM answer (hallucination / consistency guard):
    근거_불일치     the answer cites a past-year visit count the real 서울서베이 twin does not have
    의향_확률_모순   intent '가겠다' with probability < 30, or '안 가겠다' with probability > 50
    관심_확률_모순   interest <= 2 with probability >= 60, or interest 5 with probability <= 5
    기획안_조건_위반  'cost' barrier although the plan is free
    Violating answers are excluded from the statistics and quotes (kept in answers with their codes)."""
    v = []
    txt = " ".join(str(a.get(k) or "") for k in ("evidence", "comment"))
    if twin:
        for kind, n in _NUM.findall(txt):
            real = twin.get("museum" if kind == "박물관" else "exhibition")
            if real is not None and int(n) != int(real):
                v.append("근거_불일치")
                break
    pr, it, iv = a.get("visit_probability"), a.get("interest"), a.get("intent")
    if pr is not None:
        if iv == "가겠다" and pr < 30 or iv == "안 가겠다" and pr > 50:
            v.append("의향_확률_모순")
        if it is not None and (it <= 2 and pr >= 60 or it >= 5 and pr <= 5):
            v.append("관심_확률_모순")
    if "무료" in str(fee) and a.get("barrier") == "비용이 많이 든다":
        v.append("기획안_조건_위반")
    return v


def stable_top(values: list, n_boot: int = 300, need: float = 0.8, weights: list | None = None) -> dict:
    """Top category with bootstrap support over personas.  Validated: across 4 independent panels per plan, raw
    'top barrier / top channel' claims conflicted 29% of the time; claims kept at support >= 80% conflicted 0%.
    v5: weights(인물 가중치)를 주면 1위를 같은 가중 분포(channel_pct 등)에서 고른다 — 분포 1위와 top 이 어긋나던 문제 수정."""
    pairs = [(x, (float(w) if weights is not None else 1.0)) for x, w in zip(values, weights if weights is not None else [1.0] * len(values)) if x is not None]
    if not pairs:
        return {}
    s = pd.Series([x for x, _ in pairs]); w = np.array([q for _, q in pairs], float)
    wc = lambda idx: pd.Series(w[idx]).groupby(s.values[idx]).sum().sort_values(ascending=False)  # noqa: E731
    full = wc(np.arange(len(s)))
    top = full.index[0]
    rng = np.random.default_rng(12345)
    sup = float(np.mean([wc(rng.integers(0, len(s), len(s))).index[0] == top for _ in range(n_boot)]))
    alt = list(full.index[:2])
    return {"value": top, "support_pct": round(100 * sup), "stable": sup >= need, "candidates": alt, "n": int(len(s))}


def diff_ci(a: list, b: list, n_boot: int = 500, level: float = 0.8) -> dict | None:
    """Bootstrap CI of mean(a) - mean(b) (e.g. visit probability, target panel vs visitor panel)."""
    a, b = np.array([x for x in a if x is not None], float), np.array([x for x in b if x is not None], float)
    if len(a) < 3 or len(b) < 3:
        return None
    rng = np.random.default_rng(12345)
    d = [rng.choice(a, len(a)).mean() - rng.choice(b, len(b)).mean() for _ in range(n_boot)]
    lo, hi = np.quantile(d, [(1 - level) / 2, 1 - (1 - level) / 2])
    return {"diff": round(float(a.mean() - b.mean()), 1), "ci80": [round(float(lo), 1), round(float(hi), 1)],
            "verdict": "높음" if lo > 0 else "낮음" if hi < 0 else "판단 보류(차이가 패널 표본 오차 안)"}


def aggregate(ans: list[dict], calib: dict | None = None) -> dict:
    if not ans:
        return {}
    all_n = len(ans)
    all_ans = list(ans)                                   # v5: 데이터 값(방문 가능성)은 LLM 답의 규칙 위반과 무관하게 패널 전체로
    viol = [a for a in ans if a.get("violations")]
    if len(viol) < len(ans):        # statistics from answers that pass the rule check
        ans = [a for a in ans if not a.get("violations")]
    check = {"n": all_n, "passed": all_n - len(viol),
             "by_type": pd.Series([v for a in viol for v in a["violations"]]).value_counts().to_dict() if viol else {},
             "rule": "실제 응답자 근거 수치·기획안 조건·답변 내부 일관성 규칙 점검, 위반 응답은 통계·인용에서 제외"}
    out = _aggregate_core(ans, calib)
    out["answer_check"] = check
    wts = [a.get("weight") or 1.0 for a in ans]
    bds = [a.get("_bd") for a in ans]
    if any(isinstance(b, dict) and b for b in bds):      # v5: barrier_pct('상위 3+확률' 가중 분포)와 같은 출처의 1위
        rows = [(b if isinstance(b, dict) and b else ({a.get("barrier"): 1.0} if a.get("barrier") else {}), q) for a, b, q in zip(ans, bds, wts)]
        def _bdist(idx):
            acc = {}
            for i in idx:
                d, q = rows[i]
                for k, v in d.items():
                    acc[k] = acc.get(k, 0.0) + q * v
            return acc
        rng = np.random.default_rng(12345)
        full = out.get("barrier_pct") or {}
        out["barrier_top"] = dist_top(full, [_bdist(rng.integers(0, len(rows), len(rows))) for _ in range(300)], len(rows)) if full else {}
    else:
        out["barrier_top"] = stable_top([a.get("barrier") for a in ans], weights=wts)
    out["channel_top"] = stable_top([a.get("channel") for a in ans], weights=wts)
    vp_src = all_ans if visit_model().ok else ans        # 데이터 모델 값이면 전체, LLM 값(모델 없음)이면 규칙 통과 답만(기존)
    vv = [(a["visit_probability"], a.get("weight") or 1.0) for a in vp_src if a.get("visit_probability") is not None]
    if vv and visit_model().ok:
        out["visit_probability_mean"] = round(float(np.average([v for v, _ in vv], weights=[q for _, q in vv])), 1)
    if len(vv) >= 3:   # weighted like visit_probability_mean
        x, w = np.array([v for v, _ in vv], float), np.array([q for _, q in vv], float)
        rng = np.random.default_rng(12345)
        bs = [np.average(x[i], weights=w[i]) for i in (rng.integers(0, len(x), len(x)) for _ in range(300))]
        out["visit_probability_ci80"] = [round(float(np.quantile(bs, 0.1)), 1), round(float(np.quantile(bs, 0.9)), 1)]
    return out


def _aggregate_core(ans: list[dict], calib: dict | None = None) -> dict:
    if not ans:
        return {}
    df = pd.DataFrame(ans)
    w = df.weight / df.weight.sum()
    dist = lambda col: {k: round(100 * float(v), 1) for k, v in w.groupby(df[col]).sum().sort_values(ascending=False).items()}
    by_age = {a: {"n": int(len(g)), "intent_yes_pct": round(100 * float((g.intent == "가겠다").mean()), 0),
                  "interest_mean": round(float(g.interest.mean()), 2)} for a, g in df.groupby("age")}
    pick = df.sort_values("interest", ascending=False)
    quotes = [f"[{r.age} {r.sex}, {r.district}] {r.comment}" for r in
              pd.concat([pick.head(2), pick.tail(2)]).drop_duplicates("id").itertuples() if isinstance(r.comment, str)]
    extra = {}
    yes = float(w[df.intent == "가겠다"].sum())
    if calib:
        extra["intent_yes_calibrated_pct"] = {"value": round(100 * yes * calib["factor"], 1), "raw": round(100 * yes, 1),
                                              "factor": calib["factor"],
                                              "note": f"실측 검증에서 LLM 추정({calib['llm_mean_pct']}%)이 실제({calib['real_pct']}%)보다 높아 비율 보정"}
    if "twin_visited_exh_or_museum" in df:
        extra["panel_real_exh_or_museum_rate_pct"] = round(100 * float((df.twin_visited_exh_or_museum * w).sum()), 1)
    if "evidence" in df:
        extra["evidence_examples"] = [f"[{r.age} {r.sex}] {r.evidence}" for r in df.dropna(subset=["evidence"]).head(4).itertuples()]
    if "visit_probability" in df and df.visit_probability.notna().any():
        vp = df.dropna(subset=["visit_probability"])
        extra["visit_probability_mean"] = round(float(np.average(vp.visit_probability, weights=vp.weight)), 1)
        extra["visit_probability_note"] = ("인물별 '이 기간에 갈 가능성'(0~100) 가중 평균 — v4부터 LLM이 아니라 데이터 모델 값: 연결된 실제 "
                                           "서울시민의 지난 1년 전시·박물관 관람 횟수 + 같은 조건 시민 평균(서울서베이 2025) + 거주지 접근성"
                                           "(LG U+ 거주지 분포). 검증: 횟수를 가린 시험에서 관람 여부 판별 AUC 0.76(서울서베이 3.4만 명 5겹 교차검증). "
                                           "패널 간 비교용이며 수요 예측(인원)이 아님")
    bdist = dist("barrier")
    if "_bd" in df and df["_bd"].notna().any():      # v4: '상위 3개 + 확률' 분포 집계(단일 선택 대비 분포 오차 절반, 27·30번)
        acc = {}
        for (_, r), wi in zip(df.iterrows(), w):
            d = r["_bd"] if isinstance(r["_bd"], dict) and r["_bd"] else ({r["barrier"]: 1.0} if isinstance(r["barrier"], str) else {})
            for k, v in d.items():
                acc[k] = acc.get(k, 0.0) + float(wi) * float(v)
        s = sum(acc.values()) or 1.0
        bdist = {k: round(100 * v / s, 1) for k, v in sorted(acc.items(), key=lambda x: -x[1])}
    return {**extra, "intent_pct": dist("intent"), "interest_mean": round(float((df.interest * w).sum()), 2),
            "when_pct": dist("when"), "barrier_pct": bdist, "channel_pct": dist("channel"),
            "by_age": by_age, "quotes": quotes,
            "change_mind": [str(x) for x in df.would_change_mind.dropna().head(5)]}


# ====================================================================== program rating (validation task)
def rate_programs(llm: LLM, persona: dict | None, programs: list[dict], facility_name: str, rep: int = 0,
                  grounded: bool = False, seed: int = 0) -> dict:
    """Ask one persona (or a neutral rater if persona is None) to rate several exhibitions at once."""
    order = list(range(len(programs)))
    random.Random(seed * 1000 + rep).shuffle(order)       # position-bias control
    lines = "\n".join(f"- id={programs[i]['id']}: 《{programs[i]['title']}》" + (f" — {programs[i]['intro'][:160]}" if programs[i].get("intro") else "")
                      for i in order)
    who = (f"[인물]\n{persona_text(persona, facility_name)}\n\n" if persona else
           "[역할] 너는 이 시설의 관람객 수요를 판단하는 중립적인 평가자다.\n\n")
    user = (who + (NATIONAL_FACTS + "\n\n" if grounded else "")
            + f"[시설] {facility_name}\n[전시 목록]\n{lines}\n\n"
            + ("[질문] 이 인물로서 각 전시를 보러 갈 가능성(0~100)과 관심도(1~5)를 매겨라." if persona else
               "[질문] 각 전시가 이 시설에서 일반 관람객을 얼마나 끌어모을지 0~100 점수로 매겨라.")
            + ' JSON: {"ratings": [{"id": "...", "visit_prob": 0~100, "interest": 1~5}]} 모든 id 포함.')
    rnd = random.Random(seed * 7 + rep + (zlib.crc32(persona["id"].encode()) if persona else 0))
    out = llm.json(SYSTEM if persona else "반드시 요청한 JSON 형식으로만 답한다.", user, temperature=0.7, tag=f"rate{rep}",
                   mock_fn=lambda: {"ratings": [{"id": p["id"], "visit_prob": rnd.randint(0, 100), "interest": rnd.randint(1, 5)} for p in programs]})
    items = out if isinstance(out, list) else out.get("ratings", next((v for v in out.values() if isinstance(v, list)), []))
    got = {str(r.get("id")): r for r in items if isinstance(r, dict)}
    return {p["id"]: float(got[p["id"]].get("visit_prob", np.nan)) if p["id"] in got else np.nan for p in programs}


if __name__ == "__main__":
    import sys

    sys.path.insert(0, str(HERE))
    vi = VirtualInterview()
    print("provider:", vi.llm.provider, vi.llm.model, "(meaningful)" if vi.llm.meaningful else "(MOCK — set GEMINI_API_KEY)")
    plan = {"facility": "SeMA_북서울미술관", "program_name": "20대 대상 미디어아트 기획전", "start_date": "2026-11-14",
            "end_date": "2026-12-27", "description": "미디어아트와 사운드 설치 중심의 체험형 전시", "target": {"ages": ["20대"]}}
    r = vi.run(plan, "16644156", "서울시립 북서울미술관", n=8)
    print(json.dumps({k: r[k] for k in ("provider", "n_personas", "summary")}, ensure_ascii=False, indent=1)[:2500])
    print("personas:", [(a["id"], a["age"], a["sex"], a["district"], a["region"], a["weekpart"]) for a in r["answers"]])
