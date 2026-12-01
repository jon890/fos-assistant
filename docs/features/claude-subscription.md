# Claude 구독으로 에이전트 돌리기

사용자가 대화에서 모델 범주(Claude, OpenAI 등)와 단계를 고르고, 관리자가 범주마다 단계별 모델을 정하며, Claude 범주는 사용자가 넣은 자기 Claude Pro·Max 구독 토큰으로 도는 기능이다. 합의한 변경과 단계는 [스펙](claude-subscription/spec.md), 구조는 [설계](claude-subscription/design.md), 장기 결정은 [ADR-20261201 / personal-subscription](../adr/ADR-20261201-personal-subscription.md) 이 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java`

## 요구

설계까지 마쳤고 아직 구현하지 않았다. 지금은 모든 에이전트가 그룹 모델 설정을 따르고 그룹이 함께 쓰는 AI 계정으로 돈다. 모델을 정하는 지금 동작은 [모델과 사용량](model-usage.md) 의 「모델 선택」, AI 계정을 함께 쓰는 결정은 [ADR-002](../../backend/docs/adr/ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md) 가 갖는다.
