# 브라우저 잠금 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 차례를 쥔 비서 일과 열린 원격 화면, 비서가 연 탭이 아닌 사람 탭 | `BrowserScreenSessionTest` 의 주인 판정 사례를 돌린다(`cd backend && ./gradlew :core:test --tests '*BrowserScreenSessionTest' --tests '*BrowserOwnershipTest'`) | 누르기, 글자, 휠, 주소, 확인 창 입력과 막힌 시작 주소가 원격 페이지로 가지 않고, 탭 고르기와 크기는 간다. 도구 호출 사이(차례만 쥔 동안)에도 같다 | 단위 테스트(fake CDP) | worker | 없음 | PR 전 |
| REQ3 | 차례를 쥔 비서 일, 그 일의 지금 탭 | `BrowserWorkTabsTest` 와 `McpBrowserTabToolsTest` 의 탭 열기 재사용 사례 | 두 번째 `browser_tab_open` 이 같은 탭 번호와 `reused: true` 를 주고, 사람 탭과 지킬 탭은 주소를 바꾸지 않고 새 탭을 연다. 새 창이 열리면 지금 탭이 새 창이고 닫히면 앞 탭으로 돌아온다 | 단위와 통합 테스트(fake CDP) | worker | 없음 | PR 전 |
| REQ4 | 일이 연 탭 셋(보통, 남긴 탭, 열린 넘기기가 가리키는 탭) | `BrowserWorkTabsTest` 의 `ended` 사례 | 보통 탭만 닫히고 남긴 탭과 넘기기 탭은 남는다. 사람 차지 동안은 닫지 않는다. 지킴이 풀리면 다음 훑기에서 닫힌다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ5 | 열린 결제 카드와 로그인 카드 | `ConnectorBrowserHumanCardsTest` 와 `BrowserOwnershipTest` | 카드가 열린 동안 주인이 사람이고, 로그인 카드는 마지막 요청 뒤 10분이 지나면 사람 차지가 아니다. 저장 로그인 다시 로그인은 주인을 바꾸지 않는다 | 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ6 | 차례를 쥔 대화의 답, 가져오기 | `BrowserTurnRequestsTest` 와 `BrowserGiveBackFlowTest` 의 가져오기 사례 | 가져간 뒤 다음 브라우저 호출이 `TAKEN` 으로 막히고 그 트리에 열린 `HUMAN_BROWSER` 넘기기가 하나 생긴다. 먼저 살펴보기 트리는 넘기기가 없다 | 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ7 | 가져가서 멈춘 대화의 답과 하위 작업 | `BrowserGiveBackFlowTest` | 대화의 답은 정해 둔 글의 대기 메시지 하나, 하위 작업은 메시지 없이 다시 진행, 카드 뒤에 사람 글이 있는 대화의 답은 `MOVED_ON` 이고 글이 없다. 옛 `HUMAN_BROWSER` 카드는 화면의 돌려주기가 건드리지 않는다. 카드의 "다 했어요" 도 돌려주기다 | 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ7 | 운영에 배포된 Control Plane, 사람 계정 | 비서가 브라우저를 쓰는 동안 "직접 할게요" 로 가져온 뒤 "돌려주기" 를 누른다 | 비서가 "사람이 브라우저를 쓰는 중" 카드를 남기고 멈췄다가, 돌려주면 같은 대화에서 정해 둔 글로 이어 간다. 글이 두 번 가지 않는다 | 운영(사람 계정) | 코디네이터 | 배포 | PR 뒤 |
| REQ8 | 사람 차지, 브라우저를 청하는 다른 일 | `BrowserTurnsTest` 의 사람 차지 사례 | 사람 차지 동안 차례를 주지 않고 사유 `HUMAN` 으로 줄에 서며, 끝나면 맡아 둔 자리, 기다리는 일 순서로 준다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ9 | 두 하위 작업이 같은 브라우저를 청함 | `BrowserTurnsTest`, `BrowserTurnFlowTest` | 먼저 청한 일만 쓰고 뒤 일의 글이 `다른 작업이 브라우저를 쓰는 중이에요 · 앞에 1건` 이다 | 단위와 통합 테스트 | worker | 없음 | PR 전 |
| REQ10 | 오래 기다리는 대화의 답과 하위 작업 | `McpBrowserTurnWaitToolTest`, `WorkTaskCardsTest` 의 시간 지남 | 상한이나 남은 시간 1분에서 `gave_up` 이고 줄에서 빠진다. 하위 작업 줄은 `TIMED_OUT`, `timedOut: "BROWSER"` | 단위와 통합 테스트 | worker | 없음 | PR 전 |
| REQ11 | 다른 일이 쓰는 중의 승인 | `BrowserApprovalQueueFlowTest`, `BrowserQueuedApprovalsTest` | 승인이 `QUEUED` 로 답하고 앞 일이 놓으면 실행된다. 상한이 지나면 실행하지 않는다. 사람이 쥔 동안은 `CONNECTOR_BROWSER_HELD` | 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ4 | 차례를 쥔 비서 일과 플러그인 호출이 연 탭 | 차례 줄과 `BrowserWorkTabs` 가 함께 도는 통합 테스트 | 일이 끝나면(답 끝남) 그 일이 연 탭과 플러그인이 연 탭이 닫히고, 사람이 연 탭은 남는다 | 통합 테스트(fake CDP) | worker | 없음 | PR 전 |
| REQ5 | 차례를 쥔 일이 띄운 로그인 카드, 기다리는 다른 일 | `BrowserTurnsTest` 의 넘기기 카드 사례 | 카드가 열린 동안 다른 일은 사유 `HUMAN` 으로 기다리고, 로그인을 마치면 카드를 띄운 일이 먼저 차례를 받는다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ6 | 차례를 쥔 하위 작업, 가져오기 | `BrowserGiveBackFlowTest` 의 하위 작업 사례 | 하위 작업의 다음 브라우저 호출이 `TAKEN` 으로 막히고 그 줄이 확인 필요(`PAUSED`)로 멈춘다 | 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ7 | 가져가기와 돌려주기가 거의 함께 일어남 | `BrowserTurnRequestsTest` 의 경합 사례 | 돌려주기가 먼저 끝나면 넘기기를 적지 않고 차례를 주고, 나중이면 적힌 넘기기를 이어 간다. 이어 가지 못하는 일이 없다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ7 | 읽기 전용 대화(예약 작업)의 멈춘 답, 결제 카드가 열린 동안의 돌려주기, 새 글이 온 하위 작업 카드 | `BrowserGiveBackFlowTest` | 읽기 전용 대화는 이어 가는 turn 으로, 결제 카드는 "결제했어요" 길로 닫혀 비서가 이어 가고, 하위 작업 카드는 `MOVED_ON` 이 아니라 이어 간다. 이어 가는 답은 멈춘 일의 탭을 받는다 | 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ7 | 다른 대화에서 가져가 멈춘 일 | `BrowserGiveBackFlowTest` 의 알림 사례 | 다른 대화나 `/browser` 에서 가져갔을 때만 멈춘 일의 알림이 간다 | 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ11 | 다른 일이 쓰는 중에 승인한 화면 조작 카드, 기다리는 비서 일 | `BrowserApprovalQueueFlowTest` 의 순서 사례 | 앞 일이 놓으면 기다리던 비서 일보다 승인한 실행이 먼저 돈다. 화면 조작 카드도 같은 줄에 선다 | 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ1 | 운영에 배포된 Control Plane, 사람 계정 | 비서에게 브라우저 일을 맡긴 동안 원격 화면을 누르고 글자를 친다 | 입력이 가지 않고 비서가 쓰는 탭이 닫히거나 넘어가지 않는다(2026-12-08 사고 재현) | 운영(사람 계정) | 코디네이터 | 배포 | PR 뒤 |
| REQ3, REQ4 | 배포된 Control Plane, 평가 전용 사용자 | 품질 묶음 `browser-lock` 을 돌린다 | 여러 사이트를 차례로 볼 때 같은 탭에서 주소를 바꾸는 도구 줄이 남고, 지도 요청은 `browser_tab_keep` 을 부른다. 탭 수 자체는 묶음 판정이 보지 못하므로 사람 계정 왕복에서 함께 본다 | 운영 품질 평가 | 코디네이터 | 배포 | PR 뒤 |
