"""채택 모델(TabPFN v2 미세조정) 작업자 — AI 서버와 다른 가상환경에서 실행한다.

왜 따로 도나: tabpfn 이 scikit-learn>=1.4 를 요구하는데, 기존 v3.2 모델(assets/models/models.pkl)은 1.2.2 로만 열린다.
AI 서버가 이 스크립트를 WHATIF_ADOPTED_PYTHON(가상환경 python 경로)으로 띄우고 표준입출력 JSON 한 줄씩 주고받는다.

  요청  {"op": "ping"} | {"op": "predict", "X": [[22개 숫자], ...], "quantiles": [0.01, ..., 0.99]}
  응답  {"ok": true, ...} | {"ok": false, "error": "..."}

외부 통신 없음: 가중치·문맥은 assets/data 의 로컬 파일만 읽고, 원격 측정은 끈다.
"""
import json
import os
import sys
import warnings
from pathlib import Path

os.environ.setdefault("TABPFN_DISABLE_TELEMETRY", "1")
os.environ.setdefault("HF_HUB_OFFLINE", "1")
warnings.filterwarnings("ignore")
BASE = Path(__file__).resolve().parents[1]
DATA, EVID = BASE / "assets" / "data", BASE / "assets" / "evidence"


def _load():
    import numpy as np
    import pandas as pd
    from tabpfn import TabPFNRegressor
    meta = json.loads((EVID / "adopted_meta.json").read_text(encoding="utf-8"))
    ctx = pd.read_parquet(DATA / "lgu_adopted_context.parquet")
    X, y = ctx[meta["columns"]].to_numpy(float), ctx["_y"].to_numpy(float)
    mdl = TabPFNRegressor(model_path=str(DATA / "lgu_adopted_tabpfn_v2_ft.ckpt"), device=os.getenv("WHATIF_ADOPTED_DEVICE", "cpu"),
                          ignore_pretraining_limits=True, categorical_features_indices=meta["categorical_indices"], random_state=0,
                          fit_mode="fit_with_cache", n_estimators=8)
    mdl.fit(X, y)
    return mdl, np, len(meta["columns"])


def main() -> int:
    out = sys.stdout
    sys.stdout = sys.stderr            # 라이브러리 출력이 응답 통로를 더럽히지 않게
    try:
        mdl, np, ncol = _load()
        out.write(json.dumps({"ok": True, "ready": True}) + "\n"); out.flush()
    except Exception as ex:  # noqa: BLE001
        out.write(json.dumps({"ok": False, "error": f"{type(ex).__name__}: {str(ex)[:300]}"}) + "\n"); out.flush()
        return 1
    for line in sys.stdin:
        try:
            req = json.loads(line)
            if req.get("op") == "ping":
                resp = {"ok": True}
            elif req.get("op") == "predict":
                X = np.asarray(req["X"], float)
                if X.ndim != 2 or X.shape[1] != ncol or len(X) > 500:
                    raise ValueError("입력 행렬 모양이 맞지 않습니다")
                qs = [float(q) for q in req["quantiles"]]
                q = mdl.predict(X, output_type="quantiles", quantiles=qs)
                resp = {"ok": True, "q": np.column_stack([np.asarray(v) for v in q]).round(6).tolist()}
            else:
                raise ValueError("알 수 없는 op")
        except Exception as ex:  # noqa: BLE001
            resp = {"ok": False, "error": f"{type(ex).__name__}: {str(ex)[:300]}"}
        out.write(json.dumps(resp) + "\n"); out.flush()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
