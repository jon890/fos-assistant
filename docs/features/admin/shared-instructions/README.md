# 관리자가 화면에서 보고 고치는 공통 지침

상태: 구현됨

관리자가 모든 에이전트 실행에 들어가는 공통 지침을 그룹마다 화면에서 읽고 고치며, 이력과 기본값으로 되돌리는 기능이다.

covers: `docs/features/admin/shared-instructions/spec.md`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java`, `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructionEditor.java`, `backend/admin/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminController.java`, `web/packages/admin/src/components/admin/shared-instruction-list.tsx`, `web/packages/admin/src/components/admin/shared-instruction-editor.tsx`

요구와 결정은 스펙 [`shared-instructions/spec.md`](spec.md) 가, 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

## 지금 동작

저장과 실행 반영, 관리자 API, 관리자 화면이 있다.

- 공통 지침은 기본값의 `# ` 제목 줄마다 한 절이다. 본문 안의 빈 줄과 `##` 하위 제목은 그 절에 남는다. 절마다 기본값은 코드의 상수이고, 그룹이 고친 절만 `group_setting` 의 `INSTRUCTION.<열쇠>` 줄에 둔다. 모양은 [`data-schema.md`](../../../../backend/docs/data-schema.md) 의 `group_setting` 이 갖는다.
- 실행을 조립할 때마다 요청자 그룹의 줄을 읽어 고친 절만 그 글로 바꾼다. 고친 절이 없는 그룹의 글은 기본값을 이어 붙인 글과 글자까지 같다.
- 관리자 API(`/api/v1/admin/shared-instructions`)가 그룹의 절 목록, 한 절과 이력, 저장, 이력 버전이나 기본값으로 되돌리기, 기본값 바뀜 처리(새 기본값으로 바꾸기, 고친 글 유지), 실행 종류별 전체 미리보기(`preview?scope=`)를 맡는다. 미리보기는 실행 조립과 같은 함수로 만든다. 요청과 응답 칸은 설계의 "관리자 API" 가 갖는다.
- 절마다 최근 20 버전을 남기고, 화면이 읽은 `revision` 이 지금 것과 다르면 저장을 거절한다.
- 배포로 고친 글이 새 기본값과 같아진 절은 기동 때 기본값 상태로 바뀐다.

## 화면

관리자 메뉴 "비서 설정" 의 "공통 지침"(`/admin/instructions`)이다. MEMBER 역할 사용자는 관리자 영역에 들어가지 못한다.

- 목록은 절마다 넣는 실행, 상태(기본값, 고침, 기본값이 바뀜), 마지막으로 고친 사람과 때, 지금 글자 수를 보인다. 줄 하나만 읽지 못해도 목록 읽기가 실패하므로, 그때는 읽지 못한 절이 있고 실행은 그 절을 기본값으로 쓴다는 안내를 보인다.
- "전체 미리보기" 창은 대화 실행, 예약 작업 실행, 먼저 살펴보기 실행 가운데 하나를 고르면 저장한 글로 만든 전체 글과 글자 수를 보인다. 실행마다 바뀌는 지시와 기억 구역은 넣지 않는다.
- 절 화면(`/admin/instructions/{key}`)은 경고가 있는 절에 경고를 늘 보이고, 지금 글자 수와 기본값 대비 차이, 늘어난 글이 해당 실행마다 들어간다는 안내를 둔다. 경고는 저장을 막지 않는다.
- 다른 관리자가 먼저 저장해 충돌하면 쓰던 글을 남기고 지금 글과의 줄 단위 차이를 보인다. 다시 읽은 버전으로 다시 저장한다.
- 이력에서 버전을 고르면 지금 글이나 기본값과 줄 단위로 비교하고 그 버전으로 되돌린다. 기본값으로 되돌리기도 둔다.
- 기본값이 바뀐 절은 고칠 때의 기본값과 지금 기본값, 지금 기본값과 고친 글을 비교해 보이고 "새 기본값으로 바꾸기" 와 "고친 글 유지" 를 둔다.
- 짝인 품질 묶음이 있는 절은 그 묶음을 미리 고른 채 품질 화면과 같은 평가 시작 창을 연다. 결과는 품질 화면의 평가 기록에 보인다. 짝인 묶음이 없는 절은 품질 화면 링크만 둔다. 짝은 설계의 "절 목록" 표가 갖는다.
