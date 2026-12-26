# 사진 첨부와 결과물

상태: 구현됨

대화에 사진과 파일을 올려 에이전트에게 보내고, 에이전트가 만든 HTML 결과물을 보관하고 보이는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/attachment/application/AttachmentInspectService.java`, `test/support/media-pipeline-log.ts`, `backend/quality/src/main/resources/quality/bundles/attachment.json`, `backend/core/src/main/java/com/bifos/assistant/chat/**/Artifact*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/*Attachment*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/ChatContentMutation*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/MediaObservation*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/MediaPipeline*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/Observation*`, `web/src/components/chat/artifact/`, `web/src/components/chat/use-composer-attachments.ts`, `web/src/components/chat/composer-attachment-utils.ts`, `web/src/components/chat/gone-attachments.ts`, `web/src/components/chat/document-chip.tsx`, `web/src/components/chat/attachment-previews.tsx`, `web/src/components/chat/use-agent-reads-documents.ts`, `web/src/lib/artifact-name.ts`, `web/src/app/files/`

요구와 결정은 [스펙](spec.md) 이 갖는다.
올리기부터 실행 입력, 결과물 묶기와 지우기, 보내지 않은 첨부의 하루 정리와 그 거절 응답까지의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 하루 정리의 구조를 정한 까닭은 [기술 설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 사진 첨부 저장과 읽기: `backend/core/src/main/java/com/bifos/assistant/chat/` 아래 `*Attachment*`
- 결과물 파일: `backend/core/src/main/java/com/bifos/assistant/chat/` 아래 `Artifact*`
- 관찰 저장: `MediaObservationService`
- 사진을 읽는지 재는 문항: [사진 이해 평가](flow.md#사진-이해-평가)
