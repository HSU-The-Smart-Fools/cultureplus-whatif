"""사전 등록 예측: 개막 전에 예측을 고정 저장하고(내용 해시), 개막 후 실제와 비교한다.
파일: predictions/{plan_id}_{YYYYMMDD}.json  (한 번 저장하면 덮어쓰지 않음 — 같은 이름이 있으면 _2, _3 …)
내용: 기획안, 예측(예상 관람객·80% 범위, 세그먼트 구성, 의향(실측 있을 때만), 주요 걸림돌), 각 숫자의 출처 라벨, 모델 버전, 만든 시각, sha256.
평가: 실제 관람객 수(총·일평균) → 오차율·80% 범위 포함 여부 / 현장 설문(같은 schema CSV) → 세그먼트 구성 JS 거리·의향 차이·걸림돌 상위 3 겹침."""
from __future__ import annotations

import datetime
import hashlib
import json
from pathlib import Path

import numpy as np


def _canon(d: dict) -> str:
    return json.dumps(d, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def build(plan: dict, plan_id: str, result: dict, concept: dict | None = None, model_version: str = "") -> dict:
    """service.run 결과(result)에서 예측 항목만 뽑는다. 숫자마다 출처 라벨."""
    r = result.get("result", result)
    sm = (r.get("simulation") or {}).get("summary") or {}
    unc = (r.get("simulation") or {}).get("uncertainty") or {}
    iv = (r.get("interview") or {}).get("summary") or {}
    seg = r.get("segments") or {}
    pred = {
        "visitors_total": {"value": sm.get("with_program_visitors"), "interval80": unc.get("with_program_80"), "label": "데이터 모델(시뮬레이터)"},
        "segments_top": {"value": [{"segment": s.get("segment"), "share_pct": s.get("expected_visitor_share_pct")} for s in (seg.get("top") or [])[:6]],
                         "label": "LG U+ 구성 × 시뮬레이터"},
        "barriers_top3": {"value": list((iv.get("barrier_pct") or {}).items())[:3],
                          "label": "실측(컨셉 테스트)" if concept else "설문 기준(국민조사 표 49, 전국값)"},
        "intent": ({"value": concept["segments"]["전체"]["intent_top2_pct"], "ci95": concept["segments"]["전체"]["intent_top2_ci95"], "label": "실측(컨셉 테스트)"}
                   if concept else {"value": None, "label": "실측 없음 — 의향 예측 미등록"}),
    }
    body = {"plan_id": plan_id, "plan": plan, "prediction": pred, "model_version": model_version,
            "created_at": datetime.datetime.now().isoformat(timespec="seconds")}
    body["sha256"] = hashlib.sha256(_canon(body).encode()).hexdigest()
    return body


def save(body: dict, folder: Path) -> Path:
    folder.mkdir(parents=True, exist_ok=True)
    day = body["created_at"][:10].replace("-", "")
    p = folder / f"{body['plan_id']}_{day}.json"
    k = 2
    while p.exists():
        p = folder / f"{body['plan_id']}_{day}_{k}.json"; k += 1
    p.write_text(json.dumps(body, ensure_ascii=False, indent=1), encoding="utf-8")
    return p


def verify(body: dict) -> bool:
    b = dict(body); h = b.pop("sha256", None)
    return h == hashlib.sha256(_canon(b).encode()).hexdigest()


def evaluate(body: dict, actual_total: float | None = None, onsite: dict | None = None) -> dict:
    """onsite: concept.aggregate.summarize 결과(현장 설문을 같은 스키마로 집계한 것) — 선택."""
    out = {"hash_ok": verify(body), "plan_id": body["plan_id"], "predicted_at": body["created_at"]}
    p = body["prediction"]
    v = p["visitors_total"]["value"]
    if actual_total and v:
        out["visitors_abs_pct_error"] = round(100 * abs(v - actual_total) / actual_total, 1)
        iv = p["visitors_total"].get("interval80")
        if isinstance(iv, (list, tuple)) and len(iv) == 2:
            out["visitors_in_interval80"] = bool(iv[0] <= actual_total <= iv[1])
    if onsite:
        if p["intent"]["value"] is not None:
            out["intent_top2_diff_pp"] = round(onsite["intent_top2_pct"] - p["intent"]["value"], 1)
        pt = [k for k, _ in p["barriers_top3"]["value"]]
        at = [k for k, _ in sorted(onsite["barrier_dist_pct"].items(), key=lambda t: -t[1])[:3]]
        out["barrier_top3_overlap"] = f"{len(set(pt) & set(at))}/3"
    return out


def js_distance(p: dict, q: dict) -> float:
    k = sorted(set(p) | set(q)); a = np.array([p.get(x, 0) for x in k], float); b = np.array([q.get(x, 0) for x in k], float)
    a, b = a / a.sum(), b / b.sum(); m = (a + b) / 2
    kl = lambda x, y: float(np.sum(np.where(x > 0, x * np.log2(np.where(x > 0, x, 1) / np.where(y > 0, y, 1)), 0)))  # noqa: E731
    return float(np.sqrt((kl(a, m) + kl(b, m)) / 2))
