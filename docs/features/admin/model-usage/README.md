# 모델과 사용량

상태: 구현됨

대화마다 모델과 단계를 고르고, 실행이 쓴 토큰과 사용량을 기록해 보이는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/model/`, `backend/core/src/main/java/com/bifos/assistant/usage/`, `backend/core/src/main/java/com/bifos/assistant/chat/**/Model*`, `web/src/components/usage/`, `web/src/app/admin/usage/`, `web/src/lib/usage-api.ts`, `web/packages/shared/src/lib/provider-label.ts`, `web/src/components/chat/model-picker.tsx`, `web/packages/admin/src/components/admin/group-tier-settings.tsx`, `web/src/components/chat/use-composer-model.ts`, `web/src/components/chat/use-model-tiers.ts`, `web/src/components/chat/shared-quota-notice.tsx`, `web/src/lib/chat-api.ts`

관리자가 그룹의 다섯 칸(Instant, Medium, High, Extra High, Pro)마다 모델과 강도를 정하고, 사용자는 입력창에서 칸 하나만 고른다. 실행 줄에는 고른 단계, 실제로 돈 모델, 토큰, 금액, 네 시각이 남고, 금액과 모델과 토큰은 관리자 영역에만 보인다.
칸 고르기와 해석, 숨김, 목록 대조, 하위 에이전트 사용량, 합계와 사용량 화면은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

## 정한 규칙

금액의 뜻.

- **구독으로 돌아도 금액을 보인다**: 같은 양을 API 로 썼다면 얼마였을지 모든 실행에 적는다. 구독료가 쓴 만큼에 견줘 비싼지 토큰 수로는 알 수 없다(2026-09-17).
- **환산액과 실제 청구액을 나눈다**: 두 칸에 따로 적고, 구독으로 돈 실행은 실제 청구액을 비운다. 두 값이 섞이면 모델을 바꿀지 잘못 판단한다(2026-09-17).
- **모르는 금액은 0 으로 채우지 않는다**: 사용량이나 가격을 모르면 비운다. 0 은 공짜라는 뜻으로 읽힌다(2026-09-17).
- **실제 청구액의 합계는 0 일 수 있다**: 한 줄의 빈칸은 모른다는 뜻이고, 합계의 0 은 더 나간 돈이 없다는 뜻이다. 오해하지 않게 구독으로 돈 실행 수를 곁에 적는다(2026-09-17).
- **실패하거나 중지한 실행도 센다**: 토큰을 이미 썼으므로 금액을 알면 합계에 넣는다. 아직 도는 실행은 뺀다(2026-09-17).
- **합계에서 빠진 수를 밝힌다**: 금액을 모르는 실행이 몇 건인지 함께 보인다. 합계가 실제보다 작을 수 있음을 알아야 한다(2026-09-17).
- **자식의 토큰은 부모 줄에 더해 저장하지 않는다**: 실행마다 보고된 값을 그대로 두고 조회할 때 더한다. 저장한 값이 Hermes 의 보고와 달라지면 어느 쪽이 맞는지 되짚을 수 없다(2026-09-17).

모델과 단계.

- **단계는 다섯이다**: `Instant`, `Medium`, `High`, `Extra High`, `Pro` 이고 이 순서다. ChatGPT 의 이름과 차례를 그대로 써서 다른 서비스에서 쓰던 말과 같게 한다(사용자 결정 2026-11-01).
- **비운 단계는 보이지 않는다**: 관리자가 모델을 정한 단계만 고를 수 있다(사용자 결정 2026-11-01).
- **단계표와 숨김은 설치 전체에 하나다**: 관리자가 바꾸면 그룹이 다른 사용자에게도 같이 쓰인다. 같은 단계가 사용자마다 다른 모델로 돌지 않게 한다(2026-12-27).
- **고른 단계는 다음 새 대화에도 남는다**: 고른 적이 없으면 관리자가 정한 기본 단계로 시작한다. 서버가 단계를 알아서 바꾸지 않는다(2026-11-01).
- **단계마다 모델 이름과 강도를 모두에게 보인다**: 역할과 상관없다. 단계 이름만으로는 자기 대화가 어떤 모델로 도는지 알 수 없다(사용자 결정 2026-11-19).
- **모델은 읽기 쉬운 이름으로 보인다**: 이름을 만들 수 없으면 저장된 이름을 보인다. 강도는 관리자가 정한 값 그대로다(사용자 결정 2026-12-23).
- **provider 는 보이지 않는다**: 화면이 그리지 않는 값이라 `MEMBER` 역할의 응답에서도 뺀다(2026-11-19).
- **고르는 모양은 세로 목록이다**: 휴대폰의 가로 슬라이더에는 모델 이름이 들어가지 않고, 고르기 전에 견줄 수도 없다(2026-11-19).
- **숨긴 모델은 어디서도 돌지 않는다**: 고르는 목록, 설정 저장, 실행 직전에 모두 막고 `MODEL_HIDDEN` 으로 거절한다. 목록에서만 가리면 전에 저장한 선택으로 돌 수 있다(2026-12-04).
- **다른 모델로 바꿔 돌리지 않는다**: 고른 모델과 실제로 돈 모델이 달라지면 사용자가 알 수 없다(2026-12-04).

추론 강도.

- **지원을 모르면 모른다고 둔다**: Hermes 가 알려 주지 않은 값은 `UNKNOWN` 이다. 참이나 거짓으로 채우면 짐작이 확인한 사실처럼 보인다(2026-10-02).
- **비워 둔 것과 끈 것은 다르다**: 비우면 보내지 않고 모델의 기본값으로 돈다. `none` 은 추론을 끄라는 뜻이다(2026-10-02).
- **단계표는 `none` 과 `minimal` 을 받지 않는다**: 여러 에이전트가 함께 쓰는 단계라 끄기를 모두 지원하는지 확인할 수 없다(2026-10-02).
- **provider 마다의 지원표를 우리가 만들지 않는다**: 모델이 받지 않는 강도는 Hermes 가 가까운 값으로 맞춘다. 표를 따로 두면 Hermes 버전을 올릴 때마다 어긋난다(2026-10-02).

## 처음 볼 곳

- 칸 해석: `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java`
- 모델 목록과 그룹 목록: `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelOptionsService.java`, `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/GroupModelCatalogService.java`
- 하위 에이전트 사용량: `backend/core/src/main/java/com/bifos/assistant/usage/subagent/application/SubagentUsageReconciler.java`
- 화면: `web/src/components/chat/model-picker.tsx`, `web/src/components/usage/`
- 결정: 모델을 정하는 곳은 [ADR-20261101 / model-setting](../../../adr/ADR-20261101-model-setting.md), 금액 정산은 [ADR-20261224 / cost-settlement](../../../../backend/docs/adr/ADR-20261224-cost-settlement.md), 하위 에이전트의 사용량은 [ADR-062](../../../../backend/docs/adr/ADR-062-native-하위-에이전트의-사용량과-금액은-재조회-작업-행에-적어-합계에-더한다.md)
