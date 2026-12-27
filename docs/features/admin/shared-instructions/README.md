# 관리자가 화면에서 보고 고치는 비서의 지시문

상태: 일부 구현

관리자가 비서의 모든 지시문을 화면 한 곳에서 보고 고치면, 배포 없이 다음 실행부터 쓰이게 하는 기능이다.

covers: `docs/features/admin/shared-instructions/spec.md`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructionEditor.java`, `backend/core/src/main/java/com/bifos/assistant/instruction/application/InstructionStartup.java`, `backend/core/src/main/java/com/bifos/assistant/instruction/application/InstructionDocuments.java`, `backend/admin/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminController.java`, `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`

지금 되는 것은 공통 지침이다. 이력과 기본값으로 되돌린다.

- "답변 형식", "정리된 결과", "도구 호출", "도구가 실패했을 때", "승인 카드", "다시 로그인", "연결 카드", "작업 지식", "이 서비스의 기능", "최신 정보와 출처", "확인을 마치고 답하기", "문제를 말하면 고치기", "선택을 바꿀 사실 알리기", "일정" 절은 DB 가 원본이다. 절마다 설치 전체에 글이 하나이고 어느 그룹의 관리자가 고쳐도 모두에게 적용된다. 저장소의 [`instructions/`](../../../../instructions/README.md) 는 새 DB 를 처음 채우는 사본이다.
- 나머지 절은 기본값이 코드에 있고, 그룹마다 고친 절만 DB 에 있다.

아직 아닌 것은 나머지 지시문의 원본을 DB 하나로 옮기는 일이다. 도구 설명과 도구 결과의 안내, 판단 모델의 지시, 먼저 살펴보기의 지시는 코드에 있어 배포해야 바뀐다. 묶음마다 어디까지 옮겼는지는 [설계](design.md#옮기는-pr) 가 갖는다. 까닭과 버린 대안은 [ADR-20261226 / instructions-in-db](../../../adr/ADR-20261226-instructions-in-db.md) 가 갖는다.

지금 흐름과 바꿀 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 [스펙](spec.md) 이, 지시문 목록과 구조, 옮기는 순서는 [설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 실행에 넣는 글 조립: `SharedInstructions`
- 저장, 되돌리기, 기본값 바뀜 처리: `SharedInstructionEditor`
- DB 가 원본인 지시문의 선언, 첫 채우기, 저장: `backend/core/src/main/java/com/bifos/assistant/instruction` 의 `InstructionCatalog`, `InstructionStartup`, `InstructionDocuments`
- 관리자 API: `SharedInstructionAdminController`
- 화면: `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`

## 정한 규칙

- **누가 고치나**: 지시문은 설치 전체에 한 벌이고 어느 그룹의 관리자든 고친다. 그룹마다 다르게 고친 글은 두지 않는다. 원본을 하나로 두기 위해서다. 아직 옮기지 않은 공통 지침 절은 옮길 때까지 그룹마다 고친다. (사용자 결정 2026-12-26)
- **안전을 지키는 지시문**: 승인, 결제, 비밀값을 지키는 지시문도 관리자가 고칠 수 있다. 막지 않되, 저장하기 전에 무엇이 약해지는지 경고하고 확인받는다. 글만이 지키는 규칙도 있기 때문이다. 지금은 절마다 정해 둔 경고만 보이고, 바뀐 문장을 짚는 경고와 확인은 아직 구현하지 않았다. (사용자 결정 2026-12-26)
