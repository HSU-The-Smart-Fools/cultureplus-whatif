"""RAG retrieval layer (free, local): similar past programs + concurrent events around a plan.

Corpus
  - Seoul culture-event portal (assets/data/seoul_culture_events.csv = 서울시 문화행사 정보, 2021-11 ~ 2026-12, ~19.7k events)
  - official programs (data/programs.parquet) + their observed 28-day opening effect (results/opening_test.csv)
Retriever: TF-IDF on character 2-4 grams (works for Korean without a morphological analyser, no paid API,
no model download). Retrieval only supplies EVIDENCE TEXT; it never changes the simulator numbers.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path
from whatif import config as C  # noqa: E402  (all paths live in whatif/config.py)

HERE = Path(__file__).resolve().parent
# bundled libraries are put on sys.path by whatif.config.setup()
import numpy as np  # noqa: E402
import pandas as pd  # noqa: E402
from sklearn.feature_extraction.text import TfidfVectorizer  # noqa: E402
from sklearn.preprocessing import normalize  # noqa: E402

ROOT = HERE.parent
FAC_PLACE = {
    "SeMA_서소문본관": (r"서소문", "중구"), "SeMA_북서울미술관": (r"북서울미술관|북서울 미술관", "노원구"),
    "SeMA_남서울미술관": (r"남서울", "관악구"), "SeMA_미술아카이브": (r"미술아카이브", "종로구"),
    "SeMA_백남준기념관": (r"백남준", "종로구"), "SeMA_사진미술관": (r"사진미술관", "도봉구"),
    "NMK_국립중앙박물관": (r"국립중앙박물관", "용산구"),
}
CAT_TO_TYPE = {"전시/미술": "EXHIBITION", "교육/체험": "EDUCATION"}


def _clean(s) -> str:
    return re.sub(r"\s+", " ", str(s) if isinstance(s, str) else "").strip()


class Retriever:
    def __init__(self):
        e = pd.read_csv(C.CULTURE_EVENTS, encoding="cp949", encoding_errors="replace")
        e = e.rename(columns={"공연/행사명": "title", "분류": "category", "장소": "place", "자치구": "gu",
                              "이용대상": "audience", "유무료": "fee", "프로그램소개": "intro"})
        e["start"] = pd.to_datetime(e["시작일"].str[:10], errors="coerce")
        e["end"] = pd.to_datetime(e["종료일"].str[:10], errors="coerce")
        e = e.dropna(subset=["start", "end"]).drop_duplicates(["title", "start", "place"]).reset_index(drop=True)
        e["facility"] = None
        for fac, (pat, _) in FAC_PLACE.items():
            hit = e.place.fillna("").str.contains(pat) & ~e.place.fillna("").str.contains("꿈의숲")
            e.loc[hit & e.facility.isna(), "facility"] = fac
        e["doc"] = (e.category.map(_clean) + " | " + e.title.map(_clean) + " | " + e.audience.map(_clean) + " | "
                    + e.intro.map(_clean).str[:300])
        self.ev = e
        self.vec = TfidfVectorizer(analyzer="char_wb", ngram_range=(2, 4), min_df=2, sublinear_tf=True, max_features=200_000)
        self.X = normalize(self.vec.fit_transform(e.doc))
        # official programs with observed opening effects (numbers that actually come from official attendance)
        p = pd.read_parquet(C.DATA / "programs.parquet")
        ot = pd.read_csv(C.EVIDENCE / "opening_test.csv")[["program", "facility", "actual_pct"]]
        self.prog = p.merge(ot.drop_duplicates(["program", "facility"]), left_on=["title", "facility"],
                            right_on=["program", "facility"], how="left")
        self.prog["start"], self.prog["end"] = pd.to_datetime(self.prog.start), pd.to_datetime(self.prog.end)
        self.Xp = normalize(self.vec.transform(self.prog.title.map(_clean)))

    # ------------------------------------------------------------------ queries
    def similar_events(self, text: str, k: int = 5, category: str | None = None, exclude_idx=None) -> list[dict]:
        q = normalize(self.vec.transform([text]))
        s = (self.X @ q.T).toarray().ravel()
        if category:
            s = np.where(self.ev.category == category, s, -1)
        if exclude_idx is not None:
            s[exclude_idx] = -1
        top = np.argsort(-s)[:k]
        return [dict(score=round(float(s[i]), 3), title=self.ev.title[i], category=self.ev.category[i],
                     place=self.ev.place[i], gu=self.ev.gu[i], period=f"{self.ev.start[i].date()} ~ {self.ev.end[i].date()}",
                     fee=self.ev.fee[i], audience=self.ev.audience[i], url=self.ev["문화포털상세URL"][i])
                for i in top if s[i] > 0]

    def similar_official_programs(self, text: str, k: int = 3) -> list[dict]:
        """Past programs with OFFICIAL attendance evidence (observed 28-day opening change)."""
        q = normalize(self.vec.transform([text]))
        s = (self.Xp @ q.T).toarray().ravel()
        top = np.argsort(-s)[:k]
        return [dict(score=round(float(s[i]), 3), title=self.prog.title[i], facility=self.prog.facility[i],
                     period=f"{self.prog.start[i].date()} ~ {self.prog.end[i].date()}",
                     observed_opening_change_pct=None if pd.isna(self.prog.actual_pct[i]) else round(float(self.prog.actual_pct[i]), 1))
                for i in top if s[i] >= 0.08]   # weak matches are not shown as evidence

    def facility_events(self, fac: str, start, end, ref_year_shift: int | None = None) -> pd.DataFrame:
        """Events at the same facility overlapping the period. For future dates the portal may be incomplete,
        so the same window of the last listed year is also returned (ref_year_shift)."""
        start, end = pd.Timestamp(start), pd.Timestamp(end)
        g = self.ev[self.ev.facility == fac]
        cur = g[(g.start <= end) & (g.end >= start)].assign(basis="등록된 일정")
        if ref_year_shift:
            s2, e2 = start - pd.DateOffset(years=ref_year_shift), end - pd.DateOffset(years=ref_year_shift)
            prev = g[(g.start <= e2) & (g.end >= s2)].assign(basis=f"{ref_year_shift}년 전 같은 기간")
            cur = pd.concat([cur, prev])
        return cur[["basis", "category", "title", "start", "end", "fee", "audience"]]

    def district_events(self, fac: str, start, end) -> dict:
        gu = FAC_PLACE[fac][1]
        start, end = pd.Timestamp(start), pd.Timestamp(end)
        g = self.ev[(self.ev.gu == gu) & (self.ev.start <= end) & (self.ev.end >= start)]
        return {"district": gu, "n_events": int(len(g)), "by_category": g.category.value_counts().head(6).to_dict()}


# ------------------------------------------------------------------ evaluation
if __name__ == "__main__":
    import json

    R = Retriever()
    rng = np.random.default_rng(3)
    ev = R.ev
    # Held-out query = title + intro of an event; relevant = same category (exclude near-duplicate titles)
    idx = rng.choice(len(ev), 600, replace=False)
    hits, base = [], []
    prior = ev.category.value_counts(normalize=True)
    for i in idx:
        stem = re.sub(r"\W|\d", "", ev.title[i])[:8]
        dup = np.where(ev.title.str.replace(r"\W|\d", "", regex=True).str[:8] == stem)[0]
        res = R.similar_events(_clean(ev.title[i]) + " " + _clean(ev.intro[i])[:300], k=5, exclude_idx=dup)
        hits.append(np.mean([r["category"] == ev.category[i] for r in res]) if res else 0)
        base.append(prior[ev.category[i]])
    out = {"category_precision_at_5": round(float(np.mean(hits)), 3),
           "random_baseline_same_category": round(float(np.mean(base)), 3),
           "n_queries": len(idx), "n_docs": len(ev),
           "events_matched_to_facilities": ev.facility.value_counts().to_dict()}
    print(json.dumps(out, ensure_ascii=False, indent=2))
    print(json.dumps(R.similar_official_programs("한국 근현대 사진 기획전"), ensure_ascii=False, indent=1))
    print(json.dumps(R.similar_events("20대 대상 미디어아트 전시 체험", k=3, category="전시/미술"), ensure_ascii=False, indent=1))
    (C.REPORTS / "retrieval_eval.json").write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
