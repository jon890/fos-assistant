# Phase 01. 하루 정리와 거절 응답

**Execution profile**: standard

## 목표

보내지 않은 첨부를 올린 지 하루가 지나면 보관 기간 정리 때 함께 지우고, 그 첨부를 보내면 요청자에게만 어느 첨부가 빠졌는지 알린다.

**범위 외**: 화면의 안내와 빼고 다시 보내기(다음 화면 PR).

## 컨텍스트

**요구사항**: REQ6, REQ7

**근거 문서**: `docs/features/chat/attachment/spec.md`, `docs/features/chat/attachment/design.md`

- 정리는 `AttachmentCleaner.cleanExpired` 가 하루 한 번 돈다. 대상 질의는 `ChatAttachmentRepository.findByExpiresAtBeforeAndDeletedAtIsNullOrderByIdAsc` 이다.
- 보내기 판정은 `ChatTurnRouting.route` 가 `AttachmentService.requireAttachable` 을 부른다.
- 오류 본문은 `ErrorResponse`, 스트림 오류는 `ChatEventStreams` 가 `ChatEvent.error` 로 보낸다.

## 의도 메모

- 정리 일정을 따로 두지 않는다(설계 DECISION1).
- 다른 까닭의 거절이 섞이면 400 을 유지한다(설계 DECISION4).

## 작업 항목

### 1. `ChatAttachment` 와 `ChatAttachmentRepository`

`UNSENT_RETENTION = Duration.ofDays(1)` 와 `isUnsentCleanedFor(Long requesterId)` 를 더한다. 정리 질의(`findCleanable`, 옛 `findByExpiresAtBeforeAndDeletedAtIsNullOrderByIdAsc`)가 `created_at <= now - 하루` 이고 보내지 않았고 사본이 아닌 행도 함께 고른다.

### 2. `AttachmentCleaner.cleanExpired`

다시 읽는 조건에 하루 지난 보내지 않은 첨부를 더한다. 그새 묶였으면 건너뛴다.

### 3. 거절 응답

`ApiException` 에 `goneAttachmentIds` 를 더하고 `UnsentAttachmentsGoneException` 이 그 번호를 담는다. `ErrorResponse`, `ChatEvent.error`, `ChatEventStreams` 가 옮긴다. `requireAttachable(requesterId, conversationId, ids)` 가 설계의 표대로 410 이나 400 을 낸다. 계약 두 곳과 변경 조각을 더한다.

### 4. 테스트

새 `UnsentAttachmentTest` 가 정리 대상과 하루 경계, 보내기와 스트림의 410, 다른 까닭이 섞이거나 남이 올린 첨부의 400, 남은 번호로 다시 보내기를 본다. 기존 첨부 테스트는 새 시그니처로만 고친다.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*UnsentAttachmentTest' --tests '*AttachmentCleanerTest' --tests '*AttachmentCleanerClockTest' --tests '*AttachmentDeletionBarrierTest' --tests '*ChatAttachmentTurnTest' --tests '*AttachmentServiceTest' --tests '*ContentDraftImagesTest' --tests '*ContentDraftServiceTest' --tests '*GeneratedImageTurnTest' :core:test --tests '*Contract*'
pnpm --dir web contracts:lint
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ6 | 하루 지난 보내지 않은 첨부, 하루 안의 것, 보낸 것, 원고용 사본 | `cleanExpired` 를 부르고 파일과 행을 본다 | 하루 지난 보내지 않은 첨부만 파일이 없고 `deleted_at` 이 적힌다 | 로컬 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ7(서버 부분) | 하루 정리로 지워진 내 첨부와 살아 있는 첨부 | 두 번호로 보내기 API 와 스트림 보내기를 부른다 | 410 `ATTACHMENT_GONE`, `goneAttachmentIds` 에 지워진 번호 하나. 스트림은 같은 칸이 든 `error` 사건. 메시지가 남지 않고, 남은 번호로 다시 보내면 묶인다 | 로컬 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ7(서버 부분) | 지워진 내 첨부와 없는 번호, 또는 입력창에서 바로 뺀 첨부 | 보내기 API 를 부른다 | 400 `VALIDATION_FAILED`, `goneAttachmentIds` 없음 | 로컬 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ7(서버 부분) | 내 대화에 남이 올린 첨부, 남의 대화의 첨부 | 그 번호만 보낸다 | 400 이고 본문이 없는 번호를 보냈을 때와 같다 | 로컬 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ6 | 올린 지 꼭 하루인 첨부와 1초 모자란 첨부 | 하루 되는 시각에 정리한다 | 앞의 것만 지운다 | 로컬 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ7(화면 부분) | 안내 문구, 그 파일만 빼기, 거절 되풀이 막기 | 화면 PR 의 브라우저 테스트 | 화면 PR 이 검증한다 | 로컬 브라우저 테스트 | worker | 화면 PR | 화면 PR 전 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/chat/attachment/domain/ChatAttachment.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/attachment/infra/ChatAttachmentRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/attachment/application/AttachmentCleaner.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/attachment/application/AttachmentService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRouting.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/shared/error/ApiException.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/shared/error/ErrorResponse.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/shared/error/GlobalExceptionHandler.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/dto/ChatEvent.java` | 수정 (파일 길이 상한 때문에 `switched` 생성을 한 줄로 줄인다) |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatEventStreams.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/AttachmentServiceTest.java` | 수정 (새 시그니처) |
| `backend/app/src/test/java/com/bifos/assistant/chat/ContentDraftImagesTest.java` | 수정 (새 시그니처) |
| `contracts/control-plane/common.yaml` | 수정 |
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/changes/attachment-unsent-cleanup.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/attachment/domain/UnsentAttachmentsGoneException.java` | 신규 |
| `backend/core/src/main/resources/application.yml` | 수정 (정리 시각 주석) |
| `docs/features/chat/attachment/design.md` | 신규 |
| `docs/features/chat/attachment/flow.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/UnsentAttachmentTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/chat/ChatAttachmentTurnTest.java` | 수정 (새 시그니처) |
