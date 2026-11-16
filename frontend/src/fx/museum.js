/* =========================================================
   museum.js — 문화시설(미술관) 로우폴리 3D 모델 (Canvas 2D, 라이브러리 없음)

   한 엔진으로 네 군데에서 씁니다.
   - kind 'hero'    : 첫 화면. 낮/야간/주말 분위기, 광장 사람들, 시작 시 5초 쇼케이스
   - kind 'mini'    : 입력 화면 헤더의 작은 정지 그림
   - kind 'scan'    : 검증 중. 천천히 돌고, 스캔 빛이 오르내리고, 데이터 입자가 올라감
   - kind 'extrude' : 결과 요약. 평소(반투명 와이어) 위로 예상 방문만큼 마젠타 볼륨이 솟음

   첫 화면 'enter()': 정면으로 돌린 뒤 정문으로 카메라가 들어가며 입력 화면으로 이어짐
   검증 중 'finish()': 분석이 끝나면 정면에서 천천히 멈춤
   - kind 'build'   : 검증 중. 설계 도면(선)이 진행률만큼 아래부터 쌓이고 스캔 면이 훑음
                      → 완료되면 색이 채워진 완성 박물관(낮)으로 바뀌며 비스듬한 각도에서 멈춤

   움직임 원칙: 목표값까지 부드럽게 이동하면 멈춤. 계속 움직이는 건
   (1) 첫 화면 사람들 (2) 검증 중 스캔 — 둘 다 화면에 보일 때만.
   ========================================================= */
import { reduce } from '../core.js';
const BUILD_MAX = 14, BUILD_MIN = 4;   // 검증 중 박물관이 자라는 속도 (%p/초)

/* ---------- 모델 (y가 위쪽) ----------
   부품마다 하나의 볼록한 덩어리(상자·기둥·나무)로 만들고, 덩어리끼리는 겹치지 않게 배치합니다.
   → 그릴 때 '어느 덩어리가 앞인지'를 분리면으로 정확히 정할 수 있어 면이 깨져 보이지 않음 */
function box(x0, x1, y0, y1, z0, z1, col, skip = []) {
  const P = [[x0, y0, z0], [x1, y0, z0], [x1, y1, z0], [x0, y1, z0], [x0, y0, z1], [x1, y0, z1], [x1, y1, z1], [x0, y1, z1]];
  const q = (a, b, c, d, n, side) => ({ pts: [P[a], P[b], P[c], P[d]], n, col, side });
  return [q(4, 5, 6, 7, [0, 0, 1], 'front'), q(1, 0, 3, 2, [0, 0, -1], 'back'), q(5, 1, 2, 6, [1, 0, 0], 'right'),
    q(0, 4, 7, 3, [-1, 0, 0], 'left'), q(3, 7, 6, 2, [0, 1, 0], 'top')].filter(f => !skip.includes(f.side));
}
function gable(x0, x1, y0, h, z0, z1, col) {
  const xm = (x0 + x1) / 2, a = [x0, y0, z1], b = [x1, y0, z1], c = [xm, y0 + h, z1], d = [x0, y0, z0], e = [x1, y0, z0], f = [xm, y0 + h, z0];
  const sl = Math.hypot(xm - x0, h), nl = [-h / sl, (xm - x0) / sl, 0], nr = [h / sl, (xm - x0) / sl, 0];
  return [{ pts: [a, b, c], n: [0, 0, 1], col: 'ped', side: 'front' }, { pts: [e, d, f], n: [0, 0, -1], col }, { pts: [d, a, c, f], n: nl, col }, { pts: [b, e, f, c], n: nr, col }];
}
/* 팔각 기둥 (옆면 + 윗면) */
function prism(cx, cz, r, y0, y1, n, col) {
  const F = [], a0 = Math.PI / n, v = i => { const a = a0 + i * 2 * Math.PI / n; return [cx + Math.sin(a) * r, cz + Math.cos(a) * r]; };
  for (let i = 0; i < n; i++) {
    const [x0, z0] = v(i), [x1, z1] = v(i + 1), am = a0 + (i + .5) * 2 * Math.PI / n;
    F.push({ pts: [[x0, y0, z0], [x1, y0, z1], [x1, y1, z1], [x0, y1, z0]], n: [Math.sin(am), 0, Math.cos(am)], col, side: 'side' });
  }
  F.push({ pts: Array.from({ length: n }, (_, i) => { const [x, z] = v(i); return [x, y1, z]; }), n: [0, 1, 0], col, side: 'top' });
  return F;
}
/* 로우폴리 나무 잎 (위아래 뿔을 붙인 다면체) */
function crown(cx, cz, r, yb, ym, yt, n, col) {
  const F = [], ring = Array.from({ length: n }, (_, i) => { const a = i * 2 * Math.PI / n + .3; return [cx + Math.sin(a) * r, ym, cz + Math.cos(a) * r]; });
  const C = [cx, ym, cz], top = [cx, yt, cz], bot = [cx, yb, cz];
  const nrm = pts => {
    const [a, b, c] = pts, u = b.map((v, k) => v - a[k]), w = c.map((v, k) => v - a[k]);
    let n = [u[1] * w[2] - u[2] * w[1], u[2] * w[0] - u[0] * w[2], u[0] * w[1] - u[1] * w[0]];
    const m = pts.reduce((s, p) => s.map((v, k) => v + p[k] / pts.length), [0, 0, 0]);
    if (n[0] * (m[0] - C[0]) + n[1] * (m[1] - C[1]) + n[2] * (m[2] - C[2]) < 0) n = n.map(v => -v);
    const l = Math.hypot(...n); return n.map(v => v / l);
  };
  for (let i = 0; i < n; i++) {
    const a = ring[i], b = ring[(i + 1) % n];
    F.push({ pts: [a, b, top], n: nrm([a, b, top]), col, side: 'up' }, { pts: [b, a, bot], n: nrm([b, a, bot]), col, side: 'dn' });
  }
  return F;
}
function bbOf(fs) {
  const mn = [1e9, 1e9, 1e9], mx = [-1e9, -1e9, -1e9];
  for (const f of fs) for (const p of f.pts) for (let k = 0; k < 3; k++) { if (p[k] < mn[k]) mn[k] = p[k]; if (p[k] > mx[k]) mx[k] = p[k]; }
  return [mn, mx];
}
function buildModel({ plaza = true, trees = true } = {}) {
  const G = [], O = [];
  const add = fs => O.push({ faces: fs, bb: bbOf(fs) });
  const decal = (x0, x1, z0, z1, col) => G.push({ pts: [[x0, .3, z1], [x1, .3, z1], [x1, .3, z0], [x0, .3, z0]], n: [0, 1, 0], col, side: 'top' });
  if (plaza) {
    G.push(...box(-6.6, 6.6, 0, .3, -5.2, 5.6, 'plaza'));
    decal(-1.6, 1.6, 4.66, 5.6, 'pave');                                   // 정문 앞 보행로
    decal(-6.35, -4.4, 2.15, 5.35, 'lawn'); decal(4.4, 6.35, 2.15, 5.35, 'lawn');
    decal(-6.35, -4.4, -4.95, -2.55, 'lawn'); decal(4.4, 6.35, -4.95, -2.55, 'lawn');
  }
  /* 본관: 기단 · 계단 */
  add(box(-4.0, 4.0, .3, .62, -2.9, 3.9, 'base'));
  add(box(-2.3, 2.3, .3, .41, 4.38, 4.66, 'step')); add(box(-2.3, 2.3, .3, .52, 4.12, 4.38, 'step')); add(box(-2.3, 2.3, .3, .62, 3.9, 4.12, 'step'));
  /* 본관 몸체 · 옆 창 · 정문 */
  add(box(-3.4, 3.4, .62, 3.38, -2.6, 2.5, 'hall', ['top']));
  for (const z of [-1.7, -.3, 1.1]) { add(box(3.4, 3.45, 1.25, 2.8, z - .26, z + .26, 'glass')); add(box(-3.45, -3.4, 1.25, 2.8, z - .26, z + .26, 'glass')); }
  add(box(-.85, .85, .62, 2.42, 2.5, 2.54, 'door'));
  add(box(-1.05, 1.05, 2.42, 2.6, 2.5, 2.57, 'stone'));
  /* 열주: 받침 · 팔각 기둥 · 기둥머리 */
  for (let i = 0; i < 6; i++) {
    const x = -3 + i * 1.2;
    add(box(x - .27, x + .27, .62, .74, 3.18, 3.72, 'stone'));
    add(prism(x, 3.45, .19, .74, 2.86, 8, 'col'));
    add(box(x - .27, x + .27, 2.86, 3.0, 3.18, 3.72, 'stone'));
  }
  /* 엔타블러처 · 띠 · 처마 · 박공지붕 */
  add(box(-3.7, 3.7, 3.0, 3.38, 2.5, 3.82, 'ent'));
  add(box(-3.7, 3.7, 3.13, 3.24, 3.82, 3.85, 'frieze'));
  add(box(-3.9, 3.9, 3.38, 3.5, -2.8, 3.97, 'cornice'));
  add(gable(-3.9, 3.9, 3.5, 1.1, -2.8, 3.97, 'roof'));
  /* 동관: 유리 전시동 · 지붕판 · 현수막 */
  add(box(4.0, 4.25, .3, 2.0, -1.6, 1.2, 'wing'));
  add(box(4.25, 6.25, .3, 2.35, -2.2, 1.9, 'glass'));
  add(box(4.15, 6.35, 2.35, 2.5, -2.3, 2.0, 'slab'));
  add(box(4.55, 4.9, .95, 2.1, 1.9, 1.95, 'banner')); add(box(5.5, 5.85, .95, 2.1, 1.9, 1.95, 'banner'));
  /* 서관: 석조 별관 · 지붕판 · 가로 창 */
  add(box(-4.25, -4.0, .3, 1.8, -1.6, 1.0, 'wing'));
  add(box(-6.25, -4.25, .3, 2.1, -2.2, 1.5, 'annex'));
  add(box(-6.35, -4.15, 2.1, 2.24, -2.3, 1.6, 'slab'));
  add(box(-6.0, -4.5, 1.05, 1.65, 1.5, 1.53, 'glass'));
  if (plaza) {
    /* 가로등 · 벤치 */
    for (const x of [-1.95, 1.95]) { add(box(x - .04, x + .04, .3, 1.45, 5.11, 5.19, 'pole')); add(box(x - .12, x + .12, 1.45, 1.55, 5.03, 5.27, 'lamp')); }
    for (const x of [-3.7, 3.7]) add(box(x - .5, x + .5, .3, .44, 5.28, 5.5, 'bench'));
  }
  if (trees) [[-5.5, 3.3, 1], [-4.85, 4.75, .85], [5.45, 3.2, 1], [5.0, 4.75, .85], [-5.6, -3.9, 1.1], [5.6, -3.9, 1.1], [-4.9, -4.5, .8], [4.9, -4.5, .8]].forEach(([x, z, k]) => {
    add(box(x - .07, x + .07, .3, .78, z - .07, z + .07, 'trunk'));
    add(crown(x, z, .62 * k, .74, .78 + .55 * k, .8 + 1.5 * k, 7, 'tree'));
  });
  return { G, O };
}
function rngf(seed) { return () => { seed = (seed * 16807) % 2147483647; return (seed - 1) / 2147483646; }; }
/* 첫 화면 광장 사람 위치 (건물·계단과 겹치지 않는 곳) */
const PEOPLE = (() => {
  const r = rngf(42), out = [];
  for (let i = 0; i < 46; i++) {
    let x, z;
    if (i < 28) { x = -5.9 + r() * 11.8; z = 4.78 + r() * .62; }                                  // 앞 광장
    else if (i < 36) { x = (r() < .5 ? -1 : 1) * (2.5 + r() * 1.7); z = 4.0 + r() * .6; }         // 계단 양옆
    else { x = -3.6 + r() * 7.2; z = -5.0 + r() * 1.9; }                                         // 뒤편
    out.push({ x, z, ph: r() * 6.28, sp: .4 + r() * .6, c: i % 4 });
  }
  return out;
})();
const PCOL = ['#E6007E', '#8B5CF6', '#334155', '#22D3EE'];
/* 검증 중 (50~100%): 광장 가장자리에서 걸어와 모이는 사람들 · 일부는 계단을 올라 정문으로 들어감 */
const WALK = (() => {
  const r = rngf(11), out = [];
  for (let i = 0; i < 44; i++) {
    const side = i % 2 ? 1 : -1, enter = i % 4 === 0;
    const start = r() < .55 ? [side * (2.6 + r() * 3.6), 5.5] : [side * 6.5, 4.85 + r() * .5];
    const path = [start, [side * (.35 + r() * 1.0), 5.0 + r() * .35]];
    if (enter) path.push([side * .12 * r(), 4.5], [(r() - .5) * .3, 2.55]);
    else path.push([(r() < .5 ? -1 : 1) * (.2 + r() * 3.3), 4.74 + r() * .62]);
    let L = 0; const seg = path.slice(1).map((p, k) => { const l = Math.hypot(p[0] - path[k][0], p[1] - path[k][1]); L += l; return l; });
    out.push({ path, seg, L, enter, c: i % 4, ts: -1 });
  }
  return out;
})();
/* 계단·기단 위에서는 그 높이에 섬 */
const groundY = (x, z) => Math.abs(x) <= 2.3 && z < 4.66 ? (z >= 4.38 ? .41 : z >= 4.12 ? .52 : .62) : .3;
function walkAt(w, d) {
  let k = 0; while (k < w.seg.length - 1 && d > w.seg[k]) { d -= w.seg[k]; k++; }
  const a = w.path[k], b = w.path[k + 1], t = clamp01(d / w.seg[k]);
  return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];
}

/* ---------- 분위기 ---------- */
const MODES = {
  day: { light: [-.55, .8, .45], amb: .58, sun: .42, tint: [255, 255, 255], glow: 0, people: .12, pulse: 0, sparks: 0 },
  launch: { light: [-.45, .82, .5], amb: .6, sun: .42, tint: [255, 250, 252], glow: 0, people: .7, pulse: 1, sparks: .2 },
  night: { light: [.5, .7, .55], amb: .34, sun: .30, tint: [160, 168, 235], glow: 1, people: .75, pulse: .4, sparks: .7 },
  peak: { light: [.5, .7, .55], amb: .36, sun: .32, tint: [170, 172, 238], glow: 1, people: 1, pulse: .8, sparks: 1 },
  weekend: { light: [-.3, .85, .6], amb: .62, sun: .40, tint: [255, 244, 236], glow: 0, people: 1, pulse: .2, sparks: 0 }
};
const BASE = { plaza: [226, 230, 238], pave: [240, 238, 234], lawn: [196, 220, 204], base: [208, 211, 220], step: [232, 233, 238],
  hall: [243, 240, 234], stone: [236, 233, 226], col: [250, 248, 243], ent: [238, 235, 228], frieze: [206, 200, 190], cornice: [244, 242, 236],
  roof: [118, 128, 152], ped: [236, 232, 224], door: [52, 58, 78], glass: [170, 200, 228], slab: [234, 236, 242], wing: [216, 220, 229],
  annex: [228, 225, 220], banner: [230, 0, 126], pole: [100, 108, 126], lamp: [255, 238, 200], bench: [176, 156, 136], trunk: [146, 124, 104], tree: [142, 184, 162] };
const mix = (a, b, t) => a.map((v, i) => v + (b[i] - v) * t);
const norm = v => { const l = Math.hypot(...v); return v.map(x => x / l); };
const AMBER = [251, 191, 36];
const ANCHOR = [0, 1.5, 2.54];                                   // 정문 가운데
const LIGHT = [246, 246, 251];                                   // 문 안쪽 빛 = 입력 화면 바탕(#F3F5F8)에 가까운 밝은 색
/* 화면 맞춤: 어느 각도로 돌아도 광장 모서리·지붕이 잘리지 않는 크기 */
const PC = Math.cos(.55), PS = Math.sin(.55), REACH = 8.75, TOPY = 4.9;
function fitView(w, h) { const s = Math.min(w * .94 / (2 * REACH), h * .92 / (2 * REACH * PS + TOPY * PC)); return { s, ox: w / 2, oy: h / 2 + s * TOPY * PC / 2 }; }
const clamp01 = v => Math.max(0, Math.min(1, v));
/* 다각형을 높이 y = h 아래쪽만 남기도록 자름 (Sutherland–Hodgman, 한 평면) */
function clipBelow(pts, h) {
  const out = [];
  for (let i = 0; i < pts.length; i++) {
    const a = pts[i], b = pts[(i + 1) % pts.length], ia = a[1] <= h, ib = b[1] <= h;
    if (ia) out.push(a);
    if (ia !== ib) { const t = (h - a[1]) / (b[1] - a[1]); out.push([a[0] + (b[0] - a[0]) * t, h, a[2] + (b[2] - a[2]) * t]); }
  }
  return out;
}
const EIO = t => t < .5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;   // ease-in-out (cubic)
const EOUT = t => 1 - Math.pow(1 - t, 3);                                    // ease-out (cubic)

/* 글로우 이미지 */
const glows = {};
function glowImg(hex) {
  if (glows[hex]) return glows[hex];
  const c = document.createElement('canvas'); c.width = c.height = 32; const g = c.getContext('2d');
  const r = g.createRadialGradient(16, 16, 0, 16, 16, 16); r.addColorStop(0, hex + 'ee'); r.addColorStop(.35, hex + '66'); r.addColorStop(1, hex + '00');
  g.fillStyle = r; g.fillRect(0, 0, 32, 32); return (glows[hex] = c);
}

export function mountMuseum(cv, opts = {}) {
  const kind = opts.kind || 'hero';
  const model = buildModel({ plaza: kind !== 'extrude', trees: kind === 'hero' || kind === 'mini' || kind === 'build' });
  let ctx = cv.getContext('2d');
  const homeCv = cv;
  const st = {
    cam: null,                             // enter(): 정문 확대 카메라
    done: false, settle: false,            // finish(): 정면 정지
    solid: 0, solidT: 0,                   // build: 0 = 도면 · 1 = 완성
    wt: 0, nextSpawn: 0,                   // build: 걷는 사람 시계
    yaw: opts.yaw ?? 40, yawT: opts.yaw ?? 40, nudge: 0, nudgeT: 0,
    m: { ...MODES.day }, mT: MODES.day, t: 0,
    prog: 0, progShown: 0,                 // scan
    ext: 0, extT: 0, ratio: 1, ring: -1,   // extrude
    live: false, visible: true
  };
  let W = 0, H = 0, dpr = 1, raf = 0, last = 0;
  const resize = () => { if (st.cam) return; dpr = Math.min(2, devicePixelRatio || 1); W = cv.clientWidth; H = cv.clientHeight; cv.width = Math.max(1, W * dpr); cv.height = Math.max(1, H * dpr); render(); };
  const ro = new ResizeObserver(resize); ro.observe(cv);
  const io = new IntersectionObserver(es => { st.visible = es[0].isIntersecting; if (st.visible) kick(); }); io.observe(cv);

  const P = (p, s, ox, oy, yaw) => {
    const a = yaw * Math.PI / 180, ca = Math.cos(a), sa = Math.sin(a);
    const x = p[0] * ca + p[2] * sa, z = -p[0] * sa + p[2] * ca, y = p[1];
    const sx = ox + x * s, sy = oy - (y * PC - z * PS) * s, d = y * PS + z * PC, c = st.cam;
    if (!c || !c.persp || !c.T) return [sx, sy, d];
    /* 정문 확대 중: 정문보다 앞에 있는 것(기둥·계단)이 더 빨리 커지며 옆으로 비켜남 → 안으로 들어가는 느낌 */
    const den = 1 - (d - c.Ad) * c.persp, pf = 1 / Math.max(.08, den);
    return [c.T[0] + (sx - c.T[0]) * pf, c.T[1] + (sy - c.T[1]) * pf, d, den < .08];
  };
  const R = (n, yaw) => { const a = yaw * Math.PI / 180; return [n[0] * Math.cos(a) + n[2] * Math.sin(a), n[1], -n[0] * Math.sin(a) + n[2] * Math.cos(a)]; };
  const VIEW = [0, PS, PC];

  /* ---------- 그리는 순서 ----------
     바닥(광장·잔디·보행로)을 먼저, 그다음 덩어리들을 '앞뒤 관계' 순서로.
     두 덩어리가 화면에서 겹칠 때만 비교: 둘을 가르는 축(x·y·z)에서 보는 사람 쪽에 있는 덩어리가 나중(앞).
     덩어리 안의 면은 볼록체 + 뒷면 제거라 서로 가리지 않음 → 면이 깨지거나 뒤 물체가 앞으로 튀어나오지 않음 */
  const toViewer = yaw => { const a = yaw * Math.PI / 180; return [-Math.sin(a) * PC, PS, Math.cos(a) * PC]; };
  function cmp(a, b, v) {
    const [am, aM] = a.bb, [bm, bM] = b.bb;
    for (let k = 0; k < 3; k++) {
      if (Math.abs(v[k]) < 1e-4) continue;
      if (aM[k] <= bm[k] + 1e-6) return v[k] > 0 ? -1 : 1;
      if (bM[k] <= am[k] + 1e-6) return v[k] > 0 ? 1 : -1;
    }
    return a.dc <= b.dc ? -1 : 1;
  }
  function order(objs, yaw) {
    const v = toViewer(yaw), n = objs.length, after = objs.map(() => []), indeg = new Array(n).fill(0);
    for (let i = 0; i < n; i++) for (let j = i + 1; j < n; j++) {
      const a = objs[i].rect, b = objs[j].rect;
      if (a[2] <= b[0] || b[2] <= a[0] || a[3] <= b[1] || b[3] <= a[1]) continue;
      if (cmp(objs[i], objs[j], v) < 0) { after[i].push(j); indeg[j]++; } else { after[j].push(i); indeg[i]++; }
    }
    const used = new Array(n).fill(false), res = [];
    for (let k = 0; k < n; k++) {
      let best = -1;
      for (let i = 0; i < n; i++) if (!used[i] && !indeg[i] && (best < 0 || objs[i].dc < objs[best].dc)) best = i;
      if (best < 0) for (let i = 0; i < n; i++) if (!used[i] && (best < 0 || objs[i].dc < objs[best].dc)) best = i;   // 순환(드묾): 깊이로
      used[best] = true; res.push(objs[best]); for (const j of after[best]) indeg[j]--;
    }
    return res;
  }
  /* 면 목록: 바닥 → 덩어리(앞뒤 순) · extra = 사람처럼 직접 그리는 것 {bb, rect, dc, fn} */
  function prepare(s, ox, oy, yaw, ys = 1, extra = []) {
    const item = f => {
      const n = R(f.n, yaw); if (n[0] * VIEW[0] + n[1] * VIEW[1] + n[2] * VIEW[2] <= .02) return null;
      const pp = f.pts.map(p => P([p[0], p[1] * ys, p[2]], s, ox, oy, yaw));
      if (st.cam && pp.some(q => q[3])) return null;                     // 카메라 뒤로 지나간 면
      return { f, pp, n, ymin: Math.min(...f.pts.map(p => p[1])) };
    };
    const out = [];
    for (const f of model.G) { const it = item(f); if (it) { it.g = true; out.push(it); } }
    const objs = [];
    for (const o of model.O) {
      const its = []; for (const f of o.faces) { const it = item(f); if (it) its.push(it); }
      if (!its.length) continue;
      const rect = [1e9, 1e9, -1e9, -1e9];
      for (const it of its) for (const q of it.pp) { if (q[0] < rect[0]) rect[0] = q[0]; if (q[1] < rect[1]) rect[1] = q[1]; if (q[0] > rect[2]) rect[2] = q[0]; if (q[1] > rect[3]) rect[3] = q[1]; }
      const bb = ys === 1 ? o.bb : [[o.bb[0][0], o.bb[0][1] * ys, o.bb[0][2]], [o.bb[1][0], o.bb[1][1] * ys, o.bb[1][2]]];
      const c = P([(bb[0][0] + bb[1][0]) / 2, (bb[0][1] + bb[1][1]) / 2, (bb[0][2] + bb[1][2]) / 2], s, ox, oy, yaw);
      objs.push({ its, bb, rect, dc: c[2] });
    }
    objs.push(...extra);
    for (const o of order(objs, yaw)) { if (o.fn) out.push(o); else out.push(...o.its); }
    return out;
  }
  const path = pp => { ctx.beginPath(); pp.forEach((p, i) => i ? ctx.lineTo(p[0], p[1]) : ctx.moveTo(p[0], p[1])); ctx.closePath(); };
  const lerp = (a, b, t) => [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];

  /* 사람 한 명 (발 위치 x,y,z) — 그림자 · 몸 · 머리 */
  function person(x, y, z, col, alpha, s, ox, oy, yaw, bob = 0, glow = 0) {
    const f = P([x, y, z], s, ox, oy, yaw), p = P([x, y + bob, z], s, ox, oy, yaw);
    return {
      bb: [[x - .11, y, z - .11], [x + .11, y + .75, z + .11]], dc: P([x, y + .35, z], s, ox, oy, yaw)[2],
      rect: [p[0] - s * .14, p[1] - s * .52, p[0] + s * .14, f[1] + s * .06],
      fn: () => {
        if (alpha <= .01) return;
        const ga = ctx.globalAlpha;                                       // 바깥 투명도(완성 전환 등)를 곱해서 씀
        ctx.globalAlpha = ga * alpha * .16; ctx.fillStyle = '#0F172A'; ctx.beginPath(); ctx.ellipse(f[0], f[1], s * .13, s * .05, 0, 0, 7); ctx.fill();
        if (glow > .01) { ctx.globalAlpha = ga * glow * alpha; ctx.drawImage(glowImg(col), p[0] - s * .55, p[1] - s * .85, s * 1.1, s * 1.1); }
        ctx.globalAlpha = ga * alpha; ctx.fillStyle = col;
        ctx.beginPath(); ctx.arc(p[0], p[1] - s * .41, s * .1, 0, 7); ctx.fill();
        ctx.beginPath(); if (ctx.roundRect) ctx.roundRect(p[0] - s * .1, p[1] - s * .29, s * .2, s * .29, [s * .09, s * .09, s * .03, s * .03]); else ctx.rect(p[0] - s * .1, p[1] - s * .29, s * .2, s * .29); ctx.fill();
        ctx.globalAlpha = ga;
      }
    };
  }

  function solid(list, m) {
    const L = norm(m.light);
    for (const it of list) {
      if (it.fn) { it.fn(); continue; }
      const { f, pp, n } = it; let base = BASE[f.col] || BASE.stone;
      if (kind === 'scan' && f.col !== 'banner') {                       // 아래부터 색이 차오름
        const lv = st.progShown / 100 * 4.7; if (it.ymin > lv) { const g = (base[0] + base[1] + base[2]) / 3; base = [g + 6, g + 6, g + 10]; }
      }
      const lam = Math.max(0, n[0] * L[0] + n[1] * L[1] + n[2] * L[2]);
      let c = base.map((v, i) => v * (m.amb + m.sun * lam * 1.25) * (m.tint[i] / 255) + 18 * lam);
      const lit = f.col === 'glass' && f.side !== 'top' || f.col === 'door' && f.side === 'front' || f.col === 'lamp';
      if (lit && m.glow > .01) c = mix(c, AMBER.map(v => Math.min(255, v + 20)), m.glow * .82);
      if (f.col === 'col' && m.glow > .01) c = mix(c, [255, 226, 170], m.glow * .3);
      if (f.col === 'banner') c = mix([230, 0, 126], [255, 70, 170], m.glow * .5);
      if (st.cam && f.col === 'door' && f.side === 'front') c = mix(c, LIGHT, Math.min(1, st.cam.open * 1.4));   // 문 안쪽 빛
      const rgb = c.map(v => Math.max(0, Math.min(255, Math.round(v))));
      path(pp); ctx.fillStyle = `rgb(${rgb.join(',')})`; ctx.fill();
      ctx.strokeStyle = `rgba(${rgb.map(v => Math.round(v * .78)).join(',')},.55)`; ctx.lineWidth = .8; ctx.stroke();   // 같은 색 계열의 얇은 모서리
      /* 유리: 멀리언(세로 창살) + 가운데 가로대 */
      if (f.col === 'glass' && pp.length === 4 && f.side !== 'top') {
        const wd = Math.hypot(f.pts[1][0] - f.pts[0][0], f.pts[1][2] - f.pts[0][2]), ht = f.pts[2][1] - f.pts[1][1];
        const k = Math.max(1, Math.round(wd / .5));
        ctx.strokeStyle = `rgba(255,255,255,${.5 - m.glow * .25})`; ctx.lineWidth = 1; ctx.beginPath();
        for (let i = 1; i < k; i++) { const a = lerp(pp[0], pp[1], i / k), b = lerp(pp[3], pp[2], i / k); ctx.moveTo(a[0], a[1]); ctx.lineTo(b[0], b[1]); }
        if (ht > 1.2) { const a = lerp(pp[0], pp[3], .55), b = lerp(pp[1], pp[2], .55); ctx.moveTo(a[0], a[1]); ctx.lineTo(b[0], b[1]); }
        ctx.stroke();
      }
    }
  }

  function render() {
    if (!W) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0); ctx.clearRect(0, 0, W, H);
    const m = st.m, yaw = st.yaw + st.nudge;
    if (kind === 'extrude') return renderExtrude(yaw);
    if (kind === 'build') return renderBuild(yaw);
    const fr = st.cam ? st.cam.frame : null;
    let { s, ox, oy } = fitView(W, H);
    if (fr) {
      /* 원래 자리(frame)에서 그리던 그대로 시작 → 정문(ANCHOR)을 화면 가운데로 끌어오며 확대 */
      const f0 = fitView(fr.w, fr.h), s0 = f0.s, ox0 = fr.x + f0.ox, oy0 = fr.y + f0.oy, c = st.cam;
      const save = c.persp; c.persp = 0;
      const A = P(ANCHOR, s0, ox0, oy0, yaw); c.persp = save;
      const T = [A[0] + (W / 2 - A[0]) * c.center, A[1] + (H / 2 - A[1]) * c.center];
      s = s0 * c.Z; ox = T[0] - (A[0] - ox0) * c.Z; oy = T[1] - (A[1] - oy0) * c.Z; c.T = T; c.Ad = A[2];
    }
    /* 바닥 그림자 · 야간 바닥 빛 */
    ctx.save(); ctx.translate(ox, oy + s * .35); ctx.scale(1, .42);
    const sh = ctx.createRadialGradient(0, 0, 0, 0, 0, s * 8.5);
    sh.addColorStop(0, m.glow > .3 ? `rgba(251,191,36,${.14 * m.glow})` : 'rgba(15,23,42,.10)'); sh.addColorStop(1, 'rgba(15,23,42,0)');
    ctx.fillStyle = sh; ctx.beginPath(); ctx.arc(0, 0, s * 8.5, 0, 7); ctx.fill(); ctx.restore();
    /* 프로그램 시행 빛 (마젠타·바이올렛) */
    if (m.pulse > .02) {
      const c = P([0, 1.6, 2.6], s, ox, oy, yaw);
      const g = ctx.createRadialGradient(c[0], c[1], 0, c[0], c[1], s * 7);
      g.addColorStop(0, `rgba(230,0,126,${.16 * m.pulse})`); g.addColorStop(.5, `rgba(139,92,246,${.10 * m.pulse})`); g.addColorStop(1, 'rgba(139,92,246,0)');
      ctx.fillStyle = g; ctx.fillRect(0, 0, W, H);
    }
    /* 광장 사람들: 건물과 같은 앞뒤 순서로 그림 (뒤편 사람은 건물에 가려짐) */
    const camFade = st.cam ? clamp01(1 - (st.cam.Z - 1) / 3) : 1;      // 확대가 시작되면 광장 사람·입자는 비켜남
    const n = camFade > .01 ? Math.round(PEOPLE.length * m.people) : 0, crowd = [];
    for (let i = 0; i < n; i++) {
      const q = PEOPLE[i], wob = st.live && !reduce ? .18 : 0;
      const col = m.glow > .4 ? (q.c % 2 ? '#8B5CF6' : '#E6007E') : PCOL[q.c];
      const x = q.x + Math.sin(st.t * q.sp + q.ph) * wob, z = q.z + Math.cos(st.t * q.sp * .8 + q.ph) * wob * .6;
      crowd.push(person(x, groundY(x, z), z, col, Math.min(1, (m.people * PEOPLE.length - i) * .5) * camFade, s, ox, oy, yaw, 0, m.glow > .3 ? m.glow * .9 : 0));
    }
    const list = prepare(s, ox, oy, yaw, 1, crowd);
    solid(list, m);
    /* 입구 · 창문 따뜻한 불빛 번짐 (야간) */
    const gk = m.glow * (st.cam ? 1 - st.cam.open : 1);                  // 정문 확대 중엔 노란 번짐 대신 흰 빛으로
    if (gk > .02) {
      for (const [x, y, z, r] of [[5.25, 1.3, 1.9, 3.2], [0, 1.4, 2.6, 3.0]]) {
        const g = P([x, y, z], s, ox, oy, yaw), rr = s * r;
        const gr = ctx.createRadialGradient(g[0], g[1], 0, g[0], g[1], rr); gr.addColorStop(0, `rgba(251,191,36,${.32 * gk})`); gr.addColorStop(1, 'rgba(251,191,36,0)');
        ctx.fillStyle = gr; ctx.beginPath(); ctx.arc(g[0], g[1], rr, 0, 7); ctx.fill();
      }
    }
    /* 떠다니는 빛 입자 (야간 축제 분위기 / 검증 중 데이터 입자) */
    const sp = kind === 'scan' ? (st.done ? 0 : .25 + st.progShown / 100 * .75) : m.sparks * camFade;
    if (sp > .02) {
      const cnt = Math.round(40 * sp), r = rngf(7);
      for (let i = 0; i < cnt; i++) {
        const x = -6 + r() * 12, z = -4 + r() * 9, ph = r(), spd = .12 + r() * .18;
        const life = (ph + st.t * spd) % 1, y = .4 + life * 6.2;
        const p = P([x, y, z], s, ox, oy, yaw);
        ctx.globalAlpha = Math.sin(life * Math.PI) * .9;
        ctx.drawImage(glowImg(kind === 'scan' ? (i % 2 ? '#22D3EE' : '#E6007E') : (i % 3 ? '#FBBF24' : '#E6007E')), p[0] - 6, p[1] - 6, 12, 12);
      }
      ctx.globalAlpha = 1;
    }
    /* 정문 확대: 문 안쪽 빛이 번지고, 마지막엔 입력 화면 바탕색으로 덮음 */
    if (st.cam) {
      const c = st.cam, g = P(ANCHOR, s, ox, oy, yaw);
      if (c.open > .01) {
        const rr = Math.max(W, H) * (.25 + c.open * .9), gr = ctx.createRadialGradient(g[0], g[1], 0, g[0], g[1], rr);
        gr.addColorStop(0, `rgba(${LIGHT.join(',')},${.9 * c.open})`); gr.addColorStop(1, `rgba(${LIGHT.join(',')},0)`);
        ctx.fillStyle = gr; ctx.fillRect(0, 0, W, H);
        ctx.fillStyle = `rgba(${LIGHT.join(',')},${c.open * c.open * .9})`; ctx.fillRect(0, 0, W, H);   // 가장자리까지 고르게
      }
      if (c.fade > .001) { ctx.fillStyle = `rgba(${c.bg},${c.fade})`; ctx.fillRect(0, 0, W, H); }
    }
    /* 스캔 빛 (검증 중) — 끝나면 멈춘 건물만 */
    if (kind === 'scan' && !st.done) for (const [col, off] of [['230,0,126', 0], ['34,211,238', .5]]) {
      const k = (Math.sin((st.t * .9 + off * Math.PI)) + 1) / 2, y = .3 + k * 4.4;
      const a = P([-6.2, y, 0], s, ox, oy, yaw), b = P([6.2, y, 0], s, ox, oy, yaw), c = P([0, y, -4.8], s, ox, oy, yaw), d = P([0, y, 5.4], s, ox, oy, yaw);
      ctx.save(); ctx.globalCompositeOperation = 'lighter';
      ctx.strokeStyle = `rgba(${col},.85)`; ctx.lineWidth = 2; ctx.shadowColor = `rgba(${col},.9)`; ctx.shadowBlur = 10;
      ctx.beginPath(); ctx.moveTo(a[0], a[1]); ctx.lineTo(c[0], c[1]); ctx.lineTo(b[0], b[1]); ctx.lineTo(d[0], d[1]); ctx.closePath(); ctx.stroke();
      ctx.fillStyle = `rgba(${col},.07)`; ctx.fill(); ctx.restore();
    }
  }

  /* ---------- 검증 중: 0~50% 설계 도면이 쌓이고 스캔 → 완성 · 50~100% 사람들이 모여듦 ----------
     도면: 바닥 격자 + 진행 높이까지의 면은 반투명 마젠타 선, 그 위는 흐린 점선 윤곽
     스캔 면: 지금 쌓는 높이를 훑는 빛 · 50%에서 도면이 걷히고 실제 색 박물관이 나타남
     그 뒤 진행률만큼 사람이 광장 가장자리에서 걸어와 정문 앞에 모이고, 일부는 계단을 올라 들어감
     ★ 사람 수는 진행 표시일 뿐 예측 방문객 수가 아님 */
  const buildP = () => clamp01(st.progShown / 50);
  function walkers(s, ox, oy, yaw, k) {
    const out = [];
    for (const w of WALK) {
      if (w.ts < 0) continue;
      const d = reduce ? w.L : Math.min(w.L, (st.wt - w.ts) * 1.5);
      if (w.enter && d >= w.L - .02) continue;                            // 정문 안으로 들어감
      const [x, z] = walkAt(w, d), moving = d < w.L - .01;
      const fadeIn = reduce ? 1 : clamp01((st.wt - w.ts) / .35), fadeDoor = w.enter ? clamp01((z - 2.55) / .5) : 1;
      const bob = moving && !reduce ? Math.abs(Math.sin(d * 7)) * .05 : 0;
      out.push(person(x, groundY(x, z), z, PCOL[w.c], k * fadeIn * fadeDoor, s, ox, oy, yaw, bob));
    }
    return out;
  }
  function renderBuild(yaw) {
    const { s, ox, oy } = fitView(W, H), k = st.solid;
    const lv = .3 + buildP() * 4.35;                                    // 쌓인 높이 (바닥 .3 → 지붕 꼭대기 4.65)
    /* 바닥 격자 (도면) */
    if (k < .999) {
      ctx.save(); ctx.globalAlpha = 1 - k; ctx.strokeStyle = 'rgba(139,92,246,.16)'; ctx.lineWidth = 1;
      for (let i = -7; i <= 7; i++) {
        const a = P([i * .94, .3, -5.2], s, ox, oy, yaw), b = P([i * .94, .3, 5.6], s, ox, oy, yaw), c = P([-6.6, .3, i * .77 + .2], s, ox, oy, yaw), d = P([6.6, .3, i * .77 + .2], s, ox, oy, yaw);
        ctx.beginPath(); ctx.moveTo(a[0], a[1]); ctx.lineTo(b[0], b[1]); ctx.moveTo(c[0], c[1]); ctx.lineTo(d[0], d[1]); ctx.stroke();
      }
      ctx.restore();
    }
    const list = prepare(s, ox, oy, yaw, 1, k > .001 ? walkers(s, ox, oy, yaw, 1) : []);
    /* 완성: 실제 색 (낮) + 걸어오는 사람 */
    if (k > .001) {
      ctx.save(); ctx.globalAlpha = k;
      const sh = ctx.createRadialGradient(ox, oy + s * .35, 0, ox, oy + s * .35, s * 8.5); sh.addColorStop(0, 'rgba(15,23,42,.10)'); sh.addColorStop(1, 'rgba(15,23,42,0)');
      ctx.fillStyle = sh; ctx.fillRect(0, 0, W, H);
      solid(list, MODES.day); ctx.restore();                           // 사람도 건물과 같은 앞뒤 순서로
    }
    /* 도면 */
    if (k < .999) {
      const faces = list.filter(it => !it.fn);
      ctx.save(); ctx.globalAlpha = 1 - k;
      /* 1) 아직 안 쌓인 전체 윤곽: 흐린 점선 (설계도) */
      ctx.strokeStyle = 'rgba(139,92,246,.30)'; ctx.lineWidth = 1; ctx.setLineDash([3, 4]);
      for (const it of faces) { path(it.pp); ctx.stroke(); }
      ctx.setLineDash([]);
      /* 2) 쌓인 부분: 각 면을 높이 lv에서 잘라 그 아래만 채움 → 정말로 아래부터 올라감 */
      /* 바닥(광장·잔디)은 채우지 않고 얇은 도면선만 */
      for (const it of faces) if (it.g) { path(it.pp); ctx.fillStyle = 'rgba(139,92,246,.035)'; ctx.fill(); ctx.strokeStyle = 'rgba(139,92,246,.45)'; ctx.lineWidth = 1; ctx.stroke(); }
      for (const it of faces) {
        if (it.g || it.ymin >= lv) continue;
        const cut = clipBelow(it.f.pts, lv); if (cut.length < 3) continue;
        const pp = cut.map(q => P(q, s, ox, oy, yaw));
        const lam = Math.max(0, it.n[1] * .8 + it.n[2] * .4);
        path(pp); ctx.fillStyle = `rgba(214,0,118,${.10 + lam * .14})`; ctx.fill();
        ctx.strokeStyle = 'rgba(176,0,96,.8)'; ctx.lineWidth = 1.1; ctx.stroke();
      }
      /* 스캔 면: 지금 쌓는 높이 */
      if (buildP() < .995) {
        const corners = [[-6.3, lv, -2.9], [6.3, lv, -2.9], [6.3, lv, 4.1], [-6.3, lv, 4.1]].map(q => P(q, s, ox, oy, yaw));   // 건물 바닥 넓이만
        ctx.save(); ctx.globalCompositeOperation = 'lighter';
        ctx.beginPath(); corners.forEach((q, i) => i ? ctx.lineTo(q[0], q[1]) : ctx.moveTo(q[0], q[1])); ctx.closePath();
        ctx.fillStyle = 'rgba(230,0,126,.05)'; ctx.fill();
        ctx.strokeStyle = 'rgba(230,0,126,.75)'; ctx.lineWidth = 1.4; ctx.shadowColor = 'rgba(230,0,126,.9)'; ctx.shadowBlur = 12; ctx.stroke();
        /* 훑고 지나가는 빛줄기 */
        const t = (st.t * .6) % 1, a = P([-6.3 + t * 12.6, lv, -2.9], s, ox, oy, yaw), b = P([-6.3 + t * 12.6, lv, 4.1], s, ox, oy, yaw);
        ctx.strokeStyle = 'rgba(34,211,238,.95)'; ctx.shadowColor = 'rgba(34,211,238,.9)'; ctx.lineWidth = 2.4;
        ctx.beginPath(); ctx.moveTo(a[0], a[1]); ctx.lineTo(b[0], b[1]); ctx.stroke(); ctx.restore();
        /* 높이 눈금 */
        const g = P([6.6, lv, -2.9], s, ox, oy, yaw);
        ctx.fillStyle = 'rgba(176,0,96,.9)'; ctx.font = '600 11px "Plus Jakarta Sans Variable", sans-serif'; if (!st.done) ctx.fillText(`${Math.round(st.progShown)}%`, g[0] + 6, g[1] + 4);   // 완료 뒤에는 숨김 (왼쪽 100%와 어긋나 보이지 않게)
      }
      ctx.restore();
    }
  }

  /* ---------- 결과: 평소 와이어 + 예상 볼륨 ---------- */
  function renderExtrude(yaw) {
    const s = Math.min(W / 17, H / 9.8), ox = W / 2, oy = H * .76;
    const e = st.ext, ys = 1 + (st.ratio - 1) * e;
    /* 바닥 */
    ctx.save(); ctx.translate(ox, oy + s * .2); ctx.scale(1, .42);
    const sh = ctx.createRadialGradient(0, 0, 0, 0, 0, s * 8); sh.addColorStop(0, `rgba(230,0,126,${.10 + .10 * e})`); sh.addColorStop(1, 'rgba(230,0,126,0)');
    ctx.fillStyle = sh; ctx.beginPath(); ctx.arc(0, 0, s * 8, 0, 7); ctx.fill(); ctx.restore();
    /* 예상 볼륨(마젠타) + 평소 볼륨(바이올렛)
       평소 위로 솟은 마젠타 부분 = 늘어나는 만큼 → 높이 차이가 바로 보이도록 진하게 */
    const drawAfter = () => {
      if (e <= .01) return;
      const a = Math.min(1, e * 1.4);
      for (const it of prepare(s, ox, oy, yaw, ys)) {
        path(it.pp);
        const lam = Math.max(0, it.n[1] * .8 + it.n[2] * .4);
        ctx.fillStyle = `rgba(214,0,118,${(.30 + lam * .22) * a})`; ctx.fill();
        ctx.strokeStyle = `rgba(176,0,96,${.9 * a})`; ctx.lineWidth = 1.3; ctx.stroke();
      }
    };
    const drawBase = () => {
      for (const it of prepare(s, ox, oy, yaw, 1)) {
        path(it.pp); ctx.fillStyle = 'rgba(139,92,246,.10)'; ctx.fill();
        ctx.strokeStyle = 'rgba(139,92,246,.75)'; ctx.lineWidth = 1.2; ctx.stroke();
      }
    };
    /* 기존 값(반투명 보라)을 먼저, 시행 후 값(더 진한 분홍)을 그 앞에 */
    drawBase(); drawAfter();
    /* 높이 기준선 + 라벨: 평소는 오른쪽, 예상은 왼쪽 */
    const hB = 4.67, L0 = P([3.8, hB, 0], s, ox, oy, yaw), L1 = P([-3.8, hB * ys, 0], s, ox, oy, yaw);
    const xR = Math.max(L0[0], ox + s * 4.6) + s * 1.6, xL = Math.min(L1[0], ox - s * 4.6) - s * 1.6;
    ctx.setLineDash([5, 5]); ctx.lineWidth = 1.6;
    ctx.strokeStyle = 'rgba(91,33,182,.9)'; ctx.beginPath(); ctx.moveTo(L0[0], L0[1]); ctx.lineTo(xR, L0[1]); ctx.stroke();
    if (e > .05) { ctx.strokeStyle = 'rgba(190,0,104,.95)'; ctx.beginPath(); ctx.moveTo(xL, L1[1]); ctx.lineTo(L1[0], L1[1]); ctx.stroke(); }
    ctx.setLineDash([]);
    st.labels = { before: [xR, L0[1]], after: [xL, L1[1]] };
    opts.onLabels && opts.onLabels(st.labels, e);
    /* 호버 시 한 번 퍼지는 파동 */
    if (st.ring >= 0) {
      ctx.save(); ctx.translate(ox, oy); ctx.scale(1, .42);
      ctx.strokeStyle = `rgba(230,0,126,${(1 - st.ring) * .5})`; ctx.lineWidth = 2;
      ctx.beginPath(); ctx.arc(0, 0, s * (3 + st.ring * 6), 0, 7); ctx.stroke(); ctx.restore();
    }
  }

  /* ---------- 움직임 ---------- */
  function tick(now) {
    raf = 0; const dt = last ? Math.min(.05, (now - last) / 1000) : .016; last = now;
    const k = reduce ? 1 : 1 - Math.pow(.0025, dt);
    let moving = st.live && st.visible;
    if (st.live && !reduce) st.t += dt;
    if (st.settle) {                                                       // 정면까지 천천히 감속하며 멈춤
      const ks = reduce ? 1 : 1 - Math.pow(.12, dt), dy = st.yawT - st.yaw;
      st.yaw += Math.sign(dy) * Math.min(Math.abs(dy), Math.max(Math.abs(dy) * ks, dt * 6));
      if (Math.abs(st.yawT - st.yaw) < .02) { st.yaw = st.yawT; st.settle = false; st.live = false; }
      else moving = true;
    } else if (!st.cam) st.yaw += (st.yawT - st.yaw) * k;
    st.nudge += (st.nudgeT - st.nudge) * k;
    if (Math.abs(st.yawT - st.yaw) > .05 || Math.abs(st.nudgeT - st.nudge) > .05) moving = true;
    for (const key of ['amb', 'sun', 'glow', 'people', 'pulse', 'sparks']) { st.m[key] += (st.mT[key] - st.m[key]) * k; if (Math.abs(st.mT[key] - st.m[key]) > .002) moving = true; }
    for (const key of ['light', 'tint']) { st.m[key] = mix(st.m[key], st.mT[key], k); if (Math.abs(st.m[key][0] - st.mT[key][0]) > .3 || Math.abs(st.m[key][1] - st.mT[key][1]) > .01) moving = true; }
    if (kind === 'scan' || kind === 'build') {
      if (kind === 'build' && !reduce) {
        /* 검증 중: 서버 진행률은 끝에 99→100으로 한 번에 뛰므로, 박물관은 속도 상한을 두고 따라감
           (초당 최대 BUILD_MAX%p · 최소 BUILD_MIN%p → 0→100 최소 약 7초, 50→100 최소 약 3.5초) */
        const gap = st.prog - st.progShown, v = Math.min(BUILD_MAX, Math.max(BUILD_MIN, Math.abs(gap) * 1.2));
        st.progShown += Math.sign(gap) * Math.min(Math.abs(gap), v * dt);
      } else st.progShown += (st.prog - st.progShown) * (reduce ? 1 : 1 - Math.pow(.02, dt));
      if (Math.abs(st.prog - st.progShown) > .05) moving = true;
      if (st.live && !reduce && !st.settle) {
        if (kind === 'build') st.yawT = Math.round(st.yawT / 360) * 360 + Math.sin(st.t * .4) * 24;   // 검증 중: 정면을 중심으로 좌우 ±24°만 천천히
        else st.yawT += dt * 9;
      }
    }
    if (kind === 'build') {
      /* 50%: 도면이 다 쌓이면 완성 박물관으로 (약 1초) */
      const want = st.progShown >= 49.5 ? 1 : 0;
      st.solid += (want - st.solid) * (reduce ? 1 : 1 - Math.pow(.05, dt)); if (Math.abs(want - st.solid) > .002) moving = true;
      /* 50~100%: 화면에 보이는 진행률만큼 사람이 차례로 출발 (서버가 먼저 끝나도 한꺼번에 몰려 들어오지 않음) */
      st.wt += dt;
      const cp = clamp01((st.progShown - 50) / 50), want2 = Math.floor(cp * WALK.length + 1e-6);
      for (let i = 0; i < want2 && st.solid > .6; i++) {
        const w = WALK[i]; if (w.ts >= 0) continue;
        if (reduce || st.wt >= st.nextSpawn) { w.ts = st.wt; st.nextSpawn = st.wt + .16; } else break;
      }
      if (WALK.some((w, i) => (w.ts < 0 && i < want2) || (w.ts >= 0 && (st.wt - w.ts) * 1.5 < w.L + .5))) moving = true;
    }
    if (kind === 'extrude') {
      const ke = reduce ? 1 : 1 - Math.pow(.06, dt);                  // 약 1.6초에 걸쳐 솟음
      st.ext += (st.extT - st.ext) * ke; if (Math.abs(st.extT - st.ext) > .002) moving = true;
      if (st.ring >= 0) { st.ring += dt * 1.2; if (st.ring >= 1) st.ring = -1; else moving = true; }
    }
    if (st.visible || !st.live) render();
    if (moving) raf = requestAnimationFrame(tick); else last = 0;
  }
  const kick = () => { if (!raf) raf = requestAnimationFrame(tick); };

  if (kind === 'extrude' && !reduce) {
    cv.addEventListener('pointermove', e => { const r = cv.getBoundingClientRect(); st.nudgeT = ((e.clientX - r.left) / r.width - .5) * 16; kick(); });
    cv.addEventListener('pointerenter', () => { if (st.ring < 0) { st.ring = 0; kick(); } });
    cv.addEventListener('pointerleave', () => { st.nudgeT = 0; kick(); });
  }
  /* ---------- 첫 화면 → 입력: 정면으로 돌고 정문으로 들어감 ----------
     overlay: 화면 전체를 덮는 캔버스 (같은 엔진이 그 위에 이어서 그림)
     1) 0~460ms   정면(0°)으로 회전            ease-in-out
     2) 340~1240ms 정문으로 확대 (로그 스케일)  ease-in-out → 일정한 속도로 다가가는 느낌
     3) 문 안쪽 빛이 번지고, 마지막 160ms에 입력 화면 바탕색으로 덮은 뒤 onCover() */
  function enter(overlay, { bg = '243,245,248', onCover } = {}) {
    return new Promise(res => {
      const r = homeCv.getBoundingClientRect();
      cancelAnimationFrame(raf); raf = 0;
      cv = overlay; ctx = cv.getContext('2d');
      dpr = Math.min(2, devicePixelRatio || 1); W = innerWidth; H = innerHeight; cv.width = W * dpr; cv.height = H * dpr;
      homeCv.style.visibility = 'hidden';
      st.cam = { frame: { x: r.left, y: r.top, w: r.width, h: r.height }, Z: 1, center: 0, persp: 0, open: 0, fade: 0, bg, T: null, Ad: 0 };
      const s0 = fitView(r.width, r.height).s;
      /* 문(가로 2 · 세로 약 1.7 화면 단위)이 가로·세로 모두 화면을 넘게 덮을 만큼 확대 — 세로 화면에서도 바닥이 남지 않게 */
      const ZMAX = Math.max(30, Math.max(W / (s0 * 1.0), H / (s0 * 1.2)) * 1.5);
      const y0 = st.yaw, yT = Math.round(y0 / 360) * 360, t0 = performance.now(), DUR = 1300;
      let covered = false;
      const step = now => {
        const t = now - t0, c = st.cam;
        st.yaw = y0 + (yT - y0) * EIO(clamp01(t / 460)); st.yawT = st.yaw;
        const u = EIO(clamp01((t - 340) / 900));
        c.Z = Math.exp(Math.log(ZMAX) * u); c.center = EOUT(clamp01((t - 300) / 620));
        c.persp = .42 * u; c.open = clamp01((u - .22) / .45);
        c.fade = clamp01((t - (DUR - 160)) / 160);
        if (st.live) st.t += 1 / 60;
        render();
        if (t < DUR) raf = requestAnimationFrame(step);
        else { raf = 0; if (!covered) { covered = true; onCover && onCover(); } res(); }
      };
      raf = requestAnimationFrame(step);
    });
  }
  /* enter() 뒤 원래 자리로 되돌림 (다시 첫 화면에 왔을 때를 위해) */
  function reset(yaw = 40) {
    cancelAnimationFrame(raf); raf = 0; st.cam = null;
    cv = homeCv; ctx = cv.getContext('2d'); homeCv.style.visibility = '';
    st.yaw = st.yawT = yaw; resize();
  }

  if (kind === 'mini') st.m = { ...MODES.day, people: .35 };

  return {
    setMode(name, yaw) { st.mT = MODES[name] || MODES.day; if (yaw !== undefined) st.yawT = yaw; kick(); },
    setLive(on) { st.live = on && !reduce; kick(); },
    setProgress(p) { st.prog = p; kick(); },
    startScan() { WALK.forEach(w => { w.ts = -1; }); st.wt = 0; st.nextSpawn = 0; st.ok = false; st.prog = 0; st.progShown = 0; st.solid = 0; st.solidT = 0; st.mT = MODES.day; st.done = false; st.settle = false; st.yaw %= 360; st.yawT = st.yaw; st.live = !reduce; kick(); },
    /* 분석 완료: 스캔·입자를 끄고 다음 정면(0°)까지 앞으로 돌아 멈춤 */
    finish() {
      st.prog = 100; st.done = true; st.ok = true;
      const y = st.yaw, front = kind === 'build' ? Math.round(y / 360) * 360                // build: 가장 가까운 정면으로
        : Math.ceil((y + 25) / 360) * 360;                              // 너무 가까우면 한 바퀴 더 돌지 않게 25° 여유
      st.yawT = front; st.settle = !reduce; if (reduce) { st.yaw = front; st.live = false; }
      kick();
    },
    enter: (overlay, opts2) => enter(overlay, opts2),
    stopScan() { st.live = false; },
    /* 검증 중 화면 연결용 (도식과 같은 이름) — build 모델은 진행률·완료만 씀 */
    build() { this.startScan(); }, setSteps() {}, fail() { st.done = true; st.live = false; kick(); },
    extrude(ratio) { st.ratio = Math.max(.4, Math.min(2.2, ratio)); st.ext = 0; st.extT = 1; kick(); },
    /* 소개 장면용: 지금 높이에서 목표(0=기준만, 1=예측 볼륨)까지 부드럽게 */
    setExtrude(ratio, target) { st.ratio = Math.max(.4, Math.min(2.2, ratio)); st.extT = target; kick(); },
    canvas: homeCv,
    reset,
    render, stop() { cancelAnimationFrame(raf); ro.disconnect(); io.disconnect(); }
  };
}
