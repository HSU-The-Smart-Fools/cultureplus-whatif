"""사전 등록: 개막 전에 예측을 고정 저장(해시 포함, 덮어쓰기 없음).
    python scripts/prereg_save.py --request request.json [--interview]
request.json: API 요청과 같은 형식(facility, period, closed, goal, program_name, fee …).  결과 → predictions/{plan_id}_{YYYYMMDD}.json"""
import argparse, json, sys
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]; sys.path.insert(0, str(ROOT / "src"))
import whatif  # noqa: E402
from whatif import config as C  # noqa: E402
from whatif.concept import prereg, donors as CD  # noqa: E402
from whatif.concept.schema import plan_key  # noqa: E402

ap = argparse.ArgumentParser(); ap.add_argument("--request", required=True); ap.add_argument("--interview", action="store_true")
a = ap.parse_args()
req = json.loads(Path(a.request).read_text(encoding="utf-8")); req["interview"] = bool(a.interview)
r = whatif.run(req)
res = r.get("result") or {}
plan = res.get("plan") or {}
fid = str(((res.get("simulation") or {}).get("facility") or {}).get("culture_plus_id") or plan.get("facility"))
import pandas as pd
months = sorted({d.month for d in pd.date_range(plan["start_date"], plan["end_date"])}) if plan.get("start_date") else None
concept = CD.load(fid, plan.get("program_name"), months)
body = prereg.build(plan, plan_key(fid, plan.get("program_name")), r, concept, model_version=str(r.get("model_version")))
p = prereg.save(body, ROOT / "predictions")
print("saved", p, "sha256", body["sha256"][:16])
