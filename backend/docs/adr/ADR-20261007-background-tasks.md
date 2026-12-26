## ADR-20261007 / background-tasks: 요청 밖에서 도는 작업은 `BackgroundTasks` 하나로 띄운다

**Control Plane 이 HTTP 요청 밖에서 돌리는 작업은 모두 `BackgroundTasks` 빈으로 띄운다.**
그래야 테스트가 자기가 띄운 작업이 다 끝났는지 알고 끝날 수 있다.

## 왜

전에는 코드 곳곳이 `Thread.ofVirtual()` 을 직접 불렀다. 테스트는 그 스레드가 끝났는지 알 길이 없어 조건을 되풀이해 확인하거나 시간을 어림해 기다렸다.

통합 테스트는 Spring 컨텍스트 하나를 함께 쓴다. 앞 테스트가 띄운 대화 작업이 늦게 끝나면 다음 테스트의 가짜 Hermes 를 건드리고, 실패는 원인과 먼 테스트에서 가끔 난다.

## 정한 것

- **운영에서 도는 방식**: 이름을 붙인 가상 스레드를 바로 띄운다. 로그 맥락을 이어 주고, 잡지 못한 예외는 오류 로그로 남긴다.
- **테스트에서 도는 방식**: 띄운 스레드를 모두 기억해 두고, 테스트가 끝날 때 전부 끝나기를 기다린다. 상한을 넘으면 남은 작업의 이름과 함께 실패한다.
- **직접 띄우기 금지**: 가상 스레드를 직접 띄우면 테스트가 그 작업을 기다리지 못한다. 구조 규칙이 막는다.
- **SSE 는 예외**: 화면으로 이벤트를 보내는 스레드는 HTTP 연결 하나에 묶여 있고, 연결이 닫히면 함께 끝난다.
- **예약은 대상이 아님**: 스케줄러에 걸어 둔 예약은 실행되기 전까지 스레드가 아니라 기다릴 것이 없다. 다음 테스트에 닿으면 안 되는 예약은 가짜 스케줄러로 잡는다.

## 고르지 않은 방법

- **대화 잠금 표가 빌 때까지 테스트가 확인하기**: 내부 필드를 읽어야 하고, 잠금 밖에서 도는 재기동 정리 같은 작업을 놓친다.
- **테스트에서는 작업을 그 자리에서 바로 돌리기**: 답을 만드는 동안 중지 요청이 오는 경로처럼, 운영과 같은 동시성을 확인할 수 없다.
- **Spring `@Async`**: 작업마다 스레드 이름을 붙이는 방식과 맞지 않고, 같은 클래스 안의 호출은 비동기가 되지 않는다.
- **운영 코드에 테스트용 문 두기**: 운영 코드에 테스트용 문을 만들지 않는다는 저장소 규칙에 어긋난다.

## 감수하는 점

- **붙잡은 작업은 테스트가 풀어야 한다**: 일부러 작업을 멈춰 둔 테스트가 풀지 않고 끝나면 상한에 걸려 실패한다.

## 기록

- **status**: `accepted`
- 정한 날: 2026-10-07
- 정한 사람: 원래 기록에 없다
- 코드: [`BackgroundTasks`](../../shared/src/main/java/com/bifos/assistant/shared/concurrent/BackgroundTasks.java), [`VirtualThreadBackgroundTasks`](../../shared/src/main/java/com/bifos/assistant/shared/concurrent/VirtualThreadBackgroundTasks.java), 테스트의 [`TrackingBackgroundTasks`](../../core/src/testFixtures/java/com/bifos/assistant/testsupport/TrackingBackgroundTasks.java)
- 규칙과 관련 결정: [rule-21](../../../docs/code-rules/rule-21.md), 컨텍스트를 함께 쓰기로 한 [ADR-20261007 / test-context-base](ADR-20261007-test-context-base.md)
