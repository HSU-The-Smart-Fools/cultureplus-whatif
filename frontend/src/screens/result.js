/* =========================================================
   result.js — 3. 검증 결과 (최종 시안 v8 · 11/17)

   레이아웃: 왼쪽 메뉴 · 상단 진행 단계 → 머리말 · 입력 해석 → 중요 요약(예상 관람객 + 80% 범위 + 목표 확률)
            → 요약 줄(AI 추천 · 주차별 · 어디서 오나요) → 더 살펴보기(누가 오나요 · 다른 시기 · 요일별 · 기간 · 인터뷰 · 영향 요인 · 판단표)
            → 해석 주의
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
const more = (id, label = '자세히') => `<button type="button" class="more4" data-m="${id}">${label}${ARW}</button>`;

/* 이유 코드 → 쉬운 말 */
const WHY = {
  ...IN_REASON,
  BASELINE_UNAVAILABLE: '프로그램 미포함 예측이 없어 비교하지 않습니다',
  ZERO_BASELINE: '미포함 예측이 0이라 비율을 계산하지 않습니다',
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
  OPERATING_DAYS: '운영일 수를 확인했어요',
  SCHEDULE_OVERLAP: '같은 기간에 기존 전시·행사와 겹쳐요',
  CROWDING: '예상 혼잡도가 과거 범위 안인지 확인했어요',
  HOLIDAYS: '기간 안에 공휴일이 있어요 (공휴일 관람객은 적게 예측되는 경향)',
  DISTRICT_EVENTS: '같은 지역의 다른 문화행사를 확인했어요'
};
const checkTxt = c => CHECK_KO[c] || '새 점검 항목이 있어요 (자세히에서 코드 확인)';
const codeLike = t => /^[A-Z0-9_]{6,}$/.test(String(t || ''));
const LEVEL = { OK: ['확인', 'ok'], INFO: ['참고', 'gr'], WARN: ['WARN', 'yl'] };
const RELI = { '순위 신뢰 가능': 'ok', '우세 가능성': 'yl', '차이 불확실': 'gr', '판단 보류': 'gr' };
const reli = r => r ? `<span class="tag4 ${RELI[r] || 'gr'}" title="AI가 보고한 참고 문구 · 독립 검증 아님">${esc(r)}</span>` : '';
/* 추천 후보 날짜: 오늘보다 앞이면 '지난 날짜' (신청할 수 없는 참고 계산). AI 날짜는 바꾸지 않음 */
const todayKey = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`; };
const isPast = s => typeof s === 'string' && s.slice(0, 10) < todayKey();
const pastTag = t => isPast(t?.start_date) ? '<span class="tag4 gr">지난 날짜 · 신청 불가</span>' : '';
const UNV = '<span class="tag4 vio">AI 참고 · 미검증</span>';
const AIREF = '<span class="tag4 vio" title="AI가 보고한 참고값 · 독립 검증 전">AI 참고</span>';   // 요약 카드용 짧은 상태 배지
const FEAT_L = { fee: '요금', target_audience: '타깃', indoor_outdoor: '실내·야외', fee_krw: '요금 금액', SEARCH_TREND: '검색 트렌드', FEE: '요금' };
const METRIC_L = { audience: '과거 방문객 구성', dwell: '과거 체류 구성', weekly_interval: '주차별 예측 범위', period_interval: '기간 합계 예측 범위', validation_metrics: '모델 검증 지표', baseline: '프로그램 미포함 예측' };
const SUFF = { HIGH: '높음', MEDIUM: '보통', LOW: '낮음', UNKNOWN: '평가 전' };
const COND_L = { EVENT_TYPE: '프로그램 유형', SEASON: '계절', WEEKEND_EVENING: '주말 저녁', FACILITY: '시설', FEE_TYPE: '요금', FACILITY_TYPE: '시설 유형', DURATION: '행사 기간', OPERATING_DAYS: '운영 요일' };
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
  safe(renderRow, 'sumRow', '요약 카드');
  safe(renderMore, 'moreGrid', '더 살펴보기');
  safe(renderNote, 'limits', '해석 주의');
  safe(renderRail, null, '섹션 이동');
}
export function leaveResult() { loadId++; closeModal(); tipEl && tipEl.classList.remove('on'); }
function syncMode() {   /* 상단 연결 상태 표시를 결과 화면 머리에도 */
  const src = $('modeTxt'), pill = $('r4Mode');
  if (src && pill) { pill.querySelector('span').textContent = src.textContent; pill.classList.toggle('real', $('modePill')?.classList.contains('real')); }
}
addEventListener('whatif:datamode', () => setTimeout(syncMode));
$('resRetry').onclick = () => enterResult();
$('resNew').onclick = () => app.newInput();
$('resEdit').onclick = $('resEdit2').onclick = () => app.editInput();   // 입력했던 내용 그대로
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
    unc, weeks, P,
    blk: (...ks) => { for (const k of ks) if (has(k)) return b[k]; return null; }, avail
  };
}
const G = () => V.blk('goal_probability');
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
  $('rName').textContent = sc.program_name || '이름 없는 프로그램';
  $('rMeta').textContent = [f.name, sc.start_date && `${fmtD(parseD(sc.start_date))} ~ ${md(sc.end_date)}`, nz(ops) && `운영 ${ops}일`, off && `${off} 휴관`, g && nz(g.goal) && `${g.what && /^목표/.test(g.what) ? g.what : `목표 ${g.what || ''}`.trim()} ${fmtN(g.goal)}명`].filter(Boolean).join(' · ');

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
   중요 요약: 예상 관람객 + 80% 범위 · 목표 달성 확률
   ========================================================= */
function rangeSVG(lo, hi, mid, { dashed, w = 560 } = {}) {
  const pad = 8, min = Math.min(lo, mid) * 0.82, max = Math.max(hi, mid) * 1.08, X = v => pad + (v - min) / (max - min || 1) * (w - pad * 2);
  return `<svg viewBox="0 0 ${w} 104" width="100%" class="rng4" role="img" aria-label="${dashed ? 'AI 참고' : '공식'} 80% 범위 ${fmtN(lo)}~${fmtN(hi)}명, 예측 ${fmtN(mid)}명">
    <defs><linearGradient id="rg4"><stop offset="0" stop-color="#F4A3CB"/><stop offset="1" stop-color="#E6A3E0"/></linearGradient></defs>
    <rect x="${pad}" y="44" width="${w - pad * 2}" height="30" rx="15" fill="rgba(255,255,255,.75)"/>
    <rect x="${X(lo)}" y="44" width="${Math.max(6, X(hi) - X(lo))}" height="30" rx="15" fill="url(#rg4)" opacity="${dashed ? .7 : 1}"/>
    <circle cx="${X(mid)}" cy="59" r="12" fill="#E6007E" stroke="#fff" stroke-width="4"/>
    <text x="${X(lo)}" y="30" font-size="15" font-weight="700" fill="#E6007E" text-anchor="${X(lo) < 60 ? 'start' : 'middle'}">${fmtN(lo)}</text>
    <text x="${X(hi)}" y="30" font-size="15" font-weight="700" fill="#E6007E" text-anchor="${X(hi) > w - 60 ? 'end' : 'middle'}">${fmtN(hi)}</text>
    <text x="${X(mid)}" y="100" font-size="15" font-weight="800" fill="#0F172A" text-anchor="middle">${fmtN(mid)}명</text></svg>`;
}
function ring(p, size = 132, label = '목표 달성 확률') {
  const r = 52, c = 2 * Math.PI * r;
  return `<svg viewBox="0 0 132 132" width="${size}" height="${size}" role="img" aria-label="${label} ${p}%"><defs><linearGradient id="rgG" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#9B3BFF"/><stop offset="1" stop-color="#E6007E"/></linearGradient></defs>
    <circle cx="66" cy="66" r="${r}" fill="#fff" stroke="#F3EEF7" stroke-width="14"/>
    <circle cx="66" cy="66" r="${r}" fill="none" stroke="url(#rgG)" stroke-width="14" stroke-linecap="round" stroke-dasharray="${(c * p / 100).toFixed(1)} ${c.toFixed(1)}" transform="rotate(-90 66 66)"/>
    <text x="66" y="77" text-anchor="middle" font-size="30" font-weight="800" fill="#0F172A">${p}%</text></svg>`;
}
function renderHero() {
  const { A, B, d, pc, lo, hi, unc } = V, sc = R.plan?.scenario || {}, st = sc.start_date ? parseD(sc.start_date) : null;
  const chips = [TM.metric, st && !isNaN(st) && SEASON(st.getMonth()), `${KIND === 'legacy' ? '운영 주차' : '7일 구간'} ${V.weeks.length}개`];
  if (R.data_mode === 'MOCK') chips.push('연동 시험'); else if (KIND === 'local') chips.push('데모용 · 검증 전'); else if (NOTE?.unverified) chips.push('검증 전 결과');
  const head = nz(A) ? `이 기획안의 예상 관람객은<br><em>약 <span id="heroN">${fmtN(A)}</span>명</em>입니다.` : '예상 관람객을<br>받지 못했습니다.';
  const line = nz(lo) && nz(hi) ? `80% 범위 <b>${fmtN(lo)} ~ ${fmtN(hi)}명</b>`
    : unc ? `AI 참고 80% 범위 <b>${fmtN(unc.with_program_80[0])} ~ ${fmtN(unc.with_program_80[1])}명</b> <span class="tag4 vio">일정별 미검증</span>`
    : `80% 범위 <b class="na">미검증</b> <small>${esc(why(V.loWhy))}</small>`;
  let rng;
  if (nz(lo) && nz(hi) && nz(A)) rng = `<div class="hr4-k">예상 관람객 80% 범위</div>${rangeSVG(lo, hi, A)}`;
  else if (unc && nz(A)) rng = `<div class="hr4-k">AI 참고 80% 범위 <span class="tag4 vio">AI 참고 · 일정별 미검증</span></div>${rangeSVG(unc.with_program_80[0], unc.with_program_80[1], A, { dashed: true })}`;
  else rng = `<div class="hr4-k">예상 관람객 80% 범위</div><div class="norng4"><b>범위 미검증</b><span>${esc(why(V.loWhy) || '예측 범위가 제공되지 않았습니다')}</span></div>`;
  /* 아래 칸: 목표 달성 확률 (목표 인원을 넣었을 때) · 없으면 포함·미포함 비교 (방향 참고) */
  const g = G();
  let low;
  if (g && nz(g.probability_pct)) low = `<div class="hgoal4"><div><b>목표 달성 확률</b><span class="hgoal4-t">${UNV}</span><span>${g.what && /^목표/.test(g.what) ? esc(g.what) : `목표 ${esc(g.what || '')}`.trim()} ${N0(g.goal)}명 · 예측 ${N0(g.predicted)}명</span></div>${ring(Math.max(0, Math.min(100, Math.round(g.probability_pct))))}</div>`;
  else if (nz(B) && nz(A)) {
    const mx = Math.max(A, B) || 1;
    low = `<div class="hr4-k">프로그램 포함 · 미포함 ${nz(pc) ? `<span class="tag4 gr">${pct1(pc)} · 방향 참고</span>` : ''}</div>
      <div class="ba4"><div><span>미포함</span><i style="width:${B / mx * 100}%"></i><b>${fmtN(B)}명</b></div><div class="a"><span>포함</span><i style="width:${A / mx * 100}%"></i><b>${fmtN(A)}명</b></div></div>
      <p class="hr4-n">${nz(d) ? `차이 ${ppl(d)} · ` : ''}실제 증가 인원이 아닌 예측 차이예요</p>`;
  } else low = `<p class="hr4-n">${esc(why(V.pcWhy) || '프로그램 미포함 예측이 없어 비교하지 않습니다')}</p>`;
  $('s-sum').innerHTML = `<div class="h4-l"><div class="hchips4">${chips.filter(Boolean).map(c => `<span class="hchip4">${esc(c)}</span>`).join('')}</div>
      <h1 id="heroH">${head}</h1><p class="h4-line">${line}</p>${more('total')}</div>
    <div class="h4-r">${rng}<hr>${low}</div>`;
  if (nz(A) && !reduce) { const el = $('heroN'), t0 = performance.now(); const stp = t => { const k = Math.min(1, (t - t0) / 1400); el.textContent = fmtN(A * (1 - Math.pow(1 - k, 3))); if (k < 1) requestAnimationFrame(stp); }; requestAnimationFrame(stp); }
}

/* =========================================================
   요약 줄: AI 추천 · 주차별 관람객 · 어디서 오나요
   ========================================================= */
function renderRow() {
  $('sumRow').innerHTML = recCard() + card('c-week', '주차별 관람객', weeklySVG(V.weeks, true), { right: more('weekly') }) + regionCard();
}
function recCard() {
  const rp = RP(), bw = V.blk('best_windows'), top = bw?.top?.[0];
  if (rp?.recommended_plan) {
    const rec = rp.result?.recommended || {}, gp = rec.goal_probability_pct;
    return `<article class="c4 grad" id="c-rec"><div class="c4-h"><span>AI 추천</span>${more('plan', '비교')}</div>
      <p class="rec-t">${isPast(rp.recommended_plan.start_date) ? `${mdKo(rp.recommended_plan.start_date)} 시작안은<br>이미 지난 날짜예요` : `${mdKo(rp.recommended_plan.start_date)} 시작 비교안<br>${esc(rp.verdict||'AI 참고 비교')}`}</p>
      <div class="rec-box"><small>예상 관람객${nz(gp) ? ' · 목표 확률' : ''}</small><b>${N0(rec.visitors ?? rec.with_program_visitors)}${nz(gp) ? ` · ${gp}%` : '명'}</b></div>
      <p class="rec-f">${isPast(rp.recommended_plan.start_date) ? '지난 날짜 · 신청 불가 · ' : ''}AI 참고 계산 · 미검증 · 자동 적용 안 함</p></article>`;
  }
  if (top) return `<article class="c4 grad" id="c-rec"><div class="c4-h"><span>AI 추천</span>${more('windows', '비교')}</div>
      <p class="rec-t">${nz(top.vs_current_pct) && top.vs_current_pct <= 0 ? '지금 일정이<br>가장 유리해요' : isPast(top.start_date) ? `${mdKo(top.start_date)} 시작이 더 많지만<br>이미 지난 날짜예요` : `${mdKo(top.start_date)}에 시작하면<br>더 많이 옵니다`}</p>
      <div class="rec-box"><small>${bw?.objective==='target'?'목표층 참고 인원':bw?.objective==='delta'?'프로그램 예측 차이':'예상 관람객'} · 현재안 대비</small><b>${N0(top.objective_value ?? top.with_program_visitors)} · ${nz(top.vs_current_pct) ? pct1(top.vs_current_pct) : '—'}</b></div>
      <p class="rec-f">${isPast(top.start_date) ? '지난 날짜 · 신청 불가 · ' : ''}${top.reliability ? `AI 보고 신뢰도 '${esc(top.reliability)}' · ` : ''}AI 참고 계산 · 미검증 · 자동 적용 안 함</p></article>`;
  return `<article class="c4 grad dim" id="c-rec"><div class="c4-h"><span>AI 추천</span></div><p class="rec-t">추천 일정 정보가<br>없어요</p><p class="rec-f">${esc(AVAIL_KO[V.avail.recommended_plan] || AVAIL_KO.NOT_IN_THIS_RESULT)}</p></article>`;
}
function weeklySVG(W, compact) {
  const pts = W.filter(w => nz(w.a));
  if (!pts.length) return empty('주차별 예측이 없습니다', '');
  const w = compact ? 400 : 560, h = compact ? 230 : 260, L = 16, Rr = 16, T = 58, Bm = 30, n = W.length;
  const max = Math.max(...W.map(x => Math.max(x.a ?? 0, compact ? 0 : x.b ?? 0))) * 1.12 || 1, min = compact ? Math.min(...pts.map(x => x.a)) * 0.6 : 0;
  const X = i => n === 1 ? w / 2 : L + i * (w - L - Rr) / (n - 1), Y = v => T + (h - T - Bm) * (1 - (v - min) / (max - min || 1));
  const line = key => W.map((x, i) => nz(x[key]) ? `${X(i).toFixed(1)},${Y(x[key]).toFixed(1)}` : null).filter(Boolean);
  const la = line('a'), lb = line('b');
  let g = '';
  [0.33, 0.66, 1].forEach(t => g += `<line x1="${L}" x2="${w - Rr}" y1="${T + (h - T - Bm) * (1 - t)}" y2="${T + (h - T - Bm) * (1 - t)}" stroke="#F3F2F6"/>`);
  /* 상세 창(선 그래프)은 그라데이션 없이 단색 · 연한 면 (UI-011) */
  if (n > 1 && la.length > 1) g += `<polygon points="${X(0)},${h - Bm} ${la.join(' ')} ${X(n - 1)},${h - Bm}" fill="${compact ? 'url(#ar4c)' : 'rgba(230,0,126,.06)'}"/>`;
  if (!compact && lb.length > 1) g += `<polyline points="${lb.join(' ')}" fill="none" stroke="#B9B6C6" stroke-width="2" stroke-dasharray="5 5"/>`;
  if (la.length > 1) g += `<polyline points="${la.join(' ')}" fill="none" stroke="${compact ? 'url(#ln4)' : '#E6007E'}" stroke-width="${compact ? 3 : 2.5}" stroke-linejoin="round"/>`;
  const pk = W.reduce((m, x, i) => nz(x.a) && (m < 0 || x.a > W[m].a) ? i : m, -1);
  W.forEach((x, i) => { if (nz(x.a) && (i === pk || !compact || n === 1)) g += `<circle cx="${X(i)}" cy="${Y(x.a)}" r="${i === pk ? 6 : 4}" fill="#fff" stroke="#E6007E" stroke-width="2.5"><title>${x.label} ${fmtN(x.a)}명</title></circle>`; });
  if (pk >= 0) { const x = Math.min(Math.max(X(pk), 64), w - 64), y = Math.max(4, Y(W[pk].a) - 48); g += `<rect x="${x - 60}" y="${y}" width="120" height="36" rx="6" fill="#fff" stroke="#ECEBF1"/><text x="${x}" y="${y + 16}" font-size="12.5" font-weight="800" fill="#0F172A" text-anchor="middle">${fmtN(W[pk].a)}명</text><text x="${x}" y="${y + 29}" font-size="10.5" fill="#64748B" text-anchor="middle">${esc(W[pk].label)} · 가장 붐빔</text>`; }
  const step = Math.ceil(n / 8);
  W.forEach((x, i) => { if ((i % step === 0 && (i === n - 1 || n - 1 - i >= step)) || i === n - 1) g += `<text x="${X(i)}" y="${h - 8}" font-size="11.5" fill="#94A3B8" text-anchor="${i === 0 && n > 1 ? 'start' : i === n - 1 && n > 1 ? 'end' : 'middle'}">${i + 1}주</text>`; });
  return `<svg viewBox="0 0 ${w} ${h}" width="100%" role="img" aria-label="주차별 예측: ${W.map(x => `${x.label} ${nz(x.a) ? fmtN(x.a) : '없음'}명`).join(', ')}">
    <defs><linearGradient id="ar4${compact ? 'c' : ''}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#E6007E" stop-opacity=".16"/><stop offset="1" stop-color="#9B3BFF" stop-opacity="0"/></linearGradient><linearGradient id="ln4"><stop offset="0" stop-color="#E6007E"/><stop offset="1" stop-color="#9B3BFF"/></linearGradient></defs>${g}</svg>
    ${compact ? '' : `<div class="lg4"><span><i class="ln"></i>프로그램 포함</span><span><i class="ln d"></i>미포함</span><span class="na">${KIND === 'legacy' ? '운영 주차 기준' : '요청 시작일부터 7일씩'}</span></div>`}`;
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
  if (!lg) return card('c-reg', '어디서 오나요', naBody('simulation.lgu_insights'));
  const c = lg.catchment || {}, top = c.top_districts || [], gaps = lg.promotion_gaps?.under_reached || [], sq = lg.signal_quality?.level;
  const list = top.slice(0, 5).map((d, i) => ({ ...d, rank: i + 1, seoul: isSeoulGu(d.district) }));
  const mx = Math.max(...list.filter(d => d.seoul).map(d => d.share_pct || 0), 1), mxAll = Math.max(...list.map(d => d.share_pct || 0), 1);
  const rows = list.map(d => { const [nm, note] = distName(d.district);
    return `<li class="${d.seoul ? '' : 'out'}"><span class="rk">${d.rank}</span><span class="nm">${esc(nm)}${d.seoul ? '' : `<em>${note || '서울 외'}</em>`}</span><b>${pctTxt(d.share_pct)}</b><i style="width:${(d.share_pct || 0) / mxAll * 100}%;${d.seoul ? `background:${shareCol(d.share_pct || 0, mx)}` : ''}"></i></li>`; }).join('');
  const split = nz(c.seoul_share_pct) ? `<p class="rg4-s">서울 <b>${pctTxt(c.seoul_share_pct)}</b>${nz(c.outside_seoul_share_pct) ? ` · 서울 외 <b>${pctTxt(c.outside_seoul_share_pct)}</b>` : ''}</p>` : '';
  const gapSeoul = gaps.filter(g => isSeoulGu(g.district));
  return card('c-reg', '어디서 오나요', `${split}<div class="reg4">${top.some(d => isSeoulGu(d.district)) || gapSeoul.length ? seoulMap(list, gaps, mx) : `<div class="reg4-none">서울 구 데이터가 없어 지도를 그리지 않았어요</div>`}
      <ul class="rb4">${rows}</ul></div>
      <div class="rg4-lg"><span><i class="h"></i>거주 비율 (번호 = 순위)</span>${gapSeoul.length ? `<span><i class="g"></i>홍보 공백 · ${gapSeoul.slice(0, 3).map(g => esc(g.district)).join('·')}</span>` : ''}${list.some(d => !d.seoul) ? '<span><i class="o"></i>서울 외 · 지도 미표시</span>' : ''}</div>`,
    { right: (sq ? `<span class="tag4 ${sq === 'HIGH' ? 'ok' : 'yl'}">신호 ${sq === 'HIGH' ? '충분' : '약함'}</span>` : '') + more('region') });
}

/* =========================================================
   더 살펴보기 (시안 순서: 누가·다른 시기 / 요일·기간 / 인터뷰·영향 / 판단표)
   ========================================================= */
function renderMore() {
  const cells = [
    ['w5', whoCard()], ['w7', windowsCard()],
    ['w6', weekdayCard()], ['w6', durationCard()], ...(targetReferenceCard() ? [['w12', targetReferenceCard()]] : []),
    ['w7', interviewCard()], ['w5', explainCard()],
    ['w12', decisionCard()]
  ];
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
  if (!all.length && !ta) return card('c-who', '누가 오나요', naBody('segments'));
  const split = s => { const m = String(s).match(/^(.*)\s(여성|남성)$/); return m ? [m[1], m[2]] : [s, '']; };
  const top = [...all].sort((a, b) => b.expected_visitor_share_pct - a.expected_visitor_share_pct)[0];
  const ages = AGE_ORD.filter(a => all.some(s => split(s.segment)[0] === a));
  const get = (a, g) => all.find(s => split(s.segment)[0] === a && split(s.segment)[1] === g)?.expected_visitor_share_pct;
  const mx = Math.max(...all.map(s => s.expected_visitor_share_pct), 1), op = v => (0.35 + 0.65 * v / mx).toFixed(2);
  const rows = ages.map(a => { const f = get(a, '여성'), m = get(a, '남성');
    return `<div class="bf4r"><span class="b l"><em>${pctTxt(f)}</em><i style="width:${nz(f) ? f / mx * 80 : 0}%;opacity:${nz(f) ? op(f) : 0}"></i></span><b>${a.replace('60대 이상', '60대+')}</b><span class="b r"><i style="width:${nz(m) ? m / mx * 80 : 0}%;opacity:${nz(m) ? op(m) : 0}"></i><em>${pctTxt(m)}</em></span></div>`; }).join('');
  const tv = ta?.visitor_weighted;
  return card('c-who', '누가 오나요', `${top ? `<p class="c4-t">${esc(top.segment)}이 가장 많아요 <em>${pctTxt(top.expected_visitor_share_pct)}</em></p>` : ''}
    ${rows ? `<div class="bf4"><div class="bf4h"><span>여성</span><span></span><span>남성</span></div>${rows}</div>` : ''}
    ${tv ? `<div class="ta4"><span>목표층${ta.label ? ` · ${esc(ta.label)}` : ''}</span><b>${pctTxt(tv.share_pct)}</b><small>포함 예측 약 ${N0(tv.with_program)}명</small></div>` : ''}
`, { right: AIREF + (seg?.all?.length ? more('segments') : '') });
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
  if (cur.start_date) g += pill(Math.min(W - 50, Math.max(50, X(cur.start_date))), 90, '현재', '#D9D7E1', '#475569', 70);
  const ys = [4, 32, 60];
  [...top].reverse().forEach(t => { const i = top.indexOf(t); g += pill(Math.min(W - 50, Math.max(50, X(t.start_date))), ys[i], nz(t.vs_current_pct) ? pct1(t.vs_current_pct) : `${i + 1}위`, ['#E6007E', '#F06AB0', '#F8C2DE'][i], i < 2 ? '#fff' : '#9D174D', 80); });
  const worse = nz(top[0].vs_current_pct) && top[0].vs_current_pct <= 0;
  return card('c-win', '다른 시기에 연다면', `<p class="c4-t">${worse ? `지금 일정이 가장 많아요 <small>다음 후보 ${mdKo(top[0].start_date)} ${pct1(top[0].vs_current_pct)}</small>` : `${mdKo(top[0].start_date)} 시작이 ${nz(top[0].vs_current_pct) ? `<em>${pct1(top[0].vs_current_pct)}</em>` : '가장 많아요'}`} ${reli(top[0].reliability)} ${pastTag(top[0])}</p>
    <svg viewBox="0 0 ${W} 156" width="100%" role="img" aria-label="현재안과 다른 시작일 후보 ${top.length}개">${g}</svg>
`, { right: AIREF + more('windows') });
}

/* ---------- 요일별: 도넛 + 표 ---------- */
const WD_COL = { 월: '#F9C9E1', 화: '#F7BEDD', 수: '#F2A4CC', 목: '#C4B5FD', 금: '#EF97C6', 토: '#E6007E', 일: '#B8006A' };
function weekdayCard(inModal) {
  const wd = V.blk('weekday_contribution');
  if (!wd?.rows?.length) return card('c-wd', '요일별', naBody('weekday_contribution'));
  const rows = wd.rows.filter(r => nz(r.share_pct)), least = wd.least_loss_weekday;
  const wk = rows.filter(r => r.weekday === '토' || r.weekday === '일'), wsum = wk.length ? Math.round(wk.reduce((s, r) => s + r.share_pct, 0) * 10) / 10 : null;
  let off = 0; const r = 70, c = 2 * Math.PI * r, tot = rows.reduce((s, x) => s + x.share_pct, 0) || 100;
  const seg = rows.map(x => { const L = c * x.share_pct / tot, s = `<circle cx="100" cy="100" r="${r}" fill="none" stroke="${WD_COL[x.weekday] || '#F2A4CC'}" stroke-width="32" stroke-dasharray="${Math.max(0, L - 2.5).toFixed(1)} ${c.toFixed(1)}" stroke-dashoffset="${(-off).toFixed(1)}" transform="rotate(-90 100 100)"><title>${x.weekday}요일 ${x.share_pct}%</title></circle>`; off += L; return s; }).join('');
  const center = nz(wsum) ? `<text x="100" y="92" text-anchor="middle" font-size="13" fill="#64748B">주말 비중</text><text x="100" y="122" text-anchor="middle" font-size="26" font-weight="800" fill="#E6007E">${wsum}%</text>` : `<text x="100" y="105" text-anchor="middle" font-size="13" fill="#64748B">요일별 비중</text>`;
  const donut = `<svg viewBox="0 0 200 200" width="100%" style="max-width:220px" role="img" aria-label="요일별 비중: ${rows.map(x => `${x.weekday} ${x.share_pct}%`).join(', ')}">${seg}${center}</svg>`;
  if (inModal === 'donut') return donut;
  const body = `${nz(wsum) ? `<p class="c4-t">주말 이틀이 <em>${wsum}%</em>${nz(wd.weekend_vs_weekday_per_day) ? ` <small>주말 하루 = 평일 ${wd.weekend_vs_weekday_per_day}배</small>` : ''}</p>` : ''}
    <div class="wd4g"><svg viewBox="0 0 200 200" width="100%" style="max-width:220px" role="img" aria-label="요일별 비중: ${rows.map(x => `${x.weekday} ${x.share_pct}%`).join(', ')}">${seg}${center}</svg>
    <ul class="wdl4">${rows.map(x => `<li><i style="background:${WD_COL[x.weekday] || '#F2A4CC'}"></i><span>${esc(x.weekday)}요일${x.weekday === least ? ' <em>손실 최소</em>' : ''}</span><b class="${x.weekday === '토' || x.weekday === '일' ? 'hot' : ''}">${Math.round(x.share_pct)}%</b></li>`).join('')}</ul></div>`;
  return inModal ? body : card('c-wd', '요일별', body, { right: AIREF + more('weekday') });
}

/* ---------- 기간을 바꾸면 ---------- */
function durationCard() {
  const du = V.blk('duration_options');
  if (!du?.options?.length) return card('c-dur', '기간을 바꾸면', naBody('duration_options'));
  const cur = du.current || {}, opts = [...du.options].sort((a, b) => a.change_days - b.change_days);
  const rows = [...opts.filter(o => o.change_days < 0), { cur: true, ...cur }, ...opts.filter(o => o.change_days > 0)];
  const hasG = rows.some(r => nz(r.goal_probability_pct)), max = Math.max(...rows.map(r => r.visitors || 0)) || 1;
  const recEnd = RP()?.recommended_plan?.end_date;
  const lbl = r => r.cur ? '현재' : r.change_days % 7 === 0 ? `${r.change_days > 0 ? '+' : '−'}${Math.abs(r.change_days) / 7}주` : `${r.change_days > 0 ? '+' : '−'}${Math.abs(r.change_days)}일`;
  const best = [...opts].filter(o => o.change_days > 0).sort((a, b) => hasG ? (b.goal_probability_pct ?? 0) - (a.goal_probability_pct ?? 0) : a.change_days - b.change_days)[0];
  const tone = v => v >= 70 ? 'up' : v >= 40 ? 'mid' : 'dn';
  const head = best ? `<p class="c4-t">${lbl(best)} 연장 시 ${hasG && nz(best.goal_probability_pct) ? `목표 <em>${best.goal_probability_pct}%</em>` : `<em>${nz(best.change_pct) ? pct1(best.change_pct) : N0(best.visitors) + '명'}</em>`}</p>` : '';
  return card('c-dur', '기간을 바꾸면', `${head}<div class="du4"><div class="du4h"><span>운영 기간</span><span>${du.what==='목표층 인원'?'목표층 참고 인원':'예상 관람객'}</span><span></span><span>${hasG ? '목표 확률' : '변화'}</span></div>
    ${rows.map(r => `<div class="${r.cur ? 'cur' : ''}${recEnd && r.end_date === recEnd && !r.cur ? ' rec' : ''}"><span class="k"><b>${lbl(r)}${r.cur ? ' <small class="tag4 gr">현재안</small>' : recEnd && r.end_date === recEnd ? ' <small class="tag4 hot">추천</small>' : ''}</b><small>${md(r.end_date)} 종료</small></span>
      <span class="bar4"><i style="width:${(r.visitors || 0) / max * 100}%"></i></span><b class="v">${K(r.visitors)}</b>
      ${hasG ? `<em class="${nz(r.goal_probability_pct) ? tone(r.goal_probability_pct) : ''}">${nz(r.goal_probability_pct) ? r.goal_probability_pct + '%' : '—'}</em>` : `<em class="${r.cur ? '' : r.change_pct >= 0 ? 'up' : 'dn'}">${r.cur ? '기준' : nz(r.change_pct) ? pct1(r.change_pct) : '—'}</em>`}</div>`).join('')}</div>
`, { right: AIREF + more('duration') });
}

/* ---------- 가상인터뷰 ---------- */
/* 목표층 예상 인원: baseline/with_program 은 '목표층 인원'(전체 관람객 × 보정 전 구성비) · share_pct 는 전체 예상 관람객 중 목표층 비중.
   값은 AI가 준 그대로 쓰고 화면에서 새로 계산하지 않습니다 (UI-005A) */
function targetReferenceCard() {
  const t = V.blk('simulation.target_audience'); if (!t || !(nz(t.baseline) || nz(t.with_program) || nz(t.share_pct))) return '';
  const mx = Math.max(t.baseline || 0, t.with_program || 0, 1), sh = nz(t.share_pct) ? Math.max(0, Math.min(100, t.share_pct)) : null;
  const bar = (k, v, cls) => `<div class="tg4-b ${cls}"><span>${k}</span><span class="bar4"><i style="width:${nz(v) ? v / mx * 100 : 0}%"></i></span><b>${nz(v) ? `${fmtN(v)}명` : '—'}</b></div>`;
  return card('c-tgt', '목표층 예상 인원', `<div class="tg4">
      <div class="tg4-l"><small>목표층</small><p class="tg4-n">${esc(t.label || '선택 목표층')}</p>
        ${sh != null ? `<div class="tg4-s"><div class="tg4-sb" role="img" aria-label="전체 예상 관람객 중 목표층 ${pctTxt(sh)}"><i style="width:${sh}%"></i></div><span>전체 예상 관람객 중 <b>${pctTxt(sh)}</b></span></div>` : ''}</div>
      <div class="tg4-r">${bar('프로그램 미포함', t.baseline, 'b')}${bar('프로그램 포함', t.with_program, 'a')}</div></div>`,
    { right: '<span class="tag4 vio" title="LG U+ 구성비를 적용한 AI 참고 추정 · 독립 검증 전">AI 참고 · 보정 전</span>' + more('target') });
}
const IV_DISC = '본 인터뷰는 AI가 생성한 가상 응답이며, 실제 이용자를 대상으로 실시한 설문조사가 아닙니다.';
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
  return pick.map(a => ({ text: a.comment, intent: a.intent, interest: a.interest, tags: [a.barrier && a.barrier !== '없음' ? `걸림돌 · ${a.barrier}` : '', a.channel ? `경로 · ${a.channel}` : ''].filter(Boolean), who: [a.age, a.sex, a.district].filter(Boolean).join(' · ') }));
}
const bubble = q => `<figure class="ivq4"><span class="av" aria-hidden="true"><svg viewBox="0 0 24 24"><circle cx="12" cy="9" r="3.6"/><path d="M5 20c.8-3.6 3.6-5.6 7-5.6s6.2 2 7 5.6"/></svg></span>
  <div><blockquote>${esc(q.text)}</blockquote><figcaption>${q.intent ? `<span class="tag4 ${IV_INTENT[q.intent] || 'gr'}">${esc(q.intent)}</span>` : ''}${nz(q.interest) ? `<span class="ivi4">관심도 ${esc(q.interest)}/5</span>` : ''}${(q.tags || []).map(t => `<span class="ivt4">${esc(t)}</span>`).join('')}${q.who ? `<small>${esc(q.who)}</small>` : ''}</figcaption></div></figure>`;
function interviewCard() {
  const iv = V.blk('interview');
  const tagIV = '<span class="tag4 vio">AI 생성 · 가상 응답</span>';
  if (!iv) return card('c-iv', '가상인터뷰', naBody('interview'), { cls: 'soft' });
  if (iv.status !== 'COMPLETED' || (iv.meaningful !== undefined && iv.meaningful !== true)) {
    const reason = IV_REASON[iv.reason_code] || iv.reason || '가상인터뷰를 사용할 수 없습니다.';
    return card('c-iv', '가상인터뷰', `<div class="na4box"><span class="tag4 na">${iv.reason_code === 'NOT_REQUESTED' ? '미요청' : '사용 불가'}</span><span>${esc(reason)}</span></div>`, { right: tagIV, cls: 'soft' });
  }
  const S = iv.summary || {}, quotes = ivQuotes(iv, 3);
  const intents = ivPairs(S.intent_pct).filter(([, v]) => nz(v));
  const bars = ivPairs(S.barrier_pct).filter(([l, v]) => nz(v) && l !== '없음').sort((a, b) => b[1] - a[1]).slice(0, 3), mx = Math.max(...bars.map(b => b[1]), 1);
  const vp = S.visit_probability_mean, im = S.interest_mean;
  const side = `${nz(im) ? `<div class="ivk4"><small>평균 관심도</small><b>${(+im).toFixed(1)}<span>/ 5</span></b></div>` : nz(vp) ? `<div class="ivk4"><small>평균 방문 의향</small><b>${vp <= 1 ? vp.toFixed(2) : Math.round(vp) + '%'}</b></div>` : ''}
    ${intents.length ? `<p class="c4-s">방문 의향</p><div class="ivs4" role="img" aria-label="방문 의향 ${intents.map(([l, v]) => `${l} ${pctTxt(v)}`).join(', ')}">${intents.map(([l, v]) => `<i class="${IV_INTENT[l] || 'gr'}" style="flex:${v}" title="${esc(l)} ${pctTxt(v)}"></i>`).join('')}</div><ul class="ivl4">${intents.map(([l, v]) => `<li><i class="${IV_INTENT[l] || 'gr'}"></i>${esc(l)} <b>${pctTxt(v)}</b></li>`).join('')}</ul>` : ''}
    ${bars.length ? `<p class="c4-s">주요 걸림돌 ${S.barrier_top?.stable === false ? '<span class="tag4 gr">1위 판단 보류</span>' : ''}</p><div class="hb4 v">${bars.map(([l, v]) => `<div><span class="l">${esc(l)}</span><span class="bar4"><i style="width:${v / mx * 100}%"></i></span><b>${pctTxt(v)}</b></div>`).join('')}</div>` : ''}`;
  return card('c-iv', '가상인터뷰', `<div class="iv4n"><div class="ivq4w">${quotes.map(bubble).join('') || '<p class="c4-f">대표 응답 없음</p>'}</div><div class="ivside4">${side}</div></div>`,
    { right: `${tagIV}<span class="tag4 gr">${N0(iv.n_personas)}명</span>${more('interview')}`, cls: 'soft' });
}

/* ---------- 무엇이 영향을 줬나 (+ 운영 점검 WARN) ---------- */
function explainCard() {
  const ex = V.blk('explain'), ck = V.blk('checks'), warns = (ck?.items || []).filter(i => i.level === 'WARN');
  const warnBox = warns.map(w => `<p class="warn4"><b>WARN</b>${esc(checkTxt(w.code))}</p>`).join('');
  if (!ex?.drivers?.length) return card('c-exp', '무엇이 영향을 줬나', naBody('explain') + warnBox, { right: ck?.items?.length ? more('checks') : '' });
  const items = [...ex.drivers].filter(d => nz(d.visitors)).sort((a, b) => b.visitors - a.visitors);
  return card('c-exp', '무엇이 영향을 줬나', `${divBars(items, 'visitors', v => `${sgn(v)}${fmtN(Math.abs(v))}`, 'driver')}${warnBox}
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
const DC_TITLE = 'AI 종합 판단 (참고용)';
const DC_NOTICE = '본 내용은 AI 분석을 기반으로 한 의사결정 참고자료이며, 실제 운영 성과를 보장하지 않습니다.';
const dcBasis = r => ({ SIMULATOR: '<span class="tag4 gr">시뮬레이터 예측</span>', LG_REFERENCE: '<span class="tag4 gr">LG U+ 참고</span>' }[r.basis] || '');
function decisionCard() {
  const dc = V.blk('decision_card');
  if (!dc?.rows?.length) return card('c-dec', 'AI 종합 판단', naBody('decision_card'), { right: '<span class="tag4 vio">참고용</span>', cls: 'soft' });
  return card('c-dec', 'AI 종합 판단', `<p class="c4-t">AI가 정리한 ${dc.rows.length}개 질문의 참고 답변이에요</p>
    <div class="dc4">${dc.rows.map((r, i) => `<div><div class="q"><span>Q${i + 1}. ${esc(r.question)}</span><span class="dc4-tg">${dcBasis(r)}${reli(r.reliability)}</span></div><b>${esc(r.answer)}</b></div>`).join('')}</div>`,
    { right: '<span class="tag4 vio" title="' + DC_NOTICE + '">참고용</span>' + more('decision'), cls: 'soft' });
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
  const Lm = R.limitations || [];
  let apply = '';
  if (R.input_application?.length) {
    const it = R.input_application.map(x => `<li><b>${esc(FIELD_L[x.field] || x.field)}</b><em class="${(APPLY_L[x.status] || ['', 'na'])[1]}">${esc((APPLY_L[x.status] || [x.status])[0])}</em><small>${esc(why(x.reason_code))}</small></li>`).join('');
    apply = `<h4>입력이 예측에 반영됐나요</h4><ul class="ap4">${it}</ul>`;
  }
  const un = [...(R.unavailable_metrics || []).map(u => `${METRIC_L[u.metric] || u.metric} — ${why(u.reason_code)}`)];
  /* 데모 실행 상태: 내부 용어(Manifest·as-of 등) 대신 쉬운 말로. 미검증 사실 자체는 그대로 밝힘 */
  const FRIENDLY = [[/Manifest/, '정식 운영 승인 전 모델로 계산했습니다.'], [/as-of/, '학습 데이터의 기준 시점 확인이 끝나지 않았습니다.'], [/정확도/, '모델 예측 정확도는 독립적으로 검증되지 않았습니다.'], [/운영 배포/, null]];
  const stItems = (NOTE?.unverified?.items || []).map(t => { const f = FRIENDLY.find(([re]) => re.test(t)); return f ? f[1] : t; }).filter(Boolean);
  const status = NOTE?.unverified ? `<div class="st4"><span class="tag4 ${KIND === 'local' ? 'demo' : 'yl'}">${KIND === 'local' ? '데모용' : '검증 전 모델'}</span><div><b>${KIND === 'local' ? '실제 AI 모델로 계산한 데모용 결과예요.' : '검증 전 모델로 계산한 결과예요.'}</b><ul class="lim4">${stItems.map(t => `<li>${esc(t)}</li>`).join('')}</ul></div></div>` : '';
  const interp = HEAD_INFO ? `<h4>${HEAD_INFO.label === '입력 해석' ? 'AI가 해석한 입력' : '이번 계산에 쓴 입력'}</h4><p class="int4">${HEAD_INFO.chips.map(c => `<span class="ic4">${esc(c)}</span>`).join('')}</p>` : '';
  const rnd = NOTE?.rounding && !Lm.some(l => /반올림/.test(l.message || '')) ? `<li>주차별 값과 기간 합계를 각각 10명 단위로 반올림해 더한 값이 조금 다를 수 있습니다${NOTE.rounding.diffs.length ? ` (${NOTE.rounding.diffs.map(x => `${esc(x.label)} 기간 합계 ${N0(x.period)}명 · 주차별 합 ${N0(x.weekly)}명`).join(' / ')})` : ''}. 숫자는 AI가 준 값 그대로입니다.</li>` : '';
  $('limits').innerHTML = `${status}${interp}<h3>이 결과를 읽는 법</h3>
    <ul class="tf4"><li class="t"><b>맞아요</b>같은 모델에서 프로그램 조건만 넣고 뺀 예측의 차이입니다</li><li><b>아니에요</b>실제로 늘어나는 관람객 수(인과효과)가 아닙니다</li><li><b>아니에요</b>${esc(TM.notPart)}</li></ul>
    <h4>이 결과의 한계</h4><ul class="lim4">${Lm.map(l => `<li>${codeLike(l.message) ? `추가 제한사항이 있어요 <small class="na">${esc(l.message)}</small>` : esc(l.message)}</li>`).join('')}${rnd}<li>요약 카드의 'AI 참고' 표시는 AI가 보고한 참고값으로, 독립적으로 검증되지 않았다는 뜻입니다. 자세한 근거는 각 카드의 '자세히'에 있습니다.</li><li>값이 없는 분석은 0이나 예시로 채우지 않고 '현재 미지원'으로 표시합니다.</li></ul>${apply}
    ${un.length ? `<h4>표시하지 않은 항목</h4><ul class="lim4">${un.map(t => `<li>${esc(t)}</li>`).join('')}</ul>` : ''}
    ${(R.omitted_features_with_reasons || []).length ? `<p class="c4-f">계산에서 뺀 항목: ${R.omitted_features_with_reasons.map(o => `${esc(FEAT_L[o.feature] || o.feature)}(${esc(why(o.reason_code))})`).join(', ')}</p>` : ''}`;
  const row = (k, v) => `<li><span>${k}</span><b>${v ?? '—'}</b></li>`, td = R.target_definition;
  const mode = R.data_mode === 'MOCK' ? '연동 시험 (가상 수치)' : KIND === 'local' ? '실제 AI 연동 · 데모용 (정식 승인 전)' : NOTE?.unverified ? '실제 AI 연동 · 검증 전' : esc(R.data_mode || '—');
  $('metaInfo').innerHTML = `<h3>예측 정보</h3><ul class="meta4">
    ${row('실행 환경', mode)}
    ${row('예측 기준일', esc(R.forecast_origin || '—'))}${row('예측 대상', esc(TM.target))}
    ${row('숫자 표기', { MEAN: '평균', MEDIAN: '중앙값', MOCK_FIXED: '시험용 고정값', UNSPECIFIED: '미지정', REPORTED_ROUNDED_TO_NEAREST_10: 'AI 보고값 (10명 단위 반올림)' }[td?.point_estimate_type] || '—')}
    ${R.insights ? row('AI 참고 분석', `독립 검증 ${R.insights.verified ? '완료' : '전'}`) : ''}</ul>
    <details class="dev4"><summary>개발자용 상세 정보</summary><ul class="meta4">
    ${row('결과 형식', esc(R._envelope_version ? `${R._envelope_version} (내부 ${R.contract_version})` : (R.contract_version || '—')))}
    ${R.insights ? row('AI 분석 형식', esc(R.insights.version || '—')) : ''}
    ${row('모델', esc(R.model_version || '—') + (R.executed_model_version && R.executed_model_version !== R.model_version ? ` → 실행 ${esc(R.executed_model_version)}` : (KIND === 'compat' || KIND === 'local' ? ' · 실행 모델 확인 안 됨' : '')))}
    ${row('데이터 스냅샷', esc(R.data_snapshot_id || '—'))}
    ${(R.source_cutoffs || []).map(s => row(`자료 기준 (${esc(s.source)})`, s.observed_through ? `${esc(s.observed_through)}까지` : esc(why(s.reason_code)))).join('')}
    ${row('검증 ID', esc(R.simulation_id || '—'))}</ul></details>`;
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
  ['s-sum', '요약', 'sum', null, '예상 관람객과 80% 범위, 목표 달성 확률로 이동'],
  ['c-rec', 'AI 추천', 'rec', () => RP() ? 'plan' : 'windows', 'AI가 추천하는 시작일·기간과 현재안 비교'],
  ['c-week', '주차별', 'week', 'weekly', '7일 구간마다 프로그램 포함·미포함 예상 관람객'],
  ['c-reg', '지역', 'reg', 'region', '방문자가 사는 구와 홍보를 넓혀볼 지역'],
  ['c-who', '관객', 'who', 'segments', '성별·연령대별 예상 관람객 비율과 목표층'],
  ['c-win', '다른 시기', 'win', 'windows', '같은 길이로 시작일만 옮겼을 때의 관람객'],
  ['c-wd', '요일', 'wd', 'weekday', '요일별 관람객 비중과 하루 더 쉴 때 손실이 적은 요일'],
  ['c-dur', '기간', 'dur', 'duration', '운영 기간을 늘리거나 줄였을 때의 관람객·목표 확률'],
  ['c-tgt', '목표층', 'tgt', 'target', '목표층 예상 인원과 전체 관람객 중 비중'],
  ['c-iv', '인터뷰', 'iv', 'interview', '가상 응답자의 방문 의향, 걸림돌, 대표 발언'],
  ['c-exp', '영향 요인', 'exp', 'explain', '주말·날씨·방학 등 요인별 기여, 날씨 민감도, 운영 점검'],
  ['c-dec', 'AI 종합 판단', 'dec', 'decision', '질문별 AI 참고 답변과 근거 구분(시뮬레이터·LG U+ 참고)'],
  ['s-note', '안내', 'note', null, '결과 안내 및 유의사항, 예측 정보로 이동']
];
IC.week = '<path d="M4 20h16"/><path d="M5 16l4-5 4 3 6-7"/>';
IC.wd = '<circle cx="12" cy="12" r="8"/><path d="M12 4v8l6 4"/>';
IC.dur = '<path d="M4 12h16M4 12l3-3M4 12l3 3M20 12l-3-3M20 12l-3 3"/>';
IC.tgt = '<circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="4"/><circle cx="12" cy="12" r="1"/>';
IC.exp = '<path d="M5 19V9M10 19V5M15 19v-7M20 19v-11"/>';
function renderRail() {
  $('rnav').innerHTML = RAIL.map(([id, t, ic, , tip], i) => id === 'c-tgt' && !document.getElementById(id) ? '' : `<li><a href="#${id}" data-i="${i}" data-tip="${esc(tip)}" aria-label="${esc(t)} — ${esc(tip)}"${i ? '' : ' aria-current="true"'}><svg viewBox="0 0 24 24" aria-hidden="true">${IC[ic]}</svg><span>${t}</span></a></li>`).join('');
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
  const mx = Math.max(...W.flatMap(w => [w.a || 0, w.b || 0]), 1);
  return `<div class="wbm4">${W.map(w => `<div><div class="cols"><span class="b" style="height:${nz(w.b) ? w.b / mx * 100 : 0}%" title="미포함 ${N0(w.b)}명"><em>${K(w.b)}</em></span><span class="a" style="height:${nz(w.a) ? w.a / mx * 100 : 0}%" title="포함 ${N0(w.a)}명"><em>${K(w.a)}</em></span></div><small>${esc(w.label)}<br>${md(w.start)}~${md(w.end)}</small></div>`).join('')}</div>`;
}
const DETAIL = {
  total: () => {
    const g = G(), cmp = nz(V.B) && nz(V.A);
    const ranges = [nz(V.lo) && nz(V.hi) ? { l: '공식 80% 범위', lo: V.lo, hi: V.hi, mid: V.A, cls: 'cur' } : null,
      V.unc ? { l: 'AI 참고 · 포함', lo: V.unc.with_program_80[0], hi: V.unc.with_program_80[1], mid: V.A, cls: 'cur' } : null,
      V.unc && Array.isArray(V.unc.baseline_80) && V.unc.baseline_80.every(nz) ? { l: 'AI 참고 · 미포함', lo: V.unc.baseline_80[0], hi: V.unc.baseline_80[1], mid: V.B, cls: 'mute' } : null].filter(Boolean);
    return ['SUMMARY', '예상 관람객', `
    ${kpis([['프로그램 포함 예측', `${N0(V.A)}명`, '', 'hot'], cmp && ['프로그램 미포함 예측', `${N0(V.B)}명`], nz(V.d) && ['차이', ppl(V.d), nz(V.pc) ? `${pct1(V.pc)} · 방향 참고` : esc(why(V.pcWhy))],
      g && nz(g.probability_pct) && ['목표 달성 확률', `${Math.round(g.probability_pct)}%`, `목표 ${N0(g.goal)}명 · AI 참고`]])}
    ${sec('80% 범위', rangeRows(ranges) || `<p class="mt4">${esc(why(V.loWhy) || '예측 범위가 제공되지 않았습니다')}</p>`, V.unc && !(nz(V.lo) && nz(V.hi)) ? '공식 범위는 검증 전 · AI 참고 범위만 표시' : '')}
    ${sec('집계 기준', tbl(['항목', '내용'], [['집계', `${esc(TM.metric)} · ${esc(TM.unit)}`], ['집계 날짜', `${md(V.P.aggregated_start_date)} ~ ${md(V.P.aggregated_end_date)}`], ['기간 처리', esc(why(V.P.aggregation_note_code) || '—')], ['공식 80% 범위', nz(V.lo) && nz(V.hi) ? `${fmtN(V.lo)} ~ ${fmtN(V.hi)}명` : esc(why(V.loWhy) || '제공되지 않음')]], 'kv4'))}
    ${notes([V.unc && 'AI 참고 범위는 AI가 보고한 값이며 이 일정에 대해 검증되지 않았습니다. 공식 예측 범위와 합치지 않습니다.', cmp && '포함·미포함의 차이는 같은 모델에서 프로그램 조건만 넣고 뺀 예측의 차이이며, 실제로 늘어나는 관람객 수가 아닙니다.', g && '목표 달성 확률은 AI가 보고한 참고 추정이며 독립적으로 검증되지 않았습니다.'])}`, V.unc && !(nz(V.lo) && nz(V.hi)) ? UNV : ''];
  },
  weekly: () => { const W = V.weeks, few = W.length <= 4, pk = W.reduce((m, x, i) => nz(x.a) && (m < 0 || x.a > W[m].a) ? i : m, -1);
    return ['WEEKLY', '주차별 예측', `
    ${kpis([pk >= 0 && ['가장 많은 주', `${N0(W[pk].a)}명`, `${esc(W[pk].label)} · ${md(W[pk].start)}~${md(W[pk].end)}`, 'hot'], ['구간 수', `${W.length}개`, esc(KIND === 'legacy' ? '운영 주차 기준' : '요청 시작일부터 7일씩')]])}
    ${sec('주차별 관람객', `${few ? weekBars(W) : weeklySVG(W, false)}${few ? legend([['a', '프로그램 포함'], ['b', '미포함']]) : ''}`)}
    ${sec('주차별 표', tbl(['주차', '날짜', '운영일', '미포함', '포함', '증감률'], W.map(w => [esc(w.label), `${md(w.start)} ~ ${md(w.end)}`, w.days ?? '—', `${N0(w.b)}명`, `<b>${N0(w.a)}명</b>`, nz(w.pc) ? pct1(w.pc) : 'AI 미제공'])))}
    ${notes([esc(TM.weekNote), '주차별 예측 범위는 제공되지 않습니다.'])}`]; },
  region: () => { const lg = LG(), c = lg.catchment || {}, top = c.top_districts || [], gaps = lg.promotion_gaps?.under_reached || [], strong = lg.promotion_gaps?.strong_areas || [], sq = lg.signal_quality?.level;
    const tag = d => { const [, note] = distName(d); return isSeoulGu(d) ? '' : `<em class="tg">${note || '서울 외'}</em>`; };
    return ['REGION', '어디서 오나요', `
    ${kpis([nz(c.seoul_share_pct) && ['서울 거주', pctTxt(c.seoul_share_pct)], nz(c.outside_seoul_share_pct) && ['서울 외 거주', pctTxt(c.outside_seoul_share_pct)], top[0] && ['가장 많은 지역', esc(distName(top[0].district)[0]), pctTxt(top[0].share_pct), 'hot'], sq && ['데이터 신호', sq === 'HIGH' ? '충분' : '약함']])}
    ${sec('거주 지역 비율', hbar(top.map((d, i) => ({ l: `<span class="rk">${i + 1}</span>${esc(distName(d.district)[0])}${tag(d.district)}`, v: d.share_pct, cls: isSeoulGu(d.district) ? '' : 'out' })), pctTxt), '상위 지역 · 요약 카드 지도에는 서울 구만 표시')}
    ${gaps.length ? sec('홍보 공백', `${pairbar(gaps.map(g => ({ l: esc(g.district), a: g.this_pct, b: g.same_type_avg_pct })))}${legend([['a', '이 시설'], ['b', '같은 유형 시설 평균']])}`, '같은 유형 시설 평균보다 덜 오는 곳') : ''}
    ${strong.length ? sec('강한 지역', `${pairbar(strong.map(g => ({ l: esc(g.district), a: g.this_pct, b: g.same_type_avg_pct })))}${legend([['a', '이 시설'], ['b', '같은 유형 시설 평균']])}`, '같은 유형 시설 평균보다 많이 오는 곳') : ''}
    ${notes(['LG U+ 집계 구성비를 이용한 참고 정보이며 개별 이용자 정보가 아닙니다.', '요약 카드의 지도는 통계청 행정구역 경계(서울 25개 구)를 점으로 그린 것이며, 목록 상위 5곳 중 서울 구만 같은 순위 번호로 칠합니다. 서울 밖 시·군과 시도가 불명인 지역은 지도에 그리지 않습니다.',
      nz(c.same_name_district_unknown_city_pct) && `동명 구의 시도가 확인되지 않은 비율 ${pctTxt(c.same_name_district_unknown_city_pct)}는 특정 서울 구로 배정하지 않습니다.`])}`]; },
  segments: () => { const seg = V.blk('segments'), all = [...(seg.all || seg.top || [])].sort((a, b) => (b.expected_visitor_share_pct ?? 0) - (a.expected_visitor_share_pct ?? 0));
    return ['AUDIENCE', '성별·연령 구성', `
    ${kpis([all[0] && ['가장 많은 집단', esc(all[0].segment), pctTxt(all[0].expected_visitor_share_pct), 'hot'], ['집단 수', `${all.length}개`, '성별 × 연령']])}
    ${sec('집단별 비율', `${pairbar(all.map(x => ({ l: esc(x.segment), a: x.expected_visitor_share_pct, b: x.lg_presence_share_pct })))}${legend([['a', '예상 관람객 비율 (관람 성향 보정)'], ['b', '보정 전 체류 비율']])}`)}
    ${notes([[seg.method, seg.validation].filter(x => typeof x === 'string').map(esc).join(' · '), '비율만 제공되며 화면에서 인원으로 환산하지 않습니다.', "'예상 관람객 비율'은 관람 성향을 보정한 구성비로 AI 참고 추정입니다. 실제 방문객 비율을 검증한 값은 아닙니다."])}`, UNV]; },
  windows: () => { const bw = V.blk('best_windows'), unit = bw.objective === 'target' ? '목표층 참고 인원' : bw.objective === 'delta' ? '프로그램 예측 차이' : '포함 총 관람객', t0 = bw.top[0];
    const rows = [{ l: `현재 <small>${md(bw.current?.start_date)} 시작</small>`, v: bw.current?.value, cls: 'cur', x: '기준' },
      ...bw.top.map((t, i) => ({ l: `${i + 1}위 <small>${md(t.start_date)}~${md(t.end_date)}</small>`, v: t.objective_value ?? t.with_program_visitors, x: `${nz(t.vs_current_pct) ? pct1(t.vs_current_pct) : '—'} ${reli(t.reliability)}${pastTag(t)}`, cls: isPast(t.start_date) ? 'mute' : '' }))];
    return ['ALTERNATIVES', '다른 시기에 연다면', `
    ${kpis([['현재안', `${N0(bw.current?.value)}명`, `${md(bw.current?.start_date)} 시작`], t0 && ['1위 후보', `${N0(t0.objective_value ?? t0.with_program_visitors)}명`, `${md(t0.start_date)} 시작 · 현재 대비 ${nz(t0.vs_current_pct) ? pct1(t0.vs_current_pct) : '—'}`, 'hot'], nz(bw.n_candidates) && ['비교한 후보', `${N0(bw.n_candidates)}개`, '1년 안 · 같은 길이']])}
    ${sec(`후보별 ${unit}`, hbar(rows, v => `${fmtN(v)}명`))}
    ${sec('후보 상세', tbl(['', '기간', '운영일', '미포함 총 관람객', unit, '현재 대비'], [['현재', `${md(bw.current?.start_date)} 시작`, '—', '—', `${N0(bw.current?.value)}명`, '기준'],
      ...bw.top.map((t, i) => [`${i + 1}위`, `${md(t.start_date)} ~ ${md(t.end_date)}`, N0(t.operating_days), `${N0(t.baseline_visitors)}명`, `<b>${N0(t.objective_value ?? t.with_program_visitors)}명</b>`, nz(t.vs_current_pct) ? pct1(t.vs_current_pct) : '—'])]))}
    ${notes([`비교 기준: ${bw.objective === 'target' ? '목표층 인원(LG 구성비 참고 추정)' : bw.objective === 'delta' ? '프로그램 포함·미포함 예측 차이' : '총 관람객'}`, `${bw.rule ? esc(bw.rule) + ' ' : ''}같은 길이로 시작일만 옮겨 계산한 AI 참고값이며, 이 화면에서 일정을 자동으로 바꾸지 않습니다.`,
      '후보는 신청 가능한 일정이 아닙니다. 지난 날짜나 시험 허용 기간 밖의 후보는 참고 계산이며, 실제로 열 수 있는지는 따로 확인해야 합니다.', bw.top.some(t => t.reliability) && '신뢰도는 AI가 보고한 문구이며 독립적으로 검증되지 않았습니다.'])}`, UNV]; },
  duration: () => { const du = V.blk('duration_options'), hasG = du.options.some(o => nz(o.goal_probability_pct)), hasR = du.options.some(o => o.reliability), opts = [...du.options].sort((a, b) => a.change_days - b.change_days);
    const lb = o => `${o.change_days > 0 ? '+' : '−'}${Math.abs(o.change_days)}일`;
    const rows = [...opts.filter(o => o.change_days < 0).map(o => ({ o })), { cur: true }, ...opts.filter(o => o.change_days > 0).map(o => ({ o }))]
      .map(({ o, cur }) => cur ? { l: `현재 <small>${md(du.current?.end_date)} 종료</small>`, v: du.current?.visitors, cls: 'cur', x: `기준${hasG && nz(du.current?.goal_probability_pct) ? ` · 목표 ${du.current.goal_probability_pct}%` : ''}` }
        : { l: `${lb(o)} <small>${md(o.end_date)} 종료</small>`, v: o.visitors, x: `${nz(o.change_pct) ? pct1(o.change_pct) : '—'}${hasG && nz(o.goal_probability_pct) ? ` · 목표 ${o.goal_probability_pct}%` : ''} ${reli(o.reliability)}` });
    return ['DURATION', '기간을 바꾸면', `
    ${kpis([['현재 기간', `${N0(du.current?.visitors)}명`, `${N0(du.current?.operating_days)}일 운영 · ${md(du.current?.end_date)} 종료`], hasG && nz(du.current?.goal_probability_pct) && ['현재 목표 확률', `${du.current.goal_probability_pct}%`, 'AI 참고'], ['집계 기준', esc(du.what || '총 관람객'), du.what === '목표층 인원' ? 'LG 구성비 적용 참고 추정' : '']])}
    ${sec(`기간별 ${du.what === '목표층 인원' ? '목표층 참고 인원' : '예상 관람객'}`, hbar(rows, v => `${fmtN(v)}명`))}
    ${sec('기간별 상세', tbl(['변경', '종료일', '운영일', '예상', '변화', '단순 비례', '늘어난 날 하루 평균', ...(hasG ? ['목표 확률'] : [])], [
      ['현재', md(du.current?.end_date), N0(du.current?.operating_days), `${N0(du.current?.visitors)}명`, '기준', '—', nz(du.current?.daily_avg) ? `${fmtN(du.current.daily_avg)}명` : '—', ...(hasG ? [nz(du.current?.goal_probability_pct) ? du.current.goal_probability_pct + '%' : '—'] : [])],
      ...opts.map(o => [lb(o), md(o.end_date), N0(o.operating_days), `<b>${N0(o.visitors)}명</b>`, nz(o.change_pct) ? pct1(o.change_pct) : '—', nz(o.proportional_rule_pct) ? pct1(o.proportional_rule_pct) : '—', nz(o.added_days_per_day) ? `${fmtN(o.added_days_per_day)}명` : '—', ...(hasG ? [nz(o.goal_probability_pct) ? o.goal_probability_pct + '%' : '—'] : [])])]))}
    ${opts.some(o => o.reading) || du.goal_advice ? sec('AI 해석', `<ul class="rd4">${opts.filter(o => o.reading).map(o => `<li><b>${lb(o)}</b>${esc(o.reading)}</li>`).join('')}${du.goal_advice ? `<li><b>목표 관점</b>${esc(du.goal_advice)}</li>` : ''}</ul>`) : ''}
    ${notes([du.what === '목표층 인원' && 'LG 구성비를 적용한 목표층 참고 추정입니다.', 'AI 참고 계산이며 정확도는 독립적으로 검증되지 않았습니다.', "'단순 비례'는 운영일 수에 비례했을 때의 변화로, AI가 함께 보고한 값입니다. '현재 행'의 하루 평균은 현재 기간의 평균입니다.",
      (hasR || opts.some(o => o.reading)) && "신뢰도의 '검증 적중률'과 해석 문구는 AI가 스스로 보고한 참고값이며, 독립적으로 검증된 서비스 정확도가 아닙니다."])}`, UNV]; },
  weekday: () => { const wd = V.blk('weekday_contribution'), rows = wd.rows, wk = rows.filter(r => r.weekday === '토' || r.weekday === '일'), wsum = wk.length ? Math.round(wk.reduce((s, r) => s + (r.share_pct || 0), 0) * 10) / 10 : null;
    return ['WEEKDAY', '요일별 관람객', `
    ${kpis([nz(wsum) && ['주말 비중', `${wsum}%`, '토·일 합계', 'hot'], nz(wd.weekend_vs_weekday_per_day) && ['주말 하루', `평일 ${wd.weekend_vs_weekday_per_day}배`], wd.least_loss_weekday && ['하루 더 쉰다면', `${esc(wd.least_loss_weekday)}요일`, nz(wd.least_loss_per_closure_day) ? `손실 하루 약 ${fmtN(wd.least_loss_per_closure_day)}명` : '손실이 가장 작음']])}
    <div class="wdm4">${sec('요일별 비중', weekdayCard('donut'))}${sec('요일별 하루 평균', hbar(rows.map(r => ({ l: `${esc(r.weekday)}요일${r.weekday === wd.least_loss_weekday ? ' <span class="tag4 vio">손실 최소</span>' : ''}`, v: r.per_day, cls: r.weekday === '토' || r.weekday === '일' ? 'hot' : '' })), v => `${fmtN(v)}명`))}</div>
    ${sec('요일별 표', tbl(['요일', '운영일', '관람객', '비중', '하루 평균'], rows.map(r => [`${esc(r.weekday)}요일`, N0(r.days), `${N0(r.visitors)}명`, nz(r.share_pct) ? `${r.share_pct}%` : '—', `${N0(r.per_day)}명`])))}
    ${notes(['주말 비중은 토·일 비중을 더한 값입니다.', '요일별 값은 기간 안 운영일만 더한 AI 참고 계산입니다.'])}`, UNV]; },
  explain: () => { const ex = V.blk('explain'), se = V.blk('sensitivity'), items = [...ex.drivers].filter(d => nz(d.visitors)).sort((a, b) => b.visitors - a.visitors);
    return ['EXPLAIN', '무엇이 영향을 줬나', `
    ${kpis([nz(ex.with_program) && ['포함 예측', `${fmtN(ex.with_program)}명`, '', 'hot'], nz(ex.baseline) && ['미포함 예측', `${fmtN(ex.baseline)}명`], se?.robustness && ['결과 안정성', esc(se.robustness), nz(se.max_min_spread_pct) ? `시나리오 최대·최소 차이 ${se.max_min_spread_pct}%` : '']])}
    ${sec('요인별 기여', divRows(items.map(d => ({ l: esc(d.driver), v: d.visitors })), v => `${sgn(v)}${fmtN(Math.abs(v))}명`) + tbl(['요인', '기여 인원', '미포함 대비'], items.map(d => [esc(d.driver), `${sgn(d.visitors)}${fmtN(Math.abs(d.visitors))}명`, nz(d.pct_of_baseline) ? pct1(d.pct_of_baseline) : '—'])), '해당 요인이 없다고 가정한 예측과의 차이')}
    ${se?.scenarios?.length ? sec('날씨·효과가 달라지면', divRows(se.scenarios.map(x => ({ l: esc(x.scenario), v: x.vs_base_pct })), v => pct1(v)) + tbl(['시나리오', '미포함', '포함', '포함 효과', '기준 대비'], se.scenarios.map(x => [esc(x.scenario), `${N0(x.baseline)}명`, `<b>${N0(x.with_program)}명</b>`, nz(x.delta_pct) ? pct1(x.delta_pct) : '—', nz(x.vs_base_pct) ? pct1(x.vs_base_pct) : '—'])), '기준(평년 날씨) 대비 포함 예측의 변화') : ''}
    ${checksHTML()}
    ${notes(['요인끼리 겹치는 부분이 있어 기여 인원의 합이 총량과 맞지 않으며, 인과 분해가 아닙니다.', se?.scenarios?.length && 'AI 참고 시나리오이며 공식 예측 범위로 쓰지 않습니다.', V.blk('checks')?.items?.length && '운영 점검은 행사 이름 같은 원문 설명을 검토 전이라 표시하지 않고 점검 항목만 보여줍니다.'])}`, UNV]; },
  checks: () => ['CHECKS', '운영 점검', `${checksHTML()}${notes(['행사 이름 같은 원문 설명은 검토 전이라 표시하지 않고 점검 항목만 보여줍니다.'])}`],
  interview: () => { const iv = V.blk('interview'), S = iv.summary || {};
    const bar = (o, top) => { const ps = ivPairs(o).filter(([, v]) => nz(v)).sort((a, b) => b[1] - a[1]); if (!ps.length) return ''; const mx = Math.max(...ps.map(p => p[1]), 1); return `<div class="hb4">${ps.map(([l, v], i) => `<div><span class="l">${esc(l)}</span><span class="bar4"><i style="width:${v / mx * 100}%"></i></span><b>${pctTxt(v)}</b>${i === 0 && top?.stable === false ? '<span class="tag4 gr">판단 보류</span>' : ''}</div>`).join('')}</div>`; };
    /* 걸림돌·경로·의향: 값이 있는 것만 카드로, 개수에 맞춰 열 수가 바뀌어 빈 칸이 생기지 않음 */
    const boxes = [['방문 의향', bar(S.intent_pct)], ['걸림돌', bar(S.barrier_pct, S.barrier_top)], ['알게 되는 경로', bar(S.channel_pct, S.channel_top)]].filter(([, h]) => h);
    const ans = iv.answers || [], legacy = ans.some(a => a.age || a.sex || a.district || nz(a.visit_probability));
    const table = !ans.length ? '' : legacy
      ? tbl(['연령', '성별', '지역', '방문 의향', '한마디'], ans.map(a => [esc(a.age), esc(a.sex), esc(a.district), nz(a.visit_probability) ? a.visit_probability.toFixed(2) : '—', esc(a.comment || '')]))
      : `<div class="t4wrap"><table class="t4 iva4"><colgroup><col class="n"><col class="i"><col class="w"><col class="b"><col class="c"></colgroup><thead><tr><th>#</th><th>관심도</th><th>방문 의향</th><th>걸림돌 · 경로</th><th>한마디</th></tr></thead><tbody>${ans.map((a, i) => `<tr><td>${i + 1}</td><td>${nz(a.interest) ? `${esc(a.interest)}<small>/5</small>` : '—'}</td><td>${a.intent ? `<span class="tag4 ${IV_INTENT[a.intent] || 'gr'}">${esc(a.intent)}</span>` : '—'}</td><td>${[a.barrier, a.channel].filter(Boolean).map(esc).join('<br>') || '—'}</td><td class="cm">${esc(a.comment || '')}${a.would_change_mind ? `<small>바뀌려면: ${esc(a.would_change_mind)}</small>` : ''}</td></tr>`).join('')}</tbody></table></div>`;
    const ip = ivPairs(S.intent_pct).find(([l]) => l === '가겠다');
    return ['INTERVIEW', '가상인터뷰', `<p class="ivd4">${IV_DISC}</p>
      ${kpis([['응답', `${N0(ans.length || iv.n_personas)}명`, 'AI가 만든 가상 인물'], nz(S.interest_mean) && ['평균 관심도', `${(+S.interest_mean).toFixed(1)} / 5`, '', 'hot'], ip && nz(ip[1]) && ["'가겠다' 응답", pctTxt(ip[1])], nz(S.visit_probability_mean) && ['평균 방문 의향', S.visit_probability_mean <= 1 ? (+S.visit_probability_mean).toFixed(2) : `${Math.round(S.visit_probability_mean)}%`]])}
      ${boxes.length ? `<div class="ivm4 n${boxes.length}">${boxes.map(([t, h]) => `<section><h4>${t}</h4>${h}</section>`).join('')}</div>` : ''}
      ${table ? sec(`응답 ${N0(ans.length)}건`, table) : ''}
      ${(iv.caveats || []).length ? sec('해석 주의', `<ul class="rd4">${iv.caveats.map(c => `<li>${esc(c)}</li>`).join('')}</ul>`) : ''}
      ${notes([iv.data_basis === 'SYNTHETIC_PERSONAS_MINIMAL_PROGRAM' && '일반 합성 인물과 최소한의 프로그램 조건으로 생성했습니다. LG 구성비·실제 설문 응답·시설별 근거는 사용하지 않았습니다.', '관람객 수 예측에는 반영하지 않습니다.', '언제 가겠다는 응답은 요일 판단에 쓰지 않아 표시하지 않습니다.'])}`, '<span class="tag4 vio">AI 생성 · 가상 응답</span>']; },
  target: () => { const t = V.blk('simulation.target_audience'), w = t.visitor_weighted;
    return ['TARGET', '목표층 예상 인원', `
    ${kpis([['목표층', esc(t.label || '—')], nz(t.share_pct) && ['전체 예상 관람객 중', pctTxt(t.share_pct), '보정 전 구성비'], nz(t.with_program) && ['프로그램 포함', `${fmtN(t.with_program)}명`, '보정 전', 'hot']])}
    ${sec('프로그램 포함·미포함', `${pairbar([{ l: '보정 전', a: t.with_program, b: t.baseline }, ...(w ? [{ l: '관람 성향 보정 후', a: w.with_program, b: w.baseline }] : [])], v => `${fmtN(v)}명`)}${legend([['a', '프로그램 포함'], ['b', '미포함']])}`)}
    ${sec('기준별 비교', tbl(['구분', '보정 전 (이 카드)', ...(w ? ['관람 성향 보정 후 (관객 카드)'] : [])], [
      ['전체 예상 관람객 중 비중', pctTxt(t.share_pct), ...(w ? [pctTxt(w.share_pct)] : [])],
      ['프로그램 미포함', nz(t.baseline) ? `${fmtN(t.baseline)}명` : '—', ...(w ? [nz(w.baseline) ? `${fmtN(w.baseline)}명` : '—'] : [])],
      ['프로그램 포함', nz(t.with_program) ? `<b>${fmtN(t.with_program)}명</b>` : '—', ...(w ? [nz(w.with_program) ? `${fmtN(w.with_program)}명` : '—'] : [])]]))}
    ${notes(["'보정 전'은 LG U+ 체류 구성비를 그대로 적용한 AI 참고 추정이고, 관객 카드의 목표층 값은 관람 성향을 보정한 구성비를 적용한 값입니다. 두 값은 기준이 달라 서로 다를 수 있습니다.", '공식 목표층 실측이나 검증된 인과효과가 아니며, 구성비의 불확실성은 포함되지 않습니다.'])}`, UNV]; },
  decision: () => { const dc = V.blk('decision_card'), src = [['simulator', '시뮬레이터'], ['lg', 'LG U+'], ['interview', '가상인터뷰']];
    const nb = b => dc.rows.filter(r => r.basis === b).length;
    return ['DECISION', 'AI 종합 판단', `${kpis([['질문', `${dc.rows.length}개`], nb('SIMULATOR') && ['시뮬레이터 예측 근거', `${nb('SIMULATOR')}개`], nb('LG_REFERENCE') && ['LG U+ 참고 근거', `${nb('LG_REFERENCE')}개`]])}<div class="dcd4">${dc.rows.map((r, i) => `<section><div class="q"><span>Q${i + 1}. ${esc(r.question)}</span>${dcBasis(r)}${reli(r.reliability)}</div><b>${esc(r.answer)}</b>
      <dl>${src.filter(([k]) => r[k] && r[k] !== '-').map(([k, l]) => `<div><dt>${l}</dt><dd>${esc(r[k])}</dd></div>`).join('')}</dl>
      ${(r.consistency || []).length ? `<p class="m4-n">${r.consistency.map(esc).join(' · ')}</p>` : ''}</section>`).join('')}</div>${notes([DC_NOTICE, '배지의 신뢰도 문구는 AI가 보고한 참고 표현이며 독립적으로 검증되지 않았습니다.'])}`, '<span class="tag4 vio">참고용</span>']; },
  plan: () => { const rp = RP(), cu = rp.result?.current || {}, re = rp.result?.recommended || {}; return ['RECOMMENDED', 'AI 추천 기획안', `
    ${kpis([['현재안', `${N0(cu.visitors)}명`, nz(cu.goal_probability_pct) ? `목표 확률 ${cu.goal_probability_pct}%` : `${md(R.plan?.scenario?.start_date)} ~ ${md(R.plan?.scenario?.end_date)}`],
      rp.recommended_plan && ['추천안', `${N0(re.visitors ?? re.with_program_visitors)}명`, `${nz(re.goal_probability_pct) ? `목표 확률 ${re.goal_probability_pct}% · ` : ''}${md(rp.recommended_plan.start_date)} ~ ${md(rp.recommended_plan.end_date)}${isPast(rp.recommended_plan.start_date) ? ' · 지난 날짜' : ''}`, 'hot'], rp.verdict && ['AI 판단', esc(rp.verdict)]])}
    ${nz(cu.visitors) && nz(re.visitors ?? re.with_program_visitors) ? sec('예상 관람객 비교', hbar([{ l: '현재안', v: cu.visitors, cls: 'cur' }, { l: '추천안', v: re.visitors ?? re.with_program_visitors }], v => `${fmtN(v)}명`)) : ''}
    ${rp.recommended_plan ? `<h4 class="mh4">현재안 · 추천안</h4>` + tbl(['', '기간', '운영일', '휴관', '예상 관람객', '목표 확률'], [
      ['현재안', `${md(R.plan?.scenario?.start_date)} ~ ${md(R.plan?.scenario?.end_date)}`, '—', '—', `${N0(rp.result?.current?.visitors)}명`, nz(rp.result?.current?.goal_probability_pct) ? rp.result.current.goal_probability_pct + '%' : '—'],
      ['<b>추천안</b>', `${md(rp.recommended_plan.start_date)} ~ ${md(rp.recommended_plan.end_date)}`, N0(rp.recommended_plan.operating_days), esc((rp.recommended_plan.closed_dates || []).join(', ') || '—'), `<b>${N0(rp.result?.recommended?.visitors)}명</b>`, nz(rp.result?.recommended?.goal_probability_pct) ? rp.result.recommended.goal_probability_pct + '%' : '—']]) : ''}
    ${(rp.changes || []).length ? `<h4 class="mh4">바꾸는 항목</h4>${tbl(['항목', '현재', '추천', '근거', '출처'], rp.changes.map(c => [`<b>${esc(c.item)}</b>`, esc(c.current), esc(c.recommended), esc(c.why), esc(c.source || '')]))}` : ''}
    ${(rp.optional || []).length ? `<h4 class="mh4">선택 조정</h4><ul class="rd4">${rp.optional.map(o => `<li>${esc(typeof o === 'string' ? o : `${o.item || ''} ${o.recommended || ''} ${o.why || ''}`)}</li>`).join('')}</ul>` : ''}
    ${(rp.actions || []).length ? `<h4 class="mh4">함께 할 일</h4>${tbl(['영역', '실행', '출처', '신뢰도'], rp.actions.map(a => [esc(a.area), esc(a.action), esc(a.source || ''), reli(a.reliability) || esc(a.reliability || '')]))}` : ''}
    ${notes(['AI 내부 비교 기준으로 계산한 참고안이며, 개선 효과를 독립 검증한 결과는 아닙니다.', '이 화면에서 기획안을 자동으로 바꾸지 않습니다. 추천 기간이 실제로 신청 가능한지는 따로 확인해야 합니다.', ...(rp.notes || []).map(esc)])}`, UNV]; }
};
function checksHTML() {
  const ck = V.blk('checks'); if (!ck?.items?.length) return '';
  const ord = { WARN: 0, INFO: 1, OK: 2 };
  return sec('운영 점검', `<ul class="chk4">${[...ck.items].sort((a, b) => (ord[a.level] ?? 3) - (ord[b.level] ?? 3)).map(it => { const [t, c] = LEVEL[it.level] || [it.level, 'gr']; return `<li title="${esc(it.code)}"><span class="tag4 ${c}">${esc(t === 'WARN' ? '주의' : t)}</span><b>${esc(checkTxt(it.code))}</b></li>`; }).join('')}</ul>`);
}
let lastF = null;
/* 상세 창에 필요한 블록 (없으면 '현재 미지원' 창) */
const NEED = { region: ['simulation.lgu_insights', '어디서 오나요'], segments: ['segments', '누가 오나요'], windows: ['best_windows', '다른 시기에 연다면'], duration: ['duration_options', '기간을 바꾸면'],
  weekday: ['weekday_contribution', '요일별'], explain: ['explain', '무엇이 영향을 줬나'], interview: ['interview', '가상인터뷰'], decision: ['decision_card', DC_TITLE], target: ['simulation.target_audience', '목표층 예상 인원'], plan: ['recommended_plan', 'AI 추천 기획안'], checks: ['checks', '운영 점검'] };
const hasData = id => ({ region: () => LG(), segments: () => V.blk('segments')?.all?.length || V.blk('segments')?.top?.length, windows: () => V.blk('best_windows')?.top?.length, duration: () => V.blk('duration_options')?.options?.length,
  weekday: () => V.blk('weekday_contribution')?.rows?.length, explain: () => V.blk('explain')?.drivers?.length, interview: () => V.blk('interview')?.status !== undefined ? V.blk('interview').status === 'COMPLETED' && V.blk('interview').meaningful !== false : !!V.blk('interview'), decision: () => V.blk('decision_card')?.rows?.length, target: () => V.blk('simulation.target_audience'), plan: () => RP(), checks: () => V.blk('checks')?.items?.length }[id] || (() => true))();
const AI_MODAL = ['windows', 'duration', 'weekday', 'explain', 'segments', 'target'];
function openModal(id) {
  const f = DETAIL[id]; if (!f) return;
  let k, t, body, badge = '';
  if (!hasData(id)) { const [key, title] = NEED[id] || [id, '자세히']; [k, t, body] = ['현재 미지원', title, naBody(key) + '<p class="m4-n">데이터가 제공되면 이 창에 자세한 내용이 표시됩니다.</p>']; }
  else { try { [k, t, body, badge = ''] = f(); } catch (e) { console.error(e); [k, t, body] = ['', '자세히', empty('상세 내용을 표시하지 못했습니다', '')]; } }
  /* AI 참고 분석(ai_insights) 상세 창에는 공통 '독립 검증 안 됨' 안내를 맨 위에 */
  /* AI 참고 분석: 머리의 배지 + 유의사항 첫 줄로 (본문 위 큰 안내 상자 대신) */
  if (hasData(id) && AI_MODAL.includes(id) && R.insights && !R.insights.verified) {
    if (!badge) badge = UNV;
    const li = '<li>이 분석은 AI가 보고한 참고값이며 독립적으로 검증되지 않았습니다.</li>';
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
