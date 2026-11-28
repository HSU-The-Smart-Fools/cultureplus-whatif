/* =========================================================
   story.js — 첫 화면 발표 본문 (2026-11-28)

   예전 '왼쪽 글 · 오른쪽 장면' 소개 장을 발표 흐름 섹션(#deck)으로 바꾸면서,
   이 파일은 상단 메뉴에 지금 보고 있는 섹션을 표시하는 일만 합니다.
   (섹션 이동·검증 시작·결과 화면 복귀는 intro.js)
   ========================================================= */
import { app } from '../core.js';

const links = [...document.querySelectorAll('#v-intro .intro-nav a[data-jump]')];
const secs = links.map(a => document.getElementById(a.dataset.jump)).filter(Boolean);

/* 화면 세로 가운데 띠를 지나는 섹션의 메뉴를 표시 */
const io = new IntersectionObserver(es => {
  es.forEach(e => {
    if (!e.isIntersecting) return;
    links.forEach(a => {
      const on = a.dataset.jump === e.target.id;   // 첫 화면(히어로)이면 모두 해제
      a.classList.toggle('on', on);
      on ? a.setAttribute('aria-current', 'location') : a.removeAttribute('aria-current');
    });
  });
}, { rootMargin: '-45% 0px -50% 0px' });
secs.forEach(s => io.observe(s));
const hero = document.getElementById('introHero');
if (hero) io.observe(hero);

/* 예전 코드가 부르는 이름 유지 (입력 화면 진입 뒤 초기화) */
app.storyReset = () => {};

/* ---------- 등장 효과 (11/28) ----------
   화면에 들어온 요소에 is-in 을 붙여 부드럽게 나타나게 합니다.
   - 동작 줄이기 설정이거나 IntersectionObserver 가 없으면 효과 없이 처음부터 모두 보임
   - 한 번 나타난 요소는 다시 숨기지 않음 (발표 중 위로 돌아가도 그대로) */
const rv = [...document.querySelectorAll('#v-intro .dk-rv')];
const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
if (!calm && 'IntersectionObserver' in window && rv.length) {
  document.documentElement.classList.add('dk-motion');
  const rio = new IntersectionObserver(es => es.forEach(e => {
    if (e.isIntersecting) { e.target.classList.add('is-in'); rio.unobserve(e.target); }
  }), { rootMargin: '0px 0px -8% 0px', threshold: 0 });
  rv.forEach(el => rio.observe(el));
  /* 메뉴로 바로 이동했을 때 지나친 위쪽 요소도 보이게 */
  addEventListener('scroll', () => rv.forEach(el => { if (!el.classList.contains('is-in') && el.getBoundingClientRect().bottom < 0) el.classList.add('is-in'); }), { passive: true });
}
