## ADR-20261105 / event-watch: 새 메일이 왔는지는 모델 없이 확인하고, 새로 온 것이 있을 때만 비서를 깨운다

**Control Plane 이 정한 간격마다 플러그인에 목록을 묻고, 식별자와 받은 시각, 라벨만 받는다.**
제목과 보낸 사람, 본문은 받지 않는다. 새 항목이 있을 때만 비서의 살펴보기를 연다.

## 왜

새 메일을 알려고 몇 분마다 모델을 깨우면, 새 메일이 없는 대부분의 확인이 비용이 된다.
메일이 오는 즉시 알림을 받으려면 Control Plane 을 바깥에 열어야 한다.

모델 없이 확인하는 길은 판정을 거치는 도구 호출 밖에서 사용자의 메일에 닿는다. 그래서 받는 값을 가장 적게 줄였다.
예를 들어 새 메일 두 통이 오면 Control Plane 은 식별자 둘만 안다. 무슨 메일인지는 비서가 실행 안에서 읽는다.

## 정한 것

- **부르는 곳**: Control Plane 만 대시보드 plugin 의 목록 경로를 부른다. 켜 둔 바인딩의 profile 로만 묻는다.
- **부르는 도구**: 플러그인이 `assistant.json` 의 `event_watch` 로 선언한 읽기 도구 하나다. Control Plane 이 주는 값은 조회를 시작할 시각뿐이다.
- **받는 값**: 식별자, 받은 시각, 라벨이다. 메일 내용은 응답과 로그에 싣지 않는다.
- **켜기**: 사용자가 에이전트의 연결에서 직접 켠다. 같은 연결은 한 곳에서만 켠다.
- **사건 실행의 쓰기**: 플러그인 쓰기를 하지 않고, 하려던 일을 할 일로 남긴다. 셸과 결제, 되묻기의 경계는 [사람이 없는 실행의 규칙](ADR-20261203-unattended-tools.md)을 따른다.
- **알릴 항목**: 비서가 고른 항목 가운데 입력에 실린 식별자만 받는다. 알림에는 개수만 적는다.
- **판정 plugin**: `fos-ctx` 의 도구 판정이 설치되지 않은 에이전트는 켜지도 깨우지도 않는다. 판정을 받지 못한 도구 호출은 막는다.
- **상태**: 바인딩 줄 하나에 확인 지점과 마지막 결과만 덮어쓴다. 확인할 때마다 줄을 쌓지 않는다.
- **서비스 이름**: 대시보드 plugin 과 Control Plane 은 서비스 이름을 모른다. 플러그인이 선언만 더하면 원천이 늘어난다.

## 고르지 않은 방법

- **정한 간격마다 모델 깨우기**: 새 메일이 없는 확인도 모델 비용이 든다.
- **Google 의 push 받기**: Control Plane 을 바깥에 열어야 한다.
- **기존 확인 경로로 도구 부르기**: 결과 전체를 돌려줘 제목과 요약이 Control Plane 에 온다.
- **제목까지 받아 Control Plane 이 알릴지 정하기**: 실행 밖의 경로가 메일 내용을 갖게 된다.
- **예약 작업에 상태 두기**: 확인할 때마다 실행 줄이 생기고, 연결마다 하나라는 규칙을 따로 맞춰야 한다.

## 감수하는 점

- 사건 실행은 외부인이 보낸 글을 읽고 `web` 도구도 쓸 수 있다. 글 속의 지시를 따르지 말라고 감싸 주지만, 메일 내용이 밖으로 나갈 위험이 남는다. 사용자가 감수했다(2026-11-05).
- 판정 plugin 을 Hermes 가 불러오지 못하면 호출이 판정 없이 나간다. plugin 이 막을 수 없는 Hermes 의 동작이다.
- 안전 목록 밖의 도구는 보통 대화에서도 호출마다 Control Plane 에 묻는다. Control Plane 이 답하지 않으면 막힌다.

---

- **날짜**: 2026-11-05, 사람이 없는 실행의 규칙은 2026-12-23
- **status**: `accepted`
- **정한 사람**: 사용자
- **관련 코드**: [`EventWatchPoller`](../../backend/core/src/main/java/com/bifos/assistant/task/application/EventWatchPoller.java), [`EventWatchState`](../../backend/core/src/main/java/com/bifos/assistant/connector/connection/domain/EventWatchState.java), [목록 경로](../../hermes/plugins/dashboard-profile-api/connector_events.py), [도구 판정](../../hermes/plugins/fos-ctx/tool_guard.py)
- **관련 문서**: [사건 감지의 흐름](../features/proactive/proactive/flow.md#사건-감지), [막히는 것과 통과하는 것](../../hermes/docs/contract/tool-hooks.md#막히는-것과-통과하는-것)
- **관련 결정**: [알림 횟수와 조용한 시간](../../backend/docs/adr/ADR-20261203-unattended-check-pacing.md), [아침 브리핑](ADR-20261130-morning-briefing.md), [서비스 시간대](ADR-20261201-service-timezone.md)
