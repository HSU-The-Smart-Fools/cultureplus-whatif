# Input capability discovery — input-policy.1

P01–P08의 URL과 응답 계약은 유지한다. 별도 읽기 전용 `GET /api/v1/planner/input-policy`가 현재 애플리케이션의 ScenarioValidator 정책을 반환한다. data_mode, 결과 버전, VITE_USE_MOCK=false만으로 일별 Python 시연 여부를 추측하면 안 된다.

기본 Fixture·BAI-1.1 일반 REAL 응답:

```json
{"contract_version":"input-policy.1","mode":"STANDARD","description_required":true,"description_max_length":5000,"operating_time_required":true}
```

일반 REAL에서 python-sync 클라이언트를 사용하는 경우에는 모델 제한을 조기에 적용한다. 시간·설명 필수 규칙과 Manifest 승인은 유지한다.

```json
{"contract_version":"input-policy.1","mode":"STANDARD_PYTHON_SYNC","description_required":true,"description_max_length":1000,"operating_time_required":true}
```

별도 localDemo 실행 진입점 응답:

```json
{"contract_version":"input-policy.1","mode":"DAILY_PYTHON_DEMO","description_required":false,"description_max_length":1000,"operating_time_required":false}
```

이 응답은 형식 검증 capability이며 시설·날짜·모델 지원이나 REAL 승인을 의미하지 않는다. P05 지원 검증과 PythonSimulateMapper의 추가 모델별 제한 검사는 그대로 수행한다. 입력 정책을 REAL Manifest 승인 증거로 사용하면 안 된다.

|조건|STANDARD|STANDARD_PYTHON_SYNC|DAILY_PYTHON_DEMO|
|---|---|---|---|
|description 생략/null/빈 값|400|400|빈 문자열 정규화|
|설명 최대 길이|5,000|1,000|1,000|
|시간 둘 다 생략/null|400|400|허용, 저장 null 쌍|
|시간 한쪽만 제공|400|400|400|
|유효한 시간 쌍 제공|기존 HH:mm·순서 검증|기존 HH:mm·순서 검증|기존 명시 제공 동작 유지. 새 UI에서는 보내지 않음|
|1,001자 설명|기본 입력 검증 허용|P04/P05/P06 400|P04/P05/P06 400|

Backend 길이 검사는 strip/CRLF 정규화 후 Java UTF-16 길이이며 Frontend도 JS 문자열 길이를 사용한다. Python API의 MAX_TEXT=1000은 그대로 유지한다. Java/JS는 보충 평면 문자를 Python보다 보수적으로 셀 수 있다. 자르거나 내용을 변경해 통과시키지 않는다.

P04 DTO(AiDtos.StructureRequest)와 P05/P06 DTO(ScenarioInput)는 자체적인 길이 annotation을 두지 않는다. P04는 StructureService.normalize가 동기 Python 클라이언트의 1,000자 제한을 검사한다. P05/P06는 BasicScenarioValidator가 선택 정책에 맞춰 검사하며, B1Beans는 python-sync를 STANDARD_PYTHON_SYNC로 조립한다. PythonSimulateMapper의 기존 1,000자 방어 검증도 유지한다.

Frontend 배포는 Backend discovery endpoint 배포와 함께 진행한다. 404·통신 장애·모르는 정책 버전·상충하는 필드는 기본 모드로 추측하지 말고 입력/실행을 차단하고 재시도를 안내한다. 기존 클라이언트는 새 endpoint를 호출하지 않으므로 기존 API에 영향이 없다.

REAL Manifest, Worker, lease/version, 멱등성, 타임아웃, 결과 계약, 공식 interval null 정책은 변경하지 않는다.
