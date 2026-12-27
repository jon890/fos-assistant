## ADR-20261105 / event-watch: 새 메일 목록 조회와 알릴 메일의 판단을 나눈다

**Control Plane 은 플러그인에서 새 메일 목록만 받는다. 후보가 생기면 판단 실행이 지정된 메일을 직접 읽는다.**
사용자에게 무엇을 알리고 어느 때 보낼지는 [중요한 메일의 규칙](../features/proactive/mail-watch/README.md#정한-규칙)이 갖는다. 적용 순서는 [기술 설계](../features/proactive/mail-watch/design.md)가 갖는다.

## 왜

대부분의 확인은 새 메일이 없어 목록만으로 끝난다. 새 메일이 있는 회차에도 사용자 대화나 범용 도구를 열 필요 없이, 알릴 때를 정할 자료만 작은 모델에 주면 된다.

## 정한 것

- **권한**은 Control Plane 이 확인한다. 대시보드 plugin 은 요청자의 연결이 붙은 profile 에서 선언된 읽기 도구만 부른다.
- **목록**은 식별자, 받은 시각, 라벨을 돌려준다. 제목과 보낸 사람, 본문은 목록에 포함하지 않는다.
- **판단**은 별도 실행에서 하고, 도구는 이번 목록에서 확인한 메일만 읽게 한다.
  서버는 판단 결과와 알림으로 정해진 메일의 보낸 사람 이름과 주소를 받는다. 발신자 값은 Hermes 코드가 읽는다.
  본문과 그 밖의 읽기 도구 응답은 서버에 보내지 않는다.
- **도구 판정**은 현재 사건 감지에서도 필요하다. 판정 plugin 이 없으면 사건 실행을 열지 않고, 판정받지 못한 호출은 막는다. 새 판단 실행도 같은 경계를 확인한다.
- **상태**는 연결 행의 확인 지점과 알림 기록에 나누어 둔다. 후보 없는 확인마다 새 기록을 만들지 않는다.
- **서비스별 문법**은 플러그인이 선언한다. 대시보드 plugin 과 Control Plane 은 공통 조회와 판단 경계를 맡는다.

## 고르지 않은 방법

- **매번 모델을 부르기**는 메일이 없는 회차에도 비용이 든다.
- **새 메일마다 살펴보기 실행 열기**는 대화가 바쁘면 밀리고, 판단에 필요 없는 도구까지 노출한다.
- **Google 의 push 받기**는 Control Plane 을 바깥에 열어야 한다.
- **기존 확인 경로로 메일 자료 읽기**는 전체 도구 응답을 돌려줘 실행 밖의 Control Plane 이 제목과 본문을 갖게 된다.

## 감수하는 점

- 주기 조회여서 메일이 도착하는 즉시 알 수는 없다.
- 모델이 읽는 메일에는 외부인이 쓴 글이 들어 있다. 판단에 필요한 읽기만 열고, 알림에 담을 내용은 별도로 제한한다.

---

- **날짜**: 2026-12-27
- **status**: `accepted`
- **정한 사람**: 사용자(감지 경로에 메일 내용을 주지 않는 경계), 작성자(작은 모델의 제한 읽기)
- **관련 코드**: [`EventWatchPoller`](../../backend/core/src/main/java/com/bifos/assistant/task/application/EventWatchPoller.java), [`EventWatchState`](../../backend/core/src/main/java/com/bifos/assistant/connector/connection/domain/EventWatchState.java), [목록 경로](../../hermes/plugins/dashboard-profile-api/connector_events.py), [도구 판정](../../hermes/plugins/fos-ctx/tool_guard.py)
- **관련 문서**: [중요한 메일의 흐름](../features/proactive/mail-watch/flow.md), [지금 구현된 사건 감지](../features/proactive/proactive/flow.md#사건-감지)
- **관련 결정**: [서비스 시간대](ADR-20261201-service-timezone.md)
