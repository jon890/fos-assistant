# 관리자가 화면에서 보고 고치는 비서의 지시문

상태: 일부 구현

관리자가 비서의 모든 지시문을 화면 한 곳에서 보고 고치면, 배포 없이 다음 실행부터 쓰이게 하는 기능이다.

covers: `docs/features/admin/shared-instructions/spec.md`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructionEditor.java`, `backend/core/src/main/java/com/bifos/assistant/instruction/application/InstructionStartup.java`, `backend/core/src/main/java/com/bifos/assistant/instruction/application/InstructionDocuments.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/service/InstructionLibrary.java`, `backend/admin/src/main/java/com/bifos/assistant/admin/instruction/presentation/InstructionAdminController.java`, `backend/admin/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminController.java`, `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`, `web/packages/admin/src/components/admin/server-reread.tsx`

## 지금 화면에서 되는 것

- 관리자 메뉴 "비서"의 "지시문"에서 DB 로 옮긴 글을 종류로 고르고 이름, 본문, 코드 이름으로 찾는다.
- 본문을 고쳐 저장하거나 이력의 버전으로 되돌린다. 보호 문장이 바뀌면 문장마다 확인한다. 다른 관리자가 먼저 저장했다면 쓰던 글을 남기고 지금 글과 비교한다.
- "전체 미리보기"는 실행 종류별 공통 지침을 보여 준다. "다시 읽기"는 지시문과 설치 전체 설정, 공용 작업 지식, 서버 비밀값을 DB 에서 다시 읽는다.
- 공통 지침의 각 절은 DB 가 원본이다. [절 목록](design.md#절-목록)과 [새 DB 를 채우는 사본](../../../../backend/core/src/main/resources/db/instructions/README.md)을 둔다.
- 서버에서 찾을 수 없는 코드 이름을 따로 보여 주고 확인받는 기능은 서버에 아직 없다.
- 아직 코드에 있는 글은 배포해야 바뀐다. 옮긴 범위는 [설계](design.md#옮기는-pr)에, 원본을 옮기는 이유는 [결정 기록](../../../adr/ADR-20261226-instructions-in-db.md)에 있다.

지금 흐름과 바꿀 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 [스펙](spec.md) 이, 지시문 목록과 구조, 옮기는 순서는 [설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 실행에 넣는 글 조립: `SharedInstructions`
- 공통 지침 미리보기: `SharedInstructionEditor`
- DB 가 원본인 지시문의 선언, 첫 채우기, 저장: `backend/core/src/main/java/com/bifos/assistant/instruction` 의 `InstructionCatalog`, `InstructionStartup`, `InstructionDocuments`
- 관리자 API: 모든 지시문은 `InstructionAdminController` 와 `InstructionLibrary`, 공통 지침 미리보기는 `SharedInstructionAdminController`
- 화면: `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`

## 정한 규칙

- **누가 고치나**: 지시문은 설치 전체에 한 벌이고 어느 그룹의 관리자든 고친다. 그룹마다 다르게 고친 글은 두지 않는다. 원본을 하나로 두기 위해서다. (사용자 결정 2026-12-26)
- **안전을 지키는 지시문**: 승인, 결제, 비밀값을 지키는 지시문도 관리자가 고칠 수 있다. 막지 않되, 저장하기 전에 무엇이 약해지는지 경고하고 확인받는다. 글만이 지키는 규칙도 있기 때문이다. 서버는 보호 문장이 바뀌거나 빠진 저장을 확인 없이 받지 않는다. 화면은 서버가 돌려준 문장과 그 문장이 지키던 것을 보여 주고, 문장별 답을 받는다. (사용자 결정 2026-12-26)
