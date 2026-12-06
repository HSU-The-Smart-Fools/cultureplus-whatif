/* =========================================================
   core.js — 여러 화면이 같이 쓰는 도구와 입력 상태(S)
   ========================================================= */

import { inputPolicyIssues, aiOptionsIssues, planningIssues } from './input-policy.js';
import { venuesOf } from './venues.js';
export const $ = id => document.getElementById(id);
export const INPUT = { policy: null };
export const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
export const pad = n => String(n).padStart(2, '0');
export const WD = ['일', '월', '화', '수', '목', '금', '토'];
/* 요일 숫자(0=일) ↔ API 코드 */
export const DAY_CODES = ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'];

/* 숫자 표시 */
export const pct = v => { const r = Math.round(v); return (r > 0 ? '+' : r < 0 ? '−' : '') + Math.abs(r) + '%'; };
export const fmtN = n => Math.round(n).toLocaleString();
export const dp = (a, b) => (a - b) / b * 100;               // 변화율(%)
export const r2p = v => v * 100;                              // RATIO(0.12) → 퍼센트 숫자(12)

/* 날짜 */
export const TODAY = (() => { const d = new Date(); return new Date(d.getFullYear(), d.getMonth(), d.getDate()); })();
/* Server planning window wins. This is a horizon, not the maximum program duration. */
export let MIND = TODAY;
export let MAXD = new Date(TODAY.getFullYear()+1,TODAY.getMonth(),Math.min(TODAY.getDate(),new Date(TODAY.getFullYear()+1,TODAY.getMonth()+1,0).getDate()));
/* 백엔드는 시작일이 오늘(서울)보다 뒤여야 받음. 서버 창의 첫날이 이미 지났으면 내일부터 선택 가능 */
/* 서버가 정한 예측 가능 기간을 그대로 따름(채택안 시연은 실증 재현을 위해 과거 날짜부터 열 수 있음 — 서버 policy.test_window_first) */
export function applyPlanningWindow(policy){const w=policy?.forecast_window;if(!w)return;MIND=parseD(w.first_date);MAXD=parseD(w.last_date);}
export const dkey = d => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;   // API용 YYYY-MM-DD
export const fmtD = d => `${d.getFullYear()}.${pad(d.getMonth() + 1)}.${pad(d.getDate())}`;
export const parseD = s => { const [y, m, d] = s.split('-').map(Number); return new Date(y, m - 1, d); };
export const fmtT = m => `${pad(Math.floor(m / 60))}:${pad(m % 60)}`;   // 분(0~1410, 30분 단위) → 'HH:mm'

/* ---------- 입력 상태: 사용자가 고른 값은 전부 여기 ---------- */
export const S = {
  interview:false, nPersonas:8, goalVisitors:'', venue:'', genre:'', oneDay:false,
  place: null,                       // {facility_id, name, facility_type, region, address, ...} (P02 응답 그대로)
  placeDetail: null,                 // P03 응답 (supported · data_coverage) 또는 { error }
  etype: null,                       // 프로그램 유형 코드 1개 (EXHIBITION · EXPERIENCE · EDUCATION · PERFORMANCE)
  start: null, end: null,            // Date
  offW: new Set([1]),                // 매주 쉬는 요일 (0=일 … 6=토) → 보낼 때 '여는 요일'로 뒤집음
  offD: new Set(),                   // 특정 휴무일 'YYYY-MM-DD' (기간 안, 원래 여는 날만)
  calMode: 'range',                  // 달력 누르기: 'range' 기간 고르기 · 'off' 특정 휴무일 지정
  view: { y: TODAY.getFullYear(), m: TODAY.getMonth() },
  t0: null, t1: null,                // No hidden defaults: standard mode requires explicit user choices.
  kws: [],                           // (키워드 입력은 화면에서 뺐음 · 요청에도 보내지 않음)
  /* 선택 항목 — 비워 두면 요청에서 키 자체를 뺍니다 (null로 보내면 400) */
  feeType: 'NONE',                   // 요금 선택: NONE(미정·보내지 않음) · FREE · PAID
  fee: { adult: '', youth: '', child: '' },   // 직접 입력한 1인 요금 (원) · 청소년은 화면에서 뺌 (B안 미지원)
  io: new Set(),                     // 실내 · 야외 (둘 다 고르면 MIXED)
  ages: new Set(),                   // 화면 연령 칸: ALL · U20 · 20S … 70_PLUS
  gender: new Set()                  // F · M (둘 다 고르면 ALL)
};

/* 옵션 API(P01)에서 받은 선택값: { event_types:[{code,label}], fee_types, ... } + 코드 → 이름 */
export const OPT = { o: null, label: {} };
export const lab = (group, code) => OPT.label[group + ':' + code] || code;
export const themeLabels = () => S.etype ? [lab('event_types', S.etype)] : [];

export const timeTxt = () => `${fmtT(S.t0)} – ${fmtT(S.t1)}`;
export const isOffW = d => S.offW.has(d.getDay());                 // 매주 쉬는 요일
export const isOffD = d => S.offD.has(dkey(d));                      // 특정 휴무일
export const isOff = d => isOffW(d) || isOffD(d);
/* 특정 휴무일 중 기간 안·원래 여는 날만 남김 (기간이나 요일을 바꾸면 정리) */
export function cleanOffD() {
  const e = S.end || S.start;
  for (const k of [...S.offD]) { const d = parseD(k); if (!S.start || d < S.start || d > e || isOffW(d)) S.offD.delete(k); }
}
/* 특정 휴무일을 보낼 키 이름 — 백엔드와 확정되면 여기 한 곳만 바꾸면 됩니다 */
export const OFF_DATES_KEY = 'closed_dates';

export function rangeInfo() {
  if (!S.start) return { text: '시작일을 선택하십시오', tot: 0, off: 0, ops: 0 };
  const e = S.end || S.start; let tot = 0, off = 0;
  for (let d = new Date(S.start); d <= e; d.setDate(d.getDate() + 1)) { tot++; if (isOff(d)) off++; }
  return { text: `${fmtD(S.start)} ~ ${fmtD(e)}`, tot, off, ops: tot - off };
}
export function offText() {
  const w = [...S.offW].sort().map(i => WD[i]), n = S.offD.size, p = [];
  if (w.length) p.push('매주 ' + w.join(', '));
  if (n) p.push(`특정일 ${n}일`);
  return p.join(' · ') || '없음';
}

/* 설명 글 = 사용자가 쓴 설명 (+ 키워드 한 줄). 키워드는 계약에 자리가 없어 여기에 붙입니다. */
export function descriptionText() {
  /* 설명 칸은 입력 정책을 불러오면 화면에 있음(시연 경로는 선택 입력). 비우면 빈 문자열을 보냄
     (프로젝트명으로 대체하지 않음 · 백엔드 11/17 확정). 정책이 없어 칸이 숨겨진 동안 남은 예전 값은 보내지 않음 */
  const d = INPUT.policy ? ($('pdesc')?.value || '').trim() : '', extra = [];
  /* 청소년 요금은 계약 v1.3에 자리가 없어 설명 끝에 붙여 보냄 (예측 미반영) */
  if (S.fee.youth !== '' && S.fee.youth != null) extra.push(`청소년 요금: ${Math.max(0, Math.round(+S.fee.youth)).toLocaleString()}원`);
  return extra.length ? [d, extra.join('\n')].filter(Boolean).join('\n\n') : d;
}

/* 화면 연령 칸 → 계약 연령 코드 (UNDER_10 · 10S · 20S … 70_PLUS) */
export const AGE_UI = [
  ['ALL', '전체'], ['U20', '20대 미만'], ['20S', '20대'], ['30S', '30대'], ['40S', '40대'], ['50S', '50대'], ['60S', '60대'], ['70_PLUS', '70대 이상']
];
const AGE_CODES = { U20: ['UNDER_10', '10S'], '20S': ['20S'], '30S': ['30S'], '40S': ['40S'], '50S': ['50S'], '60S': ['60S'], '70_PLUS': ['70_PLUS'] };
export function ageCodes() {
  if (S.ages.has('ALL')) return ['UNDER_10', '10S', '20S', '30S', '40S', '50S', '60S', '70_PLUS'];
  const out = []; AGE_UI.forEach(([k]) => { if (S.ages.has(k) && AGE_CODES[k]) out.push(...AGE_CODES[k]); });
  return out;
}
/* 요금 입력 칸이 켜져 있는지 = 가상인터뷰를 쓸 수 있고 켠 상태 */
export const feeActive = () => INPUT.policy?.ai_options_supported === true;   // 채택안: 요금은 가상인터뷰와 관계없이 항상 입력·반영(예측 모델이 유무료를 씀)
/* 유료인데 성인 요금이 비었거나 0 이하이면 입력 필요 (인터뷰를 켰을 때만 검사) */
export const feeMissing = () => feeActive() && S.feeType === 'PAID' && !(S.fee.adult !== '' && S.fee.adult != null && +S.fee.adult > 0);
/* 요금 입력 → 계약 fee (모두 비우면 키 자체를 뺌) */
export function feeBody() {
  if (S.feeType === 'NONE') return null;
  if (S.feeType === 'FREE') return { fee_type: 'FREE', adult_fee_krw: 0, child_fee_krw: null, fee_basis: 'PER_PERSON' };
  const v = k => (S.fee[k] === '' || S.fee[k] == null) ? null : Math.max(0, Math.round(+S.fee[k]));
  const a = v('adult'), y = v('youth'), c = v('child'), all = [a, y, c].filter(x => x !== null);
  if (!all.length) return null;
  const paid = all.filter(x => x > 0).length;
  const fee_type = paid === 0 ? 'FREE' : paid === all.length ? 'PAID' : 'PARTIAL';
  return { fee_type, adult_fee_krw: a, child_fee_krw: c, fee_basis: 'PER_PERSON' };
}

/* 입력 상태 → 백엔드로 보낼 ScenarioInput (계약 v1.3, P05·P06 공통)
   ※ 계약서에 없는 키를 하나라도 넣으면 서버가 400으로 거절합니다. */
const MON_FIRST = [1, 2, 3, 4, 5, 6, 0];   // 계약서 요일 순서 MON~SUN
export function toScenarioInput() {
  const issues = scenarioInputIssues();
  if (issues.length) throw new Error(issues.join(' '));
  const e = S.end || S.start;
  const body = {
    program_name: $('pname').value.trim(),
    event_type: S.etype,
    description: descriptionText(),
    facility_id: S.place?.facility_id,
    start_date: dkey(S.start),
    end_date: dkey(e),
    operating_schedule: {
      days_of_week: MON_FIRST.filter(i => !S.offW.has(i)).map(i => DAY_CODES[i])   // 쉬는 요일 → 여는 요일
      /* Times are added only for the standard contract, from explicit user choices. */
    },
    confirmed_attributes: []
  };
  cleanOffD();
  if(INPUT.policy.ai_options_supported){
    body.ai_options={interview:S.interview};
    if(S.interview)body.ai_options.n_personas=Number(S.nPersonas);
    if(S.goalVisitors!==''&&S.goalVisitors!=null)body.ai_options.goal_visitors=Number(S.goalVisitors);
    if(S.venue&&venuesOf(S.place?.facility_id))body.ai_options.venue=S.venue;   // 채택안: 선택한 홀
    if(S.genre&&venuesOf(S.place?.facility_id))body.ai_options.genre=S.genre;   // 채택안: 세부 유형
  }
  if (INPUT.policy.operating_time_required) {
    body.operating_schedule.start_time = fmtT(S.t0);
    body.operating_schedule.end_time = fmtT(S.t1);
  }
  if (S.offD.size) body.operating_schedule[OFF_DATES_KEY] = [...S.offD].sort();   // 특정 휴무일 (YYYY-MM-DD)
  /* 요금은 가상인터뷰 응답에만 쓰임 → 인터뷰를 켠 요청에만 보냄. 꺼져 있으면 화면에 남은 값이 있어도 키를 뺌 */
  if (feeActive()) { const fee = feeBody(); if (fee) body.fee = fee; }
  if (S.io.size) body.indoor_outdoor = S.io.size === 2 ? 'MIXED' : [...S.io][0];
  const ages = ageCodes(), gender = S.gender.size === 2 ? 'ALL' : S.gender.size ? [...S.gender][0] : null;
  if (ages.length || gender) body.target_audience = { age_groups: ages, gender };
  return body;
}

export function scenarioInputIssues() {
  const v = venuesOf(S.place?.facility_id);
  return [...(v?.required && !S.venue ? ['홀(공간)을 선택하십시오.'] : []), ...(v && !S.genre ? ['테마를 선택하십시오.'] : []), ...inputPolicyIssues(INPUT.policy, descriptionText(), S.t0 == null ? null : fmtT(S.t0), S.t1 == null ? null : fmtT(S.t1)),...aiOptionsIssues(INPUT.policy,S),...planningIssues(INPUT.policy,S.start?dkey(S.start):null,S.end?dkey(S.end):null)];
}

/* ---------- 새로고침 복원: 실행 중·완료된 검증을 브라우저에 보관 (계약서 8장) ---------- */
const SIM_KEY = 'whatif.simulation';
export const store = {
  get() { try { return JSON.parse(localStorage.getItem(SIM_KEY)); } catch { return null; } },
  set(v) { try { localStorage.setItem(SIM_KEY, JSON.stringify(v)); } catch { /* 저장 불가여도 진행 */ } },
  patch(v) { this.set({ ...(this.get() || {}), ...v }); },
  clear() { try { localStorage.removeItem(SIM_KEY); } catch { /* 무시 */ } }
};
/* '같은 조건으로 다시 실행'용 본문: 이미 봉인된 Plan을 다시 쓰면 409 PLAN_ALREADY_USED 이므로 Plan 정보를 빼고 직접 경로로 (가이드 1.1·4.1) */
export function directBody(b) {
  const { plan_id, plan_version, ...rest } = b || {};
  return { ...rest, confirmed_attributes: [] };
}
/* 실행 1건마다 새 Idempotency-Key (8~100자 영문·숫자·밑줄·하이픈) */
export const newIdemKey = () => (crypto.randomUUID ? crypto.randomUUID() : 'k' + Date.now().toString(36) + Math.random().toString(36).slice(2, 12));

export function toast(msg) {
  const t = $('toast'); t.textContent = msg; t.hidden = false;
  clearTimeout(t._t); t._t = setTimeout(() => t.hidden = true, 3200);
}

/* 그래프 색 (테마에 따라 바뀜) — ?theme=ent 이면 엔터프라이즈 미리보기 */
export const THEME = new URLSearchParams(location.search).get('theme') === 'classic' ? 'base' : 'ent';   // ?theme=classic 이면 예전 디자인
export const C = THEME === 'ent' ? {
  hot: '#E6007E', hotInk: '#B80065', hotSoft: '#FCE7F3', base: '#CBD5E1', alt: '#8B5CF6', ink: '#0F172A', violet: '#8B5CF6', cyan: '#22D3EE', muted: '#64748B',
  grid: '#F1F5F9', axis: '#E2E8F0', faint: '#94A3B8', range: 'rgba(230,0,126,.18)', range2: 'rgba(230,0,126,.22)', area: 'rgba(230,0,126,.10)', areaDn: 'rgba(15,23,42,.06)',
  flowIn: '#8B5CF6', flowOut: '#E6007E', band: '#F1F5F9', bandInk: '#475569', hex: [[241, 244, 248], [236, 233, 246], [251, 214, 234], [244, 143, 200]], hexMax: 1.2, line: '#FFFFFF'
} : {
  hot: '#E6337A', hotInk: '#C21862', hotSoft: '#FDE8F0', base: '#C9C7D2', alt: '#6D3BFF', ink: '#18161F', muted: '#6B6878',
  grid: '#EEEEF3', axis: '#D9D7E0', faint: '#A9A7B4', range: 'rgba(230,51,122,.25)', range2: 'rgba(230,51,122,.35)', area: 'rgba(230,51,122,.14)', areaDn: 'rgba(24,22,31,.08)',
  flowIn: '#6D3BFF', flowOut: '#E6337A', violet: '#6D3BFF', cyan: '#5ED3B0', band: '#FDE8F0', bandInk: '#C21862', hex: [[246, 246, 249], [247, 182, 207], [230, 51, 122], [142, 15, 69]], hexMax: 1.05, line: '#FFFFFF'
};

/* 화면끼리 서로 부를 함수를 등록해 두는 곳 (순환 import 방지)
   예) app.go('result'), app.renderSum() */
export const app = {};
