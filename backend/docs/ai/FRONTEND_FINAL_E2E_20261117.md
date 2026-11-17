# Frontend 최종 API 확정 및 실제 E2E 인계 (2026-11-17)

## API 4개 항목

| 항목 | 기존 상태 | 확정한 동작 | 범위/주의 |
|---|---|---|---|
|운영 시간|P04 DTO에는 없음. P05/P06 Schedule에 있으며 기존 모드는 필수|명시적 optionalDailyInput 로컬 Python 시연 경로는 양쪽 생략/null 허용. 저장은 null 쌍. 한쪽만 제공400, 역전 시각은 P05 valid=false/P06 업무 오류|Python 요청에는 시간 자체가 없음. 기존 Fixture/일반 REAL/Manifest 정책은 유지. UI에서 없애려면 core.js 전송 코드와 확인창도 제거|
|description|P04/P05/P06 기존 모드는1자 이상 필수|위 시연 경로는 생략/null/빈 문자열을 모두 빈 문자열로 정규화. 프로그램명을 임의 복사하지 않음|P04/P05 실제200, P06부터 실제 모델·DB·P08까지 성공. 현행 Frontend는 여전히 프로젝트명 fallback을 수행|
|best_windows reliability|AI는 반환했으나 기존 허용목록에서 제외|총 관람객 objective의 검토된3개 라벨만 선택적으로 보존|목표층 objective는 LG 혼합 때문에 여전히 보류. 과거 날짜/시연 창 밖 일정은 신청 가능 후보가 아님|
|duration_options reliability/reading|AI는 반환했으나 기존 허용목록에서 제외|총 관람객 범위의 알려진 문구 패턴만 선택적으로 보존|검증 적중률은 AI 보고 문구이며 독립 검증된 서비스 성능 아님. 모달에도 이를 명시해야 함|
|notices|임의 자유문구를 전체 보류|날짜만 있는 지정 휴관일 및 검토한 고정 입력 안내만 blocks.notices:string[]로 전달. 미검토 문구는 보류|실제12/12·12/19 휴관 notice와 입력 해석 배너 표시 확인. 이메일/경로/임의 LG 문구를 통과시키지 않음|

이 변경은 compat.2/local-test.2의 선택 분석 leaf와 명시적 일별 시연 입력 허용 범위 추가다. prediction 수치·공식 구간 null·구버전 검증은 유지한다. 일반 v1.3 필수 필드를 전역 완화하지 않았다. Frontend의 기존 요청도 계속 동작한다. nullable 시간은 새 .2 정규화 결과에서만 허용하며 .1 스키마는 그대로다.

## 실제 E2E

Frontend 02290e4와 Backend d4721cb를 별도 integration/real-ai-e2e 작업 트리로 통합했다. 충돌0, merge commit/push/PR 생성0이다. Frontend 및 AI 원본은 해당 Frontend 커밋의 파일과 동일하다. 통합 작업 트리의 upstream main 변경 파일은 재작성하지 않았다.

실제 Python v3.2 + 별도 PostgreSQL + Worker 환경에서 브라우저2건(무료/유료), API 일별 입력·오류 시험을 수행했다. P06 202, P07 RUNNING/COMPLETED, P08 200, 그래프/기간 수치/분석/휴관일 notice/미승인 배너를 확인했다. 새로고침은 같은 결과를 조회하며 새 작업을 만들지 않았다. 숨은 시간과 설명 fallback은 현행 Frontend 요청에 남아 있어, 시간 생략/빈 설명의 진짜 전송 시험은 별도 실제 HTTP로 구분했다.

브라우저의 알 수 없는 버전/선택 분석 누락/P08 미준비/P07 FAILED 안내는 **로컬 시험 프록시의 합성 응답**으로 검증했다. 실제 Python/DB에 가짜 실패 행을 만들거나 결과 값을 수정하지 않았다. 시험 모드는 none으로 해제했다. 원본 API18080의 상태/데이터와 시험 API18083을 구분한다.

## Frontend팀 수정 필요 (이번에는 수정하지 않음)

1. core.js descriptionText의 프로젝트명 대체 제거 가능. 설명/시간 제거 시 toScenarioInput 및 input.js 확인창/유효성 요약을 함께 조정한다. 현재 숨은14:00~20:00이 전송·확인창에 표시된다.
2. input.js feeText는 HTML small을 만들지만 확인창에서 esc(feeText())로 다시 감싸 유료 확인창에 literal small 태그가 보였다. 문자열/마크업 경계를 정리한다.
3. result.js best_windows 추천/대안은 지난 날짜 및 시험 허용 창 밖을 **참고 계산·신청 불가/별도 검증 필요**로 표시한다. 원래 AI 날짜를 임의로 미래 날짜로 바꾸지 않는다.
4. duration 모달의 AI 보고 reliability(검증 적중률)와 reading을 독립 검증된 정확도로 보이지 않도록 문구를 추가한다. 공통 ai_insights 검증false를 모달에도 표시한다.
5. 도구 기본 좁은 뷰포트에서 긴 제목과3열 요약 카드가 과도하게 줄바꿈됐다. theme-v4.css/result.js의 좁은 화면 레이아웃을 확인한다. 별도 데스크톱/모바일 해상도별 QA는 미완료다.
6. npm ci에서 dev 의존성 취약점2건(중간1/높음1)이 보고됐다. 담당 팀에서 호환성을 확인해 갱신한다. 이번에 package-lock이나 소스를 강제 변경하지 않았다.

목표 인원·가상인터뷰·가족/시니어/2030 자유 별칭은 기존 미지원 정책이다. LG 분석/목표층 파생값·혼합 추천은 승인 전 공개하지 않는다. 실모델 정확도·as-of·정식 REAL 승인을 완료했다고 표시하지 않는다. 127.0.0.1/localhost는 해당PC 전용이다.

7. input.js initInput은 REAL에서도 시설이 비어 있으면 Fixture 공통 시나리오의 고정 기간(2026-11-16~29)과 시간을 채운다. 현재 날짜에는 시작일이 이미 지났으므로 REAL에서는 빈 입력 또는 명시적으로 표시한 지원 범위 안 시험 입력을 사용해야 한다. 실제 AI E2E에서는 기간·시설을 직접 변경했다.
