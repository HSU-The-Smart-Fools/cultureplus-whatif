# 배포 파일 관리 (2026-11-29)

시연 PC(데스크탑 서버·노트북 예비)가 같은 결과를 내려면 아래 세 묶음이 모두 맞아야 한다.
배포 전 확인: `powershell -ExecutionPolicy Bypass -File deploy\local-ai-demo\portable\check-deploy.ps1 -Inventory <verified-inventory.json> [-PrivateDir <비공개 폴더>]`

## 1. git 으로 관리 (커밋 대상)
| 영역 | 경로 |
|---|---|
| 채택안 AI | `ai/prototype/src/whatif/adopted/` 전체, `ai/prototype/src/whatif/{api.py,server.py}`, `ai/prototype/src/whatif/pipeline/service.py` |
| AI 자료(공개) | `ai/prototype/assets/data/adopted_{program_catalog,kopis_cases,seoul_events}.parquet`, `ai/prototype/assets/evidence/{adopted_meta,adopted_calibration,adopted_label_known,survey_facts_2025}.json` |
| AI 실행·검증 | `ai/prototype/scripts/{adopted_worker,build_*}.py`, `ai/prototype/examples/{request,response_COMPLETED}_adopted_*.json`(시작 스크립트 예열에 사용), `ai/prototype/tests/test_adopted_v2.py`, `ai/prototype/requirements-adopted.txt`, `ai/prototype/LICENSES/`, `ai/prototype/MANIFEST.json` |
| 백엔드 | `backend/backend1/ai-client/…`(인터뷰 전용 입구 `/interview` + 이전 방식 자동 대체, 테스트 포함), 그 밖의 수정 파일 |
| 배포 | `deploy/local-ai-demo/{compose.yml,compose.llm-egress.yml,compose.adopted-demo.yml,compose.gpu.yml,prepare.py,prepare-demo.ps1,images/ai/Dockerfile}`, `deploy/local-ai-demo/portable/` |
| 화면 | `frontend/` 수정·추가 파일(`src/theme-deck.css`, `src/venues.js`, `src/assets/curator.jpg` 등), `frontend/vite.config.js` |

## 2. git 밖에서 따로 옮김 (개인 USB 등, 공유 드라이브·메신저 금지)
| 파일 | 위치 | 비고 |
|---|---|---|
| LG U+ 집계 7개 | `ai/prototype/assets/data/lgu_{adopted_context,adopted_profile,fst_joint,monthly,catchment,dow,timeslot}.parquet` | git 제외(`.gitignore`). 무결성 목록으로 같은 파일인지 검사됨 |
| 미세조정 모델 | `ai/prototype/assets/data/lgu_adopted_tabpfn_v2_ft.ckpt` (44MB) | git 제외. 무결성 목록으로 검사됨 |
| 무결성 목록 | `verified-inventory.json` | 데스크탑 `<사용자 폴더>\cp-demo\verified-inventory.json`. AI 파일을 바꿀 때마다 새로 만든다 |
| API 키 | `llm.env` (OPENAI_API_KEY · GEMINI_API_KEY · NAVER_CLIENT_ID · NAVER_CLIENT_SECRET) | 비공개 폴더에만. 행사 후 키 교체 권장 |
| 실행 이미지 | `export-images.ps1 -Save` 결과(약 5GB) | 빌드 없이 같은 환경. 다시 빌드하면 보조 패키지 버전이 달라질 수 있음 |

## 3. 절대 커밋하지 않음
- 비공개 폴더 전체(`cp-demo\inst-*`, 노트북 `private\`): 비밀번호·DB 표식·키·인증서
- `frontend/.env`, `ai/prototype/runtime/` 의 캐시·로그(`.gitignore` 처리됨)
- LG 집계·모델(위 2번)

## AI 파일을 바꿨을 때
1. `ai/prototype/MANIFEST.json` 과 `verified-inventory.json` 을 다시 만든다(현재 도구: 데스크탑 실험실 `venv_svc` 의 `scripts/verify_integrity.py --make` + 목록 생성).
2. 데스크탑 비공개 폴더의 `inventory.json`·`policy.json`(inventory_sha256) 갱신 → 시연 서버 재시작.
3. 노트북은 새 `verified-inventory.json` 으로 `prepare-demo.ps1` 을 새 비공개 폴더에 다시 실행.
