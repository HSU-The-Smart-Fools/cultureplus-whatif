# 채택 기능 보존 폴더 (서비스와 연결하지 않음)

> **2026-11-27 확정(감사 기준)** — 진입점 `adopted/final.py` `build(...)` 한 번으로 아래 확정 기능·비슷한 과거 사례·결정 포인트를 만든다. 화면·서비스 연결은 아직 하지 않음.
>
> | 구분 | 기능 | 의미(이렇게만 말한다) | 근거 |
> |---|---|---|---|
> | 조건부 활용 | 예상 시설 방문량 | **시설 전체** 방문량 — 프로그램 참여 인원 아님 | 국중박 6건 21.4% vs 23.4%, 예술의전당 같은 사례 47건 20.4% vs 30.5% |
> | | 운영 시작 시기 비교 (모델×LG) | **시설의 시기별 방문 환경** — 프로그램을 옮기면 성공한다는 근거 아님. 후보 시기마다 '그때 지난해 열렸던 프로그램'을 함께 붙임 | 순위 0.756 vs 0.513 / 0.485 vs 0.037 |
> | | 붐비는 날 (모델×LG) | 방문량 많을 날 — 실시간 밀집·안전 예측 아님 | 51% vs 39%(6건) / 48% vs 35%(28건), 모델만 46.7%·42.1% |
> | | 운영 기간 비교 (±2주) | **시설 방문량 합계 참고** — 프로그램 연장 효과 아님 | 2.1 vs 4.2%p / 19.5 vs 25.4%p(2025 겹침 3건 제외) |
> | 제한적 | 목표 달성 3단계 | 예술의전당만, '작년 같은 기간 시설 방문량 넘기' 목표에 한정. **국중박 보류** | 예술의전당 높음 24/31·중간 2/8·낮음 1/8 |
> | 신규 | 비슷한 과거 프로그램 사례 (`similar.py`) | 공개 실적의 **실제 기록**(예측 아님) + 비슷한 이유 + '같은 시기' 사례 | 자료 불일치 0건, 재공연 찾기 10/10(무작위 0), 상위 3개 같은 공간 93%(무작위 1%)·같은 계절 71%(24%) |
> | 신규 | 결정 포인트 (`decision_points.py`) | 규모·시기·기간·혼잡 대비·목표·사례 6개, 각 '정할 것 → 결론 → 선택지 → 검토 제안 → 근거·신뢰도·주의' 고정 문장 | 확정 기능 숫자만 사용 |
> | 보류 | 프로그램 참여 인원·관람 비율, 운영 중 갱신 | 추가 검증 필요 | — |
> | 제거 | 요일·주차별·추천 일정·영향 요인·지역 분포·홍보 우선 지역·관람층·시간대 (`extra.py`·`features.py` 에서 출력 삭제) | — | E123~E128 |
>
> 사례 목록 다시 만들기: `python -X utf8 ai/adopted_features/scripts/build_program_catalog.py` · 검색 점검: `tests/eval_similar_cases.py` · 단독 점검: `tests/test_adopted_features.py`(18/18)
> 배포: 기본은 외부 호출 없음(TF-IDF 글자 조각 + 규칙). 새 기획안 장르를 더 정확히 잡으려면 `final.build(..., llm_genre=함수)` 로 LLM 분류를 선택적으로 넣을 수 있음.

실험실 검증(사전 등록 → **2025 자료만 학습** → 다른 해 실제 기록으로 채점, 두 시설 모두 통과해야 채택)을 통과한 기능을
**main 서비스 코드와 섞지 않고** 따로 보관하는 폴더입니다. `ai/prototype`(main 과 같은 서비스 코드)는 이 폴더를 불러오지 않습니다.

대상 시설: 국립중앙박물관(전시) · 예술의전당 공연장(공연)

## 들어 있는 기능
| 구분 | 기능 | 파일 | 검증 (국중박 / 예술의전당) |
|---|---|---|---|
| 시뮬레이터 | ① 예상 관람객 | `adopted/features.py` `expected` | 오차 19% (작년 값 26%) / 19% (58%) |
| | ② 붐비는 날 (모델 × LG 월·요일) + 요일별 몰리는 시간대 | `busy` | 적중 0.44 vs 0.39 / 0.50 vs 0.375 |
| | ③ 기간 ±2주 | `duration` | 5.4%p vs 8.5 / 6.0%p vs 7.5 |
| | ④ 참여 인원 + 80% 범위 (등록된 과거 프로그램만) | `participants` | 범위 77~85% (참고) / 회차당 약 20% |
| | ⑤ 관람 비율 | `participants` | 참고 / 43% vs 54% |
| | ⑥ 목표 달성 3단계 | `goal_level` | 높음 96%·낮음 22% 달성 / 80%·5% |
| | ⑦ 운영 중 갱신 (개막 14일 실측) | `in_season` | 16.8 → 9.7% / 12.6 → 7.8% |
| LG U+ | ⑧ 홍보 우선 지역 | `Region.promotion` | 계속 덜 옴 87% vs 21% / 93% vs 15% |
| | ⑨ 지역별 분포 (연간) | `Region.distribution` | 다른 해 1%p 이내 / 정답 없음(LG 기준 값) |
| **최근 실험(E103·E120)** | 운영 시작 시기 비교 (모델 × LG) | `adopted/extra.py` `start_timing` | 순위 0.70 vs 0.64 (근소) / 0.67 vs 0.21 |
| | 요일별 관람 비중 (모델 × LG + 작년 비중) | `weekday_share` | 0.79%p vs 1.13 / 0.52%p vs 1.00 |
| | 추천 시작 시기 | `recommend_start` | 실제 최상위(작년 1위와 같음) / 상위 8% |
| 가상인터뷰 | v3: LG 패널 + 방문 시간대·체류 + 유사 과거 후기 + 자기소개식 질문 + 대표 응답 고르기 | `adopted/interview_v3.py` | 후기 주제 일치 0.26 → 0.44, 과장 4.4 → 1.6배 |
| 예술의전당 결과 | 서비스 형식의 완료 결과 만들기 | `adopted/sac_service.py` | ① 실측 54건 21.1% |
| 서비스 연결부 | 응답에 `adopted` 블록 붙이기 | `adopted/hook.py` | (연결은 하지 않음) |

제외한 것(검증 실패·정답 없음): 붐비는 주, 시간대별 인원, 관람층 연령 구성 수치, 주요 영향 요인(전시 효과 크기), 목표 달성 확률(%), 비슷한 과거 프로그램으로 인원 예측(E121), 홍보 효과 인원.

## 자료
| 위치 | 내용 | git |
|---|---|---|
| `data/sac_sessions.parquet` | 예술의전당 입장객 현황(공공데이터, 회차·일자·시각) | 포함 |
| `data/adopted_programs.csv` · `adopted_program_preds.csv` · `adopted_geo.json` · `adopted_evidence.json` | 과거 프로그램 장르, 참여 인원 모델 예측, 서울 구 중심점, 검증 수치·목표 오차 분포·동행자 표 | 포함 |
| `data/private_reviews.json` | 비슷한 과거 프로그램 블로그 후기(제3자 글) | **제외** (팀 내부 전달) |
| `ai/prototype/assets/data/lgu_catchment_monthly.parquet` · `lgu_sevn.parquet` · `lgu_facility_xy.json` | LG 파생 집계 | **제외** — `python -X utf8 ai/adopted_features/scripts/build_adopted_lg.py <LG 원본 폴더> <서울시 문화공간 정보.csv>` |

## 실행 (단독)
```
python -X utf8 ai/adopted_features/tests/test_adopted_features.py     # Python 3.11, ai/prototype/requirements.txt
```
코드에서 쓰기: `sys.path` 에 `ai/prototype/src` 와 `ai/adopted_features` 를 넣고 `from whatif import config as C; C.setup()` 후 `from adopted import features, extra`.

## 서비스에 연결했던 버전
AI 응답 연결·결과 화면 재구성·백엔드 허용 목록·시설 두 곳 정리까지 했던 전체 작업은 브랜치 **`backup/Demo_pre_test-adopted-20261127`** 에 그대로 있습니다(커밋 0233a90 · a8b0776 · bd9cc87 · d1614ea, 팀원 시험안 faef436 포함).
검증 근거 전체: 실험실 `ai_experiment_lab/PLAN_C_audience_truth_and_DSS_review.md` §22~35, `PREREG_attr_v7.md`.
