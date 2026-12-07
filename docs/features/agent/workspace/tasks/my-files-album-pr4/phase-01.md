# Phase 01. 내 파일의 사진 제외 조회와 골라 지우기 API

**Execution profile**: standard

## 목표

사진을 제외한 파일을 따로 불러오고, 여러 보관본을 한 요청으로 지운 뒤 번호별 결과와 용량을 받는다.

**범위 외**: 웹 화면, 저장 구조와 마이그레이션.

## 컨텍스트

**요구사항**: REQ22, REQ26

**근거 문서**: `docs/features/agent/workspace/spec.md`, `docs/features/agent/workspace/design.md`

목록은 `ArtifactVaultFinder`가 본문 없이 보관 행을 읽고 경로로 형식을 찾는다. 지우기는 `ArtifactVaultService`가 주인 조건으로 뿌리 행을 지우기 이력으로 바꾸고 묶음 안의 파일을 한 트랜잭션에서 지운다.

## 의도 메모

- 기존 단건 삭제와 같은 트랜잭션을 재사용한다. 여러 건은 바깥 트랜잭션 없이 번호마다 실행한다.
- 저장된 형식 분류는 유지하고 조회 조건에만 `FILE`을 둔다.

## 작업 항목

### 1. 계약을 먼저 작성

`chat.yaml`의 목록 조건을 설명하고 `POST /api/v1/artifact-vault/bulk-delete`와 요청 및 응답 스키마를 추가한다. `openapi.yaml`에 경로를 연결하고 minor 변경 조각을 작성한다.

### 2. 목록과 지우기 구현

`ArtifactVaultQuery`가 `VaultListKind`를 받고 `FILE`은 사진을 제외한 모든 경로에 맞는다. `ArtifactVaultService`가 지운 행 수를 돌려주는 메서드를 공유한다. `ArtifactVaultBulkDeletion`은 중복을 먼저 제거한 뒤 개수를 확인하고 번호마다 결과를 모은다. 보관 주인 또는 번호가 맞지 않으면 이미 지운 것과 같은 결과로 보며, 예외가 난 번호는 실패로 돌려준다. 마지막 용량은 목록과 같은 계산을 쓴다.

### 3. 통합 테스트

`backend/app/src/test/java/com/bifos/assistant/chat/artifact/application/ArtifactVaultListTest.java`에서 검색어와 대화 필터를 겹친 사진 제외 조회, 다른 사용자의 보관본과 없는 번호, 중복 제거 뒤 개수 검사, 삭제 중간의 실패와 용량을 확인한다.

## 검증

```bash
orch slot heavy -- ./backend/gradlew -p backend :app:test --tests '*ArtifactVault*Test' --tests '*ContractPathsTest'
orch slot heavy -- ./backend/gradlew -p backend archTest qualityCheck
pnpm --dir web contracts:lint
orch slot heavy -- pnpm --dir web test:browser my-files.spec.ts
orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ22 | 사진과 문서, 표, 옛 형식을 보관한다 | `ArtifactVaultListTest`에서 목록을 읽고 검색어와 대화 필터를 겹친다 | `FILE`에 사진 이외의 보관본이 들고, 검색과 대화 필터를 함께 적용한다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ26 | 내 보관본과 다른 사용자의 보관본을 만든다 | `ArtifactVaultListTest`에서 여러 번호로 지우기를 요청하고 보관본과 용량을 다시 읽는다 | 내 것만 지워지고 없는 번호와 남의 번호가 같은 결과를 받는다. 중복 처리, 개수 제한, 일부 실패 뒤 남은 파일과 용량이 맞는다 | H2 통합 테스트 | worker | 없음 | PR 전 |

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/control-plane/openapi.yaml` | 수정 |
| `contracts/changes/my-files-album-pr4.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/ArtifactVaultFinder.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/ArtifactVaultService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/ArtifactVaultBulkDeletion.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/dto/ArtifactVaultQuery.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/dto/ArtifactVaultUsage.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/dto/ArtifactVaultDeletionResult.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/dto/VaultListKind.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/presentation/ArtifactVaultController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/presentation/ArtifactVaultDtos.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/artifact/application/ArtifactVaultListTest.java` | 수정 |
