"""v5 응답 값 무결성 시험 (mock LLM, API 키 불필요).  python -X utf8 tests/test_v5_contract_values.py
요청 10개(상태 4종, 인터뷰 켬: 서울시립 3관·국립중앙·참고 추정, 목표층·요금·휴관·실측 있음/없음/이름 불일치)를 실제 API(whatif.run)로 돌려
tests/contract_check.py 로 모든 값 검사 + 시뮬레이터 숫자가 인터뷰 켬/끔에 따라 바뀌지 않는지 + caveats 고정 표지 계약."""
import json, os, shutil, subprocess, sys, tempfile
sys.dont_write_bytecode = True
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
TMP = Path(tempfile.mkdtemp(prefix="v5contract_"))
os.environ["WHATIF_RUNTIME_DIR"] = str(TMP)
os.environ.setdefault("WHATIF_LLM_PROVIDER", "mock")
sys.path.insert(0, str(ROOT / "src")); sys.path.insert(0, str(ROOT / "tests"))
import whatif  # noqa: E402
from whatif.interview import persona_interview as PI  # noqa: E402
from whatif.concept.schema import plan_key  # noqa: E402
from contract_check import check_response, MARK  # noqa: E402

ok = fail = 0


def check(name, cond, info=""):
    global ok, fail
    ok += bool(cond); fail += (not cond)
    print(("PASS " if cond else "FAIL ") + name + (f"  ({info})" if info and not cond else ""))


# 계약: 서비스 표지 = 검사기 표지
check("caveats 표지 계약(서비스 MARK = 검사기 MARK)", all(PI.MARK[k] == MARK[k] for k in ("virtual", "measured", "no_measured", "vp_model", "rank", "when_lg", "when_llm"))
      and set(MARK["barrier"]) == {PI.MARK[k] for k in ("barrier_survey", "barrier_measured", "barrier_mixed", "barrier_llm")})
# 실측 파일: 이름 정규화 연결 / 다른 이름은 연결하지 않고 안내
subprocess.run([sys.executable, "-X", "utf8", "-B", str(ROOT / "scripts" / "concept_synthetic.py"), "--fid", "16644156", "--program", "빛과 소리의 정원",
                "--n", "400"], check=True, env={**os.environ}, capture_output=True)
REQ = {
    "bukseoul_goal_fee": {"facility": "북서울미술관", "period": "2027.3.2~2027.5.30", "closed": "월요일", "goal": "30대 40대", "program_name": "빛 과 소리의 정원!",
                          "description": "미디어아트 체험형 전시", "fee": "무료", "interview": True, "n_personas": 8},
    "bukseoul_nomatch": {"facility": "북서울미술관", "period": "2027.3.2~2027.5.30", "closed": "월요일", "program_name": "빛과 소리 정원展",
                         "fee": "무료", "interview": True, "n_personas": 8},
    "nmk_paid": {"facility": "국립중앙박물관", "period": "2027.5.1~2027.8.31", "goal": "가족", "program_name": "고대 이집트", "fee": "성인 15000원",
                 "interview": True, "n_personas": 10},
    "seosomun_youth": {"facility": "서소문본관", "period": "2027.2.2~2027.3.28", "closed": "월요일", "goal": "청년", "interview": True, "n_personas": 6},
    "namseoul_senior": {"facility": "남서울미술관", "period": "2027.8.2~2027.10.24", "closed": "월요일, 화요일", "goal": "60대", "interview": True},
    "tierb_iv": {"facility": "서울역사박물관", "period": "2027.5.4~2027.6.27", "closed": "월요일", "goal": "가족", "interview": True},
    "photo_noiv": {"facility": "사진미술관", "period": "2027.4.27~2027.7.18", "closed": "월요일", "interview": False},
    "bench": {"facility": "마포아트센터", "period": "2027.5.1~2027.5.31", "interview": True},
    "unsupported": {"facility": "국립현대미술관", "period": "2027.5.1~2027.6.30", "interview": True},
    "invalid": {"facility": "북서울미술관", "period": "2027.5.30~2027.5.1", "interview": False},
}
R = {}
for k, req in REQ.items():
    os.environ["WHATIF_CONCEPT_ALLOW_SYNTHETIC"] = "1" if k.startswith("bukseoul") else "0"
    R[k] = whatif.run(req)
    probs = check_response(R[k], PI)
    check(f"[{k}] 값 무결성 ({R[k].get('status')})", not probs, "; ".join(probs[:6]))
os.environ["WHATIF_CONCEPT_ALLOW_SYNTHETIC"] = "0"
c0 = R["bukseoul_goal_fee"]["result"]["interview"]["caveats"]
check("이름 정규화(띄어쓰기·기호 차이)로 실측 연결 + SYNTHETIC 표시", MARK["measured"] in c0[0] and "SYNTHETIC" in c0[0], c0[0][:200])
c1 = R["bukseoul_nomatch"]["result"]["interview"]["caveats"]
check("다른 이름은 연결하지 않고 후보 안내", MARK["no_measured"] in c1[0] and "실측 파일 이름 불일치" in c1[0], c1[0][-200:])
iv = R["nmk_paid"]["result"]["interview"]
check("국립중앙: 실측 없음·설문 기준 걸림돌·LG 시기", MARK["no_measured"] in iv["caveats"][0] and iv["caveats"][4].startswith("[걸림돌 출처: 설문 기준]")
      and iv["caveats"][3].startswith(MARK["when_lg"]))
check("방문 시기 AI 보정 기본 꺼짐", "AI 보정" not in iv["caveats"][3])
# 인터뷰가 시뮬레이터 숫자를 바꾸지 않는지(같은 요청 인터뷰 끔)
for k in ("nmk_paid", "seosomun_youth"):
    off = whatif.run({**REQ[k], "interview": False})
    a, b = R[k]["result"], off["result"]
    same = (a["simulation"]["summary"] == b["simulation"]["summary"] and a["simulation"]["uncertainty"] == b["simulation"]["uncertainty"]
            and a["simulation"]["weekly"] == b["simulation"]["weekly"] and a.get("goal_probability") == b.get("goal_probability")
            and a.get("segments") == b.get("segments") and a.get("best_windows") == b.get("best_windows"))
    check(f"[{k}] 인터뷰 켬/끔 시뮬레이터 숫자 동일", same)
# 판단표 걸림돌 행 문장 = barrier_pct 1위와 일치
for k in ("nmk_paid", "seosomun_youth", "bukseoul_goal_fee"):
    r = R[k]["result"]; s = r["interview"]["summary"]
    row = next((x for x in r["decision_card"]["rows"] if x["question"].startswith("무엇이 걸림돌")), None)
    top = max(s["barrier_pct"], key=s["barrier_pct"].get) if s.get("barrier_pct") else None
    check(f"[{k}] 판단표 걸림돌 문장이 분포 1위로 시작", row is not None and top and row["answer"].split(": ", 1)[1].startswith(top), (row or {}).get("answer", "")[:160])
shutil.rmtree(TMP, ignore_errors=True)
print(f"\n{ok} passed, {fail} failed")
sys.exit(1 if fail else 0)
