/* =========================================================
   verify.js — 2. 검증 중 화면 (계약 v1.3)

   흐름: P06 접수(202, Idempotency-Key) → P07 상태를 poll_after_ms 간격으로 조회
         → COMPLETED/FALLBACK 이면 결과 보기, UNSUPPORTED/FAILED 면 오류 카드

   새로고침 복원: 접수한 simulation_id를 브라우저에 저장해 두고,
   다시 열면 같은 simulation_id로 상태를 이어서 조회합니다. (새 실행을 만들지 않음)
   ========================================================= */
import { $, S, INPUT, store, newIdemKey, fmtD, parseD, app, directBody, toast } from '../core.js';
import { startSimulation, getStatus } from '../api.js';
import { errText, errCode, canResend, UNSUPPORTED_CODES } from '../errors.js';

/* 서버 단계 코드 → 화면 문구 (DISPATCH / PREDICT / SAVE_RESULT) */
const STEP_TEXT = {
  DISPATCH: ['기획안 해석', '입력한 시설·기간·휴관일을 예측 서버로 전달하는 중입니다'],
  PREDICT: ['관람객 예측', '입력한 조건으로 예상 관람객을 산출하는 중입니다'],
  PREDICT_ALT: ['시뮬레이팅 진행', '요금·개막 시기·운영 기간·휴관을 바꾼 여러 운영 조건으로 시뮬레이션하는 중입니다'],
  SAVE_RESULT: ['시뮬레이팅 결과 분석', '조건별 시뮬레이션 결과와 관객층·홍보 전략을 분석하는 중입니다']
};
/* 끝난 단계는 한 줄 요약으로 (입력한 값만 사용, 숫자를 새로 만들지 않음) */
let doneLine = {};
const DEFAULT_STEPS = ['DISPATCH', 'PREDICT', 'SAVE_RESULT'].map(code => ({ code, status: 'PENDING' }));
/* 서버가 아직 하지 않는 분석: 회색 줄로만 (진행처럼 보이지 않게) */
/* 완료 후에는 실제로 결과에 포함되는 항목(비슷한 유사 사례 조사, 요청한 가상 인터뷰)을 체크 표시 */
let ivAsked = false;
const extraRows = () => INPUT.policy?.ai_options_supported
  ? [{ t: '비슷한 유사 사례 조사', d: '과거 비슷한 프로그램과 흥행 요소를 찾는 중', dd: '결과 화면에서 확인', on: true },
     INPUT.policy.interview_llm_configured
       ? (ivAsked ? { t: '가상 인터뷰 진행 중', d: '가상 관객에게 기획안 반응을 듣는 중', dt: '가상 인터뷰', dd: '결과 화면에서 확인', on: true } : { t: '가상 인터뷰', d: '요청하지 않음', on: false })
       : { t: '가상 인터뷰', d: '현재 사용 불가', on: false }]
  : [{ t: '비슷한 유사 사례 조사', d: '현재 미지원', on: false }, { t: '가상 인터뷰', d: '현재 미지원', on: false }];
/* 예상 소요 시간: 기본값(2026-11-28 실측 중앙값 근처: 인터뷰 없음 100초·있음 130초)에서 시작해, 이 브라우저에서 실제 걸린 시간으로 보정(지수 평균) */
const DUR_KEY = 'whatif.simdur';
function expectedSec(iv) {
  try { const d = JSON.parse(localStorage.getItem(DUR_KEY) || '{}')[iv ? 'iv' : 'base']; if (d > 20 && d < 400) return d; } catch { /* 저장 불가여도 기본값 */ }
  return iv ? 130 : 100;
}
function recordSec(iv, sec) {
  try { const all = JSON.parse(localStorage.getItem(DUR_KEY) || '{}'), k = iv ? 'iv' : 'base', prev = all[k] || sec; all[k] = Math.round(prev * 0.6 + sec * 0.4); localStorage.setItem(DUR_KEY, JSON.stringify(all)); } catch { /* 무시 */ }
}
let simT0 = 0;
/* 남은 시간: 진행률 비례 계산은 한 단계에 오래 머무는 동안 계속 늘어나므로, 예상 소요 시간 기준으로 줄어들기만 하게 표시 */
let expSec = 45, minLeft = Infinity, lastP = 0, lastTick = 0;
/* 단계마다 최소 표시 시간: 서버가 빨리 끝나도 한 단계씩 읽을 수 있게 (숫자·결과는 그대로, 보여주는 속도만 조절) */
const MIN_STEP = 1800;
let shown = 0, stepAt = 0, lastSt = null, pendingDone = null, paceT = null, instant = false;
const CHECK = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12l5 5 9-10"/></svg>';

let pollT = null, alive = 0;
const esc = v => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
/* 실제 운영일 수: 기간 안에서 여는 요일만 셉니다 (계약 요일 코드 MON~SUN) */
const dk = d => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
const DAY_IDX = { SUN: 0, MON: 1, TUE: 2, WED: 3, THU: 4, FRI: 5, SAT: 6 };
function opsDays(b) {
  const open = new Set((b.operating_schedule?.days_of_week || []).map(d => DAY_IDX[d]));
  if (!open.size) return 0; let n = 0;
  const closed = new Set(b.operating_schedule?.closed_dates || []);
  for (let d = parseD(b.start_date), e = parseD(b.end_date); d <= e; d.setDate(d.getDate() + 1)) if (open.has(d.getDay()) && !closed.has(dk(d))) n++;
  return n;
}
const NOTICE_MS = 60 * 1000;          // 60초: 안내만 바꿈 (실패 아님 — 계약 5장)

/* 새 실행: 확인 창에서 '검증 시작' 또는 '같은 조건으로 다시 실행'을 누른 경우 → 새 Idempotency-Key
   보내기 '전에' key와 본문을 저장합니다 (응답 전에 새로고침해도 같은 key·본문으로 다시 보냄, 가이드 9장) */
app.newRun = (body, facility_name = S.place?.name) => {
  store.set({ key: newIdemKey(), body, facility_name, saved_at: new Date().toISOString(), view: 'sim', simulation_id: null, done: false });
  app.go('sim');
};

export async function startSim() {
  const my = ++alive, rec = store.get();
  if (!rec?.body) return app.go('build');
  const b = rec.body;
  $('simProj').textContent = `${b.program_name} · ${rec.facility_name || b.facility_id}`;
  doneLine = {
    DISPATCH: `${fmtD(parseD(b.start_date)).slice(5)} ~ ${fmtD(parseD(b.end_date)).slice(5)}${opsDays(b) ? `, 운영 ${opsDays(b)}일` : ''}`,
    PREDICT: '예상 관람객 산출',
    PREDICT_ALT: '운영 조건별 시뮬레이션 완료',
    SAVE_RESULT: '결과 분석 완료'
  };
  $('simErr').hidden = true; document.querySelector('.sim7-r .sub').hidden = false; $('toResult').disabled = true; $('toResult').hidden = false; $('toResult').classList.remove('ready');   // 지난 검증의 파동이 남지 않게
  $('simH').textContent = '기획안을 토대로 시뮬레이션 진행 중입니다...'; $('simK').textContent = '분석 중'; $('simNote').textContent = '';   // 평소엔 비움 · 예외(60초 초과·기본 모델)만 안내
  app.simModel && app.simModel.build && app.simModel.build(b, rec.facility_name);   // 오른쪽 도식을 내 기획안으로 그림
  ivAsked = b.ai_options?.interview === true; expSec = expectedSec(ivAsked); minLeft = Infinity; lastP = 0; lastTick = 0;
  simT0 = Date.now(); shown = 0; stepAt = Date.now(); pendingDone = null; instant = !!rec.done; clearInterval(paceT); paceT = setInterval(pace, 200);
  render({ progress: 0, steps: DEFAULT_STEPS });
  app.simulationId = rec.simulation_id;

  if (!rec.simulation_id) {
    /* P06 접수. 응답을 못 받았으면 '같은 키 + 같은 내용'으로 다시 보냅니다 → 서버가 처음 접수를 그대로 돌려줌 (중복 실행 없음) */
    try {
      const acc = await startSimulation(b, rec.key);
      if (my !== alive) return;
      store.patch({ simulation_id: acc.simulation_id, plan_id: acc.plan_id, status_url: acc.status_url, result_url: acc.result_url, data_mode: acc.data_mode, last_status: acc.status });
      app.simulationId = acc.simulation_id;
      const t0 = Date.now();
      pollT = setTimeout(() => poll(acc.simulation_id, t0, my), Math.max(500, acc.poll_after_ms || 2000));   // 202의 poll_after_ms만큼 기다린 뒤 첫 P07
      return;
    } catch (e) { if (my === alive) showError(e, 'accept'); return; }
  }
  poll(rec.simulation_id, Date.now(), my);   // 새로고침·다시 확인: 같은 simulation_id로 이어서 조회
}

async function poll(id, t0, my) {
  if (my !== alive) return;
  let wait = 2000;
  const el = Date.now() - t0;
  /* 60초가 지나도 안내만 바꾸고 조회는 계속 (자동 재실행 없음). 서버가 180초 뒤 FAILED·AI_TIMEOUT 으로 끝냄 (가이드 5장) */
  if (el > NOTICE_MS) $('simNote').textContent = '예상보다 오래 걸리고 있습니다. 창을 닫았다가 다시 열어도 이어서 확인할 수 있습니다.';
  try {
    const st = await getStatus(id);
    if (my !== alive) return;
    if ($('simNote').dataset.transient) { $('simNote').textContent = ''; delete $('simNote').dataset.transient; }
    render(st);
    /* 분기는 status 로만 (steps 모양에 의존하지 않음, 가이드 5장) */
    if (st.status === 'COMPLETED' || st.status === 'FALLBACK') { store.patch({ last_status: st.status }); pendingDone = st; return pace(); }
    if (st.status === 'UNSUPPORTED' || st.status === 'FAILED') {
      store.patch({ last_status: st.status });
      const failed = (st.steps || []).find(x => x.status === 'FAILED');   // 실패 단계 = steps[] 중 FAILED (DB failed_step 아님)
      return showError({ ...(st.error || { code: st.status }), terminal: st.status, failedStep: failed?.code }, 'status');
    }
    if (st.poll_after_ms > 0) wait = st.poll_after_ms;             // 서버가 준 간격 그대로 (임의로 줄이지 않음)
  } catch (e) {
    if (my !== alive) return;
    if (['NETWORK_ERROR', 'NETWORK_TIMEOUT', 'INTERNAL_ERROR', 'INVALID_RESPONSE'].includes(e.code) || /^HTTP_5/.test(e.code || '')) {
      wait = 3000;   // 잠깐 끊긴 것은 계속 다시 물어봄
      /* 화면 안내만 추가 (UI-013): 조회 실패를 사용자에게 알림. 재조회 동작은 그대로 */
      $('simNote').textContent = '서버 응답이 일시적으로 지연되고 있습니다. 자동으로 다시 확인합니다.'; $('simNote').dataset.transient = '1';
    }
    else {
      if (e.code === 'SIMULATION_NOT_FOUND') store.clear();          // 다른 DB·초기화 → 저장값 삭제 (가이드 5장)
      return showError(e, 'poll');
    }
  }
  pollT = setTimeout(() => poll(id, t0, my), Math.max(500, wait));
}

function render(st) { lastSt = st; draw(); }
function flatSteps(st) {
  const raw = (st.steps && st.steps.length ? st.steps : DEFAULT_STEPS).filter(s => STEP_TEXT[s.code]);
  return raw.flatMap(s => s.code !== 'PREDICT' ? [s] : [s, { code: 'PREDICT_ALT', status: s.status === 'RUNNING' ? 'PENDING' : s.status }]);
}
const isDone = s => s.status === 'COMPLETED' || s.status === 'SKIPPED';
function pace() {   /* 서버가 끝낸 단계까지 MIN_STEP 간격으로 한 칸씩 넘김 */
  if (!lastSt) return;
  const steps = flatSteps(lastSt); let target = 0; while (target < steps.length && isDone(steps[target])) target++;
  if (pendingDone) target = steps.length;
  if (instant || steps.some(s => s.status === 'FAILED')) shown = target;
  else if (shown < target && Date.now() - stepAt >= MIN_STEP) { shown++; stepAt = Date.now(); }
  draw();
  if (pendingDone && shown >= steps.length) { const st = pendingDone; pendingDone = null; clearInterval(paceT); done(st); }
}
function draw() {
  const st = lastSt; if (!st) return;
  const real = flatSteps(st), N = real.length;
  /* 보여줄 상태: 앞에서 shown 개는 완료, 그 다음 한 칸은 진행 중, 나머지는 대기 (실패는 그대로) */
  const steps = real.map((s, i) => s.status === 'FAILED' ? s : i < shown ? { ...s, status: s.status === 'SKIPPED' ? 'SKIPPED' : 'COMPLETED' } : i === shown && (i === 0 || isDone(s) || s.status === 'RUNNING' || pendingDone) ? { ...s, status: 'RUNNING' } : { ...s, status: 'PENDING' });
  let p = Math.max(0, Math.min(100, shown >= N ? 100 : Math.min(st.progress ?? 0, Math.round(100 * (shown + 0.6) / N))));
  /* 서버 단계가 오래 걸리는 동안에도 막대가 멈추지 않게: 경과 시간 비율만큼 다음 단계 직전까지 천천히 채움 (뒤로 가지 않음) */
  /* 서버 단계 경계(예: 48%)에서 멈추지 않게: 경과 시간 비율로 꾸준히 올리고(예상 시간에 약 90%), 예상보다 길어지면 97%까지 천천히 다가감. 서버가 단계를 끝내면 그만큼 앞당김 */
  if (p < 100 && simT0 && !instant) { const r = (Date.now() - simT0) / 1000 / expSec, tp = Math.round(r <= 1 ? 90 * r : 90 + 7 * (1 - Math.exp(-(r - 1) * 2))); p = Math.max(p, Math.min(97, tp)); }
  p = Math.max(p, lastP); lastP = p;
  $('pct').textContent = p + '%'; app.simModel && app.simModel.setProgress(p); $('pct').parentElement.style.setProperty('--p', p); $('pbarI').style.transform = `scaleX(${p / 100})`; $('pbar').setAttribute('aria-valuenow', p); $('pbar').setAttribute('aria-valuetext', `${p}% 진행`);
  if (p < 100 && simT0 && !instant) {
    /* 예상 소요 시간 기준으로 실제 시간만큼 줄어들고, 진행이 많이 된 뒤(30%+)에는 진행률 기반 추정이 더 짧으면 그쪽으로 당김. 절대 늘어나지 않음 */
    const now = Date.now(), el = (now - simT0) / 1000, byPct = p >= 30 ? el * (100 - p) / p : Infinity;
    const est = Math.max(expSec - el, p >= 40 ? el * (100 - p) / p : 0);   // 예상 시간 기준, 서버 진행이 앞서면 진행률로 보정
    minLeft = Math.min(minLeft === Infinity ? est : minLeft - (now - (lastTick || now)) / 1000 + 0.5, est); lastTick = now;
    $('pleft').textContent = minLeft > 5 ? `약 ${Math.round(minLeft)}초 남음` : el > expSec + 10 ? '예상보다 조금 더 걸리고 있습니다' : '마무리 중입니다';
  } else $('pleft').textContent = '';
  app.simModel && app.simModel.setSteps && app.simModel.setSteps(steps);
  const html = steps.map(s => {
    const [a, b] = STEP_TEXT[s.code], cls = s.status === 'COMPLETED' ? 'done' : s.status === 'RUNNING' ? 'now' : s.status === 'FAILED' ? 'fail' : s.status === 'SKIPPED' ? 'skipped' : 'wait';
    const body = cls === 'done' ? `<span class="ln"><b>${a}</b> · ${esc(doneLine[s.code] || '완료')}</span>`
      : cls === 'now' ? `<div><b class="t">${a}</b><p>${b}<span class="cur4" aria-hidden="true"></span></p></div>`
      : cls === 'fail' ? `<span class="ln"><b>${a}</b> · 중단됨</span>` : cls === 'skipped' ? `<span class="ln"><b>${a}</b> · 건너뜀</span>` : `<span class="ln">${a}</span>`;
    return `<li class="${cls}"><span class="dt" aria-hidden="true">${cls === 'done' ? CHECK : cls === 'fail' ? '!' : ''}</span>${body}</li>`;
  }).join('') + extraRows().map(x => shown >= N && x.on
    ? `<li class="done"><span class="dt" aria-hidden="true">${CHECK}</span><span class="ln"><b>${esc(x.dt || x.t)}</b> · ${esc(x.dd || x.d)}</span></li>`
    : `<li class="wait na"><span class="dt" aria-hidden="true"></span><span class="ln">${esc(x.t)} · ${esc(x.d)}</span></li>`).join('');
  const doneN = steps.filter(s => s.status === 'COMPLETED' || s.status === 'SKIPPED').length;
  $('steps7').style.setProperty('--sp', Math.min(1, doneN / Math.max(1, steps.length - 1)).toFixed(3));   // 단계 연결선: 끝난 단계까지 채움
  const k = steps.map(s => s.status).join();
  if ($('steps7').dataset.k !== k) { $('steps7').innerHTML = html; $('steps7').dataset.k = k; }
}

function done(st) {
  if (simT0 && !instant) recordSec(ivAsked, (Date.now() - simT0) / 1000);   // 다음 예상 시간 보정
  store.patch({ done: true }); $('pleft').textContent = '';
  $('toResult').disabled = false; $('toResult').classList.remove('ready'); void $('toResult').offsetWidth; $('toResult').classList.add('ready');
  $('simH').textContent = '검증이 완료되었습니다.'; $('simK').textContent = '분석 완료';
  $('simNote').textContent = st.status === 'FALLBACK' ? '검증된 대체 모델로 계산했습니다. 결과 화면에서 이유를 확인할 수 있습니다.' : '';
  app.simModel && app.simModel.finish();              // 도식: 결과 준비 완료
  $('toResult').focus();
}

/* 오류 카드
   source: 'accept' = P06 접수 단계 HTTP 오류 (접수 안 됨 → 같은 key 재전송 가능)
           'status' = P07 종료 상태 FAILED / UNSUPPORTED (접수됨 → 다시 하려면 새 key)
           'poll'   = P07 HTTP 오류 (404 등)
           'wait'   = 화면에서 5분 넘게 기다림 (서버는 아직 작업 중일 수 있음) */
let errAct = null;
function showError(e, source) {
  clearTimeout(pollT); clearInterval(paceT); pendingDone = null;
  const wait = source === 'wait', code = e.code;
  if (!wait) app.simModel && app.simModel.fail && app.simModel.fail();
  let [title, desc] = wait ? ['서버 응답을 기다리다 멈췄습니다', '서버에서 작업이 계속 진행 중일 수 있습니다. 상태를 다시 확인해 주십시오.'] : errText(e);
  if (source === 'status' && e.terminal === 'FAILED' && code !== 'SIMULATION_FAILED') desc = '검증 중 오류가 발생하여 중단되었습니다. 동일 조건으로 다시 실행할 수 있습니다.';
  if (source === 'status' && e.terminal === 'UNSUPPORTED' && !UNSUPPORTED_CODES.includes(code)) title = '예측 지원 범위 밖입니다';
  const issues = (e.details?.issues || []).map(x => x.message).filter(Boolean).join(' · ');   // 422 INVALID_SCENARIO
  $('simH').textContent = '검증을 멈췄습니다.'; $('simK').textContent = e.terminal === 'UNSUPPORTED' ? '예측 불가' : '검증 중단'; document.querySelector('.sim7-r .sub').hidden = true;
  $('simErrT').textContent = title;
  $('simErrD').innerHTML = esc(issues || desc) + (e.failedStep ? `<span class="fstep">중단 단계: ${esc(STEP_TEXT[e.failedStep]?.[0] || e.failedStep)}</span>` : '');
  $('simErrC').textContent = wait ? '' : errCode(e) + (errCode(e) ? ' · 문의 시 이 번호를 함께 전달해 주십시오' : '');

  /* 버튼: 다시 시도(같은 key·같은 본문 / 같은 simulation_id) · 새로 실행(새 key) · 입력 수정 */
  const rec = store.get();
  errAct = null;
  if (wait) errAct = { label: '상태 다시 확인', run: () => startSim() };
  else if (source === 'accept' && canResend(code)) errAct = { label: '다시 시도', run: () => startSim() };          // 접수 안 됨 → 같은 key 재전송
  else if (source === 'poll' && code !== 'SIMULATION_NOT_FOUND' && canResend(code)) errAct = { label: '상태 다시 확인', run: () => startSim() };
  else if (rec?.body && (code === 'IDEMPOTENCY_CONFLICT' || (source === 'accept' && (/^PLAN_/.test(code) || code === 'UNCONFIRMED_ATTRIBUTES')) || (source === 'status' && e.terminal === 'FAILED')))
    errAct = { label: code === 'IDEMPOTENCY_CONFLICT' ? '새 실행으로 보내기' : '같은 조건으로 다시 실행', run: () => rerun(rec) };
  $('simRetry').hidden = !errAct; if (errAct) $('simRetry').textContent = errAct.label;
  $('simEdit').textContent = code === 'SIMULATION_NOT_FOUND' ? '처음부터 다시 입력' : '입력 수정';
  $('simErr').hidden = false; $('toResult').hidden = true; $('simNote').textContent = '';
  (errAct ? $('simRetry') : $('simEdit')).focus();
}
/* 사용자가 명시적으로 누른 '다시 실행' → 새 Idempotency-Key. 봉인된 Plan은 빼고 직접 경로로 */
function rerun(rec) {
  const b = directBody(rec.body);
  if ((rec.body.confirmed_attributes || []).length) toast('설명 속성 선택 없이 다시 실행합니다.');
  app.newRun(b, rec.facility_name);
}

export function stopSim() { alive++; clearTimeout(pollT); clearInterval(paceT); }

/* 다시 시도: 접수 전 통신 오류면 같은 키로 재전송, 접수 후면 같은 simulation_id로 상태만 다시 조회 */
$('simRetry').onclick = () => errAct && errAct.run();
$('simEdit').onclick = () => app.editInput(true);
$('toResult').onclick = () => app.go('result');
