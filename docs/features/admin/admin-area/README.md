# 관리자 영역

상태: 일부 구현

`ADMIN` 만 여는 `/admin` 아래 화면 묶음의 메뉴, 첫 화면(요약), 화면마다의 틀을 다루는 기능이다.

covers: `web/src/components/shell/admin-shell.tsx`, `web/src/app/admin/page.tsx`, `web/packages/admin/src/components/admin/admin-overview.tsx`, `backend/admin/src/main/java/com/bifos/assistant/admin/usage/application/AdminOverviewService.java`

요구와 결정은 스펙 [`admin-area/spec.md`](spec.md), 구조와 두 요약 경로의 응답은 설계 [`admin-area/design.md`](design.md) 가 갖는다.
스펙의 PR1(메뉴 묶음, 휴대폰 서랍, 요약 화면)이 들어왔다. 메뉴는 요약, 품질, 비용, 비서, 사용자와 자원 다섯 줄이고 품질과 비서, 사용자와 자원의 화면은 탭으로 연다. 품질의 탭은 [어드민과 평가를 비서에서 떼어 낸 서비스](../admin-eval-service/design.md#1단계-화면과-읽기-api) 가 정한다. 관리자 화면들의 머리와 빈 상태 맞추기는 PR2 가 더한다.
지금의 틀과 메뉴는 [`web/docs/code-architecture.md`](../../../../web/docs/code-architecture.md) 의 "관리자 영역의 틀", 화면 목록은 [`users.md`](../../platform/users/flow.md) 의 "관리자 영역" 이 갖는다.

비서의 작업 지식 탭에서는 [공용 playbook 원문과 이력](../../memory/task-knowledge/flow.md#공용-파일-편집)을 본다. 관리자는 파일별로 원문을 저장하고 이전 버전을 되돌리며, 사이트 하나를 확인을 거쳐 지운다. [공용 정리 후보](../../memory/task-knowledge/flow.md#정리-후보)에서 파일을 열어 새 버전으로 저장하거나 그대로 두기를 확인한다. [공용 제안](../../memory/task-knowledge/flow.md#공용-제안-검토)을 읽고 현재 파일에 반영하거나 버릴 수도 있다.
