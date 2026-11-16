# REAL AI Manifest 및 Backend1 실행 구성 — Phase 2

BAI-1.1.0의 로컬 배포 Manifest 형식은 `cultureplus-real-ai-1`이다. Python 프로토타입의 legacy `/jobs`를 직접 연결하는 설정이 아니다. 새 영속 Job 어댑터가 준비된 후 사용한다. 기존 MOCK/Fixture가 기본값이다.

## 안전한 선택 정책

| data-mode | client | contract | 결과 |
|---|---|---|---|
| MOCK | fixture | legacy-1.3(기본) | 기존 Fixture/Catalog/검증기 |
| MOCK | http | legacy-1.3 | 기존 HTTP 계약 시험 구성 유지 |
| REAL | http | BAI-1.1.0 | 유효한 로컬 Manifest가 있을 때만 REAL Catalog·BAI 클라이언트·결과 검증기 선택 |
| REAL | fixture 또는 legacy 계약 | 임의 | 기동 실패 |
| MOCK | 임의 | REAL 계약 또는 Manifest 지정 | 혼합 설정으로 기동 실패 |

기동 시 서버 health 호출은 하지 않는다. Manifest 실패·서버 장애를 Fixture로 바꿔 숨기지 않는다. Phase2 REAL은 `whatif.worker.i03-resend-allowed=true`도 기동 실패다. 이 제한은 실제 영속·멱등 시험을 마친 뒤 별도 작업으로 해제해야 한다.

## 향후 사용할 설정

아래는 AI 어댑터와 비공개 자료가 준비된 뒤 설정할 값이다. 이번 구현에서 실제 AI에 연결한 것이 아니다.

```ini
WHATIF_DATA_MODE=REAL
WHATIF_AI_CLIENT=http
WHATIF_AI_CONTRACT=BAI-1.1.0
WHATIF_AI_MANIFEST=C:/CulturePlusPrivate/deployment/manifest.json
AI_BASE_URL=http://127.0.0.1:8000
AI_INTERNAL_API_KEY=(로컬 비밀 저장소에서 주입)
```

`WHATIF_DEMO_FORECAST_ORIGIN`은 REAL에서 비운다. DB 설정과 Worker/Public1.4 활성화는 Phase2에서 변경하지 않았다. 따라서 이 설정만으로 P08까지 REAL 완료되는 상태는 아니다. Public1.4의 기존 차단은 유지된다.

타임아웃은 기존 `whatif.ai.connect-timeout=2s`, `read-timeout=5s`, `structure-read-timeout=30s`를 사용한다. 실행 인수/IntelliJ 환경에서 변경할 수 있다. REAL의 connect+read 예산은 Worker lease(기본30s)보다 짧아야 한다. URL에 userinfo/query/fragment는 허용하지 않고 loopback 이외 HTTP에는 HTTPS를 요구한다. URL은 검증만 하며 기동 시 DNS/HTTP 요청은 하지 않는다. 자동 HTTP retry는 없다.

## 신뢰 경계

Manifest는 AI 응답에서 받지 않고, Backend 운영자가 검토한 비공개 로컬 파일 경로를 명시한다. `approved=true`는 로컬 승인 선언이지 전자서명이나 모델 정확도 증명이 아니다. 파일 존재·해시·ID·형식·범위는 코드로 확인한다. 실제 파일의 학습 내용, 시설별 모델 유효성, 표본 품질, 정확도와 as-of 누출 배제는 별도 검증 책임이다.

파일 최대1MiB, UTF-8 JSON이다. 알 수 없는 필드/누락/중복키/뒤 JSON을 거부한다. 모든 artifact는 Manifest 디렉터리 내부의 상대경로여야 한다. 파일을 해시만 하고 모델 로드·Python 실행·외부 전송은 하지 않는다. 심볼릭링크를 해석한 실제 경로도 내부여야 한다. 배포 후 자료/Manifest를 불변으로 운영하고 변경 시 새 식별자를 생성하고 재기동한다. 자동 reload는 없다.

공개 Git에 원자료·모델·유효한 비공개 Manifest를 올리지 않는다. 템플릿만 저장소에 둔다. 실제 자료가 다른 위치에 있으면 비공개 배포 디렉터리를 구성하는 절차부터 별도로 준비한다.

## 루트 필드

모든 필드가 필수다. root의 임의 필드는 허용하지 않는다.

| 키 | 타입 / 검증 |
|---|---|
| manifest_version | `cultureplus-real-ai-1` |
| contract_version | `BAI-1.1.0` |
| data_mode | `REAL` |
| approved | boolean true. 기본 템플릿은 false |
| model_version | 아래 모델 artifact 묶음으로 생성한 `official_<64자리sha256>` |
| feature_set_version | `features_<features artifact의 sha256>` |
| data_snapshot_id | 자료 artifact+기준일+시설 메타를 묶은 `snapshot_<64자리sha256>` |
| target_definition | target=`OFFICIAL_ATTENDANCE`, unit=`PERSONS`, aggregation_unit=`REQUEST_RELATIVE_7_DAY_OPERATING_DAYS`의3필드만 |
| artifacts | 아래11역할을 중복 없이 정확히 포함 |
| source_cutoffs | 자료 역할4개를 source로 각각1개 포함 |
| facilities | 코드에서 확인한 ID·시설key·정확한 표시명. 최소1개는 승인된 supported=true여야 기동 |

프로토타입 config.VERSION의 `3.1` 문자열만으로 REAL 모델 ID를 만들 수 없다. 코드/모델/features/anchor/cap까지 식별해야 한다.

## artifact

각 객체는 `role`, `path`, `sha256`만 가진다. sha256은 소문자 hex64자리다. 빈 파일·없는 파일·다른 해시·누락 역할·중복 역할은 실패한다.

| 묶음 | role |
|---|---|
| 모델 | model_bundle, model_code, features, baseline, effect, anchor, cap |
| 자료 | facility_daily, programs, calendar, lg_audience |

baseline/effect/anchor/cap이 같은 모델 파일 안에 들어 있다면 같은 파일 경로·해시를 여러 역할에 쓸 수 있다. 이것은 파일 내부 구성요소를 Java가 해석해 검증했다는 뜻이 아니다. AI팀은 구성요소의 실제 존재와 재현 실행을 별도 증명해야 한다. model_code/features는 실제 실행 코드·특징 정의를 식별하는 불변 파일 또는 묶음으로 제공한다.

현재 Engine 초기화가 LG FST 원본을 읽으므로 lg_audience를 필수로 둔다. 추후 핵심 엔진에서 그 의존성을 제거하면 Manifest 형식/검증도 명시적으로 개정한다. 기존 Retriever 전용 문화행사 원본CSV는 핵심 어댑터에서 검색을 제외하면 직접 의존이 없어 이번 역할에 넣지 않았다.

## ID 생성 규칙

모든 해시는 UTF-8 바이트의 SHA-256이다. 각 role은 사전순으로 정렬한다. `\n`은 실제 LF다.

```text
model_version = "official_" + sha256(
  concat(sorted_model_roles, role + ":" + artifact_sha256 + "\n")
)
feature_set_version = "features_" + sha256_of_features_artifact

metadata = {
  "target_definition": Manifest의 target_definition,
  "source_cutoffs": 각 원소에서 snapshot_id만 제거한 source_cutoffs,
  "facilities": Manifest의 facilities
}
data_snapshot_id = "snapshot_" + sha256(
  concat(sorted_data_roles, role + ":" + artifact_sha256 + "\n")
  + "metadata:" + canonical_json(metadata) + "\n"
)
```

canonical_json은 객체 키를 사전순 정렬하고 배열 순서를 보존한다. 공백 없이 JSON을 출력하며, 숫자는 후행0을 제거한 평문 decimal(0은0)로 정규화하고 문자열은 UTF-8 JSON으로 출력한다. 일반 한국어를 ASCII escape하지 않는다. 부동소수점 좌표보다 검증된 decimal 표기를 권장한다. source_cutoffs의 snapshot_id는 순환참조를 피하려 해시에서 제외한 뒤 계산한 data_snapshot_id로 모두 채운다. 시설 정렬/요일 배열 순서가 바뀌어도 식별자는 달라질 수 있으므로 배포 파일을 고정한다.

시설 지원 범위·휴관 규칙·관측/가용 시점이 바뀌면 같은 snapshot ID를 재사용할 수 없다. loader는 제시한 ID를 직접 다시 계산한다.

## source_cutoffs

각 객체는 source/observed_through/available_at/snapshot_id만 가진다. source는 facility_daily/programs/calendar/lg_audience 각각1개다. observed_through는 유효한 날짜, available_at은 `+09:00`을 가진 ISO datetime이며 관측 종료일보다 빠를 수 없다. snapshot_id는 루트와 같다. 요청 forecast_origin이 어느 자료의 관측/가용일보다 이르면 로컬 I02에서 거부한다.

개정04는 일부 불명 cutoff에 참고 결과를 허용하지만, 이번 Phase2 활성화는 더 보수적으로 **불명/null cutoff와 as_of_verified=false를 허용하지 않는다**. 자료가 없거나 알려진 누출을 배제할 수 없다면 승인하지 않는다. 실제 I05의 source_cutoffs도 이 Manifest와 일치해야 한다.

## facilities

| 필드 | 타입 / 규칙 |
|---|---|
| facility_id/model_facility_key/display_name | 아래 검증된 매핑과 정확히 일치. fuzzy 추정 없음 |
| facility_type | 기존 FacilityType enum. 정보가 부족하면 추정된 분류를 쓰지 말고 검증 자료 확보 또는 OTHER 사용 |
| supported | boolean. 코드 상수에 있다는 이유로 true로 쓰지 않음 |
| reason_code | supported=true면null, false면 비어있지 않은 미지원 사유 |
| location | region/address/lat/lon/indoor_outdoor의5필드. 각각null 가능. 좌표는 쌍으로 제공, 위도±90/경도±180. 임의 좌표 금지 |
| evidence | supported=true면 아래 객체, false면null |
| capabilities | supported=true면 아래 객체, false면null |
| limitations | 아래 필수 미반영/비인과 코드 포함하는 중복 없는 string[] |

| Backend ID | model_facility_key | 실제 프로토타입 표시명 |
|---|---|---|
| FAC_SEMA_SEOSOMUN_MAIN | SeMA_서소문본관 | 서울시립미술관 서소문본관 |
| FAC_SEMA_BUKSEOUL | SeMA_북서울미술관 | 서울시립 북서울미술관 |
| FAC_SEMA_NAMSEOUL | SeMA_남서울미술관 | 서울시립 남서울미술관 |
| FAC_SEMA_ARCHIVE | SeMA_미술아카이브 | 서울시립 미술아카이브 |
| FAC_SEMA_NJP_MEMORIAL | SeMA_백남준기념관 | 백남준기념관(백남준을 기억하는 집) |
| FAC_SEMA_PHOTO | SeMA_사진미술관 | 서울시립 사진미술관 |
| FAC_NMK | NMK_국립중앙박물관 | 국립중앙박물관 |

근거는 비공개 프로토타입 `src/whatif/simulator/engine.py`의 FACILITIES다. Backend ID는 개정 계약의 예약 ID다. 이 표는7곳의 실제 데이터/anchor/실행 승인 표가 아니다. LG 내부 ID는 포함하지 않는다.

evidence는 observed_start/observed_end/anchor_start/anchor_end의 날짜와 as_of_verified=true를 필수로 가진다. anchor는 관측 범위 안이며 관측 종료는 facility_daily cutoff 이하여야 한다.

capabilities의 필수 필드는 다음과 같다.

| 필드 | 검증 |
|---|---|
| first_date/last_date | 검증된 예측 가능 날짜 범위. 관측 종료 이후,2015~2028 안. 실제 기간/horizon 증거 없이 채우지 않음 |
| min_days/max_days | 양끝 포함 기간.7≤min≤max≤182. 날짜 범위도 최소min일 포함 |
| max_forecast_days | forecast_origin부터 end_date까지의 검증된 최대 일수. 양의 정수 |
| operating_weekdays | MON~SUN의 지원 요일. 비어있지 않은 중복 없는 배열 |
| closed_weekdays | MON~SUN의 시설 추정 정기휴관. 운영가능 요일 전체를 닫을 수 없음 |
| closed_dates | first_date~last_date 안의 고정 휴관 날짜, 중복 없음. 요청 휴무와 별도로 적용 |
| event_types | 초기버전은 `["EXHIBITION"]`만 |
| period_interval_validated | Phase2는false만. 일정별 보정 evidence 형식이 없으므로 true는 승인 차단 |

필수 limitations: DAILY_GRAIN_ONLY / TEXT_NOT_USED_IN_MODEL / NO_FEE_DATA_IN_TRAINING / NOT_CAUSAL / TARGET_NOT_USED_IN_TOTAL / INDOOR_OUTDOOR_NOT_VALIDATED.

요청 일정이 Manifest 밖이면 서버 호출 없이 predictable=false와 원인을 반환한다. I03도 다시 검사한다. 시간 입력은 보존하지만 예측에 시간비례 배율을 만들지 않는다. I05의 model/snapshot/feature 버전·source cutoff를 대조하고, 기존 공식결과 검증기가 운영일/창합/구간/단위를 다시 확인한다.

## P02/P03와 기존 소비자

REAL Catalog는 Manifest에 명시한 시설만 반환한다. 미지원 시설도 명시된 경우 목록/상세에서 supported=false로 남고 predictable=true 필터에서는 빠진다. 알 수 없는 시설은 기존404 경로를 따른다. MOCK은 FAC_DEMO_001을 그대로 반환한다.

기존 Coverage는2025 Culture+ 관측 범위 전용이므로 공식 모델의 학습/예측 범위를 넣지 않는다. REAL의 data_coverage는 start_date/end_date/aggregation_unit=null, reason_code=OFFICIAL_ATTENDANCE_COVERAGE_NOT_EXPOSED다. 공개1.3 schema가 이 nullable 형태를 이미 허용한다. Manifest capability 정보는 이번에 새 공개 필드로 노출하지 않았다.

Backend2/Public1.4/Frontend 후속 단계에서는 공식 관람객 지표·요청기준7일창·null구간·미반영 조건 표시를 준비해야 한다. P01의 기존4유형은 유지되므로 REAL 화면의 전시 지원 안내와 P05 오류 처리가 필요하다. 세부 capability를 화면에 공개할 방법은 별도 계약으로 정한다.
