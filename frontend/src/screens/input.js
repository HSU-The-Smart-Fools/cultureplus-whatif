/* =========================================================
   input.js — 1. 프로젝트 입력 화면
   시설 검색 · 프로그램 유형 · 설명 · 운영 시간 휠 · 선택 항목 · 키워드 · 요약 · 확인 창(P05 사전 검증)
   ========================================================= */
import { $, S, OPT, lab, pad, reduce, toast, rangeInfo, offText, timeTxt, themeLabels, toScenarioInput, fmtN, app, fmtT, AGE_UI, MAXD, fmtD, parseD } from '../core.js';
import { getFacilities, getFacility, getOptions, validateScenario, structurePlan, USE_PLAN_STRUCTURE } from '../api.js';
import { errText, errCode } from '../errors.js';
const esc = v => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

/* ---------- 문화시설 (자동완성) ---------- */
/* P03 상세: 예측 지원 여부(supported)와 데이터 기간(data_coverage). 날짜별 예측 가능 여부는 P05가 정합니다. */
const COVER_WHY = { MOCK_HAS_NO_REAL_COVERAGE: '연동 시험 시설이라 실제 데이터 기간 없음' };
function detailLine(d) {
  if (!d) return '';
  if (d.error) return `<small class="fac-d bad">상세 정보를 불러오지 못했습니다 · ${esc(errCode(d.error))}</small>`;
  const c = d.data_coverage || {}, sup = d.supported ? '<em class="ok">예측 지원</em>' : '<em class="bad">예측 미지원 시설</em>';
  const cov = c.start_date && c.end_date ? `데이터 ${fmtD(parseD(c.start_date))} ~ ${fmtD(parseD(c.end_date))}` : esc(COVER_WHY[c.reason_code] || c.reason_code || '데이터 기간 정보 없음');
  return `<small class="fac-d">${sup} · ${cov}</small>`;
}
function renderPlace() {
  const p = S.place; if (!p) { $('placeCard').innerHTML = ''; $('okBadge').hidden = true; return; }
  $('okBadge').hidden = false; srch.value = p.name;
  $('placeCard').innerHTML = `<div class="fac"><span class="ic" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M6 21V6.5L12 3l6 3.5V21z"/><path d="M9.5 9.5h5M9.5 13h5M9.5 16.5h5"/></svg></span><div><b>${esc(p.name)}</b><small>${esc(p.address || p.region || '주소 정보 없음')}</small>${detailLine(S.placeDetail)}</div><span class="pill">${lab('facility_types', p.facility_type)}</span></div>`;
}
let detReq = 0;
async function loadDetail() {
  const my = ++detReq, id = S.place?.facility_id; S.placeDetail = null; if (!id) return;
  try { const d = await getFacility(id); if (my === detReq) S.placeDetail = d; }
  catch (e) {
    if (my !== detReq) return;
    if (e.code === 'FACILITY_NOT_FOUND') { S.place = null; toast('선택한 시설이 등록되어 있지 않습니다. 다시 골라주세요.'); }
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
function pick(i) { S.place = acList[i]; closeAc(); renderPlace(); renderSum(); loadDetail(); }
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
  $('themes').innerHTML = `<div class="chips">${radioChips(OPT.o.event_types, c => S.etype === c)}</div>`;
}
$('themes').addEventListener('click', e => {
  const b = e.target.closest('.pchip'); if (!b) return;
  S.etype = b.dataset.c; renderThemes(); renderSum();
  $('themes').querySelector(`[data-c="${S.etype}"]`).focus();
});

/* ---------- 프로그램 설명 (계약상 필수 1~5000자. 키워드를 붙여 보내므로 칸은 4800자까지) ---------- */
$('pdesc').addEventListener('input', () => { $('pdescN').textContent = fmtN($('pdesc').value.length); renderSum(); });
$('pname').addEventListener('input', () => renderSum());

/* ---------- 운영 시간: 한 시간 단위 휠 ---------- */
const IH = 48;
const STEP = 30;                                    // 30분 단위
function makeWheel(el, min, max, key) {
  const hs = []; for (let h = min; h <= max; h += STEP) hs.push(h);
  el.innerHTML = '<div class="wl">' + hs.map(h => `<span class="wi" data-h="${h}" aria-hidden="true">${fmtT(h)}</span>`).join('') + '</div>';
  const items = [...el.querySelectorAll('.wi')]; let raf = 0, tm = 0;
  const paint = () => {
    raf = 0; const c = el.scrollTop + el.clientHeight / 2;
    items.forEach(it => {
      const d = (it.offsetTop + IH / 2 - c) / IH, ad = Math.abs(d), p = Math.max(0, 1 - ad / 2.2), e = p * p * (3 - 2 * p);
      it.style.transform = `perspective(520px) rotateX(${Math.max(-48, Math.min(48, -d * 16))}deg) scale(${1 + .32 * e})`;
      it.style.opacity = Math.max(.12, 1 - ad * .34); it.classList.toggle('on', ad < .5);
    });
  };
  const scrollTo = (h, smooth) => { el.scrollTo({ top: (h - min) / STEP * IH, behavior: smooth && !reduce ? 'smooth' : 'auto' }); if (!smooth) paint(); };
  const commit = () => setT(key, Math.max(min, Math.min(max, min + Math.round(el.scrollTop / IH) * STEP)));
  el.addEventListener('scroll', () => { if (!raf) raf = requestAnimationFrame(paint); clearTimeout(tm); tm = setTimeout(commit, 140); }, { passive: true });
  el.addEventListener('click', e => { const it = e.target.closest('.wi'); if (it) scrollTo(+it.dataset.h, true); });
  el.addEventListener('keydown', e => {
    const cur = S[key]; let n = null;
    if (e.key === 'ArrowDown') n = cur + STEP; if (e.key === 'ArrowUp') n = cur - STEP;
    if (e.key === 'PageDown') n = cur + 120; if (e.key === 'PageUp') n = cur - 120;
    if (e.key === 'Home') n = min; if (e.key === 'End') n = max;
    if (n === null) return; e.preventDefault(); n = Math.max(min, Math.min(max, n)); scrollTo(n, true); setT(key, n, true);
  });
  el._to = scrollTo; el.setAttribute('aria-valuemin', min); el.setAttribute('aria-valuemax', max);
}
function setT(key, h, quiet) {
  if (S[key] === h && S.t1 > S.t0) { ariaT(); return; }
  S[key] = h;
  if (S.t1 <= S.t0) {
    if (key === 't0') { S.t1 = Math.min(1410, S.t0 + STEP); $('w1')._to(S.t1, true); }
    else { S.t0 = Math.max(0, S.t1 - STEP); $('w0')._to(S.t0, true); }
    if (!quiet) toast('종료 시간은 시작 시간보다 늦어야 하므로 함께 맞췄습니다.');
  }
  ariaT(); renderSum();
}
function ariaT() {
  [['w0', 't0'], ['w1', 't1']].forEach(([w, k]) => { $(w).setAttribute('aria-valuenow', S[k]); $(w).setAttribute('aria-valuetext', `${Math.floor(S[k] / 60)}시${S[k] % 60 ? ' 30분' : ''}`); });
  const d = S.t1 - S.t0, hh = Math.floor(d / 60), mm = d % 60;
  $('twDur').textContent = `총 ${hh ? hh + '시간' : ''}${hh && mm ? ' ' : ''}${mm ? mm + '분' : ''} 운영`;
}
makeWheel($('w0'), 0, 1380, 't0'); makeWheel($('w1'), 30, 1410, 't1');   // 계약: HH:mm, 00:00~23:30, 자정 넘김 없음
export function renderTime() { $('w0')._to(S.t0, false); $('w1')._to(S.t1, false); ariaT(); }

/* 키워드 입력은 2026-10-14에 화면에서 뺐습니다 */

/* ---------- 선택 항목: 요금 · 실내외 · 타깃 (비워 두면 요청에서 빠짐) ---------- */
function renderOptional() {
  /* 선택 안 함 + 여러 개 고르기 (실내·야외, 성별은 둘 다 고르면 MIXED·ALL로 보냄) */
  const multi = (set, items) => [['', '선택 안 함', !set.size], ...items.map(([c, l]) => [c, l, set.has(c)])]
    .map(([c, l, on]) => `<button type="button" class="pchip" data-c="${c}" aria-pressed="${on}">${CHK}${l}</button>`).join('');
  $('ioType').innerHTML = multi(S.io, [['INDOOR', '실내'], ['OUTDOOR', '야외']]);
  $('genType').innerHTML = multi(S.gender, [['F', '여성'], ['M', '남성']]);
  $('ageType').innerHTML = AGE_UI.map(([c, l]) => `<button type="button" class="pchip" data-c="${c}" aria-pressed="${S.ages.has(c)}">${CHK}${l}</button>`).join('');
}
const pickMany = (el, set) => el.addEventListener('click', e => {
  const b = e.target.closest('.pchip'); if (!b) return; const c = b.dataset.c;
  if (!c) set.clear(); else set.has(c) ? set.delete(c) : set.add(c);
  renderOptional(); renderSum(); el.querySelector(`[data-c="${c}"]`)?.focus();
});
pickMany($('ioType'), S.io); pickMany($('genType'), S.gender);
/* 연령: '전체'를 누르면 다른 칸은 해제, 다른 칸을 누르면 '전체' 해제 */
$('ageType').addEventListener('click', e => {
  const b = e.target.closest('.pchip'); if (!b) return; const c = b.dataset.c;
  if (c === 'ALL') { const on = S.ages.has('ALL'); S.ages.clear(); if (!on) S.ages.add('ALL'); }
  else { S.ages.delete('ALL'); S.ages.has(c) ? S.ages.delete(c) : S.ages.add(c); }
  renderOptional(); renderSum(); $('ageType').querySelector(`[data-c="${c}"]`)?.focus();
});
['adult', 'youth', 'child'].forEach(k => $('fee' + k[0].toUpperCase() + k.slice(1)).addEventListener('input', e => { S.fee[k] = e.target.value; renderSum(); }));
function optText() {
  const p = [], won = v => v === '' ? null : (+v === 0 ? '무료' : `${fmtN(+v)}원`);
  const fee = [['성인', S.fee.adult], ['청소년', S.fee.youth], ['어린이', S.fee.child]].filter(([, v]) => v !== '').map(([k, v]) => `${k} ${won(v)}`);
  if (fee.length) p.push(fee.join('·'));
  if (S.io.size) p.push(S.io.size === 2 ? '실내·야외' : S.io.has('INDOOR') ? '실내' : '야외');
  if (S.ages.size) p.push(AGE_UI.filter(([c]) => S.ages.has(c)).map(([, l]) => l).join('·'));
  if (S.gender.size) p.push(S.gender.size === 2 ? '여성·남성' : S.gender.has('F') ? '여성' : '남성');
  return p.join(', ') || '없음';
}

/* ---------- 요약 패널 + 진행률 ---------- */
export function renderSum() {
  const r = rangeInfo(), desc = $('pdesc').value.trim();
  /* 기획안 카드: 비어 있는 항목은 회색 '미입력', 채운 항목은 진하게 */
  const put = (id, val, miss, html) => { const el = $(id); el.classList.toggle('miss', !!miss); if (html) el.innerHTML = val; else el.textContent = val; };
  put('sumName', $('pname').value || '이름 없는 프로젝트', !$('pname').value.trim());
  put('sumPlace', S.place?.name || '미입력', !S.place);
  put('sumTheme', themeLabels().join(', ') || '미입력', !S.etype);
  put('sumDate', S.start && S.end ? `${r.text}<small class="ops">운영 ${r.ops}일</small>` : '미입력', !(S.start && S.end), true);
  put('sumOff', offText()); put('sumTime', timeTxt());
  const ot = optText(); put('sumOpt', ot, ot === '없음');
  $('go').disabled = !S.place || !S.start || !S.end || !S.etype || !$('pname').value.trim() || !desc || r.ops < 1;
  const chk = [[!!$('pname').value.trim(), '프로젝트명'], [!!desc, '프로그램 설명'], [!!S.place, '문화시설'], [!!S.etype, '프로그램 유형'], [!!(S.start && S.end), '운영 기간'], [r.ops > 0 || !S.start, '운영 요일'], [S.t1 > S.t0, '운영 시간']];
  const p = Math.round(chk.filter(c => c[0]).length / chk.length * 100), miss = chk.filter(c => !c[0]).map(c => c[1]);
  $('inBar').style.transform = `scaleX(${p / 100})`; $('inTxt').textContent = p + '%';
  $('stBar').style.transform = `scaleX(${p / 100})`; $('stTxt').textContent = p + '%';
  $('stMiss').innerHTML = miss.length ? `남은 항목 <b>${miss.join(', ')}</b>` : '<b class="ok">필수 항목을 모두 입력했습니다</b>';
  $('instick').classList.toggle('done', !miss.length);
  /* 단계 띠: 01·02는 필수 항목을 모두 채우면 완료, 03·04는 선택이라 채운 만큼만 표시 */
  const s1 = !!$('pname').value.trim() && !!desc && !!S.place && !!S.etype;
  const s2 = !!(S.start && S.end) && r.ops > 0 && S.t1 > S.t0;
  const s3 = ot !== '없음';
  const n1 = [!!$('pname').value.trim(), !!desc, !!S.place, !!S.etype].filter(Boolean).length;
  const st = [[s1, s1 ? '완료' : `필수 ${n1}/4`], [s2, s2 ? '완료' : '필수'], [s3, s3 ? '입력함' : '선택']];
  document.querySelectorAll('#instep li').forEach((li, i) => { li.classList.toggle('done', st[i][0]); $('isT' + (i + 1)).textContent = st[i][1]; });
  $('instepFill').style.transform = `scaleX(${(s1 ? 1 : 0) / 2 + (s1 && s2 ? 1 : 0) / 2})`;   // 01·02(필수)가 채워지면 선이 끝까지
}
/* 단계 띠: 지금 보고 있는 섹션 · 누르면 그 섹션으로 */
(function () {
  const lis = [...document.querySelectorAll('#instep li')];
  const io = new IntersectionObserver(es => es.forEach(e => {
    if (e.isIntersecting) lis.forEach(li => li.classList.toggle('now', li.dataset.sec === e.target.id));
  }), { rootMargin: '-40% 0px -55% 0px' });
  lis.forEach(li => { const sec = $(li.dataset.sec); sec && io.observe(sec); });
  lis[0] && lis[0].classList.add('now');                             // 처음엔 01
  document.querySelectorAll('#instep a').forEach(a => a.addEventListener('click', e => {
    e.preventDefault(); const sec = document.querySelector(a.getAttribute('href'));
    const y = sec.getBoundingClientRect().top + scrollY - (64 + $('instep').offsetHeight + 24);   // 상단바 + 단계 띠 아래로
    scrollTo({ top: y, behavior: reduce ? 'auto' : 'smooth' });
  }));
})();
app.renderSum = renderSum;

/* ---------- 확인 창: P05 사전 검증 결과를 보여주고, 실행할 수 있을 때만 시작 ---------- */
const APPLY_L = { APPLIED: ['반영', 'ok'], STORED: ['저장만', 'st'], NOT_APPLICABLE: ['해당 없음', 'na'] };
const FIELD_L = { program_name: '프로그램명', event_type: '프로그램 유형', description: '설명', facility_id: '문화시설', start_date: '시작일', end_date: '종료일',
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
const FIELD_EL = { program_name: 'pname', description: 'pdesc', facility_id: 'psearch' };
function markFields(fields) {
  document.querySelectorAll('.fld-err').forEach(el => el.classList.remove('fld-err'));
  fields.filter(Boolean).forEach(f => { const el = $(FIELD_EL[f.split('.')[0]]); el && el.classList.add('fld-err'); });
}
['pname', 'pdesc', 'psearch'].forEach(id => $(id).addEventListener('input', () => $(id).classList.remove('fld-err')));

async function openConfirm() {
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
  const li = x => `<li><b>${esc(x.message)}</b>${x.field ? `<small>${FIELD_L[x.field.split('.')[0]] || esc(x.field)}</small>` : ''}<small class="code">${esc(x.code)}</small></li>`;
  markFields(err ? [err.field] : (v?.issues || []).map(x => x.field));
  let check = '';
  if (err) { const [t, dsc] = errText(err); check = `<div class="vchk bad" role="alert"><b>사전 검증을 하지 못했습니다 · ${t}</b><p>${dsc}<br><small>${esc(errCode(err))}</small></p></div>`; }
  else {
    if (!v.facility_supported) check += `<div class="vchk bad" role="alert"><b>이 시설은 아직 예측을 지원하지 않습니다</b></div>`;
    if (v.issues?.length) check += `<div class="vchk bad" role="alert"><b>이 조건으로는 검증할 수 없습니다</b><ul>${v.issues.map(li).join('')}</ul></div>`;
    if (v.warnings?.length) check += `<div class="vchk warn"><b>참고</b><ul>${v.warnings.map(li).join('')}</ul></div>`;
    if (v.inputs?.length) check += `<details class="vapply"><summary>입력값이 예측에 반영되는지 보기</summary><ul>${v.inputs.map(x => { const [t, c] = APPLY_L[x.status] || [x.status, 'na']; return `<li><span>${FIELD_L[x.field] || esc(x.field)}</span><em class="${c}">${t}</em><small>${esc(REASON_L[x.reason_code] || x.reason_code || '')}</small></li>`; }).join('')}</ul></details>`;
  }
  /* 설명 속성 후보 (P04 attributes). 없으면 '추천 속성 없음'으로 그냥 진행 */
  let attrs = '';
  if (plan) attrs = plan.attributes.length
    ? `<div class="vattr"><b>설명에서 찾은 속성</b><small>예측에 쓸 속성만 고르세요. 고르지 않아도 됩니다.</small><div class="chips">${plan.attributes.map(a => `<button type="button" class="pchip" data-attr="${esc(a.attr_id)}" aria-pressed="${plan.selected.has(a.attr_id)}">${CHK}${esc(a.value)}<small>${esc(a.type)}</small></button>`).join('')}</div></div>`
    : `<div class="vattr none"><b>설명에서 찾은 속성</b><small>추천 속성 없음 · 그대로 진행합니다.</small></div>`;
  const noteHtml = notes.length ? `<div class="vchk warn"><ul>${notes.map(n => `<li><b>${esc(n)}</b></li>`).join('')}</ul></div>` : '';
  document.querySelectorAll('.dlg-scrim, .dlg').forEach(x => x.remove());
  const sc = document.createElement('div'); sc.className = 'dlg-scrim';
  const d = document.createElement('div'); d.className = 'dlg'; d.setAttribute('role', 'dialog'); d.setAttribute('aria-modal', 'true'); d.setAttribute('aria-labelledby', 'dlgH');
  d.innerHTML = `<button type="button" class="x" id="dlgX" aria-label="닫기"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg></button>
  <div class="spark" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M14 3l1.6 4.4L20 9l-4.4 1.6L14 15l-1.6-4.4L8 9l4.4-1.6z"/><path d="M6 14l.9 2.1L9 17l-2.1.9L6 20l-.9-2.1L3 17l2.1-.9z"/></svg></div>
  <span class="eyebrow7">FINAL CHECK</span><h2 id="dlgH">${can ? '이 조건으로 검증할까요?' : '입력 조건을 확인해 주세요'}</h2><p>입력한 계획 그대로 검증합니다.<br>결과에서는 조건을 바꿀 수 없습니다.</p>
  ${v?.data_mode === 'MOCK' ? '<p class="mockline">연동 시험(Mock) 모드 · 결과는 가상 수치입니다</p>' : ''}
  <dl class="rows"><div><dt>프로젝트</dt><dd>${esc(body.program_name)}<small>${esc(S.place.name)}</small></dd></div><div><dt>프로그램 유형</dt><dd>${themeLabels().join(' · ')}</dd></div><div><dt>운영 기간</dt><dd>${r.text}<small>휴무 ${r.off}일 · 실제 운영 ${r.ops}일</small></dd></div><div><dt>운영 시간</dt><dd>${timeTxt()}</dd></div><div><dt>선택 항목</dt><dd>${optText()}</dd></div><div><dt>비교 기준</dt><dd>같은 조건에서 프로그램을 뺀 예측</dd></div></dl>
  ${attrs}${noteHtml}${check}
  <div class="acts"><button type="button" class="prev" id="dlgBack">수정하기</button><button type="button" class="hotbtn" id="dlgGo" ${can ? '' : 'disabled'}>이 조건으로 검증 시작<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14M13 6l6 6-6 6"/></svg></button></div>`;
  document.body.append(sc, d); (can ? $('dlgGo') : $('dlgBack')).focus();
  const close = () => { sc.remove(); d.remove(); lastF && lastF.focus(); lastF = null; };
  sc.onclick = close; $('dlgBack').onclick = close; $('dlgX').onclick = close;
  /* 속성을 고르거나 빼면 그 선택으로 다시 사전 검증 */
  d.querySelectorAll('[data-attr]').forEach(b => b.onclick = () => {
    const id = b.dataset.attr; plan.selected.has(id) ? plan.selected.delete(id) : plan.selected.add(id); openConfirm();
  });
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
  try {
    OPT.o = await getOptions();
    for (const [g, list] of Object.entries(OPT.o)) if (Array.isArray(list)) list.forEach(t => OPT.label[g + ':' + t.code] = t.label);
  } catch (e) {
    $('themes').innerHTML = `<div class="load-err" role="alert"><b>선택값을 불러오지 못했습니다 · ${errText(e)[0]}</b><span>${errText(e)[1]} <small>${esc(errCode(e))}</small></span><button type="button" class="outbtn" id="optRetry">다시 시도</button></div>`;
    $('optRetry').onclick = initInput; renderPlace(); app.renderCal(); renderSum(); return;
  }
  /* 시연용 예시 입력 = 계약서 Mock 공통 시나리오 (examples/06). 실서비스에서는 빈 칸으로 시작
     FAC_DEMO_001 · 전시 · 2026-11-16~29 · 토·일 · 14~20시 · 유료 성인 5,000원 · 실내 · 20·30대 */
  if (!S.place) {
    /* 시설이 여럿이어도 MOCK 고정 시설(FAC_DEMO_001)을 고름. 없으면 비워 두고 사용자가 검색 */
    try { const { facilities } = await getFacilities(''); S.place = facilities.find(f => f.facility_id === 'FAC_DEMO_001') || null; } catch { /* 검색으로 다시 고르면 됨 */ }
    if (S.place) loadDetail();
    $('pname').value = '주말 미디어아트 특별전';
    $('pdesc').value = '주말 오후 실내에서 진행하는 미디어아트 전시';
    S.etype = 'EXHIBITION';
    S.start = new Date(2026, 10, 16); S.end = new Date(2026, 10, 29); S.view = { y: 2026, m: 10 };
    S.offW = new Set([1, 2, 3, 4, 5]);           // 월~금 휴무 → 토·일 운영
    S.t0 = 840; S.t1 = 1200;                      // 14:00 ~ 20:00
    S.fee.adult = '5000'; $('feeAdult').value = '5000';
    S.io.clear(); S.io.add('INDOOR'); S.ages.clear(); S.ages.add('20S'); S.ages.add('30S');
  }
  $('pdescN').textContent = fmtN($('pdesc').value.length);
  $('calRangeHint').textContent = `오늘부터 ${fmtD(MAXD)}까지 고를 수 있습니다`;
  renderThemes(); renderOptional(); renderPlace(); app.renderCal(); renderTime(); renderSum();
  requestAnimationFrame(() => app.scrollCalTo && app.scrollCalTo(S.start));
}
