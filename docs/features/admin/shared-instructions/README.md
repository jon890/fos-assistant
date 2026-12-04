# 관리자가 화면에서 보고 고치는 공통 지침

상태: 일부 구현

관리자가 모든 에이전트 실행에 들어가는 공통 지침을 그룹마다 화면에서 읽고 고치며, 이력과 기본값으로 되돌리는 기능이다.

covers: `docs/features/admin/shared-instructions/spec.md`, `backend/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java`, `backend/src/main/java/com/bifos/assistant/context/application/SharedInstructionEditor.java`, `backend/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminController.java`

요구와 결정은 스펙 [`shared-instructions/spec.md`](spec.md) 가, 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

## 지금 동작

저장과 실행 반영, 관리자 API 까지 있다. 관리자 화면은 아직 없다.

- 공통 지침은 기본값의 제목 줄마다 한 절이다. 절마다 기본값은 코드의 상수이고, 그룹이 고친 절만 `group_setting` 의 `INSTRUCTION.<열쇠>` 줄에 둔다. 모양은 [`data-schema.md`](../../../../backend/docs/data-schema.md) 의 `group_setting` 이 갖는다.
- 실행을 조립할 때마다 요청자 그룹의 줄을 읽어 고친 절만 그 글로 바꾼다. 고친 절이 없는 그룹의 글은 기본값을 이어 붙인 글과 글자까지 같다.
- 관리자 API(`/api/v1/admin/shared-instructions`)가 그룹의 절 목록, 한 절과 이력, 저장, 이력 버전이나 기본값으로 되돌리기, 기본값 바뀜 처리(새 기본값으로 바꾸기, 고친 글 유지)를 맡는다. 요청과 응답 칸은 설계의 "관리자 API" 가 갖는다.
- 절마다 최근 20 버전을 남기고, 화면이 읽은 `revision` 이 지금 것과 다르면 저장을 거절한다.
- 배포로 고친 글이 새 기본값과 같아진 절은 기동 때 기본값 상태로 바뀐다.
