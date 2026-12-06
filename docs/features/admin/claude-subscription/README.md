# Claude 구독으로 에이전트 돌리기

상태: 일부 구현

사용자가 대화에서 모델 범주(Claude, OpenAI 등)와 단계를 고르고, 관리자가 범주마다 단계별 모델을 정하며, Claude 범주는 사용자가 넣은 자기 Claude Pro·Max 구독 토큰으로 도는 기능이다. 합의한 변경과 단계는 [스펙](spec.md), 구조는 [설계](design.md), 장기 결정은 [ADR-20261201 / personal-subscription](../../../adr/ADR-20261201-personal-subscription.md) 이 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `backend/core/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialReflector.java`, `hermes/plugins/dashboard-profile-api/model_provider_credentials.py`, `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelTierService.java`, `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelCategoryAvailability.java`, `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/ModelCategoryChoices.java`, `web/src/components/chat/model-picker.tsx`, `backend/admin/src/main/java/com/bifos/assistant/admin/model/application/GroupModelSettingService.java`, `hermes/plugins/dashboard-profile-api/model_providers.py`, `backend/core/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialService.java`, `web/src/components/settings/ai-subscription-settings.tsx`, `backend/core/src/main/java/com/bifos/assistant/chat/modelchoice/application/PersonalRunFailures.java`, `backend/core/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialFailures.java`, `backend/core/src/main/java/com/bifos/assistant/subscription/application/ProviderCredentialExpiryNotice.java`, `backend/core/src/main/java/com/bifos/assistant/usage/pricing/application/CostEstimator.java`

## 요구

관리자의 "모델" 화면이 범주마다 단계표를 정하고, 입력창과 실행이 범주를 다룬다. 사용자는 설정 "AI 구독" 에서 토큰을 넣고, Control Plane 이 그 토큰을 그 사용자의 비공개 에이전트 profile 에 쓴다. 기본은 꺼짐이라 관리자가 개인 구독 범주를 켜기 전에는 모든 대화가 그룹이 함께 쓰는 AI 계정으로 돈다.

- 지금 단계표가 공용 범주다. 관리자가 그 이름을 정하고, 정하지 않았으면 화면이 채운 첫 칸의 provider 표시 이름이나 「기본 모델」 을 채워 둔다.
- Hermes 묶음의 provider 선언(`hermes/model-providers/`)마다 개인 구독 범주가 하나 있다. 처음 선언은 「Claude」 다. 관리자는 그 범주를 켜고 단계마다 선언의 모델과 강도를 고른다. 기본은 꺼짐이다.
- Claude 선언의 모델은 별칭이 아니라 버전 붙은 id 와 이름이다(예: `claude-opus-5-5` 와 "Opus 5.5"). 별칭은 플러그인이 바뀌면 가리키는 모델이 조용히 바뀌어서 쓰지 않는다. 가격은 그 id 로 찾고 실행 기록의 모델에도 id 가 남는다. 옛 설정에 저장된 `opus`, `sonnet`, `haiku` 는 읽을 때 새 id 로 바꾸고 다음 저장 때 굳는다.
- 선언을 읽지 못했거나 Hermes 에 그 provider 플러그인의 원본이 없으면 켜지 못하고 화면이 까닭을 보인다.
- 공용 범주의 그룹 목록에서는 선언의 provider 를 뺀다. 개인 구독 범주가 켜진 동안 공용 단계가 그 토큰을 읽는 provider 를 가리키면 그 단계 옆에 안내가 보인다.

### 토큰 넣기

- 설정 "AI 구독" 은 관리자가 켠 개인 구독 범주마다 토큰을 넣고 바꾸고 지운다. 켠 범주가 없고 남은 토큰도 없으면 설정 줄이 없고, 주소로 들어오면 "지금 넣을 수 있는 AI 구독이 없어요" 만 보인다.
- 토큰 만드는 방법과 늘 보이는 안내(한도를 함께 쓴다, 초과 사용을 꺼 둔다)는 선언의 `credential.guide` 그대로다.
- 넣을 때 선언의 형식 정규식만 확인한다. 맞지 않으면 칸 아래에 형식 안내가 보인다. KEK 나 그 사용자의 데이터 key 를 쓸 수 없으면 "지금은 토큰을 저장할 수 없어요" 이고 저장하지 않는다.
- 저장하면 "입력됨", 앞 네 글자, 넣은 날만 보인다. 토큰은 주인의 데이터 key 로 감싸 `app_user.provider_credentials` 에 두고 원문은 다시 보이지 않는다.
- 관리자가 범주를 끈 동안 남은 토큰은 지우기만 된다.
- 지우면 항목이 "지우는 중" 이 되고 암호문을 바로 비운다. 그 에이전트에 도는 실행이 없는 profile 부터 사본을 지우고, 모두 지우면 항목이 사라진다. 그 사이 다시 넣으면 "입력됨" 으로 돌아가고 지우지 않는다.
- 사용자를 정리하면 그 사용자의 에이전트 profile 마다 사본을 지운 뒤 칸을 비운다. 지우지 못하면 정리가 다음 차례에 다시 한다.

### profile 에 쓰기

- 넣거나 바꾸면 그 사용자가 주인인 비공개 에이전트 profile 마다 바로 쓴다. Control Plane 이 뜰 때와 10분마다 모든 에이전트를 다시 맞춘다. 공개 에이전트, 주인의 항목이 없는 에이전트에는 지우기만 보낸다. 실패한 profile 은 다음 맞추기가 다시 한다. 판정은 `ProviderCredentialReflector` 가 에이전트마다 메모리 잠금 안에서 한다.
- 대시보드 plugin(`PUT /api/model-provider-credentials`)이 provider 플러그인 폴더, 그 설정(초과 사용 알림 notify, 여유 비율 95, profile 아래 로그인 폴더), 선언 모델마다 사진 지원 표시, 토큰 env 줄을 한 번에 쓴다. notify 는 사용량 조회 실패와 여유 비율로 요청을 거절하지 않고, Claude Code 가 초과 사용 중이라고 알리면 그 창에 경고 로그 하나만 남긴다. 여유 비율 값은 선언에 남기지만 notify 에서는 적용되지 않는다. 플러그인 폴더, 렌더된 설정, 토큰 줄, 표식이 이미 같으면 쓰지 않는다. 설정과 표식에 pluginSettings 가 들어 있어 토큰과 번호가 같아도 설정이 다르면 다시 쓴다. 관리 표식이 없는 profile 이라 거절되는 것처럼 대시보드 plugin 이 오류로 답하면 Control Plane 은 에이전트, provider, 오류 코드를 경고 로그로 남긴다. profile 기본 provider 가 토큰을 읽는 provider 이거나 Hermes 의 사진 판정이 원본 전달이 아니면 쓰지 않고 거절하고, Control Plane 은 도는 실행이 없을 때 그 profile 의 사본을 지운다.
- 쓴 뒤 그 profile 의 모델 목록을 한 번 다시 읽어, 목록에 provider 가 인증됨으로 보이면 그 대화들에 개인 구독 범주가 보인다.
- 새 비공개 에이전트에는 생성이 커밋된 직후 토큰을 쓴다. 사본이 있을 수 있는 비공개 에이전트를 공개할 때는 실행이 끝난 뒤 다시 요청해야 한다. 실행 중이 아니면 사본을 지우고 변경한다. 관리형이 아닌 비공개 에이전트를 지울 때도 사본을 먼저 거둔다.
- 사본을 지운 뒤 다른 설정 조건에 걸려 변경이 실패할 수 있다. 에이전트가 비공개로 남으면 다음 맞추기 주기가 사본을 다시 쓴다.
- CI 는 Hermes 파일이 바뀐 PR 과 하루 4번 도는 정기 실행에서 고정 Hermes 와 provider 플러그인을 띄워 로그인 격리, 한도에 가까워도 요청을 보내는 것, 사진 원본 전달을 확인한다. 가짜 Claude Code CLI 에 도착한 요청과 로컬 외부 API 대역에 들어온 요청을 각각 센다. 보조 호출의 제목과 압축에 Claude 클라이언트가 만들어지는지도 확인한다. 한도, 결제, 인증, 쓸 수 없음의 실제 실패 글이 선언 패턴대로 나뉘고 그동안 외부 요청이 없는지, 하위 에이전트가 부모 provider 를 이어받는지, 토큰을 쓴 profile 의 공용 보조 호출이 Anthropic 을 부르지 않는지도 본다. 실패 글과 넘김 규칙의 근거는 [Hermes 계약](../../../../hermes/docs/contract/upgrade.md) 의 "보조 호출과 하위 에이전트의 provider" 다.

### 범주 고르기와 실행

- 개인 구독 범주는 관리자가 켜고 단계를 하나 이상 채웠고, 선언이 지금 Hermes 에 있고, 요청자의 비공개 에이전트이고, 요청자의 토큰 항목이 있고, 그 profile 의 모델 목록에 선언의 provider 가 인증됨으로 있을 때만 쓸 수 있다. 판정은 `ModelCategoryAvailability` 한 곳이고 목록과 실행이 함께 부른다. 토큰 항목은 port(`PersonalCredentials`)로 읽는다.
- 그 대화에서 쓸 수 있는 범주가 둘 이상이면 입력창이 범주를 먼저 고르게 하고, 닫힌 단추에 범주 이름과 칸 이름을 함께 보인다. 하나면 지금처럼 칸만 보인다.
- 고른 범주와 칸은 한 쌍으로 대화(`conversation.model_category`)와 사용자 기본(`app_user.model_default_category`)에 남는다. 범주를 바꾸면 고른 칸을 이어 쓰고, 바꾼 범주에서 비었으면 그 범주의 기본 칸을 저장한다. 공용 범주가 모두 비었으면 칸을 비운다. 범주 없이 온 옛 요청은 범주를 그대로 두고 칸만 바꾼다.
- 대화가 고른 범주를 토큰이 없어 쓸 수 없게 되면 그 대화의 목록에만 "(쓸 수 없음)" 을 붙여 고른 상태로 남고 다시 고를 수 없다. 그 대화의 실행은 Hermes 를 부르지 않고 `MODEL_CATEGORY_UNAVAILABLE` 로 실패한다. 선언을 한 번도 읽지 못했으면 `MODEL_PROVIDER_UNREADABLE` 이다. 관리자가 끄거나 에이전트가 공개로 바뀌면 공용 범주로 돌고 저장된 값은 그대로다. 사용자 기본에서 온 범주를 쓸 수 없으면 공용 범주로 시작한다.
- 개인 구독 범주는 선언의 provider 와 그 범주 단계의 모델로 돈다. 고른 칸이 비었으면 그 범주의 기본 칸이다. 실행을 시작할 때 에이전트 잠금 안에서 자격을 다시 읽고 실행 줄을 만든다. 자격을 확인하는 조회는 잠금 안에서 할 수 있다. 사진 판정과 실행 제출은 잠금을 푼 뒤에 한다.
- 개인 구독 실행에 사진을 붙일 때는 현재 profile 설정에서 Hermes 의 입력 모드와 모델 지원이 모두 사진 원본 전달을 허용해야 한다. 어느 하나라도 허용하지 않거나 판정을 받을 수 없으면 실행은 실패하고 "이 대화에서는 지금 사진을 보낼 수 없어요."라는 안내를 남긴다.
- 공용 모델이 개인 구독 토큰을 읽을 수 있고, 비공개 에이전트의 주인에게 그 토큰 항목이 남아 있으면 `MODEL_HIDDEN` 으로 실패한다. 관리자가 범주를 끄거나 사용자가 토큰을 지우는 중에도 같다.
- 기동 뒤 선언을 한 번도 읽지 못했으면 토큰 항목이 남은 비공개 에이전트의 공용 실행도 실패한다. 선언을 받은 뒤 실행에 쓸 provider 가 토큰을 읽는지 확인할 수 있다.
- 사용자가 보낸 turn 과 다시 만들기, 사람이 연 트리의 결과를 전하는 turn 만 대화의 범주를 읽는다. 예약 작업, 아침 브리핑, 먼저 살펴보기의 turn, 대화 밖 요약, 추천 질문, 품질 평가는 공용 범주다. 품질 평가가 모델을 고정했으면 범주 없이 그 모델로 돈다([에이전트 품질](../agent-quality/README.md) 의 "모델을 고정한 평가와 무료 모델 파일럿"). 맡긴 실행은 부모 실행의 provider 로 부모의 범주를 찾아 따르고, 맡은 에이전트에서 쓸 수 없으면 공용 범주다.

### 실패와 알림

- 개인 구독 범주로 돈 실행이 실패하면 선언의 `failures` 패턴으로 Hermes 실패 글을 나누고 대화에 그 종류의 안내 줄을 남긴다. 다시 시도하거나 다른 범주로 돌리지 않는다. 맞는 패턴이 없으면 일반 실패 그대로다. 맡긴 실행은 알림 줄 없이 아래 토큰 상태와 관리자 알림만 같다.
- 한도는 재설정 시각을 서비스 시간대로 보인다. 결제와 과부하는 안내만 한다.
- 인증 실패는 실행이 시작할 때 들었던 "profile 에 반영됐다고 확인한 토큰 번호" 가 지금 항목과 같고, 그 자리에서 다시 써 본 결과 같은 값이 이미 있을 때만 토큰을 "거절됨"("다시 넣어 주세요")으로 바꾸고 주인에게 알림 하나를 남긴다. 다시 넣기 전까지 알림은 하나다. 사본은 지우지 않는다.
- 쓸 수 없음(provider 플러그인이 profile 에 토큰이 없다며 거절한 로그인 격리 글)은 다시 써 본다. 고쳐지면 알리지 않고 대화에 "한 번 더 보내 주세요" 를 붙인다. 고쳐지지 않으면 그 그룹 관리자에게 읽지 않은 알림 하나만 남기고, 관리자에게 알림이 있을 때만 대화에 "관리자에게 알렸어요" 를 붙인다.
- Hermes 공통 글 "couldn't connect to the AI model service" 는 실행 파일 없음, 플러그인 없음, 그 밖의 로그인 문제가 모두 같은 글이라 원인을 가리지 못한다. 다시 쓰거나 관리자에게 알리지 않고, 계속되면 관리자에게 알려 달라는 안내만 한다.
- 하루 한 번 넣은 날로부터 335일(선언의 수명에서 미리 알릴 일수를 뺀 날)이 지난 "입력됨" 토큰의 주인에게 미리 알림 하나를 남긴다. 관리자가 범주를 끈 동안과 거절됨 토큰은 건너뛴다.
- 알림을 누르면 주인은 설정 "AI 구독", 관리자는 관리자 "모델" 로 간다.

### 실행 기록과 비용

- 실행의 provider 가 개인 구독 선언의 provider 면 에이전트의 비용 방식과 상관없이 실제 청구액을 비우고 구독 환산 금액만 적는다. 가격은 선언의 가격 이름과 꼬리(긴 맥락 표시)를 뗀 모델로 찾는다.
- 실행 목록과 트리, 사용량 내역의 모델 축은 그 provider 를 선언의 이름(예: "Claude 구독")으로 보인다.

모델을 정하는 나머지 동작은 [모델과 사용량](../model-usage/README.md) 의 「모델 선택」, AI 계정을 함께 쓰는 결정은 [ADR-002](../../../../backend/docs/adr/ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md) 가 갖는다.
