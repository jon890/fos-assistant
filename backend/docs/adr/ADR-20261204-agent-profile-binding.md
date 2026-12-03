## ADR-20261204 / agent-profile-binding: 대화는 에이전트가 가리키는 Hermes profile에서 실행한다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-007](archive/ADR-007-에이전트가-모델과-도구를-함께-정한다.md)

### 결정

사용자는 대화를 시작할 때 자신에게 허용된 에이전트를 고른다. 에이전트는 실행할 Hermes profile 하나를 가리킨다. 대화가 같은 Hermes session으로 이어지는 동안 실행할 에이전트를 바꾸지 않는다. 모델 선택은 [그룹 모델 설정 ADR](../../../docs/adr/ADR-20261101-model-setting.md)을 따른다.

### 이유와 결과

한 사용자가 여러 역할의 에이전트를 쓸 수 있다. Hermes의 도구와 페르소나 설정은 profile에 속하므로 역할에 따라 실행 환경을 나눌 수 있다. Hermes session은 선택한 profile에 속하므로 대화 도중 에이전트를 바꾸면 이전 session을 그대로 이어 쓸 수 없다.

[에이전트와 대화의 관계](../data-schema.md#agent)와 [대화 세션](../../../docs/features/chat/chat/README.md)이 현재 동작을 설명한다.
