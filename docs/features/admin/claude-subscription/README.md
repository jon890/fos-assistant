# Claude 구독으로 에이전트 돌리기

상태: 일부 구현

사용자가 대화에서 모델 범주(Claude, OpenAI 등)와 단계를 고르고, 관리자가 범주마다 단계별 모델을 정하며, Claude 범주는 사용자가 넣은 자기 Claude Pro·Max 구독 토큰으로 도는 기능이다. 합의한 변경과 단계는 [스펙](spec.md), 구조는 [설계](design.md), 장기 결정은 [ADR-20261201 / personal-subscription](../../../adr/ADR-20261201-personal-subscription.md) 이 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java`, `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelCategoryAvailability.java`, `backend/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelCategoryChoices.java`, `web/src/components/chat/model-picker.tsx`, `backend/src/main/java/com/bifos/assistant/admin/model/application/GroupModelSettingService.java`, `hermes/plugins/dashboard-profile-api/model_providers.py`

## 요구

관리자의 "모델" 화면이 범주마다 단계표를 정하고, 입력창과 실행이 범주를 다룬다. 사용자 토큰을 넣는 화면과 profile 에 쓰는 장치는 아직 없어서 개인 구독 범주를 쓸 수 있는 사용자가 없다. 그래서 입력창은 공용 범주 하나만 보이고 모든 대화가 그룹이 함께 쓰는 AI 계정으로 돈다.

- 지금 단계표가 공용 범주다. 관리자가 그 이름을 정하고, 정하지 않았으면 화면이 채운 첫 칸의 provider 표시 이름이나 「기본 모델」 을 채워 둔다.
- Hermes 묶음의 provider 선언(`hermes/model-providers/`)마다 개인 구독 범주가 하나 있다. 처음 선언은 「Claude」 다. 관리자는 그 범주를 켜고 단계마다 선언의 모델과 강도를 고른다. 기본은 꺼짐이다.
- 선언을 읽지 못했거나 Hermes 에 그 provider 플러그인의 원본이 없으면 켜지 못하고 화면이 까닭을 보인다.
- 공용 범주의 그룹 목록에서는 선언의 provider 를 뺀다. 개인 구독 범주가 켜진 동안 공용 단계가 그 토큰을 읽는 provider 를 가리키면 그 단계 옆에 안내가 보인다.

### 범주 고르기와 실행

- 개인 구독 범주는 관리자가 켜고 단계를 하나 이상 채웠고, 선언이 지금 Hermes 에 있고, 요청자의 비공개 에이전트이고, 요청자의 토큰 항목이 있고, 그 profile 의 모델 목록에 선언의 provider 가 인증됨으로 있을 때만 쓸 수 있다. 판정은 `ModelCategoryAvailability` 한 곳이고 목록과 실행이 함께 부른다. 토큰 항목은 port(`PersonalCredentials`)로 읽고, 구현이 아직 없어 모두 없는 것으로 본다.
- 그 대화에서 쓸 수 있는 범주가 둘 이상이면 입력창이 범주를 먼저 고르게 하고, 닫힌 단추에 범주 이름과 칸 이름을 함께 보인다. 하나면 지금처럼 칸만 보인다.
- 고른 범주와 칸은 한 쌍으로 대화(`conversation.model_category`)와 사용자 기본(`app_user.model_default_category`)에 남는다. 범주를 바꾸면 고른 칸을 이어 쓰고, 바꾼 범주에서 비었으면 그 범주의 기본 칸을 저장한다. 공용 범주가 모두 비었으면 칸을 비운다. 범주 없이 온 옛 요청은 범주를 그대로 두고 칸만 바꾼다.
- 대화가 고른 범주를 토큰이 없어 쓸 수 없게 되면 그 대화의 목록에만 "(쓸 수 없음)" 을 붙여 고른 상태로 남고 다시 고를 수 없다. 그 대화의 실행은 Hermes 를 부르지 않고 `MODEL_CATEGORY_UNAVAILABLE` 로 실패한다. 선언을 한 번도 읽지 못했으면 `MODEL_PROVIDER_UNREADABLE` 이다. 관리자가 끄거나 에이전트가 공개로 바뀌면 공용 범주로 돌고 저장된 값은 그대로다. 사용자 기본에서 온 범주를 쓸 수 없으면 공용 범주로 시작한다.
- 개인 구독 범주는 선언의 provider 와 그 범주 단계의 모델로 돈다. 고른 칸이 비었으면 그 범주의 기본 칸이다. 공용 범주는 범주가 생기기 전과 같다.
- 사용자가 보낸 turn 과 다시 만들기, 사람이 연 트리의 결과를 전하는 turn 만 대화의 범주를 읽는다. 예약 작업, 아침 브리핑, 먼저 살펴보기의 turn, 대화 밖 요약, 추천 질문, 품질 평가는 공용 범주다. 맡긴 실행은 부모 실행의 provider 로 부모의 범주를 찾아 따르고, 맡은 에이전트에서 쓸 수 없으면 공용 범주다.

모델을 정하는 나머지 동작은 [모델과 사용량](../model-usage/README.md) 의 「모델 선택」, AI 계정을 함께 쓰는 결정은 [ADR-002](../../../../backend/docs/adr/ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md) 가 갖는다.
