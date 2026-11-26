/* =========================================================
   result.js — 3. 검증 결과 (최종 시안 v8 · 11/17)

   레이아웃(11/19): ① 핵심 결과(예상 관람객 + 80% 범위 + 목표 달성 수치)
            → ② 종합 판단 · 추천(AI 종합 판단 → AI 추천 일정 · 주차별 관람객 · 지역별 관람객 분포)
            → ③ 상세 분석(관람객 구성 · 시작 시기 · 요일 · 기간 · 인터뷰 · 영향 요인) → 유의사항
   ★ '프로그램 포함/미포함' 비교 값(baseline 등)은 응답에 있어도 화면에 표시하지 않습니다 (데이터·계산은 그대로).
   ★ AI의 판정 라벨(순위 신뢰 가능 · 우세 가능성 · 차이 불확실 · 판단 보류)은 표시하지 않습니다. 출처 라벨(시뮬레이터 예측 · LG U+ 데이터)은 유지.
   ★ 숫자는 서버 값 그대로. 화면에서 계산하는 것은 막대·점 위치, 같은 표의 비율 합(주말 비중·성별×연령 묶음)뿐입니다.
   ★ 공식 예측 범위와 AI 참고 범위(ai_insights.blocks.uncertainty)를 섞지 않습니다. AI 참고 범위는 항상 '일정별 미검증' 표시.
   ★ 백엔드가 보류한 블록은 카드 자리는 그대로 두고 '현재 미지원'과 사유만 표시합니다 (0이나 예시로 채우지 않음).
   ★ 카드 '자세히'는 상세 창(모달)을 엽니다.
   ========================================================= */
import { $, reduce, fmtN, fmtD, parseD, lab, store, app } from '../core.js';
import { getResult, getStatus } from '../api.js';
import { errText, errCode, UNSUPPORTED_CODES } from '../errors.js';
import { FIELD_L, REASON_L as IN_REASON, APPLY_L } from './input.js';
import { normalizeResult, terms, weekLabel, opDayCount, AVAIL_KO } from '../result-normalize.js';
import { SEOUL_GU } from '../data_seoul_gu.js';

const esc = v => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const nz = v => typeof v === 'number' && Number.isFinite(v);
const sgn = v => v > 0 ? '+' : v < 0 ? '−' : '±';
const pct1 = v => `${sgn(v)}${Math.abs(v).toFixed(1).replace(/\.0$/, '')}%`;
const ppl = v => `${sgn(v)}${fmtN(Math.abs(v))}명`;
const N0 = v => nz(v) ? fmtN(v) : '—';
const K = v => !nz(v) ? '—' : Math.abs(v) >= 10000 ? `${(v / 10000).toFixed(Math.abs(v) >= 1e6 ? 0 : 1).replace(/\.0$/, '')}만` : fmtN(v);
const pctTxt = v => nz(v) ? `${(+v).toFixed(1).replace(/\.0$/, '')}%` : '—';
const md = s => { if (!s) return '—'; const d = parseD(s); return isNaN(d) ? '—' : `${d.getMonth() + 1}.${d.getDate()}`; };
const mdKo = s => { if (!s) return '—'; const d = parseD(s); return isNaN(d) ? '—' : `${d.getMonth() + 1}월 ${d.getDate()}일`; };
const ARW = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 17L17 7M9 7h8v8"/></svg>';
const more = (id, label = '자세히 보기') => `<button type="button" class="more4" data-m="${id}">${label}${ARW}</button>`;

/* 이유 코드 → 쉬운 말 */
const WHY = {
  ...IN_REASON,
  BASELINE_UNAVAILABLE: '비교 예측이 제공되지 않았습니다',
  ZERO_BASELINE: '비교 예측이 0이라 비율을 계산하지 않습니다',
  MOCK_INTERVAL_NOT_VALIDATED: '연동 시험이라 예측 범위가 없습니다',
  PERIOD_INTERVAL_NOT_CALIBRATED: '기간 합계의 예측 범위는 아직 보정되지 않았습니다',
  INTERVAL_NOT_VALIDATED: '예측 범위가 아직 검증되지 않았습니다',
  INTERVAL_NOT_VALIDATED_FOR_SCHEDULE: '이 일정의 공식 범위는 아직 제공하지 않습니다',
  WEEKLY_INTERVAL_UNAVAILABLE: '주차별 예측 범위는 제공되지 않습니다',
  REQUEST_OPERATING_DAYS_ONLY: '운영 기간 중 문을 여는 날의 관람객만 더했습니다',
  FULL_SOURCE_WEEKS_NOT_EXACT_EVENT_DAYS: '행사 날짜만이 아니라 원천 주차 전체를 더한 값입니다',
  PYTHON_PERCENT_NOT_PROVIDED_OR_NONFINITE: 'AI가 증감률을 제공하지 않았습니다',
  MOCK_NOT_EVALUATED: '연동 시험이라 모델 평가가 없습니다',
  MOCK_ONLY: '연동 시험용 가상 수치',
  REFERENCE_DATA_UNAVAILABLE: '과거 참고 통계가 아직 없습니다',
  NO_REAL_OBSERVATIONS: '실제 관측 자료 없음 (연동 시험)',
  NOT_MODEL_VALIDATED: '아직 검증되지 않아 예측에 쓰지 않음',
  MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED: '모델 정확도가 독립적으로 검증되지 않았습니다'
};
const why = c => c ? (WHY[c] || c) : '';
const CHECK_KO = {
  OPERATING_DAYS: '운영일 수',
  SCHEDULE_OVERLAP: '같은 기간에 열리는 다른 전시·행사',
  CROWDING: '예상 혼잡도 (과거 수준 이내인지)',
  HOLIDAYS: '기간 중 공휴일 (공휴일 관람객은 실제보다 적게 계산되는 경향이 있습니다)',
  DISTRICT_EVENTS: '주변 지역 문화행사',
  FACILITY_EVENTS: '시설 내 다른 일정',
  BLOCKBUSTER_POTENTIAL: '흥행 가능성 높음: 비슷한 성격의 과거 전시 대부분이 예상의 2배 이상 관람객을 모았습니다'
};
const checkTxt = c => CHECK_KO[c] || '기타 점검 항목';
const codeLike = t => /^[A-Z0-9_]{6,}$/.test(String(t || ''));
const LEVEL = { OK: ['문제없음', 'ok'], INFO: ['참고', 'gr'], WARN: ['주의', 'yl'] };
/* AI 판정 라벨(reliability: 순위 신뢰 가능 · 우세 가능성 · 차이 불확실 등)은 화면에 표시하지 않음 (11/19). 응답 필드는 그대로 둠 */
const reli = () => '';
/* 추천 후보 날짜: 오늘보다 앞이면 '지난 날짜' (신청할 수 없는 참고 계산). AI 날짜는 바꾸지 않음 */
const todayKey = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`; };
const isPast = s => typeof s === 'string' && s.slice(0, 10) < todayKey();
const pastTag = t => isPast(t?.start_date) ? '<span class="tag4 gr">지난 날짜</span>' : '';
/* 11/26 문구 정리: 카드·상세 창마다 붙던 '참고 추정 · 미검증' 배지는 없애고, 대신 숫자의 기준(이 전시 / 시설 전체)을 표시.
   정확도 안내는 맨 아래 '결과를 볼 때 알아 두세요' 한 곳에서만 */
const UNV = '';
const AIREF = '';
const BASIS = { exh: '이 전시 기준', fac: '시설 전체 기준', tgt: '목표 연령대 기준', pct: '비율' };
const basisTag = k => BASIS[k] ? `<span class="tag4 gr">${BASIS[k]}</span>` : '';
const FEAT_L = { fee: '요금', target_audience: '타깃', indoor_outdoor: '실내·야외', fee_krw: '요금 금액', SEARCH_TREND: '검색 트렌드', FEE: '요금' };
const METRIC_L = { audience: '과거 방문객 구성', dwell: '과거 체류 구성', weekly_interval: '주차별 예측 범위', period_interval: '기간 합계 예측 범위', validation_metrics: '모델 검증 지표' };
const SUFF = { HIGH: '높음', MEDIUM: '보통', LOW: '낮음', UNKNOWN: '평가 전' };
const COND_L = { EVENT_TYPE: '기획안 유형', SEASON: '계절', WEEKEND_EVENING: '주말 저녁', FACILITY: '시설', FEE_TYPE: '요금', FACILITY_TYPE: '시설 유형', DURATION: '행사 기간', OPERATING_DAYS: '운영 요일' };
const SEASON = m => m >= 2 && m <= 4 ? '봄' : m >= 5 && m <= 7 ? '여름' : m >= 8 && m <= 10 ? '가을' : '겨울';

/* ---------- 공통 ---------- */
const EMPTY_IC = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 19h16M7 15V9M12 15V5M17 15v-3"/><path d="M3 3l18 18"/></svg>';
const empty = (title, reason) => `<div class="empty-state" role="note">${EMPTY_IC}<b>${esc(title)}</b><span>${esc(reason || '')}</span></div>`;
function safe(fn, boxId, title) {
  try { fn(); }
  catch (e) { console.error('[result] ' + (title || fn.name), e); const b = boxId && document.getElementById(boxId); if (b) b.innerHTML = empty(`${title || '이 영역'}을 표시하지 못했습니다`, '결과 형식 일부를 읽지 못했습니다. 다른 결과는 그대로 확인할 수 있습니다.'); }
}
/* 카드 틀: 데이터가 없으면 같은 자리에 '현재 미지원' + 사유 */
/* sub: 이 카드가 무엇을 알려 주는지 한 줄 (제목 아래) */
const card = (id, title, body, { right = '', cls = '', sub = '' } = {}) => `<article class="c4 ${cls}" id="${id}"><div class="c4-h"><span>${title}</span><span class="c4-r">${right}</span></div>${sub ? `<p class="c4-d">${sub}</p>` : ''}${body}</article>`;
const naBody = key => `<div class="na4box"><span class="tag4 na">현재 미지원</span><span>${esc(AVAIL_KO[V.avail[key]] || (V.avail[key] ? V.avail[key] : AVAIL_KO.NOT_IN_THIS_RESULT))}</span></div>`;

/* =========================================================
   진입: 결과 불러오기 (P08)
   ========================================================= */
let R = null, NOTE = null, KIND = null, TM = terms(null), V = null, loadId = 0;
let HEAD_INFO = null;   // 입력 해석 줄: 맨 아래 '결과 안내 및 유의사항'에 표시
export async function enterResult() {
  const my = ++loadId, id = app.simulationId || store.get()?.simulation_id;
  $('resLoad').hidden = false; $('resErr').hidden = true; $('resBody').hidden = true; $('rnav').innerHTML = '';
  syncMode();
  try {
    const raw = await getResult(id);
    if (my !== loadId) return;
    const N = normalizeResult(raw);
    if (!N.ok) {   /* 모르는 버전·깨진 모양 → 화면을 멈추지 않고 안내 (F1·F8) */
      console.warn('[result] 결과 형식 거부', N.version, N.reason, N.error || '');
      $('resLoad').hidden = true; $('resErr').hidden = false;
      $('resErrT').textContent = '이 결과는 화면에 표시할 수 없습니다.';
      $('resErrD').innerHTML = `${esc(N.reason)}<br><small>contract_version: ${esc(N.version ?? '없음')}</small>`;
      $('resRetry').hidden = true; $('resNew').focus(); return;
    }
    R = N.R; NOTE = N.notices; KIND = N.kind; TM = terms(R); V = view(R);
    if (R.data_mode) { const ev = new CustomEvent('whatif:datamode', { detail: R.data_mode }); ev.demo = KIND === 'local'; dispatchEvent(ev); }
    syncMode();
  } catch (e) {
    if (my !== loadId) return;
    if (e.code === 'RESULT_NOT_READY') { store.patch({ done: false }); return app.go('sim'); }
    if (e.code === 'SIMULATION_NOT_FOUND') store.clear();
    let cause = e;
    if (e.code === 'SIMULATION_FAILED' && id) {
      try { const st = await getStatus(id); if (my !== loadId) return; if (st.error) cause = { ...st.error, http: e }; }
      catch { /* 원인을 못 가져와도 500 그대로 표시 */ }
    }
    $('resLoad').hidden = true; $('resErr').hidden = false;
    const [t, d] = errText(cause), unsup = UNSUPPORTED_CODES.includes(cause.code);
    $('resErrT').textContent = e.code === 'SIMULATION_FAILED' ? '분석에 실패해 결과가 없습니다.' : unsup ? `예측 지원 범위 밖입니다 · ${t}` : t;
    $('resErrD').innerHTML = `${esc(d)}<br><small>${esc(errCode(cause))}${cause.http ? ` · 결과 조회 ${esc(errCode(cause.http))}` : ''}</small>`;
    $('resRetry').hidden = !(/^NETWORK|^CORS|^HTTP_5|INVALID_RESPONSE/.test(e.code || '') || e.code === 'INTERNAL_ERROR');
    ($('resRetry').hidden ? $('resNew') : $('resRetry')).focus(); return;
  }
  $('resLoad').hidden = true; $('resBody').hidden = false;
  safe(renderHead, 'resWarn', '머리말');
  safe(renderHero, 's-sum', '중요 요약');
  safe(renderJudge, 'judgeTop', 'AI 종합 판단 · 지역 카드');
  safe(renderMore, 'moreGrid', '더 살펴보기');
  safe(renderNote, 'limits', '해석 주의');
  safe(renderRail, null, '섹션 이동');
  requestAnimationFrame(fitFirstScreen);
}
/* 11/19 첫 화면 = 핵심 결과 + AI 종합 판단 · 지역 카드까지. 남는 높이만큼 두 카드를 세로로 늘려 '상세 분석'이 첫 화면에 보이지 않게 함 (넓은 화면만) */
function fitFirstScreen() {
  const el = document.getElementById('judgeTop'), hero = document.getElementById('s-sum');
  if (!el || !hero) return;
  el.style.minHeight = hero.style.minHeight = '';
  if (window.innerWidth < 1181 || document.getElementById('resBody')?.hidden) return;
  const top = el.getBoundingClientRect().top + window.scrollY;
  const extra = Math.min(window.innerHeight - top - 24 - el.offsetHeight, 420);   // 화면 아래 여백 24px, 지나치게 늘리지 않음
  if (extra <= 0) return;
  /* 남는 높이를 핵심 결과 40% · 판단/지역 카드 60%로 나눠 한쪽만 휑하지 않게 */
  const h = Math.round(extra * 0.4);
  hero.style.minHeight = hero.offsetHeight + h + 'px';
  el.style.minHeight = el.offsetHeight + (extra - h) + 'px';
}
let fitT; window.addEventListener('resize', () => { clearTimeout(fitT); fitT = setTimeout(fitFirstScreen, 120); });
export function leaveResult() { loadId++; closeModal(); tipEl && tipEl.classList.remove('on'); }
function syncMode() {   /* 상단 연결 상태 표시를 결과 화면 머리에도 */
  const src = $('modeTxt'), pill = $('r4Mode');
  if (src && pill) { pill.querySelector('span').textContent = src.textContent; pill.hidden = !!$('modePill')?.hidden || !src.textContent; pill.classList.toggle('real', $('modePill')?.classList.contains('real')); }
}
addEventListener('whatif:datamode', () => setTimeout(syncMode));
$('resRetry').onclick = () => enterResult();
$('resNew').onclick = () => app.newInput();
$('resAgain').onclick = () => app.newInput();                          // 빈 입력 화면
$('sideHome').onclick = e => { e.preventDefault(); app.go('intro'); };
document.querySelector('.stp4m [data-go="build"]').onclick = () => app.editInput();

/* ---------- R → 화면용 값 ---------- */
const PROVIDABLE = ['uncertainty', 'explain', 'sensitivity', 'checks', 'weekday_contribution', 'best_windows', 'duration_options'];
const EXTRA = ['goal_probability', 'segments', 'simulation.target_audience', 'simulation.lgu_insights', 'recommended_plan', 'decision_card', 'interview', 'notices'];
function view(R) {
  const P = R.period_summary || {}, cmp = R.comparison || {}, ins = R.insights || null, b = ins?.blocks || {};
  const avail = {};
  if (ins) Object.assign(avail, ins.availability || {});
  else [...PROVIDABLE, ...EXTRA].forEach(k => avail[k] = 'NOT_IN_THIS_RESULT');
  const has = k => !!b[k] && (avail[k] ? avail[k] === 'PROVIDED_ALLOWLISTED_FIELDS_ONLY' : true);
  const unc = has('uncertainty') && Array.isArray(b.uncertainty?.with_program_80) && b.uncertainty.with_program_80.length === 2 && b.uncertainty.with_program_80.every(nz) ? b.uncertainty : null;
  const weeks = (R.weekly_predictions || []).map((w, i) => ({
    i, label: weekLabel(w.week), start: w.week?.start_date, end: w.week?.end_date, days: opDayCount(w.week),
    b: nz(w.baseline) ? w.baseline : null, a: nz(w.with_program?.estimate) ? w.with_program.estimate : null,
    pc: nz(w.comparison?.percent_change) ? w.comparison.percent_change : null
  }));
  return {
    B: nz(P.baseline_total) ? P.baseline_total : null, A: nz(P.with_program_total) ? P.with_program_total : null,
    d: nz(cmp.absolute_change) ? cmp.absolute_change : null, pc: nz(cmp.percent_change) ? cmp.percent_change : null, pcWhy: cmp.reason_code,
    lo: nz(P.lower) ? P.lower : null, hi: nz(P.upper) ? P.upper : null, loWhy: P.interval_reason_code,
    PP: nz(P.program_participants) ? P.program_participants : null,   // 기획안 참여 예상 인원 (백엔드 prediction.period_reported.program_participants)
    unc, weeks, P,
    blk: (...ks) => { for (const k of ks) if (has(k)) return b[k]; return null; }, avail
  };
}
const G = () => V.blk('goal_probability');
/* v5.1 흥행 시나리오: '흥행 잠재력 높음' 점검 항목에 붙은 참여 예측 × 배수 (예상 숫자는 그대로) */
const POT = () => (V.blk('checks')?.items || []).find(i => i.code === 'BLOCKBUSTER_POTENTIAL' && nz(i.scenario_participants) && nz(i.scenario_multiplier)) || null;
/* 시작 시기 비교 기준값(best_windows.objective): with_program=예상 관람객 · target=목표층 참고 인원 · delta=AI 내부 비교값(현재 입력 화면에서는 요청되지 않음) */
const OBJ_UNIT = bw => bw?.objective === 'target' ? '목표 연령대 인원' : bw?.objective === 'delta' ? '비교 기준값' : bw?.objective === 'program_participants' ? '이 전시 관람객' : '시설 전체 방문객';
const OBJ_BASIS = bw => bw?.objective === 'target' ? 'tgt' : bw?.objective === 'program_participants' ? 'exh' : bw?.objective === 'delta' ? '' : 'fac';
const DU_BASIS = du => du?.what === '목표층 인원' ? 'tgt' : du?.what === '전시 참여자' ? 'exh' : 'fac';
const DU_UNIT = du => ({ tgt: '목표 연령대 인원', exh: '이 전시 관람객', fac: '시설 전체 방문객' })[DU_BASIS(du)];
const goalWhat = g => String(g?.what || '').replace(/^목표\s+/, '').replace('목표층 인원', '목표 연령대 방문객') || '방문객';
const RP = () => { const r = V.blk('recommended_plan'); return r && r.status !== 'NOT_AVAILABLE' ? r : null; };
const LG = () => V.blk('simulation.lgu_insights', 'lgu_insights');

/* ---------- 머리말 + 입력 해석 줄 (+ 미승인 · 반올림 · Mock 안내) ---------- */
function renderHead() {
  const sc = R.plan?.scenario || {}, f = R.plan?.facility || {}, os = sc.operating_schedule || {};
  const closedW = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'].filter(d => os.days_of_week && !os.days_of_week.includes(d)).map(d => lab('days_of_week', d).replace('요일', ''));
  const closedD = (os.closed_dates || []).map(d => md(d).replace('.', '/'));
  const ops = R.period_summary?.operating_day_count ?? R.plan?.operating_day_count;
  const g = G();
  const off = [closedW.length && `매주 ${closedW.join('·')}`, ...closedD].filter(Boolean).join('·');
  $('rName').textContent = sc.program_name || '이름 없는 프로젝트';
  /* 서버가 돌려준 기획안(plan.scenario) 기준으로 입력 조건 표시: 목표층·요금 포함 (UI-013) */
  const ta0 = sc.target_audience, tAges = (ta0?.age_groups || []).map(x => lab('age_groups', x)).join('·'), tGen = ta0?.gender && ta0.gender !== 'ALL' ? lab('genders', ta0.gender) : '';
  const fe = sc.fee, feeT = !fe ? '' : fe.fee_type === 'FREE' ? '무료' : nz(fe.adult_fee_krw) ? `성인 ${fmtN(fe.adult_fee_krw)}원` : '';
  $('rMeta').textContent = [f.name, sc.start_date && `${fmtD(parseD(sc.start_date))} ~ ${md(sc.end_date)}`, nz(ops) && `운영 ${ops}일`, off && `${off} 휴관`, (tAges || tGen) && `목표 연령대 ${[tAges, tGen].filter(Boolean).join(' ')}`, feeT && `요금 ${feeT}`, g && nz(g.goal) && `목표 ${fmtN(g.goal)}명`].filter(Boolean).join(' · ');

  /* 입력 해석: AI notices가 오면 그대로, 없으면 이번 계산에 쓴 입력만 확인용으로 */
  const nt = V.blk('notices');
  let chips, label;
  if (Array.isArray(nt) && nt.length) { label = '입력 해석'; chips = nt.map(x => typeof x === 'string' ? x : x.message || x.code); }
  else {
    label = '입력 확인';
    const ta = sc.target_audience, ages = (ta?.age_groups || []).map(a => lab('age_groups', a)).join('·'), gen = ta?.gender && ta.gender !== 'ALL' ? lab('genders', ta.gender) : '';
    chips = [f.name, closedD.length && `${closedD.join('·')} 휴관 반영`, (ages || gen) && `목표층: ${[ages, gen].filter(Boolean).join(' ')}`].filter(Boolean);
  }
  /* 상단에는 결과를 완전히 다르게 읽어야 하는 상태(연동 시험 · 기본 모델 대체)만 둡니다.
     입력 해석 · 데모 실행 상태 · 반올림 차이는 맨 아래 '결과 안내 및 유의사항'으로 옮겼습니다 (UI-003). */
  const notes = [];
  if (R.data_mode === 'MOCK') notes.push(`<span class="wb mock">연동 시험</span><span>Mock 결과입니다. 숫자는 계약 확인용 고정값이며 모델 예측이 아닙니다.</span>`);
  if (R.status === 'FALLBACK') notes.push(`<span class="wb">기본 모델</span><span>선택 모델 대신 검증된 기본 모델(${esc(R.executed_model_version)})로 계산했습니다. ${esc(why(R.fallback_reason_code))}</span>`);
  HEAD_INFO = chips.length ? { label, chips } : null;
  $('resWarn').hidden = !notes.length;
  $('resWarn').innerHTML = notes.map(n => `<p>${n}</p>`).join('');
}

/* =========================================================
   중요 요약: 예상 관람객 + 80% 범위 · 목표 달성 수치
   ========================================================= */
function rangeSVG(lo, hi, mid, { dashed, w = 560 } = {}) {
  const pad = 8, min = Math.min(lo, mid) * 0.82, max = Math.max(hi, mid) * 1.08, X = v => pad + (v - min) / (max - min || 1) * (w - pad * 2);
  return `<svg viewBox="0 0 ${w} 104" width="100%" class="rng4" role="img" aria-label="예상 범위 ${fmtN(lo)}~${fmtN(hi)}명, 예상 ${fmtN(mid)}명">
    <defs></defs>
    <rect x="${pad}" y="44" width="${w - pad * 2}" height="30" rx="15" fill="#F1F0F5"/>
    <rect x="${X(lo)}" y="44" width="${Math.max(6, X(hi) - X(lo))}" height="30" rx="15" fill="#F7B4D6" opacity="${dashed ? .85 : 1}"/>
    <circle cx="${X(mid)}" cy="59" r="12" fill="#E6007E" stroke="#fff" stroke-width="4"/>
    <text x="${X(lo)}" y="30" font-size="15" font-weight="700" fill="#E6007E" text-anchor="${X(lo) < 60 ? 'start' : 'middle'}">${fmtN(lo)}</text>
    <text x="${X(hi)}" y="30" font-size="15" font-weight="700" fill="#E6007E" text-anchor="${X(hi) > w - 60 ? 'end' : 'middle'}">${fmtN(hi)}</text>
    <text x="${X(mid)}" y="100" font-size="15" font-weight="800" fill="#0F172A" text-anchor="middle">${fmtN(mid)}명</text></svg>`;
}
function ring(p, size = 132, label = '목표 달성 가능성') {
  const r = 52, c = 2 * Math.PI * r;
  return `<svg viewBox="0 0 132 132" width="${size}" height="${size}" role="img" aria-label="${label} ${p}%">
    <circle cx="66" cy="66" r="${r}" fill="#fff" stroke="#F3EEF7" stroke-width="14"/>
    <circle cx="66" cy="66" r="${r}" fill="none" stroke="#E6007E" stroke-width="14" stroke-linecap="round" stroke-dasharray="${(c * p / 100).toFixed(1)} ${c.toFixed(1)}" transform="rotate(-90 66 66)"/>
    <text x="66" y="77" text-anchor="middle" font-size="30" font-weight="800" fill="#0F172A">${p}%</text></svg>`;
}
function renderHero() {
  /* 11/26: PM이 가장 먼저 묻는 '이 전시는 몇 명?'을 큰 글씨로. 시설 전체 방문객은 바로 아래 한 줄로 (값은 서버 그대로) */
  const { A, lo, hi, unc } = V, sc = R.plan?.scenario || {}, st = sc.start_date ? parseD(sc.start_date) : null, fac = R.plan?.facility?.name || '시설';
  const ops = R.period_summary?.operating_day_count ?? R.plan?.operating_day_count;
  const chips = [st && !isNaN(st) && `${SEASON(st.getMonth())} 시즌`, nz(ops) && `운영 ${ops}일`, R.data_mode === 'MOCK' && '예시 데이터'];
  const PP = V.PP, two = nz(PP) && nz(A) && Math.round(PP) !== Math.round(A);
  const main = nz(PP) ? PP : A;
  const head = !nz(main) ? '예상 관람객을<br>받지 못했습니다.'
    : nz(PP) ? `이 전시는 약 <em><span id="heroN">${fmtN(main)}</span>명</em>이<br>관람할 것으로 보입니다.`
    : `운영 기간 동안 약 <em><span id="heroN">${fmtN(main)}</span>명</em>이<br>방문할 것으로 보입니다.`;
  const [rl, rh] = nz(lo) && nz(hi) ? [lo, hi] : unc ? unc.with_program_80 : [null, null];
  const facLine = two ? `<p class="h4-pp">같은 기간 ${esc(fac)} 전체 방문객은 <b>약 ${fmtN(A)}명</b>입니다.</p>` : '';
  const line = nz(rl) && nz(rh) ? `<p class="h4-line">${two ? '시설 전체 방문객은 ' : ''}보통 <b>${fmtN(rl)} ~ ${fmtN(rh)}명</b> 사이로 예상됩니다.</p>` : '';
  const rngK = `${two ? '시설 전체 방문객' : '예상 관람객'} 예상 범위 <small class="hr4-s">10번 중 8번은 이 범위 안에 듭니다</small>`;
  const rng = nz(rl) && nz(rh) && nz(A) ? `<div class="hr4-k">${rngK}</div>${rangeSVG(rl, rh, A, { dashed: !(nz(lo) && nz(hi)) })}`
    : `<div class="hr4-k">${two ? '시설 전체 방문객' : '예상 관람객'} 예상 범위</div><div class="norng4"><b>범위 정보 없음</b><span>${esc(why(V.loWhy) || '이번 결과에는 예상 범위가 없습니다')}</span></div>`;
  const g = G();
  const low = g && nz(g.probability_pct) ? `<div class="hgoal4"><div><b>목표 달성 가능성</b><span>${esc(goalWhat(g))} ${N0(g.goal)}명 목표 · 예상 ${N0(g.predicted)}명</span><small class="hgoal4-n">과거 데이터로 계산한 가능성이며, 달성을 보장하지 않습니다.</small></div>${ring(Math.max(0, Math.min(100, Math.round(g.probability_pct))))}</div>` : '';
  const pot = nz(PP) && POT() ? `<p class="h4-pp2"><span class="tag4 vio">흥행 시</span>크게 흥행하면 최대 약 <b>${fmtN(POT().scenario_participants)}명</b>까지 늘 수 있습니다 <small>(비슷한 과거 전시 기준 ${POT().scenario_multiplier}배)</small></p>` : '';
  $('s-sum').innerHTML = `<div class="h4-l"><div class="hchips4">${chips.filter(Boolean).map(c => `<span class="hchip4">${esc(c)}</span>`).join('')}</div>
      <h1 id="heroH">${head}</h1>${facLine}${line}${pot}${more('total')}</div>
    <div class="h4-r">${rng}${low ? `<hr>${low}` : ''}</div>`;
  if (nz(main) && !reduce) { const el = $('heroN'), t0 = performance.now(); const stp = t => { const k = Math.min(1, (t - t0) / 1400); el.textContent = fmtN(main * (1 - Math.pow(1 - k, 3))); if (k < 1) requestAnimationFrame(stp); }; requestAnimationFrame(stp); }
}

/* =========================================================
   종합 판단 · 추천: AI 종합 판단(맨 위, 전체 폭) → AI 추천 일정 · 주차별 관람객 · 지역별 관람객 분포
   지역 카드 크기는 예전 요약 줄과 같게 유지 (row4 3:4:5)
   ========================================================= */
/* 판단 블록이 있을 때만 맨 위에. 없으면('현재 미지원') 상단을 비우지 않도록 상세 분석 맨 아래로 */
const hasDecision = () => !!V.blk('decision_card')?.rows?.length;
/* 11/19 확정 배치
   ② 종합 판단 줄: [AI 종합 판단(질문 4개, 2×2)] [지역별 관람객 분포(지도, 기존 폭 5/12)]
   ③ 상세 분석: 관객·시작 시기 / 요일·기간 / [AI 추천 일정 + 주차별 관람객] · 영향 요인 / 가상인터뷰(전체 폭)
   종합 판단 블록이 없으면: 위 줄 왼쪽에 추천 일정 + 주차별을 두고, '현재 미지원' 판단 카드는 맨 아래로 (빈 칸 방지) */
const pairRecWeek = () => `<div class="pair4">${recCard()}${weekCard()}</div>`;
const weekCard = () => card('c-week', '주차별 관람객', weeklySVG(V.weeks, true), { right: basisTag('fac') + more('weekly'), sub: '운영 기간 중 어느 주에 가장 붐비는지' });
function renderJudge() {
  /* 11/26: 왼쪽은 항상 '운영 제안'(없으면 한 줄 안내). 추천 일정·주차별은 아래 묶음에서 한 번만 */
  $('judgeTop').innerHTML = `<div class="jl4">${decisionCard()}</div><div class="jr4">${regionCard()}</div>`;
}
function recCard() {
  const rp = RP(), bw = V.blk('best_windows'), top = bw?.top?.[0];
  if (rp?.recommended_plan) {
    const rec = rp.result?.recommended || {}, gp = rec.goal_probability_pct;
    return `<article class="c4 grad" id="c-rec"><div class="c4-h"><span>추천 일정</span>${more('plan', '비교 보기')}</div>
      <p class="rec-t">${isPast(rp.recommended_plan.start_date) ? `${mdKo(rp.recommended_plan.start_date)} 시작<br>(지난 날짜)` : `${mdKo(rp.recommended_plan.start_date)} 시작<br>${esc(String(rp.verdict || '').replace(/^(\d+)개 항목 조정 권장$/, '지금 일정에서 $1가지 조정'))}`}</p>
      <div class="rec-box"><small>${nz(gp) ? '시설 전체 방문객 · 목표 달성 가능성' : '시설 전체 방문객'}</small><b>${N0(rec.visitors ?? rec.with_program_visitors)}${nz(gp) ? ` · ${gp}%` : '명'}</b></div>
      <p class="rec-f">${isPast(rp.recommended_plan.start_date) ? '이미 지난 날짜입니다. ' : ''}추천 일정은 입력 내용에 자동 적용되지 않습니다.</p></article>`;
  }
  if (top) return `<article class="c4 grad" id="c-rec"><div class="c4-h"><span>추천 일정</span>${more('windows', '비교 보기')}</div>
      <p class="rec-t">${nz(top.vs_current_pct) && top.vs_current_pct <= 0 ? '지금 일정이<br>가장 좋습니다' : isPast(top.start_date) ? `${mdKo(top.start_date)} 시작<br>(지난 날짜)` : `${mdKo(top.start_date)} 시작이<br>가장 많이 옵니다`}</p>
      <div class="rec-box"><small>${OBJ_UNIT(bw)} · 지금 일정 대비</small><b>${N0(top.objective_value ?? top.with_program_visitors)} · ${nz(top.vs_current_pct) ? pct1(top.vs_current_pct) : '—'}</b></div>
      <p class="rec-f">${isPast(top.start_date) ? '이미 지난 날짜입니다. ' : ''}추천 일정은 입력 내용에 자동 적용되지 않습니다.</p></article>`;
  return `<article class="c4 grad dim" id="c-rec"><div class="c4-h"><span>추천 일정</span></div><p class="rec-t">추천 일정<br>정보 없음</p><p class="rec-f">${esc(AVAIL_KO[V.avail.recommended_plan] || AVAIL_KO.NOT_IN_THIS_RESULT)}</p></article>`;
}
function weeklySVG(W, compact) {
  const pts = W.filter(w => nz(w.a));
  if (!pts.length) return empty('주차별 예측이 없습니다', '');
  const w = compact ? 400 : 560, h = compact ? 230 : 260, L = 16, Rr = 16, T = 58, Bm = 30, n = W.length;
  const max = Math.max(...W.map(x => x.a ?? 0)) * 1.12 || 1, min = compact ? Math.min(...pts.map(x => x.a)) * 0.6 : 0;
  const X = i => n === 1 ? w / 2 : L + i * (w - L - Rr) / (n - 1), Y = v => T + (h - T - Bm) * (1 - (v - min) / (max - min || 1));
  const line = key => W.map((x, i) => nz(x[key]) ? `${X(i).toFixed(1)},${Y(x[key]).toFixed(1)}` : null).filter(Boolean);
  const la = line('a');
  let g = '';
  [0.33, 0.66, 1].forEach(t => g += `<line x1="${L}" x2="${w - Rr}" y1="${T + (h - T - Bm) * (1 - t)}" y2="${T + (h - T - Bm) * (1 - t)}" stroke="#F3F2F6"/>`);
  /* 상세 창(선 그래프)은 그라데이션 없이 단색 · 연한 면 (UI-011) */
  if (n > 1 && la.length > 1) g += `<polygon points="${X(0)},${h - Bm} ${la.join(' ')} ${X(n - 1)},${h - Bm}" fill="rgba(230,0,126,.06)"/>`;
  if (la.length > 1) g += `<polyline points="${la.join(' ')}" fill="none" stroke="#E6007E" stroke-width="${compact ? 3 : 2.5}" stroke-linejoin="round"/>`;
  const pk = W.reduce((m, x, i) => nz(x.a) && (m < 0 || x.a > W[m].a) ? i : m, -1);
  W.forEach((x, i) => { if (nz(x.a) && (i === pk || !compact || n === 1)) g += `<circle cx="${X(i)}" cy="${Y(x.a)}" r="${i === pk ? 6 : 4}" fill="#fff" stroke="#E6007E" stroke-width="2.5"><title>${x.label} ${fmtN(x.a)}명</title></circle>`; });
  if (pk >= 0) { const x = Math.min(Math.max(X(pk), 64), w - 64), y = Math.max(4, Y(W[pk].a) - 48); g += `<rect x="${x - 60}" y="${y}" width="120" height="36" rx="6" fill="#fff" stroke="#ECEBF1"/><text x="${x}" y="${y + 16}" font-size="12.5" font-weight="800" fill="#0F172A" text-anchor="middle">${fmtN(W[pk].a)}명</text><text x="${x}" y="${y + 29}" font-size="10.5" fill="#64748B" text-anchor="middle">${esc(W[pk].label)} · 가장 붐빔</text>`; }
  const step = Math.ceil(n / 8);
  W.forEach((x, i) => { if ((i % step === 0 && (i === n - 1 || n - 1 - i >= step)) || i === n - 1) g += `<text x="${X(i)}" y="${h - 8}" font-size="11.5" fill="#94A3B8" text-anchor="${i === 0 && n > 1 ? 'start' : i === n - 1 && n > 1 ? 'end' : 'middle'}">${i + 1}주</text>`; });
  return `<svg viewBox="0 0 ${w} ${h}" width="100%" role="img" aria-label="주차별 예상 관람객: ${W.map(x => `${x.label} ${nz(x.a) ? fmtN(x.a) : '없음'}명`).join(', ')}">
    <defs><linearGradient id="ar4${compact ? 'c' : ''}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#E6007E" stop-opacity=".16"/><stop offset="1" stop-color="#9B3BFF" stop-opacity="0"/></linearGradient><linearGradient id="ln4"><stop offset="0" stop-color="#E6007E"/><stop offset="1" stop-color="#9B3BFF"/></linearGradient></defs>${g}</svg>
    ${compact ? '' : `<div class="lg4"><span class="na">${KIND === 'legacy' ? '운영 주차 기준' : '시작일부터 7일 단위'}</span></div>`}`;
}

/* ---------- 어디서 오나요: 서울 점 지도 (거주 구 비율 · 홍보 공백) ---------- */
/* 서울 구 경계(통계청)를 점으로 찍은 지도: 점이 속한 구의 거주 비율만큼 진하게, 홍보 공백 구는 주황 */
const inPoly = (x, y, P) => { let c = false; for (let i = 0, j = P.length - 1; i < P.length; j = i++) { const [xi, yi] = P[i], [xj, yj] = P[j]; if ((yi > y) !== (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) c = !c; } return c; };
const GU_LIST = Object.entries(SEOUL_GU);
const guAt = (lon, lat) => { for (const [k, rings] of GU_LIST) if (rings.some(r => inPoly(lon, lat, r))) return k; return null; };
const GU_CENTER = Object.fromEntries(GU_LIST.map(([k, rings]) => { const r = rings.reduce((a, b) => a.length > b.length ? a : b); let x = 0, y = 0; r.forEach(([a, b2]) => { x += a; y += b2; }); return [k, [x / r.length, y / r.length]]; }));
let MAP_DOTS = null;
function mapDots(W, H, step) {   /* 격자 점마다 속한 구를 한 번만 계산해 둠 */
  if (MAP_DOTS) return MAP_DOTS;
  let lon0 = 180, lon1 = 0, lat0 = 90, lat1 = 0;
  GU_LIST.forEach(([, rings]) => rings.forEach(r => r.forEach(([x, y]) => { lon0 = Math.min(lon0, x); lon1 = Math.max(lon1, x); lat0 = Math.min(lat0, y); lat1 = Math.max(lat1, y); })));
  const ky = 1 / Math.cos(37.55 * Math.PI / 180), sc = Math.min((W - 8) / (lon1 - lon0), (H - 8) / ((lat1 - lat0) * ky)), ox = (W - (lon1 - lon0) * sc) / 2, oy = (H - (lat1 - lat0) * ky * sc) / 2;
  const P = (lon, lat) => [ox + (lon - lon0) * sc, oy + (lat1 - lat) * ky * sc];
  const dots = [];
  for (let y = step / 2; y < H; y += step) for (let x = step / 2; x < W; x += step) {
    const lon = lon0 + (x - ox) / sc, lat = lat1 - (y - oy) / (ky * sc), g = guAt(lon, lat); if (g) dots.push([x, y, g]);
  }
  return (MAP_DOTS = { dots, P });
}
/* 지역 이름 정리: '중구(동명 구·시도 불명)' → ['중구', '시도 불명'] · 서울 25개 구 경계에 있는 이름만 지도에 칠함 */
const distName = d => { const m = String(d || '').match(/^(.*?)\((.*)\)$/); return m ? [m[1], '지역 불명'] : [String(d || ''), '']; };
const isSeoulGu = d => !!SEOUL_GU[d];   // '중구(동명…)'처럼 시도가 불명이면 서울로 보지 않음
const shareCol = (v, mx) => `rgba(230,0,126,${(0.3 + 0.7 * v / (mx || 1)).toFixed(2)})`;
/* 지도에는 목록에 보이는 서울 구만 칠하고 순위 번호를 찍어 목록과 1:1로 맞춥니다 (UI-003B) */
function seoulMap(list, gaps, mx) {
  const W = 300, H = 250, { dots, P } = mapDots(W, H, 5.2);
  const seoul = list.filter(d => d.seoul), share = new Map(seoul.map(d => [d.district, d.share_pct]));
  const gap = new Set(gaps.filter(g => isSeoulGu(g.district)).map(g => g.district));
  const dd = dots.map(([x, y, g]) => { const v = share.get(g); const fill = nz(v) ? shareCol(v, mx) : gap.has(g) ? '#F5B544' : '#DCDAE3'; return `<circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="${nz(v) || gap.has(g) ? 2 : 1.6}" fill="${fill}"/>`; }).join('');
  const pins = seoul.map(d => { const [x, y] = P(...GU_CENTER[d.district]); return `<g><circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="8.5" fill="#fff" stroke="#E6007E" stroke-width="2"/><text x="${x.toFixed(1)}" y="${(y + 3.6).toFixed(1)}" font-size="10" font-weight="800" fill="#B8006A" text-anchor="middle">${d.rank}</text><title>${d.rank}위 ${d.district} ${pctTxt(d.share_pct)}</title></g>`; }).join('');
  return `<svg viewBox="0 0 ${W} ${H}" width="100%" role="img" aria-label="서울 구별 거주 비율 지도: ${seoul.map(d => `${d.rank}위 ${d.district} ${pctTxt(d.share_pct)}`).join(', ') || '서울 구 없음'}">${dd}${pins}</svg>`;
}
function regionCard() {
  const lg = LG();
  if (!lg) return card('c-reg', '관람객 거주 지역', naBody('simulation.lgu_insights'));
  const c = lg.catchment || {}, top = c.top_districts || [], gaps = lg.promotion_gaps?.under_reached || [], sq = lg.signal_quality?.level;
  const list = top.slice(0, 5).map((d, i) => ({ ...d, rank: i + 1, seoul: isSeoulGu(d.district) }));
  const mx = Math.max(...list.filter(d => d.seoul).map(d => d.share_pct || 0), 1), mxAll = Math.max(...list.map(d => d.share_pct || 0), 1);
  const rows = list.map(d => { const [nm, note] = distName(d.district);
    return `<li class="${d.seoul ? '' : 'out'}"><span class="rk">${d.rank}</span><span class="nm">${esc(nm)}${d.seoul ? '' : `<em>${note || '서울 외'}</em>`}</span><b>${pctTxt(d.share_pct)}</b><i style="width:${(d.share_pct || 0) / mxAll * 100}%;${d.seoul ? `background:${shareCol(d.share_pct || 0, mx)}` : ''}"></i></li>`; }).join('');
  const split = nz(c.seoul_share_pct) ? `<p class="rg4-s">서울 거주 <b>${pctTxt(c.seoul_share_pct)}</b>${nz(c.outside_seoul_share_pct) ? ` · 서울 밖 <b>${pctTxt(c.outside_seoul_share_pct)}</b>` : ''}</p>` : '';
  const gapSeoul = gaps.filter(g => isSeoulGu(g.district));
  return card('c-reg', '관람객 거주 지역', `${split}<div class="reg4">${top.some(d => isSeoulGu(d.district)) || gapSeoul.length ? seoulMap(list, gaps, mx) : `<div class="reg4-none">서울 자치구 자료가 없어 지도를 표시하지 않습니다</div>`}
      <ul class="rb4">${rows}</ul></div>
      <div class="rg4-lg"><span><i class="h"></i>많이 사는 지역 (숫자는 순위)</span>${gapSeoul.length ? `<span><i class="g"></i>홍보 공백(비슷한 시설보다 덜 오는 구) · ${gapSeoul.slice(0, 3).map(g => esc(g.district)).join('·')}</span>` : ''}${list.some(d => !d.seoul) ? '<span><i class="o"></i>서울 밖 지역은 목록에만 표시</span>' : ''}</div>`,
    { right: (sq ? `<span class="tag4 ${sq === 'HIGH' ? 'ok' : 'yl'}">자료 ${sq === 'HIGH' ? '충분' : '적음'}</span>` : '') + more('region'), sub: '관람객이 어디에 사는지, 홍보가 덜 닿은 곳은 어디인지' });
}

/* =========================================================
   더 살펴보기 (시안 순서: 누가·다른 시기 / 요일·기간 / 인터뷰·영향 / 판단표)
   ========================================================= */
/* 11/26 배치: 기획 담당자가 묻는 순서대로 묶음 — ① 일정을 바꾸면? ② 누가·언제 오나? ③ 관람객 반응 ④ 무엇이 영향을 줬나 */
const grp = (t, d) => ['w12', `<div class="grp4"><h3>${t}</h3><p>${d}</p></div>`];
function renderMore() {
  const cells = [
    grp('일정을 바꾸면 어떻게 달라질까요?', '시작일·운영 기간·휴관 요일을 바꿨을 때 관람객 변화를 지금 일정과 비교합니다'),
    ['w7', windowsCard()], ['w5', recCard()],
    ['w6', durationCard()], ['w6', weekdayCard()],
    grp('누가, 언제 올까요?', '예상 관람객의 성별·연령 구성과 기간 중 붐비는 시기'),
    ['w5', whoCard()], ['w7', weekCard()],
    grp('관람객은 어떻게 반응할까요?', '관람객 유형별 가상 인물에게 이 기획안을 보여 주고 물어본 결과입니다'),
    ['w12', interviewCard()],
    grp('무엇이 관람객 수에 영향을 줬나요?', '주말·공휴일·날씨·전시 자체가 관람객을 얼마나 늘리거나 줄였는지, 운영 전에 확인할 점'),
    ['w12', explainCard()]
  ];
  /* 목표층 예상 인원 카드는 메인에서 제거 (11/19) → '예상 관람객' 자세히 보기 안의 보조 정보로 */
  /* 계약 1.3 결과(연동 시험·기존 형식)에만 있는 근거 카드 */
  if (KIND === 'legacy' || KIND === 'public14') {
    if (R.data_quality) cells.push(['w6', qualityCard()]);
    if ('historical_analogs' in R) cells.push(['w6', analogCard()]);
    if (R.audience || R.dwell) cells.push(['w12', pastStatsCard()]);
  }
  $('moreGrid').innerHTML = cells.map(([w, h]) => `<div class="${w}">${h}</div>`).join('');
}

/* ---------- 누가 오나요: 성별×연령 나비 그래프 ---------- */
const AGE_ORD = ['20대 미만', '20대', '30대', '40대', '50대', '60대 이상'];
function whoCard() {
  const seg = V.blk('segments'), ta = V.blk('simulation.target_audience', 'target_audience');
  const all = (seg?.all || []).filter(s => nz(s.expected_visitor_share_pct));
  if (!all.length && !ta) return card('c-who', '예상 관람객 구성', naBody('segments'), { sub: '성별·연령대별로 어떤 관람객이 많이 올지' });
  const split = s => { const m = String(s).match(/^(.*)\s(여성|남성)$/); return m ? [m[1], m[2]] : [s, '']; };
  const top = [...all].sort((a, b) => b.expected_visitor_share_pct - a.expected_visitor_share_pct)[0];
  const ages = AGE_ORD.filter(a => all.some(s => split(s.segment)[0] === a));
  const get = (a, g) => all.find(s => split(s.segment)[0] === a && split(s.segment)[1] === g)?.expected_visitor_share_pct;
  const mx = Math.max(...all.map(s => s.expected_visitor_share_pct), 1), op = v => (0.35 + 0.65 * v / mx).toFixed(2);
  const rows = ages.map(a => { const f = get(a, '여성'), m = get(a, '남성');
    return `<div class="bf4r"><span class="b l"><em>${pctTxt(f)}</em><i style="width:${nz(f) ? f / mx * 80 : 0}%;opacity:${nz(f) ? op(f) : 0}"></i></span><b>${a.replace('60대 이상', '60대+')}</b><span class="b r"><i style="width:${nz(m) ? m / mx * 80 : 0}%;opacity:${nz(m) ? op(m) : 0}"></i><em>${pctTxt(m)}</em></span></div>`; }).join('');
  const tv = ta?.visitor_weighted;
  /* v5.1: 같은 시설 1년 평균 구성 대비 차이(%p, 서버 값 그대로). 필드가 없으면 표시하지 않음 */
  const dv = all.filter(s => nz(s.vs_facility_year_pp)), ppTxt = v => `${sgn(v)}${Math.abs(v).toFixed(1).replace(/\.0$/, '')}%p`;
  const seg2 = s => esc(String(s.segment).replace('60대 이상', '60대+'));
  const up = dv.filter(s => s.vs_facility_year_pp >= 1).sort((a, b) => b.vs_facility_year_pp - a.vs_facility_year_pp).slice(0, 2);
  const dn = dv.filter(s => s.vs_facility_year_pp <= -1).sort((a, b) => a.vs_facility_year_pp - b.vs_facility_year_pp).slice(0, 2);
  const diff = !dv.length ? '' : (up.length || dn.length)
    ? `<p class="c4-f"><b>평소와 다른 점</b> (이 시설 1년 평균과 비교)<br>${[up.length ? `더 많이 오는 층: ${up.map(s => `${seg2(s)} ${ppTxt(s.vs_facility_year_pp)}`).join(', ')}` : '', dn.length ? `덜 오는 층: ${dn.map(s => `${seg2(s)} ${ppTxt(s.vs_facility_year_pp)}`).join(', ')}` : ''].filter(Boolean).join(' · ')}</p>`
    : '<p class="c4-f"><b>평소와 다른 점</b> 이 시설의 1년 평균 구성과 비슷합니다</p>';
  return card('c-who', '예상 관람객 구성', `${top ? `<p class="c4-t">가장 많이 올 관람층은 ${esc(top.segment)} <em>${pctTxt(top.expected_visitor_share_pct)}</em></p>` : ''}
    ${rows ? `<div class="bf4"><div class="bf4h"><span>여성</span><span></span><span>남성</span></div>${rows}</div>` : ''}${diff}
    ${tv ? `<div class="ta4"><span>목표 연령대${ta.label ? ` · ${esc(ta.label)}` : ''}</span><b>${pctTxt(tv.share_pct)}</b><small>시설 방문객 중 약 ${N0(tv.with_program)}명</small></div>` : ''}
`, { right: basisTag('pct') + (seg?.all?.length ? more('segments') : ''), sub: '성별·연령대별로 어떤 관람객이 많이 올지' });
}

/* ---------- 다른 시기에 연다면: 1년 타임라인 ---------- */
function windowsCard() {
  const bw = V.blk('best_windows');
  if (!bw?.top?.length) return card('c-win', '다른 시기에 연다면', naBody('best_windows'));
  const cur = bw.current || {}, top = bw.top.slice(0, 3);
  const ds = [cur.start_date, ...top.map(t => t.start_date)].filter(Boolean).map(parseD).filter(d => !isNaN(d));
  const t0 = new Date(Math.min(...ds)), a0 = new Date(t0.getFullYear(), t0.getMonth(), 1), a1 = new Date(a0.getFullYear() + 1, a0.getMonth(), 1), span = a1 - a0, W = 680;
  const X = s => 20 + (parseD(s) - a0) / span * (W - 40);
  let g = `<rect x="20" y="118" width="${W - 40}" height="5" rx="2.5" fill="#EEEDF3"/>`;
  for (let i = 0; i < 12; i++) { const m = new Date(a0.getFullYear(), a0.getMonth() + i, 1), x = 20 + (m - a0) / span * (W - 40) + (W - 40) / 24; g += `<line x1="${x}" x2="${x}" y1="20" y2="118" stroke="#F3F2F6"/><text x="${x}" y="146" font-size="12" fill="#64748B" text-anchor="middle">${m.getMonth() + 1}월</text>`; }
  const pill = (x, y, txt, fill, col, wd = 72) => `<rect x="${x - wd / 2}" y="${y}" width="${wd}" height="26" rx="13" fill="${fill}"/><text x="${x}" y="${y + 17.5}" font-size="13" font-weight="800" fill="${col}" text-anchor="middle">${txt}</text>`;
  if (cur.start_date) g += pill(Math.min(W - 50, Math.max(50, X(cur.start_date))), 90, '지금', '#D9D7E1', '#475569', 70);
  const ys = [4, 32, 60];
  [...top].reverse().forEach(t => { const i = top.indexOf(t); g += pill(Math.min(W - 50, Math.max(50, X(t.start_date))), ys[i], nz(t.vs_current_pct) ? pct1(t.vs_current_pct) : `${i + 1}위`, ['#E6007E', '#F06AB0', '#F8C2DE'][i], i < 2 ? '#fff' : '#9D174D', 80); });
  const worse = nz(top[0].vs_current_pct) && top[0].vs_current_pct <= 0;
  return card('c-win', '다른 시기에 연다면', `<p class="c4-t">${worse ? `지금 일정이 가장 좋습니다 <small>다음으로 좋은 시작일 ${mdKo(top[0].start_date)} ${pct1(top[0].vs_current_pct)}</small>` : `${mdKo(top[0].start_date)}에 시작하면 ${nz(top[0].vs_current_pct) ? `<em>${pct1(top[0].vs_current_pct)}</em> <small>지금 일정 대비</small>` : '가장 많이 옵니다'}`} ${reli(top[0].reliability)} ${pastTag(top[0])}</p>
    <svg viewBox="0 0 ${W} 156" width="100%" role="img" aria-label="지금 일정과 다른 시작일 후보 ${top.length}개">${g}</svg>
`, { right: basisTag(OBJ_BASIS(bw)) + more('windows'), sub: '운영 기간 길이는 그대로 두고 시작일만 바꿨을 때' });
}

/* ---------- 요일별: 도넛 + 표 ---------- */
const WD_COL = { 월: '#F9C9E1', 화: '#F7BEDD', 수: '#F2A4CC', 목: '#C4B5FD', 금: '#EF97C6', 토: '#E6007E', 일: '#B8006A' };
function weekdayCard(inModal) {
  const wd = V.blk('weekday_contribution');
  if (!wd?.rows?.length) return card('c-wd', '요일별 관람객', naBody('weekday_contribution'), { sub: '요일마다 얼마나 오는지, 하루 더 쉰다면 어느 요일이 나은지' });
  const rows = wd.rows.filter(r => nz(r.share_pct)), least = wd.least_loss_weekday;
  const wk = rows.filter(r => r.weekday === '토' || r.weekday === '일'), wsum = wk.length ? Math.round(wk.reduce((s, r) => s + r.share_pct, 0) * 10) / 10 : null;
  let off = 0; const r = 70, c = 2 * Math.PI * r, tot = rows.reduce((s, x) => s + x.share_pct, 0) || 100;
  const seg = rows.map(x => { const L = c * x.share_pct / tot, s = `<circle cx="100" cy="100" r="${r}" fill="none" stroke="${WD_COL[x.weekday] || '#F2A4CC'}" stroke-width="32" stroke-dasharray="${Math.max(0, L - 2.5).toFixed(1)} ${c.toFixed(1)}" stroke-dashoffset="${(-off).toFixed(1)}" transform="rotate(-90 100 100)"><title>${x.weekday}요일 ${x.share_pct}%</title></circle>`; off += L; return s; }).join('');
  const center = nz(wsum) ? `<text x="100" y="92" text-anchor="middle" font-size="13" fill="#64748B">주말 비중</text><text x="100" y="122" text-anchor="middle" font-size="26" font-weight="800" fill="#E6007E">${wsum}%</text>` : `<text x="100" y="105" text-anchor="middle" font-size="13" fill="#64748B">요일별 비중</text>`;
  const donut = `<svg viewBox="0 0 200 200" width="100%" style="max-width:220px" role="img" aria-label="요일별 비중: ${rows.map(x => `${x.weekday} ${x.share_pct}%`).join(', ')}">${seg}${center}</svg>`;
  if (inModal === 'donut') return donut;
  const body = `${nz(wsum) ? `<p class="c4-t">주말(토·일)에 <em>${wsum}%</em>가 옵니다${nz(wd.weekend_vs_weekday_per_day) ? ` <small>주말 하루 관람객은 평일의 ${wd.weekend_vs_weekday_per_day}배</small>` : ''}</p>` : ''}
    <div class="wd4g"><svg viewBox="0 0 200 200" width="100%" style="max-width:220px" role="img" aria-label="요일별 비중: ${rows.map(x => `${x.weekday} ${x.share_pct}%`).join(', ')}">${seg}${center}</svg>
    <ul class="wdl4">${rows.map(x => `<li><i style="background:${WD_COL[x.weekday] || '#F2A4CC'}"></i><span>${esc(x.weekday)}요일${x.weekday === least ? ' <em>쉬어도 영향 적음</em>' : ''}</span><b class="${x.weekday === '토' || x.weekday === '일' ? 'hot' : ''}">${Math.round(x.share_pct)}%</b></li>`).join('')}</ul></div>`;
  return inModal ? body : card('c-wd', '요일별 관람객', body, { right: basisTag('fac') + more('weekday'), sub: '요일마다 얼마나 오는지, 하루 더 쉰다면 어느 요일이 나은지' });
}

/* ---------- 기간을 바꾸면 ---------- */
function durationCard() {
  const du = V.blk('duration_options');
  if (!du?.options?.length) return card('c-dur', '운영 기간을 바꾼다면', naBody('duration_options'));
  const cur = du.current || {}, opts = [...du.options].sort((a, b) => a.change_days - b.change_days);
  const rows = [...opts.filter(o => o.change_days < 0), { cur: true, ...cur }, ...opts.filter(o => o.change_days > 0)];
  const hasG = rows.some(r => nz(r.goal_probability_pct)), max = Math.max(...rows.map(r => r.visitors || 0)) || 1;
  const recEnd = RP()?.recommended_plan?.end_date;
  const lbl = r => r.cur ? '지금' : r.change_days % 7 === 0 ? `${r.change_days > 0 ? '+' : '−'}${Math.abs(r.change_days) / 7}주` : `${r.change_days > 0 ? '+' : '−'}${Math.abs(r.change_days)}일`;
  const best = [...opts].filter(o => o.change_days > 0).sort((a, b) => hasG ? (b.goal_probability_pct ?? 0) - (a.goal_probability_pct ?? 0) : a.change_days - b.change_days)[0];
  const tone = v => v >= 70 ? 'up' : v >= 40 ? 'mid' : 'dn';
  const head = best ? `<p class="c4-t">${lbl(best).replace('+', '')} 늘리면 ${hasG && nz(best.goal_probability_pct) ? `달성 가능성 <em>${best.goal_probability_pct}%</em>` : `<em>${nz(best.change_pct) ? pct1(best.change_pct) : N0(best.visitors) + '명'}</em>`}</p>` : '';
  return card('c-dur', '운영 기간을 바꾼다면', `${head}<div class="du4"><div class="du4h"><span>운영 기간</span><span>${DU_UNIT(du)}</span><span></span><span>${hasG ? '달성 가능성' : '지금 대비'}</span></div>
    ${rows.map(r => `<div class="${r.cur ? 'cur' : ''}${recEnd && r.end_date === recEnd && !r.cur ? ' rec' : ''}"><span class="k"><b>${lbl(r)}${recEnd && !r.cur && r.end_date === recEnd ? ' <small class="tag4 hot">추천</small>' : ''}</b><small>${md(r.end_date)} 종료</small></span>
      <span class="bar4"><i style="width:${(r.visitors || 0) / max * 100}%"></i></span><b class="v">${K(r.visitors)}</b>
      ${hasG ? `<em class="${nz(r.goal_probability_pct) ? tone(r.goal_probability_pct) : ''}">${nz(r.goal_probability_pct) ? r.goal_probability_pct + '%' : '—'}</em>` : `<em class="${r.cur ? '' : r.change_pct >= 0 ? 'up' : 'dn'}">${r.cur ? '기준' : nz(r.change_pct) ? pct1(r.change_pct) : '—'}</em>`}</div>`).join('')}</div>
`, { right: basisTag(DU_BASIS(du)) + more('duration'), sub: '시작일은 그대로 두고 종료일을 앞당기거나 늦췄을 때' });
}

/* ---------- 가상인터뷰 ---------- */
const IV_DISC = '관람객 유형별 가상 인물이 이 기획안을 보고 답한 내용으로, 실제 이용자를 대상으로 실시한 설문조사가 아닙니다. 관람객 수 계산에는 쓰이지 않습니다.';
const IV_REASON = {NOT_REQUESTED:'가상인터뷰를 사용하지 않았습니다.',LLM_NOT_CONFIGURED:'LLM이 연결되지 않아 현재 가상인터뷰를 사용할 수 없습니다.',MOCK_PROVIDER:'Python mock 인터뷰는 시험값이며 실제 LLM 결과가 아니므로 공개하지 않습니다.',INTERVIEW_TIMEOUT:'인터뷰 제한 시간을 초과했습니다. 방문객 예측은 정상 완료됐습니다.',PROVIDER_UNAVAILABLE:'인터뷰 제공 서버를 사용할 수 없습니다. 방문객 예측은 정상 완료됐습니다.',AUTH_FAILED:'인터뷰 API 인증에 실패했습니다. 관리자 설정을 확인해 주세요.',BILLING_LIMIT:'인터뷰 API 사용량·결제 한도에 도달했습니다.',RATE_LIMIT:'인터뷰 요청이 몰려 잠시 사용할 수 없습니다. 방문객 예측은 정상 완료됐습니다.',PROVIDER_SERVER_ERROR:'인터뷰 API 서버 오류입니다. 방문객 예측은 정상 완료됐습니다.',INTERVIEW_COUNT_MISMATCH:'인터뷰 응답 인원 검증에 실패하여 답변을 공개하지 않습니다.',INVALID_INTERVIEW_RESULT:'인터뷰 응답 검증에 실패하여 답변을 공개하지 않습니다.',BUDGET_LIMIT:'시연의 영속 호출·예상 비용 한도에 도달했습니다.',BUDGET_UNAVAILABLE:'호출 장부를 확인할 수 없어 외부 인터뷰를 사용하지 않았습니다. 방문객 예측은 유지됩니다.',INTERVIEW_ALREADY_DISPATCHED:'중복 과금 방지를 위해 같은 작업의 인터뷰를 다시 요청하지 않았습니다.',INTERVIEW_REQUEST_CONFLICT:'같은 작업의 요청 내용이 달라 외부 호출을 차단했습니다.',INTERVIEW_BUSY:'다른 인터뷰가 처리 중이거나 완료 여부가 불확실하여 외부 요청을 보류했습니다.',INTERVIEW_QUALITY_REJECTED:'응답의 반복이나 확인되지 않은 단정 등이 있어 인터뷰를 공개하지 않습니다. 방문객 예측은 정상 완료됐습니다.'};
const IV_INTENT = { '가겠다': 'ok', '잘 모르겠다': 'yl', '안 가겠다': 'gr' };
const ivPairs = o => Array.isArray(o) ? o.map(x => [x.label ?? x.value ?? x.key, x.pct ?? x.share_pct]) : Object.entries(o || {});
/* 대표 응답: 예전 형식(summary.quotes)과 새 형식(answers: interest·intent·barrier·channel·comment)을 모두 받음. 내용은 그대로 */
function ivQuotes(iv, n) {
  const S = iv.summary || {};
  if ((S.quotes || []).length) return S.quotes.slice(0, n).map(q => typeof q === 'string' ? { text: q } : { text: q.text || q.comment, who: q.who || [q.age, q.sex, q.district].filter(Boolean).join(' · ') });
  const ans = (iv.answers || []).filter(a => a.comment);
  /* 의향이 다른 응답이 섞이도록: 가겠다 → 잘 모르겠다 → 안 가겠다 순으로 하나씩 */
  const pick = [], order = ['가겠다', '잘 모르겠다', '안 가겠다'];
  order.forEach(k => { const a = ans.find(x => x.intent === k && !pick.includes(x)); if (a && pick.length < n) pick.push(a); });
  ans.forEach(a => { if (pick.length < n && !pick.includes(a)) pick.push(a); });
  return pick.map(a => ({ text: a.comment, intent: a.intent, interest: a.interest, tags: [a.barrier && a.barrier !== '없음' ? `망설이는 이유 · ${a.barrier}` : '', a.channel ? `알게 되는 곳 · ${a.channel}` : ''].filter(Boolean), who: [a.age, a.sex, a.district].filter(Boolean).join(' · ') }));
}
const bubble = q => `<figure class="ivq4"><span class="av" aria-hidden="true"><svg viewBox="0 0 24 24"><circle cx="12" cy="9" r="3.6"/><path d="M5 20c.8-3.6 3.6-5.6 7-5.6s6.2 2 7 5.6"/></svg></span>
  <div><blockquote>${esc(q.text)}</blockquote><figcaption>${q.intent ? `<span class="tag4 ${IV_INTENT[q.intent] || 'gr'}">${esc(q.intent)}</span>` : ''}${nz(q.interest) ? `<span class="ivi4">관심도 ${esc(q.interest)}/5</span>` : ''}${(q.tags || []).map(t => `<span class="ivt4">${esc(t)}</span>`).join('')}${q.who ? `<small>${esc(q.who)}</small>` : ''}</figcaption></div></figure>`;
function interviewCard() {
  const iv = V.blk('interview');
  const tagIV = '<span class="tag4 vio" title="실제 설문이 아닌 가상 인물의 응답">가상 응답</span>';
  const ivSub = '관람객 유형별 가상 인물에게 이 기획안을 보여 주고 물어본 반응';
  if (!iv) return card('c-iv', '가상인터뷰', naBody('interview'), { cls: 'soft', sub: ivSub });
  if (iv.status !== 'COMPLETED' || (iv.meaningful !== undefined && iv.meaningful !== true)) {
    const reason = IV_REASON[iv.reason_code] || iv.reason || '가상인터뷰를 사용할 수 없습니다.';
    return card('c-iv', '가상인터뷰', `<div class="na4box"><span class="tag4 na">${iv.reason_code === 'NOT_REQUESTED' ? '사용 안 함' : '이번에는 없음'}</span><span>${esc(reason)}</span></div>`, { right: tagIV, cls: 'soft' });
  }
  /* 전체 폭 배치 (11/19): 위 = 대표 응답 3개 나란히, 아래 = 요약 지표 4칸(관심도 · 방문 의향 · 저해 요인 · 유입 경로). 값이 있는 칸만 */
  const S = iv.summary || {}, quotes = ivQuotes(iv, 3);
  const intents = ivPairs(S.intent_pct).filter(([, v]) => nz(v));
  const top3 = o => ivPairs(o).filter(([l, v]) => nz(v) && l !== '없음').sort((a, b) => b[1] - a[1]).slice(0, 3);
  const hbars = list => { const mx = Math.max(...list.map(b => b[1]), 1); return `<div class="hb4 v">${list.map(([l, v]) => `<div><span class="l">${esc(l)}</span><span class="bar4"><i style="width:${v / mx * 100}%"></i></span><b>${pctTxt(v)}</b></div>`).join('')}</div>`; };
  const bars = top3(S.barrier_pct), chans = top3(S.channel_pct);
  const vp = S.visit_probability_mean, im = S.interest_mean;
  const stats = [
    nz(im) ? `<div class="ivst4-k"><p class="c4-s">평균 관심도</p><b>${(+im).toFixed(1)}<span>/ 5</span></b><small>응답 ${N0((iv.answers || []).length || iv.n_personas)}명 기준</small></div>`
      : nz(vp) ? `<div class="ivst4-k"><p class="c4-s">평균 방문 의향</p><b>${vp <= 1 ? vp.toFixed(2) : Math.round(vp) + '%'}</b></div>` : '',
    intents.length ? `<div><p class="c4-s">방문 의향</p><div class="ivs4" role="img" aria-label="방문 의향 ${intents.map(([l, v]) => `${l} ${pctTxt(v)}`).join(', ')}">${intents.map(([l, v]) => `<i class="${IV_INTENT[l] || 'gr'}" style="flex:${v}" title="${esc(l)} ${pctTxt(v)}"></i>`).join('')}</div><ul class="ivl4">${intents.map(([l, v]) => `<li><i class="${IV_INTENT[l] || 'gr'}"></i>${esc(l)} <b>${pctTxt(v)}</b></li>`).join('')}</ul></div>` : '',
    bars.length ? `<div><p class="c4-s">망설이는 이유</p>${hbars(bars)}</div>` : '',
    chans.length ? `<div><p class="c4-s">전시를 알게 되는 곳</p>${hbars(chans)}</div>` : ''
  ].filter(Boolean);
  return card('c-iv', '가상인터뷰', `<div class="ivw4"><div class="ivq4w n${quotes.length}">${quotes.map(bubble).join('') || '<p class="c4-f">대표 응답 없음</p>'}</div>${stats.length ? `<div class="ivst4 n${stats.length}">${stats.join('')}</div>` : ''}</div>`,
    { right: `${tagIV}<span class="tag4 gr">응답 ${N0(iv.n_personas)}명</span>${more('interview')}`, cls: 'soft', sub: ivSub });
}

/* ---------- 무엇이 영향을 줬나 (+ 운영 점검 WARN) ---------- */
function explainCard() {
  const ex = V.blk('explain'), ck = V.blk('checks'), warns = (ck?.items || []).filter(i => i.level === 'WARN' || i.code === 'BLOCKBUSTER_POTENTIAL');   // v5.1: 흥행 잠재력(참고)도 같은 상자로
  const warnBox = warns.map(w => `<p class="warn4"><b>${w.level === 'WARN' ? '주의' : '참고'}</b>${esc(checkTxt(w.code))}${w.code === 'BLOCKBUSTER_POTENTIAL' && nz(w.scenario_participants) && nz(V.PP) ? esc(` 크게 흥행하면 이 전시 관람객이 최대 약 ${fmtN(w.scenario_participants)}명까지 늘 수 있습니다.`) : ''}</p>`).join('');
  const expSub = '주말·공휴일·날씨·이 전시가 시설 방문객을 얼마나 늘리거나 줄였는지';
  if (!ex?.drivers?.length) return card('c-exp', '관람객 수에 영향을 준 요인', naBody('explain') + warnBox, { right: ck?.items?.length ? more('checks') : '', sub: expSub });
  const items = [...ex.drivers].filter(d => nz(d.visitors)).sort((a, b) => b.visitors - a.visitors).map(d => ({ ...d, driver: drvName(d.driver) }));
  return card('c-exp', '관람객 수에 영향을 준 요인', `${divBars(items, 'visitors', v => `${sgn(v)}${fmtN(Math.abs(v))}명`, 'driver')}${warnBox}
`, { right: basisTag('fac') + more('explain'), sub: expSub });
}
/* 영향 요인 이름을 짧은 말로 (값은 그대로) */
const DRV = { '신규 프로그램(전시 효과)': '이 전시의 효과', '날씨(기온·강수·눈)': '날씨', '공휴일·연휴': '공휴일·연휴', '주말 효과': '주말', '방학': '방학' };
const drvName = d => DRV[d] || d;
const SCN = s => String(s).replace(/전시 효과 하한\(재현오차 -20%p\)/, '전시 반응이 예상보다 약하면').replace(/전시 효과 상한\(재현오차 \+20%p\)/, '전시 반응이 예상보다 강하면').replace('기준(평년 날씨)', '평년 날씨(기준)');
function divBars(items, valKey, fmt, labelKey) {
  const vals = items.map(x => x[valKey] || 0), mxP = Math.max(0, ...vals), mxN = Math.max(0, ...vals.map(v => -v));
  const Wd = 460, L0 = 150, A = Wd - L0 - 92, o = L0 + 8 + A * (mxN / ((mxP + mxN) || 1)), sc = A / ((mxP + mxN) || 1);
  let g = '';
  items.forEach((x, i) => { const v = x[valKey] || 0, w = Math.abs(v) * sc, y = i * 34 + 6, nm = String(x[labelKey]);
    g += `<text x="0" y="${y + 15}" font-size="14" font-weight="700" fill="#0F172A"><title>${esc(nm)}</title>${esc(nm.length > 11 ? nm.slice(0, 10) + '…' : nm)}</text>`;
    g += v >= 0 ? `<rect x="${o}" y="${y}" width="${Math.max(2, w)}" height="20" rx="4" fill="#E6007E"/><text x="${o + w + 7}" y="${y + 15}" font-size="12.5" fill="#64748B">${fmt(v)}</text>`
      : `<rect x="${o - w}" y="${y}" width="${Math.max(2, w)}" height="20" rx="4" fill="#A9A7B4"/><text x="${o + 7}" y="${y + 15}" font-size="12.5" fill="#64748B">${fmt(v)}</text>`; });
  return `<svg viewBox="0 0 ${Wd} ${items.length * 34 + 6}" width="100%" role="img">${g}</svg>`;
}

/* ---------- 통합 판단표 ---------- */
const DC_TITLE = '한눈에 보는 운영 제안';
const DC_NOTICE = '시뮬레이션 결과를 바탕으로 정리한 참고 의견이며, 최종 판단은 담당자가 합니다.';
const dcBasis = r => ({ SIMULATOR: '<span class="tag4 gr">과거 관람 기록 기준</span>', LG_REFERENCE: '<span class="tag4 gr">LG U+ 관람 데이터 기준</span>' }[r.basis] || '');
/* 현재안 운영일·휴관일: AI 값이 아니라 사용자가 입력한 일정(응답에 되돌아온 plan.scenario)으로 셈 — 입력 화면의 '운영 N일'과 같은 규칙 */
const DOW = ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'];
function curOps() {
  const sc = R.plan?.scenario, os = sc?.operating_schedule; if (!sc?.start_date || !sc?.end_date || !os?.days_of_week) return null;
  const off = new Set(os.closed_dates || []), open = new Set(os.days_of_week);
  let n = 0; for (let d = new Date(sc.start_date + 'T00:00:00'), e = new Date(sc.end_date + 'T00:00:00'); d <= e; d.setDate(d.getDate() + 1)) {
    const k = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    if (open.has(DOW[d.getDay()]) && !off.has(k)) n++;
  }
  return n;
}
const DOW_KO = { MON: '월', TUE: '화', WED: '수', THU: '목', FRI: '금', SAT: '토', SUN: '일' };
/* 휴관 = 매주 쉬는 요일 + 특정 휴관일 (둘 다 입력·추천 일정에 있는 값 그대로) */
const fmtClosed = (dow, dates) => {
  const wk = Array.isArray(dow) && dow.length ? Object.keys(DOW_KO).filter(k => !dow.includes(k)).map(k => DOW_KO[k]) : [];
  const parts = [wk.length && `매주 ${wk.join('·')}`, ...(dates || []).map(x => esc(md(x)))].filter(Boolean);
  return parts.length ? parts.join(', ') : '없음';
};
/* 판단 문장 속 수치(예: +11.2%, 52%, 12월, 30대)만 색으로 강조 — 문구 자체는 AI 응답 그대로 */
const dcHl = t => esc(t).replace(/[+\-−]?\d[\d,.]*\s?(?:%p|%|월|일|주|대|명|배|건|시)?/g, m => `<em>${m}</em>`);
/* AI 종합 판단 문장을 서비스 말투(~니다/~까요)로 바꿔 표시. 백엔드가 형식과 숫자를 검증한 고정 문장만 오므로 그 형식을 그대로 읽어 옮김.
   숫자는 원문에서 그대로 가져오며, 형식이 다르면 원문을 그대로 보여 줌 */
const DC_Q = { '언제 여는 것이 좋은가(기간)': '언제 여는 것이 좋을까요?', '목표 인원을 달성할 수 있나': '목표 인원을 달성할 수 있을까요?',
  '기간을 늘리거나 줄이면': '운영 기간을 조정하면 어떻게 될까요?', '어느 요일에 힘을 줄까(주중/주말)': '추가로 쉰다면 어느 요일이 좋을까요?',
  '누가 올까 / 목표층 규모': '어떤 관람객이 방문할까요?', '어디에·무엇으로 알릴까': '어느 지역에 홍보하면 좋을까요?' };
const DC_READ = { '달성 가능성 높음': '목표를 달성할 가능성이 높습니다', '반반': '목표 근처라 홍보·운영에 따라 결과가 달라질 수 있습니다', '달성 어려움': '목표 달성이 어려울 수 있습니다' };
const DC_WHO = s => String(s).replace(/^예상 전시 참여자$|^전시 참여자$/, '이 전시 관람객').replace(/^예상 관람객$/, '시설 방문객');
const dash = s => s.replace(/^(\d{4})-(\d{2})-(\d{2})$/, '$1.$2.$3');
function dcAnswer(a) {
  let m;
  if (a === '현재안 유지 가능') return '현재 일정을 유지해도 좋습니다.';
  if ((m = a.match(/^(\d{4}-\d{2}-\d{2})~(\d{4}-\d{2}-\d{2})가 (.+?) 기준 ([+-]\d+)%$/)))
    return `${dash(m[1])} ~ ${dash(m[2])}에 열면 ${DC_WHO(m[3])}이 지금 일정보다 약 ${m[4].replace(/^[+-]/, '')}% ${m[4].startsWith('-') ? '적을' : '많을'} 것으로 보입니다.`;
  if ((m = a.match(/^(.+?) ([\d,]+)명 목표 → 달성 확률 약 ([\d.]+)% \((.+?), 예측 ([\d,]+)명\)$/)))
    return `${m[1] === '목표층 인원' ? '목표 연령대 방문객' : m[1]} ${m[2]}명 목표에 예상은 ${m[5]}명으로, 목표를 넘길 가능성은 약 ${m[3]}%입니다. ${DC_READ[m[4]] || m[4]}.`;
  if ((m = a.match(/^평일을 하루 더 쉰다면 (.)요일 손실이 가장 작음\(하루 약 ([\d,]+)명\)$/)))
    return `평일에 하루 더 쉰다면 ${m[1]}요일이 가장 부담이 적습니다. 하루 약 ${m[2]}명이 줄어듭니다.`;
  if ((m = a.match(/^목표층 약 ([\d,]+)명\(비중 ([\d.]+)%\)(?: · 가장 많이 올 층: (.+))?$/)))
    return `시설 방문객 중 목표 연령대는 약 ${m[1]}명(${m[2]}%)입니다.${m[3] ? ` 가장 많이 올 관람층은 ${m[3]}입니다.` : ''}`;
  if (a.startsWith('핵심 배후지 ')) return `주요 방문객 거주지는 ${a.slice(7)}입니다.`;
  if (/주 (연장|단축) 시/.test(a)) return a.split(' / ').map(p => {
    let x;
    if ((x = p.match(/^(\d+)주 연장 시 ([+-]\d+)%\(([\d,]+)명\), (.+)$/))) return `운영 기간을 ${x[1]}주 늘리면 약 ${x[3]}명으로 ${x[2].replace(/^[+-]/, '')}% ${x[2].startsWith('-') ? '감소' : '증가'}합니다(${x[4]}).`;
    if ((x = p.match(/^(\d+)주 단축 시 ([+-]\d+)%$/))) return `${x[1]}주 줄이면 약 ${x[2].replace(/^[+-]/, '')}% ${x[2].startsWith('-') ? '감소' : '증가'}합니다.`;
    return p;
  }).join(' ');
  return a;
}
const dcRow = r => ({ ...r, question: DC_Q[r.question] || r.question, answer: dcAnswer(String(r.answer || '')) });
function decisionCard() {
  const dc0 = V.blk('decision_card'), dc = dc0 && { ...dc0, rows: (dc0.rows || []).map(dcRow) };
  /* 블록이 없으면 넓은 빈 카드 대신 한 줄 안내만 */
  if (!dc?.rows?.length) return card('c-dec', DC_TITLE, naBody('decision_card'), { cls: 'soft dc4na' });
  const shown = dc.rows.slice(0, 4), rest = dc.rows.length - shown.length;   // 메인은 AI가 준 순서대로 처음 4개만 (질문을 새로 만들지 않음)
  return card('c-dec', DC_TITLE, `<ol class="dc4 n${shown.length}">${shown.map((r, i) => `<li><span class="q">Q${i + 1}. ${esc(r.question)}</span><b><span>${dcHl(r.answer)}</span></b>${dcBasis(r) ? `<span class="src">${dcBasis(r)}</span>` : ''}</li>`).join('')}</ol>`,
    { right: (rest > 0 ? `<span class="dc4-cnt">${dc.rows.length}개 중 4개</span>` : '') + more('decision'), cls: 'dc4c', sub: '결과를 바탕으로 기획 담당자가 먼저 궁금해할 질문에 답합니다' });
}

/* ---------- 계약 1.3: 근거 · 과거 행사 · 과거 통계 ---------- */
function qualityCard() {
  const Q = R.data_quality || {}, VM = R.validation_metrics, row = (k, v) => `<li><span>${k}</span><b>${v}</b></li>`;
  return card('c-qual', '근거 충분성', `<ul class="meta4">${row('비슷한 과거 행사 후보', `${Q.analog_count ?? 0}건`)}${row('학습 자료 행 수', nz(Q.training_row_count) ? fmtN(Q.training_row_count) + '행' : '—')}
    ${row('드문 조건', Q.rare_conditions?.length ? Q.rare_conditions.map(esc).join(', ') : '없음')}${row('지원 범위 밖 입력', Q.out_of_range_inputs?.length ? Q.out_of_range_inputs.map(esc).join(', ') : '없음')}
    ${row('모델 검증 오차(WAPE)', VM && nz(VM.wape) ? (VM.wape * 100).toFixed(1) + '%' : '검증 전')}${VM && nz(VM.interval_observed_coverage) ? row('범위 적중률', `${(VM.interval_observed_coverage * 100).toFixed(0)}% (목표 ${(VM.interval_target_coverage * 100).toFixed(0)}%)`) : ''}</ul>
    <p class="c4-f">맞을 확률이 아니라 예측을 뒷받침하는 자료가 얼마나 있는지입니다.${Q.reason_codes?.length ? ' ' + Q.reason_codes.map(c => esc(why(c))).join(' · ') : ''}</p>`,
    { right: `<span class="tag4 ${Q.sufficiency === 'HIGH' ? 'ok' : Q.sufficiency === 'LOW' ? 'yl' : 'gr'}">${SUFF[Q.sufficiency] || SUFF.UNKNOWN}</span>` });
}
function analogCard() {
  const CS = R.historical_analogs || [], n = R.data_quality?.analog_count ?? 0, chips = (a, cls) => (a || []).map(c => `<span class="tag4 ${cls}">${esc(COND_L[c] || c)}</span>`).join('');
  return card('c-ana', `비슷한 과거 행사${CS.length ? ` ${CS.length}건${n > CS.length ? ` (후보 ${n}건 중)` : ''}` : ''}`,
    `${CS.length ? `<ol class="an4">${CS.map(c => `<li><div><b>${esc(c.event_name)}</b><small>${fmtD(parseD(c.period?.start_date))} ~ ${fmtD(parseD(c.period?.end_date))}</small><div class="chips4">${chips(c.matched_conditions, 'ok')}${chips(c.different_conditions, 'gr')}</div></div><span>${nz(c.actual_weekly_visits_avg) ? fmtN(c.actual_weekly_visits_avg) + '명' : '—'}<small>당시 주평균</small></span></li>`).join('')}</ol>`
      : empty('보여줄 과거 행사가 없습니다', R.data_mode === 'MOCK' ? '연동 시험 결과에는 과거 사례가 포함되지 않습니다.' : '조건이 비슷한 과거 행사를 찾지 못했습니다.')}
    <p class="c4-f">초록 = 같은 조건, 회색 = 다른 조건 · 당시 시설 전체에서 관측된 방문이며 그 행사의 참여 인원이 아닙니다.</p>`);
}
function pastStatsCard() {
  const A = R.audience, D = R.dwell, sb = (l, g) => `<div class="hb4">${(l || []).map(s => `<div><span class="l">${esc(lab(g, s.code))}</span><span class="bar4"><i style="width:${nz(s.share) ? s.share * 100 : 0}%"></i></span><b>${nz(s.share) ? (s.share * 100).toFixed(1) + '%' : '—'}</b></div>`).join('')}</div>`;
  const rp = x => x?.reference_period ? `${fmtD(parseD(x.reference_period.start_date))}~${fmtD(parseD(x.reference_period.end_date))}` : '';
  return card('c-past', '과거 방문 통계', `<div class="iv4"><div><p class="c4-s">연령·성별 <small class="na">${rp(A)}</small></p>${A ? sb(A.age_share, 'age_groups') + (A.gender_share?.length ? sb(A.gender_share, 'genders') : '') : ''}</div>
    <div><p class="c4-s">체류 시간 <small class="na">${rp(D)}</small></p>${D ? sb(D.bucket_share, 'dwell_buckets') : ''}</div></div>`);
}

/* =========================================================
   해석 주의 (제한사항 F7 · 입력 반영 · 예측 정보)
   ========================================================= */
function renderNote() {
  /* 11/19 결과 해석 시 유의사항: 결과를 이해하는 데 꼭 필요한 고지만 한 카드로.
     개발자용 상세 정보·실행 환경·예측 기준일·반올림·제공되지 않은 항목 목록은 표시하지 않음 */
  const Lm = R.limitations || [], codes = new Set(Lm.map(l => l.code));
  const iv = V.blk('interview'), ivShown = iv && iv.status === 'COMPLETED' && iv.meaningful !== false;
  const NOTUSED = [['TEXT_NOT_USED_IN_TOTAL', '프로젝트명·설명(흥행 가능성과 가상인터뷰에만 사용)'], ['FEE_NOT_USED_IN_TOTAL', '요금(가상인터뷰에만 사용)'], ['TARGET_NOT_USED_IN_TOTAL', '목표 연령대·목표 인원(목표 비교에만 사용)']].filter(([c]) => codes.has(c)).map(([, t]) => t);
  const HANDLED = new Set(['NOT_CAUSAL', 'MODEL_CONDITIONAL_DIFFERENCE', 'DAILY_GRAIN_ONLY', 'TEXT_NOT_USED_IN_TOTAL', 'FEE_NOT_USED_IN_TOTAL', 'TARGET_NOT_USED_IN_TOTAL', 'INDEPENDENTLY_ROUNDED_TOTALS', 'EXECUTION_METADATA_NOT_ATTESTED', 'MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED', 'OFFICIAL_ATTENDANCE_NOT_CULTUREPLUS']);
  const mock = R.data_mode === 'MOCK';
  const unverified = !mock && (KIND === 'local' || NOTE?.unverified || codes.has('MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED') || (R.insights && !R.insights.verified));
  const items = [
    mock ? '연동 시험용 예시 데이터이며, 시뮬레이션 결과가 아닙니다.' : '이 결과는 과거 관람 기록과 공휴일·방학·날씨를 바탕으로 계산한 시뮬레이션입니다. 실제 관람객 수와 다를 수 있습니다.',
    unverified && '정확도는 실제 결과와 계속 비교하며 확인하고 있습니다. 숫자 하나보다 일정 간 비교와 흐름 위주로 참고해 주세요.',
    nz(V.PP) && nz(V.A) && Math.round(V.PP) !== Math.round(V.A) ? "'시설 전체 방문객'은 기관이 집계한 공식 관람객 수 기준이고, '이 전시 관람객'은 그중 이 전시를 볼 것으로 보이는 인원입니다. 카드마다 어느 기준인지 표시해 두었습니다." : `${esc(TM.notPart)}.`,
    NOTUSED.length && `관람객 수 계산에 쓰지 않는 입력: ${NOTUSED.join(', ')}.`,
    ivShown && '가상인터뷰는 실제 설문이 아닌 가상 인물의 응답입니다.',
    ...Lm.filter(l => !HANDLED.has(l.code) && !codeLike(l.message)).map(l => esc(l.message))
  ].filter(Boolean);
  /* 계약 1.3(연동 시험·기존 형식) 결과에만 있는 입력 반영 여부는 짧게 유지 */
  const apply = R.input_application?.length ? `<p class="nt4-ap"><b>입력 반영</b>${R.input_application.map(x => `${esc(FIELD_L[x.field] || x.field)} ${esc((APPLY_L[x.status] || [x.status])[0])}`).join(' · ')}</p>` : '';
  const NOTICE_KO = c => String(c).replace('미래 예측은 과거 관람 패턴과 평년 날씨에 기반한 참고값입니다. 장기 예측 정확도는 검증되지 않았습니다.', '과거 관람 패턴과 평년 날씨를 기준으로 계산했습니다. 먼 미래일수록 실제와 차이가 커질 수 있습니다.');
  const applied = HEAD_INFO?.chips?.length ? `<p class="nt4-ap"><b>계산 기준</b>${HEAD_INFO.chips.map(c => esc(NOTICE_KO(c))).join(' · ')}</p>` : '';
  $('limits').innerHTML = `<ul class="nt4l">${items.map(t => `<li>${t}</li>`).join('')}</ul>${applied}${apply}`;
}

/* ---------- 왼쪽 메뉴 ---------- */
const IC = {
  sum: '<rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>',
  who: '<circle cx="9" cy="8" r="3"/><path d="M3 20c0-3.3 2.7-6 6-6s6 2.7 6 6"/><circle cx="17" cy="9" r="2.2"/><path d="M15.5 14.5c2.8.3 5 2.6 5 5.5"/>',
  reg: '<path d="M12 21s-7-6.5-7-12a7 7 0 0114 0c0 5.5-7 12-7 12z"/><circle cx="12" cy="9" r="2.5"/>',
  win: '<rect x="3" y="5" width="18" height="16" rx="2"/><path d="M3 10h18M8 3v4M16 3v4"/>',
  rec: '<path d="M12 3l2.6 5.4 5.9.8-4.3 4.1 1 5.9L12 16.4 6.8 19.2l1-5.9L3.5 9.2l5.9-.8z"/>',
  iv: '<path d="M4 5h16v11H9l-5 4z"/>',
  dec: '<path d="M4 6h16M4 12h10M4 18h13"/><circle cx="19" cy="12" r="1.5"/>',
  note: '<circle cx="12" cy="12" r="9"/><path d="M12 8v5M12 16.5v.5"/>'
};
/* 메뉴 한 칸 = 카드 한 개. 요약·주의는 그 자리로 이동, 나머지는 상세 창을 엽니다 */
const RAIL = [
  ['s-sum', '결과', 'sum', null, '이 전시 예상 관람객 · 예상 범위 · 목표 달성 가능성'],
  ['c-dec', '운영 제안', 'dec', 'decision', '담당자가 먼저 궁금해할 질문과 답'],
  ['c-reg', '지역', 'reg', 'region', '관람객 거주 지역 · 홍보가 덜 닿은 지역'],
  ['c-win', '다른 시기', 'win', 'windows', '시작일만 바꿨을 때 관람객 변화'],
  ['c-rec', '추천 일정', 'rec', () => RP() ? 'plan' : 'windows', '관람객이 가장 많을 것으로 보이는 일정'],
  ['c-dur', '기간', 'dur', 'duration', '운영 기간을 늘리거나 줄였을 때'],
  ['c-wd', '요일', 'wd', 'weekday', '요일별 관람객 · 하루 더 쉰다면 어느 요일'],
  ['c-who', '관객', 'who', 'segments', '성별·연령대별 구성 · 평소와 다른 점'],
  ['c-week', '주차별', 'week', 'weekly', '기간 중 어느 주에 붐비는지'],
  ['c-iv', '인터뷰', 'iv', 'interview', '가상 관람객의 방문 의향 · 망설이는 이유'],
  ['c-exp', '영향 요인', 'exp', 'explain', '관람객 수를 늘리거나 줄인 요인 · 운영 점검'],
  ['s-note', '알아 두세요', 'note', null, '결과를 볼 때 알아 둘 점']
];
IC.week = '<path d="M4 20h16"/><path d="M5 16l4-5 4 3 6-7"/>';
IC.wd = '<circle cx="12" cy="12" r="8"/><path d="M12 4v8l6 4"/>';
IC.dur = '<path d="M4 12h16M4 12l3-3M4 12l3 3M20 12l-3-3M20 12l-3 3"/>';
IC.tgt = '<circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="4"/><circle cx="12" cy="12" r="1"/>';
IC.exp = '<path d="M5 19V9M10 19V5M15 19v-7M20 19v-11"/>';
function renderRail() {
  $('rnav').innerHTML = RAIL.map(([id, t, ic, , tip], i) => `<li><a href="#${id}" data-i="${i}" data-tip="${esc(tip)}" aria-label="${esc(t)} — ${esc(tip)}"${i ? '' : ' aria-current="true"'}><svg viewBox="0 0 24 24" aria-hidden="true">${IC[ic]}</svg><span>${t}</span></a></li>`).join('');
}
/* 직접 만든 부드러운 스크롤: 브라우저 기본(smooth)보다 느리고 일정한 속도 */
let slideRaf = 0, slideDone = null;
function slideTo(top, ms) {
  cancelAnimationFrame(slideRaf); slideDone && slideDone();
  const from = scrollY, d = top - from;
  if (reduce || Math.abs(d) < 4) { scrollTo(0, top); return Promise.resolve(); }
  const dur = Math.min(1400, ms + Math.abs(d) * 0.15), ease = t => t < .5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2, t0 = performance.now();
  return new Promise(res => {
    let fin = false; const end = () => { if (fin) return; fin = true; slideDone = null; res(); };
    slideDone = end;
    const step = now => { const k = Math.min(1, (now - t0) / dur); scrollTo(0, from + d * ease(k)); if (k < 1) slideRaf = requestAnimationFrame(step); else end(); };
    slideRaf = requestAnimationFrame(step);
    setTimeout(end, dur + 400);   // 탭 전환·애니메이션 멈춤에도 상세 창은 꼭 열리게
  });
}
/* 말풍선: nav 가 스크롤 영역이라 화면 고정 위치로 띄움 */
const tipEl = document.createElement('div'); tipEl.className = 'side4-tip'; tipEl.setAttribute('role', 'tooltip'); document.body.appendChild(tipEl);
const showTip = a => { if (!a) return tipEl.classList.remove('on'); const r = a.getBoundingClientRect(), [, t, , m] = RAIL[+a.dataset.i];
  tipEl.innerHTML = `<b>${esc(t)}</b>${esc(a.dataset.tip)}`; tipEl.style.top = `${r.top + r.height / 2}px`; tipEl.style.transform = 'translateY(-50%)'; tipEl.classList.add('on'); };
$('rnav').addEventListener('mouseover', e => showTip(e.target.closest('a')));
$('rnav').addEventListener('mouseleave', () => showTip(null));
$('rnav').addEventListener('focusin', e => showTip(e.target.closest('a')));
$('rnav').addEventListener('focusout', () => showTip(null));
$('rnav').addEventListener('click', e => {
  const a = e.target.closest('a'); if (!a) return; e.preventDefault(); showTip(null);
  const [id, , , m] = RAIL[+a.dataset.i];
  $('rnav').querySelectorAll('a').forEach(x => x.setAttribute('aria-current', x === a));
  const key = typeof m === 'function' ? m() : m, el = document.getElementById(id);
  /* 카드 위치로 부드럽게 이동 → 도착하면 상세 창 (요약·주의는 이동만) */
  if (!el) return key && openModal(key);
  const top = Math.max(0, el.getBoundingClientRect().top + scrollY - (key ? Math.max(24, (innerHeight - el.offsetHeight) / 2) : 24));
  /* 천천히 이동 (약 1초, 부드럽게 감속) → 카드 강조 → 잠깐 뒤 상세 창 */
  slideTo(top, key ? 1000 : 900).then(() => {
    if (!key) return;
    el.classList.remove('flash4'); void el.offsetWidth; el.classList.add('flash4');
    setTimeout(() => openModal(key), reduce ? 0 : 450);
  });
});

/* =========================================================
   상세 창 (카드 '자세히')
   ========================================================= */
/* ---------- 상세 창 공통 부품 (UI-011): 핵심 수치 → 시각화 → 표 → 유의사항 순서로 통일 ---------- */
const NUMRE = /^[+\-−±]?[\d,]+(\.\d+)?\s*(%p?|명|일|만|배)?(\s*\(.*\))?$/;
const plain = h => String(h ?? '').replace(/<[^>]+>/g, '').trim();
/* 숫자 열은 자동으로 오른쪽 정렬 (값·단위는 그대로) */
const tbl = (head, rows, cls = '') => {
  const num = head.map((_, j) => rows.length > 0 && rows.some(r => NUMRE.test(plain(r[j]))) && rows.every(r => { const t = plain(r[j]); return !t || t === '—' || t === '기준' || NUMRE.test(t); }));
  return `<div class="t4wrap"><table class="t4 ${cls}"><thead><tr>${head.map((h, j) => `<th${num[j] ? ' class="n"' : ''}>${h}</th>`).join('')}</tr></thead><tbody>${rows.map(r => `<tr>${r.map((c, j) => `<td${num[j] ? ' class="n"' : ''}>${c ?? ''}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`;
};
const kpis = list => { const l = list.filter(Boolean); return l.length ? `<div class="mk4 n${Math.min(l.length, 4)}">${l.map(([lab, val, sub, cls]) => `<div class="${cls || ''}"><small>${lab}</small><b>${val}</b>${sub ? `<span>${sub}</span>` : ''}</div>`).join('')}</div>` : ''; };
/* 홍보 공백·강한 지역의 비교 대상 (LG U+ 2025 시설 분류 기준: 분류명, 같은 분류의 다른 시설 수) */
const PEER_TYPE = { FAC_NMK: ['대형전시/박물관', 25], FAC_SEMA_SEOSOMUN_MAIN: ['대형미술관', 5], FAC_SEMA_NAMSEOUL: ['대형미술관', 5], FAC_SEMA_ARCHIVE: ['대형미술관', 5],
  FAC_SEMA_BUKSEOUL: ['미술관', 112], FAC_SEMA_PHOTO: ['미술관', 112], FAC_SEMA_NJP_MEMORIAL: ['소형갤러리', 354] };
const sec = (title, html, sub = '') => html ? `<section class="ms4"><h4>${title}${sub ? `<small>${sub}</small>` : ''}</h4>${html}</section>` : '';
const notes = list => { const l = list.filter(Boolean); return l.length ? `<aside class="mn4"><b>유의사항</b><ul>${l.map(x => `<li>${x}</li>`).join('')}</ul></aside>` : ''; };
const legend = items => `<div class="ml4">${items.map(([cls, t]) => `<span><i class="${cls}"></i>${t}</span>`).join('')}</div>`;
/* 가로 막대 (항목 비교): rows = [{ l: 라벨 html, v: 값, fmt?, x: 오른쪽 보조 html, cls: 'cur'|'out'|'mute' }] */
const hbar = (rows, fmt = v => fmtN(v), max) => { const mx = max || Math.max(...rows.map(r => Math.abs(r.v || 0)), 1);
  return `<div class="hbm4">${rows.map(r => `<div class="${r.cls || ''}"><span class="l">${r.l}</span><span class="t"><i style="width:${nz(r.v) ? Math.max(1.5, Math.abs(r.v) / mx * 100) : 0}%"></i></span><b>${nz(r.v) ? (r.fmt || fmt)(r.v) : '—'}</b>${r.x !== undefined ? `<em>${r.x}</em>` : ''}</div>`).join('')}</div>`; };
/* 두 값 나란히 (구성비 비교 · 이 시설 vs 평균): rows = [{ l, a, b }] */
const pairbar = (rows, fmt = pctTxt) => { const mx = Math.max(...rows.flatMap(r => [r.a || 0, r.b || 0]), 1);
  return `<div class="pbm4">${rows.map(r => `<div><span class="l">${r.l}</span><span class="t"><i class="a" style="width:${nz(r.a) ? r.a / mx * 100 : 0}%"></i><i class="b" style="width:${nz(r.b) ? r.b / mx * 100 : 0}%"></i></span><b><span class="a">${nz(r.a) ? fmt(r.a) : '—'}</span><span class="b">${nz(r.b) ? fmt(r.b) : '—'}</span></b></div>`).join('')}</div>`; };
/* 양수·음수 비교 (영향 요인 · 민감도): 가운데 0 축 */
const divRows = (rows, fmt) => { const mx = Math.max(...rows.map(r => Math.abs(r.v || 0)), 1);
  return `<div class="dvm4">${rows.map(r => { const w = nz(r.v) ? Math.max(1.5, Math.abs(r.v) / mx * 100) : 0;
    return `<div><span class="l" title="${esc(plain(r.l))}">${r.l}</span><span class="t n">${r.v < 0 ? `<i style="width:${w}%"></i>` : ''}</span><span class="t p">${r.v > 0 ? `<i style="width:${w}%"></i>` : ''}</span><b class="${r.v > 0 ? 'up' : r.v < 0 ? 'dn' : ''}">${nz(r.v) ? fmt(r.v) : '—'}</b></div>`; }).join('')}</div>`; };
/* 범위 비교 (80% 범위): 같은 축 위에 구간 + 점추정 */
const rangeRows = rows => { const ok = rows.filter(r => nz(r.lo) && nz(r.hi)); if (!ok.length) return '';
  const min = Math.min(...ok.map(r => Math.min(r.lo, r.mid ?? r.lo))) * 0.9, max = Math.max(...ok.map(r => Math.max(r.hi, r.mid ?? r.hi))) * 1.05, X = v => (v - min) / (max - min || 1) * 100;
  return `<div class="rgm4">${ok.map(r => `<div class="${r.cls || ''}"><span class="l">${r.l}</span><span class="t"><i style="left:${X(r.lo)}%;width:${X(r.hi) - X(r.lo)}%"></i>${nz(r.mid) ? `<u style="left:${X(r.mid)}%"></u>` : ''}</span><b>${fmtN(r.lo)} ~ ${fmtN(r.hi)}명${nz(r.mid) ? `<small>예상 ${fmtN(r.mid)}명</small>` : ''}</b></div>`).join('')}</div>`; };
/* 주차별: 주차가 적으면(≤4) 묶은 막대, 많으면 선 그래프 */
function weekBars(W) {
  const mx = Math.max(...W.map(w => w.a || 0), 1);
  return `<div class="wbm4">${W.map(w => `<div><div class="cols"><span class="a" style="height:${nz(w.a) ? w.a / mx * 100 : 0}%" title="예상 ${N0(w.a)}명"><em>${K(w.a)}</em></span></div><small>${esc(w.label)}<br>${md(w.start)}~${md(w.end)}</small></div>`).join('')}</div>`;
}
/* 서버의 짧은 꼬리표('전시 참여자 추정' 등)는 문장이 아니므로 요약에서 뺌 */
const longRd = t => typeof t === 'string' && t.trim().length > 14;
const DETAIL = {
  total: () => {
    const g = G();
    const ranges = [nz(V.lo) && nz(V.hi) ? { l: '예상 범위', lo: V.lo, hi: V.hi, mid: V.A, cls: 'cur' } : null,
      !(nz(V.lo) && nz(V.hi)) && V.unc ? { l: '예상 범위', lo: V.unc.with_program_80[0], hi: V.unc.with_program_80[1], mid: V.A, cls: 'cur' } : null].filter(Boolean);
    /* 목표층 예상 인원(보조 정보): AI가 준 값 그대로. 관람 성향을 반영한 값(visitor_weighted)이 있으면 그것을, 없으면 기본 구성비 값 */
    const ta = V.blk('simulation.target_audience'), tw = ta?.visitor_weighted, tv = tw && nz(tw.with_program) ? tw : ta && nz(ta.with_program) ? ta : null;
    const tgt = tv ? sec('목표 연령대 예상 인원', kpis([['목표 연령대', esc(ta.label || '선택한 연령대')], ['예상 인원', `${fmtN(tv.with_program)}명`, '시설 방문객 중', 'hot'], nz(tv.share_pct) && ['시설 방문객 중 비율', pctTxt(tv.share_pct)]]), 'LG U+ 성·연령 구성 기준') : '';
    const two = nz(V.PP) && nz(V.A) && Math.round(V.PP) !== Math.round(V.A), fac = esc(R.plan?.facility?.name || '시설');
    return ['SUMMARY', '예상 관람객 자세히', `
    ${kpis([nz(V.PP) && ['이 전시 관람객', `${N0(V.PP)}명`, '이 전시를 볼 것으로 보이는 인원', 'hot'], two || !nz(V.PP) ? ['시설 전체 방문객', `${N0(V.A)}명`, `운영 기간 ${fac} 전체`, nz(V.PP) ? '' : 'hot'] : null, g && nz(g.probability_pct) && ['목표 달성 가능성', `${Math.round(g.probability_pct)}%`, `${esc(goalWhat(g))} ${N0(g.goal)}명 목표`]])}
    ${two ? sec('두 숫자의 차이', tbl(['구분', '뜻', '예상 인원'], [['<b>이 전시 관람객</b>', '운영 기간에 이 전시를 볼 것으로 보이는 인원', `${N0(V.PP)}명`], ['<b>시설 전체 방문객</b>', `같은 기간 ${fac}을(를) 찾는 전체 방문객 (다른 전시·상설 관람 포함)`, `${N0(V.A)}명`]])) : ''}
    ${sec(two ? '시설 전체 방문객 예상 범위' : '예상 범위', rangeRows(ranges) || `<p class="mt4">${esc(why(V.loWhy) || '이번 결과에는 예상 범위가 없습니다')}</p>`, '10번 중 8번은 이 범위 안에 들도록 계산했습니다')}
    ${tgt}
    ${sec('계산 기준', tbl(['항목', '내용'], [['기준 자료', `${esc(TM.metric)} · ${esc(TM.unit)}`], ['계산 기간', `${md(V.P.aggregated_start_date)} ~ ${md(V.P.aggregated_end_date)}`], ['계산 방법', esc(why(V.P.aggregation_note_code) || '—')]], 'kv4'))}
    ${notes([ranges.length && '예상 범위는 이 일정에 대해 아직 실제 결과와 비교해 보지 않은 값입니다.', tgt && '목표 연령대 인원은 LG U+ 성·연령 구성 비율로 나눈 값입니다.', g && '목표 달성 가능성은 과거 데이터로 계산한 값이며, 달성을 보장하지 않습니다.'])}`, ''];
  },
  weekly: () => { const W = V.weeks, few = W.length <= 4, pk = W.reduce((m, x, i) => nz(x.a) && (m < 0 || x.a > W[m].a) ? i : m, -1);
    return ['WEEKLY', '주차별 관람객', `
    ${kpis([pk >= 0 && ['가장 붐비는 주', `${N0(W[pk].a)}명`, `${esc(W[pk].label)} · ${md(W[pk].start)}~${md(W[pk].end)}`, 'hot'], ['운영 기간', `${W.length}주`, esc(KIND === 'legacy' ? '운영 주차 기준' : '시작일부터 7일씩')]])}
    ${sec('주차별 관람객', few ? weekBars(W) : weeklySVG(W, false))}
    ${sec('주차별 표', tbl(['주차', '날짜', '운영일', '예상 관람객'], W.map(w => [esc(w.label), `${md(w.start)} ~ ${md(w.end)}`, w.days ?? '—', `<b>${N0(w.a)}명</b>`])))}
    ${notes(['시설 전체 방문객 기준입니다.', esc(TM.weekNote)])}`]; },
  region: () => { const lg = LG(), c = lg.catchment || {}, top = c.top_districts || [], gaps = lg.promotion_gaps?.under_reached || [], strong = lg.promotion_gaps?.strong_areas || [], sq = lg.signal_quality?.level;
    const tag = d => { const [, note] = distName(d); return isSeoulGu(d) ? '' : `<em class="tg">${note || '서울 외'}</em>`; };
    /* 비교 대상: 백엔드가 시설 분류·개수를 넘겨주지 않아, 시연 7개 시설은 LG U+ 2025 시설 분류(FACL_MCLS_NM) 기준 값을 표로 둠 */
    const facNm = R.plan?.facility?.name || '이 시설', peer = PEER_TYPE[R.plan?.scenario?.facility_id || R.plan?.facility?.facility_id];
    const peerLong = peer ? `LG U+ 분류상 같은 '${peer[0]}' 시설 ${peer[1]}곳의` : '같은 종류 시설들의', peerShort = peer ? `'${peer[0]}' 시설 ${peer[1]}곳 평균` : '같은 종류 시설 평균';
    return ['REGION', '관람객 거주 지역', `
    ${kpis([nz(c.seoul_share_pct) && ['서울 거주', pctTxt(c.seoul_share_pct)], nz(c.outside_seoul_share_pct) && ['서울 밖 거주', pctTxt(c.outside_seoul_share_pct)], top[0] && ['가장 많이 사는 지역', esc(distName(top[0].district)[0]), pctTxt(top[0].share_pct), 'hot'], sq && ['자료 양', sq === 'HIGH' ? '충분' : '적음']])}
    ${sec('많이 사는 지역', hbar(top.map((d, i) => ({ l: `<span class="rk">${i + 1}</span>${esc(distName(d.district)[0])}${tag(d.district)}`, v: d.share_pct, cls: isSeoulGu(d.district) ? '' : 'out' })), pctTxt), '관람객 중 비율 순')}
    ${gaps.length ? sec('홍보 공백', `<p class="m4-n">${esc(gaps[0].district)} 주민은 ${peerLong} 방문객 중 평균 ${pctTxt(gaps[0].same_type_avg_pct)}를 차지하지만, ${esc(facNm)} 방문객 중에서는 ${pctTxt(gaps[0].this_pct)}입니다. 비슷한 시설에는 가는데 ${esc(facNm)}에는 덜 오는 지역이므로 홍보를 늘릴 여지가 있습니다.</p>${pairbar(gaps.map(g => ({ l: esc(g.district), a: g.this_pct, b: g.same_type_avg_pct })))}${legend([['a', esc(facNm)], ['b', peerShort]])}`, `비슷한 시설보다 ${esc(facNm)}에 덜 오는 지역`) : ''}
    ${strong.length ? sec('이미 잘 오는 지역', `<p class="m4-n">${esc(distName(strong[0].district)[0])} 주민은 ${peerLong} 방문객 중 평균 ${pctTxt(strong[0].same_type_avg_pct)}이지만, ${esc(facNm)} 방문객 중에서는 ${pctTxt(strong[0].this_pct)}입니다. 비슷한 시설보다 ${esc(facNm)}을 더 많이 찾는 지역입니다.</p>${pairbar(strong.map(g => ({ l: esc(g.district), a: g.this_pct, b: g.same_type_avg_pct })))}${legend([['a', esc(facNm)], ['b', peerShort]])}`, `비슷한 시설보다 ${esc(facNm)}에 더 많이 오는 지역`) : ''}
    ${notes(['LG U+ 통신 데이터를 지역별로 모은 비율이며, 개인 정보는 포함하지 않습니다.', '지도에는 서울 25개 구만 표시하고, 서울 밖 지역은 목록에만 표시합니다.',
      nz(c.same_name_district_unknown_city_pct) && `어느 시·도인지 알 수 없는 같은 이름의 구(${pctTxt(c.same_name_district_unknown_city_pct)})는 서울로 계산하지 않았습니다.`,
      (gaps.length || strong.length) && '시설과의 거리는 반영하지 않았습니다. 먼 지역은 원래 덜 오므로, 가까운데도 적게 오는 지역부터 살펴보세요. 실제 홍보 효과는 따로 확인이 필요합니다.'])}`]; },
  segments: () => { const seg = V.blk('segments'), all = [...(seg.all || seg.top || [])].sort((a, b) => (b.expected_visitor_share_pct ?? 0) - (a.expected_visitor_share_pct ?? 0));
    return ['AUDIENCE', '예상 관람객 구성', `
    ${kpis([all[0] && ['가장 많이 올 관람층', esc(all[0].segment), pctTxt(all[0].expected_visitor_share_pct), 'hot'], all.some(x => nz(x.vs_facility_year_pp)) && (() => { const u = [...all].filter(x => nz(x.vs_facility_year_pp)).sort((a, b) => b.vs_facility_year_pp - a.vs_facility_year_pp)[0]; return u && u.vs_facility_year_pp >= 1 ? ['평소보다 많이 오는 층', esc(u.segment), `+${u.vs_facility_year_pp}%p (1년 평균 대비)`] : null; })()])}
    ${sec('성별·연령대별 비율', `${legend([['a', '이 전시 예상 관람객'], ['b', '시설 주변에 머문 사람 (LG U+)']])}${pairbar(all.map(x => ({ l: esc(x.segment), a: x.expected_visitor_share_pct, b: x.lg_presence_share_pct })))}`)}
    ${notes(['시설 주변에 머문 사람의 성별·연령 구성(LG U+)에, 연령대별로 전시를 보러 가는 정도를 반영해 계산했습니다.', '비율만 제공하며 인원으로 바꾸지 않습니다.', ...(all.some(x => nz(x.vs_facility_year_pp)) ? ['평소와 다른 점은 이 시설의 1년 평균 구성과 비교한 값입니다.'] : [])])}`, UNV]; },
  windows: () => { const bw = V.blk('best_windows'), unit = OBJ_UNIT(bw), t0 = bw.top[0];
    /* 증감률 = (후보 일정의 비교 기준값 ÷ 현재안의 같은 값 − 1) × 100. AI가 계산해 준 vs_current_pct 그대로 (기간 길이는 같음) */
    const rows = [{ l: `지금 일정 <small>${md(bw.current?.start_date)} 시작</small>`, v: bw.current?.value, cls: 'cur', x: '기준' },
      ...bw.top.map((t, i) => ({ l: `${i + 1}위 <small>${md(t.start_date)}~${md(t.end_date)}</small>`, v: t.objective_value ?? t.with_program_visitors, x: `${nz(t.vs_current_pct) ? pct1(t.vs_current_pct) : '—'}${pastTag(t)}`, cls: isPast(t.start_date) ? 'mute' : '' }))];
    return ['ALTERNATIVES', '다른 시기에 연다면', `
    ${kpis([['지금 일정', `${N0(bw.current?.value)}명`, `${md(bw.current?.start_date)} 시작 · ${unit}`], t0 && ['가장 좋은 일정', `${N0(t0.objective_value ?? t0.with_program_visitors)}명`, `${md(t0.start_date)} 시작 · 지금 대비 ${nz(t0.vs_current_pct) ? pct1(t0.vs_current_pct) : '—'}`, 'hot'], nz(bw.n_candidates) && ['살펴본 일정', `${N0(bw.n_candidates)}개`, '1년 안 · 같은 기간 길이']])}
    ${sec(`일정별 ${unit}`, hbar(rows, v => `${fmtN(v)}명`), '오른쪽 %는 지금 일정과 비교한 차이')}
    ${sec('일정 상세', tbl(['', '기간', '운영일', unit, '지금 대비'], [['지금 일정', `${md(bw.current?.start_date)} 시작`, '—', `${N0(bw.current?.value)}명`, '기준'],
      ...bw.top.map((t, i) => [`${i + 1}위`, `${md(t.start_date)} ~ ${md(t.end_date)}`, N0(t.operating_days), `<b>${N0(t.objective_value ?? t.with_program_visitors)}명</b>`, nz(t.vs_current_pct) ? pct1(t.vs_current_pct) : '—'])]))}
    ${notes(['운영 기간 길이는 그대로 두고 시작일만 바꿔 계산했습니다. 입력 내용에 자동 적용되지 않습니다.', '후보 일정에 실제로 운영할 수 있는지는 따로 확인해 주세요.'])}`, UNV]; },
  duration: () => { const du = V.blk('duration_options'), hasG = du.options.some(o => nz(o.goal_probability_pct)), opts = [...du.options].sort((a, b) => a.change_days - b.change_days);
    const lb = o => `${o.change_days > 0 ? '+' : '−'}${Math.abs(o.change_days)}일`;
    const rows = [...opts.filter(o => o.change_days < 0).map(o => ({ o })), { cur: true }, ...opts.filter(o => o.change_days > 0).map(o => ({ o }))]
      .map(({ o, cur }) => cur ? { l: `지금 <small>${md(du.current?.end_date)} 종료</small>`, v: du.current?.visitors, cls: 'cur', x: `기준${hasG && nz(du.current?.goal_probability_pct) ? ` · 달성 가능성 ${du.current.goal_probability_pct}%` : ''}` }
        : { l: `${lb(o)} <small>${md(o.end_date)} 종료</small>`, v: o.visitors, x: `${nz(o.change_pct) ? pct1(o.change_pct) : '—'}${hasG && nz(o.goal_probability_pct) ? ` · 달성 가능성 ${o.goal_probability_pct}%` : ''}` });
    return ['DURATION', '운영 기간을 바꾼다면', `
    ${kpis([['지금 기간', `${N0(du.current?.visitors)}명`, `${N0(du.current?.operating_days)}일 운영 · ${md(du.current?.end_date)} 종료`], hasG && nz(du.current?.goal_probability_pct) && ['지금 달성 가능성', `${du.current.goal_probability_pct}%`, ''], ['기준', DU_UNIT(du), du.what === '목표층 인원' ? 'LG U+ 구성 기준' : '']])}
    ${sec(`기간별 ${DU_UNIT(du)}`, hbar(rows, v => `${fmtN(v)}명`), '오른쪽 %는 지금 기간과 비교한 차이')}
    ${sec('기간별 상세', tbl(['변경', '종료일', '운영일', '예상', '지금 대비', '운영일 수만큼 늘었다면', '늘어난 날 하루 평균', ...(hasG ? ['달성 가능성'] : [])], [
      ['지금', md(du.current?.end_date), N0(du.current?.operating_days), `${N0(du.current?.visitors)}명`, '기준', '—', nz(du.current?.daily_avg) ? `${fmtN(du.current.daily_avg)}명` : '—', ...(hasG ? [nz(du.current?.goal_probability_pct) ? du.current.goal_probability_pct + '%' : '—'] : [])],
      ...opts.map(o => [lb(o), md(o.end_date), N0(o.operating_days), `<b>${N0(o.visitors)}명</b>`, nz(o.change_pct) ? pct1(o.change_pct) : '—', nz(o.proportional_rule_pct) ? pct1(o.proportional_rule_pct) : '—', nz(o.added_days_per_day) ? `${fmtN(o.added_days_per_day)}명` : '—', ...(hasG ? [nz(o.goal_probability_pct) ? o.goal_probability_pct + '%' : '—'] : [])])]))}
    ${opts.some(o => longRd(o.reading)) || du.goal_advice ? sec('한 줄 요약', `<ul class="rd4">${opts.filter(o => longRd(o.reading)).map(o => `<li><b>${lb(o)}</b>${esc(o.reading)}</li>`).join('')}${du.goal_advice ? `<li><b>목표 관련</b>${esc(du.goal_advice)}</li>` : ''}</ul>`) : ''}
    ${notes([du.what === '목표층 인원' && 'LG U+ 성·연령 구성 비율로 나눈 목표 연령대 인원입니다.', "'지금 대비'는 기간을 바꾼 결과를 지금 기간과 비교한 값이고, '운영일 수만큼 늘었다면'은 하루 관람객이 그대로라고 가정했을 때의 값입니다. 두 값의 차이가 클수록 늘린 기간의 효과가 큽니다."])}`, UNV]; },
  weekday: () => { const wd = V.blk('weekday_contribution'), rows = wd.rows, wk = rows.filter(r => r.weekday === '토' || r.weekday === '일'), wsum = wk.length ? Math.round(wk.reduce((s, r) => s + (r.share_pct || 0), 0) * 10) / 10 : null;
    return ['WEEKDAY', '요일별 관람객', `
    ${kpis([nz(wsum) && ['주말 비중', `${wsum}%`, '토·일 합계', 'hot'], nz(wd.weekend_vs_weekday_per_day) && ['주말 하루 관람객', `평일의 ${wd.weekend_vs_weekday_per_day}배`], wd.least_loss_weekday && ['하루 더 쉰다면', `${esc(wd.least_loss_weekday)}요일`, nz(wd.least_loss_per_closure_day) ? `하루 약 ${fmtN(wd.least_loss_per_closure_day)}명 줄어듦` : '']])}
    <div class="wdm4">${sec('요일별 비중', weekdayCard('donut'))}${sec('요일별 하루 평균', hbar(rows.map(r => ({ l: `${esc(r.weekday)}요일${r.weekday === wd.least_loss_weekday ? ' <span class="tag4 vio">쉬어도 영향 적음</span>' : ''}`, v: r.per_day, cls: r.weekday === '토' || r.weekday === '일' ? 'hot' : '' })), v => `${fmtN(v)}명`))}</div>
    ${sec('요일별 표', tbl(['요일', '운영일', '관람객', '비중', '하루 평균'], rows.map(r => [`${esc(r.weekday)}요일`, N0(r.days), `${N0(r.visitors)}명`, nz(r.share_pct) ? `${r.share_pct}%` : '—', `${N0(r.per_day)}명`])))}
    ${notes(['시설 전체 방문객 기준이며, 문을 여는 날만 더했습니다.', '주말 비중은 토·일을 더한 값입니다.'])}`, UNV]; },
  explain: () => { const ex = V.blk('explain'), se = V.blk('sensitivity'), items = [...ex.drivers].filter(d => nz(d.visitors)).sort((a, b) => b.visitors - a.visitors);
    return ['EXPLAIN', '관람객 수에 영향을 준 요인', `
    ${kpis([nz(ex.with_program) && ['시설 전체 방문객', `${fmtN(ex.with_program)}명`, '', 'hot'], se?.robustness && ['조건에 따른 변동 폭', esc(se.robustness), nz(se.max_min_spread_pct) ? `날씨·전시 반응에 따라 최대 ${se.max_min_spread_pct}% 차이` : '']])}
    ${sec('요인별 영향', divRows(items.map(d => ({ l: esc(drvName(d.driver)), v: d.visitors })), v => `${sgn(v)}${fmtN(Math.abs(v))}명`), '이 요인이 없었다면 방문객이 얼마나 달라지는지')}
    ${se?.scenarios?.length ? sec('조건이 달라진다면', divRows(se.scenarios.map(x => ({ l: esc(SCN(x.scenario)), v: x.vs_base_pct })), v => pct1(v)) + tbl(['조건', '시설 전체 방문객', '평년 대비'], se.scenarios.map(x => [esc(SCN(x.scenario)), `<b>${N0(x.with_program)}명</b>`, nz(x.vs_base_pct) ? pct1(x.vs_base_pct) : '—'])), '평년 날씨일 때와 비교') : ''}
    ${checksHTML()}
    ${notes(['여러 요인이 서로 겹쳐 있어 요인별 숫자를 더해도 전체와 같지 않습니다.'])}`, UNV]; },
  checks: () => ['CHECKS', '운영 전 점검', `${checksHTML()}${notes(['점검 항목별 결과만 표시합니다.'])}`],
  interview: () => { const iv = V.blk('interview'), S = iv.summary || {};
    const bar = (o, top) => { const ps = ivPairs(o).filter(([, v]) => nz(v)).sort((a, b) => b[1] - a[1]); if (!ps.length) return ''; const mx = Math.max(...ps.map(p => p[1]), 1); return `<div class="hb4">${ps.map(([l, v], i) => `<div><span class="l">${esc(l)}</span><span class="bar4"><i style="width:${v / mx * 100}%"></i></span><b>${pctTxt(v)}</b></div>`).join('')}</div>`; };
    /* 걸림돌·경로·의향: 값이 있는 것만 카드로, 개수에 맞춰 열 수가 바뀌어 빈 칸이 생기지 않음 */
    const boxes = [['방문 의향', bar(S.intent_pct)], ['망설이는 이유', bar(S.barrier_pct, S.barrier_top)], ['전시를 알게 되는 곳', bar(S.channel_pct, S.channel_top)]].filter(([, h]) => h);
    const ans = iv.answers || [], legacy = ans.some(a => a.age || a.sex || a.district || nz(a.visit_probability));
    const table = !ans.length ? '' : legacy
      ? tbl(['연령', '성별', '지역', '방문 의향', '의견'], ans.map(a => [esc(a.age), esc(a.sex), esc(a.district), nz(a.visit_probability) ? a.visit_probability.toFixed(2) : '—', esc(a.comment || '')]))
      : `<div class="t4wrap"><table class="t4 iva4"><colgroup><col class="n"><col class="i"><col class="w"><col class="b"><col class="ch"><col class="c"></colgroup><thead><tr><th>#</th><th>관심도</th><th>방문 의향</th><th>망설이는 이유</th><th>알게 되는 곳</th><th>의견</th></tr></thead><tbody>${ans.map((a, i) => `<tr><td>${i + 1}</td><td>${nz(a.interest) ? `${esc(a.interest)}<small>/5</small>` : '—'}</td><td>${a.intent ? `<span class="tag4 ${IV_INTENT[a.intent] || 'gr'}">${esc(a.intent)}</span>` : '—'}</td><td>${a.barrier ? esc(a.barrier) : '—'}</td><td>${a.channel ? esc(a.channel) : '—'}</td><td class="cm">${esc(a.comment || '')}${a.would_change_mind ? `<small>이렇다면 가 보겠다: ${esc(a.would_change_mind)}</small>` : ''}</td></tr>`).join('')}</tbody></table></div>`;
    const ip = ivPairs(S.intent_pct).find(([l]) => l === '가겠다');
    return ['INTERVIEW', '가상인터뷰', `<p class="ivd4">${IV_DISC}</p>
      ${kpis([['응답', `${N0(ans.length || iv.n_personas)}명`, '관람객 유형별 가상 인물'], nz(S.interest_mean) && ['평균 관심도', `${(+S.interest_mean).toFixed(1)} / 5`, '', 'hot'], ip && nz(ip[1]) && ["방문 의향 '가겠다'", pctTxt(ip[1])], nz(S.visit_probability_mean) && ['평균 방문 의향', S.visit_probability_mean <= 1 ? (+S.visit_probability_mean).toFixed(2) : `${Math.round(S.visit_probability_mean)}%`]])}
      ${boxes.length ? `<div class="ivm4 n${boxes.length}">${boxes.map(([t, h]) => `<section><h4>${t}</h4>${h}</section>`).join('')}</div>` : ''}
      ${table ? sec(`개별 응답 (${N0(ans.length)}건)`, table) : ''}
      ${(iv.caveats || []).length ? sec('읽을 때 참고', `<ul class="rd4">${iv.caveats.map(c => `<li>${esc(c)}</li>`).join('')}</ul>`) : ''}
      ${notes([iv.data_basis === 'SYNTHETIC_PERSONAS_MINIMAL_PROGRAM' && '일반 합성 인물과 최소한의 기획안 조건으로 생성했습니다. LG 구성비·실제 설문 응답·시설별 근거는 사용하지 않았습니다.', '관람객 수 계산에는 쓰이지 않습니다.'])}`, '<span class="tag4 vio">가상 응답</span>']; },
  decision: () => { const dc0 = V.blk('decision_card'), dc = { ...dc0, rows: (dc0.rows || []).map(dcRow) }, src = [['simulator', '관람 기록 분석'], ['lg', 'LG U+ 데이터'], ['interview', '가상인터뷰']];
    const nb = b => dc.rows.filter(r => r.basis === b).length;
    return ['DECISION', DC_TITLE, `<div class="dcd4">${dc.rows.map((r, i) => `<section><div class="q"><span>Q${i + 1}. ${esc(r.question)}</span>${dcBasis(r)}</div><b>${esc(r.answer)}</b>
      <dl>${src.filter(([k]) => r[k] && r[k] !== '-').map(([k, l]) => `<div><dt>${l}</dt><dd>${esc(r[k])}</dd></div>`).join('')}</dl>
      ${(r.consistency || []).length ? `<p class="m4-n">${r.consistency.map(esc).join(' · ')}</p>` : ''}</section>`).join('')}</div>${notes([DC_NOTICE])}`, '']; },
  plan: () => { const rp = RP(), cu = rp.result?.current || {}, re = rp.result?.recommended || {}; return ['RECOMMENDED', '추천 일정 비교', `
    ${kpis([['지금 일정', `${N0(cu.visitors)}명`, nz(cu.goal_probability_pct) ? `달성 가능성 ${cu.goal_probability_pct}%` : `${md(R.plan?.scenario?.start_date)} ~ ${md(R.plan?.scenario?.end_date)}`],
      rp.recommended_plan && ['추천 일정', `${N0(re.visitors ?? re.with_program_visitors)}명`, `${nz(re.goal_probability_pct) ? `달성 가능성 ${re.goal_probability_pct}% · ` : ''}${md(rp.recommended_plan.start_date)} ~ ${md(rp.recommended_plan.end_date)}${isPast(rp.recommended_plan.start_date) ? ' · 지난 날짜' : ''}`, 'hot'], rp.verdict && ['요약', esc(rp.verdict)]])}
    ${nz(cu.visitors) && nz(re.visitors ?? re.with_program_visitors) ? sec('시설 전체 방문객 비교', hbar([{ l: '지금 일정', v: cu.visitors, cls: 'cur' }, { l: '추천 일정', v: re.visitors ?? re.with_program_visitors }], v => `${fmtN(v)}명`)) : ''}
    ${rp.recommended_plan ? `<h4 class="mh4">지금 일정 · 추천 일정</h4>` + tbl(['', '기간', '운영일', '휴관', '시설 전체 방문객', '달성 가능성'], [
      ['지금 일정', `${md(R.plan?.scenario?.start_date)} ~ ${md(R.plan?.scenario?.end_date)}`, curOps() ?? '—', fmtClosed(R.plan?.scenario?.operating_schedule?.days_of_week, R.plan?.scenario?.operating_schedule?.closed_dates), `${N0(rp.result?.current?.visitors)}명`, nz(rp.result?.current?.goal_probability_pct) ? rp.result.current.goal_probability_pct + '%' : '—'],
      ['<b>추천 일정</b>', `${md(rp.recommended_plan.start_date)} ~ ${md(rp.recommended_plan.end_date)}`, N0(rp.recommended_plan.operating_days), fmtClosed(rp.recommended_plan.days_of_week, rp.recommended_plan.closed_dates), `<b>${N0(rp.result?.recommended?.visitors)}명</b>`, nz(rp.result?.recommended?.goal_probability_pct) ? rp.result.recommended.goal_probability_pct + '%' : '—']]) : ''}
    ${(rp.changes || []).length ? `<h4 class="mh4">바꾸는 항목</h4>${tbl(['항목', '지금', '추천', '이유', '자료'], rp.changes.map(c => [`<b>${esc(c.item)}</b>`, esc(c.current), esc(c.recommended), esc(c.why), esc(c.source || '')]))}` : ''}
    ${(rp.optional || []).length ? `<h4 class="mh4">선택 조정</h4><ul class="rd4">${rp.optional.map(o => `<li>${esc(typeof o === 'string' ? o : `${o.item || ''} ${o.recommended || ''} ${o.why || ''}`)}</li>`).join('')}</ul>` : ''}
    ${(rp.actions || []).length ? `<h4 class="mh4">함께 할 일</h4>${tbl(['영역', '할 일', '자료'], rp.actions.map(a => [esc(a.area), esc(a.action), esc(a.source || '')]))}` : ''}
    ${notes(['지금 일정과 비교해 계산한 참고 일정입니다. 입력 내용에 자동 적용되지 않으며, 추천 기간에 실제로 운영할 수 있는지는 따로 확인해 주세요.', ...(rp.notes || []).map(esc)])}`, UNV]; }
};
function checksHTML() {
  const ck = V.blk('checks'); if (!ck?.items?.length) return '';
  const ord = { WARN: 0, INFO: 1, OK: 2 };
  return sec('운영 전 점검', `<ul class="chk4">${[...ck.items].sort((a, b) => (ord[a.level] ?? 3) - (ord[b.level] ?? 3)).map(it => { const [t, c] = LEVEL[it.level] || [it.level, 'gr']; return `<li title="${esc(it.code)}"><span class="tag4 ${c}">${esc(t === 'WARN' ? '주의' : t)}</span><b>${esc(checkTxt(it.code))}</b></li>`; }).join('')}</ul>`);
}
let lastF = null;
/* 상세 창에 필요한 블록 (없으면 '현재 미지원' 창) */
const NEED = { region: ['simulation.lgu_insights', '관람객 거주 지역'], segments: ['segments', '예상 관람객 구성'], windows: ['best_windows', '다른 시기에 연다면'], duration: ['duration_options', '운영 기간을 바꾼다면'],
  weekday: ['weekday_contribution', '요일별 관람객'], explain: ['explain', '관람객 수에 영향을 준 요인'], interview: ['interview', '가상인터뷰'], decision: ['decision_card', DC_TITLE], plan: ['recommended_plan', '추천 일정 비교'], checks: ['checks', '운영 전 점검'] };
const hasData = id => ({ region: () => LG(), segments: () => V.blk('segments')?.all?.length || V.blk('segments')?.top?.length, windows: () => V.blk('best_windows')?.top?.length, duration: () => V.blk('duration_options')?.options?.length,
  weekday: () => V.blk('weekday_contribution')?.rows?.length, explain: () => V.blk('explain')?.drivers?.length, interview: () => V.blk('interview')?.status !== undefined ? V.blk('interview').status === 'COMPLETED' && V.blk('interview').meaningful !== false : !!V.blk('interview'), decision: () => V.blk('decision_card')?.rows?.length, plan: () => RP(), checks: () => V.blk('checks')?.items?.length }[id] || (() => true))();
const AI_MODAL = ['windows', 'duration', 'weekday', 'explain', 'segments'];
function openModal(id) {
  const f = DETAIL[id]; if (!f) return;
  let k, t, body, badge = '';
  if (!hasData(id)) { const [key, title] = NEED[id] || [id, '자세히']; [k, t, body] = ['현재 미지원', title, naBody(key) + '<p class="m4-n">이번 결과에는 이 항목이 없습니다.</p>']; }
  else { try { [k, t, body, badge = ''] = f(); } catch (e) { console.error(e); [k, t, body] = ['', '자세히', empty('상세 내용을 표시하지 못했습니다', '')]; } }
  /* AI 참고 분석(ai_insights) 상세 창에는 공통 '독립 검증 안 됨' 안내를 맨 위에 */
  /* AI 참고 분석: 머리의 배지 + 유의사항 첫 줄로 (본문 위 큰 안내 상자 대신) */
  if (false && hasData(id) && AI_MODAL.includes(id) && R.insights && !R.insights.verified) {   // 11/26: 상세 창마다 붙던 같은 안내는 맨 아래 한 곳으로
    if (!badge) badge = UNV;
    const li = '<li>AI가 산출한 참고 추정치이며, 정확도는 별도로 검증되지 않았습니다.</li>';
    body = body.includes('<aside class="mn4"><b>유의사항</b><ul>') ? body.replace('<aside class="mn4"><b>유의사항</b><ul>', '<aside class="mn4"><b>유의사항</b><ul>' + li) : body + `<aside class="mn4"><b>유의사항</b><ul>${li}</ul></aside>`;
  }
  $('m4K').textContent = k; $('m4T').textContent = t; $('m4Bd').innerHTML = badge; $('m4Bd').hidden = !badge; $('m4B').innerHTML = body; $('m4B').parentElement.scrollTop = 0;
  lastF = document.activeElement; $('modal4').hidden = false; $('modal4').classList.remove('in'); void $('modal4').offsetWidth; $('modal4').classList.add('in'); document.body.classList.add('m4open'); $('m4X').focus({ preventScroll: true });
}
function closeModal() { if ($('modal4').hidden) return; $('modal4').hidden = true; document.body.classList.remove('m4open'); lastF && lastF.focus && lastF.focus(); lastF = null; }
document.addEventListener('click', e => { const b = e.target.closest('.more4[data-m]'); if (b) openModal(b.dataset.m); });
$('m4X').onclick = closeModal; $('m4S').onclick = closeModal;
document.addEventListener('keydown', e => {
  if ($('modal4').hidden) return;
  if (e.key === 'Escape') closeModal();
  if (e.key === 'Tab') { const f = [...$('modal4').querySelectorAll('button, [href], [tabindex]:not([tabindex="-1"])')]; const i = f.indexOf(document.activeElement);
    if (e.shiftKey && i <= 0) { e.preventDefault(); f[f.length - 1].focus(); } else if (!e.shiftKey && i === f.length - 1) { e.preventDefault(); f[0].focus(); } }
});
