# Phase 01. Control Plane 의 문서 첨부

**Execution profile**: standard

## 목표

대화 첨부가 사진 네 형식에 더해 PDF, DOCX, MD, TXT 문서를 받고, 실행 입력에 "[이 대화의 문서 참조]" 구역을 적게 한다.

**범위 외**: `agent_delegate` 의 `with_user_message`(phase 02), 화면(phase 03).

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/connectors/career-evidence/design.md` 의 "대화 문서 첨부", `docs/features/chat/attachment/README.md`, ADR-091

- 올리기는 `AttachmentController.upload` 에서 `AttachmentService.upload` 로 간다. 형식은 지금 `content_type` 으로만 정하고 확장자는 `AttachmentStore.EXTENSIONS` 가 정한다.
- 실행 입력은 `AttachmentService.agentInput` 이 만든다. 사진 순번은 `orderInConversation` 이 센다.
- 사진 전용 경로는 `inspectable`(원본 조회, 답장 집기), `AttachmentImages`(줄인 사본, 이미지 파트), `MediaObservationService`, 원고(`ContentDraft*`)의 사진 순번이다.
- 운영 Java 파일 길이 상한은 500줄이다(`.claude/plan-overlay.md`). `AttachmentService` 는 이미 상한 가까이라 문서 판정과 문서 구역은 새 클래스로 둔다.

## 의도 메모

- 형식은 올린 이름의 확장자로 정하고 본문 머리로 확인한다(설계 DECISION4). 브라우저가 MD 를 `text/plain` 이나 빈 형식으로 보내기 때문이다.
- DOCX 는 ZIP 중앙 디렉터리의 항목 이름만 읽는다(설계 DECISION14). 압축은 풀지 않는다.
- 문서 순번은 사진과 따로 센다(설계 DECISION6).

## 작업 항목

### 1. 형식 판정 `chat/attachment/application/AttachmentDocuments.java`(신규)

- 확장자 `pdf`, `docx`, `md`, `txt` 를 저장 형식 `application/pdf`, DOCX MIME, `text/markdown`, `text/plain` 으로 바꾼다.
- 본문 확인: PDF 는 `%PDF-` 머리, MD 와 TXT 는 NUL 없는 UTF-8, DOCX 는 ZIP 머리와 중앙 디렉터리에 `[Content_Types].xml` 과 `word/document.xml` 이 있고 항목 수가 상한 안이다. 어긋나면 `VALIDATION_FAILED`.
- `isDocument(contentType)` 를 둔다.

### 2. 저장과 올리기

- `AttachmentStore.EXTENSIONS` 에 문서 네 형식의 확장자를 더한다.
- `AttachmentService.upload` 가 문서 확장자면 문서 판정을 거쳐 같은 장수, 크기, 보관 기간으로 저장한다. 사진은 지금 그대로다.
- `prepareSmall` 은 사진만 한다.
- `ChatAttachment.isPhoto()` 를 더하고 사진 전용 경로(`inspectable`, `orderInConversation`, 답장 집기, `MediaObservationService.sent`, 원고의 사진 순번과 빠진 사진 목록, `ChatTurnRunner` 의 원본 조회 도구 준비)가 사진만 보게 한다.

### 3. 실행 입력과 내려받기

- 새 클래스가 "[이 대화의 문서 참조]" 구역을 만든다. 몇 번째 문서, 실행 공간 경로, 올린 이름, 형식, "셸이나 파일 도구로 읽는다", 보관이 끝난 문서는 "보관 종료". 문서가 없으면 한 글자도 붙이지 않는다.
- `agentInput` 은 사진 구역과 문서 구역을 따로 만든다.
- 내려받기는 문서에 `Content-Disposition: attachment` 와 `X-Content-Type-Options: nosniff` 를 단다. `AttachmentContent` 에 올린 이름을 더한다.
- `ChatDtos.AttachmentView` 에 `contentType` 을 더한다.

### 4. 테스트 `AttachmentDocumentsTest`, `DocumentAttachmentTest`

- 형식 판정 단위 테스트: 네 형식 통과, 일반 ZIP 을 `.docx` 로 올리면 거절, NUL 이 든 TXT 거절, 머리가 틀린 PDF 거절.
- 통합 테스트: 문서 올리기와 내려받기 머리, 남의 대화 거절, 장수 상한이 사진과 같이 세짐, 실행 입력의 문서 구역과 사진 순번이 문서로 바뀌지 않음.

## 검증

```bash
cd backend && ./gradlew test --tests '*AttachmentDocumentsTest' --tests '*DocumentAttachmentTest' --tests '*Attachment*'
cd backend && ./gradlew checkstyleMain checkstyleTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/attachment/application/AttachmentDocuments.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/attachment/application/DocumentInputSection.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/attachment/application/AttachmentService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/attachment/infra/AttachmentStore.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/attachment/domain/ChatAttachment.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/AttachmentController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/attachment/application/AttachmentDocumentsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/DocumentAttachmentTest.java` | 신규 |
| `docs/features/chat/attachment/README.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
