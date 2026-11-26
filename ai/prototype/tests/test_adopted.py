"""채택 기능(adopted) 점검 — 기존 응답 보존 + 국립중앙박물관·예술의전당 공통 기능 + 실험실 수치 재현.

  A  기존 보존   지원 시설(서울시립)은 adopted 블록 없음, 기존 응답 키 그대로 / 국중박은 기존 키 + adopted
  B  공통 목록   국중박·예술의전당 모두 ①~⑨ 같은 키 제공(LG 파일이 있을 때)
  C  수치 재현   데모 2건: 실제 개관일 기준 기간 예측이 실험실 값과 같은지(국중박 +19.9%, 예술의전당 ±3%p 안 — 고정 sklearn 버전 차이)
  D  안전        LG 파일이 없거나 오류가 나도 서비스 응답은 정상
python -X utf8 tests/test_adopted.py   (LLM 호출 없음: WHATIF_LLM_PROVIDER=mock)
"""
from __future__ import annotations

import json
import os
import sys
from pathlib import Path

os.environ["WHATIF_LLM_PROVIDER"] = "mock"
BASE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(BASE / "src"))
from whatif import api  # noqa: E402
from whatif import config as C  # noqa: E402

FEATS = ["expected_visitors", "busy_days", "duration_compare", "program_participants", "attendance_ratio", "goal_level", "in_season_update",
         "promotion_districts", "region_distribution"]
LG_OK = all((C.DATA / f).exists() for f in ("lgu_monthly.parquet", "lgu_catchment.parquet", "lgu_dow.parquet", "lgu_sevn.parquet", "lgu_facility_xy.json"))
checks = []


def ok(name, cond, detail=""):
    checks.append({"check": name, "pass": bool(cond), "detail": detail}); print(("PASS " if cond else "FAIL ") + name, detail)


def main():
    base = api.run({"facility": "서울시립미술관 서소문본관", "period": "2026.03.01~2026.04.30", "interview": False})
    ok("A1 서울시립: adopted 없음", base["ok"] and "adopted" not in base["result"])
    ok("A2 서울시립: 상태 COMPLETED 유지", base["result"].get("status") == "COMPLETED")
    nmk = api.run({"facility": "국립중앙박물관", "period": "2024.06.18~2024.10.09", "closed": "2024년 9월 17일",
                   "program_name": "우리가 인디언으로 알던 사람들", "interview": False})
    r = nmk["result"]; a = r.get("adopted", {})
    ok("A3 국중박: 기존 블록 유지", all(k in r for k in ("simulation", "decision_card", "duration_options", "best_windows")))
    sac = api.run({"facility": "예술의전당", "venue": "자유소극장", "period": "2024.04.10~2024.05.12", "program_name": "실종법칙", "interview": False})
    b = sac["result"].get("adopted", {})
    sr = sac["result"]; wk = (sr.get("simulation") or {}).get("weekly") or []
    ok("A4 예술의전당: 완료 결과(국중박과 같은 모양)", sac["ok"] and sr.get("status") == "COMPLETED" and sr["plan"]["facility"] == "SAC_예술의전당"
       and sr["simulation"]["facility"]["id"] == "SAC_예술의전당" and wk and all(w["with_program"] % 10 == 0 for w in wk))
    need = FEATS if LG_OK else FEATS[:1] + FEATS[2:7]
    for nm, blk in (("국중박", a), ("예술의전당", b)):
        miss = [f for f in need if not (blk.get("features") or {}).get(f)]
        ok(f"B {nm}: 공통 기능 모두 제공", not miss, f"누락 {miss}" if miss else f"{len(need)}개")
        ok(f"B {nm}: 오류 없음", not blk.get("errors"), json.dumps(blk.get("errors"), ensure_ascii=False)[:300])
    from whatif.adopted.facmodel import facility
    for key, s, e, lab, tol in (("NMK", "2024-06-18", "2024-10-09", 19.9, 0.15), ("SAC", "2024-04-10", "2024-05-12", -0.8, 3.0)):
        F = facility(key); act = F.actual(s, e); p = F.predict(act.index); err = (p.sum() / act.sum() - 1) * 100
        ok(f"C {key}: 실험실 ① 재현", abs(err - lab) <= tol, f"서비스 {err:.1f}% / 실험실 {lab}%")
    pp = (a.get("features") or {}).get("program_participants") or {}
    ok("C 국중박 ④ 실험실 예측값(85,254명) 사용", pp.get("point") == 85250, str(pp.get("point")))
    ge = api.run({"facility": "국립중앙박물관", "period": "2026.11.01~2026.12.31", "interview": False})
    ok("D 미래 기획(2026): adopted 정상", ge["ok"] and (ge["result"].get("adopted") or {}).get("features", {}).get("expected_visitors"))
    rep = C.REPORTS / "test_adopted.json"; rep.parent.mkdir(parents=True, exist_ok=True)
    rep.write_text(json.dumps({"lg_files": LG_OK, "checks": checks}, ensure_ascii=False, indent=1), encoding="utf-8")
    n = sum(c["pass"] for c in checks); print(f"{n}/{len(checks)} 통과 -> {rep}")
    return 0 if n == len(checks) else 1


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.exit(main())
