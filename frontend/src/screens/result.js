/* =========================================================
   result.js — 3. 검증 결과 화면 (계약 v1.3, P08 결과)

   서버가 준 결과 JSON(R)을 그리기만 합니다.
   ★ 숫자를 새로 계산하지 않습니다 (증감·합계·비율 모두 서버 값). 예외는 계약서가 허용한
     '참고 범위' 하나: (After 구간 − Before) / Before  ← 구간이 있을 때만
   ★ 값이 없으면 0으로 그리지 않고 '없음 + 이유'로 보여줍니다.
   ★ 표현 규칙: Before = '프로그램 미포함 예측', After = '프로그램 포함 예측'.
     차이는 인과효과·순증 방문객이 아니며, 대상은 시설 전체 방문입니다.
   ========================================================= */
import { $, C, reduce, fmtN, fmtD, parseD, lab, store, app } from '../core.js';
import { getResult, getStatus } from '../api.js';
import { errText, errCode, UNSUPPORTED_CODES } from '../errors.js';
const esc = v => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const STEP_L = { DISPATCH: '분석 요청 접수', PREDICT: '프로그램 포함·미포함 예측', SAVE_RESULT: '결과 저장' };
import { FIELD_L, REASON_L as IN_REASON, APPLY_L } from './input.js';
import { crowdSVG } from '../fx/crowd.js';
import { startAura, stopAura } from '../fx/aura.js';

/* 이유 코드 → 쉬운 말 (모르는 코드는 코드 그대로 보여줌) */
const WHY = {
  ...IN_REASON,
  BASELINE_UNAVAILABLE: '프로그램 미포함 예측이 없어 비교하지 않습니다',
  BEFORE_NOT_VALIDATED: '프로그램 미포함 예측이 아직 검증되지 않았습니다',
  BEFORE_OUT_OF_SUPPORT: '이 시설·기간은 미포함 예측의 검증 범위 밖입니다',
  BEFORE_MODEL_UNAVAILABLE: '미포함 예측 모델을 쓸 수 없습니다',
  PROGRAM_FEATURES_NOT_APPLIED: '프로그램 조건이 모델에 반영되지 않아 두 예측이 같습니다',
  ZERO_BASELINE: '미포함 예측이 0이라 비율을 계산하지 않습니다',
  MOCK_INTERVAL_NOT_VALIDATED: '연동 시험이라 예측 범위가 없습니다',
  PERIOD_INTERVAL_NOT_CALIBRATED: '기간 합계의 예측 범위는 아직 보정되지 않았습니다',
  INTERVAL_NOT_VALIDATED: '예측 범위가 아직 검증되지 않았습니다',
  REFERENCE_DATA_UNAVAILABLE: '검증된 참고 자료가 없습니다',
  MOCK_NOT_EVALUATED: '연동 시험이라 모델 평가가 없습니다',
  MOCK_ONLY: '연동 시험용 가상 수치',
  NO_REAL_OBSERVATIONS: '실제 관측 자료 없음 (연동 시험)',
  FULL_SOURCE_WEEKS_NOT_EXACT_EVENT_DAYS: '행사 날짜만이 아니라 원천 주차 전체를 더한 값입니다',
  NOT_MODEL_VALIDATED: '아직 검증되지 않아 예측에 쓰지 않음'
};
const why = c => c ? (WHY[c] || c) : '';
const FEAT_L = { fee: '요금', target_audience: '타깃', indoor_outdoor: '실내·야외', fee_krw: '요금 금액', SEARCH_TREND: '검색 트렌드', FEE: '요금' };
const METRIC_L = { audience: '과거 방문객 구성', dwell: '과거 체류 구성', weekly_interval: '주차별 예측 범위', period_interval: '기간 합계 예측 범위', validation_metrics: '모델 검증 지표', baseline: '프로그램 미포함 예측' };
const SUFF = { HIGH: [90, '높음'], MEDIUM: [60, '보통'], LOW: [30, '낮음'], UNKNOWN: [0, '평가 전'] };
const COND_L = { EVENT_TYPE: '프로그램 유형', SEASON: '계절', WEEKEND_EVENING: '주말 저녁', FACILITY: '시설', FEE_TYPE: '요금', FACILITY_TYPE: '시설 유형', DURATION: '행사 기간', OPERATING_DAYS: '운영 요일' };

/* ---------- 공통 ---------- */
const nz = v => v !== null && v !== undefined;
const EMPTY_IC = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 19h16M7 15V9M12 15V5M17 15v-3"/><path d="M3 3l18 18"/></svg>';
const empty = (title, reason) => `<div class="empty-state" role="note">${EMPTY_IC}<b>${title}</b><span>${reason || ''}</span></div>`;
const sgn = v => v > 0 ? '+' : v < 0 ? '−' : '±';
const pct1 = v => `${sgn(v)}${Math.abs(v).toFixed(1)}%`;
const ppl = v => `${sgn(v)}${fmtN(Math.abs(v))}명`;
const kfmt = v => v >= 10000 ? (v / 1000).toFixed(1) + 'K' : fmtN(v);
const weekName = w => `${w.month}월 ${w.week_of_month}주차`;
const md = s => { const d = parseD(s); return `${d.getMonth() + 1}.${d.getDate()}`; };
const unavailable = m => (R.unavailable_metrics || []).find(x => x.metric === m)?.reason_code;

/* =========================================================
   진입: 결과 불러오기 (P08)
   ========================================================= */
let R = null, loadId = 0;
export async function enterResult() {
  const my = ++loadId, id = app.simulationId || store.get()?.simulation_id;
  $('resLoad').hidden = false; $('resErr').hidden = true; $('resBody').hidden = true;
  try {
    R = await getResult(id);
    if (my !== loadId) return;
  } catch (e) {
    if (my !== loadId) return;
    /* 409 RESULT_NOT_READY: 아직 진행 중 → 검증 중 화면으로 돌아가 P07 조회 계속 */
    if (e.code === 'RESULT_NOT_READY') { store.patch({ done: false }); return app.go('sim'); }
    if (e.code === 'SIMULATION_NOT_FOUND') store.clear();                       // 404: 저장값 정리
    let cause = e, step = null;
    /* 500 SIMULATION_FAILED: 원인은 P07 status.error.code 에 있음 (가이드 6장) */
    if (e.code === 'SIMULATION_FAILED' && id) {
      try { const st = await getStatus(id); if (my !== loadId) return; if (st.error) cause = { ...st.error, http: e }; step = (st.steps || []).find(x => x.status === 'FAILED')?.code; }
      catch { /* 원인을 못 가져와도 500 그대로 표시 */ }
    }
    $('resLoad').hidden = true; $('resErr').hidden = false;
    const [t, d] = errText(cause), unsup = UNSUPPORTED_CODES.includes(cause.code);
    $('resErrT').textContent = e.code === 'SIMULATION_FAILED' ? '분석에 실패해 결과가 없습니다.' : unsup ? `예측 지원 범위 밖입니다 · ${t}` : t;
    $('resErrD').innerHTML = `${esc(d)}${step ? `<br>중단 단계: ${esc(STEP_L[step] || step)}` : ''}<br><small>${esc(errCode(cause))}${cause.http ? ` · 결과 조회 ${esc(errCode(cause.http))}` : ''}</small>`;
    $('resRetry').hidden = !(/^NETWORK|^CORS|^HTTP_5|INVALID_RESPONSE/.test(e.code || '') || e.code === 'INTERNAL_ERROR');
    ($('resRetry').hidden ? $('resNew') : $('resRetry')).focus(); return;
  }
  $('resLoad').hidden = true; $('resBody').hidden = false;
  renderHead(); renderHero(); renderKpis(); renderWeekly(); renderApply(); renderQuality(); renderCases(); renderAudience(); renderDwell(); renderLimits(); renderMeta();
  navA.forEach((x, i) => x.setAttribute('aria-current', i === 0));
  observeReveal();
}
let wkRT = 0, wkW = 0;
addEventListener('resize', () => {
  if (!R || $('v-result').hidden || $('resBody').hidden) return;
  clearTimeout(wkRT); wkRT = setTimeout(() => { const w = $('weekly').clientWidth; if (w !== wkW) { wkW = w; renderWeekly(); $('weekly').classList.add('in'); } }, 160);
});
export function leaveResult() { loadId++; stopAura(); heroT.forEach(clearTimeout); }
$('resRetry').onclick = () => enterResult();
$('resNew').onclick = () => { store.clear(); app.go('build'); };
$('dl').onclick = () => { const t = $('toast'); t.textContent = 'PDF 보고서는 결과 형식이 확정된 뒤 제공됩니다 (계약서상 고도화 항목).'; t.hidden = false; setTimeout(() => t.hidden = true, 3200); };

/* ---------- 머리말 + 상단 안내 (MOCK · FALLBACK) ---------- */
function renderHead() {
  const sc = R.plan.scenario, f = R.plan.facility, os = sc.operating_schedule;
  const days = os.days_of_week.map(d => lab('days_of_week', d).replace('요일', '')).join('·');
  $('rName').textContent = sc.program_name;
  $('rMeta').textContent = `${f.name} · ${fmtD(parseD(sc.start_date))} ~ ${fmtD(parseD(sc.end_date))} · ${days} ${os.start_time}–${os.end_time} · ${lab('event_types', sc.event_type)}`;
  const notes = [];
  if (R.data_mode === 'MOCK') notes.push(`<span class="wb">연동 시험</span><span>Mock 결과입니다. 숫자는 계약 확인용 고정값이며 모델 예측이 아닙니다.</span>`);
  if (R.status === 'FALLBACK') notes.push(`<span class="wb">기본 모델</span><span>선택 모델 대신 검증된 기본 모델(${R.executed_model_version})로 계산했습니다. ${why(R.fallback_reason_code)}</span>`);
  $('resWarn').hidden = !notes.length; $('resWarn').innerHTML = notes.join('<br>');
}

/* =========================================================
   요약: 미포함 예측(Before) → 포함 예측(After)
   ========================================================= */
let heroT = [];
function countUp(el, from, to, ms, f) {
  if (reduce) { el.textContent = f(to); return; }
  const t0 = performance.now();
  const st = t => { const k = Math.min(1, (t - t0) / ms), e = 1 - Math.pow(1 - k, 3); el.textContent = f(from + (to - from) * e); if (k < 1) requestAnimationFrame(st); };
  requestAnimationFrame(st);
}
const SEASON = m => m >= 2 && m <= 4 ? ['봄', true] : m >= 5 && m <= 7 ? ['여름', false] : m >= 8 && m <= 10 ? ['가을', true] : ['겨울', false];

function renderHero() {
  heroT.forEach(clearTimeout); heroT = [];
  const P = R.period_summary, B = P.baseline_total, A = P.with_program_total, cmp = R.comparison || {}, sc = R.plan.scenario;
  const [cw, ct] = SUFF[R.data_quality?.sufficiency] || SUFF.UNKNOWN;
  $('confBar').style.width = cw + '%'; $('confTxt').textContent = ct;
  $('confBar').closest('.conf7').classList.toggle('unk', !cw);   // 평가 전이면 빈 막대 대신 상태 표시만
  $('heroSub').innerHTML = '같은 모델에서 프로그램 조건을 넣고 뺀 <b>예측의 차이</b>이며, 실제로 늘어나는 방문객 수(인과효과)가 아닙니다.<br>대상은 시설 전체 방문이며 프로그램 참여 인원이 아닙니다.';
  const st = parseD(sc.start_date), [sea, peak] = SEASON(st.getMonth()), endH = +sc.operating_schedule.end_time.slice(0, 2);
  $('auraChips').innerHTML = (R.data_mode === 'MOCK' ? '<span class="achip mock">연동 시험 · 가상 수치</span>' : '')
    + `<span class="achip">${sea}</span><span class="achip">운영 주차 ${P.week_count}개</span>` + (endH >= 20 ? `<span class="achip night">~${endH}시 운영</span>` : '');
  startAura($('aura'), { growth: nz(cmp.percent_change) ? cmp.percent_change : 0, night: endH >= 20, peak });

  const rangeTxt = nz(P.lower) && nz(P.upper) ? `예측 범위 ${kfmt(P.lower)} – ${kfmt(P.upper)}` : '범위 미검증';
  /* Before가 없으면 비교하지 않음: 포함 예측만 보여주고 이유 표시 */
  if (!nz(B) || !nz(cmp.percent_change)) {
    $('heroH').innerHTML = `프로그램 포함 예측은<br><em>운영 주차 합계 ${fmtN(A)}명</em>입니다.`;
    $('heroHl').innerHTML = `<span class="hl-line">${why(cmp.reason_code || R.baseline?.reason_code) || '프로그램 미포함 예측이 없어 비교하지 않습니다'}</span>`;
    $('circles').setAttribute('role', 'img'); $('circles').setAttribute('aria-label', `프로그램 포함 예측 운영 주차 합계 ${fmtN(A)}명, ${rangeTxt}`);
    $('circles').innerHTML = `<div class="solo"><small>프로그램 포함 예측</small><b>${kfmt(A)}</b><span>${rangeTxt}</span><em>미포함 예측 없음 · ${why(R.baseline?.reason_code)}</em></div>`;
    return;
  }
  const d = cmp.percent_change, up = d >= 0;
  $('heroH').innerHTML = `프로그램을 포함한 예측이<br>미포함 예측보다 <em>약 <span id="heroPct">${reduce ? Math.abs(d).toFixed(1) : '0.0'}</span>% ${up ? '높습니다' : '낮습니다'}</em>.`;
  $('heroHl').innerHTML = `<span class="hl-line">운영 주차 방문량 합계 <b>${fmtN(B)}명 → ${fmtN(A)}명</b> <i class="mint ${up ? '' : 'dn'}">${ppl(cmp.absolute_change)}</i></span>`;
  /* 사람 아이콘으로 방문량 비교: 같은 단위로 두 무리를 세우고, 늘어난 만큼 분홍 사람이 걸어 들어옴 */
  const C = crowdSVG(B, A);
  $('circles').classList.remove('go');
  $('circles').innerHTML = `<div class="crowd-wrap">
      <div class="cr-labs"><div class="cr-lab b"><small>미포함 예측</small><b>${fmtN(B)}<i>명</i></b></div>
      <div class="cr-lab a"><small>포함 예측</small><b><span id="circAv">${fmtN(reduce ? A : B)}</span><i>명</i></b><em class="mint ${up ? '' : 'dn'}">${up ? '▲' : '▼'} ${pct1(d)}</em><span class="rg">${rangeTxt}</span></div></div>
      ${C.svg}
      <div class="cr-leg" aria-hidden="true"><span><i class="b"></i>미포함 예측 = 기준 키</span><span><i class="a"></i>포함 예측 = 기준 대비 ${(A / B).toFixed(2)}배</span><small>사람 키가 운영 주차 방문량 합계에 비례 · 시설 전체 방문</small></div>
    </div>`;
  $('circles').setAttribute('role', 'img');
  $('circles').setAttribute('aria-label', `운영 주차 방문량 합계: 프로그램 미포함 예측 ${fmtN(B)}명, 포함 예측 ${fmtN(A)}명, 차이 ${pct1(d)}. 포함 예측 사람의 키가 미포함 예측의 ${(A / B).toFixed(2)}배입니다. ${rangeTxt}.`);
  const grow = () => { $('circles').classList.add('go'); countUp($('circAv'), B, A, 1600, fmtN); countUp($('heroPct'), 0, Math.abs(d), 1600, x => x.toFixed(1)); };
  if (reduce) grow(); else heroT.push(setTimeout(grow, 600));
}

/* ---------- 요약 아래 카드 3개 ---------- */
function renderKpis() {
  const P = R.period_summary, cmp = R.comparison || {}, B = P.baseline_total, A = P.with_program_total;
  const card = (label, body, foot, aria) => `<div class="k7" role="group" aria-label="${aria}"><div class="h"><span>${label}</span></div>${body}<small>${foot}</small></div>`;
  const k1 = card(`운영 주차 방문량 합계 · ${P.week_count}주`,
    nz(B) ? `<div class="v"><s>${fmtN(B)}</s><span aria-hidden="true">→</span><b class="cnt" data-from="${B}" data-to="${A}">${fmtN(reduce ? A : B)}</b></div>` : `<div class="v"><b class="cnt" data-from="0" data-to="${A}">${fmtN(reduce ? A : 0)}</b></div>`,
    `${md(P.aggregated_start_date)}~${md(P.aggregated_end_date)} · ${why(P.aggregation_note_code)}`, `운영 주차 방문량 합계 ${nz(B) ? fmtN(B) + '명에서 ' : ''}${fmtN(A)}명`);
  const k2 = nz(cmp.absolute_change)
    ? card('포함 − 미포함 예측 차이', `<div class="v"><b class="${cmp.absolute_change >= 0 ? 'upc' : 'dnc'}">${ppl(cmp.absolute_change)}</b><em class="pc">${nz(cmp.percent_change) ? pct1(cmp.percent_change) : ''}</em></div>`,
      '프로그램 조건 유무에 따른 예측 차이 · 순증 방문객 아님', `예측 차이 ${ppl(cmp.absolute_change)}`)
    : card('포함 − 미포함 예측 차이', '<div class="v"><b class="na">—</b></div>', why(cmp.reason_code), '예측 차이 없음');
  let rng = '<div class="v"><b class="na">—</b><em class="nchip">미검증</em></div>', foot = why(P.interval_reason_code);
  if (nz(P.lower) && nz(P.upper)) {
    rng = `<div class="v"><b>${fmtN(P.lower)} ~ ${fmtN(P.upper)}</b></div>`;
    foot = nz(B) && B > 0 ? `참고 범위 ${pct1((P.lower - B) / B * 100)} ~ ${pct1((P.upper - B) / B * 100)} (포함 예측 범위를 미포함 예측 기준으로 환산, 미포함 예측의 불확실성은 반영 안 함)` : '포함 예측의 범위';
  }
  $('kpi7').innerHTML = k1 + k2 + card('포함 예측 범위 (기간 합계)', rng, foot, `기간 합계 예측 범위: ${nz(P.lower) ? fmtN(P.lower) + '~' + fmtN(P.upper) : '범위 미검증'}`);
}

/* =========================================================
   주차별 예측: 회색 = 미포함 예측, 분홍 = 포함 예측, 옅은 분홍 = 예측 범위(있을 때만)
   ========================================================= */
function renderWeekly() {
  const W = R.weekly_predictions || [];
  if (!W.length) { $('weekly').innerHTML = empty('주차별 예측이 없습니다', ''); return; }
  const wk = W.map(w => ({ w: w.week, b: w.baseline, a: w.with_program.estimate, lo: w.with_program.lower, hi: w.with_program.upper, c: w.comparison, ir: w.with_program.interval_reason_code }));
  /* 화면 폭 그대로 그립니다 (축소 배율이 생기면 글자가 작아짐). 좁으면 주차당 190px 확보 후 가로 스크롤 */
  const n = wk.length, avail = Math.max(320, ($('weekly').clientWidth || 1000) - 40), Wd = Math.round(Math.max(avail, n * 190)), Hh = 360, L = 64, R2 = 20, T = 36, Bm = 82;
  /* 눈금은 읽기 쉬운 단위(1·2·2.5·5 × 10ⁿ)로 끊습니다 */
  const raw = Math.max(10, Math.max(...wk.map(x => Math.max(x.hi ?? x.a, x.b ?? 0))) * 1.12);
  const mag = 10 ** Math.floor(Math.log10(raw / 5)), stepV = [1, 2, 2.5, 5, 10].map(k => k * mag).find(v => Math.ceil(raw / v) <= 5), nT = Math.ceil(raw / stepV);
  const mx = stepV * nT, gw = (Wd - L - R2) / n, bw = Math.min(80, gw * .3), y = v => T + (Hh - T - Bm) * (1 - v / mx);
  let g = '';
  for (let i = 0; i <= nT; i++) { const v = stepV * i; g += `<line x1="${L}" x2="${Wd - R2}" y1="${y(v)}" y2="${y(v)}" stroke="${C.grid}"/><text x="${L - 8}" y="${y(v) + 4}" text-anchor="end" font-size="12" fill="${C.muted}">${fmtN(v)}</text>`; }
  wk.forEach((x, i) => {
    const cx = L + gw * i + gw / 2, nm = weekName(x.w);
    if (nz(x.b)) g += `<rect class="gy dp" data-tip="<small>${nm} · 미포함 예측</small><b>${fmtN(x.b)}명</b>" style="transition-delay:${i * 70}ms" x="${cx - bw - 4}" y="${y(x.b)}" width="${bw}" height="${y(0) - y(x.b)}" rx="8" fill="${C.base}"/><text x="${cx - bw / 2 - 4}" y="${y(x.b) - 8}" text-anchor="middle" font-size="12.5" font-weight="600" fill="${C.muted}">${fmtN(x.b)}</text>`;
    else g += `<text x="${cx - bw / 2 - 4}" y="${y(0) - 10}" text-anchor="middle" font-size="11.5" fill="${C.faint}">미포함 없음</text>`;
    if (nz(x.lo) && nz(x.hi)) g += `<rect x="${cx + 4}" y="${y(x.hi)}" width="${bw}" height="${y(x.lo) - y(x.hi)}" rx="6" fill="${C.range}" class="fd"/>`;
    g += `<rect class="gy dp" data-tip="<small>${nm} · 포함 예측</small><b>${fmtN(x.a)}명</b><em>${nz(x.lo) ? `범위 ${fmtN(x.lo)}–${fmtN(x.hi)}` : '범위 미검증'}</em>" style="transition-delay:${80 + i * 70}ms" x="${cx + 4}" y="${y(x.a)}" width="${bw}" height="${y(0) - y(x.a)}" rx="8" fill="${C.hot}"/><text x="${cx + 4 + bw / 2}" y="${y(x.hi ?? x.a) - 8}" text-anchor="middle" font-size="13" font-weight="800" fill="${C.hotInk}">${fmtN(x.a)}</text>`;
    const ch = x.c && nz(x.c.percent_change) ? pct1(x.c.percent_change) : '비교 없음';
    g += `<text x="${cx}" y="${Hh - 56}" text-anchor="middle" font-size="14" font-weight="700" fill="${C.ink}">${nm}</text><text x="${cx}" y="${Hh - 38}" text-anchor="middle" font-size="12" fill="${C.muted}">${md(x.w.start_date)}~${md(x.w.end_date)} · 운영 ${x.w.program_operating_days.length}일</text><text x="${cx}" y="${Hh - 16}" text-anchor="middle" font-size="12.5" font-weight="800" fill="${x.c && x.c.percent_change < 0 ? C.muted : '#0E9F77'}">${ch}</text>`;
  });
  const anyRange = wk.some(x => nz(x.lo)), est = R.target_definition?.point_estimate_type === 'MEDIAN' ? '중앙값' : '예측값';
  $('weekly').innerHTML = `<div class="chart-scroll"><svg viewBox="0 0 ${Wd} ${Hh}" width="${Wd}" height="${Hh}" style="max-width:none" role="img" aria-label="주차별 예측: ${wk.map(x => `${weekName(x.w)} 미포함 ${nz(x.b) ? fmtN(x.b) + '명' : '없음'}, 포함 ${fmtN(x.a)}명`).join(', ')}">${g}</svg></div>
  <div class="leg6" aria-hidden="true"><span><i style="background:${C.base}"></i>프로그램 미포함 ${est}</span><span><i style="background:${C.hot}"></i>프로그램 포함 ${est}</span>${anyRange ? `<span><i style="background:${C.range}"></i>포함 예측 범위</span>` : `<span class="na">예측 범위: ${why(wk[0].ir) || '미검증'}</span>`}</div>
  <p class="bm-note">각 주차는 Culture+ 원천 주차 전체의 시설 방문입니다. 행사 운영일이 있는 주차만 포함하며, 운영일 외 날짜의 방문도 들어 있습니다.</p>`;
}

/* =========================================================
   예측 근거
   ========================================================= */
function renderApply() {
  /* 두 카드로 나눠 비교: 계산에 반영된 입력 / 저장만 된 입력 (계약 input_application 그대로) */
  const I = R.input_application || [], om = R.omitted_features_with_reasons || [];
  const item = x => `<li><b>${FIELD_L[x.field] || x.field}</b><small>${why(x.reason_code)}</small></li>`;
  const used = I.filter(x => x.status === 'APPLIED'), kept = I.filter(x => x.status === 'STORED'), none = I.filter(x => x.status !== 'APPLIED' && x.status !== 'STORED');
  $('inApply').innerHTML = `<h3>입력이 예측에 반영됐나요</h3><p class="d">‘저장만’은 기록은 되지만 예측 계산에는 쓰이지 않았다는 뜻입니다.</p>
  <div class="ap2">
    <section class="ap-col ap-used"><h4><i aria-hidden="true">✓</i>계산에 반영된 입력 <em>${used.length}</em></h4><ul>${used.map(item).join('') || '<li class="na">없음</li>'}</ul></section>
    <section class="ap-col ap-kept"><h4><i aria-hidden="true">–</i>저장만 된 입력 <em>${kept.length}</em></h4><ul>${kept.map(item).join('') || '<li class="na">없음</li>'}</ul>
      ${none.length ? `<p class="ap-none">해당 없음: ${none.map(x => FIELD_L[x.field] || x.field).join(', ')}</p>` : ''}</section>
  </div>
  ${om.length ? `<p class="d" style="margin-top:14px">계산에서 뺀 항목: ${om.map(o => `${FEAT_L[o.feature] || o.feature}(${why(o.reason_code)})`).join(', ')}</p>` : ''}`;
}
function renderQuality() {
  const Q = R.data_quality || {}, V = R.validation_metrics, [, ct] = SUFF[Q.sufficiency] || SUFF.UNKNOWN;
  const row = (k, v) => `<li><span>${k}</span><b>${v}</b></li>`;
  $('quality').innerHTML = `<h3>근거 충분성 <em class="suff ${(Q.sufficiency || 'UNKNOWN').toLowerCase()}">${ct}</em></h3><p class="d">맞을 확률이 아니라, 예측을 뒷받침하는 자료가 얼마나 있는지입니다.</p>
  <ul class="qlist">${row('비슷한 과거 행사 후보', `${Q.analog_count ?? 0}건`)}${row('학습 자료 행 수', nz(Q.training_row_count) ? fmtN(Q.training_row_count) + '행' : '—')}
  ${row('드문 조건', Q.rare_conditions?.length ? Q.rare_conditions.join(', ') : '없음')}${row('지원 범위 밖 입력', Q.out_of_range_inputs?.length ? Q.out_of_range_inputs.join(', ') : '없음')}
  ${row('모델 검증 오차(WAPE)', V && nz(V.wape) ? (V.wape * 100).toFixed(1) + '%' : '검증 전')}${V && nz(V.interval_observed_coverage) ? row('범위 적중률', `${(V.interval_observed_coverage * 100).toFixed(0)}% (목표 ${(V.interval_target_coverage * 100).toFixed(0)}%)`) : ''}</ul>
  ${Q.reason_codes?.length ? `<p class="d">${Q.reason_codes.map(why).join(' · ')}</p>` : ''}`;
}
function renderCases() {
  const CS = R.historical_analogs || [], n = R.data_quality?.analog_count ?? 0;
  if (!CS.length) { $('cases').innerHTML = empty('보여줄 과거 행사가 없습니다', R.data_mode === 'MOCK' ? '연동 시험 결과에는 과거 사례가 포함되지 않습니다.' : '조건이 비슷한 과거 행사를 찾지 못했습니다.'); return; }
  const chips = (a, cls) => a.map(c => `<span class="cchip ${cls}">${COND_L[c] || c}</span>`).join('');
  $('cases').innerHTML = `<div class="bm-head" aria-hidden="true"><span>과거 행사 ${CS.length}건${n > CS.length ? ` (후보 ${n}건 중)` : ''}</span><span>같은 조건 / 다른 조건</span><span>당시 주평균 시설 방문</span></div>
  <ol class="bm-list">${CS.map((c, i) => `<li class="bm-row an fd" style="transition-delay:${i * 80}ms">
    <span class="bm-rk">${i + 1}</span>
    <div class="bm-n"><b>${esc(c.event_name)}</b><small>${fmtD(parseD(c.period.start_date))} ~ ${fmtD(parseD(c.period.end_date))}</small></div>
    <div class="bm-c">${chips(c.matched_conditions, 'same')}${chips(c.different_conditions, 'diff')}</div>
    <span class="bm-v"><b>${nz(c.actual_weekly_visits_avg) ? fmtN(c.actual_weekly_visits_avg) + '명' : '—'}</b></span></li>`).join('')}</ol>
  <p class="bm-note">당시 시설 전체에서 실제로 관측된 방문이며, 그 행사의 참여 인원이 아닙니다. 유사도 점수는 표시하지 않습니다.</p>`;
}
function shareBars(list, group) {
  return `<div class="hb-list">${list.map(s => `<div class="hb"><span class="hb-l">${lab(group, s.code)}</span><div class="hb-bars">${nz(s.share) ? `<i class="hb-a gx" style="width:${s.share * 100}%"></i>` : ''}</div><span class="hb-v"><b>${nz(s.share) ? (s.share * 100).toFixed(1) + '%' : '—'}</b>${!nz(s.share) && s.reason_code ? `<em>${why(s.reason_code)}</em>` : ''}</span></div>`).join('')}</div>`;
}
function renderAudience() {
  const A = R.audience;
  if (!A) { $('audience').innerHTML = `<h3>연령·성별</h3>` + empty('표시할 자료가 없습니다', why(unavailable('audience'))); return; }
  const rp = A.reference_period;
  $('audience').innerHTML = `<h3>연령·성별 <small>${fmtD(parseD(rp.start_date))}~${fmtD(parseD(rp.end_date))} 과거 통계</small></h3>
  ${shareBars(A.age_share || [], 'age_groups')}${A.gender_share?.length ? `<p class="d" style="margin-top:10px">성별(별도 참고값)</p>${shareBars(A.gender_share, 'genders')}` : ''}
  ${nz(A.target_comparison) ? `<p class="d" style="margin-top:10px">입력한 타깃 연령대의 과거 비중 합: <b>${(A.target_comparison * 100).toFixed(1)}%</b></p>` : ''}`;
}
function renderDwell() {
  const D = R.dwell;
  if (!D) { $('dwell').innerHTML = `<h3>체류 시간</h3>` + empty('표시할 자료가 없습니다', why(unavailable('dwell'))); return; }
  const rp = D.reference_period;
  $('dwell').innerHTML = `<h3>체류 시간 <small>${fmtD(parseD(rp.start_date))}~${fmtD(parseD(rp.end_date))} 과거 통계</small></h3>${shareBars(D.bucket_share || [], 'dwell_buckets')}`;
}

/* =========================================================
   해석할 때 주의할 점
   ========================================================= */
function renderLimits() {
  const Lm = R.limitations || [], U = R.unavailable_metrics || [];
  /* 맞다 ✓ / 아니다 ✕ — 계약서의 표현 규칙을 그대로 두 줄로 */
  const tf = `<div class="tf" role="list" aria-label="이 결과를 읽는 법">
    <p class="tf-t" role="listitem"><i aria-hidden="true">✓</i><span><b>맞습니다</b>두 예측의 차이는 같은 모델에서 프로그램 조건만 넣고 뺀 차이입니다</span></p>
    <p class="tf-f" role="listitem"><i aria-hidden="true">✕</i><span><b>아닙니다</b>실제로 늘어나는 방문객 수(인과효과)가 아닙니다</span></p>
    <p class="tf-f" role="listitem"><i aria-hidden="true">✕</i><span><b>아닙니다</b>프로그램 참여 인원이 아니라 시설 전체 방문입니다</span></p></div>`;
  $('limits').innerHTML = tf + `<h3>이 결과의 한계</h3><ul class="lim-list">${Lm.map(l => `<li>${esc(l.message)} <small class="code">${esc(l.code)}</small></li>`).join('')}</ul>
  ${U.length ? `<h3 style="margin-top:18px">표시하지 않은 항목</h3><ul class="lim-list sub">${U.map(u => `<li><b>${METRIC_L[u.metric] || u.metric}</b> — ${why(u.reason_code)}</li>`).join('')}</ul>` : ''}`;
}
function renderMeta() {
  const row = (k, v) => `<li><span>${k}</span><b>${v ?? '—'}</b></li>`, td = R.target_definition;
  $('metaInfo').innerHTML = `<h3>예측 정보</h3><ul class="qlist">
  ${row('데이터 모드', R.data_mode === 'MOCK' ? 'MOCK (연동 시험)' : 'REAL')}${row('예측 기준일', R.forecast_origin)}
  ${row('예측 대상', '시설 전체 유입 · Culture+ 주차')}${row('점추정 방식', { MEAN: '평균', MEDIAN: '중앙값', MOCK_FIXED: '시험용 고정값', UNSPECIFIED: '미지정' }[td?.point_estimate_type])}
  ${row('모델', R.model_version + (R.executed_model_version !== R.model_version ? ` → 실행 ${R.executed_model_version}` : ''))}${row('데이터 스냅샷', R.data_snapshot_id)}
  ${(R.source_cutoffs || []).map(s => row(`자료 기준 (${s.source})`, s.observed_through ? `${s.observed_through}까지` : why(s.reason_code))).join('')}
  ${row('검증 ID', R.simulation_id)}</ul>`;
}

/* =========================================================
   그래프가 화면에 들어올 때마다 자라나는 애니메이션
   ========================================================= */
let revIO = null;
const cntFmt = (v, u) => u === 'PCT1' ? v.toFixed(1) + '%' : fmtN(v);
function observeReveal() {
  const els = [...document.querySelectorAll('#v-result .rv')];
  if (reduce || !('IntersectionObserver' in window)) { els.forEach(e => { e.classList.add('in'); e.querySelectorAll('.cnt').forEach(el => el.textContent = cntFmt(+el.dataset.to, el.dataset.unit)); }); return; }
  els.forEach(e => e.querySelectorAll('.cnt').forEach(el => el.textContent = cntFmt(+el.dataset.from, el.dataset.unit)));
  revIO && revIO.disconnect(); els.forEach(e => e.classList.remove('in'));
  revIO = new IntersectionObserver(es => es.forEach(e => {
    if (e.isIntersecting && e.intersectionRatio >= .2) {
      if (!e.target.classList.contains('in')) e.target.querySelectorAll('.cnt').forEach(el => countUp(el, +el.dataset.from, +el.dataset.to, 1300, v => cntFmt(v, el.dataset.unit)));
      e.target.classList.add('in');
    }
    if (e.target.classList.contains('in')) revIO.unobserve(e.target);
  }), { threshold: [0, .2], rootMargin: '0px 0px -60px 0px' });
  els.forEach(e => revIO.observe(e));
}

/* =========================================================
   섹션 이동 도크 (마우스 근접 확대) + 현재 섹션 표시
   ========================================================= */
const navA = [...document.querySelectorAll('#rnav a')];
navA.forEach(a => a.addEventListener('click', e => {
  e.preventDefault(); document.querySelector(a.getAttribute('href')).scrollIntoView({ behavior: reduce ? 'auto' : 'smooth', block: 'start' });
  navA.forEach(x => x.setAttribute('aria-current', x === a));
}));
addEventListener('scroll', () => {
  if ($('v-result').hidden || $('resBody').hidden) return; let cur = navA[0];
  for (const a of navA) { const el = document.querySelector(a.getAttribute('href')); if (el.getBoundingClientRect().top < innerHeight * .4) cur = a; }
  navA.forEach(x => x.setAttribute('aria-current', x === cur));
}, { passive: true });

(function dock() {
  const PROX = 130, K = .19, DAMP = .70, GROW = .22, LIFT = 6, items = navA, st = items.map(() => ({ s: 1, v: 0, t: 1 }));
  let mx = null, raf = 0;
  if (reduce || !matchMedia('(hover:hover) and (pointer:fine)').matches) return;
  const ul = $('rnav');
  ul.addEventListener('pointermove', e => { mx = e.clientX; kick(); });
  ul.addEventListener('pointerleave', () => { mx = null; kick(); });
  function kick() { if (!raf) raf = requestAnimationFrame(step); }
  function step() {
    raf = 0; let moving = false;
    items.forEach((a, i) => {
      const r = a.getBoundingClientRect(), d = mx === null ? Infinity : Math.abs(mx - (r.left + r.width / 2)), p = Math.max(0, 1 - d / PROX);
      st[i].t = 1 + GROW * p * p * (3 - 2 * p); st[i].v = (st[i].v + (st[i].t - st[i].s) * K) * DAMP; st[i].s += st[i].v;
      if (Math.abs(st[i].v) > .0005 || Math.abs(st[i].t - st[i].s) > .0005) moving = true;
      const s = st[i].s, w = a.offsetWidth; a.style.transform = `translateY(${-(s - 1) / GROW * LIFT}px) scale(${s})`; a.parentElement.style.margin = `0 ${(s - 1) * w / 2}px`;
    });
    if (moving) kick();
  }
})();
