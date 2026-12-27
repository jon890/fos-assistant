# Claude 구독으로 에이전트 돌리기

상태: 일부 구현

사용자가 대화에서 모델 범주(Claude, OpenAI 등)와 단계를 고르고, 관리자가 범주마다 단계별 모델을 정하며, Claude 범주는 사용자가 넣은 자기 Claude Pro, Max 구독 토큰으로 도는 기능이다. 합의한 변경과 단계는 [스펙](spec.md), 구조는 [설계](design.md), 장기 결정은 [ADR-20261201 / personal-subscription](../../../adr/ADR-20261201-personal-subscription.md) 이 갖는다.

covers: `backend/user/src/main/java/com/bifos/assistant/subscription/application/support/ProviderCredentialStore.java`, `backend/core/src/main/java/com/bifos/assistant/subscription/application/service/ProviderCredentialReflector.java`, `hermes/plugins/dashboard-profile-api/model_provider_credentials.py`, `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java`, `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelCategoryAvailability.java`, `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelCategoryChoices.java`, `web/src/components/chat/model-picker.tsx`, `backend/admin/src/main/java/com/bifos/assistant/admin/model/application/GroupModelSettingService.java`, `hermes/plugins/dashboard-profile-api/model_providers.py`, `backend/core/src/main/java/com/bifos/assistant/subscription/application/service/ProviderCredentialService.java`, `web/src/components/settings/ai-subscription-settings.tsx`, `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/PersonalRunFailures.java`, `backend/core/src/main/java/com/bifos/assistant/subscription/application/service/ProviderCredentialFailures.java`, `backend/core/src/main/java/com/bifos/assistant/subscription/application/service/ProviderCredentialExpiryNotice.java`, `backend/core/src/main/java/com/bifos/assistant/usage/pricing/application/CostEstimator.java`

관리자가 모델 화면에서 Hermes provider 선언마다 있는 개인 구독 범주를 켜고, 사용자는 설정 "AI 구독" 에서 자기 토큰을 넣는다. Control Plane 이 그 토큰을 사용자의 비공개 에이전트 profile 에 쓰면 그 대화에서 범주를 골라 구독으로 돌린다. 기본은 꺼짐이라 켜기 전에는 모든 대화가 그룹이 함께 쓰는 AI 계정으로 돈다.
토큰 넣기, profile 에 쓰기, 범주 고르기와 실행, 실패와 알림, 실행 기록과 비용은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 쓸 수 있는 범주 판정: `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelCategoryAvailability.java`
- 토큰 저장: `backend/user/src/main/java/com/bifos/assistant/subscription/application/support/ProviderCredentialStore.java`
- profile 반영: `backend/core/src/main/java/com/bifos/assistant/subscription/application/service/ProviderCredentialService.java`, `backend/core/src/main/java/com/bifos/assistant/subscription/application/service/ProviderCredentialReflector.java`
- Hermes 쪽 쓰기: `hermes/plugins/dashboard-profile-api/model_provider_credentials.py`
- provider 선언: `hermes/model-providers/`
- 화면: `web/src/components/settings/ai-subscription-settings.tsx`, `web/src/components/chat/model-picker.tsx`

모델을 정하는 나머지 동작은 [모델과 사용량 흐름](../model-usage/flow.md) 의 "모델 선택", AI 계정을 함께 쓰는 결정은 [ADR-002](../../../../backend/docs/adr/ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md) 가 갖는다.
