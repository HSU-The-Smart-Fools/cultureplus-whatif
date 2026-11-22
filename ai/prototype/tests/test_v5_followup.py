"""v5 꼬리질문(WHATIF_IV_FOLLOWUP) 점검 — 가짜 LLM(실제처럼 JSON 응답), API 키 불필요.
  python -X utf8 tests/test_v5_followup.py
1 꺼짐(기본): 호출 수 = 인원 수, 표시 없음   2 켜짐: 호출 수 = 2배, 고친 답이 최종 답, '[꼬리질문 적용] n명 중 m명' 표시
3 수치(방문 가능성·barrier_pct·when_pct)는 꼬리질문과 무관하게 동일   4 꼬리질문 실패해도 인터뷰 정상(첫 답 유지)   5 응답 값 무결성 검사 통과"""
import json, os, sys, tempfile
sys.dont_write_bytecode = True
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
os.environ["WHATIF_RUNTIME_DIR"] = tempfile.mkdtemp(prefix="v5fu_")
os.environ["WHATIF_LLM_PROVIDER"] = "mock"
sys.path.insert(0, str(ROOT / "src")); sys.path.insert(0, str(ROOT / "tests"))
from whatif.interview import persona_interview as PI  # noqa: E402
from contract_check import check_interview  # noqa: E402

ok = fail = 0


def check(name, cond, info=""):
    global ok, fail
    ok += bool(cond); fail += (not cond)
    print(("PASS " if cond else "FAIL ") + name + (f"  ({info})" if info and not cond else ""))


class FakeLLM(PI.LLM):
    """첫 답: 비용 걸림돌·'가겠다'(과장) / 꼬리질문: '특별한 걸림돌 없음'·'잘 모르겠다'로 고침. fail_followup 이면 꼬리질문에서 예외."""
    def __init__(self, fail_followup=False):
        super().__init__(provider="mock"); self.calls = 0; self.fu_calls = 0; self.fail_followup = fail_followup

    @property
    def meaningful(self):
        return True

    def json(self, system, user, temperature=0.7, tag="", mock_fn=None):
        self.calls += 1
        if "[꼬리질문]" in user:
            self.fu_calls += 1
            if self.fail_followup:
                raise RuntimeError("follow-up down")
            return {"interest": 2, "intent": "잘 모르겠다", "when": "주말 낮", "barrier_top3": [{"barrier": "특별한 걸림돌 없음", "prob": 100}],
                    "channel": "지인 추천", "comment": "딱히 갈 이유가 없다(근거: 지난 1년 관람 적음)", "would_change_mind": "특별히 없음", "evidence": "지난 1년 전시 0회", "changed": True}
        return {"interest": 4, "intent": "가겠다", "when": "주말 낮", "barrier_top3": [{"barrier": "비용이 많이 든다", "prob": 70}, {"barrier": "시간이 없다", "prob": 30}],
                "channel": "인스타그램 등 SNS", "comment": "비싸서 망설여진다", "would_change_mind": "할인", "evidence": "주말 여가"}


plan = {"facility": "SeMA_북서울미술관", "program_name": "꼬리질문 점검", "start_date": "2026-11-14", "end_date": "2026-12-27", "description": "체험형 전시", "fee_type": "무료"}
runs = {}
for mode, env, fail_fu in (("off", "0", False), ("on", "1", False), ("on_fail", "1", True)):
    os.environ["WHATIF_IV_FOLLOWUP"] = env
    llm = FakeLLM(fail_followup=fail_fu)
    r = PI.VirtualInterview(llm=llm).run(plan, "16644156", "서울시립 북서울미술관", n=8, n_non_visitors=4)
    n_people = len(r["answers"]) + len(r["non_visitor_panel"]["answers"])
    runs[mode] = (r, llm, n_people)
r0, l0, n0 = runs["off"]; r1, l1, n1 = runs["on"]; r2, l2, n2 = runs["on_fail"]
check("꺼짐: 꼬리질문 호출 0, 표시 없음", l0.fu_calls == 0 and "[꼬리질문 적용]" not in r0["caveats"][0])
check("켜짐: 인원마다 꼬리질문 1회(호출 2배)", l1.fu_calls == n1 and l1.calls == 2 * n1, f"{l1.calls} vs {n1}")
check("켜짐: 고친 답이 최종 답", all(a["intent"] == "잘 모르겠다" and a["barrier"] == "특별한 걸림돌 없음" and "딱히" in a["comment"] for a in r1["answers"]))
check("켜짐: 표시 '[꼬리질문 적용] n명 중 m명'", f"{n1}명 중 {n1}명" in r1["caveats"][0], r1["caveats"][0][-160:])
check("수치 불변: 방문 가능성·barrier_pct·when_pct", [a["visit_probability"] for a in r0["answers"]] == [a["visit_probability"] for a in r1["answers"]]
      and r0["summary"]["barrier_pct"] == r1["summary"]["barrier_pct"] and r0["summary"]["when_pct"] == r1["summary"]["when_pct"])
check("응답 키 동일(꺼짐/켜짐)", sorted(r0["summary"]) == sorted(r1["summary"]) and sorted(r0["answers"][0]) == sorted(r1["answers"][0]))
check("꼬리질문 실패 시 첫 답 유지·인터뷰 정상", r2["status"] == "COMPLETED" and all(a["intent"] == "가겠다" for a in r2["answers"]) and f"{n2}명 중 0명" in r2["caveats"][0])
for k, (r, _, _) in runs.items():
    probs = check_interview(r, PI)
    check(f"[{k}] 응답 값 무결성", not probs, "; ".join(probs[:5]))
print(f"\n{ok} passed, {fail} failed")
sys.exit(1 if fail else 0)
