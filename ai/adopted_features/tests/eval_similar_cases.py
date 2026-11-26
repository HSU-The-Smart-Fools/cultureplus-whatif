"""비슷한 과거 사례 — 자료 정확성·검색 관련성 점검 (감사 요구 사항). 외부 호출 없음.

  python -X utf8 ai/adopted_features/tests/eval_similar_cases.py

A 자료 정확성: 목록의 관람객 = 원자료(회차 합계·공개 특별전 관람객)와 같은가, 같은 기간 시설 전체보다 작은가
B 재공연 찾기: 2023~2024 예술의전당 공연 중 같은 작품이 이전에 공연된 것 → 상위 3개에 이전 공연이 있는가 (무작위 3개 기준선)
C 같은 공간·같은 계절·같은 장르 비율: 상위 3개 vs 같은 시설 무작위 3개
D 국중박 특별전: 2023~2024 6건의 상위 3개 목록(사람이 보고 판단)
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

import numpy as np
import pandas as pd

ROOT = Path(__file__).resolve().parents[2]; sys.path.insert(0, str(ROOT / "adopted_features"))
from adopted import similar as S  # noqa: E402

rs = np.random.default_rng(0)


def main():
    c = S.catalog(); out = {}
    # A
    sac = pd.read_parquet(ROOT / "adopted_features/data/sac_sessions.parquet"); sac = sac[sac.total > 0]
    smp = c[c.facility_key == "SAC"].sample(200, random_state=0); bad = 0
    for r in smp.itertuples():
        x = sac[(sac.space.str.strip() == r.venue) & (sac.title.map(S.norm_title) == r.nt) & (sac.date >= r.start) & (sac.date <= r.end)]
        bad += int(abs(x.total.sum() - r.total) > 0)
    p = pd.read_parquet(ROOT / "prototype/assets/data/programs.parquet"); p = p[p.facility.str.startswith("NMK")]
    nm = c[c.facility_key == "NMK"].merge(p[["title", "reported_total"]], on="title", how="left")
    out["A 자료 정확성"] = {"예술의전당 표본 200건 원자료 합계 불일치": bad, "국중박 공개 관람객 불일치": int((nm.total != nm.reported_total).sum()),
                         "시설 전체보다 큰 프로그램": int((~c.check_total_le_facility).sum())}
    # B·C
    q = c[(c.facility_key == "SAC") & (c.kind == "공연") & c.start.dt.year.isin([2023, 2024]) & (c.n_sessions >= 5)]
    hits, base, rows = [], [], {"same_venue": [], "season": [], "genre": [], "r_same_venue": [], "r_season": [], "r_genre": []}
    for r in q.itertuples():
        prior = c[(c.facility_key == "SAC") & (c.kind == "공연") & (c.end < r.start)]
        res = S.find("SAC", "공연", r.title, r.start, r.end, None, r.venue, r.n_sessions, genre=r.genre, k=3)
        if res["status"] != "OK":
            continue
        top = res["cases"]; rnd = prior.sample(min(3, len(prior)), random_state=int(rs.integers(1e9)))
        if (prior.nt == r.nt).any():
            hits.append(any(S.norm_title(t["title"]) == r.nt for t in top)); base.append(bool((rnd.nt == r.nt).any()))
        mg = lambda m: min(abs(m - r.start.month), 12 - abs(m - r.start.month))  # noqa: E731
        rows["same_venue"].append(np.mean([t["venue"] == r.venue for t in top])); rows["r_same_venue"].append(float((rnd.venue == r.venue).mean()))
        rows["season"].append(np.mean([mg(int(t["start_date"][5:7])) <= 1 for t in top])); rows["r_season"].append(float(rnd.start.dt.month.map(mg).le(1).mean()))
        rows["genre"].append(np.mean([t["genre"] == r.genre for t in top])); rows["r_genre"].append(float((rnd.genre == r.genre).mean()))
    out["B 재공연 찾기(상위 3개에 이전 공연)"] = {"대상": len(hits), "검색": round(float(np.mean(hits)), 3), "무작위 3개": round(float(np.mean(base)), 3)}
    out["C 상위 3개 성질(검색 vs 무작위)"] = {k: [round(float(np.mean(rows[k])), 3), round(float(np.mean(rows["r_" + k])), 3)] for k in ("same_venue", "season", "genre")}
    out["C 대상 공연 수"] = len(rows["genre"])
    # D
    d = {}
    for r in c[(c.facility_key == "NMK") & c.start.dt.year.isin([2023, 2024])].itertuples():
        res = S.find("NMK", "전시", r.title, r.start, r.end, k=3)
        d[r.title] = [f"{t['title']} ({t['start_date'][:7]}, {t['total_visitors']:,}명, {'/'.join(t['why_similar'])})" for t in res.get("cases", [])]
    out["D 국중박 상위 3개"] = d
    (ROOT / "adopted_features/tests/eval_similar_cases.json").write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
    print(json.dumps(out, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8"); main()
