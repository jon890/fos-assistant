## ADR-20261204 / group-model-visibility: 그룹의 모델 숨김을 목록과 실행에 함께 적용한다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `domain-policy`
- 이전 기록: [ADR-054](archive/ADR-054-에이전트-기본-모델과-모델-숨김은-control-plane-db-가-갖는다.md)

### 결정

그룹 관리자가 provider 전체나 특정 모델을 숨길 수 있다. 숨김은 그룹 모델 설정에 저장하고, 선택 목록과 모델 설정 검증, 실행 직전 판정에 적용한다. 모델 목록은 profile마다 기본 10분간 보관한다. 보관 기간은 `assistant.chat.model-options-ttl` 로 정한다. 실행할 모델이 숨겨져 있으면 `MODEL_HIDDEN` 으로 거절한다. profile 기본 모델로 보내는 실행에도 같은 규칙을 적용한다. 그룹과 사용자, 대화가 실행할 모델을 고르는 순서는 [그룹 모델 설정 ADR](../../../docs/adr/ADR-20261101-model-setting.md)을 따른다.

### 이유와 결과

선택 목록에서만 가리면 이미 저장한 선택이나 profile 기본 모델로 숨긴 모델이 실행될 수 있다. 다른 모델로 자동 변경하면 사용자가 고른 모델과 실제 실행이 달라진다. 이미 고른 모델을 그룹 관리자가 숨겼다면, 다음 실행 전에 허용된 선택이 필요하다.

[숨김 설정과 판정](../../core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelVisibilityService.java)과 [실행 직전 검증](../../core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java)이 현재 코드다.
