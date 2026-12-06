/* 채택안(2026-11-27): 홀(공간)이 있는 시설과 홀 목록.
   백엔드 OfficialFacilityMapping.VENUES · AI assets/evidence/adopted_meta.json 과 같은 이름이어야 합니다.
   홀이 있는 시설은 모두 홀을 골라야 검증할 수 있습니다(국립중앙박물관 포함, 2026-11-28). */
export const VENUES = {
  FAC_SAC: { required: true, list: ['콘서트홀', 'IBK기업은행챔버홀', '리사이틀홀', '인춘아트홀', '오페라극장', '자유소극장', 'CJ토월극장', '한가람미술관', '서예박물관'] },
  FAC_SEJONG: { required: true, list: ['세종대극장', '세종M씨어터', '세종S씨어터', '세종체임버홀'] },
  FAC_NMK: { required: true, list: ['전시실(특별전·기획전)', '극장 용'] }
};
export const venuesOf = id => VENUES[id] || null;

/* 채택안: 기획안 유형(세부) — 학습 데이터 테마 13개와 같은 이름. 백엔드 OfficialFacilityMapping.GENRES · AI adopted/features.py GENRES 와 맞춤.
   code = 계약 event_type(PERFORMANCE·EXHIBITION·EDUCATION) */
export const GENRE_GROUPS = [
  { label: '공연', code: 'PERFORMANCE', list: ['클래식', '독주·독창회', '국악', '대중음악·콘서트', '연극', '뮤지컬·오페라', '무용·발레', '기타 공연'] },
  { label: '전시', code: 'EXHIBITION', list: ['단체전·기획전', '개인전(회화)', '개인전(공예·디자인)', '개인전(서예·서각)', '개인전(미디어아트)', '개인전(기타)', '아트페어·미술제'] },
  { label: '교육·체험', code: 'EDUCATION', list: ['교육·체험'] }
];
export const genreCode = g => GENRE_GROUPS.find(x => x.list.includes(g))?.code || null;
