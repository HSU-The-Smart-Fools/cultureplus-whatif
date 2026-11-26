/* =========================================================
   explain.js — 소개 장의 설명 애니메이션 (선으로 그린 도식, SVG)

   장면마다 글이 말하는 내용을 그대로 움직임으로 보여줍니다.
   about   기획안 → 검증 → 결과 화면 (계획을 넣고 결정 전에 근거를 확인)
   check   입력 항목을 훑으며 '반영 / 저장만'을 표시 (시설·기간·휴관 반영 · 요금·목표·설명 저장만)
   model   (with · without · compare 공용) 공식 관람객 · 달력·날씨 · 신규 프로그램 → 예측 모델 → 7일 구간 막대
           with: 신규 프로그램 켜짐 · 분홍 막대 / without: 꺼짐 · 보라 막대 /
           compare: 두 막대를 나란히 + 결과에 함께 나오는 항목
   data    공식 일별 관람객 · 달력·날씨·전시 일정 → 날짜·시설로 연결 → 기간 관람객 학습

   ※ 막대 높이는 모양을 보여주는 예시입니다 (수치 없음)
   ========================================================= */

const LOGO = '<path d="M12 2.5l8.2 4.75v9.5L12 21.5l-8.2-4.75v-9.5z"/><path d="M12 8l3.5 2v4L12 16l-3.5-2v-4z"/>';
const IC = {
  doc: '<path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4M9 12h6M9 16h6"/>',
  db: '<ellipse cx="12" cy="6" rx="7" ry="2.6"/><path d="M5 6v12c0 1.4 3.1 2.6 7 2.6s7-1.2 7-2.6V6M5 12c0 1.4 3.1 2.6 7 2.6s7-1.2 7-2.6"/>',
  cal: '<rect x="4" y="5.5" width="16" height="14" rx="2"/><path d="M4 10h16M8.5 3.5v4M15.5 3.5v4"/>',
  link: '<path d="M10 14a4 4 0 0 0 5.7 0l2.8-2.8a4 4 0 0 0-5.7-5.7L11.5 6.8"/><path d="M14 10a4 4 0 0 0-5.7 0l-2.8 2.8a4 4 0 0 0 5.7 5.7l1.3-1.3"/>',
  check: '<path d="M5 12.5l4.5 4.5L19 7.5"/>',
  diff: '<path d="M5 19V9M10 19V5M15 19v-7M20 19v-11"/>',
  past: '<circle cx="12" cy="12" r="8"/><path d="M12 7.5V12l3 2"/>',
  shield: '<path d="M12 3l7 3v5.5c0 4.2-3 7.4-7 8.5-4-1.1-7-4.3-7-8.5V6z"/><path d="M9 12l2.2 2.2L15.5 10"/>'
};
const ic = (k, x, y, s = 22) => `<g class="ico" transform="translate(${x} ${y}) scale(${s / 24})"><g>${IC[k]}</g></g>`;
const chip = (x, y, w, txt, cls, d) => `<g class="ap ${cls}" style="--d:${d}s"><rect x="${x}" y="${y}" width="${w}" height="28" rx="14"/><text x="${x + w / 2}" y="${y + 18.5}" text-anchor="middle">${txt}</text></g>`;
const card = (x, y, w, h, inner, d, cls = '') => `<g class="ap ${cls}" style="--d:${d}s"><rect class="k" x="${x}" y="${y}" width="${w}" height="${h}" rx="14"/>${inner}</g>`;

/* ---------- 01 서비스 소개 ---------- */
function about() {
  const rows = [['프로젝트명', 214], ['운영 기간', 262], ['휴관일', 310]]
    .map(([t, y]) => `<text class="t-s" x="62" y="${y}">${t}</text><rect class="ln" x="62" y="${y + 10}" width="${y === 262 ? 120 : 150}" height="8" rx="4"/>`).join('');
  const bars = [[436, 54, 70], [496, 60, 84]].map(([x, b, a], i) =>
    `<rect class="br g gray" style="--d:${1.6 + i * .12}s" x="${x}" y="${262 - b}" width="20" height="${b}" rx="3"/>` +
    `<rect class="br g hot" style="--d:${1.7 + i * .12}s" x="${x + 24}" y="${262 - a}" width="20" height="${a}" rx="3"/>`).join('');
  return `<svg viewBox="0 0 640 500" class="exsvg" role="presentation">
    ${card(38, 150, 214, 236, `${ic('doc', 212, 168)}<text class="t-h" x="62" y="186">기획안</text>${rows}`, 0)}
    ${chip(62, 344, 70, '확정', 'chip-hot', 2.1)}
    <path class="fl" style="--d:.55s" d="M252 268 H290"/>
    <g class="ap" style="--d:.75s"><rect class="node" x="290" y="230" width="76" height="76" rx="20"/>
      <g class="logo" transform="translate(310 250) scale(1.5)">${LOGO}</g><text class="t-s" x="328" y="332" text-anchor="middle">시뮬레이션</text></g>
    <path class="fl" style="--d:1.05s" d="M366 268 H396"/>
    <g class="ap" style="--d:1.2s"><rect class="k" x="396" y="150" width="210" height="138" rx="12"/><rect class="scr" x="406" y="160" width="190" height="112" rx="6"/>
      <rect class="ln" x="420" y="174" width="74" height="7" rx="3.5"/><line class="axis" x1="420" x2="582" y1="262" y2="262"/>${bars}
      <path class="k" d="M382 288 H620 L606 302 H396 Z"/></g>
    ${chip(430, 330, 156, '결정 전에 미리 확인', 'chip-mint', 2.3)}
    <g class="ap" style="--d:2.3s">${ic('check', 440, 334, 20)}</g>
  </svg>`;
}

/* ---------- 02 입력 확인 ---------- */
function check() {
  const items = [['시설', 1], ['운영 기간', 1], ['휴관 요일 · 날짜', 1], ['신규 전시', 1], ['요금', 0], ['목표층 · 인원', 0]];
  const rows = items.map(([t, ok], i) => {
    const y = 132 + i * 50;
    return `<text class="t-s" x="150" y="${y + 21}">${t}</text><rect class="ln" x="268" y="${y + 13}" width="${ok ? 120 : 96}" height="8" rx="4"/>` +
      chip(404, y + 3, 82, ok ? '반영' : '참고', ok ? 'chip-mint' : 'chip-gray', .75 + i * .3) +
      (i < items.length - 1 ? `<line class="sep" x1="150" x2="488" y1="${y + 40}" y2="${y + 40}"/>` : '');
  }).join('');
  return `<svg viewBox="0 0 640 500" class="exsvg" role="presentation">
    ${card(122, 58, 396, 410, `<text class="t-h" x="150" y="100">입력 확인</text><text class="t-xs" x="488" y="100" text-anchor="end">계산 사용 · 참고</text>${rows}`, 0)}
    <g class="scanl"><rect x="132" y="120" width="376" height="34" class="scan-glow"/><rect x="132" y="152" width="376" height="2" class="scan-line"/></g>
    ${chip(150, 424, 200, '시뮬레이션할 수 있는 조건', 'chip-mint', 2.7)}
  </svg>`;
}

/* ---------- 03·04·05 예측 모델 (상태로 바뀜) ---------- */
function model() {
  const H = [.62, .8, .7, .9, .74];
  const bars = H.map((h, i) => {
    const gx = 418 + i * 38, a = h * 190, b = a * .84;
    return `<rect class="bb" style="--d:${.9 + i * .07}s" x="${gx}" y="${360 - b}" width="14" height="${b}" rx="3"/>` +
      `<rect class="ba" style="--d:${.95 + i * .07}s" x="${gx + 15}" y="${360 - a}" width="14" height="${a}" rx="3"/>` +
      `<text class="t-xs" x="${gx + 14.5}" y="380" text-anchor="middle">${i + 1}주</text>`;
  }).join('');
  const inp = (y, icon, t, s, d, cls = '') => card(26, y, 200, 72, `${icon}<text class="t-b" x="${cls ? 104 : 72}" y="${y + 31}">${t}</text><text class="t-xs" x="${cls ? 104 : 72}" y="${y + 52}">${s}</text>`, d, cls);
  const tog = y => `<g class="tog"><rect class="tr" x="44" y="${y + 24}" width="44" height="24" rx="12"/><circle class="kn" cx="76" cy="${y + 36}" r="8.5"/></g>`;
  const side = (y, icon, t, s, d) => `<g class="cmpc" style="--d:${d}s"><rect class="k" x="26" y="${y}" width="200" height="72" rx="14"/>${ic(icon, 44, y + 24)}<text class="t-b" x="76" y="${y + 31}">${t}</text><text class="t-xs" x="76" y="${y + 52}">${s}</text></g>`;
  return `<svg viewBox="0 0 640 500" class="exsvg" role="presentation">
    <g class="inputs">
      ${inp(104, ic('db', 44, 128), '관람객 자료', '시설별 과거 기록', 0)}
      ${inp(206, ic('cal', 44, 230), '달력 · 환경', '공휴일 · 방학 · 날씨', .12)}
      ${inp(308, tog(308), '신규 기획안', '', .24, 'pcard')}
      <text class="t-xs pon" x="104" y="360">운영 조건 반영</text><text class="t-xs poff" x="104" y="360">조건에서 제외</text>
    </g>
    <g class="cmp-side">
      ${side(104, 'diff', '예상 관람객 · 범위', '실제와 다를 수 있는 폭까지', .05)}
      ${side(206, 'past', '다른 시기 · 기간', '시작일·기간을 바꿔 비교', .15)}
      ${side(308, 'shield', '참고 표시', '확인 중인 값은 따로 표시', .25)}
    </g>
    <g class="wires">
      <path class="fl" style="--d:.45s" d="M226 140 C262 140 252 262 288 262"/>
      <path class="fl" style="--d:.5s" d="M226 242 C256 242 256 262 288 262"/>
      <path class="fl hot pw" style="--d:.55s" d="M226 344 C262 344 252 262 288 262"/>
      <path class="fl" style="--d:.8s" d="M362 262 H392"/>
    </g>
    <g class="mnode"><g class="ap" style="--d:.65s"><rect class="node" x="288" y="225" width="74" height="74" rx="20"/>
      <g class="logo" transform="translate(307 244) scale(1.5)">${LOGO}</g><text class="t-s" x="325" y="322" text-anchor="middle">시뮬레이션</text></g></g>
    <g class="chartw">
    ${card(392, 104, 226, 316, `<text class="t-b" x="414" y="138">기간별 예상 관람객</text><line class="axis" x1="412" x2="600" y1="360" y2="360"/>${bars}
      <g class="lg"><g class="lg-a"><rect x="414" y="394" width="10" height="10" rx="2" class="sw-a"/><text class="t-xs" x="430" y="403">예상 관람객</text></g>
      <g class="lg-b"><rect x="480" y="394" width="10" height="10" rx="2" class="sw-b"/><text class="t-xs" x="496" y="403">전시 없을 때</text></g></g>`, .8)}
    <g class="gapchip">${'<rect x="430" y="440" width="158" height="28" rx="14"/><text x="509" y="458.5" text-anchor="middle">차이 = 이 전시의 효과</text>'}</g></g>
  </svg>`;
}

/* ---------- 06 데이터 ---------- */
function data() {
  let seed = 11; const r = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  const N = 26, bx = 398, bw = 7.4;
  let mb = '';
  for (let i = 0; i < N; i++) {
    const v = .45 + .3 * Math.sin(i / N * Math.PI * 2 - 1) + (r() - .5) * .18, h = Math.max(14, v * 120);
    mb += `<rect class="br g ${i >= 16 && i <= 18 ? 'hot' : 'gray'}" style="--d:${1.5 + i * .03}s" x="${bx + i * bw}" y="${330 - h}" width="${bw - 2}" height="${h}" rx="1.5"/>`;
  }
  const row = (x, y, t) => `<text class="t-xs" x="${x}" y="${y}">${t}</text>`;
  return `<svg viewBox="0 0 640 500" class="exsvg" role="presentation">
    ${card(22, 76, 236, 170, `${ic('db', 40, 96)}<text class="t-b" x="72" y="113">관람객 자료</text>
      ${row(42, 148, '· 시설별 과거 관람객')}${row(42, 172, '· 하루 단위 기록')}`, 0)}
    ${chip(42, 206, 104, '공식 자료', 'chip-gray', .9)}
    ${card(22, 282, 236, 140, `${ic('cal', 40, 302)}<text class="t-b" x="72" y="319">달력 · 환경</text>
      ${row(42, 354, '· 공휴일 · 방학')}${row(42, 378, '· 날씨 등')}`, .15)}
    <path class="fl" style="--d:.55s" d="M258 160 C290 160 282 252 312 252"/>
    <path class="fl" style="--d:.6s" d="M258 352 C290 352 282 252 312 252"/>
    <g class="ap" style="--d:.8s"><circle class="node" cx="338" cy="252" r="27"/><g class="logo" transform="translate(326 240) scale(1)">${IC.link}</g>
      <text class="t-xs" x="338" y="300" text-anchor="middle">날짜 · 시설</text><text class="t-xs" x="338" y="316" text-anchor="middle">으로 연결</text></g>
    <path class="fl" style="--d:1.05s" d="M365 252 H384"/>
    ${card(384, 112, 230, 270, `<text class="t-b" x="404" y="144">날짜별 관람 패턴 분석</text><text class="t-xs" x="404" y="164">기간마다 달라지는 조건 반영</text>
      <rect class="band ap" style="--d:2.2s" x="${bx + 16 * bw - 2}" y="182" width="${bw * 3 + 2}" height="150" rx="3"/>
      <line class="axis" x1="398" x2="596" y1="330" y2="330"/>${mb}
      <text class="t-xs hotx ap" style="--d:2.3s" x="${bx + 17.5 * bw}" y="352" text-anchor="middle">전시 기간</text>`, 1.15)}
    ${chip(384, 410, 104, '공공 데이터', 'chip-gray', 2.5)}${chip(496, 410, 118, '개인 데이터 없음', 'chip-gray', 2.6)}
  </svg>`;
}

export const SCENES = { about, check, model, data };
