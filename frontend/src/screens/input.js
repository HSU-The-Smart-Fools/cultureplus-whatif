/* =========================================================
   input.js — 1. 프로젝트 입력 화면
   시설 검색 · 기획안 유형 · (정책상 필수일 때만) 설명 · 운영 시간 · 선택 항목 · 요약 · 확인 창(P05 사전 검증)
   ========================================================= */
import { $, S, OPT, lab, pad, reduce, toast, rangeInfo, offText, timeTxt, themeLabels, toScenarioInput, fmtN, app, fmtT, AGE_UI, MAXD, fmtD, parseD, WD, DAY_CODES, OFF_DATES_KEY, store } from '../core.js';
import { getFacilities, getFacility, getOptions, validateScenario, structurePlan, USE_PLAN_STRUCTURE, USE_MOCK } from '../api.js';
import { errText, errCode } from '../errors.js';
import { INPUT, scenarioInputIssues, applyPlanningWindow, feeActive, feeMissing } from '../core.js';
import { getInputPolicy } from '../api.js';
import { parseInputPolicy, aiOptionsIssues } from '../input-policy.js';
import { venuesOf, GENRE_GROUPS, genreCode } from '../venues.js';
const codeLike = t => /^[A-Z0-9_]{6,}$/.test(String(t || ''));   // 서버 내부 코드처럼 보이면 그대로 쓰지 않음
const esc = v => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

/* ---------- 문화시설 (자동완성) ---------- */
/* P03 상세: 예측 지원 여부(supported)와 데이터 기간(data_coverage). 날짜별 예측 가능 여부는 P05가 정합니다. */
const COVER_WHY = { MOCK_HAS_NO_REAL_COVERAGE: '연동 시험 시설이라 실제 데이터 기간 없음' };
/* 서버 내부 상태 코드 → 사용자 표시 (코드 자체는 노출하지 않음). 데모용은 '정확도 미검증'을 함께 밝힙니다 */
/* 11/19: 실제 연동 시설에는 '데모용' 배지를 붙이지 않고 정확도 미검증만 밝힘. 연동 시험(MOCK) 시설만 '예시' 표시 */
const COVER_TAG = { UNVERIFIED_DEMO_ONLY: [null, '정확도 검증 전'], MOCK_HAS_NO_REAL_COVERAGE: ['예시', '연동 시험 시설'] };
function detailLine(d) {
  if (!d) return '';
  if (d.error) return `<small class="fac-d bad">상세 정보를 불러오지 못했습니다 · ${esc(errCode(d.error))}</small>`;
  const c = d.data_coverage || {}, sup = d.supported ? '<em class="ok">예측 지원</em>' : '<em class="bad">예측 미지원 시설</em>';
  const tag = !(c.start_date && c.end_date) && COVER_TAG[c.reason_code];
  if (tag) return `<small class="fac-d">${sup}${tag[0] ? ` <span class="demo4" title="${esc(tag[1])}">${tag[0]}</span>` : ''}<span class="fac-n">${esc(tag[1])}</span></small>`;
  const cov = c.start_date && c.end_date ? `데이터 ${fmtD(parseD(c.start_date))} ~ ${fmtD(parseD(c.end_date))}` : esc(COVER_WHY[c.reason_code] || (codeLike(c.reason_code) ? '데이터 기간 정보 없음' : c.reason_code) || '데이터 기간 정보 없음');
  return `<small class="fac-d">${sup} · ${cov}</small>`;
}
function renderPlace() {
  $('pfac').value = S.place?.facility_id || '';
  const p = S.place; if (!p) { $('placeCard').innerHTML = ''; $('okBadge').hidden = true; return; }
  $('okBadge').hidden = false; srch.value = p.name;
  const sup = S.placeDetail && !S.placeDetail.error ? S.placeDetail.supported : null;
  $('okBadge').textContent = sup === false ? '예측 미지원' : '예측 지원'; $('okBadge').classList.toggle('bad', sup === false);
  /* 시설 유형이 '기타(OTHER)'면 의미 없는 라벨이라 숨김 */
  $('placeCard').innerHTML = `${p.facility_type && p.facility_type !== 'OTHER' ? `<span class="pill">${esc(lab('facility_types', p.facility_type))}</span>` : ''}${detailLine(S.placeDetail) || `<small class="fac-d">${esc(p.address || p.region || '')}</small>`}`;
}
let detReq = 0;
async function loadDetail() {
  const my = ++detReq, id = S.place?.facility_id; S.placeDetail = null; if (!id) return;
  try { const d = await getFacility(id); if (my === detReq) S.placeDetail = d; }
  catch (e) {
    if (my !== detReq) return;
    if (e.code === 'FACILITY_NOT_FOUND') { S.place = null; toast('선택한 시설이 등록되어 있지 않습니다. 다시 선택하십시오.'); }
    else S.placeDetail = { error: e };
  }
  renderPlace(); renderSum();
}
const srch = $('psearch'), ac = $('ac');
let acIdx = -1, acList = [], acReq = 0;
async function search(q) {
  const my = ++acReq;
  try {
    const { facilities: items } = await getFacilities(q);
    if (my !== acReq) return;                       // 더 최근 검색이 있으면 무시
    openAc(items.slice(0, 8), q);
  } catch (e) { if (my === acReq) toast(`시설 목록을 불러오지 못했습니다. ${errText(e)[0]} (${errCode(e)})`); }
}
function openAc(list, q) {
  acList = list; acIdx = -1;
  ac.innerHTML = list.length
    ? list.map((p, i) => `<li role="option" id="opt${i}" data-i="${i}" aria-selected="false"><span>${esc(p.name)}</span><small>${lab('facility_types', p.facility_type)}</small></li>`).join('')
    : `<li class="none" aria-disabled="true">'${esc(q)}'와 맞는 시설이 없습니다</li>`;
  ac.hidden = false; srch.setAttribute('aria-expanded', 'true'); srch.removeAttribute('aria-activedescendant');
}
function closeAc() { ac.hidden = true; srch.setAttribute('aria-expanded', 'false'); srch.removeAttribute('aria-activedescendant'); }
function pick(i) { S.place = acList[i]; S.venue = ''; closeAc(); renderPlace(); renderVenue(); renderSum(); loadDetail(); }
/* 채택안: 홀(공간)이 있는 시설만 홀 선택 목록을 보여 줌. 없으면 숨기고 값도 비움 */
function renderVenue() {
  const v = venuesOf(S.place?.facility_id), sel = $('pvenue');
  $('venueWrap').hidden = !v; $('pvenueReq').hidden = !v?.required;
  if (!v) { S.venue = ''; sel.innerHTML = ''; return; }
  if (S.venue && !v.list.includes(S.venue)) S.venue = '';
  sel.innerHTML = `<option value="">${v.required ? '홀을 선택하세요' : '자동 (테마에 맞춤)'}</option>` + v.list.map(n => `<option value="${esc(n)}"${n === S.venue ? ' selected' : ''}>${esc(n)}</option>`).join('');
}
const EXH_VENUES = ['한가람미술관', '서예박물관', '전시실(특별전·기획전)'];
$('pvenue').addEventListener('change', e => {
  S.venue = e.target.value;
  if (S.venue && !S.genre && EXH_VENUES.includes(S.venue)) { S.genre = '단체전·기획전'; S.etype = 'EXHIBITION'; renderThemes(); }   // 전시 공간이면 기본 유형(바꿀 수 있음)
  renderSum();
});
let tq;
srch.addEventListener('input', () => { $('okBadge').hidden = true; clearTimeout(tq); tq = setTimeout(() => search(srch.value.trim()), 150); });
srch.addEventListener('focus', () => { srch.select(); search(''); });
srch.addEventListener('keydown', e => {
  if (ac.hidden || !acList.length) return;
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault(); acIdx = (acIdx + (e.key === 'ArrowDown' ? 1 : -1) + acList.length) % acList.length;
    [...ac.children].forEach((li, i) => li.setAttribute('aria-selected', i === acIdx)); srch.setAttribute('aria-activedescendant', 'opt' + acIdx);
  } else if (e.key === 'Enter' && acIdx >= 0) { e.preventDefault(); pick(acIdx); }
  else if (e.key === 'Escape') closeAc();
});
ac.addEventListener('mousedown', e => { const li = e.target.closest('li[data-i]'); if (li) { e.preventDefault(); pick(+li.dataset.i); } });
srch.addEventListener('blur', () => setTimeout(() => { closeAc(); if (S.place && $('okBadge').hidden) { srch.value = S.place.name; $('okBadge').hidden = false; } }, 120));

/* ---------- 프로그램 유형: 옵션 API의 event_types 중 하나 ---------- */
const CHK = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12l5 5 9-10"/></svg>';
const radioChips = (list, isOn) => list.map(t => `<button type="button" class="pchip" role="radio" data-c="${t.code}" aria-checked="${isOn(t.code)}" aria-pressed="${isOn(t.code)}">${CHK}${t.label}</button>`).join('');
function renderThemes() {
  /* 채택안: 세부 유형 선택 상자(공연·전시·교육·체험 묶음). 고른 값의 묶음이 계약 event_type 이 됨 */
  $('petype').innerHTML = `<option value="">테마를 선택하세요</option>` + GENRE_GROUPS.map(g => `<optgroup label="${esc(g.label)}">${g.list.map(n => `<option value="${esc(n)}"${n === S.genre ? ' selected' : ''}>${esc(n)}</option>`).join('')}</optgroup>`).join('');
  $('themes').innerHTML = `<div class="chips">${radioChips(OPT.o.event_types || [], c => S.etype === c)}</div>`;
}
$('petype').addEventListener('change', e => { S.genre = e.target.value; if (S.genre) S.etype = genreCode(S.genre); renderSum(); });
/* 채택안: 문화시설 선택 상자 — 백엔드 시설 목록(지원 시설)으로 채움 */
async function loadFacilitySelect() {
  try {
    const { facilities } = await getFacilities('');
    facList = facilities;
    $('pfac').innerHTML = '<option value="">시설을 선택하세요</option>' + facilities.map(f => `<option value="${esc(f.facility_id)}"${f.facility_id === S.place?.facility_id ? ' selected' : ''}>${esc(f.name)}</option>`).join('');
  } catch (e) { toast(`시설 목록을 불러오지 못했습니다. ${errText(e)[0]} (${errCode(e)})`); }
}
let facList = [];
$('pfac').addEventListener('change', e => {
  S.place = facList.find(f => f.facility_id === e.target.value) || null; S.venue = '';
  renderPlace(); renderVenue(); renderSum(); loadDetail();
});
$('themes').addEventListener('click', e => {
  const b = e.target.closest('.pchip'); if (!b) return;
  S.etype = b.dataset.c; renderThemes(); renderSum();
  $('themes').querySelector(`[data-c="${S.etype}"]`).focus();
});

/* ---------- 설명: server input-policy determines requiredness and length; never truncate ---------- */
/* 입력 칸 너비에 맞춰 줄바꿈하고, 내용이 늘어나면 아래로 자동 확장 */
export function fitDesc() { const el = $('pdesc'); if (!el || !el.offsetParent) return; el.style.height = 'auto'; el.style.height = `${el.scrollHeight + 2}px`; }
$('pdesc').addEventListener('input', () => { $('pdescN').textContent = fmtN($('pdesc').value.length); fitDesc(); renderSum(); });
addEventListener('resize', fitDesc);
/* Do not let native maxlength silently insert only the first part of a long paste. */
$('pdesc').addEventListener('paste', e => {
  const el = $('pdesc'), text = e.clipboardData?.getData('text/plain');
  if (text == null || !INPUT.policy) return;
  const length = el.value.length - ((el.selectionEnd ?? 0) - (el.selectionStart ?? 0)) + text.length;
  if (length > INPUT.policy.description_max_length) {
    e.preventDefault();
    const message = `기획안 설명은 ${fmtN(INPUT.policy.description_max_length)}자 이하로 입력하십시오. 붙여 넣은 내용이 길어 입력하지 않았습니다.`;
    $('inputPolicyStatus').textContent = message; toast(message);
  }
});
$('pname').addEventListener('input', () => renderSum());

/* ---------- 운영 시간: 30분 단위 선택 (계약 HH:mm · 자정 넘김 없음). 일 단위 예측이라 총량에는 반영되지 않음 ---------- */
const STEP = 30;
function fillTime() {
  const opt = (from, to, cur) => { let h = `<option value=""${cur == null ? ' selected' : ''}>직접 선택</option>`; for (let m = from; m <= to; m += STEP) h += `<option value="${m}"${m === cur ? ' selected' : ''}>${fmtT(m)}</option>`; return h; };
  $('t0').innerHTML = opt(0, 1380, S.t0); $('t1').innerHTML = opt(30, 1410, S.t1);
}
function setT(key, v) {
  S[key] = v;
  fillTime(); renderSum();
}
$('t0').addEventListener('change', e => setT('t0', e.target.value === '' ? null : +e.target.value));
$('t1').addEventListener('change', e => setT('t1', e.target.value === '' ? null : +e.target.value));
export function renderTime() { fillTime(); }

/* 설명 칸: 입력 정책을 불러오면 표시. STANDARD 계열은 필수, 시연 경로(DAILY_PYTHON_DEMO)는 선택 입력
   (AI 서버가 가상인터뷰 질문의 '소개'·흥행 잠재력 등급에 참고. 비워 두면 예전처럼 빈 문자열 전송) */
const descShown = () => true;   // 채택안 시연: 기획안 설명(선택)은 입력 정책과 관계없이 항상 표시 (인지도 라벨·유사사례·인터뷰에 쓰임)
const descRequired = () => INPUT.policy?.description_required === true;
function renderInputPolicy() {
  const p = INPUT.policy, issues = scenarioInputIssues(), desc = descShown(), req = descRequired();
  $('descWrap').hidden = !desc; requestAnimationFrame(fitDesc);
  $('pdesc').disabled = !desc;
  $('pdesc').required = req;
  $('pdesc').setAttribute('aria-required', String(req));
  $('pdescReq').hidden = !req; $('pdescOpt').hidden = !desc || req;
  $('pdesc').placeholder = desc && !req ? '예: 대표 작가·작품, 체험 프로그램, 포토존 등 (선택 · 가상인터뷰와 흥행 잠재력 판단에 참고)' : '';
  if (p) $('pdesc').maxLength = p.description_max_length;
  else $('pdesc').removeAttribute('maxlength');
  $('pdescMax').textContent = p ? fmtN(p.description_max_length) : '—';
  $('timeInputs').hidden = !p?.operating_time_required;
  $('t0').disabled = $('t1').disabled = !p?.operating_time_required;
  $('policyRetry').hidden = !!p;
  $('goalVisitors').disabled=!p?.ai_options_supported;
  $('interviewSeg').querySelectorAll('button').forEach(b=>{b.disabled=!p?.ai_options_supported;b.setAttribute('aria-pressed',String(S.interview===(b.dataset.on==='true')));});
  $('nPersonas').disabled=!p?.ai_options_supported||!S.interview;
  $('interviewAvailability').textContent=!p?.ai_options_supported?'현재 목표 인원·가상인터뷰를 사용할 수 없습니다.':!p.interview_llm_configured?'현재 가상인터뷰를 사용할 수 없습니다. 관람객 예측은 정상 제공됩니다.':'가상인터뷰는 실제 이용자 조사가 아닌 AI 생성 응답입니다. 인터뷰 실패와 관계없이 관람객 예측은 제공됩니다.';
  /* 입력 정책 안내: 아직 입력이 필요한 항목만 표시 (없으면 숨김) */
  $('inputPolicyStatus').textContent = issues.join(' ');
  $('inputPolicyStatus').hidden = !issues.length;
  $('policyBox').hidden = !issues.length && !!p;
}

/* 키워드 입력은 2026-10-14에 화면에서 뺐습니다 */

/* ---------- 목표 · 옵션: 목표 연령·성별(계약 코드 그대로) · 요금(미정/무료/유료) ----------
   백엔드 B안 지원 범위: 연령·성별 코드, 무료 또는 1인 정액(성인·어린이). 목표 인원·가상인터뷰·가족 같은 별칭은 미지원 */
const AGE_PICK = AGE_UI.filter(([c]) => c !== 'ALL');
/* 목표 대상 칩: 백엔드가 받는 값 그대로 — 연령대(여러 개) + 성별(하나).
   가족·시니어·2030 같은 묶음 표현은 백엔드 미지원이라 칩으로 두지 않음 */
const ageChip = () => null;
function renderOptional() {
  const g = c => S.gender.size === 1 && S.gender.has(c);
  $('tgtChips').innerHTML = AGE_PICK.map(([c, l]) => `<button type="button" class="chip4" data-a="${c}" aria-pressed="${S.ages.has(c)}">${l}</button>`).join('')
    + '<span class="chipsep" aria-hidden="true"></span>'
    + [['F', '여성'], ['M', '남성']].map(([c, l]) => `<button type="button" class="chip4" data-g="${c}" aria-pressed="${g(c)}">${l}</button>`).join('');
  /* 요금: 가상인터뷰를 켰을 때만 입력 가능. 꺼져 있으면 기존 선택값은 그대로 보이되 수정할 수 없고 요청에도 넣지 않음 */
  const ft = S.feeType, on = feeActive();
  $('feeDep').classList.toggle('off', !on);
  $('feeNote').textContent = on ? '선택 · 예상 관람객과 가상인터뷰에 반영' : '현재 입력할 수 없음';
  $('feeSeg').classList.toggle('dis', !on);
  $('feeSeg').querySelectorAll('[data-f]').forEach(b => { b.setAttribute('aria-pressed', b.dataset.f === ft); b.disabled = !on; });
  const el = $('feeAdult'), paidOn = on && ft === 'PAID';
  el.disabled = !paidOn; el.closest('.amt').classList.toggle('dis', !paidOn);
  el.setAttribute('aria-invalid', String(feeMissing()));
}
$('tgtChips').addEventListener('click', e => {
  const b = e.target.closest('.chip4:not([disabled])'); if (!b) return;
  if (b.dataset.a) { const c = b.dataset.a; S.ages.delete('ALL'); S.ages.has(c) ? S.ages.delete(c) : S.ages.add(c); }
  if (b.dataset.g) { const c = b.dataset.g, on = S.gender.size === 1 && S.gender.has(c); S.gender.clear(); if (!on) S.gender.add(c); }
  renderOptional(); renderSum(); $('tgtChips').querySelector(`[data-${b.dataset.a ? 'a' : 'g'}="${b.dataset.a || b.dataset.g}"]`)?.focus();
});
$('feeSeg').addEventListener('click', e => {
  const b = e.target.closest('[data-f]'); if (!b || b.disabled || !feeActive()) return; S.feeType = b.dataset.f;
  if (S.feeType === 'FREE') { S.fee.adult = '0'; S.fee.child = ''; }
  if (S.feeType === 'PAID' && (S.fee.adult === '' || +S.fee.adult === 0)) S.fee.adult = '';
  S.fee.child = ''; $('feeAdult').value = S.feeType === 'PAID' ? S.fee.adult : '';
  renderOptional(); renderSum();
});
$('feeAdult').addEventListener('input', e => { if (!feeActive()) return; S.fee.adult = e.target.value; e.target.setAttribute('aria-invalid', String(feeMissing())); renderSum(); });
const won = v => (v === '' || v == null) ? null : (+v === 0 ? '무료' : `${fmtN(+v)}원`);
function targetText() {
  const a = ageChip()?.[1] || (S.ages.size && !S.ages.has('ALL') ? AGE_PICK.filter(([c]) => S.ages.has(c)).map(([, l]) => l).join('·') : '');
  const g = S.gender.size === 1 ? (S.gender.has('F') ? '여성' : '남성') : '';
  return [a, g].filter(Boolean).join(' ') || '전체';
}
/* 요금 문구: feeText()는 글자만(확인 창에서 esc로 감쌈), feeHtml()은 오른쪽 요약용 마크업 */
function feeText() {
  if (!feeActive()) return '미입력';
  if (S.feeType === 'FREE') return '무료';
  if (S.feeType !== 'PAID') return '선택 안 함';
  return S.fee.adult !== '' && S.fee.adult != null ? `유료 (성인 ${won(S.fee.adult)})` : '유료 · 금액 미입력';
}
function feeHtml() {
  if (!feeActive()) return '<small>선택</small>';
  if (S.feeType === 'PAID' && S.fee.adult !== '' && S.fee.adult != null) return `유료 <small>(성인 ${esc(won(S.fee.adult))})</small>`;
  return esc(feeText());
}
function optText() { return `${targetText()} · ${feeText()}`; }

/* ---------- 오른쪽 기획안 요약 + 입력 단계 ---------- */
export function renderSum() {
  renderInputPolicy();
  const r = rangeInfo(), desc = $('pdesc').value.trim(), name = $('pname').value.trim();
  const put = (id, val, miss, html) => { const el = $(id); el.classList.toggle('miss', !!miss); if (html) el.innerHTML = val; else el.textContent = val; };
  put('sumName', name || '이름 없는 프로젝트', !name);
  put('sumPlace', S.place ? `${S.place.name}${S.placeDetail && !S.placeDetail.error ? (S.placeDetail.supported ? ' · 예측 지원' : ' · 예측 미지원') : ''}` : '문화시설 미선택', !S.place);
  put('sumDate', S.start && S.end ? `${fmtD(S.start).slice(5)} ~ ${fmtD(S.end).slice(5)} <small>(운영 ${r.ops}일)</small>` : '미입력', !(S.start && S.end), true);
  const w = [...S.offW].sort((a, b) => ((a + 6) % 7) - ((b + 6) % 7)).map(i => WD[i] + '요일'), od = [...S.offD].sort().map(k => { const d = parseD(k); return `${d.getMonth() + 1}월 ${d.getDate()}일`; });
  put('sumOffW', w.join(', ') || '없음', !w.length); put('sumOffD', od.length > 3 ? `${od.slice(0, 2).join(' · ')} 외 ${od.length - 2}일` : od.join(' · ') || '없음', !od.length);
  put('sumTarget', targetText(), targetText() === '전체'); put('sumFee', feeHtml(), !feeActive() || S.feeType === 'NONE', true);
  put('sumInterview', !S.interview ? '사용 안 함' : `${S.nPersonas}명${INPUT.policy?.interview_llm_configured ? ' · AI 생성 응답' : ' · 현재 사용 불가'}`, !S.interview || !INPUT.policy?.interview_llm_configured);
  const st = stepState(name, desc, r);
  $('go').disabled = !(st[0].ok && st[1].ok && st[2].ok && S.etype && !scenarioInputIssues().length);
  /* 진행 표시(now)는 아직 끝나지 않은 첫 필수 단계 하나에만. 완료된 단계에는 붙이지 않음 */
  const cur = st.findIndex(s => s.req && !s.ok);
  document.querySelectorAll('#instep li').forEach((li, i) => {
    const s = st[i];
    li.classList.toggle('done', s.ok && s.state !== 'opt');
    li.classList.toggle('opt', s.state === 'opt');
    li.classList.toggle('warn', s.state === 'warn');
    li.classList.toggle('now', i === cur);
    $('isT' + (i + 1)).textContent = s.text;
  });
  const all = st.every(s => s.ok);
  $('sumState').textContent = all ? '입력 완료' : '입력 중';
  $('sumState').classList.toggle('ok', all);
}
/* 입력 단계 판정
   ① 기본 정보(필수): 프로젝트명 · 문화시설 (+ 서버가 설명을 필수로 요구할 때 설명)
   ② 일정과 휴관(필수): 운영 기간(시작·종료) · 운영일 1일 이상 (+ 서버가 요구할 때 운영 시간)
   ③ 목표 · 옵션(선택): 미입력이어도 진행 가능. 입력한 값이 규칙에 어긋날 때만 '확인 필요' */
function stepState(name, desc, r) {
  const need = (items) => { const n = items.filter(Boolean).length, t = items.length; return { ok: n === t, n, t }; };
  const b = need([!!name, !!S.place, ...(descRequired() ? [!!desc] : [])]);
  const timeOk = S.t0 != null && S.t1 != null && S.t0 < S.t1;
  const period = !!(S.start && S.end);
  const c = need([period, ...(INPUT.policy?.operating_time_required ? [timeOk] : [])]);
  const noOps = period && r.ops === 0;
  const s1 = { req: true, ok: b.ok, state: b.ok ? 'done' : 'todo', text: b.ok ? '완료' : `${b.n}/${b.t}` };
  const s2 = noOps ? { req: true, ok: false, state: 'warn', text: '운영일 없음' }
    : { req: true, ok: c.ok, state: c.ok ? 'done' : 'todo', text: c.ok ? '완료' : `${c.n}/${c.t}` };
  /* 선택 단계: 고른 항목 수만 표시. 유료 금액 누락 · 인터뷰 인원/목표 인원 형식 오류는 확인 필요 */
  const picked = [targetText() !== '전체', S.goalVisitors !== '' && S.goalVisitors != null, S.interview].filter(Boolean).length;
  const optBad = feeMissing() || aiOptionsIssues(INPUT.policy, S).length > 0;
  const s3 = optBad ? { req: false, ok: false, state: 'warn', text: '확인 필요' }
    : { req: false, ok: true, state: picked ? 'done' : 'opt', text: picked ? `${picked}개 선택` : '선택 사항' };
  return [s1, s2, s3];
}
/* 입력 단계 목록: 누르면 그 섹션으로 */
document.querySelectorAll('#instep a').forEach(a => a.addEventListener('click', e => {
  e.preventDefault(); const sec = document.querySelector(a.getAttribute('href'));
  const y = sec.getBoundingClientRect().top + scrollY - 88;
  scrollTo({ top: y, behavior: reduce ? 'auto' : 'smooth' }); sec.querySelector('input, button, select')?.focus({ preventScroll: true });
}));
app.renderSum = renderSum;

/* ---------- 확인 창: P05 사전 검증 결과를 보여주고, 실행할 수 있을 때만 시작 ---------- */
/* 설명 속성 종류(계약 코드) → 화면 이름. 모르는 코드는 표시하지 않음 */
const APPLY_L = { APPLIED: ['반영', 'ok'], STORED: ['저장만', 'st'], NOT_APPLICABLE: ['해당 없음', 'na'] };
const FIELD_L = { program_name: '프로젝트명', event_type: '테마', description: '기획안 설명', facility_id: '문화시설', start_date: '시작일', end_date: '종료일',
  operating_schedule: '운영 요일·시간', fee: '요금', indoor_outdoor: '실내·야외', target_audience: '타깃', confirmed_attributes: '설명 속성' };
const REASON_L = { MOCK_FIXTURE_NOT_MODEL: '연동 시험용 고정값 선택에만 사용', NOT_MODEL_VALIDATED: '아직 검증되지 않아 예측에 쓰지 않음', NO_ATTRIBUTES_SELECTED: '선택한 속성 없음' };
export { FIELD_L, REASON_L, APPLY_L };
let lastF = null, confirmBusy = false;

/* ---------- P04 설명 속성 (선택 기능, 계약 1.2) ----------
   같은 프로그램명·유형·설명이면 받은 Plan을 다시 씁니다. 실행(P06)하면 그 Plan은 봉인되므로 지웁니다.
   P04가 실패하거나 Plan 오류가 나면 Plan 없이 '직접 실행 경로(1.1)'로 진행합니다. */
let plan = null;           // { key, plan_id, plan_version, attributes[], selected:Set }
const planKey = b => [b.program_name, b.event_type, b.description].join('\u0000');
async function ensurePlan(body) {
  if (!USE_PLAN_STRUCTURE) return { note: '' };
  if (plan && plan.key === planKey(body)) return { note: '' };
  plan = null;
  try {
    const r = await structurePlan(body);
    plan = { key: planKey(body), plan_id: r.plan_id, plan_version: r.plan_version, attributes: r.attributes || [], selected: new Set() };
    return { note: '' };
  } catch (e) { return { note: `설명 속성 추천을 받지 못해 속성 없이 진행합니다. (${errCode(e)})` }; }
}
function withPlan(body) {
  if (!plan) return body;
  return { ...body, plan_id: plan.plan_id, plan_version: plan.plan_version, confirmed_attributes: [...plan.selected] };
}
const PLAN_ERR = ['PLAN_NOT_FOUND', 'PLAN_CONTENT_CONFLICT', 'PLAN_VERSION_CONFLICT', 'PLAN_ALREADY_USED', 'UNCONFIRMED_ATTRIBUTES'];

/* 서버가 짚은 입력 칸 강조 (field: program_name · description · facility_id …) */
const FIELD_EL = { program_name: 'pname', description: 'pdesc', facility_id: 'pfac' };
function markFields(fields) {
  document.querySelectorAll('.fld-err').forEach(el => el.classList.remove('fld-err'));
  fields.filter(Boolean).forEach(f => { const el = $(FIELD_EL[f.split('.')[0]]); el && el.classList.add('fld-err'); });
}
['pname', 'pdesc', 'psearch'].forEach(id => $(id).addEventListener('input', () => $(id).classList.remove('fld-err')));

/* 확인 창 휴관 줄: 오른쪽 요약과 같은 값 (매주 휴관 요일 · 특정 휴관일 수) */
function offRows() {
  const w = [...S.offW].sort((a, b) => ((a + 6) % 7) - ((b + 6) % 7)).map(i => WD[i]);
  const parts = [w.length ? `매주 ${w.join('·')}` : '', S.offD.size ? `특정일 ${S.offD.size}일` : ''].filter(Boolean);
  return `<div><dt>휴관</dt><dd>${esc(parts.join(' · ') || '없음')}</dd></div>`;
}
async function openConfirm() {
  const issues = scenarioInputIssues();
  if (issues.length) { toast(issues.join(' ')); return; }
  if (confirmBusy) return; confirmBusy = true;
  const r = rangeInfo(), direct = toScenarioInput(); lastF = lastF && document.contains(lastF) && !lastF.closest('.dlg') ? lastF : document.activeElement;
  $('go').classList.add('busy'); $('go').setAttribute('aria-busy', 'true');
  let v = null, err = null, notes = [];
  const pr = await ensurePlan(direct); if (pr.note) notes.push(pr.note);
  let body = withPlan(direct);
  try { v = await validateScenario(body); }
  catch (e) {
    err = e;
    /* Plan 문제(409·404·422) → Plan을 버리고 직접 경로로 한 번 더 검증 */
    if (plan && PLAN_ERR.includes(e.code)) {
      plan = null; body = direct; notes.push(`${errText(e)[0]} — 설명 속성 없이 다시 확인했습니다. (${errCode(e)})`);
      try { v = await validateScenario(body); err = null; } catch (e2) { err = e2; }
    }
  }
  $('go').classList.remove('busy'); $('go').removeAttribute('aria-busy'); confirmBusy = false;
  const can = !!v && v.valid === true;   // valid=true 는 facility_supported·predictable=true 를 포함 (가이드 3장)
  /* 오류 코드는 화면에 쓰지 않고 마우스를 올리면 보이게 (문의 시 확인용) */
  const li = x => `<li title="${esc(x.code || '')}"><b>${esc(x.message)}</b>${x.field ? `<small>${FIELD_L[x.field.split('.')[0]] || esc(x.field)}</small>` : ''}</li>`;
  markFields(err ? [err.field] : (v?.issues || []).map(x => x.field));
  let check = '';
  if (err) { const [t, dsc] = errText(err); check = `<div class="vchk bad" role="alert"><b>사전 검증을 하지 못했습니다 · ${t}</b><p>${dsc}<br><small>${esc(errCode(err))}</small></p></div>`; }
  else {
    if (!v.facility_supported) check += `<div class="vchk bad" role="alert"><b>이 시설은 아직 예측을 지원하지 않습니다</b></div>`;
    if (v.issues?.length) check += `<div class="vchk bad" role="alert"><b>이 조건으로는 검증할 수 없습니다</b><ul>${v.issues.map(li).join('')}</ul></div>`;
    if (v.warnings?.length) check += `<div class="vchk warn"><b>참고</b><ul>${v.warnings.map(li).join('')}</ul></div>`;
    /* 입력 반영 여부(v.inputs)는 확인 팝업에 표시하지 않음 — 결과 화면 '결과 안내 및 유의사항'에서 다룸. 검증 로직은 그대로 */
  }
  /* 설명 속성(P04) 선택 UI는 화면에서 뺐음(11/19). P04 호출·Plan 전달은 그대로이며 속성은 선택하지 않은 상태(confirmed_attributes: [])로 보냄.
     P04 실패·Plan 충돌로 직접 경로로 바뀐 사실은 사용자 할 일이 없으므로 화면에 쓰지 않고 콘솔에만 남김 */
  if (notes.length) console.info('[P04]', notes.join(' / '));
  document.querySelectorAll('.dlg-scrim, .dlg').forEach(x => x.remove());
  const sc = document.createElement('div'); sc.className = 'dlg-scrim';
  const d = document.createElement('div'); d.className = 'dlg'; d.setAttribute('role', 'dialog'); d.setAttribute('aria-modal', 'true'); d.setAttribute('aria-labelledby', 'dlgH');
  d.innerHTML = `<button type="button" class="x" id="dlgX" aria-label="닫기"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg></button>
  <div class="spark" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M14 3l1.6 4.4L20 9l-4.4 1.6L14 15l-1.6-4.4L8 9l4.4-1.6z"/><path d="M6 14l.9 2.1L9 17l-2.1.9L6 20l-.9-2.1L3 17l2.1-.9z"/></svg></div>
  <h2 id="dlgH">${can ? '검증 조건 확인' : '입력 조건 확인 필요'}</h2><p>입력한 기획안 그대로 검증합니다.<br>검증 후에는 조건을 변경할 수 없습니다.</p>
  ${v?.data_mode === 'MOCK' ? '<p class="mockline">연동 시험(Mock) 모드 · 결과는 가상 수치입니다</p>' : ''}
  <dl class="rows"><div><dt>프로젝트</dt><dd>${esc(body.program_name)}<small>${esc(S.place.name)}${S.venue ? ` · ${esc(S.venue)}` : ''}</small></dd></div>${descShown() && (descRequired() || $('pdesc').value.trim()) ? `<div><dt>기획안 설명</dt><dd>${esc(body.description)}</dd></div>` : ''}<div><dt>목표층</dt><dd>${esc(targetText())}</dd></div><div><dt>운영 기간</dt><dd>${r.text}<small>기간 ${r.tot}일 · 휴관 ${r.off}일 · 운영 ${r.ops}일</small></dd></div>${offRows()}${INPUT.policy.operating_time_required ? `<div><dt>운영 시간</dt><dd>${esc(timeTxt())}</dd></div>` : ''}${INPUT.policy.ai_options_supported && S.goalVisitors !== '' && S.goalVisitors != null ? `<div><dt>목표 인원</dt><dd>${fmtN(+S.goalVisitors)}명</dd></div>` : ''}${feeActive() ? `<div><dt>가상인터뷰</dt><dd>${esc(String(S.nPersonas))}명<small>AI 생성 응답</small></dd></div><div><dt>요금</dt><dd>${esc(feeText())}</dd></div>` : ''}</dl>
  ${check}
  <div class="acts"><button type="button" class="prev" id="dlgBack">입력 수정</button><button type="button" class="hotbtn" id="dlgGo" ${can ? '' : 'disabled'}>검증 시작<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14M13 6l6 6-6 6"/></svg></button></div>`;
  document.body.append(sc, d); (can ? $('dlgGo') : $('dlgBack')).focus();
  const close = () => { sc.remove(); d.remove(); lastF && lastF.focus(); lastF = null; };
  sc.onclick = close; $('dlgBack').onclick = close; $('dlgX').onclick = close;
  $('dlgGo').onclick = () => { sc.remove(); d.remove(); lastF = null; plan = null; app.newRun(body); };   // 실행 1건 = 새 Idempotency-Key · 쓴 Plan은 봉인되므로 버림
  d.addEventListener('keydown', e => {
    if (e.key === 'Escape') close();
    if (e.key === 'Tab') { const f = [...d.querySelectorAll('button:not([disabled]), summary')]; const i = f.indexOf(document.activeElement);
      if (e.shiftKey && i <= 0) { e.preventDefault(); f[f.length - 1].focus(); } else if (!e.shiftKey && i === f.length - 1) { e.preventDefault(); f[0].focus(); } }
  });
}
$('go').onclick = openConfirm;
$('bform').addEventListener('submit', e => e.preventDefault());

/* ---------- 처음 불러오기: 옵션 + 시연용 예시 값 ---------- */
export async function initInput() {
  INPUT.policy = null;
  renderInputPolicy();
  try {
    OPT.o = await getOptions();
    for (const [g, list] of Object.entries(OPT.o)) if (Array.isArray(list)) list.forEach(t => OPT.label[g + ':' + t.code] = t.label);
  } catch (e) {
    $('placeCard').innerHTML = `<div class="load-err" role="alert"><b>선택값을 불러오지 못했습니다 · ${errText(e)[0]}</b><span>${errText(e)[1]} <small>${esc(errCode(e))}</small></span><button type="button" class="outbtn" id="optRetry">다시 시도</button></div>`;
    $('optRetry').onclick = initInput; renderPlace(); renderVenue(); app.renderCal(); renderSum(); return;
  }
  try { INPUT.policy = parseInputPolicy(await getInputPolicy()); applyPlanningWindow(INPUT.policy); }
  catch { INPUT.policy = null; }
  /* 시연용 예시 입력 = 계약서 Mock 공통 시나리오 (examples/06). 실서비스에서는 빈 칸으로 시작
     FAC_DEMO_001 · 전시 · 2026-11-16~29 · 토·일 · 14~20시 · 유료 성인 5,000원 · 실내 · 20·30대 */
  if (!S.place && USE_MOCK) {   // 예시 값은 Mock(연동 시험)에서만. REAL은 빈 입력으로 시작 (고정 기간이 이미 지난 날짜라서)
    /* 시설이 여럿이어도 MOCK 고정 시설(FAC_DEMO_001)을 고름. 없으면 비워 두고 사용자가 검색 */
    try { const { facilities } = await getFacilities(''); S.place = facilities.find(f => f.facility_id === 'FAC_DEMO_001') || null; } catch { /* 검색으로 다시 고르면 됨 */ }
    if (S.place) loadDetail();
    $('pname').value = '주말 미디어아트 특별전';
    $('pdesc').value = '주말 오후 실내에서 진행하는 미디어아트 전시'; fitDesc();
    S.start = new Date(2026, 10, 16); S.end = new Date(2026, 10, 29); S.view = { y: 2026, m: 10 };
    S.offW = new Set([1, 2, 3, 4, 5]);           // 월~금 휴무 → 토·일 운영
    S.t0 = null; S.t1 = null;                    // Users explicitly select both times, even for a fixture.
    S.feeType = 'PAID'; S.fee.adult = '5000'; $('feeAdult').value = '5000';
    S.io.clear(); S.ages.clear(); S.ages.add('20S'); S.ages.add('30S'); S.gender.clear();
  }
  $('pdescN').textContent = fmtN($('pdesc').value.length);
  /* 프로그램 유형: 현재 예측(B안·MOCK)이 지원하는 유형은 전시 하나 → 고정 */
  if (!S.etype) S.etype = (OPT.o.event_types || []).some(t => t.code === 'EXHIBITION') ? 'EXHIBITION' : (OPT.o.event_types?.[0]?.code || 'EXHIBITION');
  await loadFacilitySelect();
  renderThemes(); renderOptional(); renderPlace(); renderVenue(); app.renderCal(); renderTime(); renderSum();
  requestAnimationFrame(() => app.scrollCalTo && app.scrollCalTo(S.start));
}

/* =========================================================
   입력 수정 · 새 검증
   - 입력 수정: 마지막으로 보낸 기획안(store.body)을 입력 칸에 그대로 다시 채워 입력 화면으로
   - 새 검증: 입력 칸을 모두 비운 빈 화면으로
   ========================================================= */
const toMin = t => { const m = /^(\d{1,2}):(\d{2})/.exec(t || ''); return m ? +m[1] * 60 + +m[2] : null; };
const AGE_BACK = { UNDER_10: 'U20', '10S': 'U20', '20S': '20S', '30S': '30S', '40S': '40S', '50S': '50S', '60S': '60S', '70_PLUS': '70_PLUS' };
export function fillFromBody(b, facName) {
  if (!b) return;
  S.interview=b.ai_options?.interview===true;S.nPersonas=b.ai_options?.n_personas??8;S.goalVisitors=b.ai_options?.goal_visitors??'';S.venue=b.ai_options?.venue??'';S.genre=b.ai_options?.genre??'';
  $('nPersonas').value=S.nPersonas;$('goalVisitors').value=S.goalVisitors;
  $('pname').value = b.program_name || '';
  $('pdesc').value = typeof b.description === 'string' ? b.description : ''; fitDesc();
  $('pdescN').textContent = fmtN($('pdesc').value.length);
  S.place = b.facility_id ? { facility_id: b.facility_id, name: facName || b.facility_id } : null; S.placeDetail = null;
  if (S.place) loadDetail();
  S.start = b.start_date ? parseD(b.start_date) : null; S.end = b.end_date ? parseD(b.end_date) : null;
  if (S.start) S.view = { y: S.start.getFullYear(), m: S.start.getMonth() };
  const open = new Set(b.operating_schedule?.days_of_week || []);
  S.offW = new Set(DAY_CODES.map((c, i) => [c, i]).filter(([c]) => open.size && !open.has(c)).map(([, i]) => i));
  S.offD = new Set(b.operating_schedule?.[OFF_DATES_KEY] || []);
  const t0 = toMin(b.operating_schedule?.start_time), t1 = toMin(b.operating_schedule?.end_time);
  S.t0 = t0; S.t1 = t1;
  S.fee = { adult: '', youth: '', child: '' };
  if (!b.fee) S.feeType = 'NONE';
  else if (b.fee.fee_type === 'FREE') { S.feeType = 'FREE'; S.fee.adult = '0'; }
  else { S.feeType = 'PAID'; S.fee.adult = b.fee.adult_fee_krw != null ? String(b.fee.adult_fee_krw) : ''; }
  $('feeAdult').value = S.feeType === 'PAID' ? S.fee.adult : '';
  S.ages = new Set((b.target_audience?.age_groups || []).map(a => AGE_BACK[a]).filter(Boolean));
  const g = b.target_audience?.gender; S.gender = new Set(g === 'ALL' ? ['F', 'M'] : g ? [g] : []);
  if (b.event_type) S.etype = b.event_type;
  renderThemes(); renderOptional(); renderPlace(); renderVenue(); app.renderCal && app.renderCal(); renderTime(); renderSum();
}
export function resetForm() {
  S.interview=false;S.nPersonas=8;S.goalVisitors='';$('nPersonas').value='8';$('goalVisitors').value='';
  ['pname', 'pdesc', 'psearch', 'feeAdult'].forEach(id => { $(id).value = ''; $(id).classList.remove('fld-err'); });
  S.venue = ''; S.genre = ''; $('venueWrap').hidden = true; $('pvenue').innerHTML = ''; $('pfac').value = ''; $('petype').value = '';
  $('pdescN').textContent = '0';
  S.place = null; S.placeDetail = null; S.start = null; S.end = null; S.oneDay = false; S.view = { y: new Date().getFullYear(), m: new Date().getMonth() };
  S.offW = new Set(); S.offD = new Set(); S.t0 = null; S.t1 = null;
  S.feeType = 'NONE'; S.fee = { adult: '', youth: '', child: '' }; S.ages = new Set(); S.gender = new Set(); S.io = new Set();
  renderOptional(); renderPlace(); renderVenue(); app.renderCal && app.renderCal(); renderTime(); renderSum();
}
/* 11/29 시연용 빠른 입력: 발표 시나리오 두 개를 버튼 한 번으로 채움(값은 API 요청 모양 그대로 → fillFromBody) */
const ALL_DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
const DEMOS = {
  1: { fac: '국립중앙박물관', body: { program_name: '스투파의 숲, 신비로운 인도 이야기', event_type: 'EXHIBITION', facility_id: 'FAC_NMK',
    description: "남인도 초기 불교 미술을 조명한 특별전입니다. 부처(석가모니)나 고승의 사리를 모신 둥근 탑인 '스투파'를 장식했던 조각과 유물들을 통해, 북인도에서 전해진 불교가 남인도의 토착 신앙과 만나 이룬 활기차고 독창적인 미술 세계를 보여줍니다.",
    start_date: '2023-12-22', end_date: '2024-04-14', operating_schedule: { days_of_week: ALL_DAYS },
    fee: { fee_type: 'PAID', fee_basis: 'PER_PERSON', adult_fee_krw: 15000 },
    ai_options: { interview: true, n_personas: 8, goal_visitors: 60000, venue: '전시실(특별전·기획전)', genre: '단체전·기획전' } } },
  2: { fac: '국립중앙박물관', body: { program_name: '푸른 세상을 빚다. 고려 상형청자', event_type: 'EXHIBITION', facility_id: 'FAC_NMK',
    description: '사람·동물·식물 등 구체적인 형상을 입체적으로 빚어 만든 고려 상형청자를 단독 주제로 조명한 특별전',
    start_date: '2024-11-26', end_date: '2025-03-03', operating_schedule: { days_of_week: ALL_DAYS },
    fee: { fee_type: 'PAID', fee_basis: 'PER_PERSON', adult_fee_krw: 5000 },
    ai_options: { interview: true, n_personas: 8, goal_visitors: 80000, venue: '전시실(특별전·기획전)', genre: '단체전·기획전' },   // 2026-12-01 사용자 요청: 인터뷰 켬
    target_audience: { age_groups: ['40S', '50S'] } } }
};
function fillDemo(k) {
  const d = DEMOS[k]; if (!d) return;
  resetForm();
  fillFromBody(JSON.parse(JSON.stringify(d.body)), d.fac);
  S.oneDay = d.body.start_date === d.body.end_date;   // 하루 공연은 '하루만 진행' 체크
  app.renderCal && app.renderCal(); renderSum();
  document.querySelectorAll('.demo4-b').forEach(b => b.classList.toggle('on', b.dataset.demo === String(k)));
  toast && toast(`시연용 ${k} 입력을 채웠습니다.`);
}
document.querySelectorAll('.demo4-b').forEach(b => b.addEventListener('click', () => fillDemo(b.dataset.demo)));
$('demoClear').addEventListener('click', () => {
  resetForm(); document.querySelectorAll('.demo4-b').forEach(b => b.classList.remove('on'));
  document.querySelectorAll('#bform .fld-err').forEach(el => el.classList.remove('fld-err'));
  toast && toast('입력을 모두 지웠습니다.');
});

/* 화면 어디서든 부르는 두 동작 */
app.editInput = (drop = false) => { const rec = store.get(); if (rec?.body) fillFromBody(rec.body, rec.facility_name); if (drop) store.clear(); app.go('build'); };   // drop: 진행 중이던 검증은 버림
app.newInput = () => { store.clear(); resetForm(); app.go('build'); requestAnimationFrame(() => $('pname').focus({ preventScroll: true })); };
/* 가상인터뷰 켜기/끄기: 요금 칸 활성 상태도 함께 바뀜. 요금 선택값은 유지(끄면 요청에서만 빠짐) */
$('interviewSeg').addEventListener('click',e=>{const b=e.target.closest('button[data-on]');if(!b||b.disabled)return;S.interview=b.dataset.on==='true';if(S.feeType==='PAID')$('feeAdult').value=S.fee.adult;renderOptional();renderSum();});
$('nPersonas').addEventListener('input',e=>{S.nPersonas=e.target.value;renderSum();});
$('goalVisitors').addEventListener('input',e=>{S.goalVisitors=e.target.value;renderSum();});
$('policyRetry').onclick = initInput;
