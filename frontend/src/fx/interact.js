/* =========================================================
   interact.js — 커스텀 커서 + 데이터 포인트 호버(확대·툴팁·파동)
   - 차트 위: 커서가 커지며 'ANALYZE'
   - 선택 가능한 것(칩·달력·시간 휠·시설 목록): 'SELECT'
   - 지도 위: 'EXPLORE'
   터치 기기·동작 줄이기 설정에서는 꺼집니다.
   ========================================================= */
import { reduce } from '../core.js';

const fine = matchMedia('(hover:hover) and (pointer:fine)').matches;

/* ---------- 데이터 포인트 툴팁 + 파동 ---------- */
const tip = document.createElement('div'); tip.className = 'dtip'; tip.setAttribute('role', 'presentation'); tip.hidden = true;
document.body.appendChild(tip);
let curDp = null;
document.addEventListener('pointerover', e => {
  const dp = e.target.closest?.('.dp'); if (!dp || dp === curDp) return;
  curDp?.classList.remove('hot'); curDp = dp; dp.classList.add('hot');
  if (dp.dataset.tip) { tip.innerHTML = dp.dataset.tip; tip.hidden = false; }
});
document.addEventListener('pointerout', e => {
  const dp = e.target.closest?.('.dp'); if (!dp || dp.contains(e.relatedTarget)) return;
  dp.classList.remove('hot'); if (curDp === dp) curDp = null; tip.hidden = true;
});
document.addEventListener('pointermove', e => {
  if (tip.hidden) return;
  const x = Math.min(innerWidth - tip.offsetWidth - 12, e.clientX + 16), y = Math.max(8, e.clientY - tip.offsetHeight - 14);
  tip.style.transform = `translate(${x}px,${y}px)`;
}, { passive: true });
addEventListener('scroll', () => { tip.hidden = true; }, { passive: true });

function pulse(el) {
  const r = el.getBoundingClientRect(), cx = r.left + r.width / 2, cy = r.top + Math.min(r.height / 2, 24);
  for (let k = 0; k < 2; k++) {
    const p = document.createElement('i'); p.className = 'wpulse';
    p.style.left = cx + 'px'; p.style.top = cy + 'px'; p.style.animationDelay = k * 180 + 'ms';
    document.body.appendChild(p); setTimeout(() => p.remove(), 1100 + k * 180);
  }
}

/* ---------- 커스텀 커서 ---------- */
if (false && fine && !reduce) {   // 커스텀 커서 꺼둠 (2026-10-10 요청)
  const cur = document.createElement('div'); cur.className = 'ccur'; cur.innerHTML = '<span></span>'; cur.setAttribute('aria-hidden', 'true');
  document.body.appendChild(cur);
  const lab = cur.firstChild;
  let x = -100, y = -100, tx = -100, ty = -100, mode = '';
  const RULES = [
    ['.dp, .rv svg, .kwr-ages, .au-bars, .waffle', 'ANALYZE'],
    ['#city', 'EXPLORE'],
    ['.pchip, .grid7 .d, .wheel, .wd button, #ac li, .mode button, .seg button', 'SELECT']
  ];
  addEventListener('pointermove', e => {
    tx = e.clientX; ty = e.clientY;
    const t = e.target; let m = '';
    for (const [sel, name] of RULES) if (t.closest?.(sel)) { m = name; break; }
    if (m !== mode) { mode = m; cur.classList.toggle('big', !!m); lab.textContent = m; }
    cur.classList.add('on');
  }, { passive: true });
  document.addEventListener('pointerleave', () => cur.classList.remove('on'));
  addEventListener('pointerdown', () => cur.classList.add('press')); addEventListener('pointerup', () => cur.classList.remove('press'));
  (function loop() { x += (tx - x) * .22; y += (ty - y) * .22; cur.style.transform = `translate(${x}px,${y}px)`; requestAnimationFrame(loop); })();
}
