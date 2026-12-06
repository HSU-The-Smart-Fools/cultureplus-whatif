/* =========================================================
   intro.js — 0. 첫 화면 (스크롤 소개 페이지)

   구성: 고정 상단바 · 히어로(박물관 쇼케이스) · 발표 본문(#deck, 11/28)
   - 상단 메뉴(서비스 소개·시뮬레이션·가상 인터뷰·기대효과·한계)는 해당 섹션으로 스크롤합니다
   - '실제 서비스 검증 시작'(05 섹션)·상단바 '검증 시작'은 입력 화면으로 이어집니다
   ========================================================= */
import { $, reduce, app } from '../core.js';

const hero = $('introHero');

/* ---------- 시작: 정면으로 돌고 정문 안으로 들어가며 입력 화면으로 ----------
   model: 확대할 박물관 (히어로 또는 마지막 장의 박물관)
   - 글·배지가 먼저 빠지고 → 회전 → 정문 확대 → 문 안쪽 빛 → 입력 화면 바탕색
   - 바탕색이 화면을 덮은 순간 입력 화면으로 바꾸고, 덮개를 걷어내며 입력 화면이 떠오름
   - 동작 줄이기 설정이면 확대 없이 바로 전환 · 연타·중복 실행 막음 */
let entering = false;
/* 11/28: 박물관 정문 확대 대신 깔끔한 화면 전환
   메인 화면이 입력 화면 바탕색(#F7F7FA)으로 덮였다가 → 입력 화면으로 바뀌고 → 덮개가 걷힘 (약 0.5초)
   동작 줄이기 설정이면 바로 전환 · 연타·중복 실행 막음 */
export function startFromIntro() {
  if (entering) return;
  stopIntroSequence();
  if (reduce) { app.go('build'); return; }
  entering = true;
  let ov = $('introFade');
  if (!ov) { ov = document.createElement('div'); ov.id = 'introFade'; ov.className = 'intro-fade'; ov.setAttribute('aria-hidden', 'true'); document.body.appendChild(ov); }
  ov.hidden = false; ov.classList.remove('on');
  requestAnimationFrame(() => requestAnimationFrame(() => ov.classList.add('on')));
  setTimeout(() => {
    app.go('build');
    requestAnimationFrame(() => ov.classList.remove('on'));
    setTimeout(() => { ov.hidden = true; app.introModel && app.introModel.setLive(false); app.storyReset && app.storyReset(); entering = false; }, 300);
  }, 220);
}

/* ---------- 히어로 배지: 올리면 건물이 돌고 분위기(낮·야간·주말)가 바뀜 ---------- */
function setMode(mode, yaw) {
  hero.classList.remove('mode-night', 'mode-weekend', 'mode-day', 'mode-launch', 'mode-peak'); hero.classList.add('mode-' + mode);
  $('v-intro').dataset.mode = mode === 'night' || mode === 'peak' ? 'dark' : 'light';
  document.querySelectorAll('#feats .feat').forEach(b => b.setAttribute('aria-pressed', b.dataset.mode === mode ? 'true' : 'false'));
  app.introModel && app.introModel.setMode(mode, yaw);
}
document.querySelectorAll('#feats .feat').forEach(b => {
  const on = () => setMode(b.dataset.mode, +b.dataset.yaw);
  b.addEventListener('pointerenter', on); b.addEventListener('focus', on); b.addEventListener('click', on);
});

/* ---------- 히어로 자동 쇼케이스: 첫 화면 → 야간 → 주말 순환 ----------
   - 지금 장면의 배지가 눌린 상태로 표시
   - 배지에 마우스·포커스가 가면 멈추고, 떠나면 2초 뒤 다시 (WCAG 2.2.2)
   - 히어로가 화면 밖으로 나가면 멈춤 · 동작 줄이기면 순환 없음 */
const SEQ = [['launch', 22], ['night', -38], ['weekend', 14]];
const STEP = 3600;
let seqOn = false, seqTimer = 0, seqI = 0, resumeT = 0, heroSeen = true;
function showStep(i) { const [mode, yaw] = SEQ[i]; setMode(mode, yaw); }
export function playIntroSequence() {
  const m = app.introModel; if (!m || $('v-intro').hidden) return;
  stopIntroSequence(); m.setLive(heroSeen);
  seqI = 0; showStep(0);
  if (reduce || !heroSeen) return;
  seqOn = true;
  seqTimer = setInterval(() => { seqI = (seqI + 1) % SEQ.length; showStep(seqI); }, STEP);
}
function stopIntroSequence() { clearInterval(seqTimer); clearTimeout(resumeT); seqTimer = 0; seqOn = false; }
const pauseSeq = () => { if (seqOn) stopIntroSequence(); clearTimeout(resumeT); };
const resumeSeq = () => { clearTimeout(resumeT); resumeT = setTimeout(() => { if (!$('v-intro').hidden && heroSeen && !$('feats').contains(document.activeElement)) playIntroSequence(); }, 2000); };
document.querySelectorAll('#feats .feat').forEach(b => b.addEventListener('pointerenter', pauseSeq, { capture: true }));
$('feats').addEventListener('pointerleave', resumeSeq);
$('feats').addEventListener('focusin', pauseSeq); $('feats').addEventListener('focusout', resumeSeq);
/* 히어로가 안 보이면 쇼케이스·사람 움직임을 멈춰 아낌 */
new IntersectionObserver(es => {
  heroSeen = es[0].isIntersecting;
  if ($('v-intro').hidden || entering) return;
  if (heroSeen) playIntroSequence(); else { stopIntroSequence(); app.introModel && app.introModel.setLive(false); }
}, { threshold: .15 }).observe(hero);
app.stopIntroSequence = stopIntroSequence;
app.playIntroSequence = playIntroSequence;

/* ---------- 시작 버튼 · 메뉴 ----------
   11/28: 첫 화면 큰 버튼·맨 아래 버튼을 없애고 05 '실제 서비스 검증 시작' 한 곳으로 옮김.
   두 버튼 모두 같은 화면 전환(덮개 페이드)으로 입력 화면으로 이동합니다. */
$('deckGo').onclick = () => startFromIntro();
$('introTopGo').onclick = () => startFromIntro();
document.querySelectorAll('#v-intro [data-jump]').forEach(a => a.addEventListener('click', e => {
  e.preventDefault();
  const el = $(a.dataset.jump); if (!el) return;
  el.scrollIntoView({ behavior: reduce ? 'auto' : 'smooth', block: 'start' });
  el.querySelector('h2')?.setAttribute('tabindex', '-1'); el.querySelector('h2')?.focus({ preventScroll: true });
}));
/* 상단바: 스크롤하면 유리 바탕 */
const top = $('introTop');
const onScroll = () => { if (!$('v-intro').hidden) top.classList.toggle('scrolled', scrollY > 24); };
addEventListener('scroll', onScroll, { passive: true });

/* 앱 상단 로고 → 첫 화면 */
(function () { const br = document.querySelector('.top .brand4'); br.style.cursor = 'pointer'; br.setAttribute('role', 'button'); br.tabIndex = 0; br.setAttribute('aria-label', '처음 화면으로'); br.addEventListener('click', () => app.go('intro')); br.addEventListener('keydown', e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); app.go('intro'); } }); })();

/* ---------- 박물관 크기: 상단바와 글 사이 빈 공간에 맞춤 (히어로 기준 좌표) ---------- */
export function fitOrb() {
  if ($('v-intro').hidden) return;
  const hr = hero.getBoundingClientRect();
  const topB = top.getBoundingClientRect().height, copy = document.querySelector('.intro-copy').getBoundingClientRect().top - hr.top, avail = Math.max(120, copy - topB);
  /* 가로로 넓은 틀: 박물관이 어느 각도로 돌아도 양끝(광장 모서리)이 잘리지 않음 */
  const h = Math.max(220, avail * 1.04), w = Math.max(280, Math.min(1100, innerWidth * .96, h * 1.6));
  const orb = $('introOrb'); orb.style.width = w + 'px'; orb.style.height = h + 'px'; orb.style.aspectRatio = 'auto'; orb.style.top = (topB + avail / 2) + 'px';
  document.documentElement.style.setProperty('--introTopH', Math.round(topB) + 'px');   // 모바일: 장면이 상단바 아래에 붙도록
  onScroll();
}
addEventListener('resize', fitOrb);
app.fitOrb = fitOrb;

/* ---------- 11/29 오른쪽 세로 리모컨: 발표 파트로 부드럽게 이동 + 지금 보는 파트 표시 ---------- */
(function () {
  const nav = $('dkRemote'); if (!nav) return;
  const btns = [...nav.querySelectorAll('[data-remote]')], fill = $('rmFill');
  const secs = btns.map(b => $(b.dataset.remote));
  const topH = () => ($('introTop')?.getBoundingClientRect().height || 64);
  const targetY = el => el.id === 'introHero' ? 0 : Math.max(0, el.getBoundingClientRect().top + scrollY - topH() + 1);
  let raf = 0, lock = false;
  function glide(y) {
    cancelAnimationFrame(raf);
    const from = scrollY, d = y - from;
    if (reduce || Math.abs(d) < 4) { scrollTo(0, y); return; }
    const dur = Math.min(1300, 550 + Math.abs(d) * 0.12), t0 = performance.now();
    const ease = t => t < .5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
    lock = true;
    const step = now => { const k = Math.min(1, (now - t0) / dur); scrollTo(0, from + d * ease(k)); if (k < 1) raf = requestAnimationFrame(step); else { lock = false; spy(); } };
    raf = requestAnimationFrame(step);
  }
  function mark(i) {
    btns.forEach((b, j) => { b.classList.toggle('on', j === i); b.classList.toggle('past', j < i); b.setAttribute('aria-current', j === i ? 'true' : 'false'); });
    if (fill) fill.style.setProperty('--p', btns.length > 1 ? i / (btns.length - 1) : 0);
  }
  function spy() {
    if ($('v-intro').hidden) return;
    const line = innerHeight * 0.4; let cur = 0;
    secs.forEach((s, i) => { if (s && s.getBoundingClientRect().top <= line) cur = i; });
    nav.classList.toggle('on-hero', cur === 0);
    if (!lock) mark(cur);
  }
  btns.forEach((b, i) => b.addEventListener('click', () => { const el = secs[i]; if (!el) return; mark(i); glide(targetY(el)); }));
  addEventListener('wheel', () => { if (lock) { cancelAnimationFrame(raf); lock = false; } }, { passive: true });   // 이동 중 사용자가 스크롤하면 바로 넘겨줌
  addEventListener('scroll', () => requestAnimationFrame(spy), { passive: true });
  addEventListener('resize', spy);
  spy();
})();
