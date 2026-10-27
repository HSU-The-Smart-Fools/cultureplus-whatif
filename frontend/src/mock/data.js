/* 가짜 시설 목록과 옵션 — 실제로는 백엔드1(시설·옵션 API)이 내려줍니다 */

export const FACILITIES = [
  { facility_id: 'FAC_001', name: '서울시립미술관', address: '서울특별시 중구 덕수궁길 61', facility_type: 'ART_MUSEUM', type_label: '미술관' },
  { facility_id: 'FAC_002', name: '국립현대미술관 서울', address: '서울특별시 종로구 삼청로 30', facility_type: 'ART_MUSEUM', type_label: '미술관' },
  { facility_id: 'FAC_003', name: 'DDP 동대문디자인플라자', address: '서울특별시 중구 을지로 281', facility_type: 'EXHIBITION_HALL', type_label: '전시관' },
  { facility_id: 'FAC_004', name: '국립중앙박물관', address: '서울특별시 용산구 서빙고로 137', facility_type: 'MUSEUM', type_label: '박물관' },
  { facility_id: 'FAC_005', name: '서울공예박물관', address: '서울특별시 종로구 율곡로3길 4', facility_type: 'MUSEUM', type_label: '박물관' },
  { facility_id: 'FAC_006', name: '국립과천과학관', address: '경기도 과천시 상하벌로 110', facility_type: 'SCIENCE_MUSEUM', type_label: '과학관' },
  { facility_id: 'FAC_007', name: '서울역사박물관', address: '서울특별시 종로구 새문안로 55', facility_type: 'MUSEUM', type_label: '박물관' },
  { facility_id: 'FAC_008', name: '아라아트센터', address: '서울특별시 종로구 인사동길 11', facility_type: 'EXHIBITION_HALL', type_label: '전시관' }
];

export const OPTIONS = {
  program_type_groups: [
    { code: 'VIEW', label: '보고 즐기기', description: '관람 중심 프로그램', types: [
      { code: 'EXHIBITION', label: '전시' }, { code: 'MEDIA_ART', label: '미디어아트' }, { code: 'PHOTO', label: '사진전' },
      { code: 'SPECIAL_EXHIBITION', label: '기획전' }, { code: 'PERMANENT', label: '상설전' }, { code: 'SCREENING', label: '영상 상영' }] },
    { code: 'PARTICIPATE', label: '직접 참여하기', description: '참여·학습 중심 프로그램', types: [
      { code: 'EXPERIENCE', label: '체험' }, { code: 'WORKSHOP', label: '워크숍' }, { code: 'LECTURE', label: '교육·강연' },
      { code: 'SCIENCE', label: '과학 체험' }, { code: 'CRAFT', label: '공예·만들기' }, { code: 'CLASS', label: '클래스' }] },
    { code: 'EVENT', label: '행사', description: '기간 한정 이벤트', types: [
      { code: 'FESTIVAL', label: '페스티벌' }, { code: 'POPUP', label: '팝업' }, { code: 'NIGHT', label: '야간 프로그램' },
      { code: 'MARKET', label: '마켓' }, { code: 'TRADITIONAL', label: '전통문화 행사' }, { code: 'SEASONAL', label: '시즌 이벤트' }] }
  ],
  operating_hours: { min: 0, max: 24, step: 1 },
  period: { max_months_ahead: 24 }
};
