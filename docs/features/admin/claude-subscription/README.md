# Claude 구독으로 에이전트 돌리기

상태: 일부 구현

사용자가 대화에서 모델 범주(Claude, OpenAI 등)와 단계를 고르고, 관리자가 범주마다 단계별 모델을 정하며, Claude 범주는 사용자가 넣은 자기 Claude Pro·Max 구독 토큰으로 도는 기능이다. 합의한 변경과 단계는 [스펙](spec.md), 구조는 [설계](design.md), 장기 결정은 [ADR-20261201 / personal-subscription](../../../adr/ADR-20261201-personal-subscription.md) 이 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java`, `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/GroupModelSettingService.java`, `hermes/plugins/dashboard-profile-api/model_providers.py`

## 요구

관리자 「모델」 화면만 범주를 다룬다. 사용자 화면과 실행은 아직 공용 범주 하나로 돌고, 모든 대화가 그룹이 함께 쓰는 AI 계정으로 돈다.

- 지금 단계표가 공용 범주다. 관리자가 그 이름을 정하고, 정하지 않았으면 화면이 채운 첫 칸의 provider 표시 이름이나 「기본 모델」 을 채워 둔다.
- Hermes 묶음의 provider 선언(`hermes/model-providers/`)마다 개인 구독 범주가 하나 있다. 처음 선언은 「Claude」 다. 관리자는 그 범주를 켜고 단계마다 선언의 모델과 강도를 고른다. 기본은 꺼짐이다.
- 선언을 읽지 못했거나 Hermes 에 그 provider 플러그인의 원본이 없으면 켜지 못하고 화면이 까닭을 보인다.
- 공용 범주의 그룹 목록에서는 선언의 provider 를 뺀다. 개인 구독 범주가 켜진 동안 공용 단계가 그 토큰을 읽는 provider 를 가리키면 그 단계 옆에 안내가 보인다.

모델을 정하는 나머지 동작은 [모델과 사용량](../model-usage/README.md) 의 「모델 선택」, AI 계정을 함께 쓰는 결정은 [ADR-002](../../../../backend/docs/adr/ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md) 가 갖는다.
