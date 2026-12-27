## ADR-20261105 / event-watch: 새 메일 목록 조회와 알릴 메일의 판단을 나눈다

**Control Plane 은 플러그인에서 새 메일 목록을 받고, 후보가 생겼을 때만 별도로 자료를 읽어 작은 모델에 묻는다.**
사용자에게 무엇을 알리고 어느 때 보낼지는 [중요한 메일의 규칙](../features/proactive/mail-watch/README.md#정한-규칙)이 갖는다. 적용 순서는 [기술 설계](../features/proactive/mail-watch/design.md)가 갖는다.

## 왜

대부분의 확인은 새 메일이 없어 목록만으로 끝난다. 새 메일이 있는 회차에도 사용자 대화나 범용 도구를 열 필요 없이, 알릴 때를 정할 자료만 작은 모델에 주면 된다.

## 정한 것

- **권한**은 Control Plane 이 확인한다. 대시보드 plugin 은 요청자의 연결이 붙은 profile 에서 선언된 읽기 도구만 부른다.
- **목록**은 식별자, 받은 시각, 라벨을 돌려준다. 판단 자료 조회는 이번 목록에서 검증한 식별자에 대해서만 따로 연다.
- **판단**은 도구 없는 독립 호출에서 한다. 메일은 외부 자료이고, 모델이 돌려준 식별자는 입력에 있었는지 확인한다.
- **상태**는 연결의 확인 지점과 기존 결과 기록에 나누어 둔다. 후보 없는 확인마다 새 기록을 만들지 않는다.
- **서비스별 문법**은 플러그인이 선언한다. 대시보드 plugin 과 Control Plane 은 공통 조회와 판단 경계를 맡는다.

## 고르지 않은 방법

- **매번 모델을 부르기**는 메일이 없는 회차에도 비용이 든다.
- **새 메일마다 살펴보기 실행 열기**는 대화가 바쁘면 밀리고, 판단에 필요 없는 도구까지 노출한다.
- **Google 의 push 받기**는 Control Plane 을 바깥에 열어야 한다.

## 감수하는 점

- 주기 조회여서 메일이 도착하는 즉시 알 수는 없다.
- 판단 호출에는 제한된 메일 글도 전달된다. 실행 로그에 원문을 남기지 않고 알림에 담을 내용은 별도로 제한한다.

---

- **날짜**: 2026-12-27
- **status**: `accepted`
- **정한 사람**: 사용자
- **관련 코드**: [`EventWatchPoller`](../../backend/core/src/main/java/com/bifos/assistant/task/application/EventWatchPoller.java), [`EventWatchState`](../../backend/core/src/main/java/com/bifos/assistant/connector/connection/domain/EventWatchState.java), [목록 경로](../../hermes/plugins/dashboard-profile-api/connector_events.py), [도구 판정](../../hermes/plugins/fos-ctx/tool_guard.py)
- **관련 문서**: [중요한 메일의 흐름](../features/proactive/mail-watch/flow.md), [지금 구현된 사건 감지](../features/proactive/proactive/flow.md#사건-감지)
- **관련 결정**: [서비스 시간대](ADR-20261201-service-timezone.md)
