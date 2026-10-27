/* =========================================================
   globe.js — 유기적인 점 구체 + 파동 + 인공위성 궤도 (Canvas)
   마우스 위치에 따라 살짝 기울어집니다 (3D parallax tilt)

   사용: mountGlobe(canvas, { progress: () => 0~100 | null, satellites: 3, dense: true })
   ========================================================= */
import { reduce } from '../core.js';

const MAG = [230, 0, 126], VIO = [139, 92, 246], CYA = [34, 211, 238];
const mix = (a, b, t) => a.map((v, i) => Math.round(v + (b[i] - v) * t));
const rgba = (c, a) => `rgba(${c[0]},${c[1]},${c[2]},${a})`;
function grad3(t) { return t < .5 ? mix(MAG, VIO, t * 2) : mix(VIO, CYA, (t - .5) * 2); }

/* 위성 글로우 이미지 (shadowBlur 대신 — 훨씬 가볍게) */
const glows = {};
function glow(c) {
  const k = c.join(); if (glows[k]) return glows[k];
  const cv = document.createElement('canvas'); cv.width = cv.height = 32; const g = cv.getContext('2d');
  const r = g.createRadialGradient(16, 16, 0, 16, 16, 16); r.addColorStop(0, rgba(c, .9)); r.addColorStop(.35, rgba(c, .35)); r.addColorStop(1, rgba(c, 0));
  g.fillStyle = r; g.fillRect(0, 0, 32, 32); return (glows[k] = cv);
}

/* 마우스 위치는 모든 구체가 같이 씁니다 */
const pointer = { x: 0, y: 0 };
addEventListener('pointermove', e => { pointer.x = e.clientX / innerWidth - .5; pointer.y = e.clientY / innerHeight - .5; }, { passive: true });

export function mountGlobe(cv, opts = {}) {
  const ctx = cv.getContext('2d');
  const o = { satellites: 3, dense: true, ripple: true, ...opts };
  let W = 0, H = 0, dpr = 1, t = Math.random() * 10, raf = 0, tiltX = 0, tiltY = 0, last = 0, alive = true;

  /* 구 표면의 점 (위도 × 경도) */
  const pts = [];
  const LAT = o.dense ? 16 : 11, LON = o.dense ? 34 : 24;
  for (let i = 1; i < LAT; i++) { const la = -Math.PI / 2 + Math.PI * i / LAT; const n = Math.max(6, Math.round(LON * Math.cos(la))); for (let j = 0; j < n; j++) pts.push([la, Math.PI * 2 * j / n]); }
  const sats = Array.from({ length: o.satellites }, (_, i) => ({ inc: [.35, -.55, 1.05][i % 3], rot: [0, 1.3, 2.4][i % 3], r: [1.32, 1.5, 1.68][i % 3], sp: [.55, -.38, .27][i % 3], ph: i * 2.1, col: [MAG, VIO, CYA][i % 3] }));

  function resize() {
    dpr = Math.min(2, devicePixelRatio || 1); W = cv.clientWidth; H = cv.clientHeight;
    cv.width = W * dpr; cv.height = H * dpr; ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }
  const ro = new ResizeObserver(resize); ro.observe(cv); resize();
  let vis = true; const io = new IntersectionObserver(es => { vis = es[0].isIntersecting; }); io.observe(cv);

  function frame(now) {
    if (!alive) return;
    raf = requestAnimationFrame(frame);
    if (!vis || !cv.offsetParent) { last = 0; return; }   // 화면에 안 보이면 쉬기
    const dt = Math.min(50, now - (last || now)); last = now;
    if (!reduce) t += dt / 1000;
    tiltX += (pointer.y * .5 - tiltX) * .05; tiltY += (pointer.x * .6 - tiltY) * .05;
    draw();
  }

  function draw() {
    ctx.clearRect(0, 0, W, H);
    const cx = W / 2, cy = H / 2, R = Math.min(W, H) * .3;
    const cosX = Math.cos(tiltX + .35), sinX = Math.sin(tiltX + .35);
    const spin = t * .18 + tiltY;

    /* 바닥 빛 */
    const g = ctx.createRadialGradient(cx, cy, R * .2, cx, cy, R * 1.9);
    g.addColorStop(0, 'rgba(230,0,126,.10)'); g.addColorStop(.5, 'rgba(139,92,246,.06)'); g.addColorStop(1, 'rgba(34,211,238,0)');
    ctx.fillStyle = g; ctx.beginPath(); ctx.arc(cx, cy, R * 1.9, 0, 7); ctx.fill();

    /* 파동 (ripple) */
    if (o.ripple) for (let k = 0; k < 3; k++) {
      const p = ((t * .35 + k / 3) % 1); const rr = R * (1.02 + p * .95);
      ctx.strokeStyle = rgba(grad3(p), (1 - p) * .35); ctx.lineWidth = 1.2; ctx.beginPath(); ctx.arc(cx, cy, rr, 0, 7); ctx.stroke();
    }

    /* 뒤쪽 궤도 + 점 구체 + 앞쪽 궤도 순서로 그리기 */
    drawOrbits(cx, cy, R, cosX, sinX, -1);
    for (const [la, lo] of pts) {
      const wave = 1 + .045 * Math.sin(la * 3 + t * 1.6) * Math.cos(lo * 2 - t * 1.1);   // 유기적인 출렁임
      const L = lo + spin, r = R * wave;
      let x = r * Math.cos(la) * Math.sin(L), y = r * Math.sin(la), z = r * Math.cos(la) * Math.cos(L);
      const y2 = y * cosX - z * sinX, z2 = y * sinX + z * cosX; y = y2; z = z2;
      const front = (z / r + 1) / 2;                                  // 0(뒤) ~ 1(앞)
      const c = grad3(((Math.sin(L) + 1) / 2) * .9);
      ctx.fillStyle = rgba(c, .12 + front * .78);
      ctx.beginPath(); ctx.arc(cx + x, cy + y, .6 + front * 1.9 * (R / 120), 0, 7); ctx.fill();
    }
    drawOrbits(cx, cy, R, cosX, sinX, 1);

    /* 진행률 링 (검증 중 화면) */
    const pg = o.progress ? o.progress() : null;
    if (pg !== null && pg !== undefined) {
      const rr = R * 1.16, a0 = -Math.PI / 2, a1 = a0 + Math.PI * 2 * Math.max(0, Math.min(100, pg)) / 100;
      ctx.lineCap = 'round'; ctx.lineWidth = Math.max(4, R * .045);
      ctx.strokeStyle = 'rgba(15,23,42,.06)'; ctx.beginPath(); ctx.arc(cx, cy, rr, 0, 7); ctx.stroke();
      const lg = ctx.createLinearGradient(cx - rr, cy - rr, cx + rr, cy + rr);
      lg.addColorStop(0, '#E6007E'); lg.addColorStop(.6, '#8B5CF6'); lg.addColorStop(1, '#22D3EE');
      ctx.strokeStyle = lg;
      ctx.beginPath(); ctx.arc(cx, cy, rr, a0, a1); ctx.stroke();
      ctx.fillStyle = '#fff'; ctx.beginPath(); ctx.arc(cx + rr * Math.cos(a1), cy + rr * Math.sin(a1), ctx.lineWidth * .32, 0, 7); ctx.fill();
    }
  }

  function drawOrbits(cx, cy, R, cosX, sinX, side) {
    for (const s of sats) {
      const ci = Math.cos(s.inc), si = Math.sin(s.inc), cr = Math.cos(s.rot + tiltY * .6), sr = Math.sin(s.rot + tiltY * .6), rr = R * s.r;
      const P = a => {                                                   // 궤도 위 한 점의 화면 좌표
        let x = rr * Math.cos(a), y = 0, z = rr * Math.sin(a);
        let y1 = y * ci - z * si, z1 = y * si + z * ci; y = y1; z = z1;
        let x1 = x * cr - y * sr, y2 = x * sr + y * cr; x = x1; y = y2;
        const y3 = y * cosX - z * sinX, z3 = y * sinX + z * cosX;
        return [cx + x, cy + y3, z3];
      };
      // 궤도 선 (앞/뒤 나눠서)
      ctx.setLineDash([2, 6]); ctx.lineWidth = 1; ctx.strokeStyle = rgba(s.col, side > 0 ? .35 : .14);
      ctx.beginPath(); let started = false;
      for (let k = 0; k <= 96; k++) { const p = P(Math.PI * 2 * k / 96); if ((p[2] >= 0) === (side > 0)) { started ? ctx.lineTo(p[0], p[1]) : ctx.moveTo(p[0], p[1]); started = true; } else started = false; }
      ctx.stroke(); ctx.setLineDash([]);
      // 위성 + 꼬리
      const a = s.ph + t * s.sp, head = P(a);
      if ((head[2] >= 0) !== (side > 0)) continue;
      for (let k = 14; k >= 1; k--) { const q = P(a - Math.sign(s.sp) * k * .045); ctx.fillStyle = rgba(s.col, (1 - k / 14) * .35); ctx.beginPath(); ctx.arc(q[0], q[1], 2.4 * (1 - k / 16), 0, 7); ctx.fill(); }
      const sp = glow(s.col); ctx.drawImage(sp, head[0] - 16, head[1] - 16, 32, 32);
      ctx.fillStyle = '#fff'; ctx.beginPath(); ctx.arc(head[0], head[1], 3.6, 0, 7); ctx.fill();
      ctx.fillStyle = rgba(s.col, 1); ctx.beginPath(); ctx.arc(head[0], head[1], 2.2, 0, 7); ctx.fill();
    }
  }

  raf = requestAnimationFrame(frame);
  if (reduce) setTimeout(draw, 50);
  return { stop() { alive = false; cancelAnimationFrame(raf); ro.disconnect(); io.disconnect(); } };
}
