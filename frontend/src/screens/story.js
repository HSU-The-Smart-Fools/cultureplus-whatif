/* =========================================================
   story.js — 첫 화면 소개 장 (왼쪽 글 스크롤 · 오른쪽 장면 고정)

   장(chapter)이 화면 가운데를 지나면 오른쪽 장면이 바뀝니다.
   설명 장면은 선으로 그린 도식(fx/explain.js)이 글 내용대로 움직입니다.
   about   기획안 → 검증 → 결과 화면
   check   입력 항목을 훑으며 '반영 / 저장만' 표시
   with    입력 3개 → 예측 모델 → 분홍 막대 (신규 프로그램 켜짐)
   without 같은 모델 · 신규 프로그램 꺼짐 → 보라 막대
   compare 두 막대를 나란히 + 결과에 함께 나오는 항목
   data    Culture+ · 서울시 행사 → 시설·기간으로 연결 → 과거 행사와 당시 방문
   start   정면을 향한 박물관 → '검증 시작하기'로 정문 진입

   ※ 막대 높이는 모양을 보여주는 예시입니다 (수치 없음 — 장면 캡션에 표시)
   ========================================================= */
import { $, app, THEME } from '../core.js';
import { mountMuseum } from '../fx/museum.js';
import { SCENES } from '../fx/explain.js';

const stage = $('stage');
const chaps = [...document.querySelectorAll('#story .chap')];
const CAP = {
  about: '확정된 기획안을 넣으면, 결정 전에 근거를 확인합니다',
  check: '반영 = 예측 계산에 쓰임 · 저장만 = 기록만 됨',
  with: '신규 프로그램 조건을 넣은 예측 · 막대 높이는 예시',
  without: '같은 모델에서 신규 프로그램만 뺀 예측 · 막대 높이는 예시',
  compare: '두 예측을 같은 기준에서 나란히 비교 · 막대 높이는 예시',
  data: '두 데이터를 시설·기간으로 연결해 과거 사례를 만듭니다',
  start: ''
};
const EL = { about: $('exAbout'), check: $('exCheck'), model: $('exModel'), data: $('exData') };
EL.about.innerHTML = SCENES.about(); EL.check.innerHTML = SCENES.check(); EL.model.innerHTML = SCENES.model(); EL.data.innerHTML = SCENES.data();
const SCENE_EL = { about: 'about', check: 'check', with: 'model', without: 'model', compare: 'model', data: 'data' };

/* 마지막 장의 박물관 (정문 진입용) */
let hero = null;
if (THEME === 'ent') { hero = mountMuseum($('scHero'), { kind: 'hero', yaw: 24 }); hero.setMode('day', 24); app.storyModel = hero; }

/* 장면 재생: 처음 보일 때(또는 다른 장면에서 돌아왔을 때) 처음부터 */
function play(el) { el.classList.remove('play'); void el.getBoundingClientRect(); el.classList.add('play'); }

let cur = null, curEl = null;
function show(scene, n) {
  if (scene === cur) return; cur = scene;
  stage.dataset.scene = scene;
  $('sceneCap').textContent = CAP[scene] || '';
  if (n) { $('railN').textContent = String(n).padStart(2, '0'); $('railBar').style.transform = `scaleY(${n / 6})`; }
  $('stageRail').classList.toggle('off', !n);
  const key = SCENE_EL[scene], el = key ? EL[key] : null;
  if (key === 'model') EL.model.dataset.st = scene;                 // 같은 도식 안에서 상태만 바뀜 (다시 그리지 않음)
  if (el && el !== curEl) play(el);
  curEl = el;
  if (hero) { if (scene === 'start') { hero.setMode('day', 24); hero.setLive(true); } else hero.setLive(false); }
  chaps.forEach(c => c.classList.toggle('on', c.dataset.scene === scene));
}

/* 화면 세로 가운데 띠를 지나는 장을 '현재 장'으로 */
const io = new IntersectionObserver(es => {
  es.forEach(e => { if (e.isIntersecting) show(e.target.dataset.scene, +e.target.dataset.n || 0); });
}, { rootMargin: '-45% 0px -45% 0px' });
chaps.forEach(c => io.observe(c));

/* 정문 진입 뒤 / 첫 화면으로 돌아왔을 때 처음 상태로 */
app.storyReset = () => { cur = null; curEl = null; Object.values(EL).forEach(e => e.classList.remove('play')); hero && hero.setLive(false); };
$('sceneCap').textContent = CAP.about;
