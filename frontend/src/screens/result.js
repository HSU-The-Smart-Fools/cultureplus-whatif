/* =========================================================
   result.js — 3. 시뮬레이션 결과 (11/26 채택 기능 기준 재구성)

   읽는 순서 = 기획 담당자가 정하는 순서
     ① 몇 명이 올까 (핵심 결과)  →  결정 포인트 4개(규모 · 붐비는 날 · 목표 · 홍보 지역) + 지역 지도
     → 언제 몰리고 기간은 얼마나 (붐비는 날·시간대 · 기간 ±2주)
     → 운영 중 조정과 이 프로그램 관람 인원 (개막 2주 실측 반영 · 참여 인원·관람 비율)
     → 관람객의 고민 (가상인터뷰) → 운영 전 확인 → 알아 둘 점
   ★ 채택 기능 블록(adopted)이 있으면 그 값으로 그린다. 없으면(그 밖의 시설) 기존 값 중 검증된 것만 그린다.
   ★ 검증에서 채택하지 않은 화면은 뺐다: 다른 시작 시기·추천 일정·요일 비교·관객 연령 구성 수치·영향 요인·목표 달성 확률(%)·자동 문장 판단표.
   ★ 숫자는 서버 값 그대로. 화면에서 계산하는 것은 막대 길이, 같은 표 안의 차이(%)뿐이다.
   ★ 모든 카드에 '이 숫자를 얼마나 믿을 수 있나'(과거 실제로 맞혀 본 결과)를 한 줄로 붙인다.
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
const N0 = v => nz(v) ? fmtN(v) : '—';
const K = v => !nz(v) ? '—' : Math.abs(v) >= 10000 ? `${(v / 10000).toFixed(Math.abs(v) >= 1e6 ? 0 : 1).replace(/\.0$/, '')}만` : fmtN(v);
const pctTxt = v => nz(v) ? `${(+v).toFixed(1).replace(/\.0$/, '')}%` : '—';
const md = s => { if (!s) return '—'; const d = parseD(s); return isNaN(d) ? '—' : `${d.getMonth() + 1}.${d.getDate()}`; };
const mdKo = s => { if (!s) return '—'; const d = parseD(s); return isNaN(d) ? '—' : `${d.getMonth() + 1}월 ${d.getDate()}일`; };
const ARW = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 17L17 7M9 7h8v8"/></svg>';
const more = (id, label = '자세히 보기') => `<button type="button" class="more4" data-m="${id}">${label}${ARW}</button>`;
/* 검증 문장에서 실험 번호(E90 등)를 지우고 쉬운 말만 남김 */
const vtxt = s => String(s || '').replace(/\s*\((?:E\d+[A-Za-z]?[·,\s]*)+\)/g, '').replace(/\s*E\d+[A-Za-z]?(?:·E\d+[A-Za-z]?)*/g, '').replace(/\s*\/\s*/g, ' · ').replace(/\s{2,}/g, ' ').trim();
const trust = s => s ? `<p class="vf4"><b>얼마나 맞았나</b>${esc(vtxt(s))}</p>` : '';

/* 이유 코드 → 쉬운 말 */
const WHY = {
  ...IN_REASON,
  BASELINE_UNAVAILABLE: '비교 예측이 제공되지 않았습니다',
  REQUEST_OPERATING_DAYS_ONLY: '운영 기간 중 문을 여는 날의 관람객만 더했습니다',
  FULL_SOURCE_WEEKS_NOT_EXACT_EVENT_DAYS: '행사 날짜만이 아니라 원천 주차 전체를 더한 값입니다',
  MOCK_ONLY: '연동 시험용 가상 수치'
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
const SEASON = m => m >= 2 && m <= 4 ? '봄' : m >= 5 && m <= 7 ? '여름' : m >= 8 && m <= 10 ? '가을' : '겨울';
const SRC = { rec: '<span class="tag4 gr">과거 관람 기록</span>', lg: '<span class="tag4 gr">LG U+ 데이터</span>', both: '<span class="tag4 gr">관람 기록 + LG U+</span>', svy: '<span class="tag4 gr">국민문화예술활동조사 × LG U+</span>' };
const GL_TAG = { 높음: 'ok', 반반: 'yl', 낮음: 'gr' };

/* ---------- 공통 ---------- */
const EMPTY_IC = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 19h16M7 15V9M12 15V5M17 15v-3"/><path d="M3 3l18 18"/></svg>';
const empty = (title, reason) => `<div class="empty-state" role="note">${EMPTY_IC}<b>${esc(title)}</b><span>${esc(reason || '')}</span></div>`;
function safe(fn, boxId, title) {
  try { fn(); }
  catch (e) { console.error('[result] ' + (title || fn.name), e); const b = boxId && document.getElementById(boxId); if (b) b.innerHTML = empty(`${title || '이 영역'}을 표시하지 못했습니다`, '결과 형식 일부를 읽지 못했습니다. 다른 결과는 그대로 확인할 수 있습니다.'); }
}
const card = (id, title, body, { right = '', cls = '', sub = '' } = {}) => `<article class="c4 ${cls}" id="${id}"><div class="c4-h"><span>${title}</span><span class="c4-r">${right}</span></div>${sub ? `<p class="c4-d">${sub}</p>` : ''}${body}</article>`;
const naBody = key => `<div class="na4box"><span class="tag4 na">이번 결과에 없음</span><span>${esc(AVAIL_KO[V.avail[key]] || (V.avail[key] ? V.avail[key] : AVAIL_KO.NOT_IN_THIS_RESULT))}</span></div>`;
const naText = t => `<div class="na4box"><span class="tag4 na">이번 결과에 없음</span><span>${esc(t)}</span></div>`;

/* =========================================================
   진입: 결과 불러오기 (P08)
   ========================================================= */
let R = null, NOTE = null, KIND = null, TM = terms(null), V = null, loadId = 0;
let HEAD_INFO = null;
export async function enterResult() {
  const my = ++loadId, id = app.simulationId || store.get()?.simulation_id;
  $('resLoad').hidden = false; $('resErr').hidden = true; $('resBody').hidden = true; $('rnav').innerHTML = '';
  syncMode();
  try {
    const raw = await getResult(id);
    if (my !== loadId) return;
    const N = normalizeResult(raw);
    if (!N.ok) {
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
  safe(renderHero, 's-sum', '핵심 결과');
  safe(renderJudge, 'judgeTop', '결정 포인트 · 지역');
  safe(renderMore, 'moreGrid', '자세히 살펴보기');
  safe(renderNote, 'limits', '알아 둘 점');
  safe(renderRail, null, '섹션 이동');
  requestAnimationFrame(fitFirstScreen);
}
function fitFirstScreen() {
  const el = document.getElementById('judgeTop'), hero = document.getElementById('s-sum');
  if (!el || !hero) return;
  el.style.minHeight = hero.style.minHeight = '';
  if (window.innerWidth < 1181 || document.getElementById('resBody')?.hidden) return;
  const top = el.getBoundingClientRect().top + window.scrollY;
  const extra = Math.min(window.innerHeight - top - 24 - el.offsetHeight, 420);
  if (extra <= 0) return;
  const h = Math.round(extra * 0.4);
  hero.style.minHeight = hero.offsetHeight + h + 'px';
  el.style.minHeight = el.offsetHeight + (extra - h) + 'px';
}
let fitT; window.addEventListener('resize', () => { clearTimeout(fitT); fitT = setTimeout(fitFirstScreen, 120); });
export function leaveResult() { loadId++; closeModal(); tipEl && tipEl.classList.remove('on'); }
function syncMode() {
  const src = $('modeTxt'), pill = $('r4Mode');
  if (src && pill) { pill.querySelector('span').textContent = src.textContent; pill.hidden = !!$('modePill')?.hidden || !src.textContent; pill.classList.toggle('real', $('modePill')?.classList.contains('real')); }
}
addEventListener('whatif:datamode', () => setTimeout(syncMode));
$('resRetry').onclick = () => enterResult();
$('resNew').onclick = () => app.newInput();
$('resAgain').onclick = () => app.newInput();
$('sideHome').onclick = e => { e.preventDefault(); app.go('intro'); };
document.querySelector('.stp4m [data-go="build"]').onclick = () => app.editInput();

/* ---------- R → 화면용 값 ---------- */
const PROVIDABLE = ['uncertainty', 'explain', 'sensitivity', 'checks', 'weekday_contribution', 'best_windows', 'duration_options'];
const EXTRA = ['goal_probability', 'segments', 'simulation.target_audience', 'simulation.lgu_insights', 'recommended_plan', 'decision_card', 'interview', 'notices', 'adopted'];
function view(R) {
  const P = R.period_summary || {}, cmp = R.comparison || {}, ins = R.insights || null, b = ins?.blocks || {};
  const avail = {};
  if (ins) Object.assign(avail, ins.availability || {});
  else [...PROVIDABLE, ...EXTRA].forEach(k => avail[k] = 'NOT_IN_THIS_RESULT');
  const has = k => !!b[k] && (avail[k] ? avail[k] === 'PROVIDED_ALLOWLISTED_FIELDS_ONLY' : true);
  const weeks = (R.weekly_predictions || []).map((w, i) => ({
    i, label: weekLabel(w.week), start: w.week?.start_date, end: w.week?.end_date, days: opDayCount(w.week),
    a: nz(w.with_program?.estimate) ? w.with_program.estimate : null
  }));
  return {
    A: nz(P.with_program_total) ? P.with_program_total : null,
    PP: nz(P.program_participants) ? P.program_participants : null,
    weeks, P,
    blk: (...ks) => { for (const k of ks) if (has(k)) return b[k]; return null; }, avail
  };
}
const G = () => V.blk('goal_probability');
const POT = () => (V.blk('checks')?.items || []).find(i => i.code === 'BLOCKBUSTER_POTENTIAL' && nz(i.scenario_participants) && nz(i.scenario_multiplier)) || null;
const LG = () => V.blk('simulation.lgu_insights', 'lgu_insights');
/* 채택 기능 블록 */
const AD = () => { const a = V.blk('adopted'); return a && a.features ? a : null; };
const AF = k => { const f = AD()?.features?.[k]; if (!f) return null; if (Array.isArray(f)) return f; return f.status && f.status !== 'OK' ? null : f; };
const AFraw = k => AD()?.features?.[k] || null;
const durOpts = () => (AF('duration_compare') || []).filter(o => nz(o.change_days));
const durVal = () => (AF('duration_compare') || []).find(o => o.validation)?.validation;
const levelOf = p => p >= 70 ? '높음' : p < 30 ? '낮음' : '반반';

/* ---------- 머리말 ---------- */
function renderHead() {
  const sc = R.plan?.scenario || {}, f = R.plan?.facility || {}, os = sc.operating_schedule || {};
  const closedW = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'].filter(d => os.days_of_week && !os.days_of_week.includes(d)).map(d => lab('days_of_week', d).replace('요일', ''));
  const closedD = (os.closed_dates || []).map(d => md(d).replace('.', '/'));
  const ops = AF('expected_visitors')?.operating_days ?? R.period_summary?.operating_day_count ?? R.plan?.operating_day_count;
  const off = [closedW.length && `매주 ${closedW.join('·')}`, ...closedD].filter(Boolean).join('·');
  $('rName').textContent = sc.program_name || '이름 없는 프로젝트';
  const ta0 = sc.target_audience, tAges = (ta0?.age_groups || []).map(x => lab('age_groups', x)).join('·'), tGen = ta0?.gender && ta0.gender !== 'ALL' ? lab('genders', ta0.gender) : '';
  const fe = sc.fee, feeT = !fe ? '' : fe.fee_type === 'FREE' ? '무료' : nz(fe.adult_fee_krw) ? `성인 ${fmtN(fe.adult_fee_krw)}원` : '';
  const gl = AF('goal_level'), g = G();
  const goalT = gl && gl.goal_basis === '입력한 목표' ? `목표 ${fmtN(gl.goal)}명` : g && nz(g.goal) ? `목표 ${fmtN(g.goal)}명` : '';
  $('rMeta').textContent = [f.name, sc.start_date && `${fmtD(parseD(sc.start_date))} ~ ${md(sc.end_date)}`, nz(ops) && `운영 ${ops}일`, off && `${off} 휴관`, (tAges || tGen) && `목표 연령대 ${[tAges, tGen].filter(Boolean).join(' ')}`, feeT && `요금 ${feeT}`, goalT].filter(Boolean).join(' · ');
  const nt = V.blk('notices');
  let chips, label;
  if (Array.isArray(nt) && nt.length) { label = '입력 해석'; chips = nt.map(x => typeof x === 'string' ? x : x.message || x.code); }
  else { label = '입력 확인'; chips = [f.name, closedD.length && `${closedD.join('·')} 휴관 반영`].filter(Boolean); }
  const notes = [];
  if (R.data_mode === 'MOCK') notes.push(`<span class="wb mock">연동 시험</span><span>Mock 결과입니다. 숫자는 계약 확인용 고정값이며 시뮬레이션 결과가 아닙니다.</span>`);
  if (R.status === 'FALLBACK') notes.push(`<span class="wb">기본 모델</span><span>선택한 모델 대신 기본 모델(${esc(R.executed_model_version)})로 계산했습니다. ${esc(why(R.fallback_reason_code))}</span>`);
  HEAD_INFO = chips.length ? { label, chips } : null;
  $('resWarn').hidden = !notes.length;
  $('resWarn').innerHTML = notes.map(n => `<p>${n}</p>`).join('');
}

/* =========================================================
   ① 핵심 결과: 몇 명이 올까 + 작년과 비교 + 목표 3단계 + 얼마나 맞았나
   ========================================================= */
function cmpBars(rows) {   /* 같은 축의 가로 막대 2~3개 (올해 계산 · 작년 실적 등) */
  const mx = Math.max(...rows.map(r => r.v || 0), 1);
  return `<div class="hb4 cmp4">${rows.filter(r => nz(r.v)).map(r => `<div class="${r.cls || ''}"><span class="l">${r.l}</span><span class="bar4"><i style="width:${r.v / mx * 100}%"></i></span><b>${K(r.v)}</b></div>`).join('')}</div>`;
}
function goalBox(level, goal, basis, val) {
  if (!level) return '';
  return `<div class="hgoal4 lv4"><div><b>목표 달성 가능성</b><span>${esc(basis)} ${N0(goal)}명 기준</span>${val ? `<small class="hgoal4-n">${esc(vtxt(val).replace(/^/, '과거에 같은 방식으로 판정했을 때 실제 달성 비율: '))}</small>` : '<small class="hgoal4-n">과거 기록으로 판정한 3단계이며, 달성을 보장하지 않습니다.</small>'}</div><span class="lv4-b ${GL_TAG[level] || 'gr'}">${esc(level)}</span></div>`;
}
function renderHero() {
  const sc = R.plan?.scenario || {}, st = sc.start_date ? parseD(sc.start_date) : null, fac = R.plan?.facility?.name || AD()?.facility || '시설';
  const ev = AF('expected_visitors');
  const ops = ev?.operating_days ?? R.period_summary?.operating_day_count ?? R.plan?.operating_day_count;
  const chips = [st && !isNaN(st) && `${SEASON(st.getMonth())} 시즌`, nz(ops) && `운영 ${ops}일`, R.data_mode === 'MOCK' && '예시 데이터'];
  let main, head, sub = '', right = '';
  if (ev && nz(ev.total)) {
    main = ev.total;
    const ly = ev.last_year_same_period, d = nz(ly) && ly > 0 ? (ev.total / ly - 1) * 100 : null;
    head = `운영 기간 동안 약 <em><span id="heroN">${fmtN(main)}</span>명</em>이<br>방문할 것으로 계산됩니다.`;
    sub = `<p class="h4-pp">${esc(ev.scope || `${fac} 전체`)} 기준 · 하루 평균 약 <b>${fmtN(ev.per_day)}명</b>${nz(d) ? ` · 작년 같은 기간보다 <b>${pct1(d)}</b>` : ''}</p>`;
    const pp = AF('program_participants');
    if (pp) sub += `<p class="h4-line">이 프로그램을 볼 인원은 약 <b>${fmtN(pp.point)}명</b> (보통 ${fmtN(pp.range80[0])} ~ ${fmtN(pp.range80[1])}명)${pp.evidence_level === '참고' ? ' <span class="tag4 yl">참고</span>' : ''}</p>`;
    const gl = AF('goal_level');
    right = `<div class="hr4-k">작년 같은 기간과 비교</div>${cmpBars([{ l: '올해 계산', v: ev.total, cls: 'hot' }, { l: '작년 같은 기간 실적', v: ly }])}${trust(ev.validation)}`
      + (gl ? `<hr>${goalBox(gl.level, gl.goal, gl.goal_basis, gl.validation)}` : '');
  } else {   /* 채택 기능 블록이 없는 시설: 기존 값 중 검증된 것만 */
    const { A, PP } = V, two = nz(PP) && nz(A) && Math.round(PP) !== Math.round(A);
    main = nz(PP) ? PP : A;
    head = !nz(main) ? '예상 관람객을<br>받지 못했습니다.'
      : nz(PP) ? `이 전시는 약 <em><span id="heroN">${fmtN(main)}</span>명</em>이<br>관람할 것으로 계산됩니다.`
      : `운영 기간 동안 약 <em><span id="heroN">${fmtN(main)}</span>명</em>이<br>방문할 것으로 계산됩니다.`;
    sub = two ? `<p class="h4-pp">같은 기간 ${esc(fac)} 전체 방문객은 <b>약 ${fmtN(A)}명</b>입니다.</p>` : '';
    const g = G();
    right = `<div class="hr4-k">주차별 흐름</div>${weeklySVG(V.weeks, true)}` + (g && nz(g.probability_pct) ? `<hr>${goalBox(levelOf(g.probability_pct), g.goal, String(g.what || '방문객').replace(/^목표\s+/, ''), null)}` : '');
  }
  const pot = POT() ? `<p class="h4-pp2"><span class="tag4 vio">흥행 시</span>비슷한 성격의 과거 전시는 예상보다 크게 모인 경우가 많았습니다. 크게 흥행하면 이 전시 관람객이 최대 약 <b>${fmtN(POT().scenario_participants)}명</b>까지 늘 수 있습니다</p>` : '';
  $('s-sum').innerHTML = `<div class="h4-l"><div class="hchips4">${chips.filter(Boolean).map(c => `<span class="hchip4">${esc(c)}</span>`).join('')}</div>
      <h1 id="heroH">${head}</h1>${sub}${pot}${more('total')}</div>
    <div class="h4-r">${right}</div>`;
  if (nz(main) && !reduce) { const el = $('heroN'); if (el) { const t0 = performance.now(); const stp = t => { const k = Math.min(1, (t - t0) / 1400); el.textContent = fmtN(main * (1 - Math.pow(1 - k, 3))); if (k < 1) requestAnimationFrame(stp); }; requestAnimationFrame(stp); } }
}

/* =========================================================
   결정 포인트 4개 (규모 · 붐비는 날 · 목표 · 홍보 지역) + 지역 지도
   문장은 화면이 서버 숫자로 조립하는 고정 문장(자동 생성 문장 없음)
   ========================================================= */
function renderJudge() {
  $('judgeTop').innerHTML = `<div class="jl4">${AD() ? pointsCard() : weekCard()}</div><div class="jr4">${AD() ? regionCardA() : regionCard()}</div>`;
}
function pointsCard() {
  const ev = AF('expected_visitors'), bd = AF('busy_days'), gl = AF('goal_level'), pr = AF('promotion_districts');
  const rows = [];
  if (ev) { const ly = ev.last_year_same_period, d = nz(ly) && ly > 0 ? (ev.total / ly - 1) * 100 : null;
    rows.push(['몇 명이 올까요?', `약 ${fmtN(ev.total)}명${nz(d) ? ` · 작년 같은 기간보다 ${pct1(d)}` : ''}`, SRC.rec, 'total']); }
  if (bd?.top_days?.length) { const t = bd.top_days.slice(0, 2).map(x => `${mdKo(x.date)}(${x.weekday})`).join(', ');
    const ts = bd.timeslot_by_weekday || [], wk = ts.find(r => r.weekday === '화'), we = ts.find(r => r.weekday === '토');
    rows.push(['언제 가장 붐빌까요?', `${t} 등 ${bd.top_days.length}일${wk && we ? ` · 평일은 ${wk.peak.replace(/\(.*\)/, '')}, 주말은 ${we.peak.replace(/\(.*\)/, '')}에 몰림` : ''}`, SRC.both, 'busy']); }
  if (gl) rows.push(['목표는 현실적일까요?', `${gl.goal_basis === '입력한 목표' ? '목표' : '작년 실적'} ${fmtN(gl.goal)}명 기준 달성 가능성 ${gl.level}`, SRC.rec, 'goal']);
  if (pr) rows.push(['어디에 먼저 알릴까요?', pr.priority_districts?.length ? `${pr.priority_districts.slice(0, 3).map(d => d.district).join('·')} — 거리·인구로 보면 더 와야 하는데 덜 오는 구` : '기대보다 눈에 띄게 덜 오는 구가 없습니다', SRC.lg, 'region']);
  if (!rows.length) return card('c-pt', '한눈에 보는 결정 포인트', naText('채택 기능 결과가 없습니다.'));
  return card('c-pt', '한눈에 보는 결정 포인트', `<ol class="dc4 n${rows.length}">${rows.map(([q, a, s, m], i) => `<li><span class="q">Q${i + 1}. ${q}</span><b><span>${hl(a)}</span></b><span class="src">${s}${more(m, '근거')}</span></li>`).join('')}</ol>`,
    { cls: 'dc4c', sub: '기획 단계에서 먼저 정할 네 가지와 그 근거입니다' });
}
const hl = t => esc(t).replace(/[+\-−]?\d[\d,.]*\s?(?:%p|%|월|일|명|배)?/g, m => `<em>${m}</em>`);

/* ---------- 주차별 흐름 (채택 블록이 없는 시설) ---------- */
const weekCard = () => card('c-week', '주차별 관람객', weeklySVG(V.weeks, true), { right: more('weekly'), sub: '운영 기간 중 주마다 예상되는 시설 전체 방문객' });
function weeklySVG(W, compact) {
  const pts = W.filter(w => nz(w.a));
  if (!pts.length) return empty('주차별 예측이 없습니다', '');
  const w = compact ? 400 : 560, h = compact ? 230 : 260, L = 16, Rr = 16, T = 30, Bm = 30, n = W.length;
  const max = Math.max(...W.map(x => x.a ?? 0)) * 1.12 || 1, min = compact ? Math.min(...pts.map(x => x.a)) * 0.6 : 0;
  const X = i => n === 1 ? w / 2 : L + i * (w - L - Rr) / (n - 1), Y = v => T + (h - T - Bm) * (1 - (v - min) / (max - min || 1));
  const la = W.map((x, i) => nz(x.a) ? `${X(i).toFixed(1)},${Y(x.a).toFixed(1)}` : null).filter(Boolean);
  let g = '';
  [0.33, 0.66, 1].forEach(t => g += `<line x1="${L}" x2="${w - Rr}" y1="${T + (h - T - Bm) * (1 - t)}" y2="${T + (h - T - Bm) * (1 - t)}" stroke="#F3F2F6"/>`);
  if (n > 1 && la.length > 1) g += `<polygon points="${X(0)},${h - Bm} ${la.join(' ')} ${X(n - 1)},${h - Bm}" fill="rgba(230,0,126,.06)"/>`;
  if (la.length > 1) g += `<polyline points="${la.join(' ')}" fill="none" stroke="#E6007E" stroke-width="${compact ? 3 : 2.5}" stroke-linejoin="round"/>`;
  W.forEach((x, i) => { if (nz(x.a) && (!compact || n === 1)) g += `<circle cx="${X(i)}" cy="${Y(x.a)}" r="4" fill="#fff" stroke="#E6007E" stroke-width="2.5"><title>${x.label} ${fmtN(x.a)}명</title></circle>`; });
  const step = Math.ceil(n / 8);
  W.forEach((x, i) => { if ((i % step === 0 && (i === n - 1 || n - 1 - i >= step)) || i === n - 1) g += `<text x="${X(i)}" y="${h - 8}" font-size="11.5" fill="#94A3B8" text-anchor="${i === 0 && n > 1 ? 'start' : i === n - 1 && n > 1 ? 'end' : 'middle'}">${i + 1}주</text>`; });
  return `<svg viewBox="0 0 ${w} ${h}" width="100%" role="img" aria-label="주차별 예상 관람객: ${W.map(x => `${x.label} ${nz(x.a) ? fmtN(x.a) : '없음'}명`).join(', ')}">${g}</svg>`;
}
/* 채택 블록의 주별 값 → weeklySVG 형식 */
const adWeeks = () => (AF('expected_visitors')?.weekly || []).map((w, i) => ({ i, label: `${i + 1}주`, start: w.week_start, a: w.visitors }));

/* ---------- 서울 점 지도 ---------- */
const inPoly = (x, y, P) => { let c = false; for (let i = 0, j = P.length - 1; i < P.length; j = i++) { const [xi, yi] = P[i], [xj, yj] = P[j]; if ((yi > y) !== (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) c = !c; } return c; };
const GU_LIST = Object.entries(SEOUL_GU);
const guAt = (lon, lat) => { for (const [k, rings] of GU_LIST) if (rings.some(r => inPoly(lon, lat, r))) return k; return null; };
const GU_CENTER = Object.fromEntries(GU_LIST.map(([k, rings]) => { const r = rings.reduce((a, b) => a.length > b.length ? a : b); let x = 0, y = 0; r.forEach(([a, b2]) => { x += a; y += b2; }); return [k, [x / r.length, y / r.length]]; }));
let MAP_DOTS = null;
function mapDots(W, H, step) {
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
const distName = d => { const m = String(d || '').match(/^(.*?)\((.*)\)$/); return m ? [m[1], '지역 불명'] : [String(d || ''), '']; };
const isSeoulGu = d => !!SEOUL_GU[d];
const shareCol = (v, mx) => `rgba(230,0,126,${(0.3 + 0.7 * v / (mx || 1)).toFixed(2)})`;
function seoulMap(list, gaps, mx) {
  const W = 300, H = 250, { dots, P } = mapDots(W, H, 5.2);
  const seoul = list.filter(d => d.seoul), share = new Map(seoul.map(d => [d.district, d.share_pct]));
  const gap = new Set(gaps.filter(g => isSeoulGu(g.district)).map(g => g.district));
  const dd = dots.map(([x, y, g]) => { const v = share.get(g); const fill = gap.has(g) ? '#F5B544' : nz(v) ? shareCol(v, mx) : '#DCDAE3'; return `<circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="${nz(v) || gap.has(g) ? 2 : 1.6}" fill="${fill}"/>`; }).join('');
  const pins = seoul.map(d => { const [x, y] = P(...GU_CENTER[d.district]); return `<g><circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="8.5" fill="#fff" stroke="#E6007E" stroke-width="2"/><text x="${x.toFixed(1)}" y="${(y + 3.6).toFixed(1)}" font-size="10" font-weight="800" fill="#B8006A" text-anchor="middle">${d.rank}</text><title>${d.rank}위 ${d.district} ${pctTxt(d.share_pct)}</title></g>`; }).join('');
  return `<svg viewBox="0 0 ${W} ${H}" width="100%" role="img" aria-label="서울 구별 거주 비율 지도: ${seoul.map(d => `${d.rank}위 ${d.district} ${pctTxt(d.share_pct)}`).join(', ') || '서울 구 없음'}">${dd}${pins}</svg>`;
}
/* 채택 블록: ⑨ 지역별 분포 + ⑧ 홍보 우선 지역을 한 지도에 */
function regionCardA() {
  const dist = AF('region_distribution'), pr = AF('promotion_districts');
  const sub = '관람객이 어디에 사는지, 거리·인구로 보면 더 와야 하는데 덜 오는 구는 어디인지';
  if (!dist && !pr) { const w = AFraw('region_distribution'); return card('c-reg', '어디서 오고, 어디에 더 알릴까요?', naText(w?.reason_code === 'WITHHELD_CONFIDENTIAL_OR_MIXED_PROVENANCE' ? 'LG U+ 데이터 공개 승인 전이라 보류 중입니다.' : 'LG U+ 거주지 자료가 없습니다.'), { sub }); }
  const top = (dist?.top_regions || []).slice(0, 5).map((d, i) => ({ district: d.region, share_pct: d.pct, rank: i + 1, seoul: isSeoulGu(d.region) }));
  const gaps = (pr?.priority_districts || []).map(d => ({ district: d.district }));
  const mx = Math.max(...top.filter(d => d.seoul).map(d => d.share_pct || 0), 1), mxAll = Math.max(...top.map(d => d.share_pct || 0), 1);
  const rows = top.map(d => `<li class="${d.seoul ? '' : 'out'}"><span class="rk">${d.rank}</span><span class="nm">${esc(d.district)}${d.seoul ? '' : '<em>서울 외</em>'}</span><b>${pctTxt(d.share_pct)}</b><i style="width:${(d.share_pct || 0) / mxAll * 100}%;${d.seoul ? `background:${shareCol(d.share_pct || 0, mx)}` : ''}"></i></li>`).join('');
  const split = dist ? `<p class="rg4-s">서울 거주 <b>${pctTxt(dist.seoul_pct)}</b> · 서울 밖 <b>${pctTxt(dist.outside_seoul_pct)}</b>${dist.evidence_level && dist.evidence_level !== '검증' ? ` <span class="tag4 yl">LG 기준 값</span>` : ''}</p>` : '';
  return card('c-reg', '어디서 오고, 어디에 더 알릴까요?', `${split}<div class="reg4">${seoulMap(top, gaps, mx)}<ul class="rb4">${rows}</ul></div>
      <div class="rg4-lg"><span><i class="h"></i>많이 사는 지역 (숫자는 순위)</span>${gaps.length ? `<span><i class="g"></i>홍보 우선 지역 · ${gaps.slice(0, 3).map(g => esc(g.district)).join('·')}</span>` : ''}${top.some(d => !d.seoul) ? '<span><i class="o"></i>서울 밖 지역은 목록에만 표시</span>' : ''}</div>`,
    { right: SRC.lg + more('region'), sub });
}
/* 기존 지역 카드 (채택 블록이 없는 시설) */
function regionCard() {
  const lg = LG();
  if (!lg) return card('c-reg', '관람객 거주 지역', naBody('simulation.lgu_insights'));
  const c = lg.catchment || {}, top = c.top_districts || [];
  const list = top.slice(0, 5).map((d, i) => ({ ...d, rank: i + 1, seoul: isSeoulGu(d.district) }));
  const mx = Math.max(...list.filter(d => d.seoul).map(d => d.share_pct || 0), 1), mxAll = Math.max(...list.map(d => d.share_pct || 0), 1);
  const rows = list.map(d => { const [nm, note] = distName(d.district);
    return `<li class="${d.seoul ? '' : 'out'}"><span class="rk">${d.rank}</span><span class="nm">${esc(nm)}${d.seoul ? '' : `<em>${note || '서울 외'}</em>`}</span><b>${pctTxt(d.share_pct)}</b><i style="width:${(d.share_pct || 0) / mxAll * 100}%;${d.seoul ? `background:${shareCol(d.share_pct || 0, mx)}` : ''}"></i></li>`; }).join('');
  const split = nz(c.seoul_share_pct) ? `<p class="rg4-s">서울 거주 <b>${pctTxt(c.seoul_share_pct)}</b>${nz(c.outside_seoul_share_pct) ? ` · 서울 밖 <b>${pctTxt(c.outside_seoul_share_pct)}</b>` : ''}</p>` : '';
  return card('c-reg', '관람객 거주 지역', `${split}<div class="reg4">${top.some(d => isSeoulGu(d.district)) ? seoulMap(list, [], mx) : `<div class="reg4-none">서울 자치구 자료가 없어 지도를 표시하지 않습니다</div>`}<ul class="rb4">${rows}</ul></div>`,
    { right: SRC.lg, sub: '관람객이 어디에 사는지 (LG U+ 2025)' });
}

/* =========================================================
   자세히 살펴보기
   ========================================================= */
const grp = (t, d) => ['w12', `<div class="grp4"><h3>${t}</h3><p>${d}</p></div>`];
function renderMore() {
  const cells = AD() ? [
    grp('언제 몰리고, 기간은 얼마나 잡을까요?', '붐비는 날과 시간대에 맞춰 인력·안전을 준비하고, 운영 기간을 2주 늘리거나 줄였을 때 관람객 변화를 봅니다'),
    ['w7', busyCard()], ['w5', durationCardA()],
    grp('열린 뒤에는 어떻게 조정할까요?', '개막 2주 실측으로 기간 전체 예상을 고치고, 이 프로그램을 볼 인원과 관람 비율을 확인합니다'),
    ['w6', updateCard()], ['w6', programCard()],
    grp('관람객은 무엇을 고민할까요?', '숫자로는 알 수 없는 "왜 망설이는지, 무엇이 바뀌면 오는지"를 봅니다. 홍보 문구와 운영 방식을 정할 때 참고합니다'),
    ['w12', interviewCard()],
    grp('운영 전에 확인할 것', '같은 기간 일정·공휴일·혼잡처럼 숫자 밖에서 결과를 바꿀 수 있는 점'),
    ['w12', checksCard()]
  ] : [
    grp('기간은 얼마나 잡을까요?', '운영 기간을 늘리거나 줄였을 때 시설 전체 방문객 변화'),
    ['w12', durationCard()],
    grp('관람객은 무엇을 고민할까요?', '숫자로는 알 수 없는 "왜 망설이는지, 무엇이 바뀌면 오는지"를 봅니다'),
    ['w12', interviewCard()],
    grp('운영 전에 확인할 것', '같은 기간 일정·공휴일·혼잡처럼 숫자 밖에서 결과를 바꿀 수 있는 점'),
    ['w12', checksCard()]
  ];
  $('moreGrid').innerHTML = cells.map(([w, h]) => `<div class="${w}">${h}</div>`).join('');
}

/* ---------- ② 붐비는 날 + 요일별 시간대 ---------- */
const SLOT_ORDER = ['오전(9~12시)', '점심 무렵(12~15시)', '늦은 오후(15~18시)', '저녁(18~21시)'];
function slotTable(ts) {
  if (!ts?.length) return '';
  const mx = Math.max(...ts.flatMap(r => SLOT_ORDER.map(s => r.shares_pct?.[s] || 0)), 1);
  return `<div class="t4wrap"><table class="t4 ts4"><thead><tr><th></th>${SLOT_ORDER.map(s => `<th>${s.replace(/\((.*)\)/, '<small>$1</small>')}</th>`).join('')}</tr></thead><tbody>${ts.map(r => `<tr><th>${esc(r.weekday)}</th>${SLOT_ORDER.map(s => { const v = r.shares_pct?.[s] || 0; return `<td style="background:rgba(230,0,126,${(0.06 + 0.6 * v / mx).toFixed(2)});color:${v / mx > 0.55 ? '#fff' : '#0F172A'}"${s === r.peak ? ' class="pk"' : ''}>${v}%</td>`; }).join('')}</tr>`).join('')}</tbody></table></div>`;
}
function busyCard() {
  const bd = AF('busy_days'), sub = '안내 인력·안전 관리·예약제를 언제 강화할지';
  if (!bd) { const w = AFraw('busy_days'); return card('c-busy', '언제 가장 붐빌까요?', naText(w?.reason_code === 'WITHHELD_CONFIDENTIAL_OR_MIXED_PROVENANCE' ? 'LG U+ 데이터 공개 승인 전이라 보류 중입니다.' : 'LG U+ 요일 자료가 없습니다.'), { sub }); }
  const days = bd.top_days || [];
  return card('c-busy', '언제 가장 붐빌까요?', `<p class="c4-t">기간 중 가장 붐빌 날 <em>${days.length}일</em></p>
    <div class="bd4">${days.map(d => `<span class="${d.weekday === '토' || d.weekday === '일' || d.holiday ? 'we' : ''}">${md(d.date)} <b>${esc(d.weekday)}</b>${d.holiday ? '<small>공휴일</small>' : ''}</span>`).join('')}</div>
    ${bd.timeslot_by_weekday?.length ? `<p class="c4-s">요일별로 몰리는 시간대</p>${slotTable(bd.timeslot_by_weekday)}` : ''}
    ${trust(bd.validation)}`, { right: SRC.both + more('busy'), sub });
}

/* ---------- ③ 기간 ±2주 ---------- */
function durationCardA() {
  const ev = AF('expected_visitors'), opts = durOpts(), sub = '시작일은 그대로 두고 종료일만 2주 앞당기거나 늦췄을 때';
  if (!ev || !opts.length) return card('c-dur', '운영 기간을 2주 바꾸면', naText('기간 비교 결과가 없습니다.'), { sub });
  const rows = [...opts.filter(o => o.change_days < 0), { cur: true, total: ev.total, per_day: ev.per_day }, ...opts.filter(o => o.change_days > 0)];
  const max = Math.max(...rows.map(r => r.total || 0)) || 1, plus = opts.find(o => o.change_days > 0);
  const eff = plus && nz(plus.per_day) && nz(ev.per_day) ? (plus.per_day < ev.per_day ? '늘린 2주는 지금보다 하루 관람객이 적어 효율이 조금 떨어집니다' : '늘린 2주도 지금만큼 관람객이 들어 효율이 유지됩니다') : '';
  const lbl = r => r.cur ? '지금' : `${r.change_days > 0 ? '+' : '−'}${Math.abs(r.change_days) / 7}주`;
  return card('c-dur', '운영 기간을 2주 바꾸면', `${plus ? `<p class="c4-t">2주 늘리면 <em>${pct1(plus.change_pct)}</em> <small>약 ${K(plus.total - ev.total)}명 더</small></p>` : ''}
    <div class="du4"><div class="du4h"><span>운영 기간</span><span>시설 전체 방문객</span><span></span><span>지금 대비</span></div>
    ${rows.map(r => `<div class="${r.cur ? 'cur' : ''}"><span class="k"><b>${lbl(r)}</b><small>하루 ${K(r.per_day)}명</small></span><span class="bar4"><i style="width:${(r.total || 0) / max * 100}%"></i></span><b class="v">${K(r.total)}</b><em class="${r.cur ? '' : r.change_pct >= 0 ? 'up' : 'dn'}">${r.cur ? '기준' : pct1(r.change_pct)}</em></div>`).join('')}</div>
    ${eff ? `<p class="c4-f">${eff}</p>` : ''}${trust(durVal())}`, { right: SRC.rec + more('duration'), sub });
}
/* 기존 기간 카드 (채택 블록이 없는 시설): 달성 확률(%)은 표시하지 않음 */
function durationCard() {
  const du = V.blk('duration_options');
  if (!du?.options?.length) return card('c-dur', '운영 기간을 바꾼다면', naBody('duration_options'));
  const cur = du.current || {}, opts = [...du.options].sort((a, b) => a.change_days - b.change_days);
  const rows = [...opts.filter(o => o.change_days < 0), { cur: true, ...cur }, ...opts.filter(o => o.change_days > 0)];
  const max = Math.max(...rows.map(r => r.visitors || 0)) || 1;
  const lbl = r => r.cur ? '지금' : r.change_days % 7 === 0 ? `${r.change_days > 0 ? '+' : '−'}${Math.abs(r.change_days) / 7}주` : `${r.change_days > 0 ? '+' : '−'}${Math.abs(r.change_days)}일`;
  return card('c-dur', '운영 기간을 바꾼다면', `<div class="du4"><div class="du4h"><span>운영 기간</span><span>시설 전체 방문객</span><span></span><span>지금 대비</span></div>
    ${rows.map(r => `<div class="${r.cur ? 'cur' : ''}"><span class="k"><b>${lbl(r)}</b><small>${md(r.end_date)} 종료</small></span><span class="bar4"><i style="width:${(r.visitors || 0) / max * 100}%"></i></span><b class="v">${K(r.visitors)}</b><em class="${r.cur ? '' : r.change_pct >= 0 ? 'up' : 'dn'}">${r.cur ? '기준' : nz(r.change_pct) ? pct1(r.change_pct) : '—'}</em></div>`).join('')}</div>`,
    { right: SRC.rec, sub: '시작일은 그대로 두고 종료일을 앞당기거나 늦췄을 때' });
}

/* ---------- ⑦ 운영 중 갱신 ---------- */
function updateCard() {
  const u = AFraw('in_season_update'), sub = '개막 후 2주 동안의 실제 관람객으로 기간 전체 예상을 다시 계산합니다';
  if (!u) return card('c-upd', '열린 뒤 2주가 지나면', naText('운영 중 갱신 정보가 없습니다.'), { sub });
  if (u.status !== 'OK') return card('c-upd', '열린 뒤 2주가 지나면', `<p class="c4-t">${u.status === 'NOT_APPLICABLE' ? '기간이 3주보다 짧아 갱신하지 않습니다' : '개막 후 실측을 기다리는 중입니다'}</p>
    <p class="c4-f">개막하고 2주 동안의 일별 관람객을 넣으면, 남은 기간 예상을 실제 흐름에 맞춰 고칩니다. 목표·인력 계획을 중간에 조정할 때 씁니다.</p>${trust(u.validation)}`, { sub });
  const rows = [{ l: '개막 전 계산', v: u.prior_total }, { l: '2주 실측 반영', v: u.updated_total, cls: 'hot' }];
  if (nz(u.actual_total)) rows.push({ l: '실제 결과', v: u.actual_total });
  const err = (a, b) => nz(a) && nz(b) && b > 0 ? Math.abs(a / b - 1) * 100 : null;
  const e0 = err(u.prior_total, u.actual_total), e1 = err(u.updated_total, u.actual_total);
  return card('c-upd', '열린 뒤 2주가 지나면', `<p class="c4-t">기간 전체 예상 <em>${K(u.prior_total)} → ${K(u.updated_total)}명</em></p>
    ${cmpBars(rows)}
    <p class="c4-f">${u.source === '과거 기간 실측 재생(시연용)' ? `이미 지난 기간이라 실제 기록으로 다시 재생했습니다.${nz(e0) && nz(e1) ? ` 실제와의 차이가 ${e0.toFixed(0)}%에서 ${e1.toFixed(0)}%로 줄었습니다.` : ''}` : `개막 후 2주 실측 ${fmtN(u.observed_14d)}명을 반영했습니다.`}</p>${trust(u.validation)}`, { right: SRC.rec, sub });
}

/* ---------- ④ 참여 인원 + ⑤ 관람 비율 ---------- */
function programCard() {
  const pp = AF('program_participants'), ra = AF('attendance_ratio'), raw = AFraw('program_participants'), sub = '시설 전체가 아니라 이 프로그램을 볼 사람 수 (목표 인원·공간 운영 기준)';
  if (!pp) return card('c-prog', '이 프로그램을 볼 인원', naText(raw?.reason ? '새 기획안은 프로그램 모델을 다시 학습하는 환경에서 계산합니다. 지금은 등록된 과거 프로그램만 계산됩니다.' : '참여 인원 결과가 없습니다.'), { sub });
  const [lo, hi] = pp.range80 || [], mx = hi * 1.08 || 1, X = v => v / mx * 100;
  const bar = nz(lo) && nz(hi) ? `<div class="rgm4"><div class="cur"><span class="l">예상 범위</span><span class="t"><i style="left:${X(lo)}%;width:${X(hi) - X(lo)}%"></i><u style="left:${X(pp.point)}%"></u></span><b>${fmtN(lo)} ~ ${fmtN(hi)}명<small>예상 ${fmtN(pp.point)}명</small></b></div></div>` : '';
  const ratio = ra && nz(ra.pct) ? `<p class="c4-f"><b>${esc(ra.kind.replace(/\(.*\)/, ''))}</b> 약 ${pctTxt(ra.pct)}${ra.evidence_level === '참고' ? ' <span class="tag4 yl">참고</span>' : ''}</p>` : '';
  return card('c-prog', '이 프로그램을 볼 인원', `<p class="c4-t">약 <em>${fmtN(pp.point)}명</em> <small>${esc(pp.unit)} ${pp.n_units}${pp.unit === '공연 회차' ? '회' : '일'} · 한 번에 약 ${fmtN(pp.per_unit)}명</small></p>${bar}
    <p class="c4-f">10번 중 8번은 이 범위 안에 들도록 계산했습니다.</p>${ratio}${trust(pp.validation)}`,
    { right: (pp.evidence_level === '참고' ? '<span class="tag4 yl">참고</span>' : SRC.rec) + more('program'), sub });
}

/* ---------- 가상인터뷰 (v3가 있으면 v3, 없으면 기존 인터뷰의 검증된 부분만) ---------- */
const IV_DISC = '관람객 유형별 가상 인물이 이 기획안을 보고 답한 내용으로, 실제 이용자를 대상으로 실시한 설문조사가 아닙니다. 관람객 수 계산에는 쓰이지 않습니다.';
const IV_REASON = { NOT_REQUESTED: '가상인터뷰를 사용하지 않았습니다.', NOT_ENABLED: '이번 실행에서는 새 가상인터뷰를 켜지 않았습니다.', LLM_NOT_CONFIGURED: '언어 모델이 연결되지 않아 가상인터뷰를 사용할 수 없습니다.', MOCK_PROVIDER: '시험용 응답이라 공개하지 않습니다.', INTERVIEW_TIMEOUT: '인터뷰 제한 시간을 넘었습니다. 방문객 계산은 정상 완료됐습니다.', PROVIDER_UNAVAILABLE: '인터뷰 서버를 사용할 수 없습니다. 방문객 계산은 정상 완료됐습니다.', AUTH_FAILED: '인터뷰 API 인증에 실패했습니다.', BILLING_LIMIT: '인터뷰 API 사용 한도에 도달했습니다.', RATE_LIMIT: '요청이 몰려 잠시 사용할 수 없습니다.', PROVIDER_SERVER_ERROR: '인터뷰 API 서버 오류입니다.', INTERVIEW_COUNT_MISMATCH: '응답 인원 확인에 실패해 공개하지 않습니다.', INVALID_INTERVIEW_RESULT: '응답 확인에 실패해 공개하지 않습니다.', BUDGET_LIMIT: '시연의 영속 호출·예상 비용 한도에 도달했습니다.', BUDGET_UNAVAILABLE: '호출 장부를 확인할 수 없어 사용하지 않았습니다.', INTERVIEW_ALREADY_DISPATCHED: '중복 과금 방지를 위해 같은 작업의 인터뷰를 다시 요청하지 않았습니다.', INTERVIEW_REQUEST_CONFLICT: '요청 내용이 달라 호출을 막았습니다.', INTERVIEW_BUSY: '다른 인터뷰가 처리 중이라 보류했습니다.', INTERVIEW_QUALITY_REJECTED: '반복이나 확인되지 않은 단정이 있어 공개하지 않습니다.' };
const ivPairs = o => Array.isArray(o) ? o.map(x => [x.label ?? x.value ?? x.key, x.pct ?? x.share_pct]) : Object.entries(o || {});
const hbars = list => { const mx = Math.max(...list.map(b => b[1]), 1); return `<div class="hb4 v">${list.map(([l, v]) => `<div><span class="l">${esc(l)}</span><span class="bar4"><i style="width:${v / mx * 100}%"></i></span><b>${pctTxt(v)}</b></div>`).join('')}</div>`; };
const top4 = o => ivPairs(o).filter(([l, v]) => nz(v) && l !== '없음').sort((a, b) => b[1] - a[1]).slice(0, 4);
const AV = '<span class="av" aria-hidden="true"><svg viewBox="0 0 24 24"><circle cx="12" cy="9" r="3.6"/><path d="M5 20c.8-3.6 3.6-5.6 7-5.6s6.2 2 7 5.6"/></svg></span>';
const bubble = q => `<figure class="ivq4">${AV}<div><blockquote>${esc(q.text)}</blockquote>${q.change ? `<p class="ivc4"><b>이렇게 바뀌면 간다</b>${esc(q.change)}</p>` : ''}<figcaption>${(q.tags || []).map(t => `<span class="ivt4">${esc(t)}</span>`).join('')}${q.who ? `<small>${esc(q.who)}</small>` : ''}</figcaption></div></figure>`;
const IV3 = () => { const v = AD()?.interview_v3; return v && v.status === 'COMPLETED' ? v : null; };
function interviewCard() {
  const tagIV = '<span class="tag4 vio" title="실제 설문이 아닌 가상 인물의 응답">가상 응답</span>';
  const ivSub = '관람객 유형별 가상 인물에게 이 기획안을 보여 주고 물어본 반응';
  const v3 = IV3();
  if (v3) {
    const quotes = (v3.quotes || []).slice(0, 3).map(q => ({ text: q.thoughts, change: q.change, who: [q.age, q.sex, q.life].filter(Boolean).join(' · '), tags: q.slot ? [`${q.slot}에 방문`] : [] }));
    const bars = top4(v3.barriers_pct), comp = top4(v3.companions_pct);
    const basis = v3.grounded ? `비슷한 과거 프로그램 ${v3.similar_past_programs?.length || 0}개의 관람 후기 ${N0(v3.evidence_reviews)}건을 참고했습니다` : '같은 장르의 과거 프로그램이 없어 후기 없이 답했습니다';
    const stats = [bars.length && `<div><p class="c4-s">망설이는 이유 <small>${SRC.svy}</small></p>${hbars(bars)}</div>`, comp.length && `<div><p class="c4-s">누구와 오나 <small>${SRC.svy}</small></p>${hbars(comp)}</div>`].filter(Boolean);
    return card('c-iv', '관람객의 고민', `<div class="ivw4"><div class="ivq4w n${quotes.length}">${quotes.map(bubble).join('')}</div>${stats.length ? `<div class="ivst4 n${stats.length}">${stats.join('')}</div>` : ''}<p class="c4-f">${esc(basis)}. 비율(망설이는 이유·동행)은 조사 자료로 계산한 값이고, 문장만 가상 인물이 답했습니다.</p></div>`,
      { right: `${tagIV}<span class="tag4 gr">응답 ${N0(v3.n_personas)}명</span>${more('interview')}`, cls: 'soft', sub: ivSub });
  }
  const iv = V.blk('interview');
  if (!iv) return card('c-iv', '관람객의 고민', naBody('interview'), { cls: 'soft', sub: ivSub });
  if (iv.status !== 'COMPLETED' || (iv.meaningful !== undefined && iv.meaningful !== true)) {
    const reason = IV_REASON[iv.reason_code] || iv.reason || '가상인터뷰를 사용할 수 없습니다.';
    return card('c-iv', '관람객의 고민', `<div class="na4box"><span class="tag4 na">${iv.reason_code === 'NOT_REQUESTED' ? '사용 안 함' : '이번에는 없음'}</span><span>${esc(reason)}</span></div>`, { right: tagIV, cls: 'soft' });
  }
  /* 기존 인터뷰: 방문 의향·관심도 비율은 흥행 판단으로 오해될 수 있어(검증 실패) 표시하지 않고, 문장과 걸림돌·알게 되는 곳만 */
  const ans = (iv.answers || []).filter(a => a.comment), S = iv.summary || {};
  const quotes = (S.quotes?.length ? S.quotes.map(q => ({ text: typeof q === 'string' ? q : q.text || q.comment })) : ans.slice(0, 3).map(a => ({ text: a.comment, change: a.would_change_mind, tags: [a.barrier && a.barrier !== '없음' ? `망설이는 이유 · ${a.barrier}` : ''].filter(Boolean) }))).slice(0, 3);
  const bars = top4(S.barrier_pct), chans = top4(S.channel_pct);
  const stats = [bars.length && `<div><p class="c4-s">망설이는 이유</p>${hbars(bars)}</div>`, chans.length && `<div><p class="c4-s">알게 되는 곳</p>${hbars(chans)}</div>`].filter(Boolean);
  return card('c-iv', '관람객의 고민', `<div class="ivw4"><div class="ivq4w n${quotes.length}">${quotes.map(bubble).join('') || '<p class="c4-f">대표 응답 없음</p>'}</div>${stats.length ? `<div class="ivst4 n${stats.length}">${stats.join('')}</div>` : ''}</div>`,
    { right: `${tagIV}<span class="tag4 gr">응답 ${N0(iv.n_personas)}명</span>${more('interview')}`, cls: 'soft', sub: ivSub });
}

/* ---------- 운영 전 확인 ---------- */
function checksCard() {
  const ck = V.blk('checks');
  if (!ck?.items?.length) return card('c-chk', '운영 전 확인', naBody('checks'));
  const ord = { WARN: 0, INFO: 1, OK: 2 };
  return card('c-chk', '운영 전 확인', `<ul class="chk4">${[...ck.items].sort((a, b) => (ord[a.level] ?? 3) - (ord[b.level] ?? 3)).map(it => { const [t, c] = LEVEL[it.level] || [it.level, 'gr'];
    return `<li title="${esc(it.code)}"><span class="tag4 ${c}">${esc(t)}</span><b>${esc(checkTxt(it.code))}${it.code === 'BLOCKBUSTER_POTENTIAL' && nz(it.scenario_participants) ? esc(` — 크게 흥행하면 최대 약 ${fmtN(it.scenario_participants)}명`) : ''}</b></li>`; }).join('')}</ul>`,
    { sub: '숫자 밖에서 결과를 바꿀 수 있는 점입니다. 주의 항목부터 확인하세요' });
}

/* =========================================================
   알아 둘 점
   ========================================================= */
function renderNote() {
  const Lm = R.limitations || [], codes = new Set(Lm.map(l => l.code));
  const ivShown = IV3() || (V.blk('interview')?.status === 'COMPLETED' && V.blk('interview')?.meaningful !== false);
  const NOTUSED = [['TEXT_NOT_USED_IN_TOTAL', '프로젝트명·설명'], ['FEE_NOT_USED_IN_TOTAL', '요금'], ['TARGET_NOT_USED_IN_TOTAL', '목표 연령대']].filter(([c]) => codes.has(c)).map(([, t]) => t);
  const HANDLED = new Set(['NOT_CAUSAL', 'MODEL_CONDITIONAL_DIFFERENCE', 'DAILY_GRAIN_ONLY', 'TEXT_NOT_USED_IN_TOTAL', 'FEE_NOT_USED_IN_TOTAL', 'TARGET_NOT_USED_IN_TOTAL', 'INDEPENDENTLY_ROUNDED_TOTALS', 'EXECUTION_METADATA_NOT_ATTESTED', 'MODEL_VALIDATION_NOT_INDEPENDENTLY_VERIFIED', 'OFFICIAL_ATTENDANCE_NOT_CULTUREPLUS']);
  const mock = R.data_mode === 'MOCK', ad = AD();
  const items = [
    mock ? '연동 시험용 예시 데이터이며, 시뮬레이션 결과가 아닙니다.' : '과거 관람 기록과 공휴일·방학·평년 날씨로 계산한 시뮬레이션입니다. 실제 관람객 수와 다를 수 있습니다.',
    ad && '각 카드의 "얼마나 맞았나"는 2025년 기록으로 만든 계산 방식을 다른 해(2017~2024년)의 실제 기록에 적용해 본 결과입니다.',
    ad && '갑작스러운 사회적 화제나 대형 흥행작은 낮게 계산되는 경향이 있습니다.',
    ad && 'LG U+ 데이터는 2025년 1년치이며 시설·월·시간대 단위 합계입니다. 개인 정보는 포함하지 않습니다.',
    ad && '홍보 우선 지역은 덜 오는 곳을 찾아 주는 기능이며, 홍보했을 때 실제로 늘어나는지는 아직 확인하지 않았습니다.',
    NOTUSED.length && `관람객 수 계산에 쓰지 않는 입력: ${NOTUSED.join(', ')}.`,
    ivShown && '가상인터뷰는 실제 설문이 아니며, 흥행 여부를 판단하는 데 쓰지 않습니다.',
    ...Lm.filter(l => !HANDLED.has(l.code) && !codeLike(l.message)).map(l => esc(l.message))
  ].filter(Boolean);
  const apply = R.input_application?.length ? `<p class="nt4-ap"><b>입력 반영</b>${R.input_application.map(x => `${esc(FIELD_L[x.field] || x.field)} ${esc((APPLY_L[x.status] || [x.status])[0])}`).join(' · ')}</p>` : '';
  const applied = HEAD_INFO?.chips?.length ? `<p class="nt4-ap"><b>계산 기준</b>${HEAD_INFO.chips.map(c => esc(c)).join(' · ')}</p>` : '';
  const excl = ad?.excluded_features?.length ? `<p class="nt4-ap"><b>검증에서 빠진 기능</b>${ad.excluded_features.map(x => esc(x.feature)).join(' · ')}</p>` : '';
  $('limits').innerHTML = `<ul class="nt4l">${items.map(t => `<li>${t}</li>`).join('')}</ul>${applied}${excl}${apply}`;
}

/* ---------- 왼쪽 메뉴 ---------- */
const IC = {
  sum: '<rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>',
  dec: '<path d="M4 6h16M4 12h10M4 18h13"/><circle cx="19" cy="12" r="1.5"/>',
  reg: '<path d="M12 21s-7-6.5-7-12a7 7 0 0114 0c0 5.5-7 12-7 12z"/><circle cx="12" cy="9" r="2.5"/>',
  busy: '<rect x="3" y="5" width="18" height="16" rx="2"/><path d="M3 10h18M8 3v4M16 3v4"/><circle cx="12" cy="15" r="2"/>',
  dur: '<path d="M4 12h16M4 12l3-3M4 12l3 3M20 12l-3-3M20 12l-3 3"/>',
  upd: '<path d="M4 12a8 8 0 0114-5.3M20 12a8 8 0 01-14 5.3"/><path d="M18 3v4h-4M6 21v-4h4"/>',
  prog: '<circle cx="9" cy="8" r="3"/><path d="M3 20c0-3.3 2.7-6 6-6s6 2.7 6 6"/><circle cx="17" cy="9" r="2.2"/><path d="M15.5 14.5c2.8.3 5 2.6 5 5.5"/>',
  week: '<path d="M4 20h16"/><path d="M5 16l4-5 4 3 6-7"/>',
  iv: '<path d="M4 5h16v11H9l-5 4z"/>',
  chk: '<path d="M5 12l4 4L19 6"/>',
  note: '<circle cx="12" cy="12" r="9"/><path d="M12 8v5M12 16.5v.5"/>'
};
let RAIL = [];
const RAIL_A = [
  ['s-sum', '결과', 'sum', null, '예상 방문객 · 작년과 비교 · 목표 달성 가능성'],
  ['c-pt', '결정 포인트', 'dec', null, '규모 · 붐비는 날 · 목표 · 홍보 지역'],
  ['c-reg', '지역', 'reg', 'region', '사는 곳 · 홍보 우선 지역'],
  ['c-busy', '붐비는 날', 'busy', 'busy', '붐비는 날과 요일별 시간대'],
  ['c-dur', '기간', 'dur', 'duration', '운영 기간을 2주 바꾸면'],
  ['c-upd', '운영 중', 'upd', null, '개막 2주 실측으로 다시 계산'],
  ['c-prog', '참여 인원', 'prog', 'program', '이 프로그램을 볼 인원 · 관람 비율'],
  ['c-iv', '인터뷰', 'iv', 'interview', '관람객이 망설이는 이유와 바뀌면 갈 조건'],
  ['c-chk', '확인', 'chk', null, '운영 전에 확인할 것'],
  ['s-note', '알아 두세요', 'note', null, '결과를 볼 때 알아 둘 점']
];
const RAIL_L = [
  ['s-sum', '결과', 'sum', null, '예상 관람객'],
  ['c-week', '주차별', 'week', 'weekly', '주마다 예상되는 방문객'],
  ['c-reg', '지역', 'reg', null, '관람객 거주 지역'],
  ['c-dur', '기간', 'dur', null, '운영 기간을 늘리거나 줄였을 때'],
  ['c-iv', '인터뷰', 'iv', 'interview', '관람객이 망설이는 이유'],
  ['c-chk', '확인', 'chk', null, '운영 전에 확인할 것'],
  ['s-note', '알아 두세요', 'note', null, '결과를 볼 때 알아 둘 점']
];
function renderRail() {
  RAIL = AD() ? RAIL_A : RAIL_L;
  $('rnav').innerHTML = RAIL.map(([id, t, ic, , tip], i) => `<li><a href="#${id}" data-i="${i}" data-tip="${esc(tip)}" aria-label="${esc(t)} — ${esc(tip)}"${i ? '' : ' aria-current="true"'}><svg viewBox="0 0 24 24" aria-hidden="true">${IC[ic]}</svg><span>${t}</span></a></li>`).join('');
}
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
    setTimeout(end, dur + 400);
  });
}
const tipEl = document.createElement('div'); tipEl.className = 'side4-tip'; tipEl.setAttribute('role', 'tooltip'); document.body.appendChild(tipEl);
const showTip = a => { if (!a) return tipEl.classList.remove('on'); const r = a.getBoundingClientRect(), [, t] = RAIL[+a.dataset.i];
  tipEl.innerHTML = `<b>${esc(t)}</b>${esc(a.dataset.tip)}`; tipEl.style.top = `${r.top + r.height / 2}px`; tipEl.style.transform = 'translateY(-50%)'; tipEl.classList.add('on'); };
$('rnav').addEventListener('mouseover', e => showTip(e.target.closest('a')));
$('rnav').addEventListener('mouseleave', () => showTip(null));
$('rnav').addEventListener('focusin', e => showTip(e.target.closest('a')));
$('rnav').addEventListener('focusout', () => showTip(null));
$('rnav').addEventListener('click', e => {
  const a = e.target.closest('a'); if (!a) return; e.preventDefault(); showTip(null);
  const [id, , , key] = RAIL[+a.dataset.i];
  $('rnav').querySelectorAll('a').forEach(x => x.setAttribute('aria-current', x === a));
  const el = document.getElementById(id);
  if (!el) return key && openModal(key);
  const top = Math.max(0, el.getBoundingClientRect().top + scrollY - (key ? Math.max(24, (innerHeight - el.offsetHeight) / 2) : 24));
  slideTo(top, key ? 1000 : 900).then(() => {
    if (!key) return;
    el.classList.remove('flash4'); void el.offsetWidth; el.classList.add('flash4');
    setTimeout(() => openModal(key), reduce ? 0 : 450);
  });
});

/* =========================================================
   상세 창 (카드 '자세히 보기' · '근거')
   구성: 핵심 수치 → 그림 → 표 → 얼마나 맞았나 → 유의사항
   ========================================================= */
const NUMRE = /^[+\-−±]?[\d,]+(\.\d+)?\s*(%p?|명|일|만|배)?(\s*\(.*\))?$/;
const plain = h => String(h ?? '').replace(/<[^>]+>/g, '').trim();
const tbl = (head, rows, cls = '') => {
  const num = head.map((_, j) => rows.length > 0 && rows.some(r => NUMRE.test(plain(r[j]))) && rows.every(r => { const t = plain(r[j]); return !t || t === '—' || t === '기준' || NUMRE.test(t); }));
  return `<div class="t4wrap"><table class="t4 ${cls}"><thead><tr>${head.map((h, j) => `<th${num[j] ? ' class="n"' : ''}>${h}</th>`).join('')}</tr></thead><tbody>${rows.map(r => `<tr>${r.map((c, j) => `<td${num[j] ? ' class="n"' : ''}>${c ?? ''}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`;
};
const kpis = list => { const l = list.filter(Boolean); return l.length ? `<div class="mk4 n${Math.min(l.length, 4)}">${l.map(([lab, val, sub, cls]) => `<div class="${cls || ''}"><small>${lab}</small><b>${val}</b>${sub ? `<span>${sub}</span>` : ''}</div>`).join('')}</div>` : ''; };
const sec = (title, html, sub = '') => html ? `<section class="ms4"><h4>${title}${sub ? `<small>${sub}</small>` : ''}</h4>${html}</section>` : '';
const notes = list => { const l = list.filter(Boolean); return l.length ? `<aside class="mn4"><b>유의사항</b><ul>${l.map(x => `<li>${x}</li>`).join('')}</ul></aside>` : ''; };
const hbar = (rows, fmt = v => fmtN(v), max) => { const mx = max || Math.max(...rows.map(r => Math.abs(r.v || 0)), 1);
  return `<div class="hbm4">${rows.map(r => `<div class="${r.cls || ''}"><span class="l">${r.l}</span><span class="t"><i style="width:${nz(r.v) ? Math.max(1.5, Math.abs(r.v) / mx * 100) : 0}%"></i></span><b>${nz(r.v) ? (r.fmt || fmt)(r.v) : '—'}</b>${r.x !== undefined ? `<em>${r.x}</em>` : ''}</div>`).join('')}</div>`; };
const trustSec = s => s ? sec('얼마나 맞았나', `<p class="m4-n">${esc(vtxt(s))}</p>`, '2025년 기록으로 만든 방식을 다른 해 실제 기록에 적용') : '';
function weekBars(W) {
  const mx = Math.max(...W.map(w => w.a || 0), 1);
  return `<div class="wbm4">${W.map(w => `<div><div class="cols"><span class="a" style="height:${nz(w.a) ? w.a / mx * 100 : 0}%" title="예상 ${N0(w.a)}명"><em>${K(w.a)}</em></span></div><small>${esc(w.label)}<br>${md(w.start)}${w.end ? `~${md(w.end)}` : ''}</small></div>`).join('')}</div>`;
}
const DETAIL = {
  total: () => {
    const ev = AF('expected_visitors'), fac = esc(R.plan?.facility?.name || AD()?.facility || '시설');
    if (ev) { const W = adWeeks(), ly = ev.last_year_same_period;
      return ['SUMMARY', '예상 방문객 자세히', `
      ${kpis([['운영 기간 합계', `${N0(ev.total)}명`, esc(ev.scope), 'hot'], ['하루 평균', `${N0(ev.per_day)}명`, `운영 ${ev.operating_days}일`], nz(ly) && ['작년 같은 기간 실적', `${N0(ly)}명`, nz(ly) && ly > 0 ? `올해 계산은 ${pct1((ev.total / ly - 1) * 100)}` : '']])}
      ${W.length ? sec('주별 흐름', W.length <= 4 ? weekBars(W) : weeklySVG(W, false), '시설 전체 방문객 · 주 단위 합계') : ''}
      ${sec('계산 기준', tbl(['항목', '내용'], [['계산 방식', '2025년 관람 기록으로 만든 계산식(달력·공휴일·방학·평년 날씨·진행 중인 일정)'], ['수준 맞추기', esc(ev.level_basis || '—')], ['범위', esc(ev.scope || '—')]], 'kv4'))}
      ${trustSec(ev.validation)}
      ${notes(['주별 흐름은 기간 전체 계산을 주 단위로 나눠 보여 주는 것이며, "가장 붐비는 주"를 고르는 용도로는 검증되지 않았습니다. 붐비는 시기는 "언제 가장 붐빌까요?" 카드를 보세요.', '휴관일을 입력하면 그날은 빼고 계산합니다.'])}`, ''];
    }
    const two = nz(V.PP) && nz(V.A) && Math.round(V.PP) !== Math.round(V.A);
    return ['SUMMARY', '예상 관람객 자세히', `
    ${kpis([nz(V.PP) && ['이 전시 관람객', `${N0(V.PP)}명`, '이 전시를 볼 것으로 보이는 인원', 'hot'], two || !nz(V.PP) ? ['시설 전체 방문객', `${N0(V.A)}명`, `운영 기간 ${fac} 전체`, nz(V.PP) ? '' : 'hot'] : null])}
    ${sec('계산 기준', tbl(['항목', '내용'], [['기준 자료', `${esc(TM.metric)} · ${esc(TM.unit)}`], ['계산 기간', `${md(V.P.aggregated_start_date)} ~ ${md(V.P.aggregated_end_date)}`], ['계산 방법', esc(why(V.P.aggregation_note_code) || '—')]], 'kv4'))}`, ''];
  },
  weekly: () => { const W = V.weeks, few = W.length <= 4;
    return ['WEEKLY', '주차별 관람객', `
    ${sec('주차별 관람객', few ? weekBars(W) : weeklySVG(W, false))}
    ${sec('주차별 표', tbl(['주차', '날짜', '운영일', '예상 관람객'], W.map(w => [esc(w.label), `${md(w.start)} ~ ${md(w.end)}`, w.days ?? '—', `<b>${N0(w.a)}명</b>`])))}
    ${notes(['시설 전체 방문객 기준입니다.', esc(TM.weekNote)])}`]; },
  busy: () => { const bd = AF('busy_days'), ts = bd.timeslot_by_weekday || [];
    return ['BUSY DAYS', '언제 가장 붐빌까요?', `
    ${kpis([['붐빌 날', `${bd.top_days.length}일`, '기간 안 상위 10%', 'hot'], ts.length && ['평일 가장 몰리는 때', esc((ts.find(r => r.weekday === '화') || ts[0]).peak)], ts.length && ['주말 가장 몰리는 때', esc((ts.find(r => r.weekday === '토') || ts[0]).peak)]])}
    ${sec('붐빌 날', tbl(['날짜', '요일', '공휴일'], bd.top_days.map(d => [mdKo(d.date), esc(d.weekday), d.holiday ? '예' : ''])))}
    ${ts.length ? sec('요일별 시간대 비중', slotTable(ts), 'LG U+ 2025 같은 달 기준') : ''}
    ${trustSec(bd.validation)}${bd.timeslot_validation ? sec('시간대는 얼마나 맞았나', `<p class="m4-n">${esc(vtxt(bd.timeslot_validation))}</p>`) : ''}
    ${notes([esc(bd.method || ''), bd.timeslot_note && esc(bd.timeslot_note), '"붐비는 주"는 국립중앙박물관 검증에서 맞히지 못해 보여 주지 않습니다.'])}`, SRC.both]; },
  duration: () => { const ev = AF('expected_visitors'), opts = durOpts(), lb = o => `${o.change_days > 0 ? '+' : '−'}${Math.abs(o.change_days)}일`;
    return ['DURATION', '운영 기간을 2주 바꾸면', `
    ${kpis([['지금 기간', `${N0(ev.total)}명`, `${ev.operating_days}일 운영`], ...opts.map(o => [lb(o), `${N0(o.total)}명`, `${md(o.end_date)} 종료 · ${pct1(o.change_pct)}`, o.change_days > 0 ? 'hot' : ''])])}
    ${sec('기간별 상세', tbl(['변경', '종료일', '시설 전체 방문객', '지금 대비', '하루 평균'], [['지금', md(R.plan?.scenario?.end_date), `${N0(ev.total)}명`, '기준', `${N0(ev.per_day)}명`], ...opts.map(o => [lb(o), md(o.end_date), `<b>${N0(o.total)}명</b>`, pct1(o.change_pct), `${N0(o.per_day)}명`])]))}
    ${trustSec(durVal())}
    ${notes(['하루 평균이 지금보다 크게 떨어지면, 늘린 기간은 인력·비용 대비 효율이 낮습니다.', '시작 시기나 휴관 요일을 바꿨을 때의 비교는 검증에서 맞히지 못해 제공하지 않습니다.'])}`, SRC.rec]; },
  program: () => { const pp = AF('program_participants'), ra = AF('attendance_ratio');
    return ['PARTICIPANTS', '이 프로그램을 볼 인원', `
    ${kpis([['예상', `${N0(pp.point)}명`, `${esc(pp.unit)} ${pp.n_units}`, 'hot'], ['보통 범위', `${N0(pp.range80[0])} ~ ${N0(pp.range80[1])}명`, '10번 중 8번은 이 안'], ra && nz(ra.pct) && [esc(ra.kind.replace(/\(.*\)/, '')), pctTxt(ra.pct), ra.evidence_level === '참고' ? '참고' : '']])}
    ${sec('계산 기준', tbl(['항목', '내용'], [['계산 방식', '2025년 프로그램 기록으로 만든 계산식(공간·일정·프로그램 속성·과거 이력)'], ['한 번에', `약 ${N0(pp.per_unit)}명 (${esc(pp.unit)} 1${pp.unit === '공연 회차' ? '회' : '일'})`], ra?.kind && ['관람 비율', esc(ra.kind)]].filter(Boolean), 'kv4'))}
    ${trustSec(pp.validation)}${ra?.validation ? sec('관람 비율은 얼마나 맞았나', `<p class="m4-n">${esc(vtxt(ra.validation))}</p>`) : ''}
    ${notes([pp.evidence_level === '참고' && '이 시설에서는 과거 소형 특별전을 크게, 대형 흥행전을 작게 계산한 사례가 있어 범위와 함께 참고로만 보세요.'])}`, pp.evidence_level === '참고' ? '<span class="tag4 yl">참고</span>' : SRC.rec]; },
  goal: () => { const gl = AF('goal_level');
    return ['GOAL', '목표는 현실적일까요?', `
    ${kpis([['판정', esc(gl.level), '', 'hot'], ['목표', `${N0(gl.goal)}명`, esc(gl.goal_basis)], ['예상 방문객', `${N0(AF('expected_visitors')?.total)}명`]])}
    ${sec('판정 방법', `<p class="m4-n">2025년 기록 안에서 계산과 실제의 차이가 어느 정도였는지를 바탕으로, 목표를 넘을 가능성을 높음(70% 이상)·반반·낮음(30% 미만) 세 단계로 나눕니다.</p>`)}
    ${trustSec(gl.validation)}
    ${notes([esc(gl.note || ''), gl.goal_basis !== '입력한 목표' && '목표 인원을 입력하지 않아 작년 같은 기간 실적을 기준으로 판정했습니다.'])}`, SRC.rec]; },
  region: () => {
    const dist = AF('region_distribution'), pr = AF('promotion_districts');
    if (!dist && !pr) return ['REGION', '관람객 거주 지역', naText('LG U+ 거주지 자료가 없습니다.'), ''];
    return ['REGION', '어디서 오고, 어디에 더 알릴까요?', `
    ${kpis([dist && ['서울 거주', pctTxt(dist.seoul_pct)], dist && ['서울 밖 거주', pctTxt(dist.outside_seoul_pct)], dist?.top_regions?.[0] && ['가장 많이 사는 지역', esc(dist.top_regions[0].region), pctTxt(dist.top_regions[0].pct), 'hot'], pr && ['홍보 우선 지역', `${pr.priority_districts.length}곳`, esc(pr.basis || '')]])}
    ${dist ? sec('많이 사는 지역', hbar(dist.top_regions.map((d, i) => ({ l: `<span class="rk">${i + 1}</span>${esc(d.region)}`, v: d.pct, cls: isSeoulGu(d.region) ? '' : 'out' })), pctTxt), esc(dist.basis || '')) : ''}
    ${pr?.priority_districts?.length ? sec('홍보 우선 지역', `<p class="m4-n">거리와 잠재 관람 인구로 보면 더 와야 하는데 실제로는 덜 오는 구입니다. 숫자가 1보다 작을수록 덜 옵니다(0.5 = 기대의 절반).</p>${tbl(['구', '덜 오는 정도', '기대 비중', '잠재 관람 인구'], pr.priority_districts.map(d => [`<b>${esc(d.district)}</b>`, d.penetration_index.toFixed(2), pctTxt(d.expected_pct), `평균의 ${d.potential_index.toFixed(2)}배`]))}`, `${esc(pr.home_district_excluded)}(시설이 있는 구)·동명 구는 제외`) : ''}
    ${trustSec(pr?.validation)}${dist?.validation ? sec('지역 분포는 얼마나 맞았나', `<p class="m4-n">${esc(vtxt(dist.validation))}</p>`) : ''}
    ${notes(['LG U+ 통신 데이터를 지역별로 모은 비율이며 개인 정보는 포함하지 않습니다.', pr?.limit && esc(pr.limit), '지도에는 서울 25개 구만 표시하고, 서울 밖 지역은 목록에만 표시합니다.'])}`, SRC.lg];
  },
  interview: () => {
    const v3 = IV3();
    if (v3) return ['INTERVIEW', '관람객의 고민', `<p class="ivd4">${IV_DISC}</p>
      ${kpis([['응답', `${N0(v3.n_personas)}명`, 'LG U+ 관람층 구성대로 만든 가상 인물'], v3.genre && ['장르', esc(v3.genre)], ['참고한 후기', v3.grounded ? `${N0(v3.evidence_reviews)}건` : '없음', v3.grounded ? `비슷한 과거 프로그램 ${v3.similar_past_programs.length}개` : '같은 장르 과거 프로그램 없음']])}
      ${v3.similar_past_programs?.length ? sec('비슷한 과거 프로그램', `<p class="m4-n">${v3.similar_past_programs.map(esc).join(' · ')}</p>`, '같은 시설·같은 장르·최근 3년') : ''}
      ${sec('대표 응답', (v3.quotes || []).map(q => bubble({ text: q.thoughts, change: q.change, who: [q.age, q.sex, q.life].filter(Boolean).join(' · '), tags: q.slot ? [`${q.slot}에 방문`] : [] })).join(''), '가구 형태별 인원 비율에 맞춰 고른 응답')}
      <div class="ivm4 n2"><section><h4>망설이는 이유</h4>${hbars(top4(v3.barriers_pct))}</section><section><h4>누구와 오나</h4>${hbars(top4(v3.companions_pct))}<small class="na">${esc(v3.companions_basis || '')}</small></section></div>
      ${notes(['비율은 국민문화예술활동조사 표를 LG U+ 관람층 구성에 맞춰 코드로 계산한 값입니다.', '문장은 가상 인물이 답한 것으로, 흥행이나 참여 인원을 판단하는 데 쓰지 않습니다.'])}`, '<span class="tag4 vio">가상 응답</span>'];
    const iv = V.blk('interview'), S = iv.summary || {}, ans = iv.answers || [];
    const boxes = [['망설이는 이유', top4(S.barrier_pct)], ['알게 되는 곳', top4(S.channel_pct)]].filter(([, l]) => l.length);
    return ['INTERVIEW', '관람객의 고민', `<p class="ivd4">${IV_DISC}</p>
      ${boxes.length ? `<div class="ivm4 n${boxes.length}">${boxes.map(([t, l]) => `<section><h4>${t}</h4>${hbars(l)}</section>`).join('')}</div>` : ''}
      ${ans.length ? sec(`개별 응답 (${N0(ans.length)}건)`, tbl(['#', '망설이는 이유', '의견'], ans.map((a, i) => [i + 1, esc(a.barrier || '—'), `${esc(a.comment || '')}${a.would_change_mind ? `<small>이렇게 바뀌면 간다: ${esc(a.would_change_mind)}</small>` : ''}`]))) : ''}
      ${notes([iv.data_basis === 'SYNTHETIC_PERSONAS_MINIMAL_PROGRAM' && '일반 합성 인물과 최소한의 기획안 조건으로 생성했습니다. LG 구성비·실제 설문 응답·시설별 근거는 사용하지 않았습니다.', '방문 의향·관심도 비율은 흥행 판단으로 오해될 수 있어 표시하지 않습니다(검증에서 흥행을 맞히지 못함).'])}`, '<span class="tag4 vio">가상 응답</span>'];
  }
};
let lastF = null;
const hasData = id => ({ weekly: () => V.weeks.length, busy: () => AF('busy_days'), duration: () => AF('expected_visitors') && durOpts().length, program: () => AF('program_participants'), goal: () => AF('goal_level'),
  region: () => AF('region_distribution') || AF('promotion_districts'), interview: () => IV3() || (V.blk('interview')?.status === 'COMPLETED' && V.blk('interview')?.meaningful !== false) }[id] || (() => true))();
function openModal(id) {
  const f = DETAIL[id]; if (!f) return;
  let k, t, body, badge = '';
  if (!hasData(id)) [k, t, body] = ['이번 결과에 없음', '자세히', naText('이번 결과에는 이 항목이 없습니다.')];
  else { try { [k, t, body, badge = ''] = f(); } catch (e) { console.error(e); [k, t, body] = ['', '자세히', empty('상세 내용을 표시하지 못했습니다', '')]; } }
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
