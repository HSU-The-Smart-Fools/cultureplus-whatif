# 프론트 ↔ 백엔드 통합 테스트 가이드 (2026-10-28)

기준: 계약 v1.3.1 (`openapi_v1.3.json`, `examples/` 27개, `FRONTEND_INTEGRATION.md`), 백엔드 main `1c842f0` (Fixture MOCK)

## 0. 현재 상태 한 줄 요약

- **백엔드 API 연동 코드는 작성 완료**(P01~P08, `src/api.js` 한 파일). `.env`의 `VITE_USE_MOCK=false`로 바꾸면 실제 백엔드로 요청합니다.
- 기본값은 `VITE_USE_MOCK=true` → 프론트 자체 mock(`src/mock/`, 계약 examples 원본 그대로)이 대답합니다.
- **실제 백엔드 서버와는 아직 붙여 보지 않았습니다.** examples로 대답하는 가짜 HTTP 서버로 fetch 경로(CORS 포함)까지만 확인했습니다.

## 1. 실행 방법

준비: Node.js 20 이상 (`node -v`)

```bash
cd frontend
npm install
cp .env.example .env      # 아래 2장대로 수정
npm run dev
```

브라우저에서 **http://localhost:5173** (주소를 `127.0.0.1:5173`으로 열면 CORS 허용 목록도 그 주소여야 함)

## 2. 환경변수 (`frontend/.env`)

| 변수 | 값 | 설명 |
|---|---|---|
| `VITE_USE_MOCK` | `false` | 통합 테스트에서는 반드시 `false` (true면 백엔드에 요청하지 않음) |
| `VITE_API_BASE` | 예: `http://localhost:8080` | **방법 A(직접 호출)**. 백엔드 Base URL, 끝에 `/` 없이. `/api/v1`은 붙이지 않음 |
| `VITE_DEV_PROXY_TARGET` | 예: `http://localhost:8080` | **방법 B(개발 프록시)**. `VITE_API_BASE`를 비우고 이것만 쓰면 Vite가 `/api`를 백엔드로 전달 → CORS 설정 불필요 |
| `VITE_USE_PLAN_STRUCTURE` | `true` (기본) | P04 설명 속성 추천 사용. 문제가 생기면 `false` → P04 없이 직접 실행 경로(계약 1.1) |

`.env`를 바꾸면 `npm run dev`를 껐다 다시 켜야 적용됩니다.

### 추천 설정 (방법 B — CORS 걱정 없음)
```
VITE_USE_MOCK=false
VITE_API_BASE=
VITE_DEV_PROXY_TARGET=http://localhost:8080
VITE_USE_PLAN_STRUCTURE=true
```

### 방법 A를 쓸 때 백엔드 쪽 필요 설정
백엔드 `deploy/backend2/.env`:
```
WHATIF_CORS_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173
```
→ `docker compose up -d`로 앱 재생성. origin은 scheme·host·port까지 정확히 같아야 함.

## 3. 테스트 시나리오

입력 화면에 **examples/06 조건이 미리 채워져** 있습니다 (가상 데모 문화전시관 · 전시 · 2026-11-16~29 · 토·일 · 14:00~20:00 · 성인 5,000원 · 실내 · 20·30대).

| # | 할 일 | 기대 결과 | 관련 API |
|---|---|---|---|
| 1 | 첫 화면 → "프로젝트 검증 시작하기" | 시설 카드에 "예측 지원" 표시, 상단 노란 MOCK 배너 | P01·P02·P03 |
| 2 | "검증 시작하기" | 확인 창: "추천 속성 없음", 참고 `MOCK_ONLY`, 실행 버튼 활성 | P04·P05 |
| 3 | "이 조건으로 검증 시작" | 진행률·3단계(DISPATCH→PREDICT→SAVE_RESULT) 갱신, 약 2초 간격 조회 | P06·P07 |
| 4 | "검증 결과 보기" | **17,200 → 19,900명, +2,700명, +15.7%**, 예측 범위 "미검증" | P08 |
| 5 | 결과 화면에서 새로고침 | 같은 결과가 다시 보임 (새 실행 없음) | P08 |
| 6 | 입력 수정 → 달력에서 특정 휴무일 지정(examples/27) 후 검증 | 확인 창에서 `UNSUPPORTED_MOCK_SCENARIO`로 실행 불가 | P05 |
| 7 | 운영 시간 등 고정 조건 변경 | 위와 같이 실행 불가 | P05 |
| 8 | 프로그램명·설명·요금·타깃만 변경 | 실행 가능, 같은 가상 수치 (STORED 필드) | P05~P08 |

개발자도구 Network 탭에서 `/api/v1/...` 요청과 응답 헤더 `X-Request-Id`를 확인할 수 있습니다.

## 4. 문제가 생기면 (화면 오류 코드)

| 화면 코드 | 원인 | 조치 |
|---|---|---|
| `CONFIG_MISSING` | `.env`에 주소 없음 | 2장 설정 |
| `NETWORK_ERROR` | 백엔드 꺼짐 / 주소·포트 다름 | 백엔드 기동·포트 확인 |
| `CORS_BLOCKED` | 백엔드는 응답하지만 CORS 허용 목록에 프론트 주소 없음 | 방법 B로 바꾸거나 `WHATIF_CORS_ALLOWED_ORIGINS` 수정 |
| `HTTP_xxx` / `INVALID_RESPONSE` | JSON이 아닌 응답(프록시·게이트웨이) | 경로·Base URL 확인 |
| 그 외 서버 코드 (`VALIDATION_ERROR` 등) | 백엔드가 준 `error.code` 그대로 표시 | 오류 카드의 **요청 ID**로 백엔드 로그 검색 |

처음부터 다시 하려면 "입력 수정하기" 또는 Console에서 `localStorage.clear()`.

## 5. 구현 범위

| API | 상태 |
|---|---|
| P01 옵션 / P02 시설 목록 / P03 시설 상세 | 연동 코드 완료 |
| P04 설명 구조화 | 연동 코드 완료 (Fixture는 후보 빈 배열 → "추천 속성 없음") |
| P05 사전 검증 | 완료 (`valid=true`일 때만 실행) |
| P06 접수 | 완료 (Idempotency-Key, 보내기 전 저장, 같은 key 재전송) |
| P07 상태 조회 | 완료 (`poll_after_ms` 간격, 종료 시 중단, 화면 이탈 시 정리) |
| P08 결과 | 완료 (409/422/500/404 처리) |
| 내부 API I01~I05, H01 | 프론트에서 호출하지 않음 (계약대로) |

## 6. 미완성 · 확인 필요

- **실제 백엔드 연결 미검증** — 내일 테스트가 첫 실서버 연결입니다.
- **청소년 요금**: 계약에 필드가 없어 `description` 끝에 "청소년 요금: N원"으로 붙여 보냄(예측 미반영). 계속 쓸지 팀 결정 필요.
- **P07 QUEUED·단계 정보 없는 RUNNING의 `steps` 모양**은 계약 미확정(B2 구현 기준) → 실서버 응답 확인 필요. 화면 분기는 `status`로만 해서 모양이 달라도 깨지지는 않음.
- **PDF 보고서 다운로드** 버튼은 안내 문구만 (계약에 없는 기능).
- MOCK 결과에는 과거 사례·연령·체류 자료가 없어 해당 칸은 "표시할 자료 없음"으로 나옵니다(정상).
- 로그인·실행 이력 목록·실행 취소는 계약에 없어 구현하지 않음.
