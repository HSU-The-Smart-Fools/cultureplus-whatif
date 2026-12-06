/* =========================================================
   calendar.js — 운영 기간 · 특정 휴관일 (두 달 달력 팝업)

   · '운영 기간' 칸을 누르면 기간 고르기 모드, '+ 날짜 선택' 칩을 누르면 휴관일 고르기 모드로 같은 팝업이 열립니다.
   · 선택 범위: 오늘 ~ MAXD. 휴관일은 고른 기간 안, 원래 여는 날만 (core.cleanOffD).
   · 매주 휴관 요일은 S.offW (보낼 때 '여는 요일'로 뒤집음, core.toScenarioInput).
   ========================================================= */
import { $, S, WD, TODAY, MIND, MAXD, dkey, fmtD, isOff, isOffD, isOffW, cleanOffD, parseD, rangeInfo, app, toast } from '../core.js';

const MON_FIRST = [1, 2, 3, 4, 5, 6, 0];
const firstMonth = () => new Date(MIND.getFullYear(), MIND.getMonth(), 1);   // 서버 예측 가능 기간의 첫 달부터
const lastMonth = () => new Date(MAXD.getFullYear(), MAXD.getMonth(), 1);
const mdTxt = d => `${d.getMonth() + 1}월 ${d.getDate()}일`;

function monthHTML(y, m) {
  const first = new Date(y, m, 1), days = new Date(y, m + 1, 0).getDate(), lead = (first.getDay() + 6) % 7;   // 월요일 시작
  let h = `<div class="month4"><h4>${y}년 ${m + 1}월</h4><div class="grid7">` + MON_FIRST.map(i => `<span class="dw" aria-hidden="true">${WD[i]}</span>`).join('');
  for (let i = 0; i < lead; i++) h += '<span class="d blank" aria-hidden="true"></span>';
  /* 시작일만 고른 상태(pend)와 기간 전체를 고른 상태를 구분. 시작일만 있으면 종료일 표시를 하지 않음 */
  const pend = !!S.start && !S.end, e = S.end || S.start || new Date(0), offMode = S.calMode === 'off';
  for (let d = 1; d <= days; d++) {
    const dt = new Date(y, m, d), out = dt < MIND || dt > MAXD;
    const inR = !!S.start && dt >= S.start && dt <= e, s = !!S.start && +dt === +S.start, en = !!S.end && +dt === +S.end;
    const offw = inR && isOffW(dt), offd = inR && isOffD(dt);
    let c = 'd'; if (inR) c += ' in'; if (s) c += ' s'; if (en) c += ' e'; if (s && pend) c += ' pend'; if (s && en) c += ' one';
    if (offw) c += ' offw'; if (offd) c += ' offd';
    const dis = out || (offMode && (!inR || offw));
    const st = s ? (pend ? ', 시작일(종료일 선택 전)' : ', 시작일') : en ? ', 종료일' : offd ? ', 특정 휴관일' : offw ? ', 매주 쉬는 요일' : inR ? ', 운영일' : '';
    const st2 = (s || en) && (offd || offw) ? (offd ? ' · 특정 휴관일' : ' · 매주 쉬는 요일') : '';
    h += `<button type="button" class="${c}" data-k="${dkey(dt)}" ${dis ? 'disabled' : ''} aria-label="${m + 1}월 ${d}일 ${WD[dt.getDay()]}요일${st}${st2}"${offd ? ' aria-pressed="true"' : ''}>${d}</button>`;
  }
  return h + '</div></div>';
}

/* 팝업 안 두 달 + 아래 요약 */
function renderPop() {
  const v = new Date(S.view.y, S.view.m, 1), n = new Date(S.view.y, S.view.m + 1, 1);
  $('months').innerHTML = monthHTML(v.getFullYear(), v.getMonth()) + monthHTML(n.getFullYear(), n.getMonth());
  $('calPrev').disabled = v <= firstMonth();
  $('calNext').disabled = n >= lastMonth();
  const r = rangeInfo(), offMode = S.calMode === 'off';
  $('calTitle').textContent = offMode ? '휴관일 선택' : '운영 기간 선택';
  $('calPop').classList.toggle('offmode', offMode);
  /* 아래 요약: 달력 일수(기간)와 휴관을 뺀 운영일 수를 따로 표시 */
  $('rangeBox').innerHTML = offMode
    ? `특정 휴관일 <b>${S.offD.size}일</b>${S.offD.size ? ' · ' + [...S.offD].sort().map(k => mdTxt(parseD(k))).join(', ') : ''}`
    : !S.start ? '시작일을 선택하십시오.'
    : !S.end ? `<b>${fmtD(S.start)}</b> ~ <span class="pend4">종료일 선택</span>`
    : `<b>${r.text}</b><span class="cnt4">기간 ${r.tot}일 · 휴관 ${r.off}일 · <em>운영 ${r.ops}일</em></span>`;
  $('calLegend').hidden = offMode;
}

/* 명절·공휴일 날짜표 (2026~2027, 대체공휴일 포함 · 인사혁신처 발표 기준) */
const HOLI = {
  설날: ['2026-02-16', '2026-02-17', '2026-02-18', '2027-02-06', '2027-02-07', '2027-02-08', '2027-02-09'],
  추석: ['2026-09-24', '2026-09-25', '2026-09-26', '2027-09-14', '2027-09-15', '2027-09-16'],
  공휴일: ['2026-01-01', '2026-02-16', '2026-02-17', '2026-02-18', '2026-03-01', '2026-03-02', '2026-05-05', '2026-05-24', '2026-05-25', '2026-06-03', '2026-06-06', '2026-08-15', '2026-08-17', '2026-09-24', '2026-09-25', '2026-09-26', '2026-10-03', '2026-10-05', '2026-10-09', '2026-12-25',
    '2027-01-01', '2027-02-06', '2027-02-07', '2027-02-08', '2027-02-09', '2027-03-01', '2027-05-05', '2027-05-13', '2027-06-06', '2027-08-15', '2027-08-16', '2027-09-14', '2027-09-15', '2027-09-16', '2027-10-03', '2027-10-04', '2027-10-09', '2027-10-11', '2027-12-25', '2027-12-27']
};

/* 입력 칸 · 요일 · 휴관일 칩 */
export function renderCal() {
  cleanOffD();
  const r = rangeInfo();
  $('dateTxt').textContent = S.start ? (S.end ? `${fmtD(S.start)} ~ ${fmtD(S.end)}` : `${fmtD(S.start)} ~ 종료일 선택`) : '기간 선택';
  $('dateBtn').classList.toggle('empty', !S.start);
  $('dateOps').textContent = S.start && S.end ? `운영 ${r.ops}일` : '';
  syncSegs();
  $('wd').innerHTML = MON_FIRST.map(i => `<button type="button" data-w="${i}" aria-pressed="${S.offW.has(i)}" aria-label="매주 ${WD[i]}요일 휴관">${WD[i]}</button>`).join('');
  const ks = [...S.offD].sort();
  $('offList').innerHTML = `<button type="button" class="chip4 add" id="offAdd"${S.start && S.end ? '' : ' disabled title="운영 기간을 먼저 선택하십시오"'}>+ 날짜 선택</button>`
    + ks.map(k => `<span class="chip4 on">${mdTxt(parseD(k))}<button type="button" data-k="${k}" aria-label="${mdTxt(parseD(k))} 휴관 취소">✕</button></span>`).join('')
    + Object.keys(HOLI).map(h => `<button type="button" class="chip4 dash" data-h="${h}"${S.start && S.end ? '' : ' disabled'}>+ ${h}</button>`).join('');
  if (!$('calPop').hidden) renderPop();
}

/* 팝업 열고 닫기 */
let lastF = null;
function openPop(mode) {
  S.calMode = mode;
  const base = (mode === 'off' && S.start) ? S.start : (S.start || TODAY);
  S.view = { y: base.getFullYear(), m: base.getMonth() };
  if (new Date(S.view.y, S.view.m + 1, 1) > lastMonth()) { const p = new Date(S.view.y, S.view.m - 1, 1); S.view = { y: p.getFullYear(), m: p.getMonth() }; }
  $('modeHint').textContent = mode === 'off' ? '운영 기간 내 날짜만 선택할 수 있습니다.' : S.start && !S.end ? '종료일을 선택하십시오.' : '시작일과 종료일을 차례로 선택하십시오.';
  lastF = document.activeElement;
  $('calPop').hidden = false; renderPop();
  $('dateBtn').setAttribute('aria-expanded', mode === 'range');
  requestAnimationFrame(() => ($('months').querySelector('.d.s, .d:not([disabled])') || $('calDone')).focus());
}
function closePop() {
  if ($('calPop').hidden) return;
  $('calPop').hidden = true; $('dateBtn').setAttribute('aria-expanded', 'false');
  renderCal(); app.renderSum && app.renderSum();
  lastF && lastF.focus && lastF.focus(); lastF = null;
}
export function scrollCalTo() { /* 예전 세로 스크롤 달력용 (호환) */ }
/* 채택안: 운영 기간 년·월·일 칸 — 칸이 차면 다음 칸으로, 빈칸에서 지우기는 앞 칸으로. 달력 선택과 서로 맞춤.
   '하루만 진행'을 켜면 종료일 = 시작일(종료 칸 잠김). 예측 가능 기간 밖·없는 날짜는 안내만 하고 반영하지 않음 */
const SEGS = ['sY', 'sM', 'sD', 'eY', 'eM', 'eD'];
const segDate = p => {
  const y = $(p + 'Y').value, m = $(p + 'M').value, d = $(p + 'D').value;
  if (y.length !== 4 || m.length !== 2 || d.length !== 2) return null;   // 다 채워졌을 때만 판단(한 자리는 칸을 벗어날 때 0을 붙임)
  const dt = new Date(+y, +m - 1, +d);
  return dt.getFullYear() === +y && dt.getMonth() === +m - 1 && dt.getDate() === +d ? dt : undefined;   // undefined = 없는 날짜
};
const setSeg = (p, d, force) => { ['Y', 'M', 'D'].forEach((k, i) => { const el = $(p + k); if (force || document.activeElement !== el) el.value = d ? [String(d.getFullYear()), pad2(d.getMonth() + 1), pad2(d.getDate())][i] : ''; }); };
const pad2 = n => String(n).padStart(2, '0');
const sameDay = (a, b) => (a ? +a : 0) === (b ? +b : 0);
function syncSegs() {
  if (S.oneDay && S.start && !sameDay(S.end, S.start)) S.end = S.start;
  $('oneDay').checked = !!S.oneDay;
  ['eY', 'eM', 'eD'].forEach(id => { $(id).disabled = !!S.oneDay; });
  const cs = segDate('s'), ce = segDate('e');
  if (!sameDay(cs || null, S.start)) setSeg('s', S.start);   // 달력·초기화로 바뀐 값만 칸에 씀(입력 중인 값은 건드리지 않음)
  if (S.oneDay) setSeg('e', S.end, true);   // 하루만 진행: 종료 칸은 항상 시작일과 같게
  else if (!sameDay(ce || null, S.end)) setSeg('e', S.end);
}
let warned = '';
function fromSegs() {
  const cs = segDate('s'), ce = segDate('e'), tip = m => { if (warned !== m) { warned = m; toast(m); } };
  if (cs === undefined) return tip('시작일이 없는 날짜입니다.');
  if (cs) {
    if (cs < MIND || cs > MAXD) return tip(`예측 가능 기간은 ${dkey(MIND)} ~ ${dkey(MAXD)}입니다.`);
    S.start = cs; if (S.oneDay) S.end = cs; else if (S.end && S.end < cs) S.end = null;
  }
  if (!S.oneDay) {
    if (ce === undefined) return tip('종료일이 없는 날짜입니다.');
    if (ce) {
      if (!S.start) return tip('시작일을 먼저 입력하십시오.');
      if (ce < S.start) return tip('종료일은 시작일 이후여야 합니다.');
      if (ce > MAXD) return tip(`예측 가능 기간은 ${dkey(MIND)} ~ ${dkey(MAXD)}입니다.`);
      S.end = ce;
    }
  }
  warned = ''; if (S.start) S.view = { y: S.start.getFullYear(), m: S.start.getMonth() };
  renderCal(); app.renderSum && app.renderSum();
}
SEGS.forEach((id, i) => {
  const el = $(id);
  el.addEventListener('input', () => {
    el.value = el.value.replace(/\D/g, '').slice(0, el.maxLength);
    if (el.value.length === el.maxLength) {   // 다 찼으면 다음 칸(하루만 진행이면 종료 칸은 건너뜀)
      const next = SEGS.slice(i + 1).find(n => !$(n).disabled); if (next) { $(next).focus(); $(next).select(); }
    }
    fromSegs();
  });
  el.addEventListener('keydown', e => {
    if (e.key === 'Backspace' && !el.value && i > 0) { e.preventDefault(); const prev = $(SEGS[i - 1]); prev.focus(); prev.value = prev.value.slice(0, -1); fromSegs(); }
    else if (e.key === 'Enter') { e.preventDefault(); el.blur(); }
  });
  el.addEventListener('blur', () => { if (['sM', 'sD', 'eM', 'eD'].includes(id) && el.value.length === 1 && el.value !== '0') { el.value = pad2(el.value); fromSegs(); } });
});
$('oneDay').addEventListener('change', e => { S.oneDay = e.target.checked; if (S.oneDay && S.start) S.end = S.start; renderCal(); app.renderSum && app.renderSum(); });
app.scrollCalTo = scrollCalTo;
app.renderCal = renderCal;

$('dateBtn').onclick = () => ($('calPop').hidden || S.calMode !== 'range') ? openPop('range') : closePop();
$('calDone').onclick = closePop;
$('calPrev').onclick = () => { const p = new Date(S.view.y, S.view.m - 1, 1); if (p >= firstMonth()) { S.view = { y: p.getFullYear(), m: p.getMonth() }; renderPop(); } };
$('calNext').onclick = () => { const p = new Date(S.view.y, S.view.m + 1, 1); if (new Date(p.getFullYear(), p.getMonth() + 1, 1) <= lastMonth()) { S.view = { y: p.getFullYear(), m: p.getMonth() }; renderPop(); } };
document.addEventListener('keydown', e => { if (e.key === 'Escape' && !$('calPop').hidden) closePop(); });
document.addEventListener('pointerdown', e => {
  if ($('calPop').hidden) return;
  if (e.target.closest('#calPop, #dateBtn, #offAdd')) return;
  closePop();
});

$('months').addEventListener('click', e => {
  const b = e.target.closest('.d'); if (!b || b.disabled) return;
  const k = b.dataset.k, d = parseD(k), hint = $('modeHint');
  if (S.calMode === 'off') {
    const e2 = S.end || S.start;
    if (!S.start || d < S.start || d > e2) { hint.textContent = '휴관일은 고른 기간 안에서만 지정할 수 있습니다.'; return; }
    if (!S.offD.has(k) && isOff(d)) { hint.textContent = '이미 매주 쉬는 요일입니다.'; return; }
    S.offD.has(k) ? S.offD.delete(k) : S.offD.add(k);
    hint.textContent = S.offD.has(k) ? `${mdTxt(d)}을 휴관일로 지정했습니다.` : `${mdTxt(d)} 휴관을 취소했습니다.`;
  } else {
    if (!S.start || S.end) { S.start = d; S.end = null; hint.textContent = '종료일을 선택하십시오.'; }
    else if (+d === +S.start) { S.start = null; hint.textContent = '선택을 취소했습니다. 시작일부터 다시 선택하십시오.'; }
    else if (d < S.start) { S.start = d; hint.textContent = '시작일을 변경했습니다. 종료일을 선택하십시오.'; }
    else { S.end = d; S.oneDay = false; hint.textContent = '기간을 선택했습니다. 적용을 누르거나 다른 날짜를 선택하십시오.'; }
  }
  renderCal(); renderPop(); app.renderSum && app.renderSum();
  const nb = $('months').querySelector(`[data-k="${k}"]`); nb && nb.focus();
});

/* 시작일만 고른 상태: 가리킨 날짜까지 예정 기간을 미리 보여 줌 (표시만, 상태는 바꾸지 않음) */
function preview(target) {
  const ds = $('months').querySelectorAll('.d[data-k]');
  const b = target && target.closest && target.closest('.d[data-k]');
  const on = S.calMode === 'range' && S.start && !S.end && b && !b.disabled && parseD(b.dataset.k) > S.start;
  const to = on ? parseD(b.dataset.k) : null;
  ds.forEach(x => { const d = parseD(x.dataset.k); const pv = !!to && d > S.start && d <= to; x.classList.toggle('pv', pv); x.classList.toggle('pv-e', pv && +d === +to); });
}
$('months').addEventListener('pointerover', e => preview(e.target));
$('months').addEventListener('focusin', e => preview(e.target));
$('months').addEventListener('pointerleave', () => preview(null));

$('wd').addEventListener('click', e => {
  const b = e.target.closest('button[data-w]'); if (!b) return;
  const w = +b.dataset.w; S.offW.has(w) ? S.offW.delete(w) : S.offW.add(w);
  if (S.offW.size === 7) { S.offW.delete(w); return; }   // 모든 요일 휴관은 막음
  renderCal(); app.renderSum && app.renderSum();
  $('wd').querySelector(`[data-w="${w}"]`)?.focus();
});
$('offList').addEventListener('click', e => {
  if (e.target.closest('#offAdd')) return openPop('off');
  const h = e.target.closest('button[data-h]');
  if (h) {   /* 명절·공휴일 → 기간 안의 실제 날짜로 바꿔 특정 휴관일에 추가 (백엔드는 날짜만 받음) */
    const ds = HOLI[h.dataset.h].filter(k => { const d = parseD(k); return S.start && S.end && d >= S.start && d <= S.end && !isOffW(d); });
    if (!ds.length) { toast(`운영 기간 안에 ${h.dataset.h} 운영일이 없습니다`); return; }
    ds.forEach(k => S.offD.add(k)); renderCal(); app.renderSum && app.renderSum();
    toast(`${h.dataset.h} ${ds.length}일을 휴관일로 지정했습니다`); return;
  }
  const b = e.target.closest('button[data-k]'); if (!b) return;
  S.offD.delete(b.dataset.k); renderCal(); app.renderSum && app.renderSum();
});
