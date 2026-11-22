"""변형안(what-if) 테스트: 실측 기준값(있으면) + LLM 제한 폭 보정, 조정 전후를 함께.
    python scripts/concept_whatif.py --plan plan.json --variants variants.json [--allow-synthetic]
plan.json    : API 요청과 같은 기획안 dict + "fid"(시설 ID)
variants.json: [{"name": "무료", "change": "요금을 성인 15,000원 → 무료로"}, {"name": "평일 저녁", "change": "평일 20시까지 야간 개장"}]
실측(컨셉 테스트)이 없으면 걸림돌은 설문 기준(표 49), 의향 수치는 표시하지 않는다. LLM 은 WHATIF_LLM_PROVIDER 설정을 따른다(mock 이면 조정 0).
변형안을 응답자에게 직접 보여 준 실측(variant 열)이 있으면 그 값을 '실측(변형안)'으로 함께 낸다(가장 우선)."""
import argparse, json, sys
from pathlib import Path
import pandas as pd
ROOT = Path(__file__).resolve().parents[1]; sys.path.insert(0, str(ROOT / "src"))
from whatif.interview import persona_interview as PI  # noqa: E402
from whatif.concept import donors as CD, aggregate as CA, variants as CV  # noqa: E402
from whatif.concept.schema import validate  # noqa: E402

ap = argparse.ArgumentParser(); ap.add_argument("--plan", required=True); ap.add_argument("--variants", required=True)
ap.add_argument("--allow-synthetic", action="store_true"); ap.add_argument("--cap", type=float, default=5.0)
a = ap.parse_args()
plan = json.loads(Path(a.plan).read_text(encoding="utf-8")); var = json.loads(Path(a.variants).read_text(encoding="utf-8"))
months = sorted({d.month for d in pd.date_range(plan["start_date"], plan["end_date"])})
c = CD.load(plan["fid"], plan.get("program_name"), months, allow_synthetic=a.allow_synthetic)
if c:
    s = c["segments"]["전체"]
    base = {"source": "measured", "intent_top2_pct": s["intent_top2_pct"], "barrier_pct": s["barrier_dist_pct"]}
else:
    pb = PI.PanelBuilder(); ps = pb.facility_panel(plan["fid"], months, n=12, seed=0)
    base = {"source": "survey", "intent_top2_pct": None, "barrier_pct": PI.survey_barrier_prior(ps)}
plan_txt = (f"{plan.get('program_name')} / 기간 {plan['start_date']}~{plan['end_date']} / 요금 {plan.get('fee_type', '-')} / " + str(plan.get("description") or ""))
llm = PI.LLM()
res = {"label": ("SYNTHETIC — 실측 아님" if c and c["synthetic"] else "실측 기준" if c else "실측 없음(걸림돌 설문 기준, 의향 미표시)"), "base": base, "variants": []}
raw = None
if c:
    f = CD.concept_dir() / f"{c['plan_id']}.csv"
    raw, _ = validate(pd.read_csv(f, dtype=str))
for v in var:
    r = CV.whatif(llm, plan_txt, v, base, a.cap, a.cap)
    if raw is not None and (raw.variant == v["name"]).sum() >= 30:          # 변형안을 직접 보여 준 실측
        sub = raw[raw.variant == v["name"]].assign(w=1.0)
        m = CA.summarize(sub, B=100)
        r["measured_variant"] = {"label": CV.LABEL["measured_variant"], "n": m["n"], "intent_top2_pct": m["intent_top2_pct"], "barrier_pct": m["barrier_dist_pct"]}
    res["variants"].append(r)
out = ROOT / "output" / f"whatif_{CD.plan_key(plan['fid'], plan.get('program_name'))}.json"
out.parent.mkdir(exist_ok=True); out.write_text(json.dumps(res, ensure_ascii=False, indent=1), encoding="utf-8")
print(json.dumps(res, ensure_ascii=False, indent=1)[:3000])
