# 작업 지식

상태: 구현됨

covers: `docs/features/memory/task-knowledge/spec.md`

비서가 일하며 알아낸 사이트 요령과 해 본 절차를 사용자에 대한 기억과 따로 쌓아, 같은 일을 두 번째부터 다시 찾지 않게 하는 기능이다. 사이트마다 playbook 과 references 를 두고, 한 사용자가 찾은 길을 관리자가 받아들이면 모든 사용자가 쓰며, 도구가 막혀도 비서가 다른 길로 끝내 맡긴 일이 한 번에 끝나게 한다. 요구와 결정은 [스펙](spec.md) 이, 구조와 PR 나눔은 [설계](design.md) 가 갖는다. 지금은 네이버 쇼핑, 올리브영, 쿠팡, 네이버 블로그 공용 DB playbook을 읽고 구매 결과를 측정한다. 네이버 블로그 playbook 은 글쓰기 화면의 생김새와 차례, 로그인과 예상 밖 화면, 편집기에서 막혔을 때의 안내를 갖는다. 개인 요령은 실행이 바로 남기고, 다음 실행은 공용 playbook보다 먼저 읽는다. 남기는 본문은 짧은 절과 항목으로 된 Markdown 이다. 규칙은 [흐름](flow.md) 의 "개인 요령 남기고 다시 쓰기" 가 갖는다.

개인 요령과 공용 파일 읽기, 정리 후보, 공용 파일 편집, 공용 제안 검토, 사이트별 읽기, 한 번에 끝났는지 재기의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

화면을 다루는 공통 요령도 같은 공용 편집기에서 관리한다. 비서가 브라우저를 쓰기 전에 읽는 순서와 품질 집계는 [브라우저 공통 요령](../../browser/browser-playbook/README.md)에 있다.

처음 볼 곳은 이렇다.

- 읽기와 쓰기 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/taskknowledge/application/McpTaskKnowledgeRead.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/taskknowledge/application/McpTaskKnowledgeWrites.java`
- 공용 playbook 과 제안: `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/ServicePlaybooks.java`, `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/TaskProposalReviews.java`
- 관리자 화면: `web/src/app/admin/task-knowledge/page.tsx`
- 구매 일 판정: `backend/core/src/main/java/com/bifos/assistant/quality/taskoutcome/application/TaskOutcomeJob.java`

## 남은 운영 확인

- 개인 요령을 고치고 다시 읽는 흐름과 기억 화면 정리 후보의 "보관", "합치기" 는 품질 묶음 `task-knowledge` 가 본다. 정리 후보는 문항 `cleanup-candidate-archive`, `cleanup-candidate-merge` 가 같은 사이트의 요령을 정리 후보가 되는 수만큼 준비하고, 평가 실행기가 화면과 같은 서비스로 단추를 누른다([평가 문항이 화면 단추를 누르기](../../admin/eval-screen-actions/README.md)).
  배포 뒤 묶음 평가 결과는 `task-knowledge` 11/11 로 두 정리 후보 문항을 포함해 모두 통과했다(2026-12-11, #1710 배포 뒤).
- 대화 안 로그인이 배포되면 올리브영과 쿠팡의 실제 결제 내역 화면을 확인한다(스펙 REQ7). 네이버 쇼핑 구매의 배포 뒤 2주 집계 결과를 기준선과 대조한다(스펙 REQ12).
