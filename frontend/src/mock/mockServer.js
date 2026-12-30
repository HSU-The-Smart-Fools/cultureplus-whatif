/* =========================================================
   mockServer.js — 가짜 백엔드 (계약 v1.3 기준)

   대답은 contract_v1.3/examples 의 JSON 파일을 그대로 씁니다.
   (src/mock/fixtures 에 복사해 둠 → 계약서와 100% 같은 모양)

   MOCK이 계산해 주는 조건은 딱 하나입니다 (계약서 README):
     FAC_DEMO_001 / EXHIBITION / 2026-11-16~29 / SAT,SUN / 14:00~20:00
   이 밖의 조건은 실제 서버처럼 UNSUPPORTED_MOCK_SCENARIO 로 거절합니다.
   요금·실내외·타깃·설명처럼 저장만 되는 값(STORED)은 바꿔도 같은 숫자가 나옵니다.

   시험용 주소 옵션 (브라우저 주소 끝에 붙이기)
     ?mock=fast       검증이 2초 만에 끝남
     ?mock=slow       65초 걸림 (60초 안내 문구 확인용)
     ?mock=nobefore   Before(프로그램 미포함 예측) 미제공 결과 (examples/25)
     ?mock=fail       예측 단계에서 실패 (FAILED · AI_RESPONSE_INVALID, steps 모양은 examples/23)
     ?mock=timeout    서버 대기시간 초과로 실패 (examples/23 그대로: FAILED · AI_TIMEOUT)
     ?mock=unsupported 예측 불가 종료 (UNSUPPORTED · UNSUPPORTED_TARGET_WEEK, P08은 422)
     ?mock=offline    서버 연결 실패
     ?mock=attrs      P04가 설명 속성 후보 1개를 줌 (examples/05). 기본은 빈 배열 (현재 B1 Fixture와 같음)
     ?mock=structfail P04가 502 AI_UNAVAILABLE → 직접 실행 경로로 넘어가는지 확인
     ?mock=v14        P08이 정식 Public 1.4.0 결과 (공식 관람객 · 7일 창, 합성 계약 시험값)
     ?mock=compat     P08이 1.4.0-python-sync-compat.1 (실제 Python v3.2 호환 형식, 반올림 불일치 포함)
     ?mock=localtest  P08이 1.4.0-python-sync-compat.local-test.1 봉투 (미승인 로컬 시연 안내)
     ?mock=compatnull compat 결과에서 증감률·일부 주차값이 null
     ?mock=badversion P08 contract_version 이 모르는 값 → 화면 안내만, 멈추지 않음
     ?mock=compat2    compat.2 + ai_insights 전체 블록 (합성값)
     ?mock=localtest2 local-test.2 봉투 + compat.2 전체 블록 (합성값)
     ?mock=compat2all compat.2 + 백엔드가 지금은 보류하는 블록까지 전부 (합성값 · 화면 준비 확인용)
     ?mock=stress     긴 문구·큰 숫자·26주·서울 밖 지역·모르는 코드 (화면 깨짐 확인용 합성값)
     ?mock=compat2min 백엔드 공개 예시 그대로 (blocks 일부만: explain·checks·uncertainty)
     ?mock=adopted    채택안(2026-11-27) 결과: 세종대극장 예시(AI 예시 응답을 공개 결과 모양으로, 인터뷰는 합성 문장) + 시설 목록에 예술의전당·세종·국중박
     ?mock=adoptedlg  위와 같고 LG U+ 공개 승인 전(타깃 적합도·LG 요일 비중 보류) 모양
   ========================================================= */
import OPTIONS from './fixtures/01_options.json';
import FACILITIES from './fixtures/02_facilities.json';
import FACILITY_DETAIL from './fixtures/03_facility_detail.json';
import VALIDATE_OK from './fixtures/07_validate_response.json';
import VALIDATE_NO_DAY from './fixtures/24_validate_business_invalid.json';
import ACCEPTED from './fixtures/08_simulation_accepted.json';
import STATUS_DONE from './fixtures/10_status_completed.json';
import STATUS_FAILED from './fixtures/23_status_failed.json';
import RESULT from './fixtures/11_simulation_result_response.json';
import RESULT_NO_BEFORE from './fixtures/25_result_before_unavailable.json';
import STRUCTURE from './fixtures/05_structure_response.json';
import RESULT_V14 from './fixtures/28_result_public14_synthetic.json';
import RESULT_COMPAT from './fixtures/29_result_python_sync_compat_synthetic.json';
import RESULT_LOCAL from './fixtures/30_result_local_test_synthetic.json';
import RESULT_COMPAT2 from './fixtures/31_result_compat2_full_synthetic.json';
import RESULT_COMPAT2_ALL from './fixtures/35_result_compat2_all_blocks_synthetic.json';
import RESULT_ADOPTED from './fixtures/37_result_adopted_sejong.json';
import RESULT_ADOPTED_LG from './fixtures/38_result_adopted_lg_withheld.json';
/* 채택안 시설(미리보기용): 홀 선택 목록은 src/venues.js */
const ADOPTED_FACILITIES = [
  { facility_id: 'FAC_SAC', name: '예술의전당', facility_type: 'PERFORMANCE_HALL', region: '서초구', address: null, lat: null, lon: null, indoor_outdoor: 'INDOOR' },
  { facility_id: 'FAC_SEJONG', name: '세종문화회관', facility_type: 'PERFORMANCE_HALL', region: '종로구', address: null, lat: null, lon: null, indoor_outdoor: 'INDOOR' },
  { facility_id: 'FAC_NMK', name: '국립중앙박물관', facility_type: 'MUSEUM', region: '용산구', address: null, lat: null, lon: null, indoor_outdoor: 'INDOOR' }];
const ADOPTED_MODE = () => MODE === 'adopted' || MODE === 'adoptedlg';
import RESULT_STRESS from './fixtures/36_result_compat2_stress_synthetic.json';
import RESULT_LOCAL2 from './fixtures/32_result_local_test2_full_synthetic.json';
import RESULT_COMPAT2_MIN from './fixtures/33_result_compat2_backend_example.json';

const MODE = new URLSearchParams(location.search).get('mock') || '';
const DURATION = { fast: 2000, slow: 65000 }[MODE] || 7000;
const wait = (ms = 200) => new Promise(r => setTimeout(r, ms));
const clone = o => structuredClone(o);
/* 한국 시각 ISO 문자열 (계약 패턴 …+09:00) */
const kstNow = () => new Date(Date.now() + 9 * 3600e3).toISOString().replace(/\.\d+Z$/, '+09:00');
let reqNo = 0;

/* 실제 서버의 오류 응답 { error: { code, message, field, details, request_id } } 과 같은 모양.
   examples/19~22 처럼 message 는 코드와 같습니다 (사용자 문구는 화면이 errors.js 에서 정함). 두 번째 인자 설명은 코드 읽는 사람용 메모 */
function fail(status, code, _note, field = null, details = {}) {
  const e = new Error(code); e.name = 'ApiError'; e.status = status; e.code = code; e.field = field; e.details = details;
  e.request_id = 'REQ_MOCK_' + (++reqNo); throw e;
}
const offlineCheck = () => { if (MODE === 'offline') { const e = new Error('서버에 연결할 수 없습니다.'); e.name = 'ApiError'; e.code = 'NETWORK_ERROR'; throw e; } };

/* ---------- P01 · P02 · P03 ---------- */
export async function getOptions() { offlineCheck(); await wait(); return clone(OPTIONS); }

export async function getFacilities(keyword = '') {
  offlineCheck(); await wait(120);
  const k = keyword.trim(), r = clone(FACILITIES);
  if (ADOPTED_MODE()) r.facilities = clone(ADOPTED_FACILITIES);
  r.facilities = r.facilities.filter(f => !k || f.name.includes(k));
  return r;
}

export async function getFacility(id) {
  offlineCheck(); await wait(120);
  const ad = ADOPTED_MODE() && ADOPTED_FACILITIES.find(f => f.facility_id === id);
  if (ad) return { ...clone(FACILITY_DETAIL), ...clone(ad), supported: true };
  if (id !== FACILITY_DETAIL.facility_id) fail(404, 'FACILITY_NOT_FOUND', '등록되지 않은 시설입니다.', 'facility_id');
  return clone(FACILITY_DETAIL);
}

/* ---------- 요청 본문 검사: 계약서 ScenarioInput 규칙 (실제 서버라면 400) ---------- */
const KEYS = ['program_name', 'event_type', 'description', 'facility_id', 'start_date', 'end_date', 'operating_schedule', 'fee', 'indoor_outdoor', 'target_audience', 'confirmed_attributes', 'plan_id', 'plan_version'];
const REQUIRED = ['program_name', 'event_type', 'description', 'facility_id', 'start_date', 'end_date', 'operating_schedule'];
const DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
const HHMM = /^(?:[01]\d|2[0-3]):[0-5]\d$/, DATE = /^\d{4}-\d{2}-\d{2}$/;
function checkBody(b) {
  const bad = (msg, field) => fail(400, 'VALIDATION_ERROR', msg, field);
  for (const k of Object.keys(b)) if (!KEYS.includes(k)) bad(`계약에 없는 필드입니다: ${k}`, k);
  for (const k of REQUIRED) if (b[k] === undefined || b[k] === null || b[k] === '') bad(`필수 값이 없습니다: ${k}`, k);
  if (b.program_name.length > 100) bad('프로그램명은 100자 이하입니다.', 'program_name');
  /* Internal mock follows the standard Fixture input contract, not the Python demo. */
  if (typeof b.description !== 'string' || !b.description.trim()) bad('설명을 입력해 주세요.', 'description');
  if ((b.description || '').length > 5000) bad('설명은 5000자 이하입니다.', 'description');
  if (!OPTIONS.event_types.some(o => o.code === b.event_type)) bad('프로그램 유형 값이 올바르지 않습니다.', 'event_type');
  if (!DATE.test(b.start_date) || !DATE.test(b.end_date)) bad('날짜 형식은 YYYY-MM-DD 입니다.', 'start_date');
  const s = b.operating_schedule;
  if (!Array.isArray(s.days_of_week) || !s.days_of_week.length || s.days_of_week.some(d => !DAYS.includes(d))) bad('운영 요일이 올바르지 않습니다.', 'operating_schedule.days_of_week');
  /* Standard Fixture requires both times. */
  const hasS = s.start_time != null, hasE = s.end_time != null;
  if (!hasS || !hasE) bad('운영 시작·종료 시간이 필요합니다.', 'operating_schedule.start_time');
  if (hasS && (!HHMM.test(s.start_time) || !HHMM.test(s.end_time))) bad('시각 형식은 HH:mm 입니다.', 'operating_schedule.start_time');
  const cd = s.closed_dates;                                         // 특정 휴무일 (팀 합의 필드, 계약 v1.3 이후 추가)
  if (cd !== undefined && (!Array.isArray(cd) || cd.some(x => !DATE.test(x) || x < b.start_date || x > b.end_date))) bad('특정 휴무일은 기간 안의 YYYY-MM-DD 목록이어야 합니다.', 'operating_schedule.closed_dates');
  if ('fee' in b && b.fee === null) bad('fee는 null로 보낼 수 없습니다. 값이 없으면 키를 빼 주세요.', 'fee');
  if ('target_audience' in b && b.target_audience === null) bad('target_audience는 null로 보낼 수 없습니다. 값이 없으면 키를 빼 주세요.', 'target_audience');
}
/* 업무 규칙: 기간 안에 운영 요일이 하루라도 있는지 */
function operatingDays(b) {
  const [y0, m0, d0] = b.start_date.split('-').map(Number), [y1, m1, d1] = b.end_date.split('-').map(Number);
  const out = [], set = new Set(b.operating_schedule.days_of_week), closed = new Set(b.operating_schedule.closed_dates || []);
  for (let d = new Date(y0, m0 - 1, d0); d <= new Date(y1, m1 - 1, d1); d.setDate(d.getDate() + 1)) if (set.has(DAYS[(d.getDay() + 6) % 7]) && !closed.has(`${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`)) out.push(new Date(d));
  return out;
}
/* MOCK 고정 조건. closed_dates가 비어 있지 않으면 조건이 바뀐 것 → 예측 불가 (가이드 2장) */
const isMockScenario = b => !(b.operating_schedule.closed_dates || []).length && b.facility_id === 'FAC_DEMO_001' && b.event_type === 'EXHIBITION' && b.start_date === '2026-11-16' && b.end_date === '2026-11-29'
  && [...b.operating_schedule.days_of_week].sort().join() === 'SAT,SUN'
  && b.operating_schedule.start_time === '14:00' && b.operating_schedule.end_time === '20:00';
const MOCK_RULE = '연동 시험용 Mock은 정해진 조건(가상 데모 문화전시관 · 전시 · 2026-11-16~29 · 토·일 · 14:00~20:00 · 특정 휴무일 없음)만 계산합니다.';

/* ---------- P04 설명 구조화 → DRAFT Plan (브라우저 저장소에 보관) ---------- */
const PLAN_KEY = 'whatif.mock.plans';
const loadPlans = () => { try { return JSON.parse(localStorage.getItem(PLAN_KEY)) || {}; } catch { return {}; } };
const savePlans = p => { try { localStorage.setItem(PLAN_KEY, JSON.stringify(p)); } catch { /* 무시 */ } };
export async function structure(b) {
  offlineCheck(); await wait(250);
  if (MODE === 'structfail') fail(502, 'AI_UNAVAILABLE', 'AI_UNAVAILABLE');
  for (const k of ['program_name', 'event_type']) if (!b[k]) fail(400, 'VALIDATION_ERROR', 'VALIDATION_ERROR', k);
  const r = clone(STRUCTURE), plans = loadPlans(), id = 'PLN_MOCK_' + Date.now().toString(36).toUpperCase();
  r.plan_id = id; r.plan_version = 1;
  if (MODE !== 'attrs') r.attributes = [];
  plans[id] = { content: [b.program_name, b.event_type, b.description ?? ''], attrs: r.attributes.map(a => a.attr_id), sealed: false };
  savePlans(plans);
  return r;
}
/* Plan 규칙 (가이드 1.2): 둘 다 보내거나 둘 다 빼기 · 내용 같아야 함 · 고른 속성은 후보 안에서만 */
function checkPlan(b, forRun) {
  const hasId = 'plan_id' in b, hasV = 'plan_version' in b;
  if (hasId !== hasV) fail(400, 'VALIDATION_ERROR', 'VALIDATION_ERROR', hasId ? 'plan_version' : 'plan_id');
  if (!hasId) { if ((b.confirmed_attributes || []).length) fail(422, 'UNCONFIRMED_ATTRIBUTES', 'UNCONFIRMED_ATTRIBUTES', 'confirmed_attributes'); return null; }
  const plan = loadPlans()[b.plan_id];
  if (!plan) fail(404, 'PLAN_NOT_FOUND', 'PLAN_NOT_FOUND', 'plan_id');
  if (b.plan_version !== 1) fail(409, 'PLAN_VERSION_CONFLICT', 'PLAN_VERSION_CONFLICT', 'plan_version');
  if (plan.content.join('\u0000') !== [b.program_name, b.event_type, b.description ?? ''].join('\u0000')) fail(409, 'PLAN_CONTENT_CONFLICT', 'PLAN_CONTENT_CONFLICT');
  if ((b.confirmed_attributes || []).some(a => !plan.attrs.includes(a))) fail(422, 'UNCONFIRMED_ATTRIBUTES', 'UNCONFIRMED_ATTRIBUTES', 'confirmed_attributes');
  if (forRun && plan.sealed) fail(409, 'PLAN_ALREADY_USED', 'PLAN_ALREADY_USED', 'plan_id');
  return plan;
}
function sealPlan(id) { const p = loadPlans(); if (p[id]) { p[id].sealed = true; savePlans(p); } }

/* ---------- P05 사전 검증 ---------- */
export async function validate(b) {
  offlineCheck(); await wait(300); checkBody(b);
  if (b.facility_id !== 'FAC_DEMO_001') fail(404, 'FACILITY_NOT_FOUND', '등록되지 않은 시설입니다.', 'facility_id');
  checkPlan(b, false);
  if (b.start_date > b.end_date) return { ...clone(VALIDATE_NO_DAY), issues: [{ code: 'INVALID_PERIOD', message: '시작일이 종료일보다 늦습니다.', field: 'start_date' }] };
  if (b.operating_schedule.start_time != null && b.operating_schedule.start_time >= b.operating_schedule.end_time) return { ...clone(VALIDATE_NO_DAY), issues: [{ code: 'INVALID_TIME', message: '종료 시각은 시작 시각보다 늦어야 합니다.', field: 'operating_schedule.end_time' }] };
  if (!operatingDays(b).length) return clone(VALIDATE_NO_DAY);
  if (!isMockScenario(b)) return { ...clone(VALIDATE_NO_DAY), issues: [{ code: 'UNSUPPORTED_MOCK_SCENARIO', message: MOCK_RULE, field: null }] };
  return clone(VALIDATE_OK);
}

/* ---------- P06 시뮬레이션 접수 (Idempotency-Key 필수) ---------- */
const DB_KEY = 'whatif.mock.sims';
const load = () => { try { return JSON.parse(localStorage.getItem(DB_KEY)) || {}; } catch { return {}; } };
const save = db => { try { localStorage.setItem(DB_KEY, JSON.stringify(db)); } catch { /* 저장 불가여도 진행 */ } };

export async function startSimulation(b, idemKey) {
  offlineCheck(); await wait(300);
  if (!idemKey || !/^[A-Za-z0-9_-]{8,100}$/.test(idemKey)) fail(400, 'VALIDATION_ERROR', 'Idempotency-Key 헤더가 필요합니다.', 'Idempotency-Key');
  checkBody(b);
  const db = load(), body = JSON.stringify(b);
  const same = Object.values(db).find(s => s.key === idemKey);
  if (same) {                                         // 같은 키로 다시 보낸 경우
    if (same.body !== body) fail(409, 'IDEMPOTENCY_CONFLICT', '같은 실행 키로 다른 내용을 보냈습니다.');
    return clone(same.accepted);                      // 처음 응답을 그대로 돌려줌 (중복 접수 없음)
  }
  if (b.facility_id !== 'FAC_DEMO_001') fail(404, 'FACILITY_NOT_FOUND', '등록되지 않은 시설입니다.', 'facility_id');
  checkPlan(b, true);
  if (!operatingDays(b).length) fail(422, 'INVALID_SCENARIO', '기간 안에 선택한 운영요일이 없습니다.', 'operating_schedule.days_of_week', { issues: VALIDATE_NO_DAY.issues });
  if (!isMockScenario(b)) fail(422, 'UNSUPPORTED_MOCK_SCENARIO', MOCK_RULE);
  const n = Object.keys(db).length + 1, id = `SIM_MOCK_${Date.now().toString(36).toUpperCase()}${n}`;
  if (b.plan_id) sealPlan(b.plan_id);
  const accepted = { ...clone(ACCEPTED), simulation_id: id, plan_id: b.plan_id || 'PLN_MOCK_' + n,
    status_url: `/api/v1/simulations/${id}/status`, result_url: `/api/v1/simulations/${id}/result`, created_at: kstNow() };
  db[id] = { key: idemKey, body, accepted, t0: Date.now(), mode: MODE };
  save(db);
  return clone(accepted);
}

/* ---------- P07 상태 (QUEUED → RUNNING 3단계 → COMPLETED) ---------- */
function stateOf(sim) {
  const k = Math.min(1, (Date.now() - sim.t0) / DURATION);
  const failing = sim.mode === 'fail' || sim.mode === 'timeout';
  if (failing && k >= .55) return 'FAILED';
  if (sim.mode === 'unsupported' && k >= .55) return 'UNSUPPORTED';
  if (k >= 1) return 'COMPLETED';
  return k < .1 ? 'QUEUED' : 'RUNNING';
}
export async function getStatus(id) {
  offlineCheck(); await wait(80);
  const sim = id === 'SIM_PREVIEW' ? { mode: MODE, preview: true } : load()[id]; if (!sim) fail(404, 'SIMULATION_NOT_FOUND', '검증 기록을 찾을 수 없습니다.');   // SIM_PREVIEW: ?preview=result 결과 화면 바로 보기(mock 전용)
  const st = stateOf(sim), k = Math.min(1, (Date.now() - sim.t0) / DURATION), now = kstNow();
  if (st === 'COMPLETED') return { ...clone(STATUS_DONE), simulation_id: id, updated_at: now };
  if (st === 'FAILED' || st === 'UNSUPPORTED') {
    /* steps·progress 모양은 examples/23 그대로. UNSUPPORTED 도 FAILED 와 같은 모양 (가이드 5장) */
    const r = { ...clone(STATUS_FAILED), simulation_id: id, status: st, updated_at: now };
    if (sim.mode === 'fail') r.error = { ...r.error, code: 'AI_RESPONSE_INVALID', message: 'AI_RESPONSE_INVALID' };
    if (st === 'UNSUPPORTED') r.error = { ...r.error, code: 'UNSUPPORTED_TARGET_WEEK', message: 'UNSUPPORTED_TARGET_WEEK' };
    return r;
  }
  /* QUEUED: 단계 정보 없음 → 모두 PENDING, current_step=null, progress 0 (가이드 5장 B2 구현 기준) */
  if (st === 'QUEUED') return { simulation_id: id, data_mode: 'MOCK', status: 'QUEUED', progress: 0, poll_after_ms: 2000, current_step: null,
    steps: ['DISPATCH', 'PREDICT', 'SAVE_RESULT'].map(code => ({ code, status: 'PENDING' })), error: null, updated_at: now };
  const progress = Math.max(1, Math.min(99, Math.round(k * 100)));
  const cur = k < .1 ? 'DISPATCH' : k < .85 ? 'PREDICT' : 'SAVE_RESULT', order = ['DISPATCH', 'PREDICT', 'SAVE_RESULT'], ci = order.indexOf(cur);
  return { simulation_id: id, data_mode: 'MOCK', status: st, progress, poll_after_ms: 2000, current_step: cur,
    steps: order.map((code, i) => ({ code, status: i < ci ? 'COMPLETED' : i === ci ? 'RUNNING' : 'PENDING' })), error: null, updated_at: now };
}

/* ---------- P08 결과 (진행 중 409 · 실패 500) ---------- */
export async function getResult(id) {
  offlineCheck(); await wait(250);
  const sim = id === 'SIM_PREVIEW' ? { mode: MODE, preview: true } : load()[id]; if (!sim) fail(404, 'SIMULATION_NOT_FOUND', '검증 기록을 찾을 수 없습니다.');   // SIM_PREVIEW: ?preview=result 결과 화면 바로 보기(mock 전용)
  const st = sim.preview ? 'COMPLETED' : stateOf(sim);
  if (st === 'FAILED') fail(500, 'SIMULATION_FAILED', '분석에 실패해 결과가 없습니다.');
  if (st === 'UNSUPPORTED') fail(422, 'UNSUPPORTED_TARGET_WEEK', 'P07 status.error.code 와 같은 코드');
  if (st !== 'COMPLETED') fail(409, 'RESULT_NOT_READY', '아직 결과가 준비되지 않았습니다.');
  /* 결과 모양 시험: 주소의 ?mock= 값이 결과 형식이면 그걸 우선 (예전 검증을 이어 보는 중에 주소만 바꿔도 반영) */
  const RESULT_MODES = ['v14', 'compat', 'localtest', 'compat2', 'compat2all', 'stress', 'localtest2', 'compat2min', 'compatnull', 'badversion', 'nobefore', 'adopted', 'adoptedlg'];
  const m = RESULT_MODES.includes(MODE) ? MODE : sim.mode;
  if (m === 'adopted') return clone(RESULT_ADOPTED);
  if (m === 'adoptedlg') return clone(RESULT_ADOPTED_LG);
  if (m === 'v14') return clone(RESULT_V14);
  if (m === 'compat') return clone(RESULT_COMPAT);
  if (m === 'localtest') return clone(RESULT_LOCAL);
  if (m === 'compat2') return clone(RESULT_COMPAT2);
  if (m === 'compat2all') return clone(RESULT_COMPAT2_ALL);
  if (m === 'stress') return clone(RESULT_STRESS);
  if (m === 'localtest2') return clone(RESULT_LOCAL2);
  if (m === 'compat2min') return clone(RESULT_COMPAT2_MIN);
  if (m === 'compatnull') {
    const r = clone(RESULT_COMPAT), p = r.prediction;
    p.period_reported.percent_change = null; p.period_reported.percent_reason_code = 'PYTHON_PERCENT_NOT_PROVIDED_OR_NONFINITE';
    p.weekly_reported[1].percent_change = null; p.weekly_reported[1].percent_reason_code = 'PYTHON_PERCENT_NOT_PROVIDED_OR_NONFINITE';
    r.unexpected_extra_field = { note: '예상하지 못한 필드도 무시하고 그려야 함' };
    return r;
  }
  if (m === 'badversion') { const r = clone(RESULT_COMPAT); r.contract_version = '9.9.9-unknown'; return r; }
  const r = clone(m === 'nobefore' ? RESULT_NO_BEFORE : RESULT);
  r.simulation_id = id; r.plan.plan_id = sim.accepted.plan_id;
  const sent = JSON.parse(sim.body), { plan_id, plan_version, ...sc } = sent;   // 저장된 scenario = 실제로 보낸 입력을 정규화 (NormalizedScenario: plan 키 없음, closed_dates 기본 [])
  r.plan.scenario = { confirmed_attributes: [], ...sc, operating_schedule: { closed_dates: [], ...sc.operating_schedule } };
  return r;
}
