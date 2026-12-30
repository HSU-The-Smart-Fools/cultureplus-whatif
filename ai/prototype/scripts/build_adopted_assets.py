"""채택 모델(2026-11-27) 자산 만들기 — 실험실 비공개 자료 → ai/prototype/assets.

사용 (실험실 GPU 가상환경, LG 원본이 있는 PC에서만):
    <실험실>/venv_sft/Scripts/python.exe -X utf8 scripts/build_adopted_assets.py "<ai_experiment_lab 경로>"

만드는 파일
  assets/data/lgu_adopted_tabpfn_v2_ft.ckpt   미세조정 가중치(E180, LG 특성으로 학습 → 비공개, git 제외 lgu_*)
  assets/data/lgu_adopted_context.parquet     학습 문맥 1,852행(22변수 + 로그 관람객) (비공개)
  assets/data/lgu_adopted_profile.parquet     시설×월 LG 프로필 14개·구성비·요일 비중, 같은 유형 시설 평균 (비공개)
  assets/data/adopted_program_catalog.parquet 공개 실적 카탈로그(과거 유사사례, Demo_pre_test 에서 복사)
  assets/evidence/adopted_calibration.json    범위 보정표(E180 B, 4개 해)
  assets/evidence/adopted_meta.json           변수 순서·범주 인코딩·지원 시설·홀·검증 수치
"""
import contextlib, io, json, os, shutil, sys, warnings
from pathlib import Path

import numpy as np
import pandas as pd

warnings.filterwarnings("ignore")
LAB = Path(sys.argv[1]).resolve(); EXP = LAB / "experiments"; ROOT = Path(__file__).resolve().parents[1]
DATA, EVID = ROOT / "assets" / "data", ROOT / "assets" / "evidence"
CATALOG_SRC = Path(sys.argv[2]) if len(sys.argv) > 2 else Path.home() / "Desktop" / "cw_demo_pre_test" / "ai" / "adopted_features" / "data" / "program_catalog.parquet"
sys.path.insert(0, str(EXP)); os.chdir(EXP)
os.environ.setdefault("E173_MODEL", "gemini-3.1-flash-lite"); os.environ.setdefault("E173_BATCH", "50")
src = (EXP / "e177_lgprof_noseat.py").read_text(encoding="utf-8").split("\nres = {}")[0]
g = {"__file__": str(EXP / "e177_lgprof_noseat.py"), "__name__": "e177_head"}
with contextlib.redirect_stdout(io.StringIO()):
    exec(compile(src, str(EXP / "e177_lgprof_noseat.py"), "exec"), g)
m, S, X_prof, y, cidx, SIM = g["m"], g["S"], g["X_prof"], g["y"], g["cidx"], g["SIM"]
import e175_lgfeat as F  # noqa: E402

XH = X_prof(m); cols = list(XH.columns)
ctx = XH.copy(); ctx["_y"] = y
ctx.to_parquet(DATA / "lgu_adopted_context.parquet", index=False)
shutil.copy2(LAB / "private_data" / "adopted_model" / "tabpfn_v2_ft.ckpt", DATA / "lgu_adopted_tabpfn_v2_ft.ckpt")
shutil.copy2(CATALOG_SRC, DATA / "adopted_program_catalog.parquet")
cal = json.loads((LAB / "private_data" / "adopted_model" / "calibration.json").read_text(encoding="utf-8"))
e180 = json.loads((LAB / "results_attr" / "e180.json").read_text(encoding="utf-8"))
EVID.joinpath("adopted_calibration.json").write_text(json.dumps({
    "method": "PIT 재보정(E180 B, 제한 채택): 보정 해 PIT 경험 분포의 10%·90% 분위 수준으로 범위 교체",
    "fit_years": ["2022", "2023", "2024", "2026(KOPIS)"], "pit_quantiles_101": cal["B PIT 분위표(0~1, 101점)"],
    "goal_probability": "보정 없는 모델 분포(E180 규칙: B 의 Brier 가 2026 에서 나빠짐)",
    "test_80_coverage": {"원본": [0.693, 0.823], "B": [0.742, 0.817], "split": "보정 2023+2024 → 시험 2022·2026(KOPIS)"}},
    ensure_ascii=False, indent=1), encoding="utf-8")

# ---- 지원 시설·홀 ----
FAC = {"SAC": {"name": "예술의전당", "gu": "서초구", "lg": ["예술의전당", "예술의전당인춘아트홀", "예술의전당서예박물관", "CJ토월극장"]},
       "SEJONG": {"name": "세종문화회관", "gu": "종로구", "lg": ["세종문화회관"]},
       "NMK": {"name": "국립중앙박물관", "gu": "용산구", "lg": ["국립중앙박물관"]}}
EXH = {"단체전·기획전", "아트페어·미술제", "개인전(매체 미확인)", "개인전(회화)", "개인전(공예·디자인)", "개인전(서예·서각)", "개인전(미디어아트)"}
key = lambda s: str(s).replace(" ", "").replace("예술의전당", "").replace("세종문화회관", "").replace(",오픈스테이지", "")  # noqa: E731
halls = {}
for code, f in FAC.items():
    sub = m[m.LG_시설명.isin(f["lg"])].copy(); sub["k"] = sub.장소.map(key); out = []
    for k, grp in sub.groupby("k"):
        canon = grp.장소.value_counts().index[0]
        label = canon.replace("예술의전당 ", "").replace("세종문화회관 ", "").strip() or canon
        if code == "NMK":
            label = "극장 용" if "극장" in canon else "전시실(특별전·기획전)"
        out.append({"venue": label, "model_place": canon, "lg_facility_id": str(int(grp.LG_시설ID.iloc[0])), "n_train": int(len(grp)),
                    "kind": "전시" if grp.테마.isin(EXH).mean() >= 0.5 else "공연",
                    "spellings": sorted(grp.장소.unique().tolist())})
    halls[code] = {"name": f["name"], "gu": f["gu"], "venues": sorted(out, key=lambda r: -r["n_train"])}

# ---- LG 프로필(모델 입력) ----
prof = S.prof.reset_index().rename(columns={"LG_시설ID": "fid", "시작월": "month"}); prof["fid"] = prof.fid.astype(int).astype(str)
profy = S.profy.reset_index().rename(columns={"LG_시설ID": "fid"}); profy["fid"] = profy.fid.astype(int).astype(str); profy["month"] = 0
P = pd.concat([prof, profy], ignore_index=True); P["kind"] = "model_profile"

# ---- 구성비(타깃 적합도)·요일 비중(운영 일정) ----
fr = pd.read_parquet(LAB / "private_data" / "lg_raw_parquet" / "lg_FRTH.parquet"); fr["fid"] = fr.fid.astype(str)
cls = fr.groupby("fid").FACL_LCLS_NM.first()
sup = sorted({v["lg_facility_id"] for h in halls.values() for v in h["venues"]})
groups = sorted(cls.loc[sup].unique().tolist())
fids = sorted(cls[cls.isin(groups)].index.tolist())
rows = [{"fid": f, "s": pd.Timestamp(2025, mo, 1), "e": pd.Timestamp(2025, mo, 1) + pd.offsets.MonthEnd(0), "gu": "서초구", "month": mo} for f in fids for mo in range(1, 13)]
D = pd.DataFrame(rows); C = F.compute(D[["fid", "s", "e", "gu"]])
COMP = ["LG_기간방문인구", "LG_여성비중"] + [c for c in C.columns if c.startswith("LG_연령_") or c.startswith("LG_가구_")] + ["LG_서울외거주비중", "LG_외국인비중", "LG_주말비중"]
C = pd.concat([D[["fid", "month"]].reset_index(drop=True), C[[c for c in COMP if c in C.columns]].reset_index(drop=True)], axis=1)
C["group"] = C.fid.map(cls)
ref = []
for (grp, mo), d in C.groupby(["group", "month"]):
    w = d.LG_기간방문인구.clip(lower=0); r = {"fid": f"REF:{grp}", "month": mo, "group": grp}
    for c in COMP[1:]:
        if c in d:
            ok = d[c].notna() & (w > 0); r[c] = float((d.loc[ok, c] * w[ok]).sum() / w[ok].sum()) if ok.any() else np.nan
    ref.append(r)
comp = pd.concat([C[C.fid.isin(sup)], pd.DataFrame(ref)], ignore_index=True).drop(columns=["LG_기간방문인구"]); comp["kind"] = "composition"
DOW = {"Mon": 0, "Tue": 1, "Wed": 2, "Thu": 3, "Fri": 4, "Sat": 5, "Sun": 6}
w = fr[fr.fid.isin(sup)].copy(); w["month"] = w.P_YYYYMM.str[4:].astype(int); w["dow"] = w.DYBY_NM.map(DOW)
cal_ = pd.DataFrame({"date": pd.date_range("2025-01-01", "2025-12-31")}); cal_["month"] = cal_.date.dt.month; cal_["dow"] = cal_.date.dt.dayofweek
w = w.merge(cal_.groupby(["month", "dow"]).size().rename("n").reset_index(), on=["month", "dow"]); w["perday"] = w.VIST_POPL_CNT / w.n
wk = w.pivot_table(index=["fid", "month"], columns="dow", values="perday", aggfunc="sum").fillna(0)
wk = wk.div(wk.sum(axis=1), axis=0).reset_index(); wk.columns = ["fid", "month"] + [f"dow_{i}" for i in range(7)]; wk["kind"] = "weekday_share"
# 연령대별 주말 비중·여성 비중(시설×월) — 타깃 카드의 연령대 특징 설명용
fs = pd.read_parquet(LAB / "private_data" / "lg_raw_parquet" / "lg_FST.parquet"); fs["fid"] = fs.fid.astype(str)
fs = fs[fs.fid.isin(sup) & fs.YY10_AGLV_ID.notna()].copy(); fs["month"] = fs.P_YYYYMM.str[4:].astype(int)
g = fs.groupby(["fid", "month", "YY10_AGLV_ID", "BTWK_WKND_DIVS_NM"]).VIST_POPL_CNT.sum().unstack(fill_value=0)
gs = fs[fs.SEX_DIVS_CD.notna()].groupby(["fid", "month", "YY10_AGLV_ID", "SEX_DIVS_CD"]).VIST_POPL_CNT.sum().unstack(fill_value=0)
ap = pd.DataFrame({"weekend_share": g.get("주말", 0) / (g.sum(axis=1)).replace(0, np.nan),
                   "female_share": gs.get("FEMALE", 0) / (gs.sum(axis=1)).replace(0, np.nan)}).reset_index().rename(columns={"YY10_AGLV_ID": "age"})
ap["kind"] = "age_profile"
out = pd.concat([P, comp, wk, ap], ignore_index=True)
out.to_parquet(DATA / "lgu_adopted_profile.parquet", index=False)

meta = {"version": "adopted-2026-11-27", "model": "TabPFN v2 + LG 시설 프로필 − 좌석, 22변수, 미세조정",
        "fine_tune_epochs": e180["미세조정 에폭"], "columns": cols, "categorical_indices": cidx(cols), "cats": S.cats, "lg_profile_columns": SIM.LG_FAC,
        "facilities": halls, "composition_columns": [c for c in COMP[1:] if c in comp.columns], "reference_groups": groups,
        "validation": {"years": {"2022": 1237, "2023": 1170, "2024": 1287, "2026(KOPIS)": 785},
                       "median_ape": [0.318, 0.246, 0.228, 0.195], "wape": [0.44, 0.43, 0.49, 0.31], "coverage80_raw": [0.69, 0.77, 0.80, 0.82],
                       "source": "E178(2025 학습 → 다른 해 실제 기록), E180(보정)"},
        "license": "Built with PriorLabs-TabPFN (TabPFN v2 weights, Prior Labs License v1.1)"}
EVID.joinpath("adopted_meta.json").write_text(json.dumps(meta, ensure_ascii=False, indent=1), encoding="utf-8")
print("완료", {"context": len(ctx), "profile_rows": len(out), "supported_lg_ids": sup, "groups": groups,
              "halls": {k: [(v["venue"], v["n_train"], v["kind"]) for v in h["venues"]] for k, h in halls.items()}})
