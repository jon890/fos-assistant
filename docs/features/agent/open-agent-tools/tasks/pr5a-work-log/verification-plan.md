# PR5a 작업 기록 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ12 | 대화 허락으로 카드 없이 허용되는 쓰기 도구 | `ConnectorPolicyWorkLogTest.allowedWriteIsLoggedAndSettledByHook` | 허용 답 전에 `hook:` 키 줄이 커밋돼 있고, 같은 호출이 다시 와도 줄은 하나이며, hook 끝 사건이 결과를 한 번만 채운다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 승인 기다리는 쓰기와 보내기 도구 | `ConnectorPolicyWorkLogTest.approvedWriteIsLoggedBeforeExecution`, `outboundToolIsSend` | 승인 전에는 줄이 없고, 승인 뒤 줄이 `DONE` 이며 요약에 인자가 없고 원문은 비밀값이 가려진 채 봉인돼 있다. 보내기 도구는 `SEND` 다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 봉인이 실패하는 writer | `ConnectorPolicyWorkLogTest.failingLogBlocksExecution`, `WorkLogWriterTest.failsWithoutSealing` | 카드 없는 쓰기는 막히고 판정 줄도 남지 않으며, 승인 카드는 `CONNECTOR_UNAVAILABLE` 로 실행하지 않고 `PENDING` 으로 남는다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 화면 조작 승인 카드의 두 단계 | `BrowserPageActsTest.logsEachStepBeforeSending`, `stopsWhenLogFails` | 단계마다 명령 전에 줄이 생기고 끝나면 `DONE`, 기록 실패면 명령을 보내지 않고 `NOT_LOGGED` 다 | 단위 테스트(CDP 대역) | worker | 없음 | PR 전 |
| REQ12 | hook 결과 줄과 승인 카드 줄이 함께 있는 실행 | `ConnectorPolicyWorkLogTest.finishedExecutionSettlesOnlyHookRows`, `WorkLogWriterTest.settlesOnce` | 실행이 끝나면 hook 결과 줄만 `UNKNOWN` 이 되고 승인 카드 줄은 Control Plane 이 채운 결과 그대로다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 64 KiB 를 넘는 원문 | `WorkLogWriterTest.truncatesLargeRaw` | 앞 64 KiB 와 전체 바이트 수, SHA-256 만 남는다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ13 | 원문이 봉인된 줄이 있는 대화와 사용자 | `WorkLogWriterTest.erasesConversationRaw`, `purgesUserRows`, CI 의 `PurgeCoverageMysqlTest` | 대화 정리는 그 대화 줄의 원문만 비우고 `raw_erased_at` 을 적으며 나머지 칸은 그대로다. 사용자 정리는 그 사용자의 줄만 지운다 | H2 통합 테스트, CI 의 MySQL 정리 검사 | worker | 없음 | PR 전 |
| REQ13 | 저장소 코드 | `WorkLogPlacementTest` | `work_log` 저장소는 `worklog` 밖에서 쓰지 못하고 바꾸는 길은 넣기, 결과 채우기, 원문 지우기, 사용자 줄 지우기뿐이며 엔티티에 값을 바꾸는 메서드가 없다 | 단위 테스트 | worker | 없음 | PR 전 |
