"""v5 '새 기획안 반응' 실측 층 (컨셉 테스트).
schema    설문 응답 CSV 스키마·검증 (surveys/concept_test_v1.md 와 같은 보기)
raking    LG U+ 같은 시설·기간의 성×연령, 거주지 분포로 사후 층화 가중(raking)
aggregate 세그먼트별 가중 집계(관심도·의향·걸림돌·끌리는 점·동반) — 반응의 '기준값'
donors    가상인터뷰 페르소나 ↔ 컨셉 테스트 응답자 연결(완화 단계 기록)
variants  변형안(what-if): 실측 기준값 + LLM 제한 폭 보정, 조정 전후 함께
prereg    개막 전 예측 고정 저장(해시)·개막 후 비교
원칙: 숫자는 실측·설문·LG·데이터 모델에서만. LLM 은 서술·제한된 보정만. 실측 응답이 없으면 반응 수치를 표시하지 않는다.
SYNTHETIC(가상 샘플)은 파이프라인 시험용이며 서비스 경로에서는 기본적으로 읽지 않는다(WHATIF_CONCEPT_ALLOW_SYNTHETIC=1 일 때만)."""
