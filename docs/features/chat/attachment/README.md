# 사진 첨부와 결과물

상태: 구현됨

대화에 사진과 파일을 올려 에이전트에게 보내고, 에이전트가 만든 HTML 결과물을 보관하고 보이는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/attachment/application/AttachmentInspectService.java`, `test/support/media-pipeline-log.ts`, `backend/quality/src/main/resources/quality/bundles/attachment.json`, `backend/core/src/main/resources/db/instructions/changes/photo-input/`, `backend/core/src/main/resources/db/instructions/changes/document-input/`, `backend/core/src/main/java/com/bifos/assistant/chat/**/Artifact*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/*Attachment*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/ChatContentMutation*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/MediaObservation*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/MediaPipeline*`, `backend/core/src/main/java/com/bifos/assistant/chat/**/Observation*`, `web/src/components/chat/artifact/`, `web/src/components/chat/use-composer-attachments.ts`, `web/src/components/chat/composer-attachment-utils.ts`, `web/src/components/chat/gone-attachments.ts`, `web/src/components/chat/document-chip.tsx`, `web/src/components/chat/attachment-previews.tsx`, `web/src/components/chat/use-agent-reads-documents.ts`, `web/src/lib/artifact-name.ts`, `web/src/app/files/`

요구와 결정은 [스펙](spec.md) 이 갖는다.
올리기부터 실행 입력, 결과물 묶기와 지우기, 보내지 않은 첨부의 하루 정리와 그 거절 응답까지의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 하루 정리의 구조를 정한 까닭은 [기술 설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 사진 첨부 저장과 읽기: `backend/core/src/main/java/com/bifos/assistant/chat/` 아래 `*Attachment*`
- 결과물 파일: `backend/core/src/main/java/com/bifos/assistant/chat/` 아래 `Artifact*`
- 관찰 저장: `MediaObservationService`
- 사진을 읽는지 재는 문항: [사진 이해 평가](flow.md#사진-이해-평가)

## 정한 규칙

- **보내기를 눌러야 실행한다**: 사진만 올라가면 에이전트가 무엇을 할지 모르므로, 고른 사진은 글과 함께 보낸다. (2026-09-23)
- **한 번에 올리는 장수**: 블로그 글 하나에 사진을 스무 장 넘게 쓰는 일이 흔해 넉넉히 받는다. 지금 값은 `assistant.attachment` 설정이 갖는다. (2026-10-05)
- **보관 기간**: 디스크가 계속 차지 않게 정한 기간이 지나면 파일을 지운다. (2026-09-23)
- **지운 뒤에도 자리는 남긴다**: 파일이 없어져도 첨부 기록은 남겨 화면이 "보관 기간이 지났다" 고 알린다. 지난 답이 무엇을 보고 나온 것인지 알 수 있어야 하기 때문이다. (2026-09-23)
- **사용자가 먼저 지울 수 있다**: 사진은 사적일 수 있어 보관 기간을 기다리지 않고 지우게 한다. (2026-09-23)
- **사진 관찰은 원본과 함께 사라진다**: 첨부나 대화를 지워 달라고 하면 그 요청을 저장할 때 관찰도 지운다. 만료된 첨부의 관찰은 정리 작업이 지운다. 관찰에 따로 보관 기간을 두면 지운 사진의 내용을 글로 다시 꺼낼 수 있기 때문이다. (2026-12-04)
- **사용자의 정정이 모델보다 앞선다**: 사용자가 바로잡은 사진 관찰을 모델의 새 분석이 덮지 못한다. 덮으면 사람이 바로잡은 내용이 사라지기 때문이다. (2026-12-04)
- **관찰을 볼 때도 원본의 권한을 본다**: 관찰을 읽고 쓸 때마다 원본의 접근 권한과 내용 지문을 확인한다. 원본을 볼 수 없는 사람이 관찰로 내용을 알게 하지 않는다. (2026-12-04)
