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
  INTERVAL_NOT_VALIDATED_FOR_SCHEDULE: '이 일정의 공식 예측 범위는 아직 검증되지 않았습니다',
  WEEKLY_INTERVAL_UNAVAILABLE: '주차별 예측 범위는 제공되지 않습니다',
  REQUEST_OPERATING_DAYS_ONLY: '요청 기간의 운영일만 더한 값입니다',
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
  OPERATING_DAYS: '운영일 수 확인',
  SCHEDULE_OVERLAP: '동일 기간 기존 전시·행사 중복',
  CROWDING: '예상 혼잡도 과거 범위 이내 확인',
  HOLIDAYS: '기간 내 공휴일 포함 (공휴일 관람객 과소 예측 경향)',
  DISTRICT_EVENTS: '동일 지역 문화행사 확인',
  BLOCKBUSTER_POTENTIAL: '흥행 잠재력 높음 · 비슷한 유형의 과거 전시 대부분이 예상보다 2배 이상 많은 관람객을 기록했습니다'
};
const checkTxt = c => CHECK_KO[c] || '추가 점검 항목';
const codeLike = t => /^[A-Z0-9_]{6,}$/.test(String(t || ''));
const LEVEL = { OK: ['확인', 'ok'], INFO: ['참고', 'gr'], WARN: ['주의', 'yl'] };
/* AI 판정 라벨(reliability: 순위 신뢰 가능 · 우세 가능성 · 차이 불확실 등)은 화면에 표시하지 않음 (11/19). 응답 필드는 그대로 둠 */
const reli = () => '';
/* 추천 후보 날짜: 오늘보다 앞이면 '지난 날짜' (신청할 수 없는 참고 계산). AI 날짜는 바꾸지 않음 */
const todayKey = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`; };
const isPast = s => typeof s === 'string' && s.slice(0, 10) < todayKey();
const pastTag = t => isPast(t?.start_date) ? '<span class="tag4 gr">지난 날짜</span>' : '';
const UNV = '<span class="tag4 vio">참고 추정 · 미검증</span>';
const AIREF = '<span class="tag4 vio" title="AI 산출 참고값 · 정확도 별도 검증 전">참고 추정</span>';   // 요약 카드용 짧은 상태 배지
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
const card = (id, title, body, { right = '', cls = '' } = {}) => `<article class="c4 ${cls}" id="${id}"><div class="c4-h"><span>${title}</span><span class="c4-r">${right}</span></div>${body}</article>`;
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
    /* 2026-11-28: 기능 추가 전에 계산된 결과(운영 조건 시뮬레이션·연령대별 비중 없음)를 열면, 같은 입력으로 한 번 자동 재시뮬레이션해
       항상 현재 입력에 대한 최신 결과를 보여 줌(저장된 예전 결과를 그대로 보여 주지 않음) */
    const a_ = AD(), rec_ = store.get();
    if (a_ && (!a_.condition_search || !a_.schedule_plans || !a_.audience_fit?.age_share) && rec_?.body && !rec_.upgraded && app.newRun) {
      app.newRun(rec_.body, rec_.facility_name); store.patch({ upgraded: true }); return;   // 새 기록에 표시 → 다시 반복하지 않음
    }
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
  RAIL = AD() ? RAIL_AD : RAIL_V32;   // 채택안(2026-11-27): adopted 블록이 있으면 채택 기능 5개 구성
  safe(AD() ? renderHeroAD : renderHero, 's-sum', '중요 요약');
  safe(AD() ? renderJudgeAD : renderJudge, 'judgeTop', AD() ? '운영 일정 · 타깃 카드' : 'AI 종합 판단 · 지역 카드');
  safe(AD() ? renderMoreAD : renderMore, 'moreGrid', '더 살펴보기');
  safe(renderNote, 'limits', '해석 주의');
  safe(renderRail, null, '섹션 이동');
  requestAnimationFrame(fitFirstScreen);
  requestAnimationFrame(revealAD);
}
/* 11/19 첫 화면 = 핵심 결과 + AI 종합 판단 · 지역 카드까지. 남는 높이만큼 두 카드를 세로로 늘려 '상세 분석'이 첫 화면에 보이지 않게 함 (넓은 화면만) */
function fitFirstScreen() {
  const el = document.getElementById('judgeTop'), hero = document.getElementById('s-sum');
  if (!el || !hero) return;
  el.style.minHeight = hero.style.minHeight = '';
  if (AD()) return;   // 채택안 화면은 카드 높이를 내용대로(빈 공간 없이)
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
$('resAgain').onclick = () => app.newInput();
$('resEdit').onclick = () => app.editInput();
/* 11/29 [시연] 발표로 돌아가기: 첫 화면(발표 본문)으로 전환한 뒤 '실제 서비스 시작' 다음 파트(06 기대효과)에서 이어 감 */
$('resDeck').onclick = () => {
  app.go('intro');
  requestAnimationFrame(() => requestAnimationFrame(() => {
    const el = document.getElementById('p-effect'); if (!el) return;
    const topH = document.getElementById('introTop')?.getBoundingClientRect().height || 64;
    scrollTo(0, Math.max(0, el.getBoundingClientRect().top + scrollY - topH + 1));
  }));
};                          // 지난 입력 조건을 그대로 채운 입력 화면                          // 빈 입력 화면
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
const OBJ_UNIT = bw => bw?.objective === 'target' ? '목표층 참고 인원' : bw?.objective === 'delta' ? '비교 기준값' : '예상 관람객';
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
  $('rMeta').textContent = [f.name, sc.start_date && `${fmtD(parseD(sc.start_date))} ~ ${md(sc.end_date)}`, nz(ops) && `운영 ${ops}일`, off && `${off} 휴관`, (tAges || tGen) && `목표층 ${[tAges, tGen].filter(Boolean).join(' ')}`, feeT && `요금 ${feeT}`, g && nz(g.goal) && `${g.what && /^목표/.test(g.what) ? g.what : `목표 ${g.what || ''}`.trim()} ${fmtN(g.goal)}명`].filter(Boolean).join(' · ');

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
  return `<svg viewBox="0 0 ${w} 104" width="100%" class="rng4" role="img" aria-label="${dashed ? '참고 추정' : '공식'} 80% 범위 ${fmtN(lo)}~${fmtN(hi)}명, 예측 ${fmtN(mid)}명">
    <defs></defs>
    <rect x="${pad}" y="44" width="${w - pad * 2}" height="30" rx="15" fill="#F1F0F5"/>
    <rect x="${X(lo)}" y="44" width="${Math.max(6, X(hi) - X(lo))}" height="30" rx="15" fill="#F7B4D6" opacity="${dashed ? .85 : 1}"/>
    <circle cx="${X(mid)}" cy="59" r="12" fill="#E6007E" stroke="#fff" stroke-width="4"/>
    <text x="${X(lo)}" y="30" font-size="15" font-weight="700" fill="#E6007E" text-anchor="${X(lo) < 60 ? 'start' : 'middle'}">${fmtN(lo)}</text>
    <text x="${X(hi)}" y="30" font-size="15" font-weight="700" fill="#E6007E" text-anchor="${X(hi) > w - 60 ? 'end' : 'middle'}">${fmtN(hi)}</text>
    <text x="${X(mid)}" y="100" font-size="15" font-weight="800" fill="#0F172A" text-anchor="middle">${fmtN(mid)}명</text></svg>`;
}
/* 2026-12-01 두 겹 범위: 넓게 보면(80%, 보라) 위에 가능성 높은 범위(50%, 분홍). 막대는 data-band 로 설명 풍선과 연결 */
function bandSVG(lo, hi, lo5, hi5, mid, w = 560) {
  const pad = 8, min = Math.min(lo, mid) * 0.82, max = Math.max(hi, mid) * 1.08, X = v => pad + (v - min) / (max - min || 1) * (w - pad * 2);
  const near = X(hi5) - X(lo5) < 120;   // 50% 범위가 좁으면 양 끝 숫자를 바깥쪽으로
  return `<svg viewBox="0 0 ${w} 112" width="100%" class="rng4 rb5-svg" role="img" aria-label="가능성 높은 범위 ${fmtN(lo5)}~${fmtN(hi5)}명, 넓게 보면 ${fmtN(lo)}~${fmtN(hi)}명, 예상 ${fmtN(mid)}명">
    <rect x="${pad}" y="40" width="${w - pad * 2}" height="32" rx="16" fill="#F1F0F5"/>
    <rect class="rb5-b rb5-b80" data-band="80" x="${X(lo)}" y="40" width="${Math.max(6, X(hi) - X(lo))}" height="32" rx="16" fill="#D9D4FA"/>
    <rect class="rb5-b rb5-b50" data-band="50" x="${X(lo5)}" y="40" width="${Math.max(6, X(hi5) - X(lo5))}" height="32" rx="16" fill="#F59BC9"/>
    <circle cx="${X(mid)}" cy="56" r="11" fill="#E6007E" stroke="#fff" stroke-width="4" pointer-events="none"/>
    <text x="${X(lo)}" y="27" font-size="13.5" font-weight="700" fill="#5B53B8" text-anchor="${X(lo) < 60 ? 'start' : 'middle'}">${fmtN(lo)}</text>
    <text x="${X(hi)}" y="27" font-size="13.5" font-weight="700" fill="#5B53B8" text-anchor="${X(hi) > w - 60 ? 'end' : 'middle'}">${fmtN(hi)}</text>
    <text x="${X(lo5)}" y="92" font-size="13.5" font-weight="700" fill="#B0005E" text-anchor="${near ? 'end' : 'middle'}">${fmtN(lo5)}</text>
    <text x="${X(hi5)}" y="92" font-size="13.5" font-weight="700" fill="#B0005E" text-anchor="${near ? 'start' : 'middle'}">${fmtN(hi5)}</text></svg>`;
}
/* 범위 설명(사람이 쓰는 말투). rc = forecast.range_check(E202 검증 수치), few = 학습 사례가 적은 시설 */
function bandTip(band, lo, hi, lo5, hi5, rc, few) {
  const chk = rc && rc.n ? `지난 ${rc.years ? rc.years.split('·').length + '개 해' : '몇 해'} 실제 공연·전시 ${N0(rc.n)}건에 맞춰 보니 ${band === '50' ? rc.hit_50_pct : rc.hit_80_pct}%가 실제로 이 범위 안에 들었습니다.` : '';
  const warn = few ? '이 공간은 과거 사례가 적어서 실제 관람객이 이 범위를 벗어날 수도 있습니다.' : '';
  return band === '50'
    ? { t: '가능성 높은 범위 · 약 50%', b: `관람객 수가 가장 몰릴 것으로 보이는 구간입니다. 같은 조건으로 열 번 연다면 다섯 번쯤은 ${fmtN(lo5)}~${fmtN(hi5)}명 사이에서 끝납니다. 좌석, 안내 인력, 홍보물 수량은 이 범위를 보고 정하면 됩니다.`, n: [chk, warn] }
    : { t: '넓게 보면 · 약 80%', b: `예상보다 적게 오거나 많이 오는 경우까지 넣은 구간입니다. 열 번 중 여덟 번은 ${fmtN(lo)}~${fmtN(hi)}명 사이에 들어옵니다. ${fmtN(lo)}명보다 적게 오거나 ${fmtN(hi)}명보다 많이 오는 경우는 각각 열 번에 한 번 정도입니다. 손익을 따질 때는 ${fmtN(lo)}명을, 대기 공간이나 추가 회차는 ${fmtN(hi)}명을 기준으로 준비합니다.`, n: [chk, warn] };
}
function bindBands(lo, hi, lo5, hi5, rc, few) {
  const box = $('rb5'), tip = $('rb5Tip');
  if (!box || !tip) return;
  let pinned = null;
  const show = band => {
    if (!band) { box.removeAttribute('data-on'); tip.hidden = true; return; }
    const x = bandTip(band, lo, hi, lo5, hi5, rc, few);
    box.setAttribute('data-on', band);
    tip.innerHTML = `<b>${esc(x.t)}</b><p>${esc(x.b)}</p>${x.n.filter(Boolean).map(s => `<small>${esc(s)}</small>`).join('')}`;
    tip.hidden = false;
  };
  const pick = e => e.target.closest?.('[data-band]')?.getAttribute('data-band') || null;
  box.addEventListener('mouseover', e => { if (!pinned) show(pick(e)); });
  box.addEventListener('mouseleave', () => { if (!pinned) show(null); });
  box.addEventListener('focusin', e => show(pick(e)));
  box.addEventListener('focusout', () => { if (!pinned) show(null); });
  box.addEventListener('click', e => {   // 터치 화면: 눌러서 열고, 같은 범위를 다시 누르면 닫힘
    const b = pick(e);
    pinned = b && pinned !== b ? b : null;
    show(pinned);
  });
}
function ring(p, size = 132, label = '목표 달성 가능성') {
  const r = 52, c = 2 * Math.PI * r;
  return `<svg viewBox="0 0 132 132" width="${size}" height="${size}" role="img" aria-label="${label} ${p}%">
    <circle cx="66" cy="66" r="${r}" fill="#fff" stroke="#F3EEF7" stroke-width="14"/>
    <circle cx="66" cy="66" r="${r}" fill="none" stroke="#E6007E" stroke-width="14" stroke-linecap="round" stroke-dasharray="${(c * p / 100).toFixed(1)} ${c.toFixed(1)}" transform="rotate(-90 66 66)"/>
    <text x="66" y="77" text-anchor="middle" font-size="30" font-weight="800" fill="#0F172A">${p}%</text></svg>`;
}
function renderHero() {
  const { A, lo, hi, unc } = V, sc = R.plan?.scenario || {}, st = sc.start_date ? parseD(sc.start_date) : null;
  const chips = [TM.metric, st && !isNaN(st) && SEASON(st.getMonth()), `${KIND === 'legacy' ? '운영 주차' : '7일 구간'} ${V.weeks.length}개`];
  if (R.data_mode === 'MOCK') chips.push('예시 데이터'); else if (KIND === 'local' || NOTE?.unverified) chips.push('정확도 검증 전');
  const head = nz(A) ? `운영 기간 시설 예상 관람객은<br><em>약 <span id="heroN">${fmtN(A)}</span>명</em>입니다.` : '예상 관람객을<br>받지 못했습니다.';
  const line = nz(lo) && nz(hi) ? `80% 범위 <b>${fmtN(lo)} ~ ${fmtN(hi)}명</b>`
    : unc ? `AI 참고 80% 범위 <b>${fmtN(unc.with_program_80[0])} ~ ${fmtN(unc.with_program_80[1])}명</b> <span class="tag4 vio">일정별 미검증</span>`
    : `80% 범위 <b class="na">미검증</b> <small>${esc(why(V.loWhy))}</small>`;
  let rng;
  if (nz(lo) && nz(hi) && nz(A)) rng = `<div class="hr4-k">예상 관람객 80% 범위</div>${rangeSVG(lo, hi, A)}`;
  else if (unc && nz(A)) rng = `<div class="hr4-k">AI 참고 80% 범위 <span class="tag4 vio">AI 참고 · 일정별 미검증</span></div>${rangeSVG(unc.with_program_80[0], unc.with_program_80[1], A, { dashed: true })}`;
  else rng = `<div class="hr4-k">예상 관람객 80% 범위</div><div class="norng4"><b>범위 미검증</b><span>${esc(why(V.loWhy) || '예측 범위가 제공되지 않았습니다')}</span></div>`;
  /* 아래 칸: 목표 달성 수치 (목표 인원을 넣었을 때만). 포함·미포함 비교는 표시하지 않음 (11/19) */
  const g = G();
  let low = '';
  if (g && nz(g.probability_pct)) low = `<div class="hgoal4"><div><b>목표 달성 수치</b><span class="hgoal4-t"><span class="tag4 vio">AI 참고 · 미검증</span></span><span>${g.what && /^목표/.test(g.what) ? esc(g.what) : `목표 ${esc(g.what || '')}`.trim()} ${N0(g.goal)}명 · 예측 ${N0(g.predicted)}명</span><small class="hgoal4-n">모델 기준 추정치이며 달성을 보장하지 않습니다.</small></div>${ring(Math.max(0, Math.min(100, Math.round(g.probability_pct))))}</div>`;
  $('s-sum').innerHTML = `<div class="h4-l"><div class="hchips4">${chips.filter(Boolean).map(c => `<span class="hchip4">${esc(c)}</span>`).join('')}</div>
      <h1 id="heroH">${head}</h1>${nz(V.PP) ? `<p class="h4-pp">참여 예측 인원은 <b>약 ${fmtN(V.PP)}명</b>입니다.</p>` : ''}${nz(V.PP) && POT() ? `<p class="h4-pp2"><span class="tag4 vio">흥행 시나리오</span>흥행하면 약 <b>${fmtN(POT().scenario_participants)}명</b>까지 늘 수 있습니다 <small>(참여 예측의 ${POT().scenario_multiplier}배)</small></p>` : ''}<p class="h4-line">${line}</p>${more('total')}</div>
    <div class="h4-r">${rng}${low ? `<hr>${low}` : ''}</div>`;
  if (nz(A) && !reduce) { const el = $('heroN'), t0 = performance.now(); const stp = t => { const k = Math.min(1, (t - t0) / 1400); el.textContent = fmtN(A * (1 - Math.pow(1 - k, 3))); if (k < 1) requestAnimationFrame(stp); }; requestAnimationFrame(stp); }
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
const pairRecWeek = () => `<div class="pair4">${recCard()}${card('c-week', '주차별 관람객', weeklySVG(V.weeks, true), { right: more('weekly') })}</div>`;
function renderJudge() {
  $('judgeTop').innerHTML = `<div class="jl4">${hasDecision() ? decisionCard() : pairRecWeek()}</div><div class="jr4">${regionCard()}</div>`;
}
function recCard() {
  const rp = RP(), bw = V.blk('best_windows'), top = bw?.top?.[0];
  if (rp?.recommended_plan) {
    const rec = rp.result?.recommended || {}, gp = rec.goal_probability_pct;
    return `<article class="c4 grad" id="c-rec"><div class="c4-h"><span>AI 추천 일정</span>${more('plan', '비교 보기')}</div>
      <p class="rec-t">${isPast(rp.recommended_plan.start_date) ? `${mdKo(rp.recommended_plan.start_date)} 시작안<br>(지난 날짜)` : `${mdKo(rp.recommended_plan.start_date)} 시작안<br>${esc(rp.verdict||'')}`}</p>
      <div class="rec-box"><small>예상 관람객${nz(gp) ? ' · 목표 달성 가능성' : ''}</small><b>${N0(rec.visitors ?? rec.with_program_visitors)}${nz(gp) ? ` · ${gp}%` : '명'}</b></div>
      <p class="rec-f">${isPast(rp.recommended_plan.start_date) ? '지난 날짜로 신청 불가. ' : ''}참고 추정치이며 입력 조건에 자동 반영되지 않습니다.</p></article>`;
  }
  if (top) return `<article class="c4 grad" id="c-rec"><div class="c4-h"><span>AI 추천 일정</span>${more('windows', '비교 보기')}</div>
      <p class="rec-t">${nz(top.vs_current_pct) && top.vs_current_pct <= 0 ? '현재 일정<br>최다 예상' : isPast(top.start_date) ? `${mdKo(top.start_date)} 시작안<br>(지난 날짜)` : `${mdKo(top.start_date)} 시작안<br>예상 관람객 증가`}</p>
      <div class="rec-box"><small>${OBJ_UNIT(bw)} · 현재안 대비 증감률</small><b>${N0(top.objective_value ?? top.with_program_visitors)} · ${nz(top.vs_current_pct) ? pct1(top.vs_current_pct) : '—'}</b></div>
      <p class="rec-f">${isPast(top.start_date) ? '지난 날짜로 신청 불가. ' : ''}참고 추정치이며 입력 조건에 자동 반영되지 않습니다.</p></article>`;
  return `<article class="c4 grad dim" id="c-rec"><div class="c4-h"><span>AI 추천 일정</span></div><p class="rec-t">추천 일정<br>정보 없음</p><p class="rec-f">${esc(AVAIL_KO[V.avail.recommended_plan] || AVAIL_KO.NOT_IN_THIS_RESULT)}</p></article>`;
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
  return `<svg viewBox="0 0 ${w} ${h}" width="100%" role="img" aria-label="주차별 예측: ${W.map(x => `${x.label} ${nz(x.a) ? fmtN(x.a) : '없음'}명`).join(', ')}">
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
const distName = d => { const m = String(d || '').match(/^(.*?)\((.*)\)$/); return m ? [m[1], '시도 불명'] : [String(d || ''), '']; };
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
  if (!lg) return card('c-reg', '지역별 관람객 분포', naBody('simulation.lgu_insights'));
  const c = lg.catchment || {}, top = c.top_districts || [], gaps = lg.promotion_gaps?.under_reached || [], sq = lg.signal_quality?.level;
  const list = top.slice(0, 5).map((d, i) => ({ ...d, rank: i + 1, seoul: isSeoulGu(d.district) }));
  const mx = Math.max(...list.filter(d => d.seoul).map(d => d.share_pct || 0), 1), mxAll = Math.max(...list.map(d => d.share_pct || 0), 1);
  const rows = list.map(d => { const [nm, note] = distName(d.district);
    return `<li class="${d.seoul ? '' : 'out'}"><span class="rk">${d.rank}</span><span class="nm">${esc(nm)}${d.seoul ? '' : `<em>${note || '서울 외'}</em>`}</span><b>${pctTxt(d.share_pct)}</b><i style="width:${(d.share_pct || 0) / mxAll * 100}%;${d.seoul ? `background:${shareCol(d.share_pct || 0, mx)}` : ''}"></i></li>`; }).join('');
  const split = nz(c.seoul_share_pct) ? `<p class="rg4-s">서울 <b>${pctTxt(c.seoul_share_pct)}</b>${nz(c.outside_seoul_share_pct) ? ` · 서울 외 <b>${pctTxt(c.outside_seoul_share_pct)}</b>` : ''}</p>` : '';
  const gapSeoul = gaps.filter(g => isSeoulGu(g.district));
  return card('c-reg', '지역별 관람객 분포', `${split}<div class="reg4">${top.some(d => isSeoulGu(d.district)) || gapSeoul.length ? seoulMap(list, gaps, mx) : `<div class="reg4-none">서울 자치구 데이터 없음 · 지도 미표시</div>`}
      <ul class="rb4">${rows}</ul></div>
      <div class="rg4-lg"><span><i class="h"></i>거주 비율 (숫자: 순위)</span>${gapSeoul.length ? `<span><i class="g"></i>홍보 공백(비슷한 시설보다 덜 오는 구) · ${gapSeoul.slice(0, 3).map(g => esc(g.district)).join('·')}</span>` : ''}${list.some(d => !d.seoul) ? '<span><i class="o"></i>서울 외 · 지도 미표시</span>' : ''}</div>`,
    { right: (sq ? `<span class="tag4 ${sq === 'HIGH' ? 'ok' : 'yl'}">데이터 ${sq === 'HIGH' ? '충분' : '부족'}</span>` : '') + more('region') });
}

/* =========================================================
   더 살펴보기 (시안 순서: 누가·다른 시기 / 요일·기간 / 인터뷰·영향 / 판단표)
   ========================================================= */
function renderMore() {
  const cells = [
    ['w5', whoCard()], ['w7', windowsCard()],
    ['w6', weekdayCard()], ['w6', durationCard()],
    ...(hasDecision() ? [['w7', pairRecWeek()], ['w5', explainCard()]] : [['w12', explainCard()]]),
    ['w12', interviewCard()],
    ...(hasDecision() ? [] : [['w12', decisionCard()]])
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
  if (!all.length && !ta) return card('c-who', '예상 관람객 구성', naBody('segments'));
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
    ? `<p class="c4-f">${[up.length ? `평소보다 많은 층 ${up.map(s => `${seg2(s)} ${ppTxt(s.vs_facility_year_pp)}`).join(', ')}` : '', dn.length ? `적은 층 ${dn.map(s => `${seg2(s)} ${ppTxt(s.vs_facility_year_pp)}`).join(', ')}` : ''].filter(Boolean).join(' · ')} (이 시설 1년 평균 대비)</p>`
    : '<p class="c4-f">이 시설 1년 평균 구성과 비슷합니다</p>';
  return card('c-who', '예상 관람객 구성', `${top ? `<p class="c4-t">최다 예상 관람층: ${esc(top.segment)} <em>${pctTxt(top.expected_visitor_share_pct)}</em></p>` : ''}
    ${rows ? `<div class="bf4"><div class="bf4h"><span>여성</span><span></span><span>남성</span></div>${rows}</div>` : ''}${diff}
    ${tv ? `<div class="ta4"><span>목표층${ta.label ? ` · ${esc(ta.label)}` : ''}</span><b>${pctTxt(tv.share_pct)}</b><small>예상 ${N0(tv.with_program)}명</small></div>` : ''}
`, { right: AIREF + (seg?.all?.length ? more('segments') : '') });
}

/* ---------- 다른 시기에 연다면: 1년 타임라인 ---------- */
function windowsCard() {
  const bw = V.blk('best_windows');
  if (!bw?.top?.length) return card('c-win', '운영 시작 시기 비교', naBody('best_windows'));
  const cur = bw.current || {}, top = bw.top.slice(0, 3);
  const ds = [cur.start_date, ...top.map(t => t.start_date)].filter(Boolean).map(parseD).filter(d => !isNaN(d));
  const t0 = new Date(Math.min(...ds)), a0 = new Date(t0.getFullYear(), t0.getMonth(), 1), a1 = new Date(a0.getFullYear() + 1, a0.getMonth(), 1), span = a1 - a0, W = 680;
  const X = s => 20 + (parseD(s) - a0) / span * (W - 40);
  let g = `<rect x="20" y="118" width="${W - 40}" height="5" rx="2.5" fill="#EEEDF3"/>`;
  for (let i = 0; i < 12; i++) { const m = new Date(a0.getFullYear(), a0.getMonth() + i, 1), x = 20 + (m - a0) / span * (W - 40) + (W - 40) / 24; g += `<line x1="${x}" x2="${x}" y1="20" y2="118" stroke="#F3F2F6"/><text x="${x}" y="146" font-size="12" fill="#64748B" text-anchor="middle">${m.getMonth() + 1}월</text>`; }
  const pill = (x, y, txt, fill, col, wd = 72) => `<rect x="${x - wd / 2}" y="${y}" width="${wd}" height="26" rx="13" fill="${fill}"/><text x="${x}" y="${y + 17.5}" font-size="13" font-weight="800" fill="${col}" text-anchor="middle">${txt}</text>`;
  if (cur.start_date) g += pill(Math.min(W - 50, Math.max(50, X(cur.start_date))), 90, '현재', '#D9D7E1', '#475569', 70);
  const ys = [4, 32, 60];
  [...top].reverse().forEach(t => { const i = top.indexOf(t); g += pill(Math.min(W - 50, Math.max(50, X(t.start_date))), ys[i], nz(t.vs_current_pct) ? pct1(t.vs_current_pct) : `${i + 1}위`, ['#E6007E', '#F06AB0', '#F8C2DE'][i], i < 2 ? '#fff' : '#9D174D', 80); });
  const worse = nz(top[0].vs_current_pct) && top[0].vs_current_pct <= 0;
  return card('c-win', '운영 시작 시기 비교', `<p class="c4-t">${worse ? `현재 일정 최다 예상 <small>차순위 ${mdKo(top[0].start_date)} ${pct1(top[0].vs_current_pct)}</small>` : `최다 예상 시작일: ${mdKo(top[0].start_date)} ${nz(top[0].vs_current_pct) ? `<em>${pct1(top[0].vs_current_pct)}</em> <small>현재안 대비</small>` : ''}`} ${reli(top[0].reliability)} ${pastTag(top[0])}</p>
    <svg viewBox="0 0 ${W} 156" width="100%" role="img" aria-label="현재안과 다른 시작일 후보 ${top.length}개">${g}</svg>
`, { right: AIREF + more('windows') });
}

/* ---------- 요일별: 도넛 + 표 ---------- */
const WD_COL = { 월: '#F9C9E1', 화: '#F7BEDD', 수: '#F2A4CC', 목: '#C4B5FD', 금: '#EF97C6', 토: '#E6007E', 일: '#B8006A' };
function weekdayCard(inModal) {
  const wd = V.blk('weekday_contribution');
  if (!wd?.rows?.length) return card('c-wd', '요일별 관람객', naBody('weekday_contribution'));
  const rows = wd.rows.filter(r => nz(r.share_pct)), least = wd.least_loss_weekday;
  const wk = rows.filter(r => r.weekday === '토' || r.weekday === '일'), wsum = wk.length ? Math.round(wk.reduce((s, r) => s + r.share_pct, 0) * 10) / 10 : null;
  let off = 0; const r = 70, c = 2 * Math.PI * r, tot = rows.reduce((s, x) => s + x.share_pct, 0) || 100;
  const seg = rows.map(x => { const L = c * x.share_pct / tot, s = `<circle cx="100" cy="100" r="${r}" fill="none" stroke="${WD_COL[x.weekday] || '#F2A4CC'}" stroke-width="32" stroke-dasharray="${Math.max(0, L - 2.5).toFixed(1)} ${c.toFixed(1)}" stroke-dashoffset="${(-off).toFixed(1)}" transform="rotate(-90 100 100)"><title>${x.weekday}요일 ${x.share_pct}%</title></circle>`; off += L; return s; }).join('');
  const center = nz(wsum) ? `<text x="100" y="92" text-anchor="middle" font-size="13" fill="#64748B">주말 비중</text><text x="100" y="122" text-anchor="middle" font-size="26" font-weight="800" fill="#E6007E">${wsum}%</text>` : `<text x="100" y="105" text-anchor="middle" font-size="13" fill="#64748B">요일별 비중</text>`;
  const donut = `<svg viewBox="0 0 200 200" width="100%" style="max-width:220px" role="img" aria-label="요일별 비중: ${rows.map(x => `${x.weekday} ${x.share_pct}%`).join(', ')}">${seg}${center}</svg>`;
  if (inModal === 'donut') return donut;
  const body = `${nz(wsum) ? `<p class="c4-t">주말 비중 <em>${wsum}%</em>${nz(wd.weekend_vs_weekday_per_day) ? ` <small>주말 1일 관람객: 평일의 ${wd.weekend_vs_weekday_per_day}배</small>` : ''}</p>` : ''}
    <div class="wd4g"><svg viewBox="0 0 200 200" width="100%" style="max-width:220px" role="img" aria-label="요일별 비중: ${rows.map(x => `${x.weekday} ${x.share_pct}%`).join(', ')}">${seg}${center}</svg>
    <ul class="wdl4">${rows.map(x => `<li><i style="background:${WD_COL[x.weekday] || '#F2A4CC'}"></i><span>${esc(x.weekday)}요일${x.weekday === least ? ' <em>손실 최소</em>' : ''}</span><b class="${x.weekday === '토' || x.weekday === '일' ? 'hot' : ''}">${Math.round(x.share_pct)}%</b></li>`).join('')}</ul></div>`;
  return inModal ? body : card('c-wd', '요일별 관람객', body, { right: AIREF + more('weekday') });
}

/* ---------- 기간을 바꾸면 ---------- */
function durationCard() {
  const du = V.blk('duration_options');
  if (!du?.options?.length) return card('c-dur', '운영 기간별 비교', naBody('duration_options'));
  const cur = du.current || {}, opts = [...du.options].sort((a, b) => a.change_days - b.change_days);
  const rows = [...opts.filter(o => o.change_days < 0), { cur: true, ...cur }, ...opts.filter(o => o.change_days > 0)];
  const hasG = rows.some(r => nz(r.goal_probability_pct)), max = Math.max(...rows.map(r => r.visitors || 0)) || 1;
  const recEnd = RP()?.recommended_plan?.end_date;
  const lbl = r => r.cur ? '현재' : r.change_days % 7 === 0 ? `${r.change_days > 0 ? '+' : '−'}${Math.abs(r.change_days) / 7}주` : `${r.change_days > 0 ? '+' : '−'}${Math.abs(r.change_days)}일`;
  const best = [...opts].filter(o => o.change_days > 0).sort((a, b) => hasG ? (b.goal_probability_pct ?? 0) - (a.goal_probability_pct ?? 0) : a.change_days - b.change_days)[0];
  const tone = v => v >= 70 ? 'up' : v >= 40 ? 'mid' : 'dn';
  const head = best ? `<p class="c4-t">${lbl(best)} 연장 시 ${hasG && nz(best.goal_probability_pct) ? `달성 가능성 <em>${best.goal_probability_pct}%</em>` : `<em>${nz(best.change_pct) ? pct1(best.change_pct) : N0(best.visitors) + '명'}</em>`}</p>` : '';
  return card('c-dur', '운영 기간별 비교', `${head}<div class="du4"><div class="du4h"><span>운영 기간</span><span>${du.what==='목표층 인원'?'목표층 참고 인원':'예상 관람객'}</span><span></span><span>${hasG ? '달성 가능성' : '증감률'}</span></div>
    ${rows.map(r => `<div class="${r.cur ? 'cur' : ''}${recEnd && r.end_date === recEnd && !r.cur ? ' rec' : ''}"><span class="k"><b>${lbl(r)}${r.cur ? ' <small class="tag4 gr">현재안</small>' : recEnd && r.end_date === recEnd ? ' <small class="tag4 hot">권장</small>' : ''}</b><small>${md(r.end_date)} 종료</small></span>
      <span class="bar4"><i style="width:${(r.visitors || 0) / max * 100}%"></i></span><b class="v">${K(r.visitors)}</b>
      ${hasG ? `<em class="${nz(r.goal_probability_pct) ? tone(r.goal_probability_pct) : ''}">${nz(r.goal_probability_pct) ? r.goal_probability_pct + '%' : '—'}</em>` : `<em class="${r.cur ? '' : r.change_pct >= 0 ? 'up' : 'dn'}">${r.cur ? '기준' : nz(r.change_pct) ? pct1(r.change_pct) : '—'}</em>`}</div>`).join('')}</div>
`, { right: AIREF + more('duration') });
}

/* ---------- 가상인터뷰 ---------- */
const IV_DISC = '본 인터뷰는 AI가 생성한 가상 응답이며, 실제 이용자를 대상으로 실시한 설문조사가 아닙니다.';
const IV_REASON = {NOT_REQUESTED:'기획 입력에서 가상 인터뷰를 선택하지 않았습니다.',LLM_NOT_CONFIGURED:'가상 인터뷰 기능이 연결되지 않아 이번에는 실행하지 않았습니다.',MOCK_PROVIDER:'시험용 응답이므로 표시하지 않습니다.',INTERVIEW_TIMEOUT:'가상 인터뷰가 제한 시간 안에 끝나지 않았습니다. 예상 관람객 시뮬레이션은 정상 완료되었습니다.',PROVIDER_UNAVAILABLE:'가상 인터뷰 서버에 연결하지 못했습니다. 예상 관람객 시뮬레이션은 정상 완료되었습니다.',AUTH_FAILED:'가상 인터뷰 서비스 인증에 실패했습니다. 관리자 설정 확인이 필요합니다.',BILLING_LIMIT:'가상 인터뷰 서비스의 사용 한도에 도달했습니다.',RATE_LIMIT:'가상 인터뷰 요청이 몰려 일시적으로 실행하지 못했습니다. 잠시 후 재시뮬레이션하면 확인할 수 있습니다.',PROVIDER_SERVER_ERROR:'가상 인터뷰 서버 오류로 실행하지 못했습니다. 예상 관람객 시뮬레이션은 정상 완료되었습니다.',INTERVIEW_COUNT_MISMATCH:'응답 인원이 맞지 않아 결과를 표시하지 않습니다.',INVALID_INTERVIEW_RESULT:'응답 형식 확인에 실패해 결과를 표시하지 않습니다.',BUDGET_LIMIT:'시연용 가상 인터뷰의 영속 호출·예상 비용 한도에 도달했습니다.',BUDGET_UNAVAILABLE:'사용량 기록을 확인할 수 없어 가상 인터뷰를 실행하지 않았습니다.',INTERVIEW_ALREADY_DISPATCHED:'중복 과금 방지를 위해 같은 작업의 가상 인터뷰를 다시 실행하지 않았습니다.',INTERVIEW_REQUEST_CONFLICT:'같은 작업의 요청 내용이 달라 실행하지 않았습니다.',INTERVIEW_BUSY:'다른 가상 인터뷰가 진행 중이어서 실행을 보류했습니다.',INTERVIEW_QUALITY_REJECTED:'반복되거나 근거가 불확실한 응답이 있어 결과를 표시하지 않습니다. 예상 관람객 시뮬레이션은 정상 완료되었습니다.'};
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
  return pick.map(a => ({ text: a.comment, intent: a.intent, interest: a.interest, tags: [a.barrier && a.barrier !== '없음' ? `저해 요인 · ${a.barrier}` : '', a.channel ? `유입 경로 · ${a.channel}` : ''].filter(Boolean), who: [a.age, a.sex, a.district].filter(Boolean).join(' · ') }));
}
const bubble = q => `<figure class="ivq4"><span class="av" aria-hidden="true"><svg viewBox="0 0 24 24"><circle cx="12" cy="9" r="3.6"/><path d="M5 20c.8-3.6 3.6-5.6 7-5.6s6.2 2 7 5.6"/></svg></span>
  <div><blockquote>${esc(q.text)}</blockquote><figcaption>${q.intent ? `<span class="tag4 ${IV_INTENT[q.intent] || 'gr'}">${esc(q.intent)}</span>` : ''}${nz(q.interest) ? `<span class="ivi4">관심도 ${esc(q.interest)}/5</span>` : ''}${(q.tags || []).map(t => `<span class="ivt4">${esc(t)}</span>`).join('')}${q.who ? `<small>${esc(q.who)}</small>` : ''}</figcaption></div></figure>`;
function interviewCard() {
  const iv = V.blk('interview');
  const tagIV = '<span class="tag4 vio" title="실제 이용자 조사가 아닌 AI 생성 응답">AI 생성</span>';
  if (!iv) return card('c-iv', '가상인터뷰', naBody('interview'), { cls: 'soft' });
  if (iv.status !== 'COMPLETED' || (iv.meaningful !== undefined && iv.meaningful !== true)) {
    const reason = IV_REASON[iv.reason_code] || iv.reason || '가상인터뷰를 사용할 수 없습니다.';
    return card('c-iv', '가상인터뷰', `<div class="na4box"><span class="tag4 na">${iv.reason_code === 'NOT_REQUESTED' ? '미요청' : '미제공'}</span><span>${esc(reason)}</span></div>`, { right: tagIV, cls: 'soft' });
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
    bars.length ? `<div><p class="c4-s">주요 방문 저해 요인</p>${hbars(bars)}</div>` : '',
    chans.length ? `<div><p class="c4-s">정보 유입 경로</p>${hbars(chans)}</div>` : ''
  ].filter(Boolean);
  return card('c-iv', '가상인터뷰', `<div class="ivw4"><div class="ivq4w n${quotes.length}">${quotes.map(bubble).join('') || '<p class="c4-f">대표 응답 없음</p>'}</div>${stats.length ? `<div class="ivst4 n${stats.length}">${stats.join('')}</div>` : ''}</div>`,
    { right: `${tagIV}<span class="tag4 gr">응답 ${N0(iv.n_personas)}명</span>${more('interview')}`, cls: 'soft' });
}

/* ---------- 무엇이 영향을 줬나 (+ 운영 점검 WARN) ---------- */
function explainCard() {
  const ex = V.blk('explain'), ck = V.blk('checks'), warns = (ck?.items || []).filter(i => i.level === 'WARN' || i.code === 'BLOCKBUSTER_POTENTIAL');   // v5.1: 흥행 잠재력(참고)도 같은 상자로
  const warnBox = warns.map(w => `<p class="warn4"><b>${w.level === 'WARN' ? '주의' : '참고'}</b>${esc(checkTxt(w.code))}${w.code === 'BLOCKBUSTER_POTENTIAL' && nz(w.scenario_participants) && nz(V.PP) ? esc(` · 흥행하면 참여 인원 약 ${fmtN(w.scenario_participants)}명(참여 예측의 ${w.scenario_multiplier}배)`) : ''}</p>`).join('');
  if (!ex?.drivers?.length) return card('c-exp', '주요 영향 요인', naBody('explain') + warnBox, { right: ck?.items?.length ? more('checks') : '' });
  const items = [...ex.drivers].filter(d => nz(d.visitors)).sort((a, b) => b.visitors - a.visitors);
  return card('c-exp', '주요 영향 요인', `${divBars(items, 'visitors', v => `${sgn(v)}${fmtN(Math.abs(v))}`, 'driver')}${warnBox}
`, { right: AIREF + more('explain') });
}
function divBars(items, valKey, fmt, labelKey) {
  const vals = items.map(x => x[valKey] || 0), mxP = Math.max(0, ...vals), mxN = Math.max(0, ...vals.map(v => -v));
  const Wd = 460, L0 = 150, A = Wd - L0 - 64, o = L0 + 8 + A * (mxN / ((mxP + mxN) || 1)), sc = A / ((mxP + mxN) || 1);
  let g = '';
  items.forEach((x, i) => { const v = x[valKey] || 0, w = Math.abs(v) * sc, y = i * 34 + 6, nm = String(x[labelKey]);
    g += `<text x="0" y="${y + 15}" font-size="14" font-weight="700" fill="#0F172A"><title>${esc(nm)}</title>${esc(nm.length > 11 ? nm.slice(0, 10) + '…' : nm)}</text>`;
    g += v >= 0 ? `<rect x="${o}" y="${y}" width="${Math.max(2, w)}" height="20" rx="4" fill="#E6007E"/><text x="${o + w + 7}" y="${y + 15}" font-size="12.5" fill="#64748B">${fmt(v)}</text>`
      : `<rect x="${o - w}" y="${y}" width="${Math.max(2, w)}" height="20" rx="4" fill="#A9A7B4"/><text x="${o + 7}" y="${y + 15}" font-size="12.5" fill="#64748B">${fmt(v)}</text>`; });
  return `<svg viewBox="0 0 ${Wd} ${items.length * 34 + 6}" width="100%" role="img">${g}</svg>`;
}

/* ---------- 통합 판단표 ---------- */
const DC_TITLE = 'AI 종합 판단';
const DC_NOTICE = 'AI 분석에 기반한 의사결정 참고 자료이며, 실제 운영 성과를 보장하지 않습니다.';
const dcBasis = r => ({ SIMULATOR: '<span class="tag4 gr">시뮬레이터 예측</span>', LG_REFERENCE: '<span class="tag4 gr">LG U+ 데이터</span>' }[r.basis] || '');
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
const DC_READ = { '달성 가능성 높음': '목표를 달성할 가능성이 높습니다', '반반': '달성 여부는 반반입니다', '달성 어려움': '목표 달성이 어려울 수 있습니다' };
const dash = s => s.replace(/^(\d{4})-(\d{2})-(\d{2})$/, '$1.$2.$3');
function dcAnswer(a) {
  let m;
  if (a === '현재안 유지 가능') return '현재 일정을 유지해도 좋습니다.';
  if ((m = a.match(/^(\d{4}-\d{2}-\d{2})~(\d{4}-\d{2}-\d{2})가 (.+?) 기준 ([+-]\d+)%$/)))
    return `${dash(m[1])} ~ ${dash(m[2])}에 열면 ${m[3]}가 현재 일정보다 약 ${m[4].replace(/^[+-]/, '')}% ${m[4].startsWith('-') ? '적을' : '많을'} 것으로 예상됩니다.`;
  if ((m = a.match(/^(.+?) ([\d,]+)명 목표 → 달성 확률 약 ([\d.]+)% \((.+?), 예측 ([\d,]+)명\)$/)))
    return `${m[1]} 목표 ${m[2]}명 대비 예상 인원은 ${m[5]}명이며, 목표 달성 수치는 약 ${m[3]}%입니다. ${DC_READ[m[4]] || m[4]}.`;
  if ((m = a.match(/^평일을 하루 더 쉰다면 (.)요일 손실이 가장 작음\(하루 약 ([\d,]+)명\)$/)))
    return `평일 중 하루를 더 쉰다면 ${m[1]}요일이 가장 적합합니다. 줄어드는 관람객은 하루 약 ${m[2]}명입니다.`;
  if ((m = a.match(/^목표층 약 ([\d,]+)명\(비중 ([\d.]+)%\)(?: · 가장 많이 올 층: (.+))?$/)))
    return `목표층은 약 ${m[1]}명(전체의 ${m[2]}%)으로 예상됩니다.${m[3] ? ` 가장 많이 방문할 층은 ${m[3]}입니다.` : ''}`;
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
  if (!dc?.rows?.length) return card('c-dec', 'AI 종합 판단', naBody('decision_card'), { right: '<span class="tag4 vio">참고 추정</span>', cls: 'soft dc4na' });
  const shown = dc.rows.slice(0, 4), rest = dc.rows.length - shown.length;   // 메인은 AI가 준 순서대로 처음 4개만 (질문을 새로 만들지 않음)
  return card('c-dec', 'AI 종합 판단', `<ol class="dc4 n${shown.length}">${shown.map((r, i) => `<li><span class="q">Q${i + 1}. ${esc(r.question)}</span><b><span>${dcHl(r.answer)}</span></b>${dcBasis(r) ? `<span class="src">${dcBasis(r)}</span>` : ''}</li>`).join('')}</ol>`,
    { right: (rest > 0 ? `<span class="dc4-cnt">${dc.rows.length}건 중 4건</span>` : '') + '<span class="tag4 vio" title="' + DC_NOTICE + '">참고 추정</span>' + more('decision'), cls: 'dc4c' });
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
  if (AD()) {   /* 채택안: 참고 사항('~습니다'체) */
    $('ntH').textContent = '참고 사항';
    const iv = V.blk('interview'), past = (R.plan?.scenario?.end_date || '9999') < todayKey();
    $('limits').innerHTML = `<ul class="nt4l">${[
      R.data_mode === 'MOCK' ? '화면 확인용 예시 데이터입니다.' : '예상 관람객은 과거 실제 관람 기록을 바탕으로 한 시뮬레이션 결과로, 실제 결과와 차이가 있을 수 있습니다.',
      past && '지난 기간을 입력했습니다. 실제 기록과의 비교·검증 용도로 활용합니다.',
      iv && iv.status === 'COMPLETED' && '가상 관객 반응은 실제 설문이 아닌 AI 생성 응답입니다.',
      '운영 조건 시뮬레이션은 과거 운영 사례의 경향을 바탕으로 한 비교 결과이며, 실제로 조건을 바꿨을 때의 효과를 보장하지는 않습니다.',
      '관객층 정보는 LG U+ 이동통신 데이터로 본 시설 전체 방문객 기준이며, 이 프로그램만의 관객 구성과는 다를 수 있습니다. 홍보 전략 근거: 문화체육관광부 2025 국민문화예술활동조사.',
      '사례 운영 정보(출연·요금·관람 대상): 서울특별시 서울문화포털(공공누리 제1유형), 공연예술통합전산망(KOPIS).',
      '예측 모델: Built with PriorLabs-TabPFN.'].filter(Boolean).map(t => `<li>${t}</li>`).join('')}</ul>`;
    return;
  }
  /* 11/19 결과 해석 시 유의사항: 결과를 이해하는 데 꼭 필요한 고지만 한 카드로.
     개발자용 상세 정보·실행 환경·예측 기준일·반올림·제공되지 않은 항목 목록은 표시하지 않음 */
  const Lm = R.limitations || [], codes = new Set(Lm.map(l => l.code));
  const iv = V.blk('interview'), ivShown = iv && iv.status === 'COMPLETED' && iv.meaningful !== false;
  const NOTUSED = [['DAILY_GRAIN_ONLY', '운영 시간'], ['TEXT_NOT_USED_IN_TOTAL', '프로젝트명'], ['FEE_NOT_USED_IN_TOTAL', '요금'], ['TARGET_NOT_USED_IN_TOTAL', '목표층·목표 인원']].filter(([c]) => codes.has(c)).map(([, t]) => t);
  const HANDLED = new Set(['NOT_CAUSAL', 'MODEL_CONDITIONAL_DIFFERENCE', 'DAILY_GRAIN_ONLY', 'TEXT_NOT_USED_IN_TOTAL', 'FEE_NOT_USED_IN_TOTAL', 'TARGET_NOT_USED_IN_TOTAL', 'INDEPENDENTLY_ROUNDED_TOTALS', 'EXECUTION_METADATA_NOT_ATTESTED', 'MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED', 'OFFICIAL_ATTENDANCE_NOT_CULTUREPLUS']);
  const mock = R.data_mode === 'MOCK';
  const unverified = !mock && (KIND === 'local' || NOTE?.unverified || codes.has('MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED') || (R.insights && !R.insights.verified));
  const items = [
    mock ? '연동 시험용 예시 데이터이며, 모델 예측 결과가 아닙니다.' : '예측 결과는 참고용 추정치이며, 실제 관람객 수와 차이가 있을 수 있습니다.',
    unverified && "예측 모델과 '참고 추정' 표시 분석은 정확도가 별도로 검증되지 않았습니다.",
    AD() ? '선택한 홀·기간의 프로그램 관람객 예측이며, 시설 전체 방문량이 아닙니다. 주차별 값은 운영일에 비례해 나눈 참고값입니다.' : `${esc(TM.notPart)}.`,
    /* 채택 모델은 운영 시간(오전/오후)·프로젝트명(인지도)·요금(유무료)을 씀 → 목표층·목표 인원만 계산에 쓰지 않음 */
    (AD() ? NOTUSED.filter(t => t === '목표층·목표 인원') : NOTUSED).length && `다음 입력은 예상 관람객 수 계산에 반영되지 않습니다: ${(AD() ? NOTUSED.filter(t => t === '목표층·목표 인원') : NOTUSED).join(', ')}.`,
    AD() && '휴관 요일·시간대 비교와 타깃 적합도의 LG U+ 수치는 시설 전체 방문인구 기준이며 프로그램 관객 구성이 아닙니다.',
    AD() && '예측 모델: Built with PriorLabs-TabPFN (TabPFN v2 가중치, Prior Labs License v1.1).',
    ivShown && '가상인터뷰는 AI가 생성한 응답이며, 실제 이용자 조사 결과가 아닙니다.',
    ...Lm.filter(l => !HANDLED.has(l.code) && !codeLike(l.message)).map(l => esc(l.message))
  ].filter(Boolean);
  /* 계약 1.3(연동 시험·기존 형식) 결과에만 있는 입력 반영 여부는 짧게 유지 */
  const apply = R.input_application?.length ? `<p class="nt4-ap"><b>입력 반영</b>${R.input_application.map(x => `${esc(FIELD_L[x.field] || x.field)} ${esc((APPLY_L[x.status] || [x.status])[0])}`).join(' · ')}</p>` : '';
  const applied = HEAD_INFO?.chips?.length ? `<p class="nt4-ap"><b>적용 조건</b>${HEAD_INFO.chips.map(c => esc(c)).join(' · ')}</p>` : '';
  $('limits').innerHTML = `<ul class="nt4l">${items.map(t => `<li>${t}</li>`).join('')}</ul>${applied}${apply}`;
}

/* =========================================================
   채택안 결과 구성 v5 (2026-11-28) — result.adopted 가 있을 때만. 문체: '~습니다'체, 의사결정 지원 용어.
   구성: ① 시뮬레이션 결과 + 목표 대비 시뮬레이션 → ② 조건 조정 시뮬레이션 → ③ 관객층 분석 · 홍보 전략 → ④ 과거 유사 사례 → ⑤ 가상 관객 반응 → 참고 사항.
   카드마다: 시뮬레이션 결론 → 그래프(화면에 들어오면 차오름) → 해설 → 의사결정 포인트 → '자세히 보기'.
   숫자는 AI 응답 그대로(만들지 않음). 운영 일정(요일) 그래프는 E183 검증 불통과로 표시하지 않습니다.
   ========================================================= */
const AD = () => V?.blk('adopted') || null;
const withheld = o => o && o.status === 'WITHHELD';
const con = t => `<p class="ad4-con">${t}</p>`;
const exp = t => t ? `<p class="ad4-ex">${t}</p>` : '';
const dp = t => t ? `<div class="ad4-dp"><span>의사결정 포인트</span><p>${t}</p></div>` : '';
const naMsg = (title, reason) => `<div class="na4box"><span class="tag4 na">${esc(title)}</span><span>${esc(reason || '')}</span></div>`;
const LG_HOLD = 'LG U+ 데이터 공개 승인 전이므로 이 항목은 표시하지 않습니다.';
const tenOf = p => Math.max(0, Math.min(10, Math.round(p / 10)));
const times = v => nz(v) ? `${v >= 1 ? v.toFixed(1) : v.toFixed(2)}배`.replace('.0배', '배') : '-';
const AGES6 = ['20대 미만', '20대', '30대', '40대', '50대', '60대 이상'];
const ageShort = a => a;   // 2026-12-01 사용자 요청: '10대 이하' 대신 데이터 원래 이름 '20대 미만'으로 통일(인용문·입력 화면과 같은 표기)
const median = a => { const s = [...a].sort((x, y) => x - y), n = s.length; return n ? (n % 2 ? s[(n - 1) / 2] : (s[n / 2 - 1] + s[n / 2]) / 2) : null; };
const da = t => String(t ?? '');   // AI 응답 문장은 원래 '~습니다'체 → 그대로
const LVW = { '평균보다 많음': '평균보다 많이 방문', '평균과 비슷': '평균 수준', '평균보다 적음': '평균보다 적게 방문' };
const chg = v => nz(v) ? pct1(+v) : '-';   // 변화율 표기(+8%, −2.5%)
const normT = t => String(t || '').normalize('NFKC').toLowerCase().replace(/[^0-9a-z가-힣]/g, '');

/* 화면에 들어오면 그래프를 차오르게(.ad4-go → .in). 움직임 줄이기 설정이면 바로 표시 */
let adIO = null;
function animateIn() {
  const els = document.querySelectorAll('.ad4-go:not(.in)');
  if (reduce || !('IntersectionObserver' in window)) { els.forEach(e => e.classList.add('in')); return; }
  adIO = adIO || new IntersectionObserver(es => es.forEach(e => { if (e.isIntersecting) { e.target.classList.add('in'); adIO.unobserve(e.target); } }), { threshold: 0.25 });
  els.forEach(e => adIO.observe(e));
}

/* 기능별 등장 애니메이션(2026-11-28): 카드는 아래에서 떠오르고, 카드 안 항목(안 버튼·연령대 줄·사례·응답자·의사결정 포인트)은
   화면에 들어올 때 차례로 나타남. 숫자는 0부터 올라가고, 막대는 왼쪽부터 차오름. 움직임 줄이기 설정이면 바로 표시 */
const RV_ITEMS = '.hchip4, .pl5-b, .ag5, .cs5, .iv5-p, .iv5-cols > div, .ad4-dp, .ad4-read, .cs5-strip';
let rvIO = null;
function countUp(root) {
  if (reduce) return;
  root.querySelectorAll('.ag5-pct b, .pl5-k b, .iv5-n').forEach(el => {
    const m = /^([\d,]+(?:\.\d+)?)(.*)$/.exec(el.textContent.trim()); if (!m || el.dataset.cu) return;
    el.dataset.cu = '1'; const v = +m[1].replace(/,/g, ''), dec = (m[1].split('.')[1] || '').length, tail = m[2], t0 = performance.now(), dur = 900;
    const f = x => dec ? x.toFixed(dec) : fmtN(Math.round(x));
    const step = t => { const k = Math.min(1, (t - t0) / dur); el.textContent = f(v * (1 - Math.pow(1 - k, 3))) + tail; if (k < 1) requestAnimationFrame(step); };
    requestAnimationFrame(step);
  });
}
function revealAD() {
  if (!AD()) return;
  const cards = [...document.querySelectorAll('#resBody .c4')], items = [];
  cards.forEach(c => { c.classList.add('ax5'); const seen = new Map();
    c.querySelectorAll(RV_ITEMS).forEach(x => { const k = x.parentNode, n = seen.get(k) || 0; seen.set(k, n + 1); x.classList.add('ax5-i'); x.style.setProperty('--rd', `${Math.min(n, 5) * 80}ms`); items.push(x); }); });
  document.querySelectorAll('#s-sum .hchip4').forEach((x, i) => { x.classList.add('ax5-i'); x.style.setProperty('--rd', `${i * 90}ms`); items.push(x); });
  const all = [...cards, ...items];
  if (reduce || !('IntersectionObserver' in window)) { all.forEach(e => e.classList.add('ax5-in')); return; }
  rvIO = rvIO || new IntersectionObserver(es => es.forEach(e => { if (!e.isIntersecting) return; e.target.classList.add('ax5-in'); countUp(e.target); rvIO.unobserve(e.target); }), { threshold: 0.08, rootMargin: '0px 0px -8% 0px' });
  all.forEach(e => rvIO.observe(e));
}

/* ---------- ① 시뮬레이션 결과 + 목표 대비 시뮬레이션 ---------- */
const CS = () => { const c = AD()?.condition_search; return c && c.status === 'OK' ? c : null; };
function goalCompare(goal, rows) {   // 목표선과 시나리오 막대(입력 조건 / 추천 조건) — 확률은 쓰지 않음(2026-11-28)
  const mx = Math.max(goal || 0, ...rows.map(r => r.hi || r.v)) * 1.05, W = 460, x0 = 92, x1 = 360, X = v => x0 + v / mx * (x1 - x0);
  const bars = rows.map((r, i) => { const y = 14 + i * 34;
    return `<text x="0" y="${y + 13}" font-size="12.5" font-weight="${r.rec ? 800 : 600}" fill="${r.rec ? '#E6007E' : '#3D3A47'}">${esc(r.label)}</text>
      ${nz(r.lo) && nz(r.hi) ? `<line x1="${X(r.lo)}" x2="${X(r.hi)}" y1="${y + 9}" y2="${y + 9}" stroke="${r.rec ? '#F7B4D6' : '#DAD6F5'}" stroke-width="14" stroke-linecap="round" opacity=".6"/>` : ''}
      <g class="ad4-hb" style="--d:${i * 120}ms;transform-origin:${x0}px 0"><rect x="${x0}" y="${y + 3}" width="${Math.max(2, X(r.v) - x0)}" height="12" rx="6" fill="${r.rec ? '#E6007E' : '#7C6FE0'}"/></g>
      <text x="${W}" y="${y + 13}" text-anchor="end" font-size="12.5" font-weight="800" fill="${r.rec ? '#B8006A' : '#5B53B8'}">${fmtN(r.v)}명</text>`; }).join('');
  const gl = nz(goal) ? `<line x1="${X(goal)}" x2="${X(goal)}" y1="6" y2="${16 + rows.length * 34}" stroke="#1F1D2B" stroke-width="1.5" stroke-dasharray="4 3"/><text x="${X(goal)}" y="${28 + rows.length * 34}" text-anchor="middle" font-size="11" font-weight="700" fill="#1F1D2B">목표 ${fmtN(goal)}명</text>` : '';
  return `<svg viewBox="0 -6 ${W} ${40 + rows.length * 34}" width="100%" class="ad4-go ad4-gc" role="img" aria-label="입력 조건과 추천 조건의 예상 관람객 비교">${bars}${gl}</svg>`;
}
function renderHeroAD() {
  const a = AD(), f = a.forecast || {}, fac = a.facility || {}, inp = a.inputs || {}, sc = R.plan?.scenario || {}, st = sc.start_date ? parseD(sc.start_date) : null;
  const oneDay = inp.period_days === 1, cs = CS();
  const chips = [fac.venue && `${fac.name || ''} ${fac.venue}`.trim(), st && !isNaN(st) && SEASON(st.getMonth()), oneDay ? '하루 공연' : nz(inp.operating_days) && `운영 ${inp.operating_days}일`, inp.theme];
  if (R.data_mode === 'MOCK') chips.push('예시 데이터');
  const A = f.visitors, [lo, hi] = Array.isArray(f.range_80) ? f.range_80 : [];
  /* 2026-12-01 두 겹 범위: range_50 이 있는 결과만. 예전 결과는 아래 기존 표시 그대로 */
  const [lo5, hi5] = Array.isArray(f.range_50) ? f.range_50 : [], two = nz(lo5) && nz(hi5) && nz(lo) && nz(hi) && nz(A);
  const few = (a.notices || []).some(t => /학습 사례가 \d+건뿐/.test(String(t)));
  const head = nz(A) ? `시뮬레이션 결과,<br>예상 관람객 <em>약 <span id="heroN">${fmtN(A)}</span>명</em>` : '예상 관람객을<br>산출하지 못했습니다.';
  const line = two ? `가장 가능성이 높은 범위는 <b>${fmtN(lo5)}~${fmtN(hi5)}명</b>이고, 넓게 보면 <b>${fmtN(lo)}~${fmtN(hi)}명</b>까지 나올 수 있습니다.${!oneDay && nz(f.daily_avg) ? ` 일평균으로는 약 <b>${fmtN(f.daily_avg)}명</b>이 예상됩니다.` : ''}`
    : nz(lo) && nz(hi) ? `보수적 예측 <b>${fmtN(lo)}명</b> ~ 낙관적 예측 <b>${fmtN(hi)}명</b> 범위에서 결과가 형성될 것으로 시뮬레이션되었습니다.${!oneDay && nz(f.daily_avg) ? ` 일평균으로는 약 <b>${fmtN(f.daily_avg)}명</b>이 예상됩니다.` : ''}` : '';
  const goal = f.goal?.goal_visitors ?? R.plan?.ai_options?.goal_visitors ?? null, rec = cs && !cs.recommended_is_base ? cs.recommended : null;
  const rng = two ? `<div class="hr4-k">예측 범위 <small class="ad4-k2">범위를 가리키거나 누르면 설명이 나옵니다</small></div>
      <div class="rb5" id="rb5"><div class="ad4-go ad4-rngw">${bandSVG(lo, hi, lo5, hi5, A)}</div>
        <div class="rb5-lg"><button type="button" class="rb5-key k50" data-band="50"><i></i><span>가능성 높은 범위</span><b>${fmtN(lo5)}~${fmtN(hi5)}명</b><em>약 50%</em></button>
          <button type="button" class="rb5-key k80" data-band="80"><i></i><span>넓게 보면</span><b>${fmtN(lo)}~${fmtN(hi)}명</b><em>약 80%</em></button></div>
        <div class="rb5-tip" id="rb5Tip" role="status" aria-live="polite" hidden></div></div>`
    : nz(lo) && nz(hi) && nz(A) ? `<div class="hr4-k">예측 범위 <small class="ad4-k2">같은 조건 10회 중 8회가 이 범위에 포함</small></div><div class="ad4-go ad4-rngw">${rangeSVG(lo, hi, A)}</div><div class="ad4-rl"><span>보수적 예측</span><span>기준 예측</span><span>낙관적 예측</span></div>` : '';
  const rows = [{ label: '입력한 조건', v: A, lo, hi }, ...(rec ? [{ label: '추천 조건', v: rec.visitors, lo: rec.range_80?.[0], hi: rec.range_80?.[1], rec: true }] : [])];
  const gap = nz(goal) && nz(A) ? (A / goal - 1) * 100 : null;
  const gapTxt = gap == null ? '' : gap >= 0 ? `기준 예측이 목표(${fmtN(goal)}명)보다 <b>${Math.round(gap)}%</b> 많습니다.` : `기준 예측이 목표(${fmtN(goal)}명)보다 <b>${Math.round(-gap)}%</b> 적습니다.`;
  const recTxt = rec ? ` 운영 조건을 바꿔 시뮬레이션해 보면 <b>${esc(rec.change || rec.label)}</b>일 때 예상 관람객이 <b>${fmtN(rec.visitors)}명</b>으로 가장 많습니다.` : cs ? ' 운영 조건을 바꿔 시뮬레이션해 보았지만 지금 조건보다 관람객이 많은 경우는 없었습니다.' : '';
  const cmp = (gapTxt || recTxt) ? `<div class="hcmp4"><div class="hr4-k">${nz(goal) ? '목표 대비 시뮬레이션' : '운영 조건 시뮬레이션'}</div>${goalCompare(goal, rows)}<p class="hcmp4-t">${gapTxt}${recTxt}</p></div>` : '';
  const point = rec ? `${esc(rec.change || rec.label)} 방안을 검토합니다(예상 ${fmtN(A)}명 → ${fmtN(rec.visitors)}명). 아래 운영 조건 시뮬레이션에서 다른 조건과 비교할 수 있습니다.`
    : gap != null && gap < -10 ? `기준 예측이 목표보다 낮습니다. 목표를 ${fmtN(A)}명 수준으로 조정하거나, 관객층별 홍보 전략과 과거 흥행 사례를 참고해 기획 내용을 보강합니다.`
    : `좌석·인력·홍보물은 기준 예측(${fmtN(A)}명)에 맞춰 준비하고, 낙관적 예측(${fmtN(hi)}명)에 대비한 여유분을 둡니다.`;
  $('s-sum').innerHTML = `<div class="h4-l"><div class="hchips4">${chips.filter(Boolean).map(c => `<span class="hchip4">${esc(c)}</span>`).join('')}</div>
      <h1 id="heroH">${head}</h1><p class="h4-line">${line}</p>${''}</div>
    <div class="h4-r">${rng}${cmp ? `<hr>${cmp}` : ''}${dp(point)}</div>`;
  if (two) bindBands(lo, hi, lo5, hi5, f.range_check, few);
  if (nz(A) && !reduce) { const el = $('heroN'), t0 = performance.now(); const stp = t => { const k = Math.max(0, Math.min(1, (t - t0) / 1400)); el.textContent = fmtN(A * (1 - Math.pow(1 - k, 3))); if (k < 1) requestAnimationFrame(stp); }; requestAnimationFrame(stp); }
  requestAnimationFrame(animateIn);
}

/* ---------- ② 운영 일정 최적화: 입력한 기획안 + 실제로 시뮬레이션한 3개 안 → 선택·적용(2026-11-28) ---------- */
const SP_ = () => { const x = AD()?.schedule_plans; return x && x.status === 'OK' && (x.plans || []).length ? x : null; };
const ymd = d => String(d).slice(0, 10).replace(/-/g, '.');
function planPanel(sp, i) {
  const p = sp.plans[i], b = sp.plans[0], best = i === sp.best_index, base = i === 0, d = p.delta || {};
  const vTxt = base ? '입력한 기획안 기준' : `입력안 대비 ${chg(d.visitors_pct)}`;
  const tTxt = p.target_share == null ? null : base ? `목표 관객 비율 ${p.target_share}%` : `목표 관객 비율 ${p.target_share}% (입력안 ${b.target_share}%)`;
  const sIdx = p.season_index, sTxt = sIdx >= 1.1 ? `이 달에 시작한 비슷한 과거 프로그램은 평소보다 관객이 ${Math.round((sIdx - 1) * 100)}% 많았습니다.` : sIdx <= 0.9 ? `이 달에 시작한 비슷한 과거 프로그램은 평소보다 관객이 ${Math.round((1 - sIdx) * 100)}% 적었습니다.` : '이 달에 시작한 비슷한 과거 프로그램은 평소와 비슷했습니다.';
  const why = base ? '지금 입력한 일정으로 시뮬레이션한 결과입니다.' : best ? '예상 관람객, 목표 관객 비율, 과거 흥행 시기를 함께 따졌을 때 가장 유리한 안입니다.' : '입력한 기획안에서 일정만 바꿔 같은 방식으로 시뮬레이션한 안입니다.';
  return `<div class="pl5-h"><b>${esc(p.label)}</b>${best ? '<span class="pl5-star">★ 가장 유리</span>' : ''}</div>
    <p class="pl5-d">${ymd(p.s)} ~ ${ymd(p.e)} · 운영 ${p.operating_days}일</p>
    <div class="pl5-k"><div><small>예상 관람객</small><b>${fmtN(p.visitors)}명</b><span>${vTxt}</span></div>
      ${tTxt ? `<div><small>목표 관객</small><b>${p.target_share}%</b><span>${base ? '그 시기 방문객 중' : `${(d.target_pp ?? 0) >= 0 ? '+' : ''}${d.target_pp}%p`}</span></div>` : ''}
      <div><small>과거 흥행 시기</small><b>${sIdx >= 1.1 ? '좋음' : sIdx <= 0.9 ? '낮음' : '보통'}</b><span>${p.open_month}월 시작</span></div></div>
    <p class="pl5-w">${why} ${sTxt}${tTxt && !base ? ` ${esc(tTxt)}.` : ''} 예상 범위는 ${fmtN(p.range_80?.[0])}~${fmtN(p.range_80?.[1])}명입니다.</p>
    ${base ? '<button type="button" class="pl5-go" disabled>현재 기획안</button>' : `<button type="button" class="pl5-go" data-apply="${i}">이 기획안 적용해 보기</button>`}`;
}
function planCardAD() {
  const sp = SP_(), T = '운영 조건 시뮬레이션';
  if (!sp) return null;
  const btns = sp.plans.map((p, i) => `<button type="button" class="pl5-b${i === sp.best_index ? ' best' : ''}${i === sp.best_index ? ' on' : ''}" data-pi="${i}" aria-pressed="${i === sp.best_index}">
      <span>${i === sp.best_index ? '★ ' : ''}${esc(p.label)}</span><small>${ymd(p.s).slice(2)}~${ymd(p.e).slice(5)} · ${fmtN(p.visitors)}명</small></button>`).join('');
  const best = sp.plans[sp.best_index];
  const head = sp.best_index === 0 ? con(`입력한 기획안과 일정을 바꾼 ${sp.plans.length - 1}개 안을 시뮬레이션했습니다. <em>지금 입력한 일정</em>이 가장 유리합니다.`)
    : con(`입력한 기획안과 일정을 바꾼 ${sp.plans.length - 1}개 안을 시뮬레이션했습니다. 가장 유리한 안은 <em>${esc(best.label)}</em>입니다.`);
  const point = sp.best_index === 0 ? '지금 일정을 유지합니다. 다른 안을 눌러 일정별 차이를 비교해 볼 수 있습니다.'
    : `「${esc(best.label)}」 안을 검토합니다. 오른쪽 '이 기획안 적용해 보기'를 누르면 그 일정으로 전체 결과를 다시 시뮬레이션합니다.`;
  return card('c-opt', T, `${head}<div class="pl5"><div class="pl5-l" role="group" aria-label="시뮬레이션한 안">${btns}</div><div class="pl5-r" id="pl5r" aria-live="polite">${planPanel(sp, sp.best_index)}</div></div>
    ${exp('예상 관람객(50%), 목표 관객 비율(30%), 과거 흥행 시기(20%)를 입력한 기획안과 비교해 합친 점수로 고릅니다. 일정만 바꾼 비교이며 실제 결과를 보장하지는 않습니다.')}${dp(point)}`, { right: '' });
}
function bindPlans() {
  const sp = SP_(), box = document.querySelector('#c-opt .pl5'); if (!sp || !box) return;
  box.addEventListener('click', e => {
    const b = e.target.closest('[data-pi]');
    if (b) { box.querySelectorAll('.pl5-b').forEach(x => { x.classList.toggle('on', x === b); x.setAttribute('aria-pressed', String(x === b)); }); const pr = $('pl5r'); pr.innerHTML = planPanel(sp, +b.dataset.pi); pr.classList.remove('swap'); void pr.offsetWidth; pr.classList.add('swap'); countUp(pr); return; }
    const a = e.target.closest('[data-apply]'); if (!a) return;
    const p = sp.plans[+a.dataset.apply], rec = store.get(); if (!rec?.body || !app.newRun) return;
    const body = JSON.parse(JSON.stringify(rec.body));
    body.start_date = p.s; body.end_date = p.e; body.operating_schedule = { ...(body.operating_schedule || {}), days_of_week: p.days_of_week };
    const cd = body.operating_schedule.closed_dates; if (Array.isArray(cd)) body.operating_schedule.closed_dates = cd.filter(x => x >= p.s && x <= p.e);
    a.disabled = true; a.textContent = '이 일정으로 시뮬레이션하는 중…';
    app.newRun(body, rec.facility_name);
  });
}
function renderJudgeAD() { $('judgeTop').innerHTML = `<div class="ad4-full">${planCardAD() || conditionCardAD()}</div>`; bindPlans(); requestAnimationFrame(animateIn); }

/* ---------- ② 운영 조건 시뮬레이션: 입력한 조건 + 서비스가 바꿔 본 조건들 + 가장 유리한 조건 ---------- */
const csRows = cs => [...(cs.rows || []), ...(cs.combo ? [{ ...cs.combo, lever_name: '조합', label: '추천 조건 조합', change: cs.combo.change }] : [])];
function condChart(cs, recLabel) {
  const rows = [{ label: '지금 입력한 조건', lever_name: '입력', visitors: cs.base.visitors, change_pct: 0, base: true }, ...csRows(cs).filter(r => nz(r.change_pct))].sort((a, b) => b.visitors - a.visitors).slice(0, 10);
  const mx = Math.max(...rows.map(r => r.visitors), 1), W = 720, x0 = 250, x1 = 560, X = v => x0 + v / mx * (x1 - x0), rh = 30;
  const body = rows.map((r, i) => { const y = 10 + i * rh, on = r.label === recLabel, ref = r.reference;
    const fill = r.base ? '#1F1D2B' : on ? '#E6007E' : ref ? '#D9D6E0' : r.change_pct >= 0 ? '#F28FC4' : '#C4BEF0';
    return `<text x="0" y="${y + 14}" font-size="12" fill="#6B6878">${esc(r.lever_name || '')}</text><text x="70" y="${y + 14}" font-size="13" font-weight="${on || r.base ? 800 : 600}" fill="${on ? '#E6007E' : '#3D3A47'}">${esc(String(r.label).slice(0, 18))}${on ? ' ★' : ''}</text>
      <g class="ad4-hb" style="--d:${i * 60}ms;transform-origin:${x0}px 0"><rect x="${x0}" y="${y + 3}" width="${Math.max(2, X(r.visitors) - x0)}" height="14" rx="5" fill="${fill}"/></g>
      <text x="${X(r.visitors) + 8}" y="${y + 14}" font-size="12.5" font-weight="700" fill="#3D3A47">${fmtN(r.visitors)}명</text>
      <text x="${W}" y="${y + 14}" text-anchor="end" font-size="12" font-weight="700" fill="${r.base ? '#6B6878' : r.change_pct >= 0 ? '#B8006A' : '#5B53B8'}">${r.base ? '기준' : chg(r.change_pct)}${ref ? ' · 참고' : ''}</text>`; }).join('');
  return `<svg viewBox="0 0 ${W} ${20 + rows.length * rh}" width="100%" class="ad4-go ad4-cond" role="img" aria-label="운영 조건별 예상 관람객">${body}</svg>`;
}
const FEE_NOTE = c => /요금 유료 → 무료/.test(c || '') ? ' 무료 전환은 입장 수입이 줄어드므로 수입 목표와 함께 비교합니다.' : '';
function conditionCardAD() {
  const cs = AD().condition_search, r = '', T = '운영 조건 시뮬레이션', f = AD().forecast || {};
  if (!cs || cs.status !== 'OK') return card('c-opt', T, `${con(cs ? '이번에는 운영 조건 시뮬레이션을 하지 못했습니다.' : '이 결과는 운영 조건 시뮬레이션 기능이 생기기 전에 저장된 결과입니다.')}${exp(cs ? '' : '새로 시뮬레이션하면 입력한 조건의 결과와 함께, 서비스가 요금·개막 시기·기간·휴관 등을 바꿔 돌려 본 결과와 가장 유리한 조건이 표시됩니다.')}`);
  const all = csRows(cs), strong = all.filter(x => !x.reference), levers = cs.levers || [], none = levers.filter(l => !l.effect);
  const rec = cs.recommended_is_base ? null : cs.recommended, ref = cs.best_reference;
  const head = !all.length ? con('이 공간은 과거 운영 사례가 적어 다른 운영 조건과 비교하기 어렵습니다.')
    : con(`입력한 조건을 포함해 운영 조건을 바꾼 ${all.length + 1}가지 경우를 시뮬레이션했습니다. ${rec ? `가장 유리한 조건은 <em>${esc(rec.change || rec.label)}</em>(${fmtN(rec.visitors)}명)입니다.` : '<em>지금 입력한 조건</em>이 가장 유리합니다.'}`);
  const refTxt = ref ? `<p class="ad4-tip"><b>참고 조건</b> ${esc(ref.change || ref.label)}일 때 ${fmtN(ref.visitors)}명(${chg(ref.change_pct)})으로 더 많게 나왔지만, 과거에 같은 조건으로 운영한 사례가 ${ref.support_rows}건뿐이라 추천에서는 뺐습니다.</p>` : '';
  const noneTxt = none.length ? `<p class="ad4-tip"><b>바꿔도 결과가 거의 같은 조건</b> ${none.map(l => esc(l.name)).join(', ')} (예상 관람객 차이 2% 미만)</p>` : '';
  const point = rec ? `${esc(rec.change || rec.label)} 방안을 우선 검토합니다(예상 관람객 ${fmtN(f.visitors)}명 → ${fmtN(rec.visitors)}명).${FEE_NOTE(rec.change)}`
    : ref ? `지금 조건을 유지하되, ${esc(ref.change || ref.label)} 방안은 비슷한 과거 사례를 더 확인한 뒤 판단합니다.`
    : !all.length ? '운영 조건 비교 대신 과거 유사 사례와 관객층별 홍보 전략을 참고해 판단합니다.' : '지금 조건을 유지합니다. 다른 운영 조건은 예상 관람객을 늘리지 못했습니다.';
  return card('c-opt', T, `${head}${all.length ? condChart(cs, rec?.label) : ''}${exp(all.length ? '검은 막대는 지금 입력한 조건, 분홍(★)은 가장 유리한 조건입니다. 회색 \'참고\'는 과거에 같은 조건으로 운영한 사례가 적어 결과를 참고로만 보는 조건입니다.' : '')}${refTxt}${noneTxt}${dp(point)}`, { right: r });
}

/* ---------- ③ 관객층 분석 · 홍보 전략: 연령대별로 나눠 보여 줌 ---------- */
/* 받침에 맞는 조사(이/가, 은/는, 을/를) */
const josa = (w, pair) => { const c = String(w).trim().slice(-1).charCodeAt(0); const has = c >= 0xAC00 && c <= 0xD7A3 ? (c - 0xAC00) % 28 > 0 : false; return w + (has ? pair[0] : pair[1]); };
const ROLE_C = { '주요 방문층': 'hot', '방문이 적은 층': 'vio', '다른 시설보다 많이 찾음': 'hot', '다른 시설보다 덜 찾음': 'vio', '목표 관객': 'ok', '평균 수준': '' };
const monthsTxt = () => { const sc = R.plan?.scenario || {}, a = sc.start_date ? +String(sc.start_date).slice(5, 7) : null, b = sc.end_date ? +String(sc.end_date).slice(5, 7) : a; return !a ? '' : a === b ? `${a}월` : `${a}~${b}월`; };   // 해를 넘기는 기간(12~4월)도 시작·끝 달로
function ageRow(a, af, seg, tg) {
  const me = af.age_share?.[a], ref = af.age_ref_share?.[a], d = af.age_detail?.[a], fw = af.facility_weekend_pct, mx = Math.max(...AGES6.map(x => Math.max(af.age_share?.[x] || 0, af.age_ref_share?.[x] || 0)), 1);
  const topAge = AGES6.reduce((x, y) => ((af.age_share?.[y] || 0) > (af.age_share?.[x] || 0) ? y : x), AGES6[0]);
  // 주요 방문층 = 전체 방문객 중 비율이 가장 높은 연령대. 다른 시설과의 비교는 별도 표시
  const rel = nz(me) && nz(ref) ? (me >= ref * 1.15 ? '다른 시설보다 많이 찾음' : me <= ref * 0.85 ? '다른 시설보다 덜 찾음' : null) : null;
  const role = a === topAge ? '주요 방문층' : tg.includes(a) ? '목표 관객' : rel || '평균 수준';
  const ratio = nz(me) && nz(ref) && ref > 0 ? me / ref : null;
  const why = ratio == null ? '' : ratio >= 1.15 ? `비슷한 시설보다 ${ratio.toFixed(1)}배 많이 찾아 <b>주요 방문층</b>입니다.` : ratio <= 0.85 ? `비슷한 시설의 ${Math.round(ratio * 100)}% 수준으로 <b>적게 찾는 층</b>입니다.` : '비슷한 시설과 비슷한 수준으로 찾습니다.';
  const wk = d && nz(fw) ? (d.weekend_pct >= fw + 5 ? `주로 주말에 옴(방문의 ${d.weekend_pct}%가 주말)` : d.weekend_pct <= fw - 5 ? `평일에 많이 옴(주말 방문 ${d.weekend_pct}%)` : `평일·주말 고르게 옴`) : '';
  const bar = (v, cls) => `<span class="ag5-b ${cls}"><i style="--w:${nz(v) ? v / mx * 100 : 0}%"></i><b>${nz(v) ? v.toFixed(1) + '%' : '-'}</b></span>`;
  return `<div class="ag5 ${ROLE_C[role] || ''}"><div class="ag5-a"><b>${ageShort(a)}</b><span class="sg5-r">${role}</span>${a === topAge && tg.includes(a) ? '<span class="sg5-r">목표 관객</span>' : ''}${rel && role !== rel ? `<span class="ag5-top">${rel}</span>` : ''}</div>
    <div class="ag5-g">${bar(me, 'me')}${bar(ref, 'ref')}</div>
    <div class="ag5-t ag5-pct"><b>${nz(me) ? me.toFixed(1) + '%' : '-'}</b></div>
    ${seg ? `<div class="ag5-s"><p><span>이 연령대는</span>${esc(seg.why)}</p><p><span>이렇게 알리세요</span>${esc(seg.strategy)}${(seg.channels || []).length ? ` <em>${seg.channels.map(esc).join(' · ')}</em>` : ''}${seg.timing ? ` <small>${esc(seg.timing)}</small>` : ''}</p>${seg.message ? `<p class="ag5-q">“${esc(seg.message)}”</p>` : ''}</div>` : ''}</div>`;
}
function audienceCardAD() {
  const af = AD().audience_fit || {}, r = '', T = '관객층 분석 · 홍보 전략', fac = AD().facility?.name || '이 시설';
  if (withheld(af)) return card('c-aud', T, `${con('관객층 분석은 표시하지 않습니다.')}${exp(LG_HOLD)}`, { right: r, cls: 'soft' });
  if (af.status !== 'OK') return card('c-aud', T, naMsg('미제공', da(af.reason)), { cls: 'soft' });
  const tg = (af.target_fit?.target || '').split(' ').filter(x => AGES6.includes(x)), st = af.strategy?.status === 'OK' ? af.strategy : null;
  if (!af.age_share) return card('c-aud', T, `${con('이 결과는 연령대별 비중 비교 기능이 생기기 전에 저장된 결과입니다.')}${exp('새로 시뮬레이션하면 연령대별 방문 비중과 연령대별 홍보 전략이 표시됩니다.')}`, { right: r, cls: 'soft' });
  const ref = af.reference_group || '같은 유형', mtx = monthsTxt(af.months);
  const ranked = AGES6.filter(a => nz(af.age_share[a]) && nz(af.age_ref_share?.[a])).sort((x, y) => (af.age_share[y] / af.age_ref_share[y]) - (af.age_share[x] / af.age_ref_share[x]));
  const top = AGES6.reduce((x, y) => ((af.age_share[y] || 0) > (af.age_share[x] || 0) ? y : x), AGES6[0]), rhi = ranked[0], low = ranked[ranked.length - 1];
  const head = con(`기획 기간(${mtx}) ${esc(fac)} 방문객 중 <em>${ageShort(top)}</em> 비율이 ${af.age_share[top].toFixed(1)}%로 가장 높습니다.${rhi && rhi !== top ? ` 비슷한 시설과 비교하면 <em>${ageShort(rhi)}</em>${josa(ageShort(rhi), ['을', '를']).slice(ageShort(rhi).length)} 특히 많이 찾습니다.` : ''}`);
  const basis = `<p class="ad4-read">기획 기간(${mtx}) 동안 ${esc(fac)} 방문객의 연령대 비율을 비슷한 시설(${esc(ref)}) 평균과 비교한 수치입니다. 방문객 비율이 가장 높은 연령대를 주요 방문층으로, 비슷한 시설보다 비율이 뚜렷이 높거나 낮은 연령대를 따로 표시했습니다.</p>`;
  const segBy = Object.fromEntries((st?.segments || []).map(s => [s.age, s]));
  const rows = `<div class="ag5-h"><span>연령대</span><span>막대: 전체 방문객 중 연령대 비율 (<i class="me"></i>이 시설 <i class="ref"></i>비슷한 시설 평균)</span><span>전체 방문객 중 비율</span></div>${AGES6.map(a => ageRow(a, af, segBy[a], tg)).join('')}`;
  const point = st?.summary ? esc(st.summary) : top ? `주요 방문층인 ${josa(ageShort(top), ['이', '가'])} 많이 보는 경로로 먼저 알리고, 덜 찾는 ${ageShort(low)}에게는 따로 알릴 방법을 준비합니다.` : '연령대마다 소식을 주로 접하는 경로가 다르므로 홍보 경로를 나눠 준비합니다.';
  return card('c-aud', T, `${head}${basis}<div class="ag5-l">${rows}</div>${!st ? exp('이번에는 연령대별 홍보 방법을 정리하지 못했습니다. 다시 시뮬레이션하면 표시됩니다.') : ''}${dp(point)}`, { right: r, cls: 'soft' });
}

/* ---------- ④ 과거 유사 사례 ---------- */
/* 2026-11-29: 사례 이미지 표시는 뺐습니다(노트북 이전 시 외부 이미지 의존을 줄이기 위함). 사례 카드는 번호 · 흥행 여부 색으로 구분합니다. */
function hitInfo(c, med) {
  if (!nz(c.per_unit) || !nz(med) || med <= 0) return null;
  const ratio = c.per_unit / med;
  return { ratio, hit: ratio >= 1.3 ? true : ratio <= 0.7 ? false : null,
    text: ratio >= 1.3 ? `비슷한 프로그램 평균(${fmtN(Math.round(med))}명)보다 관객이 ${times(ratio)} 많았던 흥행 사례입니다.`
      : ratio <= 0.7 ? `비슷한 프로그램 평균(${fmtN(Math.round(med))}명)의 ${times(ratio)} 수준으로 관객이 적었습니다.` : `비슷한 프로그램 평균(${fmtN(Math.round(med))}명)과 비슷한 수준이었습니다.` };
}
function strip(cases, ours, unit) {
  const vs = cases.map(c => c.per_unit).filter(nz); if (!vs.length) return '';
  const all = [...vs, ...(nz(ours) ? [ours] : [])], mn = Math.min(...all), mx = Math.max(...all), W = 600, X = v => 30 + (v - mn) / ((mx - mn) || 1) * (W - 60);
  /* 유사도 차이가 눈에 보이도록 이번 사례들 안에서 가장 낮은~높은 유사도를 양 끝으로 잡아 크기(반지름 7~22)·색(연보라→진한 남보라)을 벌림 */
  const sims = cases.map(c => c.similarity || 0), sLo = Math.min(...sims), sHi = Math.max(...sims), tOf = v => sHi > sLo ? (v - sLo) / (sHi - sLo) : 1;
  const mix = t => { const a = [212, 206, 246], b = [52, 36, 168]; return `rgb(${a.map((x, k) => Math.round(x + (b[k] - x) * t)).join(',')})`; };
  const order = cases.map((c, i) => i).filter(i => nz(cases[i].per_unit)).sort((x, y) => (cases[y].similarity || 0) - (cases[x].similarity || 0));   // 큰 점 먼저 → 작은 점이 위에
  const dotsS = order.map((i, k) => { const c = cases[i], t = tOf(c.similarity || 0);
    return `<circle class="ad4-dot cs5-pt" tabindex="0" data-i="${i}" style="--d:${k * 90}ms" cx="${X(c.per_unit)}" cy="52" r="${(7 + t * 15).toFixed(1)}" fill="${mix(t)}" stroke="#fff" stroke-width="2"/>`; }).join('');
  const legend = `<g transform="translate(${W / 2 - 70},104)"><text x="0" y="0" font-size="10.5" fill="#6B6878">유사도</text><circle cx="52" cy="-4" r="4" fill="${mix(0)}"/><text x="60" y="0" font-size="10.5" fill="#9A97A6">낮음</text><circle cx="98" cy="-4" r="7" fill="${mix(.5)}"/><circle cx="122" cy="-4" r="10" fill="${mix(1)}"/><text x="136" y="0" font-size="10.5" fill="#9A97A6">높음</text></g>`;
  const me = nz(ours) ? `<g class="ad4-dot" style="--d:${cases.length * 90}ms"><circle cx="${X(ours)}" cy="52" r="16" fill="#E6007E" stroke="#fff" stroke-width="3"/><text x="${X(ours)}" y="18" text-anchor="${X(ours) > W - 110 ? 'end' : X(ours) < 110 ? 'start' : 'middle'}" font-size="13" font-weight="800" fill="#E6007E">현재 기획안 ${fmtN(ours)}명</text></g>` : '';
  const uw = unit === '일평균' ? '하루 평균 관람객' : '회당 관람객';
  return `<div class="cs5-strip"><svg viewBox="0 0 ${W} 120" width="100%" class="ad4-go ad4-strip" role="img" aria-label="비슷한 사례 ${uw}과 현재 기획안"><line x1="30" x2="${W - 30}" y1="52" y2="52" stroke="#DDD9EA" stroke-width="3" stroke-linecap="round"/>${dotsS}${me}${legend}
    <text x="30" y="98" font-size="12" font-weight="700" fill="#6B6878">${fmtN(mn)}명</text><text x="30" y="110" font-size="10.5" fill="#9A97A6">가장 적은 사례</text>
    <text x="${W - 30}" y="98" text-anchor="end" font-size="12" font-weight="700" fill="#6B6878">${fmtN(mx)}명</text><text x="${W - 30}" y="110" text-anchor="end" font-size="10.5" fill="#9A97A6">가장 많은 사례</text></svg>
    <p class="cs5-cap">점 하나가 비슷한 과거 프로그램 하나이고, 오른쪽으로 갈수록 ${uw}이 많았던 사례입니다. 점이 크고 진할수록 현재 기획안과 더 비슷한 사례(아래 범례)이고, 분홍 점이 현재 기획안의 예상입니다.</p><div class="cs5-tip" role="tooltip" hidden></div></div>`;
}
const caseLi = (c, unit, med, kind, i = 0) => { const h = hitInfo(c, med), sim = Math.round((c.similarity || 0) * 100);
  return `<li class="cs5 ${h?.hit ? 'is-hit' : h?.hit === false ? 'is-low' : 'is-mid'}"><span class="cs5-no" aria-hidden="true">${String(i + 1).padStart(2, '0')}</span><div class="cs5-b">
    <div class="cs5-h"><b>${esc(c.title)}</b>${h?.hit ? '<span class="tag4 ok">흥행</span>' : h?.hit === false ? '<span class="tag4 yl">저조</span>' : ''}<span class="cs5-sim" title="이번 기획과의 유사도"><i><u style="width:${sim}%"></u></i><em>유사도 ${sim}%</em></span></div>
    <p class="cs5-m">${esc(c.venue || '')} · ${String(c.start_date).slice(0, 4)}년 ${md(c.start_date)}${c.end_date && c.end_date !== c.start_date ? `~${md(c.end_date)}` : ''}${nz(c.sessions) ? ` · ${c.sessions}회` : ''} · ${unit} <b>${fmtN(c.per_unit)}명</b> · 총 ${fmtN(c.total_visitors)}명</p>
    <p class="sim4-s"><span class="ad4-why">유사점</span>${[...(c.same || []), ...(c.content_reason ? [c.content_reason] : [])].map(t => `<span class="tag4 gr">${esc(t)}</span>`).join('') || '<span class="tag4 gr">주제·장르</span>'}${c.caution ? `<span class="tag4 yl">${esc(c.caution)}</span>` : ''}</p>
    ${(() => { const info = c.info || {}, facts = ['출연', '관람 대상', '관람 연령', '요금'].filter(k => info[k]).map(k => `<span><b>${k}</b> ${esc(String(info[k]).slice(0, 60))}</span>`).join('') + (c.web_count ? `<span><b>참고 자료</b> 네이버 뉴스·블로그 ${c.web_count}건</span>` : '');
      const rows = [['어떤 프로그램', c.subject], ['운영 특징', c.operation], ['관객 특징', c.audience], [h?.hit === false ? '관객이 적었던 이유' : '흥행 요소', c.factors], ['이번 기획 참고', c.takeaway]].filter(r => r[1]);
      return `${facts ? `<p class="cs5-f">${facts}</p>` : ''}<div class="cs5-x${h?.hit ? ' on' : ''}">${h ? `<p class="cs5-r">${esc(h.text)}</p>` : ''}${rows.map(([k, v]) => `<p${k === '이번 기획 참고' ? ' class="cs5-k"' : ''}><span>${k}</span>${esc(v)}</p>`).join('')}</div>`; })()}
  </div></li>`; };
function bindStripTips(root, cases, unit) {
  root.querySelectorAll('.cs5-strip').forEach(box => {
    const tip = box.querySelector('.cs5-tip');
    const show = el => { const c = cases[+el.dataset.i]; if (!c) return;
      tip.innerHTML = `<b>${esc(c.title)}</b><span>${esc(c.venue || '')} · ${String(c.start_date).slice(0, 7).replace('-', '.')}</span><span>${unit} ${fmtN(c.per_unit)}명 · 유사도 ${Math.round((c.similarity || 0) * 100)}%</span>`;
      const b = box.getBoundingClientRect(), r = el.getBoundingClientRect(); tip.hidden = false;
      tip.style.left = `${Math.max(0, Math.min(b.width - tip.offsetWidth, r.left - b.left + r.width / 2 - tip.offsetWidth / 2))}px`; tip.style.top = `${r.top - b.top - tip.offsetHeight - 8}px`; };
    box.querySelectorAll('.cs5-pt').forEach(el => { el.addEventListener('mouseenter', () => show(el)); el.addEventListener('focus', () => show(el)); el.addEventListener('mouseleave', () => { tip.hidden = true; }); el.addEventListener('blur', () => { tip.hidden = true; }); });
  });
}
function similarCardAD() {
  const sc = AD().similar_cases || {}, f = AD().forecast || {}, r = '', T = '과거 유사 사례 비교', kind = AD().facility?.kind;
  if (sc.status !== 'OK' || !(sc.cases || []).length) return card('c-sim', T, `${con('비교 가능한 과거 프로그램이 없습니다.')}${exp(esc(da(sc.reason || '')))}`);
  const cs = sc.cases, unit = cs[0].unit === '하루 평균' ? '일평균' : '회당', med = median(cs.map(c => c.per_unit).filter(nz)), ours = f.daily_avg ?? f.visitors;
  const cmp = nz(med) && nz(ours) ? (ours > med * 1.15 ? '보다 높게' : ours < med * 0.85 ? '보다 낮게' : '와 비슷한 수준으로') : '';
  const hits = cs.filter(c => hitInfo(c, med)?.hit);
  const adv = (sc.advice || []).filter(Boolean);
  const point = adv.length ? `비슷한 과거 사례로 보아 이번 기획에서 검토해 볼 방향입니다.<ul class="ad4-adv">${adv.map(t => `<li>${esc(t)}</li>`).join('')}</ul>`
    : hits.length ? `흥행 사례 「${esc(hits[0].title)}」의 구성·시기를 이번 기획에 반영할지 검토합니다.` : cmp === '보다 높게' ? '이번 예측이 비슷한 사례보다 높습니다. 홍보·좌석 계획이 이 수준을 감당할 수 있는지 점검합니다.' : '비슷한 사례의 운영 방식을 참고해 기획을 보완합니다.';
  return card('c-sim', T, `${con(`비슷한 과거 프로그램의 ${unit} 관람객은 보통 <em>${fmtN(Math.round(med))}명</em>이었습니다.${cmp ? ` 이번 기획은 이${cmp} 시뮬레이션되었습니다.` : ''}`)}${strip(cs, ours, unit)}
    ${exp('점에 마우스를 올리면 어떤 프로그램인지 볼 수 있습니다.')}
    <ul class="cs5-l">${cs.slice(0, 4).map((c, i) => caseLi(c, unit, med, kind, i)).join('')}</ul>${dp(point)}`, { right: r });
}

/* ---------- ⑤ 가상 관객 반응 ---------- */
const AGE_COL = { '20대 미만': '#F5A524', '20대': '#7C6FE0', '30대': '#17A2A8', '40대': '#E6007E', '50대': '#3B82F6', '60대 이상': '#8D6E63' };
const avatar = (p, i) => { const c = AGE_COL[p.age] || ['#7C6FE0', '#17A2A8', '#E6007E', '#3B82F6', '#F5A524'][i % 5];
  return `<span class="av5" style="--c:${c}" aria-hidden="true"><svg viewBox="0 0 40 40"><rect width="40" height="40" rx="14" fill="var(--c)"/><circle cx="20" cy="16" r="7" fill="#fff" opacity=".95"/><path d="M7 36c1.5-8 6.6-12 13-12s11.5 4 13 12z" fill="#fff" opacity=".95"/></svg></span>`; };
/* '무엇이 바뀌면 오겠나' 답을 주제로 묶음(AI interview_split.LEVER_THEMES 와 같은 키워드) */
const LEVER_THEMES = [['요금·할인', ['입장료', '무료', '할인', '비용', '가격', '요금', '부담']], ['전시·공연 내용 소개', ['소개', '내용', '대표', '이야기', '설명', '작품', '후기']],
  ['체험·연계 프로그램', ['체험', '프로그램', '굿즈', '이벤트', '해설', '강연']], ['교통·접근성', ['교통', '거리', '가기 편', '가까', '주차', '동선']],
  ['시간·일정', ['시간', '주말', '저녁', '주중', '야간', '평일']], ['함께 갈 사람', ['친구', '가족', '아이', '함께', '같이', '연인']]];
const NONE_RE = /특별히 없음|특별한 걸림돌 없음|^없음$/;
function ivData() {   // 인터뷰 블록(백엔드 품질 검사 통과분)만으로 응답자 카드·집계를 만든다
  const iv = V.blk('interview');
  if (!(iv && iv.status === 'COMPLETED' && iv.meaningful !== false)) return null;
  const people = (iv.answers || []).filter(a => a.comment).map(a => ({ who: [a.age ? ageShort(a.age) : '', a.sex || ''].filter(Boolean).join(' '), age: a.age, sex: a.sex,
    group: { '가겠다': '긍정', '안 가겠다': '부정', '잘 모르겠다': '망설임' }[a.intent] || (a.interest >= 4 ? '긍정' : a.interest <= 2 ? '부정' : '망설임'), intent: a.intent, interest: a.interest,
    barrier: NONE_RE.test(a.barrier || '') ? null : a.barrier, channel: a.channel, comment: a.comment, change: NONE_RE.test(a.would_change_mind || '') ? null : a.would_change_mind }));
  const cnt = k => people.reduce((o, p) => (p[k] ? { ...o, [p[k]]: (o[p[k]] || 0) + 1 } : o), {});
  const themes = {};
  people.forEach(p => LEVER_THEMES.forEach(([name, keys]) => { if (p.change && keys.some(k => p.change.includes(k))) themes[name] = (themes[name] || 0) + 1; }));
  const ints = people.map(p => p.interest).filter(nz);
  return { n: iv.n_personas, people, stats: { n: people.length, group: cnt('group'), barrier: cnt('barrier'), channel: cnt('channel'), lever_themes: themes,
    interest_mean: ints.length ? ints.reduce((x, y) => x + y, 0) / ints.length : null, levers: people.map(p => p.change).filter(Boolean).slice(0, 8) } };
}
const BARRIER_TIP = { '비용': '할인·패키지 요금 또는 무료 연계 프로그램', '거리': '교통 안내·주변 연계 동선', '시간': '평일 저녁·주말 회차 조정', '관심': '대표 작품·출연자를 앞세운 홍보 메시지', '정보': '온라인·SNS 사전 안내' };
const LEVER_TIP = { '요금·할인': '조기 예매·동반 할인 등 요금 혜택', '전시·공연 내용 소개': '대표 작품·핵심 이야기를 담은 사전 소개 콘텐츠', '체험·연계 프로그램': '체험·해설 등 연계 프로그램', '교통·접근성': '교통·동선 안내', '시간·일정': '방문하기 쉬운 시간대 회차·운영', '함께 갈 사람': '가족·친구 동반 패키지' };
const topOf = o => Object.entries(o || {}).sort((a, b) => b[1] - a[1]);
const miniBars = (o, n, tone) => { const e = topOf(o).slice(0, 4); return e.length ? `<div class="iv5-bars">${e.map(([k, v]) => `<div><span>${esc(k)}</span><i class="${tone}" style="--w:${Math.round(v / n * 100)}%"></i><b>${v}명</b></div>`).join('')}</div>` : '<p class="c4-f">해당 응답 없음</p>'; };
const person = (p, i) => `<figure class="iv5-p ${p.group === '긍정' ? 'pos' : p.group === '부정' ? 'neg' : 'mid'}">${avatar(p, i)}<div><figcaption><b>${esc(p.who || `가상 관객 ${i + 1}`)}</b><span class="iv5-g">${esc(p.intent || p.group)}</span></figcaption>
  <blockquote>${esc(p.comment)}</blockquote>${p.group !== '긍정' && p.barrier ? `<p class="iv5-t">망설이는 이유 · ${esc(p.barrier)}</p>` : ''}${p.change ? `<p class="iv5-t c">이런 점이 있으면 방문 · ${esc(p.change)}</p>` : ''}</div></figure>`;
function interviewSplitAD() {
  const d = ivData(), r = '', tagIV = '<span class="tag4 vio">AI 가상 응답</span>', T = '가상 관객 반응';
  if (!d) { const iv = V.blk('interview'); const why = IV_REASON[iv?.reason_code] || da(iv?.reason) || '가상 인터뷰를 실행하지 않았습니다.'; return card('c-iv', T, `${con('이번 시뮬레이션에는 가상 관객 반응이 없습니다.')}${exp(why)}`, { right: tagIV, cls: 'soft' }); }
  const s = d.stats, n = s.n || d.people.length, G = s.group || {}, b = topOf(s.barrier)[0], lv = topOf(s.lever_themes)[0];
  const head = con(`가상 관객 ${n}명 중 <em>긍정 ${G['긍정'] || 0}명</em> · 망설임 ${G['망설임'] || 0}명 · 부정 ${G['부정'] || 0}명입니다.${b ? ` 가장 많이 꼽힌 망설임 이유는 '${esc(b[0])}'(${b[1]}명)입니다.` : ''}`);
  const stack = `<div class="iv5-stack ad4-go" role="img" aria-label="참여 의향 분포">${['긍정', '망설임', '부정'].map(k => (G[k] ? `<i class="${k === '긍정' ? 'pos' : k === '부정' ? 'neg' : 'mid'}" style="--w:${G[k] / n * 100}%"><em>${k} ${G[k]}</em></i>` : '')).join('')}</div>`;
  const panel = (t, html) => `<div class="iv5-k"><p class="ad4-sub">${t}</p>${html}</div>`;
  const insights = `<div class="iv5-ins">${panel('방문을 망설이는 이유', miniBars(s.barrier, n, 'neg'))}${panel('이런 점이 있으면 가 보겠다는 응답', miniBars(s.lever_themes, n, 'pos'))}${panel('전시·공연 소식을 접하는 경로', miniBars(s.channel, n, 'vio'))}</div>`;
  const by = g => d.people.filter(p => p.group === g);
  const col = (g, t) => `<div class="iv5-c"><p class="ad4-sub">${t} <small>${by(g).length}명</small></p>${by(g).slice(0, 2).map((p, i) => person(p, d.people.indexOf(p))).join('') || '<p class="c4-f">해당 응답 없음</p>'}</div>`;
  const tip = lv ? LEVER_TIP[lv[0]] : b ? BARRIER_TIP[Object.keys(BARRIER_TIP).find(k => b[0].includes(k))] : null;
  const point = lv && tip ? `가상 관객 ${n}명 중 ${lv[1]}명이 '${esc(lv[0])}' 같은 점이 있으면 가 보겠다고 답했습니다. ${tip}을 운영 계획과 홍보에 반영하는 방안을 검토합니다.` : tip ? `가장 많이 꼽힌 망설임 이유는 '${esc(b[0])}'입니다. ${tip}을 검토합니다.` : '대표 응답을 홍보 문구 점검에 활용합니다.';
  return card('c-iv', T, `${head}${stack}${insights}<div class="iv5-cols">${col('긍정', '긍정 반응')}${col('망설임', '망설임')}${col('부정', '부정 반응')}</div>
    ${exp(`이 시설 방문객의 연령·성별·거주지 구성에 맞춰 만든 가상 관객${n ? ` ${n}명` : ''}의 반응입니다. 실제로도 한 사람이 특정 전시·공연을 보러 갈 가능성은 높지 않아 망설임·부정 응답이 많은 것이 일반적입니다. 응답 비율보다 망설이는 이유와 방문 계기를 기획에 활용합니다.`)}${dp(point)}`, { right: `${tagIV}${r}`, cls: 'soft' });
}
function renderMoreAD() {
  const hint = document.querySelector('#s-more p'); if (hint) hint.hidden = true;   // '자세히 보기' 버튼을 없앴으므로 안내 문구도 숨김
  const cells = [['w12', audienceCardAD()], ['w12', similarCardAD()], ['w12', interviewSplitAD()]];
  $('moreGrid').innerHTML = cells.map(([w, h]) => `<div class="${w}">${h}</div>`).join('');
  const cs = AD().similar_cases?.cases || [], unit = cs[0]?.unit === '하루 평균' ? '일평균' : '회당';
  bindStripTips($('moreGrid'), cs, unit);
  requestAnimationFrame(animateIn);
}

/* ---------- 자세히 보기(상세 설명) ---------- */
const P = t => `<p class="m4-n">${t}</p>`;
const AD_DETAIL = {
  'ad-total': () => {
    const a = AD(), f = a.forecast || {}, [lo, hi] = f.range_80 || [], val = a.model?.validation || {}, yrs = Object.keys(val.years || {}), ape = val.median_ape || [];
    const bars = yrs.map((y, i) => `<div><span class="l">${esc(y.replace('(KOPIS)', ''))}년</span><span class="bar4"><i style="width:${Math.min(100, (ape[i] || 0) * 200)}%"></i></span><b>${nz(ape[i]) ? Math.round(ape[i] * 100) + '%' : '—'}</b><small>${N0(val.years[y])}건</small></div>`).join('');
    const [lo5, hi5] = Array.isArray(f.range_50) ? f.range_50 : [], two = nz(lo5) && nz(hi5);   // 2026-12-01 두 겹 범위(있을 때만)
    return ['시뮬레이션 결과', '예상 관람객 상세', sec('요약', kpis([['기준 예측', `${fmtN(f.visitors)}명`, null, 'hot'], two && ['가능성 높은 범위', `${fmtN(lo5)}~${fmtN(hi5)}명`], ['보수적 예측', `${fmtN(lo)}명`], ['낙관적 예측', `${fmtN(hi)}명`], f.operating_days > 1 && ['일평균', `${fmtN(f.daily_avg)}명`]]))
      + sec('예측 범위 활용', P(`같은 조건으로 10회 운영하면 ${two ? `약 5회는 ${fmtN(lo5)}명~${fmtN(hi5)}명(가능성 높은 범위), ` : ''}약 8회는 ${fmtN(lo)}명~${fmtN(hi)}명 사이의 결과가 나옵니다. 좌석 판매 목표·안내 인력·홍보물 수량은 ${two ? `가능성 높은 범위(${fmtN(lo5)}~${fmtN(hi5)}명) 안에서 ` : ''}기준 예측(${fmtN(f.visitors)}명)에 맞추고, 대기 공간·추가 회차 등은 낙관적 예측(${fmtN(hi)}명)을 기준으로 사전 준비합니다. 최소 운영 계획(손익 점검)은 보수적 예측(${fmtN(lo)}명)으로 검토합니다.`))
      + sec('입력 조건', `<table class="ad4-tb"><tbody><tr><td>공간</td><td>${esc(a.facility?.name || '')} ${esc(a.facility?.venue || '')}</td></tr><tr><td>테마</td><td>${esc(a.inputs?.theme || '')}</td></tr>
          <tr><td>인지도</td><td>${esc(a.inputs?.recognition_text || '')} <small>${/자동 라벨/.test(a.inputs?.recognition_source || '') ? '프로그램명으로 자동 판단' : '판단 정보 없음(기본)'}</small></td></tr><tr><td>시간대</td><td>${esc(a.inputs?.time_slot || '')}</td></tr>
          <tr><td>요금</td><td>${a.inputs?.paid ? '유료' : '무료'}</td></tr><tr><td>기간 · 운영일</td><td>${a.inputs?.period_days}일 중 ${a.inputs?.operating_days}일 운영</td></tr></tbody></table>`)
      + (bars ? sec('다른 해 실제 기록으로 정확도 확인', `<div class="hb4">${bars}</div>` + P('2025년 기록으로 만든 시뮬레이터로 다른 해에 실제 열렸던 프로그램의 관람객을 예측해 실제와 비교했습니다. 막대는 예측이 실제와 보통 몇 % 차이 났는지이며, 낮을수록 정확합니다.')) : '')
      + sec('계산 방법', P(`2025년 실제 관람 기록을 바탕으로 한 시뮬레이터가 이번 기획의 공간·테마·인지도·기간·시간대·요금과 그 시기 시설 방문객 특성을 함께 반영해 계산했습니다.${nz(a.facility?.n_train) && a.facility.n_train < 15 ? ` 이 공간의 2025년 운영 기록은 ${a.facility.n_train}건으로 적어 결과의 폭이 넓습니다.` : ''}`) + `<p class="m4-n ad4-lic">${esc(a.model?.license || 'Built with PriorLabs-TabPFN')}</p>`)];
  },
  'ad-opt': () => {
    const cs = AD().condition_search;
    if (!cs || cs.status !== 'OK') return ['운영 조건', '운영 조건 시뮬레이션', P('이 결과에는 운영 조건 시뮬레이션이 없습니다. 새로 시뮬레이션하면 입력 조건과 함께 다른 운영 조건의 결과가 표시됩니다.')];
    const rows = csRows(cs), rec = cs.recommended_is_base ? null : cs.recommended;
    const tr = r => `<tr${r.label === rec?.label ? ' class="cur"' : ''}><td>${esc(r.lever_name || '')}</td><td>${esc(r.change || r.label)}${r.reference ? ' <small>참고</small>' : ''}</td><td>${fmtN(r.visitors)}명</td><td>${fmtN(r.range_80?.[0])}~${fmtN(r.range_80?.[1])}</td><td>${chg(r.change_pct)}</td><td>${r.support_rows ? `${r.support_rows}건` : '-'}</td></tr>`;
    return ['운영 조건', '운영 조건 시뮬레이션', sec('조건별 시뮬레이션 결과', `<table class="ad4-tb"><thead><tr><th>항목</th><th>바꾼 조건</th><th>예상 관람객</th><th>결과 범위</th><th>변화</th><th>같은 조건 과거 사례</th></tr></thead><tbody>
        <tr><td>-</td><td>지금 입력한 조건</td><td>${fmtN(cs.base.visitors)}명</td><td>${fmtN(cs.base.range_80?.[0])}~${fmtN(cs.base.range_80?.[1])}</td><td>-</td><td>-</td></tr>${rows.map(tr).join('')}</tbody></table>`
        + P("'참고'는 과거에 같은 조건으로 운영한 사례가 적은 조건으로, 추천 대상에서는 뺍니다."))
      + sec('조건별 영향 크기', `<div class="hb4">${(cs.levers || []).map(l => `<div><span class="l">${esc(l.name)}</span><span class="bar4"><i style="width:${Math.min(100, l.max_abs_change_pct * 3)}%"></i></span><b>${l.max_abs_change_pct.toFixed(1)}%</b><small>${l.effect ? `가장 유리: ${esc(l.best_label)}` : '차이 거의 없음'}</small></div>`).join('')}</div>`
        + P('막대는 그 조건을 바꿨을 때 예상 관람객이 가장 크게 달라진 폭입니다. 2% 미만이면 결과가 거의 같은 것으로 봅니다.'))
      + sec('추천 기준', P("예상 관람객이 가장 많은 조건을 고르고, 같으면 결과의 폭이 좁고 바꾸는 조건이 적은 쪽을 고릅니다. 효과가 있는 조건이 둘 이상이면 각각의 가장 유리한 조건을 합친 '추천 조건 조합'도 함께 시뮬레이션합니다. 공간(홀) 변경은 홀 규모와 프로그램 성격의 차이가 섞여 있어 비교하지 않았습니다."))
      + sec('참고', P('과거 운영 사례의 경향을 바탕으로 한 비교 결과이며, 실제로 조건을 바꿨을 때의 효과를 보장하지는 않습니다. 비용·인력 등 운영 여건과 함께 판단합니다.'))];
  },
  'ad-aud': () => {
    const af = AD().audience_fit || {};
    if (af.status !== 'OK') return ['관객층', '관객층 분석 · 홍보 전략', P(withheld(af) ? LG_HOLD : esc(da(af.reason || '')))];
    const st = af.strategy?.status === 'OK' ? af.strategy : null, ref = af.reference_group || '같은 유형';
    const pair = (title, me, rf) => { const ks = Object.keys(me || {}).filter(k => nz(me[k])); if (!ks.length) return ''; const mx = Math.max(...ks.map(k => Math.max(me[k], rf?.[k] || 0)), 1);
      return sec(title, `<div class="ag5-l">${ks.map(k => `<div class="ag5 mini"><div class="ag5-a"><b>${esc(k)}</b></div><div class="ag5-g"><span class="ag5-b me"><i style="--w:${me[k] / mx * 100}%"></i><b>${me[k].toFixed(1)}%</b></span><span class="ag5-b ref"><i style="--w:${nz(rf?.[k]) ? rf[k] / mx * 100 : 0}%"></i><b>${nz(rf?.[k]) ? rf[k].toFixed(1) + '%' : '-'}</b></span></div></div>`).join('')}</div>`); };
    const segs = st ? sec('연령대별 홍보 방법과 근거', st.segments.map(s => `<div class="sg5 ${ROLE_C[s.role] || ''}"><div class="sg5-h"><span class="sg5-r">${esc(s.role)}</span><b>${esc(s.label)}</b></div><p class="sg5-w"><span>이 연령대는</span>${esc(s.why)}</p><p class="sg5-s"><span>이렇게 알리세요</span>${esc(s.strategy)}</p>${s.evidence ? `<p class="sg5-e">근거(2025 국민문화예술활동조사): 소식을 접하는 경로 ${esc(s.evidence.channels || '-')} / 관람을 망설이는 이유 ${esc(s.evidence.barriers || '-')} / 주로 보는 시간 ${esc(s.evidence.times || '-')}${s.evidence.companions ? ` / 동반 ${esc(s.evidence.companions)}` : ''}</p>` : ''}</div>`).join('')) : '';
    return ['관객층', '관객층 분석 · 홍보 전략', pair('연령대별 방문 비중 (분홍 이 시설 · 회색 ' + esc(ref) + ' 평균)', af.age_share, af.age_ref_share)
      + pair('가구 형태별 방문 비중', af.household_share, af.household_ref_share) + pair('성별 · 거주지 · 국적', af.other_share, af.other_ref_share) + segs
      + sec('어떻게 알아냈나요', P(`기획 기간과 같은 달(${monthsTxt(af.months)})에 이 시설을 찾은 사람들의 연령·성별·가구 형태를 비슷한 시설(${esc(ref)}) 평균과 비교했습니다(LG U+ 이동통신 자료). 2025년 열두 달 동안 연령대 순서가 거의 바뀌지 않아 한때의 현상이 아닌 꾸준한 특징으로 보았습니다. 시설 전체 방문객 기준이라 이 기획안의 실제 관객과는 다를 수 있습니다. 홍보 방법은 문화체육관광부 2025 국민문화예술활동조사에서 연령대별로 공연·전시 소식을 어디서 접하는지, 무엇 때문에 망설이는지, 언제 주로 보는지를 참고해 정리했습니다.`))];
  },
  'ad-sim': () => {
    const sc = AD().similar_cases || {}, f = AD().forecast || {}, cs = sc.cases || [], unit = cs[0]?.unit === '하루 평균' ? '일평균' : '회당', med = median(cs.map(c => c.per_unit).filter(nz)), kind = AD().facility?.kind;
    setTimeout(() => bindStripTips(document.querySelector('.m4') || document, cs, unit), 0);
    return ['과거 사례', '과거 유사 사례 비교', sec('이번 기획과 비교', strip(cs, f.daily_avg ?? f.visitors, unit).replace('ad4-go', 'ad4-go in'))
      + sec('사례별 성과 분석과 참고 사항', `<ul class="cs5-l">${cs.map((c, i) => caseLi(c, unit, med, kind, i)).join('')}</ul>`)
      + sec('사례를 고른 방법', P('이번 기획보다 먼저 끝난 프로그램 가운데 주제·장르가 비슷한 것을 가장 중요하게 보고, 같은 시설·공간·시기·일정이면 유사도를 더했습니다(유사도 100% = 모든 항목이 같음). 같은 작품의 재공연·재전시는 뺐습니다. 흥행·저조는 함께 뽑힌 사례들의 중간값과 비교해 정했으며, 관람객 수는 모두 공개된 실제 기록입니다.')
        + P('사례 운영 정보(출연·요금·관람 대상): 서울특별시 서울문화포털(공공누리 제1유형), 공연예술통합전산망(KOPIS).'))];
  },
  'ad-iv': () => {
    const d = ivData(); if (!d) return ['가상 관객', '가상 관객 반응', P('가상 인터뷰 결과가 없습니다.')];
    const s = d.stats, n = s.n || d.people.length;
    return ['가상 관객', '가상 관객 반응', sec('응답 요약', kpis([['긍정', `${s.group?.['긍정'] || 0}명`], ['망설임', `${s.group?.['망설임'] || 0}명`], ['부정', `${s.group?.['부정'] || 0}명`], nz(s.interest_mean) && ['관심도 평균', `${(+s.interest_mean).toFixed(1)} / 5`]]))
      + sec('방문을 망설이는 이유', miniBars(s.barrier, n, 'neg')) + sec('이런 점이 있으면 가 보겠다는 응답', miniBars(s.lever_themes, n, 'pos') + ((s.levers || []).length ? `<ul class="iv5-lv">${s.levers.map(t => `<li>${esc(t)}</li>`).join('')}</ul>` : ''))
      + sec('전시·공연 소식을 접하는 경로', miniBars(s.channel, n, 'vio'))
      + sec('전체 응답', `<div class="iv5-all">${d.people.map((p, i) => person(p, i)).join('')}</div>`)
      + sec('분석 방법', P('이 시설을 찾는 사람들의 연령·성별·거주지 구성(LG U+)에 맞춰 가상 관객을 구성하고, 같은 성·연령 서울시민의 실제 문화생활 설문 응답과 평소 방문 가능성을 반영해 기획안에 대한 반응을 들었습니다. 관객 수를 맞히는 용도가 아니라, 방문 계기와 망설이는 이유를 미리 점검하는 용도입니다.'))];
  }
};
const RAIL_AD = [
  ['s-sum', '예상', 'sum', null, '예상 관람객 · 목표 대비 시뮬레이션'],
  ['c-opt', '운영 조건', 'rec', null, '운영 일정 안 비교 · 가장 유리한 안'],
  ['c-aud', '관객층', 'who', null, '연령대별 방문 비율 · 홍보 방법'],
  ['c-sim', '과거 사례', 'win', null, '비슷한 과거 프로그램 · 흥행 요소'],
  ['c-iv', '관객 반응', 'iv', null, '가상 관객 긍정·망설임·부정 반응'],
  ['s-note', '참고', 'note', null, '참고 사항']
];

let RAIL = null;   // enterResult 에서 RAIL_V32 또는 RAIL_AD 로 정함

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
const RAIL_V32 = [
  ['s-sum', '결과', 'sum', null, '예상 관람객 · 80% 범위 · 목표 달성 수치'],
  ['c-dec', 'AI 종합 판단', 'dec', 'decision', '질문별 판단 · 근거 출처'],
  ['c-reg', '지역', 'reg', 'region', '거주 지역별 비율 · 홍보 공백 지역'],
  ['c-who', '관객', 'who', 'segments', '성별·연령대별 예상 관람객 비율 · 목표층'],
  ['c-win', '다른 시기', 'win', 'windows', '같은 기간 길이로 시작일만 바꾼 예측'],
  ['c-wd', '요일', 'wd', 'weekday', '요일별 관람객 비중 · 추가 휴관 시 손실 최소 요일'],
  ['c-dur', '기간', 'dur', 'duration', '운영 기간을 늘리거나 줄였을 때 예상 관람객'],
  ['c-rec', 'AI 추천', 'rec', () => RP() ? 'plan' : 'windows', 'AI 추천 시작일·기간과 현재안 비교'],
  ['c-week', '주차별', 'week', 'weekly', '7일 구간별 예상 관람객'],
  ['c-exp', '영향 요인', 'exp', 'explain', '요인별 기여 · 날씨 시나리오 · 운영 점검'],
  ['c-iv', '인터뷰', 'iv', 'interview', 'AI 생성 응답의 방문 의향 · 저해 요인 · 대표 응답'],
  ['s-note', '유의사항', 'note', null, '결과 해석 시 유의사항']
];
IC.week = '<path d="M4 20h16"/><path d="M5 16l4-5 4 3 6-7"/>';
IC.wd = '<circle cx="12" cy="12" r="8"/><path d="M12 4v8l6 4"/>';
IC.dur = '<path d="M4 12h16M4 12l3-3M4 12l3 3M20 12l-3-3M20 12l-3 3"/>';
IC.tgt = '<circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="4"/><circle cx="12" cy="12" r="1"/>';
IC.exp = '<path d="M5 19V9M10 19V5M15 19v-7M20 19v-11"/>';
function renderRail() {
  if (RAIL === RAIL_AD) RAIL = RAIL_AD.filter(([id]) => document.getElementById(id));   // 이번 결과에 있는 기능만 메뉴에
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
const absTop = e => { const m = getComputedStyle(e).transform, ty = m && m !== 'none' ? new DOMMatrixReadOnly(m).m42 : 0; return e.getBoundingClientRect().top + scrollY - ty; };   // 등장 애니메이션(transform)과 무관한 실제 위치
/* 스크롤 위치 따라 메뉴 표시: 화면 위쪽 35% 선을 지난 마지막 기능을 현재 위치로 (메뉴로 이동하는 동안은 고정) */
let spyLock = false, spyRaf = 0;
addEventListener('scroll', () => { if (spyRaf) return; spyRaf = requestAnimationFrame(() => { spyRaf = 0;
  if (spyLock || !RAIL || $('v-result').hidden || $('resBody').hidden) return;
  const line = innerHeight * 0.35, atEnd = innerHeight + scrollY >= document.documentElement.scrollHeight - 4;
  let cur = 0; RAIL.forEach(([id], i) => { const el = document.getElementById(id); if (el && el.getBoundingClientRect().top <= line) cur = i; });
  if (atEnd) cur = RAIL.length - 1;
  $('rnav').querySelectorAll('a').forEach((x, i) => x.setAttribute('aria-current', String(i === cur)));
}); }, { passive: true });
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
  el.classList.add('ax5-in');   // 아직 안 나타난 카드도 바로 표시
  const top = Math.max(0, absTop(el) - (key ? Math.max(24, (innerHeight - el.offsetHeight) / 2) : 24));
  /* 천천히 이동 (약 1초, 부드럽게 감속) → 카드 강조 → 잠깐 뒤 상세 창 */
  spyLock = true;
  slideTo(top, key ? 1000 : 900).then(() => {
    spyLock = false;
    if (!key) { if (el.classList.contains('c4')) { el.classList.remove('flash4'); void el.offsetWidth; el.classList.add('flash4'); } return; }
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
  return `<div class="rgm4">${ok.map(r => `<div class="${r.cls || ''}"><span class="l">${r.l}</span><span class="t"><i style="left:${X(r.lo)}%;width:${X(r.hi) - X(r.lo)}%"></i>${nz(r.mid) ? `<u style="left:${X(r.mid)}%"></u>` : ''}</span><b>${fmtN(r.lo)} ~ ${fmtN(r.hi)}명${nz(r.mid) ? `<small>예측 ${fmtN(r.mid)}명</small>` : ''}</b></div>`).join('')}</div>`; };
/* 주차별: 주차가 적으면(≤4) 묶은 막대, 많으면 선 그래프 */
function weekBars(W) {
  const mx = Math.max(...W.map(w => w.a || 0), 1);
  return `<div class="wbm4">${W.map(w => `<div><div class="cols"><span class="a" style="height:${nz(w.a) ? w.a / mx * 100 : 0}%" title="예상 ${N0(w.a)}명"><em>${K(w.a)}</em></span></div><small>${esc(w.label)}<br>${md(w.start)}~${md(w.end)}</small></div>`).join('')}</div>`;
}
const DETAIL = {
  total: () => {
    const g = G();
    const ranges = [nz(V.lo) && nz(V.hi) ? { l: '80% 범위', lo: V.lo, hi: V.hi, mid: V.A, cls: 'cur' } : null,
      V.unc ? { l: 'AI 참고 80% 범위', lo: V.unc.with_program_80[0], hi: V.unc.with_program_80[1], mid: V.A, cls: 'cur' } : null].filter(Boolean);
    /* 목표층 예상 인원(보조 정보): AI가 준 값 그대로. 관람 성향을 반영한 값(visitor_weighted)이 있으면 그것을, 없으면 기본 구성비 값 */
    const ta = V.blk('simulation.target_audience'), tw = ta?.visitor_weighted, tv = tw && nz(tw.with_program) ? tw : ta && nz(ta.with_program) ? ta : null;
    const tgt = tv ? sec('목표층 예상 인원', kpis([['목표층', esc(ta.label || '선택 목표층')], ['예상 인원', `${fmtN(tv.with_program)}명`, '참고 추정', 'hot'], nz(tv.share_pct) && ['전체 예상 관람객 중', pctTxt(tv.share_pct)]]), 'LG U+ 성·연령 구성비 적용') : '';
    return ['SUMMARY', nz(V.PP) ? '시설 예상 관람객 · 참여 예측 인원' : '예상 관람객', `
    ${kpis([['시설 예상 관람객', `${N0(V.A)}명`, '운영 기간 시설 전체', 'hot'], nz(V.PP) && ['참여 예측 인원', `${N0(V.PP)}명`, '이 기획안 참여·관람'], g && nz(g.probability_pct) && ['목표 달성 수치', `${Math.round(g.probability_pct)}%`, `목표 ${N0(g.goal)}명 · 참고 추정`]])}
    ${nz(V.PP) ? sec('두 수치의 구분', tbl(['구분', '의미', '예상 인원'], [['<b>시설 예상 관람객</b>', '운영 기간 동안 시설 전체를 찾는 관람객 (다른 전시·상설 관람 포함)', `${N0(V.A)}명`], ['<b>참여 예측 인원</b>', '그 기간에 이 기획안(전시)에 참여·관람할 것으로 예상되는 인원', `${N0(V.PP)}명`]])) : ''}
    ${sec(nz(V.PP) ? '시설 예상 관람객 80% 범위' : '80% 범위', rangeRows(ranges) || `<p class="mt4">${esc(why(V.loWhy) || '예측 범위가 제공되지 않았습니다')}</p>`, V.unc && !(nz(V.lo) && nz(V.hi)) ? '공식 범위 미검증 · AI 참고 범위만 표시' : '')}
    ${tgt}
    ${sec('집계 기준', tbl(['항목', '내용'], [['집계', `${esc(TM.metric)} · ${esc(TM.unit)}`], ['집계 날짜', `${md(V.P.aggregated_start_date)} ~ ${md(V.P.aggregated_end_date)}`], ['기간 처리', esc(why(V.P.aggregation_note_code) || '—')], ['공식 80% 범위', nz(V.lo) && nz(V.hi) ? `${fmtN(V.lo)} ~ ${fmtN(V.hi)}명` : esc(why(V.loWhy) || '제공되지 않음')]], 'kv4'))}
    ${notes([V.unc && 'AI 참고 범위는 AI가 산출한 값으로, 이 일정에 대해 검증되지 않았습니다.', tgt && '목표층 예상 인원은 LG U+ 구성비를 적용한 참고 추정치이며, 목표층 실측값이 아닙니다.', g && '목표 달성 수치는 모델 기준 추정치이며 달성을 보장하지 않습니다.'])}`, V.unc && !(nz(V.lo) && nz(V.hi)) ? UNV : ''];
  },
  weekly: () => { const W = V.weeks, few = W.length <= 4, pk = W.reduce((m, x, i) => nz(x.a) && (m < 0 || x.a > W[m].a) ? i : m, -1);
    return ['WEEKLY', '주차별 관람객', `
    ${kpis([pk >= 0 && ['최다 주차', `${N0(W[pk].a)}명`, `${esc(W[pk].label)} · ${md(W[pk].start)}~${md(W[pk].end)}`, 'hot'], ['구간 수', `${W.length}개`, esc(KIND === 'legacy' ? '운영 주차 기준' : '요청 시작일부터 7일씩')]])}
    ${sec('주차별 관람객', few ? weekBars(W) : weeklySVG(W, false))}
    ${sec('주차별 표', tbl(['주차', '날짜', '운영일', '예상 관람객'], W.map(w => [esc(w.label), `${md(w.start)} ~ ${md(w.end)}`, w.days ?? '—', `<b>${N0(w.a)}명</b>`])))}
    ${notes([esc(TM.weekNote), '주차별 예측 범위는 제공되지 않습니다.'])}`]; },
  region: () => { const lg = LG(), c = lg.catchment || {}, top = c.top_districts || [], gaps = lg.promotion_gaps?.under_reached || [], strong = lg.promotion_gaps?.strong_areas || [], sq = lg.signal_quality?.level;
    const tag = d => { const [, note] = distName(d); return isSeoulGu(d) ? '' : `<em class="tg">${note || '서울 외'}</em>`; };
    /* 비교 대상: 백엔드가 시설 분류·개수를 넘겨주지 않아, 시연 7개 시설은 LG U+ 2025 시설 분류(FACL_MCLS_NM) 기준 값을 표로 둠 */
    const facNm = R.plan?.facility?.name || '이 시설', peer = PEER_TYPE[R.plan?.scenario?.facility_id || R.plan?.facility?.facility_id];
    const peerLong = peer ? `LG U+ 분류상 같은 '${peer[0]}' 시설 ${peer[1]}곳의` : '같은 종류 시설들의', peerShort = peer ? `'${peer[0]}' 시설 ${peer[1]}곳 평균` : '같은 종류 시설 평균';
    return ['REGION', '지역별 관람객 분포', `
    ${kpis([nz(c.seoul_share_pct) && ['서울 거주', pctTxt(c.seoul_share_pct)], nz(c.outside_seoul_share_pct) && ['서울 외 거주', pctTxt(c.outside_seoul_share_pct)], top[0] && ['최다 거주 지역', esc(distName(top[0].district)[0]), pctTxt(top[0].share_pct), 'hot'], sq && ['데이터 충분성', sq === 'HIGH' ? '충분' : '부족']])}
    ${sec('거주 지역 비율', hbar(top.map((d, i) => ({ l: `<span class="rk">${i + 1}</span>${esc(distName(d.district)[0])}${tag(d.district)}`, v: d.share_pct, cls: isSeoulGu(d.district) ? '' : 'out' })), pctTxt), '상위 지역 · 지도에는 서울 자치구만 표시')}
    ${gaps.length ? sec('홍보 공백', `<p class="m4-n">${esc(gaps[0].district)} 주민은 ${peerLong} 방문객 중 평균 ${pctTxt(gaps[0].same_type_avg_pct)}를 차지하지만, ${esc(facNm)} 방문객 중에서는 ${pctTxt(gaps[0].this_pct)}입니다. 비슷한 시설에는 가는데 ${esc(facNm)}에는 덜 오는 지역이므로 홍보를 늘릴 여지가 있습니다.</p>${pairbar(gaps.map(g => ({ l: esc(g.district), a: g.this_pct, b: g.same_type_avg_pct })))}${legend([['a', esc(facNm)], ['b', peerShort]])}`, `비슷한 시설보다 ${esc(facNm)}에 덜 오는 지역`) : ''}
    ${strong.length ? sec('강한 지역', `<p class="m4-n">${esc(distName(strong[0].district)[0])} 주민은 ${peerLong} 방문객 중 평균 ${pctTxt(strong[0].same_type_avg_pct)}이지만, ${esc(facNm)} 방문객 중에서는 ${pctTxt(strong[0].this_pct)}입니다. 비슷한 시설보다 ${esc(facNm)}을 더 많이 찾는 지역입니다.</p>${pairbar(strong.map(g => ({ l: esc(g.district), a: g.this_pct, b: g.same_type_avg_pct })))}${legend([['a', esc(facNm)], ['b', peerShort]])}`, `비슷한 시설보다 ${esc(facNm)}에 더 많이 오는 지역`) : ''}
    ${notes(['LG U+ 집계 구성비 기반 참고 정보이며, 개별 이용자 정보가 아닙니다.', '지도는 통계청 행정구역 경계(서울 25개 자치구) 기준이며, 상위 5개 지역 중 서울 자치구만 표시합니다. 서울 외 지역과 시도 불명 지역은 목록에만 표시합니다.',
      nz(c.same_name_district_unknown_city_pct) && `시도가 확인되지 않은 동명 구(${pctTxt(c.same_name_district_unknown_city_pct)})는 서울 자치구로 배정하지 않았습니다.`,
      (gaps.length || strong.length) && '홍보 공백·강한 지역은 시설과의 거리를 보정하지 않은 값입니다. 먼 지역은 원래 덜 오므로, 가까운데도 낮게 나온 지역을 우선 검토하십시오. 홍보 효과 자체는 검증되지 않았습니다.'])}`]; },
  segments: () => { const seg = V.blk('segments'), all = [...(seg.all || seg.top || [])].sort((a, b) => (b.expected_visitor_share_pct ?? 0) - (a.expected_visitor_share_pct ?? 0));
    return ['AUDIENCE', '예상 관람객 구성', `
    ${kpis([all[0] && ['최다 예상 관람층', esc(all[0].segment), pctTxt(all[0].expected_visitor_share_pct), 'hot'], ['집단 수', `${all.length}개`, '성별 × 연령']])}
    ${sec('집단별 비율', `${legend([['a', '예상 관람객 비율'], ['b', 'LG U+ 체류 인구 비율']])}${pairbar(all.map(x => ({ l: esc(x.segment), a: x.expected_visitor_share_pct, b: x.lg_presence_share_pct })))}`)}
    ${notes([[seg.method, seg.validation].filter(x => typeof x === 'string').map(esc).join(' · '), '비율 정보만 제공되며 인원으로 환산하지 않습니다.', '예상 관람객 비율은 LG U+ 체류 인구 비율에 관람 성향을 반영한 참고 추정치이며, 실제 방문객 비율로 검증되지 않았습니다.', ...(all.some(x => nz(x.vs_facility_year_pp)) ? ['평소 대비 차이는 같은 시설의 1년 평균 구성과 비교한 값입니다.'] : [])])}`, UNV]; },
  windows: () => { const bw = V.blk('best_windows'), unit = OBJ_UNIT(bw), t0 = bw.top[0];
    /* 증감률 = (후보 일정의 비교 기준값 ÷ 현재안의 같은 값 − 1) × 100. AI가 계산해 준 vs_current_pct 그대로 (기간 길이는 같음) */
    const rows = [{ l: `현재안 <small>${md(bw.current?.start_date)} 시작</small>`, v: bw.current?.value, cls: 'cur', x: '기준' },
      ...bw.top.map((t, i) => ({ l: `${i + 1}위 <small>${md(t.start_date)}~${md(t.end_date)}</small>`, v: t.objective_value ?? t.with_program_visitors, x: `${nz(t.vs_current_pct) ? pct1(t.vs_current_pct) : '—'}${pastTag(t)}`, cls: isPast(t.start_date) ? 'mute' : '' }))];
    return ['ALTERNATIVES', '운영 시작 시기 비교', `
    ${kpis([['현재안', `${N0(bw.current?.value)}명`, `${md(bw.current?.start_date)} 시작`], t0 && ['최다 예상 일정', `${N0(t0.objective_value ?? t0.with_program_visitors)}명`, `${md(t0.start_date)} 시작 · 현재안 대비 ${nz(t0.vs_current_pct) ? pct1(t0.vs_current_pct) : '—'}`, 'hot'], nz(bw.n_candidates) && ['비교한 일정', `${N0(bw.n_candidates)}개`, '1년 이내 · 같은 기간 길이']])}
    ${sec(`일정별 ${unit}`, hbar(rows, v => `${fmtN(v)}명`), '오른쪽 % = 현재안 대비 증감률')}
    ${sec('일정 상세', tbl(['', '기간', '운영일', unit, '현재안 대비 증감률'], [['현재안', `${md(bw.current?.start_date)} 시작`, '—', `${N0(bw.current?.value)}명`, '기준'],
      ...bw.top.map((t, i) => [`${i + 1}위`, `${md(t.start_date)} ~ ${md(t.end_date)}`, N0(t.operating_days), `<b>${N0(t.objective_value ?? t.with_program_visitors)}명</b>`, nz(t.vs_current_pct) ? pct1(t.vs_current_pct) : '—'])]))}
    ${notes([`현재안 대비 증감률은 각 일정의 ${unit}을 현재안과 비교한 비율입니다.`, '같은 기간 길이로 시작일만 바꿔 산출한 참고 추정치이며, 입력 조건에 자동 반영되지 않습니다.',
      '후보 일정의 실제 운영 가능 여부는 별도 확인이 필요합니다.'])}`, UNV]; },
  duration: () => { const du = V.blk('duration_options'), hasG = du.options.some(o => nz(o.goal_probability_pct)), opts = [...du.options].sort((a, b) => a.change_days - b.change_days);
    const lb = o => `${o.change_days > 0 ? '+' : '−'}${Math.abs(o.change_days)}일`;
    const rows = [...opts.filter(o => o.change_days < 0).map(o => ({ o })), { cur: true }, ...opts.filter(o => o.change_days > 0).map(o => ({ o }))]
      .map(({ o, cur }) => cur ? { l: `현재 <small>${md(du.current?.end_date)} 종료</small>`, v: du.current?.visitors, cls: 'cur', x: `기준${hasG && nz(du.current?.goal_probability_pct) ? ` · 달성 가능성 ${du.current.goal_probability_pct}%` : ''}` }
        : { l: `${lb(o)} <small>${md(o.end_date)} 종료</small>`, v: o.visitors, x: `${nz(o.change_pct) ? pct1(o.change_pct) : '—'}${hasG && nz(o.goal_probability_pct) ? ` · 달성 가능성 ${o.goal_probability_pct}%` : ''}` });
    return ['DURATION', '운영 기간별 비교', `
    ${kpis([['현재 기간', `${N0(du.current?.visitors)}명`, `${N0(du.current?.operating_days)}일 운영 · ${md(du.current?.end_date)} 종료`], hasG && nz(du.current?.goal_probability_pct) && ['현재 달성 가능성', `${du.current.goal_probability_pct}%`, '참고 추정'], ['집계 기준', esc(du.what || '총 관람객'), du.what === '목표층 인원' ? 'LG U+ 구성비 적용' : '']])}
    ${sec(`기간별 ${du.what === '목표층 인원' ? '목표층 참고 인원' : '예상 관람객'}`, hbar(rows, v => `${fmtN(v)}명`), '오른쪽 % = 현재안 대비 증감률')}
    ${sec('기간별 상세', tbl(['변경', '종료일', '운영일', '예상', '현재안 대비 증감률', '운영일 비례 증감률', '늘어난 날 하루 평균', ...(hasG ? ['달성 가능성'] : [])], [
      ['현재', md(du.current?.end_date), N0(du.current?.operating_days), `${N0(du.current?.visitors)}명`, '기준', '—', nz(du.current?.daily_avg) ? `${fmtN(du.current.daily_avg)}명` : '—', ...(hasG ? [nz(du.current?.goal_probability_pct) ? du.current.goal_probability_pct + '%' : '—'] : [])],
      ...opts.map(o => [lb(o), md(o.end_date), N0(o.operating_days), `<b>${N0(o.visitors)}명</b>`, nz(o.change_pct) ? pct1(o.change_pct) : '—', nz(o.proportional_rule_pct) ? pct1(o.proportional_rule_pct) : '—', nz(o.added_days_per_day) ? `${fmtN(o.added_days_per_day)}명` : '—', ...(hasG ? [nz(o.goal_probability_pct) ? o.goal_probability_pct + '%' : '—'] : [])])]))}
    ${opts.some(o => o.reading) || du.goal_advice ? sec('분석 요약', `<ul class="rd4">${opts.filter(o => o.reading).map(o => `<li><b>${lb(o)}</b>${esc(o.reading)}</li>`).join('')}${du.goal_advice ? `<li><b>목표 관련</b>${esc(du.goal_advice)}</li>` : ''}</ul>`) : ''}
    ${notes([du.what === '목표층 인원' && 'LG U+ 구성비를 적용한 목표층 참고 추정치입니다.', '현재안 대비 증감률은 기간을 바꾼 예상치를 현재안과 비교한 비율이고, 운영일 비례 증감률은 운영일 수만큼 늘거나 줄었다고 가정한 비율입니다.',
      opts.some(o => o.reading) && '분석 요약은 AI가 작성한 참고 문장이며 별도로 검증되지 않았습니다.'])}`, UNV]; },
  weekday: () => { const wd = V.blk('weekday_contribution'), rows = wd.rows, wk = rows.filter(r => r.weekday === '토' || r.weekday === '일'), wsum = wk.length ? Math.round(wk.reduce((s, r) => s + (r.share_pct || 0), 0) * 10) / 10 : null;
    return ['WEEKDAY', '요일별 관람객', `
    ${kpis([nz(wsum) && ['주말 비중', `${wsum}%`, '토·일 합계', 'hot'], nz(wd.weekend_vs_weekday_per_day) && ['주말 1일 관람객', `평일의 ${wd.weekend_vs_weekday_per_day}배`], wd.least_loss_weekday && ['추가 휴관 시 손실 최소', `${esc(wd.least_loss_weekday)}요일`, nz(wd.least_loss_per_closure_day) ? `1일 약 ${fmtN(wd.least_loss_per_closure_day)}명 감소` : '']])}
    <div class="wdm4">${sec('요일별 비중', weekdayCard('donut'))}${sec('요일별 1일 평균', hbar(rows.map(r => ({ l: `${esc(r.weekday)}요일${r.weekday === wd.least_loss_weekday ? ' <span class="tag4 vio">손실 최소</span>' : ''}`, v: r.per_day, cls: r.weekday === '토' || r.weekday === '일' ? 'hot' : '' })), v => `${fmtN(v)}명`))}</div>
    ${sec('요일별 표', tbl(['요일', '운영일', '관람객', '비중', '1일 평균'], rows.map(r => [`${esc(r.weekday)}요일`, N0(r.days), `${N0(r.visitors)}명`, nz(r.share_pct) ? `${r.share_pct}%` : '—', `${N0(r.per_day)}명`])))}
    ${notes(['주말 비중은 토·일 비중의 합입니다.', '요일별 값은 기간 내 운영일만 합산한 참고 추정치입니다.'])}`, UNV]; },
  explain: () => { const ex = V.blk('explain'), se = V.blk('sensitivity'), items = [...ex.drivers].filter(d => nz(d.visitors)).sort((a, b) => b.visitors - a.visitors);
    return ['EXPLAIN', '주요 영향 요인', `
    ${kpis([nz(ex.with_program) && ['예상 관람객', `${fmtN(ex.with_program)}명`, '', 'hot'], se?.robustness && ['결과 안정성', esc(se.robustness), nz(se.max_min_spread_pct) ? `시나리오 간 최대 차이 ${se.max_min_spread_pct}%` : '']])}
    ${sec('요인별 기여', divRows(items.map(d => ({ l: esc(d.driver), v: d.visitors })), v => `${sgn(v)}${fmtN(Math.abs(v))}명`), '해당 요인을 뺐을 때 예상 관람객과의 차이')}
    ${se?.scenarios?.length ? sec('날씨·효과 변화 시나리오', divRows(se.scenarios.map(x => ({ l: esc(x.scenario), v: x.vs_base_pct })), v => pct1(v)) + tbl(['시나리오', '예상 관람객', '평년 기준 대비'], se.scenarios.map(x => [esc(x.scenario), `<b>${N0(x.with_program)}명</b>`, nz(x.vs_base_pct) ? pct1(x.vs_base_pct) : '—'])), '평년 날씨 기준 대비 변화') : ''}
    ${checksHTML()}
    ${notes(['요인 간 중복이 있어 기여 인원의 합은 총량과 일치하지 않으며, 인과 관계를 의미하지 않습니다.', se?.scenarios?.length && '시나리오 값은 참고 추정치이며 예측 범위로 사용하지 않습니다.'])}`, UNV]; },
  checks: () => ['CHECKS', '운영 점검', `${checksHTML()}${notes(['행사명 등 원문 설명은 검토 전으로 점검 항목만 표시합니다.'])}`],
  interview: () => { const iv = V.blk('interview'), S = iv.summary || {};
    const bar = (o, top) => { const ps = ivPairs(o).filter(([, v]) => nz(v)).sort((a, b) => b[1] - a[1]); if (!ps.length) return ''; const mx = Math.max(...ps.map(p => p[1]), 1); return `<div class="hb4">${ps.map(([l, v], i) => `<div><span class="l">${esc(l)}</span><span class="bar4"><i style="width:${v / mx * 100}%"></i></span><b>${pctTxt(v)}</b></div>`).join('')}</div>`; };
    /* 걸림돌·경로·의향: 값이 있는 것만 카드로, 개수에 맞춰 열 수가 바뀌어 빈 칸이 생기지 않음 */
    const boxes = [['방문 의향', bar(S.intent_pct)], ['방문 저해 요인', bar(S.barrier_pct, S.barrier_top)], ['정보 유입 경로', bar(S.channel_pct, S.channel_top)]].filter(([, h]) => h);
    const ans = iv.answers || [], legacy = ans.some(a => a.age || a.sex || a.district || nz(a.visit_probability));
    const table = !ans.length ? '' : legacy
      ? tbl(['연령', '성별', '지역', '방문 의향', '의견'], ans.map(a => [esc(a.age), esc(a.sex), esc(a.district), nz(a.visit_probability) ? a.visit_probability.toFixed(2) : '—', esc(a.comment || '')]))
      : `<div class="t4wrap"><table class="t4 iva4"><colgroup><col class="n"><col class="i"><col class="w"><col class="b"><col class="ch"><col class="c"></colgroup><thead><tr><th>#</th><th>관심도</th><th>방문 의향</th><th>방문 저해 요인</th><th>정보 유입 경로</th><th>의견</th></tr></thead><tbody>${ans.map((a, i) => `<tr><td>${i + 1}</td><td>${nz(a.interest) ? `${esc(a.interest)}<small>/5</small>` : '—'}</td><td>${a.intent ? `<span class="tag4 ${IV_INTENT[a.intent] || 'gr'}">${esc(a.intent)}</span>` : '—'}</td><td>${a.barrier ? esc(a.barrier) : '—'}</td><td>${a.channel ? esc(a.channel) : '—'}</td><td class="cm">${esc(a.comment || '')}${a.would_change_mind ? `<small>의향 변화 조건: ${esc(a.would_change_mind)}</small>` : ''}</td></tr>`).join('')}</tbody></table></div>`;
    const ip = ivPairs(S.intent_pct).find(([l]) => l === '가겠다');
    return ['INTERVIEW', '가상인터뷰', `<p class="ivd4">${IV_DISC}</p>
      ${kpis([['응답', `${N0(ans.length || iv.n_personas)}명`, 'AI 생성 가상 인물'], nz(S.interest_mean) && ['평균 관심도', `${(+S.interest_mean).toFixed(1)} / 5`, '', 'hot'], ip && nz(ip[1]) && ["방문 의향 '가겠다'", pctTxt(ip[1])], nz(S.visit_probability_mean) && ['평균 방문 의향', S.visit_probability_mean <= 1 ? (+S.visit_probability_mean).toFixed(2) : `${Math.round(S.visit_probability_mean)}%`]])}
      ${boxes.length ? `<div class="ivm4 n${boxes.length}">${boxes.map(([t, h]) => `<section><h4>${t}</h4>${h}</section>`).join('')}</div>` : ''}
      ${table ? sec(`개별 응답 (${N0(ans.length)}건)`, table) : ''}
      ${(iv.caveats || []).length ? sec('해석 주의', `<ul class="rd4">${iv.caveats.map(c => `<li>${esc(c)}</li>`).join('')}</ul>`) : ''}
      ${notes([iv.data_basis === 'SYNTHETIC_PERSONAS_MINIMAL_PROGRAM' && '일반 합성 인물과 최소한의 기획안 조건으로 생성했습니다. LG 구성비·실제 설문 응답·시설별 근거는 사용하지 않았습니다.', '관람객 수 예측에는 반영되지 않습니다.'])}`, '<span class="tag4 vio">AI 생성</span>']; },
  decision: () => { const dc0 = V.blk('decision_card'), dc = { ...dc0, rows: (dc0.rows || []).map(dcRow) }, src = [['simulator', '시뮬레이터'], ['lg', 'LG U+'], ['interview', '가상인터뷰']];
    const nb = b => dc.rows.filter(r => r.basis === b).length;
    return ['DECISION', 'AI 종합 판단', `${kpis([['질문', `${dc.rows.length}건`], nb('SIMULATOR') && ['시뮬레이터 예측 근거', `${nb('SIMULATOR')}건`], nb('LG_REFERENCE') && ['LG U+ 데이터 근거', `${nb('LG_REFERENCE')}건`]])}<div class="dcd4">${dc.rows.map((r, i) => `<section><div class="q"><span>Q${i + 1}. ${esc(r.question)}</span>${dcBasis(r)}</div><b>${esc(r.answer)}</b>
      <dl>${src.filter(([k]) => r[k] && r[k] !== '-').map(([k, l]) => `<div><dt>${l}</dt><dd>${esc(r[k])}</dd></div>`).join('')}</dl>
      ${(r.consistency || []).length ? `<p class="m4-n">${r.consistency.map(esc).join(' · ')}</p>` : ''}</section>`).join('')}</div>${notes([DC_NOTICE])}`, '<span class="tag4 vio">참고 추정</span>']; },
  plan: () => { const rp = RP(), cu = rp.result?.current || {}, re = rp.result?.recommended || {}; return ['RECOMMENDED', 'AI 추천 기획안', `
    ${kpis([['현재안', `${N0(cu.visitors)}명`, nz(cu.goal_probability_pct) ? `달성 가능성 ${cu.goal_probability_pct}%` : `${md(R.plan?.scenario?.start_date)} ~ ${md(R.plan?.scenario?.end_date)}`],
      rp.recommended_plan && ['추천안', `${N0(re.visitors ?? re.with_program_visitors)}명`, `${nz(re.goal_probability_pct) ? `달성 가능성 ${re.goal_probability_pct}% · ` : ''}${md(rp.recommended_plan.start_date)} ~ ${md(rp.recommended_plan.end_date)}${isPast(rp.recommended_plan.start_date) ? ' · 지난 날짜' : ''}`, 'hot'], rp.verdict && ['AI 판단', esc(rp.verdict)]])}
    ${nz(cu.visitors) && nz(re.visitors ?? re.with_program_visitors) ? sec('예상 관람객 비교', hbar([{ l: '현재안', v: cu.visitors, cls: 'cur' }, { l: '추천안', v: re.visitors ?? re.with_program_visitors }], v => `${fmtN(v)}명`)) : ''}
    ${rp.recommended_plan ? `<h4 class="mh4">현재안 · 추천안</h4>` + tbl(['', '기간', '운영일', '휴관', '예상 관람객', '달성 가능성'], [
      ['현재안', `${md(R.plan?.scenario?.start_date)} ~ ${md(R.plan?.scenario?.end_date)}`, curOps() ?? '—', fmtClosed(R.plan?.scenario?.operating_schedule?.days_of_week, R.plan?.scenario?.operating_schedule?.closed_dates), `${N0(rp.result?.current?.visitors)}명`, nz(rp.result?.current?.goal_probability_pct) ? rp.result.current.goal_probability_pct + '%' : '—'],
      ['<b>추천안</b>', `${md(rp.recommended_plan.start_date)} ~ ${md(rp.recommended_plan.end_date)}`, N0(rp.recommended_plan.operating_days), fmtClosed(rp.recommended_plan.days_of_week, rp.recommended_plan.closed_dates), `<b>${N0(rp.result?.recommended?.visitors)}명</b>`, nz(rp.result?.recommended?.goal_probability_pct) ? rp.result.recommended.goal_probability_pct + '%' : '—']]) : ''}
    ${(rp.changes || []).length ? `<h4 class="mh4">바꾸는 항목</h4>${tbl(['항목', '현재', '추천', '근거', '출처'], rp.changes.map(c => [`<b>${esc(c.item)}</b>`, esc(c.current), esc(c.recommended), esc(c.why), esc(c.source || '')]))}` : ''}
    ${(rp.optional || []).length ? `<h4 class="mh4">선택 조정</h4><ul class="rd4">${rp.optional.map(o => `<li>${esc(typeof o === 'string' ? o : `${o.item || ''} ${o.recommended || ''} ${o.why || ''}`)}</li>`).join('')}</ul>` : ''}
    ${(rp.actions || []).length ? `<h4 class="mh4">함께 할 일</h4>${tbl(['영역', '실행', '출처'], rp.actions.map(a => [esc(a.area), esc(a.action), esc(a.source || '')]))}` : ''}
    ${notes(['AI 내부 비교 기준으로 산출한 참고안이며, 개선 효과는 검증되지 않았습니다.', '입력 조건에 자동 반영되지 않으며, 추천 기간의 실제 운영 가능 여부는 별도 확인이 필요합니다.', ...(rp.notes || []).map(esc)])}`, UNV]; }
};
function checksHTML() {
  const ck = V.blk('checks'); if (!ck?.items?.length) return '';
  const ord = { WARN: 0, INFO: 1, OK: 2 };
  return sec('운영 점검', `<ul class="chk4">${[...ck.items].sort((a, b) => (ord[a.level] ?? 3) - (ord[b.level] ?? 3)).map(it => { const [t, c] = LEVEL[it.level] || [it.level, 'gr']; return `<li title="${esc(it.code)}"><span class="tag4 ${c}">${esc(t === 'WARN' ? '주의' : t)}</span><b>${esc(checkTxt(it.code))}</b></li>`; }).join('')}</ul>`);
}
let lastF = null;
/* 상세 창에 필요한 블록 (없으면 '현재 미지원' 창) */
const NEED = { region: ['simulation.lgu_insights', '지역별 관람객 분포'], segments: ['segments', '예상 관람객 구성'], windows: ['best_windows', '운영 시작 시기 비교'], duration: ['duration_options', '운영 기간별 비교'],
  weekday: ['weekday_contribution', '요일별 관람객'], explain: ['explain', '주요 영향 요인'], interview: ['interview', '가상인터뷰'], decision: ['decision_card', DC_TITLE], plan: ['recommended_plan', 'AI 추천 기획안'], checks: ['checks', '운영 점검'] };
const hasData = id => ({ region: () => LG(), segments: () => V.blk('segments')?.all?.length || V.blk('segments')?.top?.length, windows: () => V.blk('best_windows')?.top?.length, duration: () => V.blk('duration_options')?.options?.length,
  weekday: () => V.blk('weekday_contribution')?.rows?.length, explain: () => V.blk('explain')?.drivers?.length, interview: () => V.blk('interview')?.status !== undefined ? V.blk('interview').status === 'COMPLETED' && V.blk('interview').meaningful !== false : !!V.blk('interview'), decision: () => V.blk('decision_card')?.rows?.length, plan: () => RP(), checks: () => V.blk('checks')?.items?.length }[id] || (() => true))();
const AI_MODAL = ['windows', 'duration', 'weekday', 'explain', 'segments'];
function openModal(id) {
  const f = DETAIL[id] || AD_DETAIL[id]; if (!f) return;   // AD_DETAIL: 채택안 카드 상세
  let k, t, body, badge = '';
  if (!hasData(id)) { const [key, title] = NEED[id] || [id, '자세히']; [k, t, body] = ['현재 미지원', title, naBody(key) + '<p class="m4-n">데이터 제공 시 상세 내용이 표시됩니다.</p>']; }
  else { try { [k, t, body, badge = ''] = f(); } catch (e) { console.error(e); [k, t, body] = ['', '자세히', empty('상세 내용을 표시하지 못했습니다', '')]; } }
  /* AI 참고 분석(ai_insights) 상세 창에는 공통 '독립 검증 안 됨' 안내를 맨 위에 */
  /* AI 참고 분석: 머리의 배지 + 유의사항 첫 줄로 (본문 위 큰 안내 상자 대신) */
  if (hasData(id) && AI_MODAL.includes(id) && R.insights && !R.insights.verified) {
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
