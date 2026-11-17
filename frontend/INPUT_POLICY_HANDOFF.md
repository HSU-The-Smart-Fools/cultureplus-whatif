# Frontend 입력 호환성 인계

기준 Frontend: `2a6ac52893e8d768e14383dc3d4ad9016774f429`.
함께 필요한 Backend: eb4e3e2 이후 INPUT_POLICY_COMPATIBILITY.md에 정의한 discovery endpoint 및 일별 1,000자 검증 변경.

## 적용 파일

- `src/input-policy.js` (신규): 정책 버전/필드 조합 검증, 순수 입력 검증. 모르는 정책은 차단.
- `src/api.js`: getInputPolicy. 내부 MOCK만 명시적 STANDARD 정책 사용. 네트워크 모드는 서버에서 조회.
- `src/core.js`: 정책 상태, 시간 기본값 null, 일별 생략/기본 모드 명시적 시간 직렬화. 잘못된 입력은 직렬화 차단.
- `src/screens/input.js`: 설명 필수·길이, 시간 노출, 정책 재시도, 확인창 분기. 시간 자동 보정·기본값 제거. 저장 설명을 동일 이름이라는 이유로 지우거나 첫 문단만 복원하지 않음. 초과 붙여넣기는 전체 거절·안내하며 기존 내용 보존.
- `index.html`: 상태/카운터/재시도, 접근 가능한 시작·종료 select.
- `src/mock/mockServer.js`: 실제 기본 Fixture와 동일하게 필수 설명·시간, 고정 14:00~20:00 지원 조건 복원.
- `src/errors.js`: Fixture 지원 시간 안내 복원.
- `tests/input-policy.test.js` 및 `package.json`: `npm test` (Node 내장 test runner; 추가 npm 의존성 없음).

`package-lock.json`, `src/result-normalize.js`, `src/screens/result.js`, AI 모델/Python 원본은 변경하지 않았다. F-01~F-05 표시 수정, 여섯 계약 버전, Before/After, 주차, ai_insights, 미검증 문구를 유지한다.

## 실행 및 정책

```powershell
npm ci
npm test
npm run build
```

네트워크 연결 시:

```powershell
$env:VITE_USE_MOCK='false'
$env:VITE_API_BASE=''
$env:VITE_DEV_PROXY_TARGET='http://127.0.0.1:<backend-port>'
$env:VITE_USE_PLAN_STRUCTURE='true'
npm run dev -- --host localhost --port 5173 --strictPort
```

인증된 시연 게이트웨이는 기존의 안전한 프록시 인증 구성을 재사용한다. 비밀번호를 VITE_* 또는 브라우저 코드에 넣지 않는다.

기본 Fixture·일반 REAL은 설명과 두 시간을 사용자가 직접 입력한다. STANDARD는 설명 최대 5,000자이며 일반 REAL의 Python-sync는 STANDARD_PYTHON_SYNC로 구분해 필수 설명·시간은 유지하고 최대 길이만 1,000자로 적용한다. 일별 시연은 빈 설명을 허용하고 1,000자 제한·시간 생략을 적용한다. 고정 Fixture 검증 시에는 기존 FAC_DEMO_001/EXHIBITION/2026-11-16~29/SAT,SUN/14:00~20:00 조건을 직접 지정한다. 일반 REAL의 모델·시설 지원과 Manifest 승인은 기존 별도 검증을 따른다.

현재 변경은 별도 로컬 검증본에만 있다. 원본 Frontend 브랜치에 Commit/Push/Merge하지 않았다.
