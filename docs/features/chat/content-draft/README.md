# 사진 참조를 고정한 원고와 단계별 검증

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/chat/**/ContentDraft*`, `backend/core/src/main/java/com/bifos/assistant/connector/**/ContentDraft*`, `connectors/naver-blog/src/content-draft.ts`, `connectors/naver-blog/src/content-compiler.ts`, `connectors/naver-blog/src/content-snapshot*.ts`, `test/support/media-pipeline-evidence.ts`, `test/support/media-pipeline-evidence.test.ts`

typed 원고와 호출자가 검증한 원본 참조를 기존 `DraftInput`으로 변환한다.
compiler는 파일이나 외부 서비스를 읽지 않으며 기존 `render_draft/save_draft`의 자유 형식 입력을 바꾸지 않는다.
관찰 저장과 REST, MCP 연결은 [사진 첨부 계약](../attachment/flow.md#관찰-api와-mcp-연결)에 따라 구현되었다.
순수 compiler와 합성 판정, Control Plane의 원고 revision 저장 REST가 구현되어 있다. MCP 도구·실행 사건 가림·fos-ctx 서명 필수 목록도 구현되어 있다.
원고 revision의 불변 preview snapshot 서비스와 최소 참조 표, 승인 요청·jobId 예약·worker 허가·시작 전송·private 상태 조회가 구현되어 있다. preview·저장 요청 MCP 도구와 조회 REST, 승인 카드 화면도 구현되어 있다.

원고 저장부터 preview snapshot, 승인과 저장 job 까지의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- canonical 원고와 compiler: `connectors/naver-blog/src/content-draft.ts`, `connectors/naver-blog/src/content-compiler.ts`
- 원고 revision 저장: `ContentDraftService`
- preview snapshot 과 승인: `ContentDraftSnapshots`, `ContentDraftSaveApproval`
