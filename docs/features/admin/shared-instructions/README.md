# 관리자가 화면에서 보고 고치는 공통 지침

상태: 구현됨

관리자가 모든 에이전트 실행에 들어가는 공통 지침을 그룹마다 화면에서 읽고 고치며, 이력과 기본값으로 되돌리는 기능이다.

covers: `docs/features/admin/shared-instructions/spec.md`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructionEditor.java`, `backend/admin/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminController.java`, `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`

저장과 실행 반영, 충돌과 되돌리기, 화면의 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 스펙 [`shared-instructions/spec.md`](spec.md) 가, 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 실행에 넣는 글 조립: `SharedInstructions`
- 저장, 되돌리기, 기본값 바뀜 처리: `SharedInstructionEditor`
- 관리자 API: `SharedInstructionAdminController`
- 화면: `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`
