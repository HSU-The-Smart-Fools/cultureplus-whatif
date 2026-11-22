"""컨셉 테스트 실측 집계(반응 기준값) — 실측 설문이 들어오면 이 한 줄로 실행:
    python scripts/concept_run.py --fid 16644156 --program "빛과 소리의 정원" --start 2027-03-02 --end 2027-05-30
입력: runtime/concept_tests/{plan_id}.csv (스키마: surveys/concept_test_schema.md)
출력: runtime/concept_tests/{plan_id}_summary.json, _summary.md (세그먼트별 가중 집계, 95% 구간, 표본 부족 칸 표시)
--allow-synthetic: SYNTHETIC 행 포함(파이프라인 시험용). 이 경우 결과 파일 맨 위에 'SYNTHETIC — 실측 아님'이 찍힌다."""
import argparse, json, sys
from pathlib import Path
import pandas as pd
ROOT = Path(__file__).resolve().parents[1]; sys.path.insert(0, str(ROOT / "src"))
from whatif.concept import donors as CD  # noqa: E402
from whatif.concept.raking import kish_n  # noqa: E402

ap = argparse.ArgumentParser(); ap.add_argument("--fid", required=True); ap.add_argument("--program", required=True)
ap.add_argument("--start"); ap.add_argument("--end"); ap.add_argument("--allow-synthetic", action="store_true")
a = ap.parse_args()
months = sorted({d.month for d in pd.date_range(a.start, a.end)}) if a.start and a.end else None
c = CD.load(a.fid, a.program, months, allow_synthetic=a.allow_synthetic)
if not c:
    sys.exit("실측 응답 없음(파일 없음·SYNTHETIC 만 있음·유효 30명 미만) — surveys/concept_test_schema.md 참고")
tag = "SYNTHETIC — 실측 아님(파이프라인 시험)" if c["synthetic"] else "실측(컨셉 테스트)"
d = c["df"]
summ = {"label": tag, "plan_id": c["plan_id"], "n": len(d), "eff_n": round(kish_n(d.w), 1), "lg_weighted": c["targets_used"],
        "weight_max": round(float(d.w.max()), 2), "margin_fit_pp": c.get("fit"), "issues": c["issues"], "segments": c["segments"]}
base = CD.concept_dir() / c["plan_id"]
Path(f"{base}_summary.json").write_text(json.dumps(summ, ensure_ascii=False, indent=1), encoding="utf-8")
L = [f"# 컨셉 테스트 집계 — {c['plan_id']}", f"**출처: {tag}** · 응답 {len(d)}명 · 유효 표본 {summ['eff_n']} · LG U+ 사후 가중 {'적용' if c['targets_used'] else '미적용'}", "",
     f"가중 후 남은 구성 차이(최대 %p): {c.get('fit')} — 가중치 상한(평균의 5배) 때문에 패널이 실제 방문자와 크게 다르면 다 맞추지 못합니다(이 경우 할당 표본을 조정하세요).", "",
     "| 세그먼트 | n(유효) | 관심도 평균 [95%] | 의향 상위2 % [95%] | 걸림돌 1·2위(선택률) | 끌리는 점 1·2위 |", "|---|---|---|---|---|---|"]
for k, s in c["segments"].items():
    if "note" in s:
        L.append(f"| {k} | {s['n']}({s['eff_n']}) | {s['note']} | | | |"); continue
    b = sorted(s["barriers_selected_pct"].items(), key=lambda t: -t[1])[:2]; ap_ = sorted(s["appeals_selected_pct"].items(), key=lambda t: -t[1])[:2]
    L.append(f"| {k} | {s['n']}({s['eff_n']}) | {s['interest_mean']} {s['interest_mean_ci95']} | {s['intent_top2_pct']} {s['intent_top2_ci95']} | "
             + ", ".join(f"{x} {y}%" for x, y in b) + " | " + ", ".join(f"{x} {y}%" for x, y in ap_) + " |")
L += ["", "의향 응답은 실제 방문보다 높게 나오는 경향이 있습니다 — 관람객 수는 시뮬레이터 결과를 쓰세요."]
Path(f"{base}_summary.md").write_text("\n".join(L), encoding="utf-8")
print("\n".join(L))
