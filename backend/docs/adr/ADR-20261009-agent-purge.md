# ADR-20261009 / agent-purge: 지운 에이전트는 7일 뒤 정리 작업이 데이터베이스에서 지운다

- **status**: `accepted`

**에이전트를 지우면 먼저 지운 시각만 적고, 7일이 지나면 정리 작업이 그 행과 설정을 지운다. 대화와 실행 기록, 외부 서비스 승인 이력은 남긴다.**

## 왜

지운 에이전트의 행을 영원히 남기니 쓰지 않는 기억 설정과 점검 기록이 쌓였다.

그렇다고 바로 지울 수도 없다. 예를 들어 방금 끝난 실행의 사용량을 다시 읽거나, 지운 대화의 Hermes 기록을 거두려면 그 에이전트의 주소와 profile 이 필요하다.

## 정한 것

- **두 단계로 지운다**: 지운 시각을 먼저 적고, 기간이 지나면 정리 작업이 행을 지운다. 기간은 `assistant.agents.purge-after` 다.
- **무엇을 남기는지**: [에이전트의 정한 규칙](../../../docs/features/agent/agent-skill/README.md#정한-규칙) 이 갖는다.
- **미루는 경우**: 그 에이전트에 지웠지만 아직 정리되지 않은 대화가 있으면 기다린다. 대화 정리가 이 에이전트의 주소를 쓴다.
- **순서**: Control Plane 이 만든 profile 과 스킬 디렉터리를 먼저 거두고 행을 지운다. profile 을 거두지 못하면 행도 지우지 않는다.
- **운영에서 만든 profile**: 건드리지 않는다.
- **지우는 단위**: 행을 잠그고 미룰지 다시 본 뒤, 딸린 줄과 행을 한 트랜잭션으로 지운다.
- **실패**: 간격을 늘려 가며 다시 하고, 다섯 번 잇달아 실패하면 error 로그를 남긴다. 실패 횟수는 메모리에만 둔다.

## 고르지 않은 방법

- **지울 때 바로 행까지 지운다**: 늦게 끝나는 실행과 대화 정리가 아직 그 행을 읽는다.
- **외래 키의 `ON DELETE CASCADE` 에 맡긴다**: 무엇이 함께 지워지는지가 코드에서 보이지 않는다.

## 감수하는 점

- 행이 지워진 뒤 그 에이전트의 대화를 지우면 Hermes 쪽 기록은 지우지 못한다. Control Plane 이 만든 profile 은 이미 통째로 지워져 영향이 없다.
- 다른 에이전트의 대화에서 맡은 일로 돈 기록은 미루는 조건에 들지 않아, 운영에서 만든 profile 이면 남을 수 있다.
- 기다리는 에이전트가 한 차례 상한보다 많으면 뒤의 에이전트가 밀린다.

---

- 날짜: 2026-10-09
- 관련 결정: 실패 횟수를 메모리에 두는 까닭은 [ADR-20261008 / conversation-purge](ADR-20261008-conversation-purge.md) 와 같다. [ADR-20261008 / agent-memory-grants-admin](../../../docs/adr/ADR-20261008-agent-memory-grants-admin.md) 의 기록도 에이전트와 함께 지운다.
- 관련 코드
  - 고르기와 다시 하기: `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentPurger.java`
  - 한 트랜잭션으로 지우기: `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentPurgeWriter.java`
- 설정: 기간과 주기는 `application.yml` 의 `assistant.agents` 가 갖는다.
- 확인: 표마다 정리 뒤에 남는 것은 `backend/core/src/testFixtures/resources/purge/tables.tsv` 가 갖는다.
