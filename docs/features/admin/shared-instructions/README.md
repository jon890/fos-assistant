# 관리자가 화면에서 보고 고치는 비서의 지시문

상태: 일부 구현

관리자가 비서의 모든 지시문을 화면 한 곳에서 보고 고치면, 배포 없이 다음 실행부터 쓰이게 하는 기능이다.

covers: `docs/features/admin/shared-instructions/spec.md`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructionEditor.java`, `backend/core/src/main/java/com/bifos/assistant/instruction/application/InstructionStartup.java`, `backend/core/src/main/java/com/bifos/assistant/instruction/application/InstructionDocuments.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/service/InstructionLibrary.java`, `backend/admin/src/main/java/com/bifos/assistant/admin/instruction/presentation/InstructionAdminController.java`, `backend/admin/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminController.java`, `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`, `web/packages/admin/src/components/admin/server-reread.tsx`

지금 화면에서 되는 것은 공통 지침이다. 이력과 기본값으로 되돌린다. DB 로 옮긴 모든 지시문을 읽고 고치는 API 는 있고, 그 화면은 다음 PR 이 만든다.

- 공통 지침의 열아홉 절은 모두 DB 가 원본이다. 절의 목록은 [설계](design.md#절-목록) 가 갖는다. 절마다 설치 전체에 글이 하나이고 어느 그룹의 관리자가 고쳐도 모두에게 적용된다. 저장소의 [`instructions/`](../../../../instructions/README.md) 는 새 DB 를 처음 채우는 사본이다.
- 목록 제목 옆의 「다시 읽기」 는 데이터베이스에서 직접 고친 값을 서버에 바로 반영한다. 지시문과 함께 그룹 설정, 공용 작업 지식, 서버 비밀값도 다시 읽는다.
- 그룹마다의 글과 코드의 기본값을 다루던 코드는 남아 있지만 쓰는 절이 없다. 다음 PR 이 지운다.

아직 아닌 것은 공통 지침이 아닌 지시문의 원본을 DB 하나로 옮기는 일이다. 지난 대화와 내 파일, 기억과 개인 지식, 프로필, 예약 작업과 할 일, 맡기기, 작업 보드, 연결 목록, 원고, 산출물, 매체 관찰, 작업 지식 도구를 뺀 도구의 설명, 맡긴 일의 결과를 뺀 도구 결과의 안내, 판단 모델의 지시, 대화마다 붙는 지시의 일부는 코드에 있어 배포해야 바뀐다. 묶음마다 어디까지 옮겼는지는 [설계](design.md#옮기는-pr) 가 갖는다. 까닭과 버린 대안은 [ADR-20261226 / instructions-in-db](../../../adr/ADR-20261226-instructions-in-db.md) 가 갖는다.

지금 흐름과 바꿀 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 [스펙](spec.md) 이, 지시문 목록과 구조, 옮기는 순서는 [설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 실행에 넣는 글 조립: `SharedInstructions`
- 저장, 되돌리기, 미리보기: `SharedInstructionEditor`
- DB 가 원본인 지시문의 선언, 첫 채우기, 저장: `backend/core/src/main/java/com/bifos/assistant/instruction` 의 `InstructionCatalog`, `InstructionStartup`, `InstructionDocuments`
- 관리자 API: 모든 지시문은 `InstructionAdminController` 와 `InstructionLibrary`, 지금 화면이 부르는 공통 지침은 `SharedInstructionAdminController`
- 화면: `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`

## 정한 규칙

- **누가 고치나**: 지시문은 설치 전체에 한 벌이고 어느 그룹의 관리자든 고친다. 그룹마다 다르게 고친 글은 두지 않는다. 원본을 하나로 두기 위해서다. (사용자 결정 2026-12-26)
- **안전을 지키는 지시문**: 승인, 결제, 비밀값을 지키는 지시문도 관리자가 고칠 수 있다. 막지 않되, 저장하기 전에 무엇이 약해지는지 경고하고 확인받는다. 글만이 지키는 규칙도 있기 때문이다. 서버는 보호 문장이 바뀌거나 빠진 저장을 확인 없이 받지 않는다. 바뀐 문장을 보이고 확인받는 화면은 아직 없어, 지금 화면에서는 그 저장이 거절된다. (사용자 결정 2026-12-26)
