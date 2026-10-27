/* =========================================================
   crowd.js — 결과 요약: 방문량을 사람 한 명의 크기로 (SVG)

   - 왼쪽 사람: 프로그램 미포함 예측 (보라, 기준 크기)
   - 오른쪽 사람: 프로그램 포함 예측 (분홍) — 처음엔 왼쪽과 같은 크기로 섰다가
     포함/미포함 비율(A/B)만큼 키가 커지며(줄어들며) 자람
   - 키(높이)가 비율에 정확히 비례합니다. 같은 바닥선, 같은 기준선(점선)으로 차이를 보여줌
   - 수치는 서버 값 그대로, 크기는 그 비율만 씀 (지어낸 값 없음)

   ★ 사람은 시설 전체 방문량을 나타내며, 프로그램 참여 인원이 아닙니다 (캡션에 명시)
   ========================================================= */

/* 사람 한 명: 폭 60 · 키 120 (머리 + 몸) */
const BODY = '<circle cx="30" cy="17" r="15"/><path d="M4 120V70a26 26 0 0 1 52 0v50z"/>';

export function crowdSVG(B, A) {
  const ratio = Math.max(.35, Math.min(2.4, A / B));                  // 화면 밖으로 넘치지 않게만 제한
  const H0 = 150, s0 = H0 / 120, s1 = s0 * ratio;                      // 기준 사람 키 150
  const H1 = 120 * s1, top = Math.max(H0, H1) + 24, W = 420;
  const floor = top + 6, xB = 110, xA = 300;
  return {
    ratio,
    svg: `<svg class="crowd crowd2" viewBox="0 0 ${W} ${floor + 40}" role="presentation" style="--s0:${s0};--s1:${s1}">
      <line class="cr-base" x1="20" x2="${W - 20}" y1="${floor - H0}" y2="${floor - H0}"/>
      <g transform="translate(${xB} ${floor})"><g class="man mb"><g transform="translate(-30 -120)">${BODY}</g></g></g>
      <g transform="translate(${xA} ${floor})"><g class="man ma"><g transform="translate(-30 -120)">${BODY}</g></g></g>
      <line class="cr-floor" x1="10" x2="${W - 10}" y1="${floor}" y2="${floor}"/>
      <text class="cr-t" x="${xB}" y="${floor + 26}" text-anchor="middle">프로그램 미포함 예측</text>
      <text class="cr-t a" x="${xA}" y="${floor + 26}" text-anchor="middle">프로그램 포함 예측</text>
    </svg>`
  };
}
