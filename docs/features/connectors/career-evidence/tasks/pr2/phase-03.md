# Phase 03. 화면의 문서 첨부

**Execution profile**: standard

## 목표

입력창의 "＋" 메뉴에서 문서를 고르고, 보낸 메시지에 문서 칩을 보이며, 실행 공간이 없는 에이전트에서는 고르기 전에 읽을 수 없다고 안내한다.

**범위 외**: 백엔드(phase 01, 02).

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/connectors/career-evidence/design.md` 의 "대화 문서 첨부"

- 메뉴는 `web/src/components/chat/attach-menu.tsx`, 고르기와 올리기는 `use-composer-attachments.ts`, 미리보기는 `composer.tsx` 와 `outgoing-message.tsx`, 보낸 사진은 `message-media.tsx` 의 `AttachmentGallery` 가 그린다.
- 셸 판정은 `web/src/lib/agent-connection.ts` 의 `SHELL_OR_FILE_TOOLSETS` 와 도구 응답의 `shellOrFileEnabled` 다. 도구 조회는 `/api/agents/{code}/tools` 다.
- 내려받기 BFF 는 `web/src/app/api/chat/conversations/[conversationId]/attachments/[attachmentId]/route.ts` 다.

## 의도 메모

- 문서는 대화 안에서 펼치지 않고 내려받기 링크만 둔다.
- 도구 상태를 아직 모르면 막지 않는다. 확인된 "셸 없음" 만 막는다.

## 작업 항목

### 1. 고르기와 미리보기

- "문서" 메뉴 항목과 문서용 파일 입력을 더한다. 셸 없는 에이전트면 항목을 막고 안내 문장을 보인다.
- 문서는 확장자로 받고 미리보기는 파일 이름과 형식의 칩이다.

### 2. 보낸 메시지와 내려받기

- `MessageAttachment` 에 `contentType` 을 더하고 문서는 칩으로 그린다.
- BFF 가 `Content-Disposition` 과 `X-Content-Type-Options` 를 넘긴다.

### 3. 테스트 `web/test/browser/chat-document-attachment.spec.ts`

- 브라우저 테스트: 문서 칩이 보이고 사진처럼 펼치지 않는다. 셸 없는 에이전트에서 문서 항목이 막히고 안내가 보인다.

## 검증

```bash
cd web && pnpm exec tsc --noEmit
cd web && pnpm exec playwright test --config test/browser/playwright.config.ts chat-document-attachment chat-attachment
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/attach-menu.tsx` | 수정 |
| `web/src/components/chat/composer-attachment-utils.ts` | 수정 |
| `web/src/components/chat/use-composer-attachments.ts` | 수정 |
| `web/src/components/chat/composer.tsx` | 수정 |
| `web/src/components/chat/outgoing-message.tsx` | 수정 |
| `web/src/components/chat/message-media.tsx` | 수정 |
| `web/src/components/chat/message-types.ts` | 수정 |
| `web/src/app/api/chat/conversations/[conversationId]/attachments/[attachmentId]/route.ts` | 수정 |
| `web/test/browser/chat-document-attachment.spec.ts` | 신규 |
