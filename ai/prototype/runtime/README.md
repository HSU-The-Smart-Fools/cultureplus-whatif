# runtime/

실행 중에 AI 모듈이 파일을 쓰는 폴더입니다. 서버에서는 이 폴더(또는 환경변수 `WHATIF_RUNTIME_DIR`)에 쓰기 권한이 필요합니다.

| 경로 | 내용 |
|---|---|
| `interview_cache/` | 가상인터뷰 응답 저장소. 같은 입력이면 외부 AI를 다시 부르지 않고 바로 씁니다 (검증 케이스용 응답 포함) |
| `openai_spend.json` | 대체 모델(OpenAI) 사용액 장부. 예산 한도(기본 $6.80, `WHATIF_LLM_BUDGET_USD`)를 넘으면 호출을 막습니다 |
| `logs/errors.log` | 내부 오류 기록 (응답의 `error_id`로 찾기) |
| `reports/` | 테스트 실행 보고서 |
| `post_eval_log.jsonl` | 사후 평가 기록 (사용 시 생성) |
