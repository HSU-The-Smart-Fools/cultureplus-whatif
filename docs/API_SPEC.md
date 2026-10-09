# API 계약 안내

현재 Spring Backend ↔ AI 연동 기준은 [AI 내부 API v1](../contracts/AI_API.md)입니다.

- 요청: [ai_predict.request.example.json](../contracts/ai_predict.request.example.json)
- 응답: [ai_predict.response.example.json](../contracts/ai_predict.response.example.json)
- 실행·Spring 연결·오류 테스트: [MOCK_API.md](MOCK_API.md)

Mock과 향후 실제 AI는 동일한 내부 경로와 요청/응답 구조를 유지합니다.
Frontend ↔ Spring Public API와 저장 방식은 Backend 팀의 기존 구현을 따릅니다.
이 작업은 Backend API를 구현하거나 새 공개 응답 형식을 강제하지 않습니다.

기존 `contracts/simulation_*.example.json`은 초기 공개 API 개념 초안으로 보존했습니다.
해당 초안을 현재 AI 내부 계약과 혼용하지 마세요.
