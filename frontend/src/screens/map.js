/* =========================================================
   map.js — 공간 시뮬레이션 지도 (행정동 육각형 + 이동 흐름 + 시간 흐름)
   ※ 행정동 위치는 시연용 배치입니다. 실제 서비스는 행정동 경계(GeoJSON) 필요

   부드럽게 움직이도록:
   - 육각형·라벨은 따로 그려 두고(정적 레이어) 매 프레임엔 복사만 합니다
   - 빛 알갱이는 미리 만든 글로우 이미지를 찍습니다 (shadowBlur 안 씀)
   - 지도가 화면 밖이면 그리기를 멈춥니다
   ========================================================= */
import { $, reduce, C } from '../core.js';

const cv = $('city'), ctx = cv.getContext('2d');
let W = 0, H = 0, dpr = 1, hexes = [], flows = [], T = 1, Ttarget = 1, running = false, visible = true, raf = 0, center = null, parts = [], last = 0, clock = 0;
let facilityName = '', BEF = [], AFT = [], PRE = {}, POST = {};
let layer = null, layerT = -1;                     // 정적 레이어 (육각형 + 라벨)
let focus = null;                                  // 강조할 행정동 이름들 (핵심 타깃 카드)
let kIn = 1, kOut = 1, kInT = 1, kOutT = 1, clockT = 0;   // 시간 흐름에 따른 도착/출발 세기, 슬라이더 시각

/* 시연용 행정동 배치 (q, r = 육각형 좌표) */
const DONG = [[0, 0, '소공동'], [1, 0, '명동'], [0, -1, '회현동'], [-1, 0, '정동'], [1, -1, '을지로동'], [-1, 1, '사직동'], [0, 1, '종로1·2·3·4가동'], [2, 0, '광희동'], [2, -1, '필동'], [-2, 1, '교남동'], [1, 1, '종로5·6가동'], [-1, -1, '남영동'], [3, -2, '성수1가2동'], [-4, 2, '서교동'], [-4, 1, '연남동'], [-3, 0, '신촌동'], [0, 3, '혜화동'], [-1, 3, '삼청동'], [1, -3, '이태원1동'], [-2, -2, '여의동'], [3, 1, '신당동'], [2, 2, '창신1동']];
const FREE = [[-3, 3], [3, -1], [-2, -1], [2, -3], [4, 0], [-4, 0]];

function hash(s) { let h = 7; for (const c of s) h = (h * 31 + c.charCodeAt(0)) % 2147483647; return h; }
function rng(seed) { return () => { seed = (seed * 16807) % 2147483647; return (seed - 1) / 2147483646; }; }
function hcol(v, mx) { const t = Math.min(1, v / mx); const st = C.hex; const k = t * 3, i = Math.min(2, Math.floor(k)), f = k - i; const c = st[i].map((x, j) => Math.round(x + (st[i + 1][j] - x) * f)); return `rgb(${c})`; }

/* 글로우 알갱이 이미지 (색마다 한 번만 만들기) */
const sprites = {};
function sprite(col) {
  if (sprites[col]) return sprites[col];
  const s = document.createElement('canvas'), n = 32; s.width = s.height = n; const g = s.getContext('2d');
  const r = g.createRadialGradient(n / 2, n / 2, 0, n / 2, n / 2, n / 2);
  r.addColorStop(0, '#ffffff'); r.addColorStop(.18, col); r.addColorStop(.45, col + '66'); r.addColorStop(1, col + '00');
  g.fillStyle = r; g.fillRect(0, 0, n, n); return (sprites[col] = s);
}

/** 결과 JSON의 inflow 블록으로 지도 데이터 설정 */
export function setMapData(inflow, facName) {
  facilityName = facName;
  BEF = inflow.before_visit.map(x => x.name); AFT = inflow.after_visit.map(x => x.name);
  PRE = Object.fromEntries(inflow.before_visit.map(x => [x.name, [x.baseline_share * 100, x.expected_share * 100]]));
  POST = Object.fromEntries(inflow.after_visit.map(x => [x.name, [x.baseline_share * 100, x.expected_share * 100]]));
}

function buildMap() {
  dpr = Math.min(2, window.devicePixelRatio || 1); W = cv.clientWidth; H = cv.clientHeight;
  cv.width = W * dpr; cv.height = H * dpr; ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  const R = Math.max(26, Math.min(W, H) / 15), hw = Math.sqrt(3) * R; center = { x: W / 2, y: H / 2 };
  const rnd = rng(11); hexes = [];
  const names = new Map(DONG.map(d => [d[0] + ',' + d[1], d[2]]));
  let fi = 0;
  [...new Set([...BEF, ...AFT])].forEach(n => { if (![...names.values()].includes(n) && fi < FREE.length) { names.set(FREE[fi][0] + ',' + FREE[fi][1], n); fi++; } });
  const toXY = (q, r) => ({ x: center.x + hw * (q + r / 2), y: center.y + 1.5 * R * r });
  for (let r = -8; r <= 8; r++) for (let q = -14; q <= 14; q++) {
    const p = toXY(q, r); if (p.x < -hw || p.x > W + hw || p.y < -R * 2 || p.y > H + R * 2) continue;
    const d = Math.hypot(p.x - center.x, p.y - center.y) / R, nm = names.get(q + ',' + r) || null;
    let b = Math.max(0, .75 * Math.exp(-d / 3.2) + rnd() * .12), a = b * .85;
    if (nm) { if (PRE[nm] || POST[nm]) { b = Math.min(1, b + .25); a = Math.min(1, a + .25); }
      const g = (POST[nm]?.[1] || 0) - (POST[nm]?.[0] || 0) + (PRE[nm]?.[1] || 0) - (PRE[nm]?.[0] || 0); if (g > 0) a = Math.min(1, a + g / 12); }
    hexes.push({ ...p, R, b, a, name: nm });
  }
  const pos = n => hexes.find(x => x.name === n) || center;
  flows = [...BEF.map(n => ({ from: pos(n), to: center, v: PRE[n], col: C.flowIn, dir: 'in', name: n })), ...AFT.map(n => ({ from: center, to: pos(n), v: POST[n], col: C.flowOut, dir: 'out', name: n }))];
  flows.forEach(f => {
    const mx = (f.from.x + f.to.x) / 2, my = (f.from.y + f.to.y) / 2, dx = f.to.x - f.from.x, dy = f.to.y - f.from.y, s = f.dir === 'in' ? .25 : -.25;
    f.c = { x: mx - dy * s, y: my + dx * s };
    f.path = new Path2D(); f.path.moveTo(f.from.x, f.from.y); f.path.quadraticCurveTo(f.c.x, f.c.y, f.to.x, f.to.y);
  });
  const r2 = rng(hash(facilityName || 'x'));
  parts = flows.length ? Array.from({ length: 160 }, (_, i) => ({ f: i % flows.length, t: r2(), sp: .10 + r2() * .16, k: r2() })) : [];
  layer = document.createElement('canvas'); layer.width = W * dpr; layer.height = H * dpr; layerT = -1;
}
const bez = (f, t) => { const u = 1 - t; return { x: u * u * f.from.x + 2 * u * t * f.c.x + t * t * f.to.x, y: u * u * f.from.y + 2 * u * t * f.c.y + t * t * f.to.y }; };

/* 육각형 + 라벨 (T가 바뀔 때만 다시 그림) */
function drawLayer() {
  const g = layer.getContext('2d'); g.setTransform(dpr, 0, 0, dpr, 0, 0);
  g.fillStyle = '#FFFFFF'; g.fillRect(0, 0, W, H);
  for (const h of hexes) {
    g.beginPath(); for (let i = 0; i < 6; i++) { const a = Math.PI / 180 * (60 * i - 30); g.lineTo(h.x + h.R * Math.cos(a) * .96, h.y + h.R * Math.sin(a) * .96); } g.closePath();
    g.fillStyle = hcol(h.b + (h.a - h.b) * T, C.hexMax); g.fill(); g.strokeStyle = C.line; g.lineWidth = 2; g.stroke();
  }
  g.textAlign = 'center';
  for (const h of hexes) if (h.name && h.name !== '소공동') {
    const imp = BEF.includes(h.name) || AFT.includes(h.name), hl = focus && focus.includes(h.name);
    g.font = `${imp ? 700 : 500} 12px "SUIT Variable","IBM Plex Sans KR",sans-serif`; const w = g.measureText(h.name).width + 12;
    g.fillStyle = hl ? C.ink : 'rgba(255,255,255,.92)'; g.beginPath(); g.roundRect(h.x - w / 2, h.y - 9, w, 18, 9); g.fill();
    g.fillStyle = hl ? '#fff' : imp ? C.ink : C.muted; g.fillText(h.name, h.x, h.y + 4);
  }
  layerT = T;
}

function frame(now) {
  raf = 0; if (!running) return;
  const dt = Math.min(48, now - (last || now)) / 1000; last = now;
  if (visible) draw(dt);
  const moving = Math.abs(Ttarget - T) > .002 || Math.abs(kInT - kIn) > .003 || Math.abs(kOutT - kOut) > .003 || Math.abs(clockT - clock) > .001;
  if (moving) raf = requestAnimationFrame(frame); else last = 0;          // 바뀌는 게 없으면 멈춤
}
function draw(dt) {
  T += (Ttarget - T) * (reduce ? 1 : 1 - Math.pow(.02, dt));          // 프레임 속도와 무관한 부드러운 보간
  kIn += (kInT - kIn) * (1 - Math.pow(.004, dt)); kOut += (kOutT - kOut) * (1 - Math.pow(.004, dt)); clock += (clockT - clock) * (reduce ? 1 : 1 - Math.pow(.0005, dt));
  if (Math.abs(T - layerT) > .004 || layerT < 0) drawLayer();
  ctx.setTransform(1, 0, 0, 1, 0, 0); ctx.drawImage(layer, 0, 0); ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

  ctx.lineCap = 'round';
  for (const f of flows) {
    const v = f.v[0] + (f.v[1] - f.v[0]) * T, k = f.dir === 'in' ? kIn : kOut, dim = focus && !focus.includes(f.name) ? .18 : 1;
    const w = (1.5 + v * .42) * (.55 + k * .55);
    ctx.strokeStyle = f.col;
    ctx.globalAlpha = .16 * dim; ctx.lineWidth = w + 4; ctx.stroke(f.path);
    ctx.globalAlpha = (.35 + .6 * Math.min(1, k)) * dim; ctx.lineWidth = w; ctx.setLineDash([3, 10]); ctx.lineDashOffset = -clock * 26; ctx.stroke(f.path); ctx.setLineDash([]);
  }
  /* 빛 알갱이: 시간대 세기만큼만 보이기 */
  ctx.globalCompositeOperation = 'lighter';
  for (const p of parts) {
    const f = flows[p.f], k = f.dir === 'in' ? kIn : kOut, dim = focus && !focus.includes(f.name) ? .15 : 1;
    const pt = (p.t + clock * p.sp * 2.2) % 1;
    if (p.k > k * .95) continue;                                       // 붐비지 않는 시간엔 알갱이 수가 줄어듦
    const q = bez(f, pt), a = Math.sin(pt * Math.PI), s = 10 + a * 8;
    ctx.globalAlpha = (.35 + a * .65) * dim; ctx.drawImage(sprite(f.col), q.x - s / 2, q.y - s / 2, s, s);
  }
  ctx.globalCompositeOperation = 'source-over'; ctx.globalAlpha = 1;

  /* 시설 표시 + 맥박 (붐빌수록 크게) */
  const crowd = Math.max(kIn, kOut);                                   // 붐빌수록 시설 주변 원이 커짐 (맥박 반복 없음)
  ctx.fillStyle = C.hot; ctx.globalAlpha = .10 + crowd * .10;
  ctx.beginPath(); ctx.arc(center.x, center.y, 18 + crowd * 34, 0, 7); ctx.fill(); ctx.globalAlpha = 1;
  ctx.fillStyle = C.ink; ctx.beginPath(); ctx.arc(center.x, center.y, 14, 0, 7); ctx.fill();
  ctx.fillStyle = C.hot; ctx.beginPath(); ctx.arc(center.x, center.y, 7, 0, 7); ctx.fill();
  ctx.font = '700 13px "SUIT Variable","IBM Plex Sans KR",sans-serif'; ctx.textAlign = 'center';
  const w = ctx.measureText(facilityName).width + 18;
  ctx.fillStyle = C.ink; ctx.beginPath(); ctx.roundRect(center.x - w / 2, center.y + 20, w, 24, 12); ctx.fill();
  ctx.fillStyle = '#fff'; ctx.fillText(facilityName, center.x, center.y + 36);
}
function kick() { if (!raf && running) { last = 0; raf = requestAnimationFrame(frame); } }

export function mapState(s) {
  Ttarget = s === 'after' ? 1 : 0; if (reduce) T = Ttarget;
  $('segB').setAttribute('aria-pressed', s === 'before'); $('segA').setAttribute('aria-pressed', s === 'after');
  kick();
}
$('segB').onclick = () => mapState('before'); $('segA').onclick = () => mapState('after');

/** 핵심 타깃 동선 강조 (null이면 해제) */
export function setFocus(names) { focus = names; layerT = -1; kick(); }
/** 시간 흐름: 도착·출발 세기 (0~1.2) */
export function setFlowLevel(inK, outK, hour = 0) { kInT = inK; kOutT = outK; clockT = hour; if (reduce) { kIn = inK; kOut = outK; clock = hour; } kick(); }

export function startMap() {
  running = true; cancelAnimationFrame(raf); raf = 0; buildMap(); T = 0; Ttarget = 0; focus = null; mapState('before');
  setTimeout(() => mapState('after'), reduce ? 0 : 1200);
}
export function stopMap() { running = false; cancelAnimationFrame(raf); raf = 0; }

/* 화면 밖이면 멈추기 */
new IntersectionObserver(es => { visible = es[0].isIntersecting; if (visible) { layerT = -1; kick(); } }).observe(cv);
let rT;
addEventListener('resize', () => { clearTimeout(rT); rT = setTimeout(() => { if (!running) return; buildMap(); kick(); }, 150); });
