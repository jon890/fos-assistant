# 사진 참조를 고정한 원고와 단계별 검증

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/chat/**/ContentDraft*`, `backend/core/src/main/java/com/bifos/assistant/connector/**/ContentDraft*`, `test/support/media-pipeline-evidence.ts`, `test/support/media-pipeline-evidence.test.ts`

Control Plane은 원고와 첨부 참조, 미리보기와 실행 기록의 공통 규칙을 갖는다. 네이버 블로그 전용 저장 흐름은 제거됐다.
관찰 저장과 REST, MCP 연결은 [사진 첨부 계약](../attachment/flow.md#관찰-api와-mcp-연결)에 따라 구현되었다.
순수 compiler와 합성 판정, Control Plane의 원고 revision 저장 REST가 구현되어 있다. MCP 도구·실행 사건 가림·fos-ctx 서명 필수 목록도 구현되어 있다.
원고 revision의 불변 preview snapshot 서비스와 최소 참조 표, 저장 줄, jobId 예약, worker 허가, 시작 전송, private 상태 조회가 구현되어 있다. preview, 저장 MCP 도구와 조회 REST, 저장 상태 카드도 구현되어 있다. 저장은 승인 카드 없이 시작한다([ADR-20261203 / money-only-approval](../../../adr/ADR-20261203-money-only-approval.md)).

원고 저장부터 preview snapshot과 저장 job 까지의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 원고 revision 저장: `ContentDraftService`
- preview snapshot 과 저장 시작: `ContentDraftSnapshots`, `ContentDraftSaveStart`

## 아직 만들지 않은 블로그 임시저장

네이버 블로그 임시저장은 기본 비서의 범용 브라우저와 작업 지식으로 옮긴다. 아래는 2026-12-13에 사용자가 정한 조건이다.

- 공개 글, 카테고리와 임시저장 목록을 읽는다. 임시저장 글 불러오기는 자동저장을 일으킬 수 있어 승인한 뒤에만 한다. 발행과 삭제는 차단한다.
- 공통 카드에서 원고 한 건과 사진, 수정 차이와 원본 사본 만들기를 함께 승인받는다. 승인 전에는 사진을 전송하거나 저장하지 않는다. 원본이나 내용이 달라지면 다시 승인받고, 사본을 확인하지 못하면 덮어쓰지 않는다.
- 소유자가 승인한 사진 포함 가상 글로 임시저장, 불러오기, 수정과 사본을 확인한다. 결과가 불분명하면 다시 저장하지 않고 목록 확인 방법만 알린다.
