"""v4.1 가상인터뷰 점검 (LLM 없음 — mock / 가짜 LLM).
  python -X utf8 tests/test_v41_interview.py
1 표 49 기준값: 합 100, 보기는 기존 BARRIERS 안에서만, 성·연령에 따라 달라짐
2 방문 시기: lg_when_pct 키 = 기존 WHEN 5개, 합 100, '가지 않음' = 입력값
3 조정 폭 제한: 가짜 LLM 이 ±50 을 돌려줘도 걸림돌 ±cap, 시기 ±max 안
4 LG 수치 미전송: when_adjust 프롬프트에 LG 주말 비중·낮 비중 숫자가 없음
5 mock 실행: caveats 5개, 패널 요약 키 집합이 v4 와 같음, barrier_pct·when_pct 출처 문장 포함"""
import os, sys, json
sys.dont_write_bytecode = True
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
os.environ.setdefault("WHATIF_RUNTIME_DIR", str(ROOT / "runtime"))
os.environ["WHATIF_LLM_PROVIDER"] = "mock"
sys.path.insert(0, str(ROOT / "src"))
from whatif.interview import persona_interview as PI  # noqa: E402

ok = fail = 0


def check(name, cond, info=""):
    global ok, fail
    ok += bool(cond); fail += (not cond)
    print(("PASS " if cond else "FAIL ") + name + (f"  ({info})" if info and not cond else ""))


# 1
young = [{"age": "20대", "sex": "여성", "weight": 1.0}] * 4
old = [{"age": "60대 이상", "sex": "남성", "weight": 1.0}] * 4
py, po = PI.survey_barrier_prior(young), PI.survey_barrier_prior(old)
check("표49 기준값 합 100", abs(sum(py.values()) - 100) < 0.6 and abs(sum(po.values()) - 100) < 0.6, f"{sum(py.values())}")
check("표49 보기 ⊂ BARRIERS", set(py) <= set(PI.BARRIERS) and set(po) <= set(PI.BARRIERS), f"{set(py) - set(PI.BARRIERS)}")
check("성·연령에 따라 다름(20대 여성 비용 > 60대+ 남성 비용)", py["비용이 많이 든다"] > po["비용이 많이 든다"], f"{py} {po}")
check("코드 성별 표기(MALE/FEMALE)도 처리", PI.survey_barrier_prior([{"age": "30대", "sex": "FEMALE", "weight": 1}]) ==
      PI.survey_barrier_prior([{"age": "30대", "sex": "여성", "weight": 1}]))
# 2
base = {"weekend_share": 0.4, "day_share": {"주중": 0.8, "주말": 0.9}}
w = PI.lg_when_pct(base, 75.0)
check("시기 키 = WHEN 5개", set(w) == set(PI.WHEN), f"{set(w)}")
check("시기 합 100", abs(sum(w.values()) - 100) < 0.6, f"{sum(w.values())}")
check("가지 않음 = 입력값", w["가지 않음"] == 75.0)
check("주말 비중 = LG 값(방문자 중)", abs((w["주말 낮"] + w["주말 저녁"]) / 25 - 0.4) < 0.01)


# 3
class FakeLLM:
    meaningful = True
    def __init__(self, out): self.out, self.prompts = out, []
    def json(self, system, user, temperature=0.7, tag="", mock_fn=None):
        self.prompts.append(user); return self.out


adj, _ = PI.adjust_barrier(FakeLLM({"adjust_pp": {k: 50 for k in py}}), py, "테스트", "기획안", cap=5.0)
raw = {k: py[k] + 5 for k in py}; s = sum(raw.values())
check("걸림돌 보정 ±cap 제한", all(abs(adj[k] - round(100 * raw[k] / s, 1)) < 0.11 for k in py), f"{adj}")
check("걸림돌 보정 키 추가 없음", set(adj) == set(py))
fl = FakeLLM({"weekend_shift_pp": 50, "evening_shift_pp": -50, "reason": "x"})
ws, es, _ = PI.when_adjust(fl, "기획안 문장", "시설", cap=10.0)
check("시기 조정 ±max 제한", ws == 10.0 and es == -10.0, f"{ws} {es}")
# 4
lgw = PI._lg_when("16644156", [11, 12])
check("LG 시기 기본값 계산(북서울)", lgw is not None and 0 < lgw["weekend_share"] < 1, f"{lgw}")
nums = {f"{100 * lgw['weekend_share']:.1f}", f"{100 * lgw['weekend_share']:.0f}%", f"{lgw['weekend_share']:.2f}"}
check("시기 조정 프롬프트에 LG 수치 없음", not any(n in fl.prompts[0] for n in nums), f"{fl.prompts[0][:200]}")
# 5
plan = {"facility": "SeMA_북서울미술관", "program_name": "테스트 전시", "start_date": "2026-11-14", "end_date": "2026-12-27",
        "description": "체험형 전시", "fee_type": "무료", "target": {"ages": ["30대"]}}
r = PI.VirtualInterview().run(plan, "16644156", "서울시립 북서울미술관", n=8)
check("caveats 5개 유지", len(r["caveats"]) == 5, f"{len(r['caveats'])}")
EXPECT = json.loads((ROOT / "tests" / "_v4_summary_keys.json").read_text(encoding="utf-8")) if (ROOT / "tests" / "_v4_summary_keys.json").exists() else None
if EXPECT:
    check("요약 키 집합 = v4", sorted(r["summary"]) == EXPECT, f"{set(r['summary']) ^ set(EXPECT)}")
check("barrier_pct = 표 49(보기 ⊂ BARRIERS, 합 100)", set(r["summary"]["barrier_pct"]) <= set(PI.BARRIERS) and abs(sum(r["summary"]["barrier_pct"].values()) - 100) < 0.6)
check("when_pct = WHEN 5개", set(r["summary"]["when_pct"]) == set(PI.WHEN))
check("주의 문구: 이유 편향", "구체적 이유(비용·어색함)를 과대" in r["caveats"][0])
check("주의 문구: 걸림돌 출처·전국값", "표 49" in r["caveats"][4] and "전국값" in r["caveats"][4])
check("주의 문구: 시기 출처", r["caveats"][3].startswith("[방문 시기 출처: LG U+]"))
check("AUC 대표값 0.76 표기, 0.82 미표기", "0.76" in r["caveats"][1] and "0.82" not in r["caveats"][1])
check("비관람층·목표층도 표 49", all(set(p["summary"]["barrier_pct"]) <= set(PI.BARRIERS) for p in (r["non_visitor_panel"], r["target_panel"])))
print(f"\n{ok} passed, {fail} failed")
sys.exit(1 if fail else 0)
