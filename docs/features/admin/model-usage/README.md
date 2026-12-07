# 모델과 사용량

상태: 구현됨

대화마다 모델과 단계를 고르고, 실행이 쓴 토큰과 사용량을 기록해 보이는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/model/`, `backend/core/src/main/java/com/bifos/assistant/usage/`, `backend/core/src/main/java/com/bifos/assistant/chat/**/Model*`, `web/src/components/usage/`, `web/src/app/admin/usage/`, `web/src/lib/usage-api.ts`, `web/packages/shared/src/lib/provider-label.ts`, `web/src/components/chat/model-picker.tsx`, `web/packages/admin/src/components/admin/group-tier-settings.tsx`, `web/src/components/chat/use-composer-model.ts`, `web/src/lib/chat-api.ts`

관리자가 그룹의 다섯 칸(Instant, Medium, High, Extra High, Pro)마다 모델과 강도를 정하고, 사용자는 입력창에서 칸 하나만 고른다. 실행 줄에는 고른 단계, 실제로 돈 모델, 토큰, 금액, 네 시각이 남고, 금액과 모델과 토큰은 관리자 영역에만 보인다.
칸 고르기와 해석, 숨김, 목록 대조, 하위 에이전트 사용량, 합계와 사용량 화면은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 칸 해석: `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java`
- 모델 목록과 그룹 목록: `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelOptionsService.java`, `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/GroupModelCatalogService.java`
- 하위 에이전트 사용량: `backend/core/src/main/java/com/bifos/assistant/usage/subagent/application/SubagentUsageReconciler.java`
- 첫 반응 시간: `backend/core/src/main/java/com/bifos/assistant/chat/conversation/application/FirstResponseLatencyService.java`
- 화면: `web/src/components/chat/model-picker.tsx`, `web/src/components/usage/`
- 결정: [ADR-20261101 / model-setting](../../../adr/ADR-20261101-model-setting.md), [ADR-20261119 / tier-model-names](../../../adr/ADR-20261119-tier-model-names.md), [ADR-062](../../../../backend/docs/adr/ADR-062-native-하위-에이전트의-사용량과-금액은-재조회-작업-행에-적어-합계에-더한다.md)
