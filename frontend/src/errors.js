/* =========================================================
   errors.js — 오류 코드 → 사용자 문구 (모든 화면 공통)

   분기는 'HTTP 상태 + error.code'로 합니다 (FRONTEND_INTEGRATION 7장).
   서버 error.message 는 사용자 문구가 아니므로(대부분 코드와 같음) 여기서 문구를 정합니다.
   서버가 준 코드는 바꾸지 않고 그대로 화면 하단에 표시합니다.
   ========================================================= */

/* [제목, 설명] */
export const ERR_TEXT = {
  /* 400 · 404 · 409 · 422 — 입력·상태 문제 */
  VALIDATION_ERROR: ['입력값을 확인해 주세요', '입력한 조건 중 형식이 맞지 않는 값이 있습니다.'],
  INVALID_SCENARIO: ['입력 조건을 확인해 주세요', '기간·요일·요금 조건 중 함께 쓸 수 없는 값이 있습니다.'],
  FACILITY_NOT_FOUND: ['시설을 다시 선택해 주세요', '선택한 시설이 등록되어 있지 않습니다.'],
  PLAN_NOT_FOUND: ['기획안 정보를 찾을 수 없습니다', '설명 속성 없이 다시 실행하거나 처음부터 다시 입력해 주세요.'],
  PLAN_CONTENT_CONFLICT: ['설명이 바뀌었습니다', '속성을 다시 확인해야 합니다. 확인 창을 다시 열어 주세요.'],
  PLAN_VERSION_CONFLICT: ['기획안 버전이 맞지 않습니다', '확인 창을 다시 열어 속성을 다시 받아 주세요.'],
  PLAN_ALREADY_USED: ['이미 실행한 기획안입니다', '설명 속성 없이 새로 실행하거나 확인 창을 다시 열어 주세요.'],
  UNCONFIRMED_ATTRIBUTES: ['설명 속성 선택이 맞지 않습니다', '속성 선택을 초기화했습니다. 다시 확인해 주세요.'],
  IDEMPOTENCY_CONFLICT: ['같은 실행 키로 다른 입력이 접수되었습니다', '입력이 바뀌었습니다. 새 실행으로 다시 보낼 수 있습니다.'],
  RESULT_NOT_READY: ['아직 결과가 준비되지 않았습니다', '진행 상태를 다시 확인합니다.'],
  SIMULATION_NOT_FOUND: ['검증 기록을 찾을 수 없습니다', '저장된 기록을 지웠습니다. 처음부터 다시 검증해 주세요.'],
  /* 422 · P07 UNSUPPORTED — 예측 지원 범위 밖 (원인 4개) */
  UNSUPPORTED_FACILITY: ['예측 지원 범위 밖입니다', '이 시설은 아직 예측을 지원하지 않습니다.'],
  OUT_OF_SUPPORTED_RANGE: ['예측 지원 범위 밖입니다', '기간이나 예측 거리가 지원 범위를 벗어났습니다.'],
  UNSUPPORTED_MOCK_SCENARIO: ['예측 지원 범위 밖입니다', '연동 시험(Mock)은 정해진 조건(가상 데모 문화전시관 · 전시 · 2026-11-16~29 · 토·일 · 14:00~20:00 · 특정 휴무일 없음)만 계산합니다.'],
  UNSUPPORTED_TARGET_WEEK: ['일부 대상 주차는 예측할 수 없습니다', '선택한 기간 중 예측할 수 없는 주차가 있습니다.'],
  /* 500 · 502 · 504 — 서버·AI 문제 */
  SIMULATION_FAILED: ['분석 중 오류가 발생했습니다', '동일 조건으로 다시 실행할 수 있습니다.'],
  INTERNAL_ERROR: ['서버 오류가 발생했습니다', '잠시 후 다시 시도해 주세요.'],
  AI_UNAVAILABLE: ['예측 서버에 연결하지 못했습니다', '잠시 후 다시 시도해 주세요.'],
  AI_RESPONSE_INVALID: ['예측 서버 응답이 올바르지 않습니다', '잠시 후 다시 시도하고, 반복되면 요청 ID를 알려 주세요.'],
  AI_TIMEOUT: ['예측 서버 응답 시간이 초과되었습니다', '잠시 후 다시 시도해 주세요.'],
  /* 프레임워크 오류 (화면 버그·잘못된 호출) — 일반 오류 + request_id 만 */
  ROUTE_NOT_FOUND: ['요청을 처리하지 못했습니다', '화면 처리 오류입니다. 요청 ID와 함께 문의해 주십시오.'],
  METHOD_NOT_ALLOWED: ['요청을 처리하지 못했습니다', '화면 처리 오류입니다. 요청 ID와 함께 문의해 주십시오.'],
  NOT_ACCEPTABLE: ['요청을 처리하지 못했습니다', '화면 처리 오류입니다. 요청 ID와 함께 문의해 주십시오.'],
  UNSUPPORTED_MEDIA_TYPE: ['요청을 처리하지 못했습니다', '화면 처리 오류입니다. 요청 ID와 함께 문의해 주십시오.'],
  /* 브라우저 쪽에서만 생기는 코드 (서버 코드 아님) */
  NETWORK_ERROR: ['서버에 연결할 수 없습니다', '서버가 꺼져 있거나 주소(VITE_API_BASE)가 다릅니다.'],
  CORS_BLOCKED: ['서버가 이 화면의 요청을 막았습니다 (CORS)', '서버는 응답하지만 이 화면 주소가 허용 목록(WHATIF_CORS_ALLOWED_ORIGINS)에 없습니다.'],
  NETWORK_TIMEOUT: ['서버 응답이 너무 늦습니다', '잠시 후 다시 시도해 주세요.'],
  CONFIG_MISSING: ['백엔드 주소가 설정되지 않았습니다', '.env 의 VITE_API_BASE 또는 VITE_DEV_PROXY_TARGET 을 설정해 주세요.'],
  INVALID_RESPONSE: ['서버 응답을 읽지 못했습니다', 'JSON이 아닌 응답이 왔습니다. 서버 앞단(프록시) 설정을 확인해 주세요.']
};

/* P07 UNSUPPORTED 의 error.code 는 항상 이 4개 중 하나 (P08 422 도 같음) */
export const UNSUPPORTED_CODES = ['UNSUPPORTED_FACILITY', 'OUT_OF_SUPPORTED_RANGE', 'UNSUPPORTED_MOCK_SCENARIO', 'UNSUPPORTED_TARGET_WEEK'];

/* 접수 전에 거절된 오류: 같은 Idempotency-Key + 같은 본문으로 다시 보내도 안전 (계약 7장) */
const RESEND_SAFE = ['AI_UNAVAILABLE', 'AI_RESPONSE_INVALID', 'AI_TIMEOUT', 'INTERNAL_ERROR', 'NETWORK_ERROR', 'NETWORK_TIMEOUT', 'CORS_BLOCKED', 'INVALID_RESPONSE'];
export const canResend = code => RESEND_SAFE.includes(code);

export function errText(e) {
  const code = e?.code;
  if (ERR_TEXT[code]) return ERR_TEXT[code];
  if (e?.status >= 500 || /^HTTP_5/.test(code || '')) return ERR_TEXT.INTERNAL_ERROR;
  return ['요청을 처리하지 못했습니다', '잠시 후 다시 시도해 주세요.'];
}

/* 오류 아래 작게: '오류 코드 X · 요청 ID Y' (문의할 때 쓰는 값) */
export const errCode = e => [e?.code && `오류 코드 ${e.code}`, e?.request_id && `요청 ID ${e.request_id}`].filter(Boolean).join(' · ');
