## ADR-20261204 / agent-profile-binding: 대화는 에이전트가 가리키는 Hermes profile에서 실행한다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-007](archive/ADR-007-에이전트가-모델과-도구를-함께-정한다.md)

### 결정

기본 대화는 요청자의 기본 비서로 시작한다. 다른 에이전트의 일은 비서가 맡긴다. 각 실행은 그 에이전트가 가리키는 Hermes profile을 쓰고, 기본 대화는 비서의 profile에서 같은 Hermes session을 이어 쓴다. 모델 선택은 [그룹 모델 설정 ADR](../../../docs/adr/ADR-20261101-model-setting.md)을 따른다.

### 이유와 결과

한 사용자가 여러 역할의 에이전트를 쓸 수 있다. Hermes의 도구와 페르소나 설정은 profile에 속하므로 역할에 따라 실행 환경을 나눌 수 있다. Hermes session은 실행에 사용한 profile에 속한다. 위임을 별도 실행으로 두면 다른 에이전트가 일한 뒤에도 기본 대화는 비서의 session을 이어 간다.

[에이전트와 대화의 관계](../data-schema.md#agent)와 [대화 세션](../../../docs/features/chat/chat/README.md)이 현재 동작을 설명한다.
