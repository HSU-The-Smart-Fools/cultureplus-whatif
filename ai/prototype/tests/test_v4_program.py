"""v4 추가 기능 점검 (전시 참여 인원·운영 중 갱신·인터뷰 방문 확률 모델) — 응답 필드는 원본과 같아야 한다.
    python -X utf8 tests/test_v4_program.py
LLM 은 mock 으로 고정(키 불필요). 실측 파일은 임시 runtime 폴더에만 만든다.
"""
from __future__ import annotations

import json
import os
import re
import shutil
import sys
import tempfile
from pathlib import Path

BASE = Path(__file__).resolve().parent.parent
TMP = Path(tempfile.mkdtemp(prefix="whatif_v4_"))
os.environ["WHATIF_RUNTIME_DIR"] = str(TMP)
os.environ["WHATIF_LLM_PROVIDER"] = "mock"
sys.path.insert(0, str(BASE / "src"))
import whatif  # noqa: E402
import numpy as np  # noqa: E402
import pandas as pd  # noqa: E402

R = []


def check(name, cond, detail=""):
    R.append((name, bool(cond), detail))
    print(("PASS " if cond else "FAIL ") + name + (f" — {detail}" if detail and not cond else ""))


def walk(o, p=""):
    yield p, o
    if isinstance(o, dict):
        for k, v in o.items():
            yield from walk(v, f"{p}.{k}")
    elif isinstance(o, list):
        for i, v in enumerate(o):
            yield from walk(v, f"{p}[{i}]")


DK = re.compile(r"\.(barrier_pct|channel_pct|intent_pct|when_pct|by_age|by_type)\.[^.\[]+")
norm = lambda p: DK.sub(lambda m: "." + m.group(1) + ".<v>", re.sub(r"\[\d+\]", "[*]", p))  # noqa: E731
keys = lambda r: {norm(p) for p, _ in walk(r) if "elapsed" not in p}  # noqa: E731

# ---------------------------------------------------------------- 1. 응답 키 = 원본 예시 응답 키 (인터뷰 끔)
ex_req = json.loads((BASE / "examples" / "requests.json").read_text(encoding="utf-8"))
for st in ("COMPLETED", "REFERENCE_ESTIMATE", "SCALE_BENCHMARK", "UNSUPPORTED", "INVALID_INPUT"):
    shipped = json.loads((BASE / "examples" / f"response_{st}.json").read_text(encoding="utf-8"))
    got = whatif.run(ex_req[st])
    a, b = keys(shipped), keys(got)
    check(f"keys_{st}_same_as_shipped_example", a == b, f"only_example={sorted(a - b)[:5]} only_v4={sorted(b - a)[:5]}")
    check(f"top_level_{st}", list(got.keys()) == list(shipped.keys()), str(list(got.keys())))

# ---------------------------------------------------------------- 2. 참여 인원 문장·규칙
import service  # noqa: E402
import program_attendance as PA  # noqa: E402
eng = service._engine()
pa = service._program_attendance(eng)
for fac, s, e, rule in (("SeMA_북서울미술관", "2026-12-01", "2027-01-31", "D"), ("SeMA_북서울미술관", "2027-04-06", "2027-06-27", "A"),
                        ("SeMA_남서울미술관", "2026-12-01", "2027-01-31", "A"), ("NMK_국립중앙박물관", "2027-05-01", "2027-08-31", "N")):
    plan = {"facility": fac, "program_name": "점검", "start_date": s, "end_date": e, "days_of_week": None, "closed_dates": [], "target": {"ages": ["20대"]}}
    eng.simulate(plan)
    est = pa.estimate(fac, eng._last_frame, eng._last_schedule, plan)
    check(f"rule_{fac}_{s}", est["rule"] == rule, est["rule"])
    check(f"band_order_{fac}_{s}", est["lo"] < est["point"] < est["hi"])
    check(f"program_below_facility_{fac}_{s}", est["point"] < est["facility_total"])
    g1, g2 = pa.goal_probability(est, est["point"] * 0.5), pa.goal_probability(est, est["point"] * 2)
    check(f"goal_prob_monotone_{fac}_{s}", g1 > g2, f"{g1} {g2}")
r = whatif.run({"facility": "서소문본관", "period": "2027년 4월 6일~2027년 6월 27일", "closed": "월요일", "goal": "2만명",
                "program_name": "동시대 회화전", "interview": False})["result"]
t = r["report"]["text"]
check("report_has_program_section", "## 이 전시 프로그램 예상 참여 인원" in t and "동시대 회화전" in t)
row = [x for x in r["decision_card"]["rows"] if x["question"] == "목표 인원을 달성할 수 있나"]
check("card_goal_row_has_program_sentence", row and "이 전시 참여 기준" in row[0]["simulator"])
check("summary_numbers_unchanged_meaning", r["simulation"]["summary"]["with_program_visitors"] > 0)
r2 = whatif.run({"facility": "서소문본관", "period": "2027년 4월 6일~2027년 6월 27일", "closed": "월요일", "goal": "2만명",
                 "program_name": "다른 이름", "description": "전혀 다른 설명", "interview": False})["result"]
check("program_text_does_not_change_numbers", r2["simulation"]["summary"] == r["simulation"]["summary"])

# ---------------------------------------------------------------- 3. 운영 중 갱신 (서버 쪽 실측 파일)
rows = []
for d in pd.date_range("2026-11-03", "2026-11-19"):
    if d.weekday() == 0:
        continue
    rows += [{"facility": "북서울미술관", "date": d.date(), "visitors": 1400, "program": ""},
             {"facility": "북서울미술관", "date": d.date(), "visitors": 420, "program": "겨울 미디어전"}]
pd.DataFrame(rows).to_csv(TMP / "actuals.csv", index=False, encoding="utf-8-sig")
req = {"facility": "북서울미술관", "period": "2026년 11월 3일~2027년 1월 31일", "closed": "월요일", "goal": "5만명", "program_name": "겨울 미디어전",
       "interview": False}
ra = whatif.run(req)
check("update_section_in_report", "운영 중 갱신" in ra["result"]["report"]["text"])
(TMP / "actuals.csv").unlink()
rb = whatif.run(req)
check("no_update_without_file", "운영 중 갱신" not in rb["result"]["report"]["text"])
check("update_keeps_keys", keys(ra) == keys(rb))
check("update_keeps_numbers", ra["result"]["simulation"] == rb["result"]["simulation"])
(TMP / "actuals.csv").write_text("garbage,,\n1,2", encoding="utf-8")
rc = whatif.run(req)
check("bad_actuals_file_ignored", rc.get("ok") and "운영 중 갱신" not in rc["result"]["report"]["text"])
(TMP / "actuals.csv").unlink()

# ---------------------------------------------------------------- 4. 인터뷰: 방문 확률 모델 + 응답 키 고정
import persona_interview as PI  # noqa: E402
vm = PI.visit_model()
check("visit_model_ready", vm.ok)
S = pd.read_parquet(BASE / "assets/data/seoul_survey_culture.parquet")
from sklearn.metrics import roc_auc_score  # noqa: E402
te = S.sample(2000, random_state=7)
mu = vm.m.predict(vm._X(te))
auc = roc_auc_score(te.visited_exh_or_museum, mu)
check("visit_model_auc_hidden_counts>=0.74", auc >= 0.74, f"{auc:.3f}")
p_lo = vm.prob({"twin": {"rid": te[te.exhibition_visits + te.museum_visits == 0].rid.iloc[0]}, "region": "서울 다른 자치구"}, 60, "16644156")
p_hi = vm.prob({"twin": {"rid": te.sort_values("exhibition_visits").rid.iloc[-1]}, "region": "서울 다른 자치구"}, 60, "16644156")
check("visit_prob_higher_for_frequent_visitor", p_hi > p_lo, f"{p_lo} {p_hi}")
acc = vm.access("16644156")
check("access_home_gu_highest", acc and max(acc, key=acc.get) == "시설과 같은 자치구(가까움)", str(acc))
check("barrier_dist_parse", PI._barrier_dist({"barrier_top3": [{"barrier": "시간이 없다", "prob": 60}, {"barrier": "비용", "prob": 40}]}) ==
      {"시간이 없다": 0.6, "비용이 많이 든다": 0.4})
iv = whatif.run({"facility": "남서울미술관", "period": "2027년 5월 4일~2027년 6월 27일", "closed": "월요일", "goal": "20대",
                 "fee": "무료", "interview": True, "n_personas": 8})["result"]["interview"]
allowed = {"id", "age", "sex", "district", "region", "weekpart", "weight", "twin_visited_exh_or_museum", "violations", *PI.ANSWER_KEYS}
ans = iv["answers"] + iv.get("non_visitor_panel", {}).get("answers", []) + iv.get("target_panel", {}).get("answers", [])
check("answer_keys_whitelisted", all(set(a) <= allowed for a in ans), str([sorted(set(a) - allowed) for a in ans][:2]))
check("no_internal_keys_leak", not any("_bd" in a or "_mode" in a or "barrier_top3" in a for a in ans))
check("visit_probability_from_model", all(a.get("visit_probability") is not None and 0 <= a["visit_probability"] <= 95 for a in ans))
check("barrier_pct_sums_100", abs(sum(iv["summary"]["barrier_pct"].values()) - 100) < 1.0, str(sum(iv["summary"]["barrier_pct"].values())))
check("caveats_count_unchanged", len(iv["caveats"]) == 5)

shutil.rmtree(TMP, ignore_errors=True)
n_ok = sum(ok for _, ok, _ in R)
print(f"\n{n_ok}/{len(R)} passed")
sys.exit(0 if n_ok == len(R) else 1)
