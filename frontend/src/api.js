/* =========================================================
   api.js — 백엔드와 대화하는 곳은 이 파일 하나뿐입니다. (계약 v1.3.1, Public P01~P08)

   .env 설정
     VITE_USE_MOCK=true          가짜 서버(mock)가 대답 (기본)
     VITE_USE_MOCK=false         실제 백엔드로 요청
     VITE_API_BASE=<주소>         실제 백엔드 Base URL (예: 백엔드팀이 알려준 주소, 끝에 / 없이)
     VITE_DEV_PROXY_TARGET=<주소> VITE_API_BASE 를 비우고 이것만 쓰면 Vite 개발 서버가 /api 를
                                 대신 전달 → 같은 출처라 CORS 설정이 필요 없음 (vite.config.js)
   주소를 임의로 대신 넣지 않습니다. 둘 다 비어 있으면 CONFIG_MISSING 오류를 냅니다.

   내부 AI API(I01~I05, H01)는 프론트에서 부르지 않습니다.
   계약서: IF/contract_v1.3 (openapi_v1.3.json · CONTRACT.md · FRONTEND_INTEGRATION.md)
   ========================================================= */
import * as mock from './mock/mockServer.js';
import { STANDARD_INPUT_POLICY } from './input-policy.js';

const ENV = import.meta.env;
export const USE_MOCK = ENV.VITE_USE_MOCK !== 'false';
const BASE = (ENV.VITE_API_BASE || '').trim().replace(/\/+$/, '');           // '' = 같은 출처(개발 프록시)
const SAME_ORIGIN_OK = !!(ENV.VITE_DEV_PROXY_TARGET || '').trim() || ENV.VITE_SAME_ORIGIN_API === 'true';
const TIMEOUT_GET = 15000, TIMEOUT_POST = 30000;   // P04~P06은 서버가 AI를 부르므로 더 길게 (서버가 502/504를 먼저 줌)
/* P04(설명 속성 추천) 사용 여부. 문제가 생기면 .env 에서 false → 직접 실행 경로(계약 1.1)만 씀 */
export const USE_PLAN_STRUCTURE = ENV.VITE_USE_PLAN_STRUCTURE !== 'false';

/* 서버 오류를 화면에서 다루기 쉬운 모양으로.
   계약서 공통 오류: { error: { code, message, field, details, request_id } } (types.js ApiError)
   status: HTTP 상태(통신 실패면 0). code: 서버 error.code 그대로, 통신 실패일 때만 화면 전용 코드(NETWORK_ERROR·CORS_BLOCKED·NETWORK_TIMEOUT·CONFIG_MISSING·INVALID_RESPONSE·HTTP_<번호>) */
export class ApiError extends Error {
  constructor({ status = 0, code, message, field = null, details = {}, request_id = null }) {
    super(message || code); this.name = 'ApiError';
    Object.assign(this, { status, code, field, details: details || {}, request_id });
  }
}

/* 응답의 data_mode 를 화면에 알림 (MOCK 이면 상단 고정 배너 — 계약 6.2) */
function notifyMode(data) {
  if (data && typeof data === 'object' && data.data_mode) dispatchEvent(new CustomEvent('whatif:datamode', { detail: data.data_mode }));
  return data;
}

/* 연결 실패를 '서버 꺼짐'과 'CORS 차단'으로 나눔.
   CORS로 막히면 브라우저는 응답을 숨기지만, no-cors 요청은 서버가 살아 있으면 성공합니다. */
async function diagnose() {
  if (!BASE || new URL(BASE, location.href).origin === location.origin) return 'NETWORK_ERROR';   // 같은 출처면 CORS 문제가 아님
  const ctrl = new AbortController(), t = setTimeout(() => ctrl.abort(), 4000);
  try { await fetch(BASE + '/api/v1/planner/options', { mode: 'no-cors', cache: 'no-store', credentials: 'omit', signal: ctrl.signal }); return 'CORS_BLOCKED'; }
  catch { return 'NETWORK_ERROR'; }
  finally { clearTimeout(t); }
}

async function request(method, path, body, headers = {}) {
  if (!BASE && !SAME_ORIGIN_OK) throw new ApiError({ code: 'CONFIG_MISSING', message: 'VITE_API_BASE가 비어 있습니다.' });
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), method === 'GET' ? TIMEOUT_GET : TIMEOUT_POST);
  let res;
  try {
    res = await fetch(BASE + path, {
      method,
      headers: { Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}), ...headers },
      body: body ? JSON.stringify(body) : undefined,
      credentials: 'omit',                 // 계약: 쿠키·인증정보 없음
      cache: 'no-store',                   // polling 응답이 캐시되지 않게
      signal: ctrl.signal
    });
  } catch (e) {
    clearTimeout(timer);
    if (e.name === 'AbortError') throw new ApiError({ code: 'NETWORK_TIMEOUT', message: '서버 응답이 너무 늦습니다.' });
    const code = await diagnose();
    throw new ApiError({ code, message: code === 'CORS_BLOCKED' ? '서버가 이 출처의 요청을 허용하지 않습니다.' : '서버에 연결할 수 없습니다.' });
  }
  clearTimeout(timer);

  /* 요청 ID: 본문 error.request_id 가 기본, 본문이 없으면(프록시 오류 등) 응답 헤더에서 */
  const headerId = res.headers.get('X-Request-Id');
  const text = await res.text().catch(() => '');
  let data = null;
  if (text) { try { data = JSON.parse(text); } catch { data = null; } }

  if (!res.ok) {
    const er = data?.error;
    if (!er) throw new ApiError({ status: res.status, code: 'HTTP_' + res.status, message: `요청이 실패했습니다 (${res.status}).`, request_id: headerId });
    throw new ApiError({ status: res.status, code: er.code, message: er.message, field: er.field ?? null, details: er.details || {}, request_id: er.request_id || headerId });
  }
  if (data === null) throw new ApiError({ status: res.status, code: 'INVALID_RESPONSE', message: 'JSON 응답이 아닙니다.', request_id: headerId });
  return notifyMode(data);
}

/* mock이 던진 오류도 같은 ApiError 모양으로 맞춤 */
const viaMock = async fn => {
  try { return notifyMode(await fn()); }
  catch (e) { throw e instanceof ApiError ? e : new ApiError({ status: e.status || 0, code: e.code, message: e.message, field: e.field, details: e.details, request_id: e.request_id }); }
};

/* ---------- Public API P01~P08 ---------- */

/** P01 입력 화면 선택값: event_types, fee_types, indoor_outdoor, age_groups, days_of_week, genders, fee_bases, facility_types
    @returns {Promise<import('./types.js').PlannerOptions>} */
export const getOptions = () =>
  USE_MOCK ? viaMock(mock.getOptions) : request('GET', '/api/v1/planner/options');

/** Explicit input capability; existing P01 response is unchanged. Failure must block submission. */
export const getInputPolicy = () => USE_MOCK ? Promise.resolve(STANDARD_INPUT_POLICY)
  : request('GET', '/api/v1/planner/input-policy');

/** P02 지원 시설 검색 → { facilities: [...], data_mode }  (keyword 최대 100자)
    @param {string} [keyword] @returns {Promise<import('./types.js').FacilitiesResponse>} */
export const getFacilities = (keyword = '') => {
  const k = keyword.trim().slice(0, 100);
  const q = new URLSearchParams({ predictable: 'true', ...(k ? { keyword: k } : {}) });
  return USE_MOCK ? viaMock(() => mock.getFacilities(k)) : request('GET', '/api/v1/facilities?' + q);
};

/** P03 시설 상세 → { ..., aliases, data_coverage, supported, data_mode }
    @param {string} id @returns {Promise<import('./types.js').FacilityDetail>} */
export const getFacility = id =>
  USE_MOCK ? viaMock(() => mock.getFacility(id)) : request('GET', '/api/v1/facilities/' + encodeURIComponent(id));

/** P04 설명 구조화(선택) → { plan_id, plan_version, dictionary_version, attributes[], data_mode }
    요청은 program_name · event_type · description 세 개만 (계약 StructureRequest)
    @param {import('./types.js').StructureRequest} req @returns {Promise<import('./types.js').StructureResponse>} */
export const structurePlan = ({ program_name, event_type, description }) =>
  USE_MOCK ? viaMock(() => mock.structure({ program_name, event_type, description }))
    : request('POST', '/api/v1/plans/structure', { program_name, event_type, description });

/** P05 사전 검증 (저장 없음) → { valid, facility_supported, predictable, inputs[], warnings[], issues[], ... }
    업무 오류는 HTTP 200 + valid=false 로 옵니다.
    @param {import('./types.js').ScenarioInput} scenario @returns {Promise<import('./types.js').ValidationResponse>} */
export const validateScenario = scenario =>
  USE_MOCK ? viaMock(() => mock.validate(scenario)) : request('POST', '/api/v1/simulations/validate', scenario);

/** P06 시뮬레이션 접수 (202) → { simulation_id, plan_id, status:'QUEUED', poll_after_ms, status_url, result_url, ... }
    idemKey: 실행 1건마다 만든 고유 키. 응답을 못 받아 다시 보낼 때는 같은 키 + 같은 본문으로 보냅니다.
    @param {import('./types.js').ScenarioInput} scenario @param {string} idemKey @returns {Promise<import('./types.js').SimulationAccepted>} */
export const startSimulation = (scenario, idemKey) =>
  USE_MOCK ? viaMock(() => mock.startSimulation(scenario, idemKey))
    : request('POST', '/api/v1/simulations', scenario, { 'Idempotency-Key': idemKey });

/** P07 진행 상태 → { status, progress, poll_after_ms, current_step, steps[], error, ... }
    @param {string} id @returns {Promise<import('./types.js').SimulationStatus>} */
export const getStatus = id =>
  USE_MOCK ? viaMock(() => mock.getStatus(id)) : request('GET', `/api/v1/simulations/${encodeURIComponent(id)}/status`);

/** P08 결과 (완료 200 · 진행 중 409 · UNSUPPORTED 422 · FAILED 500 · 없음 404)
    @param {string} id @returns {Promise<import('./types.js').SimulationResult>} */
export const getResult = id =>
  USE_MOCK ? viaMock(() => mock.getResult(id)) : request('GET', `/api/v1/simulations/${encodeURIComponent(id)}/result`);

export const isMock = USE_MOCK;
export const apiBase = USE_MOCK ? '(mock)' : (BASE || '(같은 출처 · 개발 프록시)');
