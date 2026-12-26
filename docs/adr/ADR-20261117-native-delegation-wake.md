# ADR-20261117 / native-delegation-wake: Hermes 안에서 맡긴 하위 작업의 끝은 plugin 이 알리고 Control Plane 이 다음 답을 연다

- **status**: `accepted`

**Hermes 의 `delegate_task` 로 맡긴 하위 작업이 끝나면 `fos-ctx` plugin 이 Control Plane 에 알린다. Control Plane 은 결과를 저장하고 자동 turn 으로 대화에 전한다.**

## 왜

비서가 `delegate_task` 를 쓰면 비서의 답이 먼저 끝나고 하위 작업은 뒤에서 돈다. 하위 작업이 끝나도 대화에는 아무 답이 오지 않았다(2026-11-17 운영).

Hermes 는 이때 새 실행이나 사건을 만들지 않는다. 이름을 붙인 profile 에서는 원래 대화에 결과 줄도 남기지 않아, 사용자가 「어떻게 됐어?」 라고 물어도 비서가 결과를 몰랐다.

## 정한 것

- **끝을 아는 길**: plugin 의 `subagent_stop` hook 이다. Hermes core 는 고치지 않는다.
- **결과를 두는 곳**: 하위 에이전트를 등록한 줄(`hermes_session_binding`)이다. 자식 하나가 줄 하나라 새 테이블이 필요 없다.
- **깨우는 자식**: 대화의 에이전트가 대화 turn 에서 직접 만든 자식이다. 끝을 알리는 plugin 이 등록한 자식만 센다.
- **모으기**: 끝 소식 뒤 5초를 기다린다. Hermes 가 한 호출의 끝을 잇달아 알리므로 답이 여러 개로 나뉘지 않게 한다.
- **자동 turn**: 다른 에이전트에게 맡긴 결과와 같은 길과 같은 연속 상한을 쓴다.
- **모델에게 주는 글**: Control Plane 이 저장한 결과 글이다. Hermes 의 대화 이력에 기대지 않는다.
- **자동 답을 열지 않는 경우**: 끝 소식이 오지 않거나 사용자가 답을 중지했을 때다. 규칙은 [에이전트 팀의 정한 규칙](../features/agent/agent-team/README.md#정한-규칙) 이 갖는다.
- **끄기**: 다른 위임 결과와 같은 설정(`assistant.delegation-wake.enabled`)을 쓴다.

## 고르지 않은 방법

- **Hermes 의 대화를 주기적으로 읽는다**: 대화마다 계속 물어야 하고 성공과 실패를 구분하기 어렵다.
- **Hermes 가 같은 답 안에서 기다리게 한다**(`gateway_mode: inline`): 사용자가 고르지 않았다.
- **Hermes 이력의 결과 줄을 믿는다**: hook 이 그 줄보다 먼저 오고, 이름을 붙인 profile 에는 그 줄이 없다.
- **등록만 보고 끝 소식의 기한을 센다**: 끝을 알리지 못하는 옛 plugin 의 위임까지 모두 알림을 남긴다.

## 감수하는 점

- hook 의 인자와 불리는 때에 기댄다. Hermes 를 올릴 때 다시 확인한다.
- 5초 안에 함께 끝난 다른 호출의 결과는 한 답에 섞일 수 있다.
- 하위 작업이 도는 사이 비서가 스스로 같은 답을 냈어도 자동 답이 한 번 더 온다. 결과를 놓치는 것보다 낫다고 보았다.
- 끝 소식을 잃으면 결과가 자동으로 오지 않는다. 결과 줄이 남는 `default` profile 에서만 다음 메시지가 그 결과를 쓴다.

---

- 날짜: 2026-11-17
- 정한 사람: 사용자
- 관련 결정: 자동 turn 은 [ADR-040](../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md), 하위 에이전트 등록은 [ADR-037](../../backend/docs/adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md) 이 정한다.
- 관련 문서: [스펙](../features/agent/agent-team/spec.md), [설계](../features/agent/agent-team/design.md), [Hermes 의 위임 동작](../../hermes/docs/contract/delegation.md)
- 관련 코드
  - 결과 전하기: `backend/core/src/main/java/com/bifos/assistant/orchestration/trace/application/NativeDelegationResultSource.java`
  - 알림 줄 남기기: `backend/core/src/main/java/com/bifos/assistant/orchestration/trace/application/NativeDelegationSweep.java`
