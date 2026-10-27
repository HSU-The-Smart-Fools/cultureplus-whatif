/* =========================================================
   main.js — 시작점. 화면 전환(go)과 처음 실행을 담당합니다.
   ========================================================= */
import './styles.css';
import { THEME } from './core.js';
import './theme-enterprise.css';
import './theme-creative.css';
import './theme-polish.css';
if (THEME === 'ent') document.documentElement.classList.add('ent');
import { $, app, store, S } from './core.js';
import { initInput, renderTime } from './screens/input.js';
import './screens/calendar.js';
import { startSim, stopSim } from './screens/verify.js';
import { enterResult, leaveResult } from './screens/result.js';
import './screens/intro.js';
import './screens/story.js';
import { isMock, apiBase } from './api.js';

const ORDER = ['build', 'sim', 'result'];
const CHECK = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12l5 5 9-10"/></svg>';

/** 화면 바꾸기: 'intro' | 'build' | 'sim' | 'result' */
function go(v) {
  const rec = store.get();
  if (v === 'result' && !(rec?.simulation_id && rec.done)) v = 'build';   // 완료된 검증 없이 결과로 갈 수 없음
  if (v === 'sim' && !rec?.body) v = 'build';
  if (rec) store.patch({ view: v });                                      // 새로고침하면 이 화면으로 복원
  $('v-intro').hidden = v !== 'intro';
  document.body.classList.toggle('intromode', v === 'intro');
  const vi = ORDER.indexOf(v);
  ORDER.forEach((x, i) => {
    $('v-' + x).hidden = x !== v;
    const b = document.querySelector(`[data-go=${x}]`);
    b.classList.toggle('done', i < vi); b.querySelector('.c').innerHTML = i < vi ? CHECK : i + 1;
    x === v ? b.setAttribute('aria-current', 'step') : b.removeAttribute('aria-current');
  });
  document.body.classList.toggle('simmode', v === 'sim');
  document.body.classList.toggle('resmode', v === 'result');
  document.body.classList.toggle('buildmode', v === 'build');
  window.scrollTo({ top: 0 }); $('main').focus({ preventScroll: true });
  if (v === 'intro') requestAnimationFrame(() => app.fitOrb && app.fitOrb());
  if (v === 'build') requestAnimationFrame(() => { renderTime(); stickCheck(); app.scrollCalTo && app.scrollCalTo(S.start); });
  if (v === 'sim') { app.simModel && app.simModel.startScan(); startSim(); } else { stopSim(); app.simModel && app.simModel.stopScan(); }
  if (v === 'intro') { app.introModel && app.introModel.setLive(true); app.introModel && app.playIntroSequence && requestAnimationFrame(() => app.playIntroSequence()); }
  else { app.stopIntroSequence && app.stopIntroSequence(); app.introModel && app.introModel.setLive(false); }
  if (v === 'result') enterResult(); else leaveResult();
}
app.go = v => go(v);

/* 상단 단계 버튼: 이미 지나온 단계로만 이동 */
document.querySelectorAll('[data-go]').forEach(b => b.onclick = () => {
  const t = b.dataset.go;
  if (t === 'build') return app.go('build');
  if (t === 'result' && store.get()?.done) return app.go('result');
});

/* 입력 진행률: 스크롤을 내리면 헤더 아래 고정 바로 */
function stickCheck() {
  if (!$('v-build').hidden) {
    const f = $('bform').getBoundingClientRect(), i = document.querySelector('.instick .in');
    i.style.marginLeft = f.left + 'px'; i.style.width = f.width + 'px';
    const bs = document.querySelector('.bsum'), hb = document.querySelector('.top').getBoundingClientRect().bottom || 72;
    document.querySelector('.instick').style.top = hb + 'px';
    document.documentElement.style.setProperty('--bsTop', Math.max(hb + 16, (innerHeight - bs.offsetHeight) / 2) + 'px');
  }
  const on = !$('v-build').hidden && document.querySelector('.inprog').getBoundingClientRect().bottom < (document.querySelector('.top').getBoundingClientRect().bottom || 0) + 4;
  $('instick').classList.toggle('show', on);
}
addEventListener('scroll', stickCheck, { passive: true }); addEventListener('resize', stickCheck);

/* 상단 MOCK 배너: 어떤 응답이든 data_mode=MOCK 이면 표시 (계약 6.2) */
addEventListener('whatif:datamode', e => { $('mockBar').hidden = e.detail !== 'MOCK'; });

/* 시작 */
console.info(`[What-if] API: ${apiBase}${isMock ? ' — 가짜 서버(mock) 모드입니다. 실제 서버 연결은 .env 파일을 확인하세요.' : ''}`);
/* 새로고침 복원: 검증 중이었거나 결과를 보던 중이면 그 화면으로 (같은 simulation_id) */
const saved = store.get(), resume = saved?.view === 'sim' || saved?.view === 'result';
const ready = initInput();
if (resume) ready.then(() => { app.simulationId = saved.simulation_id; go(saved.view); });
else go('intro');

/* 문화시설 3D 모델 (첫 화면 · 입력 헤더 · 검증 중) + 호버 툴팁 */
import { mountMuseum } from './fx/museum.js';
import './fx/interact.js';
if (THEME === 'ent') {
  app.introModel = mountMuseum($('introGlobe'), { kind: 'hero', yaw: 40 });
  mountMuseum($('inGlobe'), { kind: 'mini', yaw: 32 });
  app.simModel = mountMuseum($('simBuild'), { kind: 'build', yaw: 0 });   // 검증 중: 설계 도면이 쌓이다 완성
  if (!resume) requestAnimationFrame(() => app.playIntroSequence && app.playIntroSequence());   // 첫 화면 쇼케이스
}
