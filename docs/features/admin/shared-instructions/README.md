# 관리자가 화면에서 보고 고치는 비서의 지시문

상태: 일부 구현

관리자가 비서의 모든 지시문을 화면 한 곳에서 보고 고치면, 배포 없이 다음 실행부터 쓰이게 하는 기능이다.

covers: `docs/features/admin/shared-instructions/spec.md`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructionEditor.java`, `backend/admin/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminController.java`, `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`

지금 되는 것은 공통 지침 18절이다. 기본값은 코드에 있고, 그룹마다 고친 절만 DB 에 있다. 이력과 기본값으로 되돌린다.
아직 아닌 것은 지시문의 원본을 DB 하나로 옮기는 일이다. 도구 설명과 도구 결과의 안내, 판단 모델의 지시, 살펴보기와 브리핑의 지시는 코드에 있어 배포해야 바뀐다. 까닭과 버린 대안은 [ADR-20261226 / instructions-in-db](../../../adr/ADR-20261226-instructions-in-db.md) 가 갖는다.

지금 흐름과 바꿀 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 [스펙](spec.md) 이, 지시문 목록과 구조, 옮기는 순서는 [설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 실행에 넣는 글 조립: `SharedInstructions`
- 저장, 되돌리기, 기본값 바뀜 처리: `SharedInstructionEditor`
- 관리자 API: `SharedInstructionAdminController`
- 화면: `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`
