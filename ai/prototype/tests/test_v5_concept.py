"""v5 점검 (LLM 없음 — mock / 가짜 LLM, 가상 샘플은 SYNTHETIC).
  python -X utf8 tests/test_v5_concept.py
A 걸림돌 보정 조건(가격·운영시간 요소), 휴관 요일 반영 when
B 컨셉 테스트: 스키마 검증, SYNTHETIC 기본 제외, raking 이 LG 구성에 가까워지는지, 표본 부족 칸
C 서비스 연결: 실측 있음/없음 caveats, 요약 키 = v4, 실측 패널 값 교체, 보기 이름 유지
D 변형안: 제한 폭, 실측 없으면 의향 미표시
E 사전 등록: 저장·해시 검증·변조 감지·평가
F 보고서: 체크리스트 + [데이터 수치]/[실측 반응]/[AI 가설] 세 칸, 출처 라벨"""
import json, os, shutil, subprocess, sys, tempfile
sys.dont_write_bytecode = True
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
TMP = Path(tempfile.mkdtemp(prefix="v5test_"))
os.environ["WHATIF_RUNTIME_DIR"] = str(TMP)
os.environ["WHATIF_LLM_PROVIDER"] = "mock"
sys.path.insert(0, str(ROOT / "src"))
import numpy as np  # noqa: E402
import pandas as pd  # noqa: E402
from whatif.interview import persona_interview as PI  # noqa: E402
from whatif.concept import donors as CD, raking as CR, variants as CV, prereg  # noqa: E402
from whatif.concept.schema import plan_key, validate, BARRIERS  # noqa: E402

ok = fail = 0


def check(name, cond, info=""):
    global ok, fail
    ok += bool(cond); fail += (not cond)
    print(("PASS " if cond else "FAIL ") + name + (f"  ({info})" if info and not cond else ""))


# A
check("보정 조건 없음: 무료·전 요일·시간 언급 없음", PI.barrier_factors({"fee_type": "무료", "description": "사진전"}) == [])
check("보정 조건 있음: 유료", bool(PI.barrier_factors({"fee_type": "유료 15000원"})))
check("보정 조건 있음: 야간 운영", bool(PI.barrier_factors({"fee_type": "무료", "description": "금요일 야간 개장 21시까지"})))
allw = PI._lg_when("16644156", [11, 12]); part = PI._lg_when("16644156", [11, 12], ["WED", "THU", "FRI", "SAT", "SUN"])
check("휴관 요일 반영 시 주말 비중 증가(월·화 휴관)", part["weekend_share"] > allw["weekend_share"] and part["closed_days"] == ["MON", "TUE"], f"{allw} {part}")
# B
FID, PROG = "16644156", "테스트 기획안"
subprocess.run([sys.executable, "-X", "utf8", "-B", str(ROOT / "scripts" / "concept_synthetic.py"), "--fid", FID, "--program", PROG, "--n", "400"],
               check=True, env={**os.environ}, capture_output=True)
f = TMP / "concept_tests" / f"{plan_key(FID, PROG)}.csv"
check("가상 샘플 파일 생성(SYNTHETIC)", f.exists() and (pd.read_csv(f).source == "SYNTHETIC").all())
check("SYNTHETIC 은 기본적으로 읽지 않음", CD.load(FID, PROG, [11, 12]) is None)
c = CD.load(FID, PROG, [11, 12], allow_synthetic=True)
check("SYNTHETIC 허용 시 로드·가중", c is not None and abs(c["df"].w.mean() - 1) < 1e-6)
d0, iss = validate(pd.read_csv(f, dtype=str).assign(consent=lambda x: np.where(np.arange(len(x)) < 10, "N", "Y")))
check("동의 없는 행 제외", len(d0) == 390 and any("동의 없음" in s for s in iss))
t = CR.lg_targets(FID, [11, 12]); d = c["df"]
tgt_age = pd.Series({k[1]: v for k, v in t["sex_age"].items()}).groupby(level=0).sum()
uw = d.age_band.value_counts(normalize=True); ww = d.groupby("age_band").w.sum() / d.w.sum()
e_u = float((uw.reindex(tgt_age.index).fillna(0) - tgt_age).abs().mean()); e_w = float((ww.reindex(tgt_age.index).fillna(0) - tgt_age).abs().mean())
check("raking 후 연령 구성이 LG 에 더 가까움", e_w < e_u, f"{e_u:.3f} → {e_w:.3f}")
fr = c["fit"]
check("기본 가중: 성·연령 마진만, 개선 보고", list(fr) == ["sa"] and fr["sa"]["after_max_pp"] < fr["sa"]["before_max_pp"], f"{fr}")
os.environ["WHATIF_CONCEPT_RAKE_RESIDENCE"] = "1"
fr2 = CD.load(FID, PROG, [11, 12], allow_synthetic=True)["fit"]
os.environ["WHATIF_CONCEPT_RAKE_RESIDENCE"] = "0"
check("거주지 마진 켜면 두 마진 모두 개선 보고", len(fr2) == 2 and all(v["after_max_pp"] < v["before_max_pp"] for v in fr2.values()), f"{fr2}")
check("유효 표본 수 < n (가중 손실 표시)", CR.kish_n(d.w) < len(d))
segs = c["segments"]
check("표본 부족 칸은 수치 미표시", any("note" in v for v in segs.values()) and all(("note" in v) or ("intent_top2_pct" in v) for v in segs.values()))
check("barrier_dist 합 100, 보기 ⊂ BARRIERS", abs(sum(segs["전체"]["barrier_dist_pct"].values()) - 100) < 0.6 and set(segs["전체"]["barrier_dist_pct"]) <= set(BARRIERS))
# C
plan = {"facility": "SeMA_북서울미술관", "program_name": PROG, "start_date": "2026-11-14", "end_date": "2026-12-27", "description": "체험형 미디어 전시",
        "fee_type": "무료", "days_of_week": ["WED", "THU", "FRI", "SAT", "SUN"], "target": {"ages": ["30대"]}}
os.environ["WHATIF_CONCEPT_ALLOW_SYNTHETIC"] = "1"
r1 = PI.VirtualInterview().run(plan, FID, "서울시립 북서울미술관", n=8)
os.environ["WHATIF_CONCEPT_ALLOW_SYNTHETIC"] = "0"
r0 = PI.VirtualInterview().run(plan, FID, "서울시립 북서울미술관", n=8)
EXPECT = json.loads((ROOT / "tests" / "_v4_summary_keys.json").read_text(encoding="utf-8"))
check("요약 키 = v4 (실측 있음/없음)", sorted(r1["summary"]) == EXPECT and sorted(r0["summary"]) == EXPECT)
check("caveats 5개 유지", len(r1["caveats"]) == 5 and len(r0["caveats"]) == 5)
check("실측 있음 표시", "[실측 반응 있음]" in r1["caveats"][0] and "[실측 응답 없음]" in r0["caveats"][0])
check("실측 패널 의향 = 실측 집계(전체)", r1["summary"]["intent_pct"] == segs["전체"]["intent_pct"], f"{r1['summary']['intent_pct']} vs {segs['전체']['intent_pct']}")
check("intent_pct 보기 이름 유지", set(r1["summary"]["intent_pct"]) <= {"가겠다", "잘 모르겠다", "안 가겠다"})
check("실측 걸림돌 보기 ⊂ BARRIERS", set(r1["summary"]["barrier_pct"]) <= set(PI.BARRIERS))
check("실측 없음: 걸림돌 = 표 49", "표 49" in r0["caveats"][4])
check("when 휴관 요일 표시", "휴관 요일 MON·TUE 제외" in r0["caveats"][3], r0["caveats"][3][:120])
check("주의: 순위 판단 금지 / 이유 편향", "순위" in r0["caveats"][2] and "구체적 이유(비용·어색함)를 과대" in r0["caveats"][0])
# D
class FakeLLM:
    meaningful = True
    def json(self, system, user, temperature=0.7, tag="", mock_fn=None):
        return {"intent_shift_pp": 40, "barrier_shift_pp": {"비용이 많이 든다": -40}, "why": "가설"}
base_m = {"source": "measured", "intent_top2_pct": 30.0, "barrier_pct": {"비용이 많이 든다": 30.0, "시간이 없다": 70.0}}
w = CV.whatif(FakeLLM(), "기획안", {"name": "무료", "change": "무료로"}, base_m, 5, 5)
check("변형안 의향 ±5 제한, 전후 함께", w["intent_top2_pct"]["after"] == 35.0 and w["intent_top2_pct"]["before"] == 30.0)
check("변형안 라벨: 실측 → AI 보정", w["intent_top2_pct"]["before_label"] == "실측" and w["intent_top2_pct"]["after_label"].startswith("AI 보정"))
w2 = CV.whatif(FakeLLM(), "기획안", {"name": "무료", "change": "무료로"}, {"source": "survey", "intent_top2_pct": None, "barrier_pct": {"시간이 없다": 100.0}}, 5, 5)
check("실측 없으면 의향 수치 없음", "note" in w2["intent_top2_pct"])
# E
fake_res = {"model_version": "v5", "result": {"simulation": {"summary": {"with_program_visitors": 50000}, "uncertainty": {"with_program_80": [40000, 60000]}},
            "segments": {"top": [{"segment": "40대 여성", "expected_visitor_share_pct": 12.0}]}, "interview": r1}}
body = prereg.build(plan, plan_key(FID, PROG), fake_res, c, "v5")
p = prereg.save(body, TMP / "predictions"); p2 = prereg.save(body, TMP / "predictions")
check("사전 등록 저장·덮어쓰기 없음", p.exists() and p2.exists() and p != p2)
check("해시 검증", prereg.verify(json.loads(p.read_text(encoding="utf-8"))))
bad = json.loads(p.read_text(encoding="utf-8")); bad["prediction"]["visitors_total"]["value"] = 1
check("변조 감지", not prereg.verify(bad))
ev = prereg.evaluate(body, 55000, segs["전체"])
check("개막 후 평가(오차·구간·걸림돌 겹침)", ev["visitors_abs_pct_error"] == 9.1 and ev["visitors_in_interval80"] and "/3" in ev["barrier_top3_overlap"], f"{ev}")
# F
import whatif  # noqa: E402
resp = whatif.run({"facility": "북서울미술관", "period": "2026.11.14~2026.12.27", "closed": "월요일, 화요일", "program_name": "보고서 점검 전시",
                   "fee": "무료", "interview": True, "n_personas": 8})
txt = (resp.get("result") or {}).get("report", {}).get("text", "")
check("보고서: 체크리스트 먼저", "**기획 점검 체크리스트**" in txt and txt.index("**기획 점검 체크리스트**") < txt.index("**[데이터 수치]**"))
check("보고서: 세 칸", all(h in txt for h in ("**[데이터 수치]**", "**[실측 반응]**", "**[AI 가설]**")))
check("보고서: 실측 없으면 반응 수치 미표시", "반응 수치(의향·관심도)는 표시하지 않습니다" in txt)
check("보고서: 출처 라벨", all(s in txt for s in ("[데이터 모델", "[LG", "[설문 기준")))
check("API 응답 키(최상위) 유지", sorted(resp) == ["api_version", "elapsed_sec", "model_version", "ok", "result", "status", "warnings"])
shutil.rmtree(TMP, ignore_errors=True)
print(f"\n{ok} passed, {fail} failed")
sys.exit(1 if fail else 0)
