/* =========================================================
   flow.js — 검증 중 화면의 오른쪽 도식 (선으로 그린 파이프라인, SVG)

   사용자가 방금 입력한 기획안이 그대로 흘러갑니다.
   [기획안 카드: 프로젝트·시설·기간·요일·시간] → [예측 모델] → [운영 주차 칸]
   - 접수(DISPATCH)  : 기획안 카드가 강조되고 첫 연결선이 흐름
   - 예측(PREDICT)   : 모델이 맥박처럼 깜빡이고, 주차마다 '포함·미포함' 칸이 차례로 참
   - 저장(SAVE)      : 칸이 다 차고 저장 중 표시
   - 완료            : '결과 준비 완료' 도장 · 연결선 멈춤
   - 실패            : 진행이 멈춘 곳에서 회색으로

   ★ 칸은 진행 표시일 뿐 수치가 아닙니다 (높이·길이를 지어내지 않음)
   ★ 주차 = 월~일 기준, 운영일(여는 요일)이 하루라도 있는 주만 (결과 화면의 주차와 같은 규칙)
   ========================================================= */
import { parseD } from '../core.js';

const LOGO = '<path d="M12 2.5l8.2 4.75v9.5L12 21.5l-8.2-4.75v-9.5z"/><path d="M12 8l3.5 2v4L12 16l-3.5-2v-4z"/>';
const DOC = '<path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4M9 12h6M9 16h6"/>';
const DAY_IDX = { MON: 1, TUE: 2, WED: 3, THU: 4, FRI: 5, SAT: 6, SUN: 0 };
const WD = ['일', '월', '화', '수', '목', '금', '토'];
const esc = v => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const cut = (s, n) => { s = String(s || ''); return s.length > n ? s.slice(0, n - 1) + '…' : s; };
const md = d => `${d.getMonth() + 1}.${d.getDate()}`;

/* 운영 주차: 월요일 시작 주 중 운영일이 있는 주 */
function weeksOf(b) {
  const open = new Set((b.operating_schedule?.days_of_week || []).map(d => DAY_IDX[d]));
  const s = parseD(b.start_date), e = parseD(b.end_date), out = [], closed = new Set(b.operating_schedule?.closed_dates || []);
  const dk = d => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  const mon = new Date(s); mon.setDate(mon.getDate() - ((mon.getDay() + 6) % 7));
  for (let w = new Date(mon); w <= e; w.setDate(w.getDate() + 7)) {
    const days = [];
    for (let i = 0; i < 7; i++) {
      const d = new Date(w); d.setDate(d.getDate() + i);
      days.push(d >= s && d <= e ? (open.has(d.getDay()) && !closed.has(dk(d)) ? 2 : 1) : 0);   // 2=운영 1=기간 안 휴무 0=기간 밖
    }
    if (days.includes(2)) { const end = new Date(w); end.setDate(end.getDate() + 6); out.push({ from: new Date(w), to: end, days }); }
  }
  return out;
}

export function mountFlow(root) {
  let rows = 0, fills = [];
  const svgEl = () => root.querySelector('svg');

  function build(b, facility) {
    const W = weeksOf(b), MAX = 7, shown = W.length > MAX + 1 ? W.slice(0, MAX) : W, more = W.length - shown.length;
    rows = shown.length;
    const days = (b.operating_schedule?.days_of_week || []).map(d => WD[DAY_IDX[d]]);
    const dayTxt = days.length === 7 ? '매일' : days.join('·');
    const os = b.operating_schedule || {};
    const field = (y, k, v) => `<text class="t-xs" x="46" y="${y}">${k}</text><text class="t-b" x="46" y="${y + 19}">${esc(v)}</text>`;
    const rowH = Math.min(46, Math.max(30, 270 / Math.max(1, rows + (more ? 1 : 0)))), oy = 150;
    const cardH = oy - 82 + (rows + (more ? 1 : 0)) * rowH + 66;
    let wk = '';
    shown.forEach((w, i) => {
      const y = oy + i * rowH;
      wk += `<g class="wk" style="--i:${i}"><text class="t-xs wl" x="410" y="${y + 13}">${md(w.from)}~${md(w.to)}</text>`;
      w.days.forEach((v, k) => { wk += `<rect class="dd d${v}" x="${410 + k * 10.5}" y="${y + 20}" width="8" height="8" rx="2"/>`; });
      wk += `<rect class="trk" x="496" y="${y + 6}" width="108" height="7" rx="3.5"/><rect class="fa" x="496" y="${y + 6}" width="108" height="7" rx="3.5"/>`;
      wk += `<rect class="trk" x="496" y="${y + 19}" width="108" height="7" rx="3.5"/><rect class="fb" x="496" y="${y + 19}" width="108" height="7" rx="3.5"/></g>`;
    });
    if (more) wk += `<text class="t-xs" x="410" y="${oy + rows * rowH + 14}">… 외 ${more}주 (함께 계산)</text>`;
    const legY = 82 + cardH - 30;
    /* 세 요소를 한 가로선(cy) 위에 정렬: 두 카드의 세로 가운데 = 모델 가운데 */
    const IH = 262, top = 24, maxH = Math.max(IH, cardH), cy = top + maxH / 2;
    const dIn = cy - IH / 2 - 104, dOut = cy - cardH / 2 - 82, dMid = cy - 235, VH = top + maxH + 64;
    root.innerHTML = `<svg viewBox="0 0 640 ${VH}" class="exsvg" role="presentation">
      <g transform="translate(0 ${dIn})"><g class="ap incard" style="--d:0s"><rect class="k" x="22" y="104" width="220" height="262" rx="14"/>
        <g class="ico" transform="translate(206 122) scale(.85)"><g>${DOC}</g></g>
        <text class="t-xs" x="46" y="132">기획안</text><text class="t-h" x="46" y="156">${esc(cut(b.program_name, 11))}</text>
        ${field(186, '시설', cut(facility || b.facility_id, 12))}${field(230, '기간', `${md(parseD(b.start_date))} ~ ${md(parseD(b.end_date))}`)}
        ${field(274, '운영', `${dayTxt} · ${os.start_time}–${os.end_time}`)}
        <g class="st-in"><rect x="46" y="324" width="92" height="26" rx="13"/><text x="92" y="341.5" text-anchor="middle" class="sti-a">전달 중</text><text x="92" y="341.5" text-anchor="middle" class="sti-b">전달 완료</text></g>
      </g></g>
      <g transform="translate(0 ${dMid})"><g class="w1"><path class="fl" style="--d:.3s" d="M242 235 H290"/></g>
      <g class="mnode"><g class="ap" style="--d:.4s">
        <circle class="pulse" cx="327" cy="235" r="37"/>
        <rect class="node" x="290" y="198" width="74" height="74" rx="20"/>
        <g class="logo" transform="translate(309 217) scale(1.5)">${LOGO}</g>
        <text class="t-s" x="327" y="296" text-anchor="middle">예측 모델</text>
        <text class="t-xs ns ns-0" x="327" y="315" text-anchor="middle">대기</text><text class="t-xs ns ns-1" x="327" y="315" text-anchor="middle">포함·미포함 계산 중</text><text class="t-xs ns ns-2" x="327" y="315" text-anchor="middle">계산 완료</text>
      </g></g>
      <g class="w2"><path class="fl" style="--d:.5s" d="M364 235 H392"/></g></g>
      <g transform="translate(0 ${dOut})"><g class="ap" style="--d:.6s"><rect class="k" x="392" y="82" width="230" height="${cardH}" rx="14"/>
        <text class="t-b" x="410" y="112">운영 주차 ${W.length}주</text><text class="t-xs" x="410" y="131">Culture+ 주차 · 운영일이 있는 주</text>
        ${wk}
        <g class="leg"><rect x="410" y="${legY}" width="10" height="6" rx="3" class="sw-a"/><text class="t-xs" x="425" y="${legY + 7}">포함</text>
          <rect x="466" y="${legY}" width="10" height="6" rx="3" class="sw-b"/><text class="t-xs" x="481" y="${legY + 7}">미포함</text>
          <rect x="532" y="${legY - 1}" width="8" height="8" rx="2" class="dd d2"/><text class="t-xs" x="545" y="${legY + 7}">운영일</text></g>
      </g>
      <g class="stamp"><rect x="430" y="${82 + cardH + 14}" width="154" height="30" rx="15"/><text x="507" y="${82 + cardH + 33.5}" text-anchor="middle">결과 준비 완료</text></g></g>
    </svg>`;
    fills = [...root.querySelectorAll('.wk')];
    root.dataset.st = 'dispatch'; setFill(0);
    root.classList.remove('play'); void root.getBoundingClientRect(); root.classList.add('play');
  }
  /* 칸 채우기: 예측 진행(20~90%)을 주차 순서대로 나눠 채움 · 수치 아님 */
  function setFill(k) {
    fills.forEach((g, i) => {
      const f = Math.max(0, Math.min(1, k * rows - i));
      g.style.setProperty('--f', f.toFixed(3));
    });
  }
  let st = 'dispatch';
  function setState(s) { st = s; root.dataset.st = s; }
  return {
    build,
    startScan() { /* 화면에 들어올 때: build가 새로 그림 */ },
    stopScan() {},
    setProgress(p) {
      if (st === 'done' || st === 'fail') return;
      setFill(Math.max(0, Math.min(1, (p - 20) / 70)));
    },
    /* 서버 단계 상태 → 도식 상태 */
    setSteps(steps) {
      if (st === 'done' || st === 'fail') return;
      const s = Object.fromEntries((steps || []).map(x => [x.code, x.status]));
      if (s.SAVE_RESULT === 'RUNNING' || s.SAVE_RESULT === 'COMPLETED') setState('save');
      else if (s.PREDICT === 'RUNNING' || s.PREDICT === 'COMPLETED') setState('predict');
      else setState('dispatch');
    },
    finish() { setFill(1); setState('done'); },
    fail() { setState('fail'); }
  };
}
