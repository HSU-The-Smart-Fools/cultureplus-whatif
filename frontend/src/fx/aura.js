/* =========================================================
   aura.js — 요약 카드 뒤의 은은한 오라 (정지 이미지, 한 번만 그림)
   - 성수기(봄·가을): 빛이 더 넓게 퍼짐
   - 야간 운영: 바이올렛 톤이 짙어짐
   - 증가율이 클수록 물결이 조금 더 큼
   ========================================================= */

let st = null;

export function startAura(cv, { growth = 0, night = false, peak = false } = {}) {
  stopAura();
  const ctx = cv.getContext('2d');
  const g = Math.max(0, Math.min(1, growth / 40));                 // 0~40% 증가 → 0~1
  const cols = night ? [[139, 92, 246], [230, 0, 126], [94, 211, 176]] : [[230, 0, 126], [139, 92, 246], [94, 211, 176]];
  const S = { cv, ctx, t: Math.random() * 20, last: 0, raf: 0, vis: true, W: 0, H: 0, g, peak, cols };
  const resize = () => { const s = .5; S.W = cv.clientWidth; S.H = cv.clientHeight; cv.width = Math.max(1, S.W * s); cv.height = Math.max(1, S.H * s); ctx.setTransform(s, 0, 0, s, 0, 0); };
  S.ro = new ResizeObserver(resize); S.ro.observe(cv); resize();
  st = S;
  S.ro.disconnect(); S.ro = new ResizeObserver(() => { resize(); draw(S); }); S.ro.observe(cv);
  draw(S);                                                   // 한 번만 그림 (반복 애니메이션 없음)
}

function draw(S) {
  const { ctx, W, H, t, g, peak, cols } = S;
  ctx.clearRect(0, 0, W, H);
  const spread = peak ? 1.15 : .9;
  const blobs = [
    [W * (.72 + .06 * Math.sin(t * .7)), H * (.45 + .10 * Math.cos(t * .5)), Math.max(W, H) * .42 * spread, cols[0], .16 + g * .08],
    [W * (.88 + .05 * Math.cos(t * .6)), H * (.20 + .08 * Math.sin(t * .8)), Math.max(W, H) * .30 * spread, cols[1], .14],
    [W * (.55 + .07 * Math.sin(t * .4 + 1)), H * (.85 + .05 * Math.cos(t * .9)), Math.max(W, H) * .28 * spread, cols[2], .10]
  ];
  for (const [x, y, r, c, a] of blobs) {
    const gr = ctx.createRadialGradient(x, y, 0, x, y, r);
    gr.addColorStop(0, `rgba(${c},${a})`); gr.addColorStop(1, `rgba(${c},0)`);
    ctx.fillStyle = gr; ctx.fillRect(0, 0, W, H);
  }
  for (let k = 0; k < 3; k++) {
    const c = cols[k], amp = H * (.035 + g * .03) * (1 - k * .2), base = H * (.70 + k * .07), freq = (1.6 + k * .5) / W * Math.PI * 2;
    ctx.beginPath(); ctx.moveTo(0, H);
    for (let x = 0; x <= W; x += 12) ctx.lineTo(x, base + Math.sin(x * freq + t * (1.2 + k * .4) + k) * amp + Math.sin(x * freq * .5 - t * .8) * amp * .5);
    ctx.lineTo(W, H); ctx.closePath();
    ctx.fillStyle = `rgba(${c},${.05 + k * .015})`; ctx.fill();
  }
}

export function stopAura() {
  if (!st) return; st.ro.disconnect(); st = null;
}
