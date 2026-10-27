/* =========================================================
   calendar.js — 운영 기간 달력 (이번 달 ~ 13개월 뒤까지, 위아래 스크롤)
   휴무는 '매주 쉬는 요일'만 받습니다. (계약 v1.3에 특정 휴무일 자리가 없음)
   ========================================================= */
import { $, S, WD, TODAY, MAXD, dkey, fmtD, isOff, isOffD, cleanOffD, parseD, rangeInfo, app } from '../core.js';

const monthIdx = (y, m) => (y - TODAY.getFullYear()) * 12 + m - TODAY.getMonth();   // 이번 달 = 0
const LAST = monthIdx(MAXD.getFullYear(), MAXD.getMonth());                          // 마지막 달 (예: 2027년 11월)

function monthHTML(y, m) {
  const first = new Date(y, m, 1), days = new Date(y, m + 1, 0).getDate();
  let h = `<div class="month" data-ym="${y}-${m}"><h3>${y}년 ${m + 1}월</h3><div class="grid7">` + WD.map((w, i) => `<div class="dw${i === 0 ? ' sun' : ''}" aria-hidden="true">${w}</div>`).join('');
  for (let i = 0; i < first.getDay(); i++) h += '<div class="d blank" aria-hidden="true"></div>';
  const e = S.end || S.start || new Date(0);
  for (let d = 1; d <= days; d++) {
    const dt = new Date(y, m, d), out = dt < TODAY || dt > MAXD;
    const inR = !!S.start && dt >= S.start && dt <= e, s = !!S.start && +dt === +S.start, en = !!S.start && +dt === +e, off = inR && isOff(dt);
    const offd = inR && isOffD(dt);
    let c = 'd'; if (inR && !s && !en) c += ' in'; if (s) c += ' s'; if (en) c += ' e'; if (off) c += ' off'; if (offd) c += ' offd';
    const st = s ? ', 시작일' : en ? ', 종료일' : offd ? ', 특정 휴무일' : off ? ', 휴무일' : inR ? ', 운영일' : '';
    h += `<button type="button" class="${c}" data-k="${dkey(dt)}" ${out ? 'disabled' : ''} aria-label="${m + 1}월 ${d}일 ${WD[dt.getDay()]}요일${st}"><span>${d}</span></button>`;
  }
  return h + '</div></div>';
}

export function renderCal() {
  /* 모든 달을 한 번에 그리고, 스크롤 위치는 그대로 유지 */
  const box = $('months'), keep = box.scrollTop;
  let h = '';
  for (let i = 0; i <= LAST; i++) { const t = new Date(TODAY.getFullYear(), TODAY.getMonth() + i, 1); h += monthHTML(t.getFullYear(), t.getMonth()); }
  box.innerHTML = h; box.scrollTop = keep;
  posLabel();
  const r = rangeInfo();
  $('rangeBox').innerHTML = `<small>선택한 기간</small><b>${S.start && !S.end ? fmtD(S.start) + ' ~ 종료일 선택' : r.text}</b><div class="ops">총 ${r.tot}일 중 휴무 ${r.off}일, <em>운영 ${r.tot - r.off}일</em></div>`;
  cleanOffD();
  const ks = [...S.offD].sort();
  $('offList').innerHTML = ks.length
    ? ks.map(k => { const d = parseD(k); return `<span>${d.getMonth() + 1}.${d.getDate()}(${WD[d.getDay()]})<button type="button" data-k="${k}" aria-label="${d.getMonth() + 1}월 ${d.getDate()}일 휴무 취소">✕</button></span>`; }).join('')
    : '<span class="empty">지정한 휴무일이 없습니다</span>';
  document.querySelectorAll('.calmode [data-m]').forEach(b => b.setAttribute('aria-checked', b.dataset.m === S.calMode));
  $('months').classList.toggle('offmode', S.calMode === 'off');
  $('wd').innerHTML = WD.map((w, i) => `<button type="button" data-w="${i}" aria-pressed="${S.offW.has(i)}" aria-label="매주 ${w}요일 휴무">${w}</button>`).join('') + `<button type="button" class="none" id="wdNone">휴무 없음</button>`;
}
/* 지금 보이는 맨 위 달 이름 · 위/아래 버튼 상태 */
function posLabel() {
  const box = $('months'), ms = [...box.querySelectorAll('.month')]; if (!ms.length) return;
  const top = box.getBoundingClientRect().top; let cur = ms[0];
  for (const m of ms) { if (m.getBoundingClientRect().top - top < 40) cur = m; }
  const [y, mo] = cur.dataset.ym.split('-').map(Number);
  $('calPos').textContent = `${y}년 ${mo + 1}월`;
  $('calPrev').disabled = box.scrollTop < 4; $('calNext').disabled = box.scrollTop + box.clientHeight >= box.scrollHeight - 4;
}
/* 처음 열 때 / 미리 고른 기간이 있으면 그 달이 보이게 */
export function scrollCalTo(d) {
  const box = $('months'), el = d && box.querySelector(`[data-ym="${d.getFullYear()}-${d.getMonth()}"]`);
  if (el) box.scrollTop = el.offsetTop - box.offsetTop - 4; posLabel();
}
app.scrollCalTo = scrollCalTo;
app.renderCal = renderCal;

/* 위/아래 버튼: 한 줄(두 달)씩 스크롤 · 위아래 스크롤만 사용 */
function moveView(dir) {
  const box = $('months'), m = box.querySelector('.month'); if (!m) return;
  box.scrollBy({ top: dir * (m.offsetHeight + 24), behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
}
$('calPrev').onclick = () => moveView(-1); $('calNext').onclick = () => moveView(1);
$('months').addEventListener('scroll', () => requestAnimationFrame(posLabel), { passive: true });

$('months').addEventListener('click', e => {
  const b = e.target.closest('.d'); if (!b || b.disabled) return;
  const [y, mo, da] = b.dataset.k.split('-').map(Number), d = new Date(y, mo - 1, da), hint = $('modeHint');
  /* 휴무일 지정 모드: 기간 안의 운영일만 켜고 끄기 */
  if (S.calMode === 'off') {
    const e = S.end || S.start, k = b.dataset.k;
    if (!S.start || d < S.start || d > e) { hint.textContent = '휴무일은 고른 기간 안에서만 지정할 수 있습니다.'; return; }
    if (!S.offD.has(k) && isOff(d)) { hint.textContent = '이미 매주 쉬는 요일입니다.'; return; }
    S.offD.has(k) ? S.offD.delete(k) : S.offD.add(k);
    hint.textContent = S.offD.has(k) ? `${mo}월 ${da}일을 휴무일로 지정했습니다.` : `${mo}월 ${da}일 휴무를 취소했습니다.`;
    renderCal(); app.renderSum(); const nb = $('months').querySelector(`[data-k="${k}"]`); nb && nb.focus(); return;
  }
  if (!S.start || S.end) { S.start = d; S.end = null; hint.textContent = '종료일을 눌러주세요. 시작일을 다시 누르면 선택이 취소됩니다.'; }
  else if (+d === +S.start) { S.start = null; hint.textContent = '선택을 취소했습니다. 시작일부터 다시 눌러주세요.'; }
  else if (d < S.start) { S.start = d; }
  else { S.end = d; hint.textContent = '기간을 골랐습니다. 다른 날짜를 누르면 그 날부터 다시 선택합니다.'; }
  renderCal(); app.renderSum();
  const nb = $('months').querySelector(`[data-k="${b.dataset.k}"]`); nb && nb.focus();
});

$('wd').addEventListener('click', e => {
  const b = e.target.closest('button'); if (!b) return;
  if (b.id === 'wdNone') { S.offW.clear(); }
  else { const w = +b.dataset.w; S.offW.has(w) ? S.offW.delete(w) : S.offW.add(w); }
  renderCal(); app.renderSum();
});


/* 달력 누르기 모드 · 특정 휴무일 지우기 */
document.querySelector('.calmode').addEventListener('click', e => {
  const b = e.target.closest('[data-m]'); if (!b) return;
  S.calMode = b.dataset.m;
  $('modeHint').textContent = S.calMode === 'off' ? '쉬는 날을 눌러주세요. 다시 누르면 취소됩니다.' : '시작일과 종료일을 차례로 눌러주세요. 달력은 위아래로 스크롤해서 넘깁니다.';
  renderCal();
});
$('offList').addEventListener('click', e => { const b = e.target.closest('button[data-k]'); if (!b) return; S.offD.delete(b.dataset.k); renderCal(); app.renderSum(); });
