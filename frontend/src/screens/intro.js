/* =========================================================
   intro.js — 0. 첫 화면 (스크롤 소개 페이지)

   구성: 고정 상단바 · 히어로(박물관 쇼케이스) · 소개 장(story.js) · 마지막 시작
   - 상단 메뉴(서비스 소개·검증 방식·데이터)는 해당 장으로 스크롤합니다 (옆 패널 없음)
   - '검증 시작하기'는 박물관이 정면으로 돌고 정문으로 들어가며 입력 화면으로 이어집니다
   ========================================================= */
import { $, reduce, app } from '../core.js';

const hero = $('introHero');

/* ---------- 시작: 정면으로 돌고 정문 안으로 들어가며 입력 화면으로 ----------
   model: 확대할 박물관 (히어로 또는 마지막 장의 박물관)
   - 글·배지가 먼저 빠지고 → 회전 → 정문 확대 → 문 안쪽 빛 → 입력 화면 바탕색
   - 바탕색이 화면을 덮은 순간 입력 화면으로 바꾸고, 덮개를 걷어내며 입력 화면이 떠오름
   - 동작 줄이기 설정이면 확대 없이 바로 전환 · 연타·중복 실행 막음 */
let entering = false;
export function startFromIntro(model) {
  if (entering) return;
  const m = model || app.introModel;
  stopIntroSequence();
  if (reduce || !m || !m.enter) { app.go('build'); return; }
  /* 화면 밖에 있는 박물관이면 확대할 장면이 안 보이므로 바로 전환 */
  const r = m.canvas && m.canvas.getBoundingClientRect();
  if (r && (r.bottom < 40 || r.top > innerHeight - 40)) { app.go('build'); return; }
  entering = true;
  $('v-intro').classList.add('leaving');
  let ov = $('enterCv');
  if (!ov) { ov = document.createElement('canvas'); ov.id = 'enterCv'; ov.className = 'enter-cv'; ov.setAttribute('aria-hidden', 'true'); document.body.appendChild(ov); }
  ov.classList.remove('out'); ov.hidden = false;
  m.enter(ov, {
    onCover: () => {
      app.go('build');                                  // 덮개 아래에서 화면 전환
      document.body.classList.add('build-enter');
      requestAnimationFrame(() => ov.classList.add('out'));
      setTimeout(() => {
        ov.hidden = true; ov.classList.remove('out'); document.body.classList.remove('build-enter');
        $('v-intro').classList.remove('leaving');
        m.reset(m === app.introModel ? 40 : 0);
        if (m === app.introModel) { setMode('day', 40); m.setLive(false); }
        app.storyReset && app.storyReset();
        entering = false;
      }, 460);
    }
  });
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

/* ---------- 시작 버튼 · 메뉴 ---------- */
$('introGo').onclick = () => startFromIntro(app.introModel);
$('storyGo').onclick = () => startFromIntro(app.storyModel);
$('introTopGo').onclick = () => {
  /* 상단바 버튼: 지금 보이는 박물관으로 들어감 (히어로가 보이면 히어로, 아니면 마지막 장으로 가서 시작) */
  if (heroSeen) startFromIntro(app.introModel);
  else startFromIntro(app.storyModel);
};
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
