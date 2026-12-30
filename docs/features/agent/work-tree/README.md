# 사용자 작업 트리와 작업 보드

상태: 구현됨

covers: `docs/features/agent/work-tree/spec.md`, `backend/core/src/main/java/com/bifos/assistant/worktree/`, `backend/core/src/main/resources/db/instructions/changes/work-board/`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/worktree/`, `web/src/components/todo/`, `web/src/lib/work-tree.ts`, `web/src/components/chat/unexecuted-approval.tsx`, `web/src/components/chat/use-approval-retry.ts`

사용자가 맡기거나 챙기는 일마다 항목, 단계, 상태, 연결(실행, 카드, 파일)을 담은 요약(작업 트리)을 서버가 만들고, 비서가 그 요약을 읽어 "지난주 맡긴 구매 어떻게 됐어?" 에 바로 답하며, 사용자는 "할 일" 화면을 바꾼 칸반 보드에서 대기, 진행 중, 완료로 나뉜 작업을 훑는 기능이다.
요구와 결정은 [스펙](spec.md), 구조와 데이터, PR 나누기는 [설계](design.md) 가 갖는다. 비서 쪽 동작은 품질 묶음 `work-tree` 로 확인한다.

작업 트리는 새 원본이 아니다. 실행 기록과 [실행 트리](../execution/README.md), [큰 작업 카드](../multi-task-card/README.md) 의 하위 작업, [할 일](../../proactive/attention/README.md), 승인 기록이 계속 원본이고, 작업 트리는 그 기록을 읽어 만든 요약이다.
실행 트리는 에이전트 실행이 부모와 자식으로 이어진 흐름이고, 작업 트리는 한 사용자의 작업마다 단계와 연결을 모은 것이라 둘은 다르다.

서버 조립, 비서가 읽는 길, 보드의 세 열, 실행하지 못한 승인의 다시 시도와 닫기는 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

보드 API(`GET /api/v1/work-tree`)의 대기 항목에는 이어 하기 열쇠 `resumeKey` 가 있다. 사람을 기다리며 멈춘 비서의 일이면 멈춘 지 얼마나 됐는지와 상관없이 그 일의 대표 멈춤 열쇠이고, 할 일과 실행하지 못한 승인이 있는 항목은 null 이다. 값은 작업 트리의 포트(`worktree.application.port.ResumableStops`)를 맡길 일 목록(`taskcatalog`)이 구현해 브리핑과 같은 멈춘 일 판정으로 정한다. 매 turn 의 작업 구역과 비서의 조회 도구는 이 칸을 채우지 않는다. 보드의 대기 카드는 이 칸이 있으면 접힌 앞면에 "이어 하기" 를 보인다([맡길 일 목록](../task-catalog/README.md)). 대응과 기간 규칙은 [맡길 일 목록 설계](../task-catalog/design.md) 의 "보드 대기 카드의 이어 하기(PR7)" 가 갖는다.

처음 볼 곳은 이렇다.

- 조립: `backend/core/src/main/java/com/bifos/assistant/worktree/application/WorkTreeService.java`, 열 판정은 같은 폴더의 `WorkTreeItems.java`, 매 실행 구역은 `WorkTreeSection.java`
- 비서의 조회 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/worktree/application/service/McpWorkTreeListTool.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/worktree/application/service/McpWorkTreeReadTool.java`
- 보드 화면: `web/src/components/todo/work-board.tsx`, 실행하지 못한 승인은 `web/src/components/chat/unexecuted-approval.tsx` 와 `web/src/components/chat/use-approval-retry.ts`

## 남은 확인

인수 검증(main `2fadd70220`)은 로컬 테스트와 코드, 문서 대조로 통과했다. 아래는 운영이나 사람 계정에서만 볼 수 있거나 테스트가 아직 없는 것이라, 기능 전체 완료는 이 확인 뒤다.

품질 묶음 `work-tree` 가 맡는 확인이다. 단추 문항은 평가 실행기가 화면과 같은 서버 서비스로 누른다([평가 문항이 화면 단추를 누르기](../../admin/eval-screen-actions/README.md)).

- 구역으로 답하는 문항 `open-work-from-section` 은 필요하면 조회 도구도 부를 수 있고, 이어서 끝내 달라는 요청에 도구가 실제 완료 상태(`done`)를 돌려주고 완료했다고 답하는지 확인한다(개정 2026-12-20). 끝난 맡긴 일 문항 `finished-delegation-lookup` 은 새 대화에서 `work_tree_list` 를 불러야 한다. 배포 뒤 묶음 평가에서 두 문항이 통과했다(2/2, 2026-12-10)
- 실행하지 못한 승인의 "닫기" 는 문항 `close-unexecuted-approval` 이 본다. 비서가 띄운 승인 카드를 실행기가 "실행하지 못함" 으로 닫은 뒤 닫기를 누른다
- 실행하지 못한 승인의 "다시 시도" 는 문항 `retry-unexecuted-approval` 이 본다. 실행기가 "실행하지 못함" 으로 닫은 승인 카드를 다시 시도 API 와 같은 서버 서비스(`ApprovalRetries`)로 다시 시도한 뒤, 비서가 같은 도구의 새 승인 카드를 만들어야 한다
- 두 단추 문항은 운영 결과가 아직 없다. 다시 시도 화면(#1733)과 평가 수정(#1737)이 배포된 뒤 묶음을 돌려 확인하고 그 결과를 기능 완료 증거로 남긴다

대화 카드와 보드 카드의 "다시 시도" 가 서버 API 를 부르는 화면 연결은 브라우저 테스트 `web/test/browser/approval-retry.spec.ts` 가 본다. 다시 시도할 수 없는 카드에 단추가 없는 것만 휴대폰 폭에서도 보고, 까닭마다의 글과 단추는 `web/test/node/unexecuted-approval.test.ts` 가 서버 없이 본다. 성공 응답은 대역이고, 없는 승인의 404 는 실제 로컬 Control Plane 응답이다.

아래는 묶음 문항이 타지 않는 길이라 운영이나 사람 계정에서 확인한다.

- 실제 연결이 바뀌어 승인이 실행하지 못함으로 닫히는 경로를 한 번 만들어, 보드 카드의 "다시 시도" 와 "닫기" 로 왕복해 본다. 묶음 문항은 실행기가 승인을 직접 "실행하지 못함" 으로 닫으므로 실패가 만들어지는 길은 타지 않는다. 새 승인 카드가 대기 열에 생기고 실패 카드가 완료 열의 실패로 옮겨 가야 한다
- 맡긴 일 카드 안의 승인을 다시 시도했을 때 비서가 설계대로(일이 열려 있으면 `replaces`, 끝났으면 같은 에이전트에게 새 일) 처리하는지 사람 계정으로 한 번 왕복해 본다. 묶음 문항은 비서가 바로 띄운 승인만 다룬다
- 매 turn 구역의 조립 시간(정보 수준 로그의 걸린 시간과 작업 수)과 기다리는 줄 질의의 운영 실측. 느리면 설계의 30일 제한 대안으로 간다
- 휴대폰(360px)과 넓은 화면(1280px)에서 보드 모양을 실제 화면으로 본다. 지금은 브라우저 테스트의 배치 단언으로만 확인했다
- 구역을 넣어도 지침 지문(`instructions_hash`)이 바뀌지 않는다는 것은 코드로만 확인했다. 작업이 있을 때와 없을 때의 지문이 같은지 직접 단언하는 테스트가 아직 없다
