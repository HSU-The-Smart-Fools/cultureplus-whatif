"""과거 프로그램 사례 목록 만들기 (공개 실적 자료만, 외부 호출 없음).

  python -X utf8 ai/adopted_features/scripts/build_program_catalog.py

입력
  - 예술의전당: ai/adopted_features/data/sac_sessions.parquet (예술의전당 입장객 현황, 공공데이터포털 15010271) — 회차·일자별 입장객
  - 국립중앙박물관: ai/prototype/assets/data/programs.parquet 의 특별전(공공데이터 15133003 관람객 수) + facility_daily.parquet(시설 일별 관람객)
  - 장르(있으면): ai/adopted_features/data/adopted_programs.csv (실험실 E92 분류)
출력: ai/adopted_features/data/program_catalog.parquet  — 한 줄 = 한 프로그램(공연은 같은 제목·공간의 연속 기간)
"""
from __future__ import annotations

import sys
from pathlib import Path

import pandas as pd

BASE = Path(__file__).resolve().parents[1]; DATA = BASE / "data"; PROTO = BASE.parent / "prototype" / "assets" / "data"
sys.path.insert(0, str(BASE))
from adopted.similar import classify_genre, norm_title  # noqa: E402

EXH_SPACE = "한가람|디자인|서예|미술관|박물관|갤러리"
COVID = (pd.Timestamp("2020-02-23"), pd.Timestamp("2022-04-30"))


def sac() -> pd.DataFrame:
    s = pd.read_parquet(DATA / "sac_sessions.parquet"); s = s[s.total > 0].copy()
    s["space"] = s.space.astype(str).str.strip(); s["kind"] = s.space.str.contains(EXH_SPACE).map({True: "전시", False: "공연"})
    s["nt"] = s.title.map(norm_title)
    hall = s[(s.kind == "공연") & ~s.space.str.contains("인춘")].groupby("date").total.sum()          # 공연장 전체(같은 기간 시설 방문량 맥락)
    bld = s[s.kind == "전시"].groupby("date").total.sum()
    rows = []
    for (nt, sp), g in s.sort_values("date").groupby(["nt", "space"]):
        d = g.date.drop_duplicates().sort_values(); run = (d.diff().dt.days > 30).cumsum()
        for _, dd in d.groupby(run):
            x = g[g.date.isin(dd)]; a, b = x.date.min(), x.date.max(); kind = x.kind.iloc[0]
            ctx = (hall if kind == "공연" else bld); ctx = ctx[(ctx.index >= a) & (ctx.index <= b)].sum()
            rows.append({"facility_key": "SAC", "title": x.title.iloc[0], "nt": nt, "venue": sp, "kind": kind, "start": a, "end": b,
                         "n_days": int(x.date.nunique()), "n_sessions": int(len(x)) if kind == "공연" else None, "total": int(x.total.sum()),
                         "facility_period_total": int(ctx), "gubun": str(x.gubun.iloc[0]),
                         "source": "예술의전당 입장객 현황(공공데이터포털 15010271)"})
    return pd.DataFrame(rows)


def nmk() -> pd.DataFrame:
    p = pd.read_parquet(PROTO / "programs.parquet"); p = p[p.facility.str.startswith("NMK") & p.reported_total.notna()].copy()
    fd = pd.read_parquet(PROTO / "facility_daily.parquet"); fd = fd[fd.facility == "NMK_국립중앙박물관"]; fd["date"] = pd.to_datetime(fd.date)
    rows = []
    for r in p.itertuples():
        a, b = pd.Timestamp(r.start), pd.Timestamp(r.end); f = fd[(fd.date >= a) & (fd.date <= b)]
        rows.append({"facility_key": "NMK", "title": r.title, "nt": norm_title(r.title), "venue": "국립중앙박물관 특별전시실", "kind": "전시",
                     "start": a, "end": b, "n_days": int((f.visitors > 0).sum()) or int(r.duration_days), "n_sessions": None,
                     "total": int(r.reported_total), "facility_period_total": int(f.visitors.sum()) if len(f) else None, "gubun": "특별전",
                     "source": "국립중앙박물관 특별전 관람객 수(공공데이터 15133003)"})
    return pd.DataFrame(rows)


def main():
    c = pd.concat([sac(), nmk()], ignore_index=True)
    g = pd.read_csv(DATA / "adopted_programs.csv"); g["nt"] = g.title.map(norm_title)
    known = dict(zip(g.nt, g.genre))
    c["genre"] = [known.get(nt) or classify_genre(t, k, v) for nt, t, k, v in zip(c.nt, c.title, c.kind, c.venue)]
    c["genre_source"] = ["실험실 분류(E92)" if nt in known else "제목 규칙" for nt in c.nt]
    c["covid_period"] = (c.end >= COVID[0]) & (c.start <= COVID[1])
    c["per_unit"] = [round(t / s) if s else round(t / max(1, d)) for t, s, d in zip(c.total, c.n_sessions.fillna(0), c.n_days)]
    c["unit"] = ["회차당" if s else "하루 평균" for s in c.n_sessions.fillna(0)]
    # 자료 점검: 프로그램 관람객이 같은 기간 시설 전체보다 많으면 표시
    c["check_total_le_facility"] = c.facility_period_total.isna() | (c.total <= c.facility_period_total * 1.001)
    c = c.sort_values(["facility_key", "start"]).reset_index(drop=True)
    c.to_parquet(DATA / "program_catalog.parquet", index=False)
    print(c.groupby(["facility_key", "kind"]).size().to_string(), "\n점검 실패:", int((~c.check_total_le_facility).sum()))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8"); main()
