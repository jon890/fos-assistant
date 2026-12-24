# 실행 중 브라우저 함께 보기와 이어 가기

상태: 일부 구현

에이전트가 「내 브라우저」 로 일하는 동안 사람이 그 화면을 보고 넘겨받고, 사람이 푼 뒤 에이전트가 멈춘 단계부터 이어 가는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/browser/application/port/BrowserWaitDemand.java`, `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/ConnectorBrowserWaitDemand.java`, `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorApprovalBrowser.java`

요구와 결정은 스펙 [`browser-cowork/spec.md`](spec.md), 구조는 설계 [`browser-cowork/design.md`](design.md)가 갖는다.
스펙의 PR1 부터 PR4 까지(사람을 기다리는 동안 브라우저 유지와 승인 때 켜기, 에이전트가 쥔 탭, 사람 잠금, 사람 기다림 승인의 이어 가기)가 코드에 있다.
2026-12-08 부터 사람 잠금과 에이전트가 쥔 탭은 브라우저 전체의 주인 판정으로 바뀌었다. 열린 넘기기 카드도 사람 차지이고, 10분 풀림은 없어졌으며, 돌려주기는 서버가 멈춘 일을 이어 간다. 그 규칙은 [브라우저 잠금](../browser-lock/README.md) 이 갖는다.

답 안의 브라우저 카드로 함께 보기, 사람이 넘겨받는 잠금, 사람을 기다리는 동안 브라우저 유지, 승인할 때 브라우저 켜기의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 사람 기다림을 묻는 포트와 구현: `backend/core/src/main/java/com/bifos/assistant/browser/application/port/BrowserWaitDemand.java`, `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/ConnectorBrowserWaitDemand.java`
- 승인할 때 브라우저 켜기: `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorApprovalBrowser.java`
- 사람 잠금과 에이전트가 쥔 탭: `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserHumanHold.java`, `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserAgentTabs.java`
