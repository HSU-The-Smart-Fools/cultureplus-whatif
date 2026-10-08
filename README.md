# Culture+ What-if Simulator

LG U+ Culture+ 데이터를 활용한 **문화프로그램 사전 의사결정지원 시뮬레이터**

## 목표

완성된 문화프로그램 기획안을 입력하면 과거 실제 방문행동과 행사조건을 기반으로
**예상 시설 방문규모와 판단 근거**를 제공한다.

## MVP 기능

- 시설 방문규모 예측
- Prediction Interval
- Historical Analog
- 계절 / 요일 / 주말
- 공휴일 / 연휴
- 무료 / 유료
- Confidence / Data Quality
- Audience / 체류는 데이터와 성능이 충분할 경우 조건부 제공

## 사용 데이터

- **LG U+ Culture+ (2025.01~12)**: 방문량, 연령/성별, 체류 등
- **서울시 문화행사 데이터**: 시설, 행사유형, 일정, 운영조건, 유무료
- **공휴일/시설 정보**: 특일정보, 휴관일, 시설 Master

## 팀 역할

- **Frontend**: 기획안 입력, 시뮬레이션 요청, 결과 UI
- **Backend**: API, 요청/결과 저장, AI 호출
- **AI**: 데이터 매칭·가공, 모델 학습/예측, Analog, Confidence

## 핵심 규칙

- `frontend/`, `backend/`, `ai/`는 각 팀 영역을 임의로 수정하지 않는다.
- 팀 간 요청/응답 형식은 `contracts/` 기준으로 맞춘다.
- Culture+ 원본 데이터는 Git에 업로드하지 않는다.
- 시설 방문량을 프로그램 참여자 수나 순증 방문자로 표현하지 않는다.
- 미래에 알 수 없는 정보를 예측 Feature로 사용하지 않는다.

## 고도화

실험·검증 후 도입:

- Audience Reaction Preview
- 정확 이용료 Feature
- PDF / DOCX 결과보고서
- 날씨 / 방학 Feature
- A/B/C 전용 비교 UI
- 설명 임베딩 기반 Historical Analog

검색트렌드는 현재 범위에서 제외한다.

## 구조

```text
frontend/   # Frontend
backend/    # Backend
ai/         # AI
contracts/  # 공통 API 규격
docs/       # 설계 문서
data/       # 샘플 데이터
```

## 커밋·푸시 유의점

- 커밋 전 `git status`와 `git diff --cached`로 대상 파일과 변경 내용을 확인한다.
- 필요한 파일만 `git add <파일경로>`로 추가하고, 다른 팀 영역의 변경이 섞이지 않도록 한다.
- Culture+ 원본 데이터, `.env`, API 키·비밀번호, 대용량 모델 파일은 커밋하지 않는다.
- 푸시 전 원격 저장소 주소와 현재 브랜치를 확인하고, 팀의 브랜치·PR 규칙을 따른다.
- 푸시가 거절되면 원인을 확인하고 팀 변경을 반영한다. 임의로 강제 푸시하지 않는다.
