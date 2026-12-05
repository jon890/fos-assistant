# 큰 작업 카드 PR2-1 결과 보고 서버 인수 검증 계획

이 PR 은 서버만 만든다. 화면으로 보는 REQ11, REQ12, REQ13 의 브라우저 테스트는 PR2-3 이 맡는다. 여기서는 설계 "검증" 표의 PR2-1 부분을 실제 HTTP 와 데이터베이스로 확인한다. 조작 목적과 줄 읽기 API 의 사례는 크기 때문에 미룬 다음 PR 이 맡는다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ11 | 하위 작업 하나가 `RUNNING` 인 일, 그 실행의 Hermes session | `McpReportToolTest#reportShowsMaskedOnCardOverHttp`: 실제 `/mcp` 로 `agent_report` 를 부르고 `GET /api/v1/chat/conversations/{conversationId}/tasks` 를 읽는다. 다시 부르고 또 읽는다 | 그 줄의 `report` 에 `kind`, `summary`, 칸 목록, 단추가 있고 두 번째 보고로 바뀐다. 모르는 `kind` 는 빈 값, `https` 가 아닌 주소의 단추는 없다 | 격리된 H2 통합 테스트(`@BackendIntegrationTest`) | worker | 없음 | PR 전 |
| REQ11 | 같은 일, 그 하위 작업이 다시 맡긴 손자 실행, 일이 아닌 대화 turn 실행, 하위 작업 실행에 묶인 내장 하위 에이전트 session | `McpReportToolTest`: 손자, 대화 turn, 내장 하위 에이전트의 session 으로 `agent_report` 를 부르고 데이터베이스의 `report_text` 를 읽는다 | 모두 거절 결과이고 `report_text` 는 비어 있다 | 격리된 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ11 | 칸 하나가 `waiting` 인 보고를 남기고 끝난 줄, 보고가 없는 줄이 섞인 끝난 일 | `WorkTaskCardsTest`: 카드 응답을 만든다 | `partial` 이 참이고, 줄 둘 이상인 일만 `workTitle` 이 있으며 `startedAt` 이 일을 만든 시각이다 | 격리된 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | `sensitive` 칸, 이메일, 전화번호, 카드 번호, 계좌번호, 주민등록번호 형식 값과 "12,800원", "2026-12-05" 가 든 보고 | `SubtaskReportsTest`, `McpReportToolTest#reportShowsMaskedOnCardOverHttp`: 보고를 저장하고 저장 글을 풀어 읽고 카드 응답 원문을 읽는다 | 개인 식별 값과 `sensitive` 칸의 전후 값은 저장 글과 응답 어디에도 없고, 금액과 날짜는 그대로다 | 격리된 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | `agent_report` 를 부르는 가짜 Hermes 사건 흐름 | `HermesRunEventStreamTest`: `agent_report` 의 시작과 끝 사건을 흘려 저장한 실행 사건을 읽는다 | 그 사건의 `detail` 에 인자와 결과 글이 없다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ12 | 보고를 남긴 끝난 줄, 보고를 남기고 넘기기를 남긴 채 멈춘 `PAUSED` 줄 | `WorkDelegationsTest`, `SubtaskPauseResumeTest#reportSurvivesPauseAndResumedRunReplacesIt`: 끝난 줄을 `replaces` 로 다시 한다. 멈춘 줄의 카드를 읽고, 넘기기를 닫아 새 실행이 붙은 뒤 그 실행과 옛 실행으로 각각 `agent_report` 를 부르고 카드를 읽는다 | 다시 한 줄의 `report_text` 가 빈다. 멈춘 줄은 멈출 때의 보고가 카드에 보이고, 새 실행의 보고는 저장돼 카드가 바뀌며, 옛 실행의 호출은 `NOT_ALLOWED` 다 | 격리된 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ13 | `agent_delegate_steps` 에 `title` 을 준 호출, 같은 일에 줄을 더한 호출 | `McpWorkToolsTest`, `WorkDelegationsTest`: 일을 만들고 더한 뒤 카드 응답을 읽는다 | 카드의 `workTitle` 이 준 이름이고 더한 줄 뒤에도 같다. `title` 이 없으면 비어 있다 | 격리된 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 품질 묶음 `multi-task-card` 의 `report-on-finish` 문항 | 배포 뒤 관리자 "품질" 화면이나 `scripts/dev/run-eval.ts --bundle multi-task-card` 로 돌린다 | 맡은 에이전트가 끝내며 `agent_report` 를 부른다 | 배포한 서비스의 평가 전용 사용자 | 코디네이터 | 배포 | PR 뒤 |

대상 테스트의 실행 명령은 각 phase 의 "검증" 절이 갖는다.
