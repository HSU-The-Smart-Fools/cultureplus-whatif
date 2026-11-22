"""개막 후 평가: 사전 등록 예측 vs 실제(관람객 수, 현장 설문).
    python scripts/prereg_evaluate.py --pred predictions/{plan_id}_{날짜}.json --actual-total 52340 [--onsite runtime/concept_tests/onsite_{plan_id}.csv]
--onsite: 현장 설문(컨셉 테스트와 같은 스키마, source=ONSITE)을 같은 방식으로 집계해 의향·걸림돌 상위 3 겹침을 비교. 해시가 맞지 않으면(사후 수정) 경고."""
import argparse, json, sys
from pathlib import Path
import pandas as pd
ROOT = Path(__file__).resolve().parents[1]; sys.path.insert(0, str(ROOT / "src"))
from whatif.concept import prereg, aggregate as CA  # noqa: E402
from whatif.concept.schema import validate  # noqa: E402

ap = argparse.ArgumentParser(); ap.add_argument("--pred", required=True); ap.add_argument("--actual-total", type=float); ap.add_argument("--onsite")
a = ap.parse_args()
body = json.loads(Path(a.pred).read_text(encoding="utf-8"))
onsite = None
if a.onsite:
    d, issues = validate(pd.read_csv(a.onsite, dtype=str))
    onsite = CA.summarize(d.assign(w=1.0), B=100) if len(d) else None
ev = prereg.evaluate(body, a.actual_total, onsite)
if not ev["hash_ok"]:
    print("경고: 해시 불일치 — 저장 후 예측이 수정되었을 수 있음")
print(json.dumps(ev, ensure_ascii=False, indent=1))
out = Path(a.pred).with_name(Path(a.pred).stem + "_eval.json"); out.write_text(json.dumps(ev, ensure_ascii=False, indent=1), encoding="utf-8")
