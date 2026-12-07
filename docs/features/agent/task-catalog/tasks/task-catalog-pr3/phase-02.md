# Phase 02. taskcatalog 패키지와 이어서 하기 API

**Execution profile**: standard

## 목표

새 최상위 패키지 `taskcatalog` 가 이어서 하기 카드 읽기, [이어 하기], 숨기기와 되돌리기를 요청자 것만으로 한다.

## 작업 항목

1. 층 순서 `TopLevelPackageOrder.ORDER` 에 `taskcatalog` 를 `attention` 다음에 둔다. `backend/docs/code-architecture.md` 의 최상위 패키지 표.
2. `feedback`: 주체 종류 `TASK_CATALOG_STOP`, 카드 하나의 현재 제어 읽기와 놓은 열쇠 읽기 질의(`RepositoryQueryMysqlTest` 에 더한다).
3. `CatalogStopLedger`: 사건 쓰기와 읽기, `TabResumes` 구현. 카드 열쇠는 `TASK_CATALOG`, 열쇠는 `task_catalog_stop:<멈춤 열쇠>`, 일의 표시는 `subject_version` 의 대표 멈춤 열쇠다.
4. `ResumeCards`: 목록, 이어 하기(모음에 있으면 탭 표시로 다시 시키기, 없으면 요청자 기록에서 대화를 찾아 풀린 까닭), 숨기기와 되돌리기(사용자 줄 잠금 안), 탭 대기 글 취소.
5. 컨트롤러와 계약(`chat.yaml`, `openapi.yaml`, 변경 조각), `contracts/README.md` 의 접두.
6. 문서: `data-schema.md` 의 `decision_feedback_event`, resume-yesterday 설계와 `flow.md` 의 개정 줄, 맡길 일 설계의 PR 나눔.

## 검증

`TaskCatalogResumeTest`(통합), `TaskCatalogControllerTest`(합성 사용자 둘), archTest, `ContractPathsTest`, `pnpm --dir web contracts:lint`.
