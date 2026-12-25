## ADR-20261205 / browser-turn: 브라우저를 쓰는 실행은 사용자마다 한 줄에 서서 한 건씩 쓴다

- **status**: `accepted`
- Date: 2026-12-05
- **decision-type**: `architecture`
- **현재 규칙의 원본**: [큰 작업 카드 스펙](../../../docs/features/agent/multi-task-card/spec.md)(REQ8, DECISION8, DECISION12, DECISION22, DECISION28, DECISION33, DECISION36), 구조는 같은 폴더 [`design.md`](../../../docs/features/agent/multi-task-card/design.md) 의 "브라우저 차례(PR3)", 코드는 `browser.lock.application.BrowserTurns`, `mcp.browser.application.BrowserTurnRequests`, `mcp.browser.application.McpBrowserTurnWaitTool`
- 2026-12-08 개정: [ADR-20261208 / browser-owner](../../../docs/adr/ADR-20261208-browser-owner.md) 가 4번(로그인을 기다리는 쪽의 5분)과 5번(사람은 줄 밖)을 바꾼다. 사람 차지 동안 줄은 차례를 주지 않고 쥐던 일을 맡아 둔 자리로 옮긴다. 승인한 실행도 같은 줄에 선다. 기다림에 상한을 둔다(browser-lock PR1 에서 구현했다)
- [ADR-20261116 / browser-lock](../../../docs/adr/ADR-20261116-browser-lock.md) 의 사람 잠금은 그대로이고 이 줄 밖이다. [ADR-20261204 / subtask-scheduling](ADR-20261204-subtask-scheduling.md) 의 4자리에 브라우저 대기를 세지 않는 상태를 더한다
- 2026-12-24 개정: [ADR-20261224 / browser-per-work](../../../docs/adr/ADR-20261224-browser-per-work.md) 이 사용자마다 줄 하나를 맡은 일마다의 자리 배정으로 바꾼다

### 결정

**사용자마다 브라우저가 하나라, 브라우저를 쓰는 실행은 Control Plane 메모리의 사용자별 줄 하나에 서서 한 건씩 쓴다.**
줄은 차례를 쥔 쪽 하나와 기다리는 줄 하나다. 하위 작업은 하위 작업 번호로, 그 밖의 실행(사람의 turn, 예약 작업, 먼저 살펴보기)은 트리 루트 실행으로 선다.

1. 차례는 브라우저를 쓰기 직전에 청한다. 사용자 브라우저를 쓰는 플러그인 호출은 도구 호출 판정이 허용할 때, Control Plane 브라우저 도구는 켜짐 확인 자리에서 청한다.
2. 차례가 아닌 하위 작업은 막는 글을 받고 짧게 끝난 뒤 `BROWSER_WAIT` 로 멈춰 4자리를 비운다. 차례가 오면 같은 Hermes session 으로 이어 간다.
3. 그 밖의 실행은 MCP 도구 `browser_turn_wait` 를 되풀이해 그 답 안에서 기다린다. 도구 하나는 20초(`assistant.browser-turn.wait-max`)까지만 기다리고, 차례가 오지 않으면 앞에 선 수를 답한다.
4. 로그인을 기다리는 쪽은 차례를 5분(`login-hold`) 쥐고 넘긴다. 사람이 로그인 카드에서 요청을 보낼 때마다 다시 센다. 로그인 탭과 잠금은 따로 10분까지 남으므로, 넘겨받은 쪽은 탭이 닫힐 때까지 차례를 받지 못한 것으로 기다린다.
5. 사람의 원격 화면과 사람 잠금은 줄 밖이다. 사람이 먼저 쓰고, 차례는 사람 잠금 때문에 넘어가지 않는다.

### 맥락

큰 작업 카드는 하위 작업을 넷까지 동시에 돌린다. 둘이 같은 사용자 브라우저를 쓰면 서로의 탭과 로그인 상태를 건드린다(스펙 REQ8).
지금 브라우저를 지키는 것은 사람 잠금과 로그인 잠금뿐이라, 에이전트끼리는 순서 없이 겹친다.
도구 호출 판정은 hook 의 제한 시간 안에 답해야 해서 그 안에서 차례를 기다릴 수 없다.

### 대안 기각

- **DB 테이블에 줄을 둔다**: 테이블을 늘리지 않는다는 제약이 있고, 줄은 몇 분짜리 상태라 서버가 다시 뜨면 다시 세우면 된다. `BROWSER_WAIT` 하위 작업은 기동 직후 훑기가 멈춘 순서로 다시 세운다. 그 밖의 실행은 서버가 다시 뜨면 어차피 끝난다
- **판정 안에서 기다린다**: hook 의 제한 시간을 넘겨 호출이 막힌다
- **`browser_turn_wait` 가 차례가 올 때까지 기다린다**: 이 도구가 기다리는 동안 같은 profile 의 다른 Control Plane MCP 호출이 뒤에 선다(fos-ctx 의 "호출은 profile 마다 하나씩 나간다"). profile 을 여럿이 함께 쓰면 다른 사용자의 실행도 늦는다. 상한을 짧게 두고 모델이 되풀이해 부르게 했다
- **차례와 로그인 탭을 같은 10분으로 둔다**: 로그인을 미룬 일 하나가 다른 일을 10분 막는다. 사용자가 차례는 5분, 로그인 탭은 10분으로 정했다(스펙 DECISION36)
- **사람의 원격 화면도 줄에 세운다**: 사람이 에이전트를 기다리게 된다. 사용자가 사람이 먼저라고 정했다(스펙 DECISION28)

### 결과

- 얻는 것: 한 사용자의 브라우저를 한 번에 한 일만 쓴다. 기다리는 하위 작업은 자리를 비워 다른 일이 돈다. 카드 줄에 `브라우저 차례를 기다려요 · 앞에 N건` 이, 작업 과정의 끝난 기다림 줄에 앞에 선 수가 보인다
- 감당할 것: 줄이 JVM 메모리에 있어 서버가 한 대여야 한다(ADR-069 와 같은 전제). `browser_turn_wait` 가 기다리는 20초 동안 같은 profile 의 MCP 호출이 늦다. 모델이 막는 글을 따르지 않고 계속 부르면 같은 막힘을 되풀이한다. 사람이 승인해 도는 플러그인 실행은 사람이 누른 것이라 차례를 청하지 않는다
- 확인 방법: 줄의 단위 테스트(`BrowserTurnsTest`), 하위 작업의 브라우저 대기와 이어 가기 통합 테스트(`SubtaskBrowserTurnTest`), 차례 판정의 쿼리와 대화 답의 줄 서기, 기동 뒤 줄 다시 세우기 통합 테스트(`BrowserTurnFlowTest`), 기다리는 도구의 단위 테스트(`McpBrowserTurnWaitToolTest`)
