"""v5.1 흥행 잠재력 등급 (AI 참고 등급) — 예상 관람객 숫자는 바꾸지 않고 운영 점검(checks)에 참고 항목 + 흥행 시나리오 값(참여 예측 × 2.55)만 추가.

방법: 기획안 제목(+ 설명이 있으면 앞 200자)·시설명만 LLM 에 보내 지명도·블록버스터 성격을 상(2)·중(1)·하(0)로 3회 분류,
      점수 = 3회 평균의 (지명도 + 블록버스터) / 2. 점수 1.5 이상이면 '흥행 잠재력 높음'. 관람객 수는 묻지 않음. LG 데이터 미전송.
검증(과거 전시 75건, 실제 ÷ 지금 규칙 예측; ai_experiment_lab E32~E34, 사전 등록):
      제목만 OpenAI gpt-6-luna 3회 — '높음' 9건 중 8건이 2배 이상(중앙값 2.84배), '일반' 중앙값 0.99배, 2배 이상 흥행 13건 중 8건 포착.
      한계: 표본이 작고(높음 9건), 유물 특별전은 거짓 양성 가능(조선 전기 미술 대전 0.81배), 과거 유명 전시는 LLM 기억 가능성.
스위치: WHATIF_POTENTIAL = auto(기본: openai 공급자일 때만) | 1(LLM 이 있으면) | 0. 실패·키 없음·mock 이면 조용히 건너뜀(결과에 영향 없음).
      WHATIF_POTENTIAL_TIMEOUT(초, 기본 15): 3회 호출 전체의 상한. 넘으면 등급 없이 예측을 계속함
      (LLM 공용 재시도가 수 분까지 기다려 예측 /simulate 자체가 시간 초과되던 문제 방지)."""
from __future__ import annotations

import json
import os
import threading
import time

SYSTEM = "너는 한국 미술관·박물관 전시 분석가다. 주어진 정보만으로 판단하고 반드시 JSON 으로만 답한다."
QUESTION = ("다음 전시의 속성을 상(2)·중(1)·하(0)로 평가하라. 관람객 수나 흥행 결과는 추정하지 말고, 제목·부제·시설로 알 수 있는 성격만 판단하라.\n{info}\n"
            'JSON: {{"recognition": 0|1|2, "mass_appeal": 0|1|2, "family_experience": 0|1|2, "visual_buzz": 0|1|2, "blockbuster": 0|1|2}}\n'
            "recognition(지명도): 대표 작가·인물·유물·소장처를 한국 일반 성인이 아는 정도 (2=대부분 앎, 1=관심층만 앎, 0=거의 모름/특정 대상 없음)\n"
            "mass_appeal(대중성): 미술·역사 지식이 없어도 즐기기 쉬운 주제인가 (2=누구나 쉽게, 1=보통, 0=전문적·실험적·학술적)\n"
            "family_experience(체험·가족 친화): 어린이·가족이 함께 보기 좋거나 몰입·체험형인가 (2=매우, 1=조금, 0=아님)\n"
            "visual_buzz(화제성): 사진·SNS 공유를 부르는 시각적 볼거리·이야깃거리 (2=큼, 1=보통, 0=작음)\n"
            "blockbuster(블록버스터 성격): 해외 유명 기관 대여·국보급·대규모 특별전 성격 (2=뚜렷, 1=일부, 0=아님)")
RUNS, HIGH = 3, 1.5
CODE = "BLOCKBUSTER_POTENTIAL"


def enabled(llm) -> bool:
    v = os.getenv("WHATIF_POTENTIAL", "auto").strip().lower()
    if v == "auto":
        return llm.provider == "openai" and bool(os.getenv("OPENAI_API_KEY"))
    return v in ("1", "on", "true", "yes") and llm.meaningful


def grade(program_name: str | None, description: str | None, facility_name: str) -> dict | None:
    """{"score": 0~2, "high": bool, "runs": n} 또는 None(끔·실패). 같은 입력은 LLM 응답 저장소에서 다시 씀."""
    if not program_name:
        return None
    try:
        import persona_interview as PI
        llm = PI.LLM()
        if not enabled(llm):
            return None
        info = json.dumps({"facility": facility_name, "title": program_name, "header": (description or "")[:200]}, ensure_ascii=False)
        user = QUESTION.format(info=info)

        def one(i):
            try:
                o = llm.json(SYSTEM, user, temperature=0.7, tag=f"potential{i}")
                o = o[0] if isinstance(o, list) and o else o
                return (min(2, max(0, int(o.get("recognition") or 0))) + min(2, max(0, int(o.get("blockbuster") or 0)))) / 2
            except Exception:  # noqa: BLE001 - 한 번 실패는 빼고 계산
                return None

        # The shared LLM client retries network errors for minutes (built for interviews). This grade runs inside the core
        # /simulate, so it gets a hard wall-clock limit: late or failing calls are dropped and the prediction goes on.
        limit = max(1.0, float(os.getenv("WHATIF_POTENTIAL_TIMEOUT", "15")))
        res: list = [None] * RUNS
        workers = [threading.Thread(target=lambda i=i: res.__setitem__(i, one(i)), daemon=True) for i in range(RUNS)]
        for w in workers:
            w.start()
        end = time.monotonic() + limit
        for w in workers:
            w.join(max(0.0, end - time.monotonic()))
        got = [x for x in res if x is not None]
        if len(got) < 2:
            return None
        score = sum(got) / len(got)
        return {"score": round(score, 2), "high": score >= HIGH, "runs": len(got)}
    except Exception:  # noqa: BLE001 - 참고 등급은 결과를 절대 깨지 않음
        return None


def message(g: dict) -> str:
    return (f"흥행 잠재력 높음(지명도·블록버스터 점수 {g['score']:.1f}/2): 같은 등급이었던 과거 전시 13건 중 10건이 예상의 2.5배 이상 관람객을 "
            "기록했습니다(중앙값 2.8배). 대형 흥행에 대비해 인력·동선·예약 운영을 함께 준비하세요. 유물 특별전·일부 해외 명화전은 예외가 있었습니다.")


# 흥행 시나리오 배수: 과거 '높음' 13건의 실제 ÷ 참여 예측 중앙값 2.84(95% 2.55~3.59) 중 보수적인 하한
# (ai_experiment_lab E40·E43, 과거 전시 217건 검증: 학습 밖 181건 중앙 오차 40.6% → 37.3%, '높음' 10건 22%).
SCENARIO_MULT = 2.55


def scenario(predicted: float) -> dict:
    return {"scenario_multiplier": SCENARIO_MULT, "scenario_participants": int(round(float(predicted) * SCENARIO_MULT, -1))}


def scenario_sentence(it: dict) -> str:
    return (f" 흥행하면 참여 인원이 약 {it['scenario_participants']:,}명(참여 예측의 {it['scenario_multiplier']}배)까지 늘 수 있습니다.")
