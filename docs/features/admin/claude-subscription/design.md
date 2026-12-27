# Claude 구독과 모델 범주·단계 고르기 기술 설계

스펙: [`spec.md`](spec.md). 이 설계는 스펙의 PR1 부터 PR5 까지 전체를 다룬다. 후속 PR 은 이 문서를 다시 쓰고, 영향받는 결정만 고친다.

코드 대조 기준은 2026-12-01 의 main(`c1edc49ad`)과 Hermes v0.23.2 소스(`hermes/tests/hermes_contract.py` 의 `HERMES_VERSION`)다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 개인 구독 범주는 모델 설정 JSON 의 `personal` 칸에 켜짐과 단계표가 있을 때만 생긴다. 칸이 없는 설정(지금 모든 그룹)은 공용 범주 하나라 응답과 실행이 지금과 같다. 켜기 저장은 대시보드 plugin 의 provider 선언 조회가 그 선언을 「설치할 수 있음」 으로 답할 때만 받는다. 아래 「provider 선언」 과 「모델 설정 JSON」 |
| REQ16 | `ModelSettingStore` 가 v1 JSON 을 읽으면 공용 범주 하나로 옮긴 v2 로 본다. 공용 범주 이름은 저장 전에는 비어 있고, 화면이 채운 첫 칸의 provider 표시 이름이나 「기본 모델」 을 보인다. 개인 구독 범주의 모델 검증은 Hermes 그룹 목록이 아니라 설치된 Claude Code 에서 읽은 목록과 관리자가 이름으로 추가한 모델로 한다. 관리자 검사는 지금 `saveGroup` 과 같다 |
| REQ14 | 단계 목록 응답(`GET /api/v1/chat/model-tiers`)에 그 대화에서 쓸 수 있는 범주 목록과 범주마다의 단계를 더한다. 고르기 경로(`PUT /conversations/{id}/model-tier`)가 범주를 받고, 범주를 바꾸면 그 자리에서 이어 쓸 단계를 정해 대화와 사용자 기본에 한 트랜잭션으로 저장한다. 「아래 범주 고르기」 |
| REQ5 | `ModelTierService` 의 해석이 단계 대신 (범주, 단계) 짝을 정하고 그 범주의 단계표로 provider 와 모델을 만든다. 공용 범주는 지금 코드 경로 그대로이고, 개인 구독 범주만 빈 단계를 그 범주의 기본 단계로 바꾼다 |
| REQ17 | 범주를 쓸 수 있는지는 「범주를 쓸 수 있는 조건」 표 하나로 정하고, 목록과 실행이 같은 판정을 부른다. 토큰을 지운 대화는 Hermes 를 부르기 전에 실행 줄을 실패로 남긴다. 관리자가 끈 범주는 해석에서 그룹 기본 범주로 바꾸고 저장된 값은 건드리지 않는다 |
| REQ18 | 실행 종류별 범주는 "실행 종류별 범주" 의 표와 같다. `ModelTierService` 가 해석을 맡는다. 사람 없는 실행은 `resolveAutomatic`(추천 질문과 품질 평가 채점은 `ownerDetachedChoice`), 맡긴 실행은 `resolveDelegated`, 판단은 `judgeChoice` 다 |
| REQ19 | provider 선언이 provider 플러그인 설정(초과 사용 알림 notify, 여유 비율 95)을 갖고, 대시보드 plugin 이 토큰을 쓸 때 그 profile 의 provider 플러그인 설정으로 쓴다. notify 는 사용량 조회 실패와 여유 비율로 요청을 거절하지 않는다. 여유 비율 값은 선언에 남기지만 적용되지 않는다. 고정 Hermes 와 고정 provider 플러그인, 가짜 Claude Code CLI 로 도는 실측 검사가 지킨다 |
| REQ20 | v0.23.2 의 보조 호출 넘김은 profile 의 기본 provider 가 정해져 있고 `fallback_providers` 와 보조 호출의 `fallback_chain` 이 비어 있으면 다른 provider 를 찾지 않는다. 지금 profile 틀이 이 조건이다. 틀의 그 값을 계약 검사로 고정하고, 토큰을 읽을 수 있는 profile 의 공용 실행에서 Anthropic 직접 호출을 막고, 실측 검사로 확인한다. 「보조 호출과 하위 에이전트」 |
| REQ2 | 설정에 "AI 구독" 화면을 더한다. 저장 경로가 선언의 형식 정규식만 검사한다. 관리자가 켜지 않았고 남은 토큰도 없으면 목록이 비고 설정 줄을 그리지 않으며, 넣기는 `SUBSCRIPTION_NOT_OFFERED` 로 거절한다. 끈 동안 토큰이 남았으면 지우기만 받는다. 화면 안내 문구는 선언의 `credential.guide` 가 갖는다 |
| REQ3 | `app_user.provider_credentials` JSON 칸에 주인의 데이터 key 로 감싼 암호문을 둔다. `OwnedTextCipher.seal` 이 빈 값이거나 예외면 저장하지 않는다. 「토큰 보관」 |
| REQ4 | 저장한 뒤 그 사용자의 비공개 에이전트 profile 마다 대시보드 plugin 의 새 경로로 provider 플러그인 설치, provider 플러그인 설정, 토큰 줄을 한 번에 쓴다. 그 대화에 범주가 보이는지는 그 profile 의 모델 목록에서 provider 가 인증됨인지로 정한다 |
| REQ6 | 로그인 격리 설정은 운영이 켠다(스펙 DECISION35). Control Plane 쪽은 토큰이 없는 profile 에 플러그인을 남기지 않는 지우기와, 공용 목록에서 개인 구독 provider(`hermesProvider`)를 빼는 것만 한다. 실측 검사는 플러그인을 지운 뒤 모델 목록에서 빠지는 경우와, 지우기 전에 플러그인이 남아 있어도 실행을 거절하는 경우를 각각 확인한다. Hermes 는 실행 파일이 있으면 남은 플러그인을 인증됨으로 표시할 수 있다 |
| REQ7 | provider 선언의 실패 패턴이 Hermes 실패 글을 종류(한도, 인증, 결제, 과부하, 쓸 수 없음)로 나누고 종류마다 안내 문구를 준다. Control Plane 은 종류에 따른 동작(토큰 상태, 알림)만 갖는다. 다시 시도하지 않는다 |
| REQ8 | 인증 종류의 실패는 토큰 항목을 「거절됨」 으로 바꾸고 알림 하나를 남긴다. 바꾸기 전에 그 profile 에 토큰을 다시 맞춰 보고, 줄이 어긋나 있었으면 거절로 보지 않는다. 새 토큰을 넣으면 쓴 profile 모두에 바로 쓴다 |
| REQ9 | 하루 한 번 도는 점검이 넣은 날로부터 335일이 지난 항목에 알림 하나를 남기고 항목에 보낸 시각을 적는다. 범주가 꺼졌으면 건너뛴다 |
| REQ10 | 실행 기록은 지금처럼 Hermes `runtime` 의 provider 와 모델을 적는다. 비용은 provider 가 개인 구독 선언의 provider 면 에이전트의 비용 방식과 상관없이 구독 환산으로 적고, 가격 찾기는 선언의 별칭과 모델 이름 정리 규칙으로 한다. 화면 이름은 응답의 `providerLabel` 로 보낸다 |
| REQ11 | 토큰 지우기는 항목을 「지우는 중」 으로 바꾸고 암호문을 바로 비운다. 지우기 반영은 그 에이전트에 `RUNNING` 실행 줄이 없는 틈에 profile 마다 보내고, 모두 지우면 항목을 지운다. 공개 전환과 주인 변경(사용자 경로와 관리자 경로 모두)은 그 에이전트에 도는 실행이 없을 때만 받고, 받으면 그 profile 에서 먼저 지운 뒤 바꾼다. 맞추기 주기가 자격 없는 profile 의 남은 토큰도 지운다 |
| REQ12 | Control Plane 이 뜰 때와 10분 주기로 그룹의 에이전트마다 있어야 할 상태(주인의 토큰이 있음, 없음)를 정해 「맞추기」 나 지우기를 보낸다. plugin 이 파일의 값과 다를 때만 쓰고 바꿨는지 답한다 |
| REQ13 | 사용자 정리에 참여자를 하나 더한다. PR3 의 참여자는 칸만 비우고 PR4 가 profile 사본 지우기를 더한다. 지우기 전에 그 사용자의 토큰을 쓴 profile 모두에서 토큰 줄과 플러그인을 지운다. 사용자 줄이 지워지며 JSON 칸도 함께 사라지고, 데이터 key 를 지우므로 남은 백업의 암호문도 풀리지 않는다 |
| REQ15 | 운영 파일럿이다. 이 설계는 확인할 항목만 「검증 전략」 에 둔다 |

실행 종류마다 어느 범주로 도는지는 아래 "실행 종류별 범주" 가 갖는다.

## 책임과 경계

Control Plane 은 provider 이름을 모르는 두 장치만 갖는다. 범주 단계표로 실행을 보내는 장치와, 사용자 비밀값을 암호화해 두고 그 사용자의 비공개 profile 에 넣는 장치다(스펙 DECISION4).
Claude 에만 해당하는 값은 모두 provider 선언에서 온다. 코드에 `claude` 라는 낱말을 분기 조건으로 두지 않는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart LR
  user[사용자 화면]:::web --> cp[Control Plane]:::cp
  admin[관리자 「모델」 화면]:::web --> cp
  cp -->|선언 읽기, 토큰 맞추기, 지우기| dash[대시보드 plugin]:::hermes
  dash -->|선언 파일| decl[(provider 선언)]:::hermes
  dash -->|.env 토큰 줄, provider 플러그인 설정과 폴더| prof[(비공개 profile)]:::hermes
  cp -->|실행: provider, model| gw[Hermes gateway]:::hermes
  gw --> plug[provider 플러그인]:::ext --> cli[Claude Code CLI]:::ext
  cp -->|암호문| db[(app_user.provider_credentials)]:::cp
  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef ext fill:#fce7f3,stroke:#be185d
```

| 자리 | 맡는 것 |
| --- | --- |
| `hermes/model-providers/<선언 id>/provider.json` (새 자리) | provider 선언. 이 저장소가 갖고 Hermes 이미지 묶음이 함께 넣는다. 칸은 아래 「provider 선언」 |
| `hermes/plugins/dashboard-profile-api/` 의 새 모듈 | 선언 조회 경로와 토큰 맞추기, 지우기 경로. 선언이 말한 env 이름과 provider 플러그인 설정 key 만 쓰고, 플러그인 폴더는 운영이 둔 고정 원본에서 그 profile 아래로 복사한다 |
| `hermes.application.port`, `hermes.infra` (backend) | 대시보드 plugin 새 경로 셋을 부르는 port 와 클라이언트. 선언 record 도 여기 둔다 |
| `model` 아래 새 하위 패키지 `model.provider` (backend) | 선언 목록의 캐시. 마지막으로 읽은 목록을 들고 있다. `usage`, `chat`, 새 `subscription` 이 모두 이 아래층을 읽는다 |
| `chat.modelchoice` (backend) | 범주와 단계 해석, 범주를 쓸 수 있는지 판정, 모델 설정 JSON v2. 지금 `ModelTierService` 를 넓히고 판정은 새 클래스 하나로 뺀다. 토큰 상태는 이 패키지가 정의한 조회 port 로 읽는다 |
| 새 최상위 패키지 `subscription` (backend) | 토큰 항목의 저장, 상태, 맞추기와 지우기 반영, 만료 점검, 실패 분류 뒤의 동작, 정리 참여자. `chat` 의 조회 port 와 `agent` 의 공개 전환 port, `user` 의 정리 port 를 구현한다 |
| `usage.pricing` (backend) | 별칭 표에 선언의 별칭을 더하고, 개인 구독 provider 의 비용 방식을 구독으로 정하는 판정 하나 |
| `web/src/components/chat/model-picker.tsx` | 범주 단계와 단계 목록. 범주가 하나면 지금 그대로 |
| `web/src/components/admin/` 의 모델 화면 | 범주마다 단계표와 공용 범주 이름, 개인 구독 범주 켜기 |
| `web/src/app/settings/ai-subscription/` (새 화면) | 토큰 넣기, 바꾸기, 지우기, 상태와 안내 |

층 순서(`TopLevelPackageOrder` 의 `ORDER`)를 지킨다. `subscription` 은 `mcp` 와 `connector` 사이에 둔다. 아래층의 `user`(사용자 줄, `UserPurgeParticipant` 구현), `notification`, `agent`, `usage`, `chat`(`ModelSettingStore`)을 부른다.
아래층이 이 패키지를 부를 일은 모두 port 로 뒤집는다(지금 `AgentConnectorBindings` 와 같은 꼴). port 는 둘이다.

| port 를 두는 곳 | 부르는 쪽 | 하는 일 |
| --- | --- | --- |
| `chat.modelchoice.application.port` | 범주 판정, `ChatTurnRunner`, `orchestration` 의 `AgentRunner`(`chat` 보다 위층이라 같은 port 를 쓴다) | 토큰 상태 조회, 실패 분류 뒤의 동작(다시 맞추기, 거절 표시, 관리자 알림) |
| `agent.application.port` | `AgentLifecycleService`, `admin` 의 `AgentAdminService` | 새 비공개 에이전트를 만든 뒤 쓰기, 공개 전환과 주인 변경 전의 확인과 지우기, 관리형이 아닌 에이전트를 지우기 전의 지우기 |

선언은 `model.provider` 가 갖고 `subscription` 과 `chat`, `usage` 가 함께 읽는다.
새 서비스나 새 프로세스는 없다. 대시보드 plugin 이 이미 profile `.env` 를 쓰는 유일한 자리라 그 자리를 넓힌다.

## 인터페이스와 데이터

### provider 선언

이 저장소의 `hermes/model-providers/<선언 id>/provider.json` 이다. 선언 id 가 범주 id 이고 대화와 사용자 기본에 저장되는 값이다. 처음 선언은 `claude-subscription` 하나다.

| 칸 | 뜻 |
| --- | --- |
| `id`, `version` | 선언 id 와 형식 버전 |
| `categoryName`, `providerLabel` | 범주 이름(「Claude」)과 실행 기록의 provider 이름(「Claude 구독」) |
| `hermesProvider` | 실행 요청의 `provider` 에 넣는 Hermes provider 이름 |
| `plugin` | 운영이 둔 고정 원본 안의 플러그인 폴더 이름. 설치 자리는 profile 의 `plugins/model-providers/<이름>/` 다 |
| `credential.env`, `credential.pattern` | 토큰을 쓸 env 이름과 형식 정규식. 넣을 때 확인은 이 정규식뿐이다(스펙 DECISION9) |
| `credential.lifetimeDays`, `credential.noticeBeforeDays` | 365 와 30. 만료 미리 알림의 날짜 계산에 쓴다 |
| `credential.guide.howTo`, `credential.guide.notices` | "AI 구독" 화면이 그대로 보이는 토큰 만드는 방법과 늘 보이는 안내(한도를 함께 쓴다, 초과 사용을 꺼 둔다). Control Plane 과 웹이 서비스 이름을 모르게 선언이 갖는다(2026-12-02 개정, PR3) |
| `pluginSettings` | 토큰을 쓸 때 함께 쓸 provider 플러그인 설정. 초과 사용 알림, 여유 비율 95, 로그인 폴더를 profile 아래로 두는 값이 여기 있다. 대시보드 plugin 은 읽은 목록과 단계가 쓰는 모델마다 profile `config.yaml` 의 `providers.<hermesProvider>.models.<모델>.supports_vision: true` 도 함께 쓰고 지운다(아래 "보조 호출과 하위 에이전트" 의 사진 입력). 고정 플러그인(`claude-subscription-directsdk`)은 profile `config.yaml` 의 `plugins.entries.<hermesProvider>.settings` 에서 읽으므로 그 자리에 쓴다. 값은 `extra_usage: notify`, `extra_usage_reserve_percent: "95"`, `claude_config_dir` 이고, 값 안의 `{profileHome}` 은 대시보드 plugin 이 그 profile 디렉터리로 바꾼다. notify 는 요청 전에 사용량을 조회하지 않고 여유 비율을 적용하지 않는다. 여유 비율은 ask 와 stop 에서만 요청을 막으므로 값은 남겨 둔다(2026-12-03 에 stop 으로 두고, 2026-12-05 에 notify 로 바꿈. 스펙 DECISION39) |
| `modelSource` | 관리자가 단계에 고를 수 있는 모델과 강도를 읽는 곳. `claude-code` 는 설치된 Claude Code 다. 선언 파일에는 모델을 적지 않는다. 읽는 방법은 [새 모델 고르기 설계](../claude-model-list/design.md) 의 "목록 읽기" 가 갖는다 |
| `modelIdPattern`, `modelNamePrefix` | 관리자가 직접 추가하는 모델 이름의 정규식과, 화면 이름을 만들 때 모델 id 에서 떼는 앞머리 |
| `pricing.provider`, `pricing.stripSuffixes` | 가격표에서 찾을 provider 이름과 모델 이름에서 뗄 꼬리(긴 맥락 표시) |
| `tokenReaders` | 토큰이 profile `.env` 에 있으면 그 토큰을 읽는 다른 Hermes provider 이름. Anthropic 직접 호출 provider 를 둔다. 아래 「공용 실행이 사용자 토큰으로 가는 길」 의 실행 막기에만 쓴다. 공용 목록과 관리자 저장은 바꾸지 않는다 |
| `failures` | Hermes 실패 글 정규식과 종류(`QUOTA`, `AUTH`, `BILLING`, `OVERLOAD`, `UNAVAILABLE`, `CONNECT_FAILED`, `MODEL_REJECTED`), 대화에 보일 안내 문구. `QUOTA` 는 재설정 시각을 뽑는 이름 붙은 group 을 갖는다. PR5 가 실측으로 채운다 |

선언은 사용자에게 보이는 플러그인 선언(`assistant.json`)과 따로다. 사용자 화면의 「외부 서비스 연결」 목록에 나오지 않는다(스펙 DECISION17, DECISION20).

대시보드 plugin 의 새 경로 셋이다. 인증은 지금 서비스 토큰 경로와 같다. 경로 이름과 응답 모양의 원본은 [대시보드 plugin README](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 「dashboard-profile-api 가 여는 것」 표이고 PR1, PR4 가 그 표에 더한다.

| 경로 | 하는 일 |
| --- | --- |
| `GET /api/model-providers` | 선언 목록과 선언마다 `installable`(고정 원본에 그 플러그인 폴더가 있는가)을 낸다. Control Plane 은 30초마다 다시 읽고, 읽지 못하면 마지막으로 읽은 목록을 쓴다 |
| `PUT /api/model-provider-credentials` | 본문 `{profile, provider, value, revision, models?}`. `models` 는 단계가 쓰는 모델 id 다. 관리 표식이 있는 profile 에만 provider 플러그인 폴더 복사, 그 설정, 토큰 줄, `revision` 표식을 쓴다. 플러그인 폴더, 렌더된 설정, 토큰 줄, 표식이 이미 같으면 쓰지 않는다. 설정과 표식에는 `pluginSettings` 가 들어 있어 토큰과 번호가 같아도 그 값이 다르면 다시 쓴다. Control Plane 맞추기는 번호가 같아도 PUT 을 보내므로, 이미 토큰이 있는 profile 도 다음 10분 주기에 새 선언 값으로 다시 쓰인다. 답한 뒤 gateway 가 provider 를 등록했는지 뒤에서 확인한다(아래 "등록 확인"). 답은 `{changed, refused, reason}` 이다. `refused` 가 참이면 아무것도 쓰지 않았고 `reason` 은 `PROVIDER_READS_TOKEN`(기본 provider 가 `tokenReaders` 에 있음)이나 `IMAGE_NOT_NATIVE`(아래 사진 입력의 두 판정 가운데 하나라도 원본 전달이 아님)다. 값은 로그와 답에 남기지 않는다 |
| `POST /api/model-provider-credentials/image-check` | 본문 `{profile, provider, model}`. 그 profile 의 지금 설정으로 Hermes 의 두 사진 판정을 불러 `{mode, supportsVision}` 을 답한다. `mode` 는 `native` 나 `text`, `supportsVision` 은 참, 거짓, 모름이다. 아래 「사진 입력」 의 실행 전 확인이 쓴다 |
| `DELETE /api/model-provider-credentials` | 본문 `{profile, provider}`. 토큰 줄, provider 플러그인 설정과 폴더를 지운다. 없으면 성공으로 답한다 |

지금의 `PUT /api/env` 허용 key 는 넓히지 않는다. 그 경로로 쓴 값은 지울 곳이 없다는 까닭이 그대로이기 때문이다(`env.py` 의 `_check_env_update`).
플러그인을 profile 에 복사한 뒤 gateway 는 그 profile 의 플러그인 폴더를 짧은 주기로 다시 훑고, 모르는 provider 이름을 만나면 바로 다시 훑어 찾는다(v0.23.2 `providers/__init__.py` 의 `_home_layer`). gateway 를 다시 띄우지 않는다. 대시보드 plugin 은 gateway 와 다른 프로세스라 그쪽에서 다시 훑기를 불러도 gateway 에는 효과가 없으므로 부르지 않는다.

**등록 확인(2026-12-23 추가).** 다시 훑기만으로는 부족하다. 모델 목록 조회 둘이 겹쳐 같은 플러그인을 읽으면 Hermes 가 등록을 잃고, 파일이 바뀌거나 다시 뜰 때까지 다시 읽지 않는다([Hermes 계약](../../../../hermes/docs/contract/extension-points.md) 의 "겹친 조회가 provider 등록을 지운다"). 그래서 대시보드 plugin 은 `PUT` 에 바로 답한 뒤, 뒤에서 gateway 안의 fos-ctx 에게 등록 여부를 묻는다. 저장 요청은 그 사용자의 에이전트를 모두 맞춘 뒤에 끝나므로, 답하기 전에 확인하면 저장이 그만큼 길어진다.

| fos-ctx 의 답 | 대시보드 plugin 이 하는 것 |
| --- | --- |
| 등록됨 | 플러그인을 바꾸지 않는다. 갓 바꿨으면 5초, 10초, 20초 간격으로 다시 보고, 그사이 사라졌으면 아래처럼 되살린다 |
| 답 없음(gateway 가 꺼짐, 옛 fos-ctx) | 바꾸지 않는다. 토큰이나 플러그인을 갓 바꿨으면 60초까지 다시 묻는다. 그래도 답이 없으면 모름으로 남기고 다음 맞추기가 다시 확인한다 |
| 등록을 잃음 | 플러그인 폴더를 새 시각의 사본으로 바꾸고 다시 묻는다. 확인 한 번마다 최대 30번, 60초까지만 되풀이한다. 다시 볼 때 되살리면 다시 보기를 처음부터 시작하므로 전체는 더 길어질 수 있다. 되살린 횟수의 합이 30번에 이르면 새로 시작하지 않는다. 매번 마지막 다시 보기에서 잃는 최대 경우에는 기다리는 시간만 약 17분(1,050초)이고, 확인하는 시간은 따로 든다 |
| 끝내 등록되지 않음 | 실패로 남기고 오류 로그를 쓴다. 다음 맞추기의 `PUT` 에 `503`(`PROVIDER_NOT_REGISTERED`)으로 답하면서 다시 확인한다 |

**다시 뜬 뒤의 확인(2026-12-23 추가).** gateway 를 다시 띄우기만 해도 같은 겹침으로 등록을 잃는다. Control Plane 의 맞추기는 자기가 뜰 때와 10분마다 돌아서, Hermes 만 다시 뜨면 최대 10분 동안 Claude 를 쓰지 못했다. 그래서 대시보드 plugin 이 gateway 가 새로 뜬 것을 보면 토큰이 있는 profile 마다 위 확인을 시작한다. 플러그인은 그대로이므로 등록이 있으면 바꾸지 않고, 처음 읽는 중일 수 있어 잃었다는 답을 5초 간격으로 두 번 받았을 때만 다시 읽힌다. gateway 가 뜨는 중이라 답이 없으면 10분까지 다시 묻고, 등록된 것을 본 뒤에도 5초, 10초, 20초 간격으로 다시 본다.

토큰 없는 profile 에는 플러그인을 두지 않고 묻지도 않는다. 이 확인으로도 막지 못하는 실패는 아래와 같다. 어느 경우든 다른 모델로 넘어가지 않는다.

- 저장 직후나 gateway 가 다시 뜬 직후, 확인이 끝나기 전에 보낸 대화는 `CONNECT_FAILED` 로 실패할 수 있다
- 먼저 시작한 조회가 늦게 끝나면 이미 확인한 등록도 지울 수 있다. 등록이 사라지는 것은 Hermes 안에서 일어나 막지 못하고, 다시 볼 때 되살린다. 다시 볼 때까지 최대 20초쯤은 대화가 실패할 수 있고, 마지막 재확인 뒤에 잃으면 다음 10분 맞추기가 고친다
- 확인이 상한을 다 쓰고 실패로 끝나면 다음 맞추기가 다시 확인할 때까지 최대 10분 동안 Claude 를 쓰지 못할 수 있다. 이미 등록을 잃은 profile 도 다음 맞추기에서 고쳐진다
- 도는 대화는 Hermes 가 따로 떠 둔 사본의 코드를 쓰므로, 등록이 남아 있으면 폴더를 바꿔도 끊기지 않는다. 모델을 여러 번 부르는 대화 도중에 등록이 사라지면 다음 호출이 실패할 수 있다

### 모델 설정 JSON

`installation_setting` 의 `MODEL` 줄을 버전 2 로 올린다. 새 테이블은 없다.

| 칸 | 뜻 |
| --- | --- |
| `shared.name` | 공용 범주 이름. 관리자가 저장하기 전에는 `null` 이다 |
| `shared.tiers` | 지금 칸 다섯 그대로 |
| `personal.<선언 id>.enabled` | 관리자가 켰는가 |
| `personal.<선언 id>.tiers` | 칸 다섯. provider 칸은 없고 모델과 강도만 둔다. provider 는 선언의 `hermesProvider` 다 |
| `defaultTier`, `hidden` | 지금 그대로. 그룹 기본 단계는 모든 범주가 함께 쓴다(스펙 DECISION18) |
| `defaultCategory` | 그룹 기본 범주의 선언 id. 없으면 공용 범주다. `defaultTier` 와 한 쌍으로 저장한다(스펙 DECISION40) |

v1 을 읽으면 `shared.tiers` 로 옮기고 `shared.name` 은 `null`, `personal` 은 빈 것으로 본다. 데이터 마이그레이션 파일은 만들지 않는다. 관리자가 이름을 정하거나 개인 구독 범주를 둔 저장부터 v2 로 쓰고, 둘 다 없으면 v1 그대로 쓴다(「실패와 일관성」 의 되돌리기).
`shared.name` 이 `null` 이면 응답에 `nameSource` 로 채운 첫 칸의 provider 를 보내고, 화면이 `provider-label.ts` 의 표시 이름이나 「기본 모델」 을 보인다. 공용 이름 표가 화면에 하나뿐이라 백엔드에 사본을 두지 않는다. 관리자 화면은 그 이름을 입력 칸에 채워 두므로 처음 저장하면 그 이름이 굳는다(스펙 REQ16, DECISION36).

### 대화와 사용자 기본의 범주

| 컬럼 | 타입 | 뜻 |
| --- | --- | --- |
| `conversation.model_category` | VARCHAR(64) NULL | 비면 공용 범주. 아니면 선언 id |
| `app_user.model_default_category` | VARCHAR(64) NULL | 같다 |

빈 값을 공용 범주로 읽어 지금의 모든 줄이 바뀌지 않는다(REQ1). 이 두 컬럼은 `model_tier`, `model_default_tier` 와 같은 전용 `UPDATE` 로 짝을 맞춰 바꾼다. 예약 작업(`task`)과 실행 기록(`agent_execution`)에는 범주 컬럼을 더하지 않는다. 예약 작업은 주인의 기본 범주로 돌고(스펙 DECISION28), 실행 기록은 실제 provider 로 범주를 알 수 있다.

### 범주를 쓸 수 있는 조건

`ModelCategoryAvailability`(새 클래스, `chat.modelchoice.application`) 하나가 (요청자, 에이전트)마다 판정한다. 목록 응답과 실행 해석이 같은 판정을 부른다.

| 범주 | 쓸 수 있는 조건 |
| --- | --- |
| 공용 | 늘 |
| 개인 구독 | 관리자가 켰고 채운 단계가 하나 이상이다. 선언이 지금 Hermes 에 있다. 에이전트가 `PRIVATE` 이고 주인이 요청자다. 요청자의 그 선언 토큰 항목이 「입력됨」 이거나 「거절됨」 이다. 그 profile 의 모델 목록에 `hermesProvider` 가 인증됨으로 있다 |

마지막 조건이 REQ4 의 「반영이 끝난 에이전트의 대화부터」 다. 따로 반영 상태를 저장하지 않고 Hermes 가 답한 목록으로 본다. 목록은 `ModelOptionsService` 의 지금 캐시를 쓰고, 토큰을 쓴 직후에는 그 에이전트의 목록을 한 번 다시 읽는다.

실행 해석에서 개인 구독 범주가 쓸 수 없을 때는 까닭에 따라 다르다.
범주가 어디서 왔는지도 본다. 대화에 저장된 범주는 사용자가 그 대화에서 고른 것이고, 저장된 값이 없어 사용자 기본이나 그룹 기본에서 온 범주는 고른 적이 없는 것이다.

| 까닭 | 대화에 저장된 범주 | 사용자 기본이나 그룹 기본에서 온 범주 |
| --- | --- | --- |
| 관리자가 껐다, 지금 선언에 그 id 가 없다 | 공용 범주로 해석한다. 저장된 값은 그대로다(REQ17) | 공용 |
| 선언을 한 번도 읽지 못했다(Control Plane 이 뜬 뒤 대시보드가 답하지 않음) | 실행 줄을 실패로 남긴다. 오류 코드는 새 `MODEL_PROVIDER_UNREADABLE` 이고 대화에는 지금 일반 실행 실패와 같은 안내가 보인다. 말없이 공용 계정으로 돌리지 않는다 | 공용 |
| 토큰 항목이 없거나 「지우는 중」 이다 | 실행 줄을 만든 뒤 Hermes 를 부르지 않고 실패로 끝낸다. 오류 코드는 새 `MODEL_CATEGORY_UNAVAILABLE` 이고 대화에 스펙의 안내가 보인다 | 공용(REQ17 의 「그룹 기본 범주로 시작한다」) |
| 에이전트가 공개로 바뀌었거나 주인이 바뀌었다 | 공용. 목록에도 Claude 가 없고 공용이 고른 상태로 보인다(스펙 REQ11 인수 조건). 저장된 값은 그대로다 | 공용 |
| 위임 받은 에이전트가 공개이거나 남의 것이다 | 공용 범주로 해석한다(REQ18) | 해당 없음 |
| profile 목록에 아직 인증됨이 아니다 | 그대로 Hermes 로 보낸다. 실행 직전에 확인하지 않는다는 스펙 DECISION15 를 따른다. 실패는 아래 「실패 분류」 로 간다 | 공용. 새 대화 목록에 아직 보이지 않는 범주로 시작하지 않는다 |

### 실행 종류별 범주

| 실행 | 범주와 단계 |
| --- | --- |
| 사용자가 보낸 turn, 다시 만들기 | 대화의 범주와 단계 |
| 이미 시작한 일을 잇는 실행(질문 카드의 답, 결과 turn, 넘기기 카드를 마친 뒤, 상품 카드에서 고른 뒤, 그만둔 뒤의 마무리 답, 하위 작업의 재개와 재시도) | 원래 실행의 범주. 사람이 맡긴 스킬과 사람이 시작한 계획은 시작부터 결과 turn 까지 받을 때 하위 작업 줄에 적은 범주. 단계는 이 표의 다른 줄처럼 정한다. 그 범주를 쓸 수 없으면 공용으로 가지 않고 실패한다. 따를 실행은 [하루 한도 설계](../usage-daily-quota/design.md#시작-종류) 가 갖는다 |
| 아침 브리핑, 먼저 살펴보기, 비서 제안, 하루 정리, 기억 처음 채우기와 나누기, 예약 작업, 대화방 요약, 추천 질문 | 그 사용자의 기본 범주와 단계, 고른 적이 없으면 그룹 기본 범주와 단계. 예약 작업의 단계가 있으면 그 단계 |
| 맡긴 실행 | 부모 실행의 범주. 단계는 비서가 맡기며 고른 단계이고, 고르지 않았으면 부모와 같다([맡길 때 고르는 모델 단계](../../agent/multi-task-card/design.md#맡길-때-고르는-모델-단계)). 부모에 단계가 없으면 공용 |
| 로그인 판단, 답 중 글 판단 | 원래 실행의 범주와 판단 단계 |
| 묶음 평가의 문항 | 공용. 모델을 고정했으면 그 모델 |
| 품질 평가의 채점 | 평가 계정이 고른 범주와 단계. 고르지 않았거나 쓸 수 없으면 공용이고, 그룹 기본은 따르지 않는다 |
| 배포 뒤 확인 | 관리자가 정한 범주와 단계의 모델. 정하지 않았으면 공용. 정한 모델을 쓸 수 없으면 공용으로 넘어가지 않고 실패한다 |

사람 없는 새 실행은 사용자가 고른 적이 없으면 그룹 기본 범주로 돌고, 공용 범주를 골랐거나 그룹 기본도 공용이면 공용으로 돈다. 시작할 때 그 범주를 쓸 수 없거나(위 표의 조건, 인증됨 아님 포함) 토큰이 거절됨이거나 만료(넣은 날로부터 선언의 `lifetimeDays` 가 지남)됐거나 단계 칸이 비어도 실패하지 않고 공용으로 돈다. 이 실행들은 본인 에이전트(기본 비서, 또는 주인이 요청자인 에이전트)에서 돌아 다른 가족의 토큰을 쓰지 않는다.

위 표가 공용을 고른 새 실행은 오늘 공용 사용량을 다 썼으면 자기 구독 범주로 넘어가거나 시작하지 않는다. 이미 시작한 일을 잇는 실행과 판단, 평가는 그대로 돈다. 종류마다의 결과는 [하루 한도 설계](../usage-daily-quota/design.md#시작-종류) 가 갖는다.

### 범주 고르기

`PUT /api/v1/chat/conversations/{id}/model-tier` 본문에 `category`(빈 값이면 공용)를 더한다. 옛 화면이 보내는 본문(범주 없음)은 대화에 저장된 범주를 그대로 두고 단계만 바꾼다. 그래서 웹과 backend 의 배포 차례가 바뀌어도 범주가 지워지지 않는다. 저장된 범주를 지금 쓸 수 없으면(관리자가 끈 뒤 등) 그 요청은 `VALIDATION_FAILED` 다. 옛 화면은 개인 구독 범주를 고를 수 없어 이 경우는 새 화면이 고른 대화에만 생긴다.

범주를 바꾸는 요청의 저장 규칙이다. 한 트랜잭션에서 대화 줄을 잠그고 대화와 사용자 기본을 함께 쓴다.

| 경우 | 저장하는 단계 |
| --- | --- |
| 바꾼 범주에 지금 단계가 채워져 있다 | 지금 단계 |
| 비었다, 개인 구독 범주 | 그 범주의 기본 단계(그룹 기본 단계, 비었으면 채운 첫 단계) |
| 비었다, 공용 범주에 채운 단계가 있다 | 같은 규칙의 공용 범주 기본 단계 |
| 비었다, 공용 범주가 모두 비었다 | 대화는 단계 없음. 사용자 기본은 그룹 기본 단계, 없으면 첫 단계의 이름. 공용을 골랐다는 표시이고 그 칸이 비어 있어 모델은 정하지 않는다(스펙 DECISION38) |
| 바꿀 범주를 그 대화에서 쓸 수 없다 | `VALIDATION_FAILED`. 「쓸 수 없음」 항목을 다시 고르는 요청도 같다 |

단계 목록 응답의 새 칸이다. 지금 칸(`tiers`, `userDefaultTier`, `groupDefaultTier`)은 공용 범주의 값으로 남겨 옛 화면이 그대로 돈다.

| 칸 | 뜻 |
| --- | --- |
| `categories[]` | `{id, name, nameSource, kind, available, tiers[]}`. `available` 이 거짓인 항목은 「쓸 수 없음」 하나뿐이고 대화가 그 범주를 골랐을 때만 나온다 |
| `selectedCategory` | 이 대화의 범주. 관리자가 꺼서 공용으로 도는 동안은 공용이다 |

화면의 모양(범주 고르기를 먼저, 하나면 그리지 않음)은 스펙 REQ14 와 DECISION30 이 정한다.

### 토큰 보관

`app_user.provider_credentials` TEXT NULL 에 JSON 하나를 둔다. 사용자 하나와 선언 여럿의 관계라 `push_devices` 와 같은 꼴이다([ADR-20261120 / web-push](../../../adr/ADR-20261120-web-push.md) 의 예외 근거와 같다. 사용자 몇 명, 선언 몇 개다).

| 항목 칸 | 뜻 |
| --- | --- |
| `provider` | 선언 id |
| `keyId`, `sealed` | 데이터 key 번호와 암호문. AAD 는 `app_user.provider_credentials:<사용자 번호>:<선언 id>` 다. 「지우는 중」 이면 비운다 |
| `prefix` | 화면의 앞부분. `SecretPrefix` 규칙 그대로다 |
| `savedAt` | 넣은 날. 만료 미리 알림의 기준이다 |
| `revision` | 넣거나 바꿀 때마다 새로 정하는 비밀이 아닌 번호. `PUT` 본문에 함께 보내고, 대시보드 plugin 이 profile 에 쓴 값의 번호를 비밀이 아닌 표식으로 남긴다 |
| `state` | `ACTIVE`, `REJECTED`, `REMOVING` |
| `rejectedNoticeAt`, `expiryNoticeAt` | 알림을 보낸 시각. 알림을 하나만 보내는 데 쓴다 |

엔티티의 넣기와 고치기에서 빼고 전용 쿼리로만 읽고 쓴다. 쓰는 쪽은 사용자 줄을 잠그고 다시 읽은 뒤 쓴다(`push_devices` 와 같은 방식).
값을 바꾸면 그 항목만 바꾸고 `savedAt` 을 새로 적으며 알림 시각을 비운다. 모르는 버전이거나 깨진 글은 오류로 올린다. 항목이 없는 것으로 보면 다음 쓰기가 남의 항목을 지우기 때문이다.
웹 응답에는 `provider`, `prefix`, `savedAt`, `state` 만 보낸다. 요청 record 의 `toString` 은 값을 가린다.

### 토큰 반영

| 때 | 보내는 것 |
| --- | --- |
| 넣거나 바꿨다 | 커밋한 뒤 그 사용자가 주인인 비공개 에이전트 profile 마다 `PUT`. 도는 실행을 기다리지 않는다(스펙 DECISION23). 실패한 profile 은 경고만 남기고 맞추기 주기가 다시 쓴다 |
| 새 비공개 에이전트를 만들었다 | 만든 직후 같은 `PUT` |
| 지웠다 | 항목을 `REMOVING` 으로 두고 암호문을 비운다. 반영 주기가 profile 마다 그 에이전트에 `RUNNING` 실행 줄이 없을 때 `DELETE` 를 보내고, 모두 성공하면 항목을 지운다. PR4 부터 이 줄대로 돈다 |
| 공개로 바꾸거나 주인을 바꾼다 | 사용자 경로(`AgentLifecycleService`)와 관리자 경로(`AgentAdminService`)가 같은 port 를 트랜잭션 밖에서 부른다. 그 에이전트에 `RUNNING` 인 실행 줄이 있으면(`agent_execution` 의 에이전트 번호와 상태로 세는 쿼리를 더한다) `CONFLICT` 로 거절하고 다시 해 달라고 안내한다. 없으면 `DELETE` 가 성공한 뒤 바꾼다 |
| 비공개 에이전트를 지운다 | 관리형 profile 은 profile 째 지워진다. 관리형이 아니면 지우기 전에 `DELETE` |
| Control Plane 이 떴다, 10분마다 | 선언마다 그룹의 지우지 않은 에이전트 모두를 본다. 비공개이고 주인에게 「입력됨」 이나 「거절됨」 항목이 있으면 `PUT` 이다. 비공개이고 주인의 항목이 「지우는 중」 이면 그 에이전트에 `RUNNING` 실행 줄이 없을 때만 `DELETE` 하고, 있으면 이번 주기에는 건너뛴다. 그 밖(공개, 주인 항목 없음)은 늘 `DELETE` 다. `DELETE` 는 없으면 성공이라 매번 보내도 된다. 자격을 잃은 profile 에 남은 토큰을 이 주기가 지운다 |

맞추기 주기는 연결 바인딩의 `drift-cron` 과 같은 10분이다. 설정은 새 key 로 따로 둔다.

**에이전트마다 잠금 하나로 차례를 정한다.** `PUT` 과 `DELETE` 는 보내기 직전에 에이전트의 공개 범위와 주인, 주인의 항목을 다시 읽고 그 결과로 무엇을 보낼지 정한다. 공개 전환과 주인 변경은 같은 잠금 안에서 `DELETE` 와 바꾸기를 끝낸다. 그래서 공개 전환과 겹친 저장이 공개 profile 에 토큰을 쓰지 못한다. 잠금은 Control Plane 메모리의 에이전트 번호별 잠금이다. Control Plane 한 대 전제는 웹 푸시 등록 잠금과 같다.
잠금 차례는 「메모리 잠금, 그다음 행 잠금」 하나다. port 는 트랜잭션 밖에서만 부르고, 공개 범위를 바꾸는 트랜잭션(`changeVisibilityLocked` 등)은 메모리 잠금을 쥔 채 그 안에서 연다. 트랜잭션 안에서 메모리 잠금을 기다리는 길이 없어 교착이 생기지 않는다. 대시보드 호출은 메모리 잠금만 쥐고 한다.

**넣거나 지운 직후의 반영은 서로 다른 에이전트를 4개까지 함께 맞춘다.** 상한은 겹친 요청을 모두 합쳐 센다. 같은 에이전트는 위 잠금으로 차례를 지킨다. 시간은 토큰 쓰기가 아니라 쓴 뒤 모델 목록을 다시 읽는 데 든다. 로컬에서 에이전트 10개로 재니 에이전트마다 쓰기는 0.5초 안팎까지, 목록 읽기는 2초에서 6초까지 걸렸다(2026-12-23). provider 플러그인의 등록과 모델 목록 캐시는 profile 마다 따로라 서로 덮지 않는다. 10분 맞추기는 기다리는 사람이 없어 하나씩 한다.

서로 다른 profile 의 조회가 겹쳐도 완전히 안전하지는 않다. Hermes v0.23.5 는 플러그인 폴더를 훑는 동안 프로세스 전체에 하나뿐인 표시(`providers/__init__.py` 의 `_discovering`)를 켰다가 앞서 읽은 값으로 되돌린다. 두 훑기가 엇갈려 끝나면 표시가 켜진 채 남고, 그 뒤 gateway 가 처음 보는 provider 는 gateway 를 다시 띄울 때까지 모델 목록에 나타나지 않을 수 있다. 이미 목록에 있는 provider 는 영향이 없다. 에이전트를 하나씩 맞추던 때에도 등록 확인과 다른 조회가 겹쳐 같은 일이 생겼다(2026-12-23 로컬 실측). 훑기는 gateway 안에서 일어나 Control Plane 이나 대시보드 plugin 의 잠금으로는 막지 못한다. 개인 구독 범주가 저장 뒤에도 보이지 않으면 이 경우를 의심하고 gateway 를 다시 띄운다.

**개인 구독 범주로 도는 실행의 시작도 같은 잠금에 넣는다.** 지금 대화 경로는 모델을 정한 뒤 실행 줄을 만든다(`ChatTurnRunner`). 그 사이에 공개 전환이나 토큰 지우기가 「`RUNNING` 실행 줄 없음」 을 보고 토큰을 지우면, 막 시작한 실행이 인증 실패로 끊긴다. 그래서 개인 구독 범주로 해석된 실행은 에이전트 잠금을 쥔 채 자격과 항목 상태를 다시 읽고, `RUNNING` 실행 줄을 만드는 트랜잭션을 연 뒤 잠금을 푼다. 다시 읽은 자격이 없으면 「범주를 쓸 수 있는 조건」 의 표대로 처리한다. 공개 전환, 주인 변경, 지우기 반영은 같은 잠금 안에서 `RUNNING` 실행 줄을 세므로, 먼저 줄을 만든 실행은 끝까지 돌고 그 뒤에 지워진다. 공용 범주 실행은 이 잠금을 쥐지 않는다. Hermes 호출은 잠금 밖에서 한다.

### 실패 분류

실행이 실패하면 provider 가 개인 구독 선언의 provider 일 때만 선언의 `failures` 로 Hermes 실패 글을 읽는다. 맞는 패턴이 없으면 지금 일반 실패 그대로다.

| 종류 | Control Plane 이 하는 것 |
| --- | --- |
| `QUOTA` | 대화에 안내. 재설정 시각은 서비스 시간대로 쓴다. 사용자마다의 시간대 칸이 없다(2026-12-04 개정, PR5) |
| `AUTH` | 아래 「인증 실패를 거절로 보는 조건」 을 모두 채울 때만 항목을 `REJECTED` 로 두고 알림 하나를 남긴다. 채우지 못하면 거절로 보지 않는다. 이 처리는 `DELETE` 를 보내지 않는다. 자격을 잃은 profile 의 토큰은 「`RUNNING` 실행 줄 없음」 을 잠금 안에서 확인하는 맞추기 주기만 지운다. 어느 쪽이든 이번 실행은 실패이고 대화에 안내가 보인다 |
| `BILLING`, `OVERLOAD` | 대화에 안내 |
| `UNAVAILABLE` | provider 플러그인이 profile 에 토큰이 없다며 거절한 글(로그인 격리)이다. 설치나 토큰 반영 문제임이 확실한 신호라서 이것에만 다시 쓰기와 관리자 알림을 연결한다. 에이전트 잠금 안에서 자격을 다시 읽고, 자격이 있으면 그 profile 에 `PUT` 을 먼저 한 번 보낸다. 자격이 없으면 보내지 않고 관리자에게도 알리지 않는다. `changed` 가 참이면 토큰이나 플러그인이 빠졌던 것이라 알리지 않고, 대화 안내에 다시 보내 달라는 문장을 붙인다. 거짓이거나 쓰지 못했으면 `ADMIN` 에게 알림 하나. 같은 선언의 알림이 읽지 않은 채 있으면 더하지 않는다. 그 그룹 관리자에게 읽지 않은 알림이 있을 때만 대화 안내에 "관리자에게 알렸어요" 를 붙인다(2026-12-04 개정) |
| `CONNECT_FAILED` | Hermes 공통 `no_credentials` 글이거나, Claude 구독 provider 를 모른다는 `Unknown provider` 글(v0.23.6 이상의 Hermes 가 낸다)이거나, 실행을 시작하는 도중 provider 등록이 사라졌을 때 나는 `OpenAI.__init__() got an unexpected keyword argument 'command'` 다. 뒤의 글은 위 "등록 확인" 이 되살린다. 공통 글은 실행 파일 없음, 플러그인 없음, 그 밖의 로그인 문제가 모두 같은 글이라 원인을 가리지 못한다(고정 Hermes `gateway/run_turn_runner.py` 의 `_resolution_failure_reply`). 다시 쓰거나 알리지 않고 대화에 안내만 한다. 빠진 플러그인과 토큰은 맞추기 주기가 다시 쓴다(2026-12-04 개정) |
| `MODEL_REJECTED` | 단계에 정한 모델이 없거나 설치된 Claude Code 버전으로 쓸 수 없다. 토큰은 다시 쓰지 않는다. `ADMIN` 에게 모델 이름과 단계를 알리고, 같은 모델은 하루 한 번만 알린다. 대화 안내에는 "관리자에게 알렸어요" 를 붙이지 않는다. |

**인증 실패를 거절로 보는 조건.** 실행이 실제로 쓴 토큰이 지금 사용자가 넣어 둔 토큰과 같은 버전일 때만 거절로 본다.

1. Control Plane 은 에이전트마다 「profile 에 반영됐다고 확인한 `revision`」 을 메모리에 든다. `PUT` 이 성공으로 답할 때 에이전트 잠금 안에서 바꾸고, Control Plane 을 다시 띄우면 비어 있다가 첫 맞추기에서 채운다.
2. 개인 구독 범주 실행은 시작할 때(에이전트 잠금 안) 그 값을 실행 문맥에 든다. 비었으면 비운 채 든다. 그래서 새 값이 데이터베이스에만 커밋되고 아직 profile 에 쓰이지 않은 동안 시작한 실행은 옛 번호를 든다.
3. 인증 실패를 받으면 에이전트 잠금 안에서 자격과 항목을 다시 읽는다. 자격이 없거나 항목이 「입력됨」 이 아니거나, 실행이 든 번호가 비었거나 지금 항목의 `revision` 과 다르면 여기서 끝낸다.
4. 같으면 그 번호로 `PUT` 을 보낸다. plugin 이 이미 같은 번호의 값이 있다고(`changed` 거짓) 답할 때만 다음으로 간다. 값을 고쳐 썼으면 줄이 어긋났던 것이라 끝낸다.
5. 사용자 줄을 잠그고 항목을 다시 읽어 `revision` 과 상태가 그대로인지 본 뒤, 같은 트랜잭션에서 `REJECTED` 와 알림 줄을 함께 쓴다. 그 사이 새 토큰이 저장됐으면 쓰지 않는다([rule-68](../../../code-rules/rule-68.md)).

어느 종류도 다시 시도하거나 다른 범주로 돌리지 않는다(스펙 DECISION13). 안내는 지금 `IMAGE_UNSUPPORTED_NOTICE` 와 같은 알림 줄 자리에 들어간다.
알림 종류는 `NotificationKind` 에 `SUBSCRIPTION_TOKEN_REJECTED`, `SUBSCRIPTION_TOKEN_EXPIRING`, `SUBSCRIPTION_UNAVAILABLE` 을 더한다. 마지막 이름은 `notification.kind` 컬럼(32자)에 맞춘 것이다(2026-12-04 개정, PR5). 대상은 "AI 구독" 화면과 관리자 "모델" 화면이다.

### 보조 호출과 하위 에이전트

v0.23.2 소스를 읽어 확인한 것이다. 스펙 「Hermes 와 플러그인에서 확인한 사실」 의 보조 호출 넘김은 아래 조건에서 일어나지 않는다.

| 사실 | 근거 |
| --- | --- |
| 보조 호출은 실행의 provider 와 모델을 먼저 쓴다 | `agent/auxiliary_client.py` 의 `_resolve_auto_route` 1단계 |
| 실패하면 보조 호출 설정의 `fallback_chain`, profile 의 `fallback_providers` 차례로 찾는다 | 같은 파일의 `_ladder_provider_fallback` |
| 그다음 다른 로그인을 찾는 단계는 기본 provider 가 정해진 세션에서 거절한다 | 같은 파일의 `_discovery_chain_allowed` 와 `_try_payment_fallback` |
| 그 찾기 안에서도 `CLAUDE_CODE_OAUTH_TOKEN` 만으로는 Anthropic 을 명시 설정으로 보지 않는다 | `hermes_cli/auth.py` 의 `_IMPLICIT_ENV_VARS` |
| 보조 provider 를 명시한 작업만 기본 모델로 넘어간다 | `_try_main_agent_model_fallback` |
| 이미지 보조 호출(vision)은 실행 provider 로 만들지 못하면 위 확인 없이 OpenRouter, Nous, DeepInfra 차례로 찾는다 | `_vision_auto_route` |

지금 profile 틀은 `model.provider` 를 늘 채우고(모델을 부르지 않는 이름만 있는 제공자여도 정해진 것으로 본다) `fallback_providers: []` 이며 `auxiliary` 와 `delegation` 의 provider 칸이 없다(`hermes/profile-template/config.yaml.template`).
그래서 Claude 실행의 보조 호출은 Claude provider 로만 돌거나 실패하고, 공용 범주 실행의 보조 호출은 공용 provider 로만 돌거나 실패한다. 하위 에이전트는 위임 설정이 비어 부모 provider 를 이어받는다.
**사진 입력.** Hermes 는 사진이 붙은 실행에서 두 번 판정한다. 둘 가운데 하나라도 원본 전달이 아니면 보조 vision 호출로 사진을 글로 바꾼다. 그 보조 호출은 위 표의 마지막 줄대로 다른 provider 를 찾는다. vision 도구를 꺼도 이 길은 남는다.

| 판정 | 언제 | 무엇을 보는지 |
| --- | --- | --- |
| 입력 모드 | 사진을 받을 때(`agent/image_routing.py` 의 `decide_image_input_mode`) | `agent.image_input_mode` 가 `auto` 가 아니면 그 값이다. 명시한 보조 vision 설정(`auxiliary.vision` 의 provider, 모델, 주소 가운데 하나)이 있으면 `text` 다. 그다음 아래 모델 지원 판정이 참이면 `native` 다 |
| 모델 지원 | 요청을 만들 때(`agent/vision_message_prep.py` 의 `_prepare_messages_for_non_vision_model`, `chat_completion_helpers.py` 의 `_build_chat_completions_kwargs` 가 부름) | 실제 요청의 provider 와 모델로 `_lookup_supports_vision` 을 부른다. `model.supports_vision`, `providers.<provider>.models.<모델>.supports_vision`, 모델 카탈로그 차례다. 참이 아니면 입력 모드가 `native` 로 고정돼 있어도 사진을 보조 vision 설명으로 바꾼다 |

설정 칸을 하나씩 막아서는 빠지는 칸이 생기므로, 두 판정 함수 자체를 부르는 두 자리를 둔다. 원본 전달은 입력 모드가 `native` 이고 모델 지원이 참일 때만이다. 판정에 넘기는 provider 와 모델은 실제 요청이 쓰는 값, 곧 선언의 `hermesProvider` 와 실행 해석이 정한 모델이다.

| 자리 | 하는 일 |
| --- | --- |
| 토큰 쓰기 | 대시보드 plugin 이 읽은 목록과 요청의 `models`(단계가 쓰는 모델)를 합친 모델마다 `supports_vision: true` 를 쓴 뒤의 설정으로 두 판정을 부른다. 어느 모델에서든 원본 전달이 아니면 `refused`(`IMAGE_NOT_NATIVE`)로 답하고 아무것도 쓰지 않는다. 이미 쓴 토큰은 Control Plane 이 맞추기 규칙대로 지운다 |
| 실행 전 확인 | 개인 구독 범주로 해석한 실행이 사진을 실을 때, Control Plane 은 Hermes 에 보내기 전에 그 실행의 provider 와 모델로 `image-check` 를 부른다. `mode` 가 `native` 이고 `supportsVision` 이 참일 때만 보낸다. 그 밖의 답이거나 답을 받지 못하면 Hermes 를 부르지 않고 실행 줄을 실패로 남긴다. 대화에는 「이 대화에서는 지금 사진을 보낼 수 없어요」 안내가 보인다. 토큰을 쓴 뒤 설정이 바뀌어 지우기를 기다리는 동안과 인증됨 표시가 사라진 기존 Claude 대화도 이 확인을 지난다 |

모든 Claude 모델이 사진을 받는다고 보고, 모델마다 확인하지 않고 표시한다. 그래서 판정이 맞으면 Claude 실행의 사진은 원본 그대로 Claude provider 로만 간다. 모델별 설정은 그 provider 이름에만 걸려 같은 profile 의 공용 범주 실행은 바뀌지 않는다. 두 판정 함수 이름과 요청을 만들 때 모델 지원을 다시 보는 호출은 Hermes 계약 검사에 더한다. 실측 검사는 OpenRouter, Nous, DeepInfra 에 가짜 자격증명을 넣은 profile 에서 네 경우에 사진을 붙인 Claude 실행을 돌려 그 가짜 endpoint 가 요청을 하나도 받지 않는지 본다.

- 처음부터 보조 vision 이 지정된 profile. 토큰 쓰기가 거절된다.
- 토큰을 쓴 뒤 `agent.image_input_mode` 를 `text` 로 바꾸고 지우기를 기다리는 profile. 실행 전 확인이 막는다.
- 토큰을 쓴 뒤 `agent.image_input_mode` 를 `native` 로 고정하고 `model.supports_vision` 을 거짓으로 바꾼 profile. 입력 모드는 통과하지만 실행 전 확인의 모델 지원이 막는다.
- 아무 설정도 없는 profile. 원본이 Claude provider 로만 간다.

**공용 실행이 사용자 토큰으로 가는 길.** profile `.env` 에 토큰이 있으면 Hermes 의 Anthropic 직접 호출이 그 토큰을 읽는다(`agent/anthropic_credentials.py` 의 `resolve_anthropic_token`). 공용 단계나 profile 기본값이 Anthropic 직접 호출 provider 를 가리키면 공용 범주 실행 자체와 그 보조 호출이 사용자 구독으로 돈다. 목록에서 빼는 것만으로는 이미 저장된 단계가 남는다. 그래서 실제 실행 경로에서 막는다.

| 자리 | 막는 것 |
| --- | --- |
| 실행 해석 | 공용 범주로 해석한 provider가 어느 선언의 `tokenReaders` 에 있고, 그 profile 이 사용자 토큰을 읽을 수 있으면 실행 줄을 실패로 남긴다. 오류 코드는 지금 숨김과 같은 `MODEL_HIDDEN` 이다. 「읽을 수 있다」 는 에이전트가 비공개이고 주인에게 그 선언의 항목이 상태와 상관없이 있다는 뜻이다. 관리자가 범주를 꺼도 토큰 사본이 남으므로 켜짐과 상관없이 본다. 항목이 없는 profile 은 지금처럼 그룹 자격증명으로 돈다 |
| 관리자 화면 | 공용 목록과 저장은 지금 그대로라 구독과 상관없이 Anthropic 직접 호출 모델도 고르고 저장할 수 있다. 개인 구독 범주가 켜진 동안 공용 단계가 그 provider 를 가리키면 화면이 그 단계 옆에 「토큰을 넣은 사용자의 비공개 에이전트에서는 이 단계가 돌지 않아요」 를 보인다. 막지는 않는다 |
| 토큰 쓰기 | 대시보드 plugin 이 `PUT` 을 받으면 그 profile 의 `model.provider` 가 선언의 `tokenReaders` 에 있을 때 `refused`(`PROVIDER_READS_TOKEN`)로 답한다. plugin 은 스스로 지우지 않는다. Control Plane 은 그 profile 을 경고로 남기고, 이미 쓴 토큰이 있을 수 있으므로 맞추기 주기의 규칙대로(에이전트 잠금 안에서 `RUNNING` 실행 줄이 없을 때) `DELETE` 를 보낸다. 그 에이전트는 「범주를 쓸 수 있는 조건」 의 마지막 줄(인증됨)을 채우지 못해 Claude 범주가 보이지 않는다 |

선언을 배포해도 토큰 항목이 하나도 없는 설치는 공용 실행이 지금과 같다(스펙 REQ1). 지금 운영의 공용 provider 는 Anthropic 직접 호출도 아니다. backend 검사는 공용 단계가 Anthropic 직접 호출인 그룹에서 세 경우를 본다. 항목이 없는 사용자의 실행은 지금처럼 돈다. 범주를 끈 뒤 토큰 항목이 남은 사용자의 비공개 에이전트 실행은 `MODEL_HIDDEN` 이다. 같은 사용자의 공개 에이전트 실행은 돈다. 실측 검사는 profile 기본 provider 를 Anthropic 직접 호출로 둔 profile 에 `PUT` 이 거절되는 것과, 토큰이 있는 profile 의 공용 실행에서 가짜 Anthropic endpoint 가 토큰이 든 요청을 받지 않는 것을 본다.

선언의 `credential.env` 는 provider 플러그인이 받는다면 Hermes 의 Anthropic 자격증명 목록(`ANTHROPIC_TOKEN`, `CLAUDE_CODE_OAUTH_TOKEN`, `ANTHROPIC_API_KEY`)에 없는 이름을 고른다. 고정 플러그인은 `CLAUDE_CODE_OAUTH_TOKEN` 만 받는다(2026-12-03 확인). 그래서 위 표가 막는다.

**남은 위험.** provider 플러그인이 보조 호출용 클라이언트를 만들어 주지 않으면 Claude 실행의 제목과 압축이 실패한다. 다른 경로로 넘어가지는 않지만, 압축이 실패하면 긴 대화가 막힐 수 있다. PR4 의 실측 검사가 이것을 가장 먼저 확인한다. 실패하면 구현을 멈추고 대안(그 profile 의 보조 호출만 공용 provider 로 명시하는 것 등)을 사용자에게 묻는다. 스펙 REQ20 의 「막을 수 없으면 묻는다」 와 같은 자리다.

이 조건이 깨지지 않게 세 가지를 둔다.

- 틀 검사(`hermes/tests/`)가 `fallback_providers` 가 비었고 `auxiliary.*.provider`, `auxiliary.*.fallback_chain`, `delegation.provider`, `delegation.model` 이 없음을 본다. api_server 도구 목록에 vision 도구가 없는 것도 본다.
- Hermes 계약 검사(`scripts/checks/hermes/check-hermes-contract.ts`)가 위 표의 함수와 상수가 그대로인지 본다. Hermes 를 올리면 이 검사가 먼저 실패한다.
- 공용 범주의 그룹 목록에서는 개인 구독 provider(`hermesProvider`)만 뺀다. Anthropic 직접 호출은 지금처럼 목록에 남고, 토큰을 읽을 수 있는 profile 의 실행만 위 표가 막는다.

Hermes core 를 고치지 않는다. 넘김을 막는 방법은 지금 정해져 설계 단계에서 사용자에게 물을 것은 없다. 위 「남은 위험」 이 실측에서 드러날 때만 묻는다.

### 비용 기록

`ExecutionCompletionRecorder` 가 비용 방식을 정할 때 provider 가 개인 구독 선언의 `hermesProvider` 면 `SUBSCRIPTION` 으로 본다. 실행 줄의 `cost_mode` 칸은 에이전트 값 그대로 두고 금액만 구독처럼 실제 청구액을 비운다. 그 칸을 바꾸려면 파일 길이 기준을 넘는 엔티티를 고쳐야 해서다(2026-12-04 개정, PR5). 가격 찾기는 `ModelsDevPriceCatalog` 의 별칭 표에 선언의 `pricing` 을 더하고 꼬리를 뗀 모델 이름으로 찾는다.
실행 기록과 사용량 응답의 줄에 `providerLabel` 을 더한다. 선언의 provider 면 선언의 이름이고 아니면 비운다. 화면은 이 칸이 있으면 쓰고 없으면 지금 `provider-label.ts` 를 쓴다.

## 실패와 일관성

- **토큰 저장과 반영**: 데이터베이스 커밋이 먼저고 profile 쓰기는 커밋 뒤에 트랜잭션 밖에서 한다. 사용자 줄 잠금을 쥔 채 대시보드를 부르지 않는다. 쓰기가 실패하면 맞추기 주기가 고친다(스펙 DECISION15).
- **겹친 저장**: 같은 사용자의 두 저장은 사용자 줄 잠금으로 차례가 정해진다. 커밋 뒤 반영이 뒤바뀌어 옛 값이 나중에 쓰일 수 있으므로, 반영은 보내기 직전에 항목을 다시 읽어 그 값을 쓴다. 저장과 지우기가 겹쳐도 같은 까닭으로 마지막에 커밋한 쪽이 남는다.
- **지우는 중 겹친 넣기**: "지우는 중" 에 새 토큰을 넣으면 그 항목을 "입력됨" 으로 되돌리고 새 값을 쓴다. 반영 주기는 보내기 직전에 상태를 다시 읽으므로 새 값을 지우지 않는다. "지우는 중" 은 PR4 부터 생긴다.
- **도는 실행 중 바꾸기**: 이미 뜬 CLI 는 옛 값을 쥐고 끝난다. 다음 실행부터 새 값이다(스펙 DECISION23).
- **범주 고르기와 관리자 저장의 경합**: 범주를 바꾸는 요청은 단계표를 읽은 뒤 저장한다. 관리자가 그 사이 단계를 비우면 실행 해석의 빈 단계 규칙이 처리한다. 저장된 값이 실행을 막지 않는다.
- **선언 조회 실패**: 마지막으로 읽은 목록을 계속 쓴다. 대시보드 plugin 이 잠깐 내려가도 Claude 를 고른 대화가 공용 계정으로 바뀌지 않는다. Control Plane 이 뜬 뒤 한 번도 읽지 못했으면 범주 목록은 공용만 내고, Claude 를 고른 대화의 실행은 실패로 끝낸다(위 「범주를 쓸 수 있는 조건」 의 표). 관리자 화면은 켜기를 막는다.
- **배포 순서**: Hermes 묶음(선언 파일과 plugin 경로)이 먼저, backend 와 web 이 뒤다. backend 만 먼저 나가도 선언 조회가 404 라 개인 구독 범주가 생기지 않는다. 옛 화면은 새 응답 칸을 무시하고 범주 없는 본문을 보내 범주를 지우지 않는다.
- **되돌리기**: 관리자가 범주를 끄면 모든 실행이 공용으로 돈다. 옛 코드는 모르는 버전을 오류로 올린다(지금 `ModelSettingStore.decode`). 그래서 저장할 때 공용 이름이 비었고 개인 구독 칸이 없으면 v1 로 쓴다. 이미지를 되돌리기 전에 관리자가 범주를 지우고 이름을 비워 저장하면 옛 코드가 그 줄을 읽는다.

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | backend: v1 JSON 그룹의 단계 목록 응답과 실행 요청 값이 바뀌기 전과 같음(비운 단계, 칸 정의 없음, provider 를 비운 옛 정의). 선언 조회가 404 일 때 켜기 저장 거절. 선언은 배포됐지만 개인 구독을 켜지 않았고 토큰 항목이 없는 그룹에서, 그룹 자격증명으로 쓰던 Anthropic 직접 호출 모델이 관리자의 공용 모델 후보에 있고, 그 모델을 공용 단계로 저장한 뒤 다시 읽으면 같은 값이며, 그 단계의 실행 요청이 그 provider 와 모델로 감. 브라우저 테스트: 켜지 않은 설치에서 입력창, 설정, 에이전트 상세에 Claude 가 없음. 같은 설치의 관리자 화면에서 Anthropic 직접 호출 모델을 골라 저장하고 다시 열어도 남음 |
| REQ16 | backend: v1 읽기 뒤의 이름 출처, 관리자가 아닌 요청 거절, 선언에 없는 모델 거절. 브라우저 테스트: 이름 바꾸기와 Claude 단계표 저장 |
| REQ14 | backend: 범주 바꾸기 저장 규칙 표의 다섯 줄, 옛 본문이 범주를 지우지 않음. 브라우저 테스트: 스펙 인수 조건의 화면 흐름 |
| REQ5, REQ17, REQ18 | backend: 가짜 Hermes 가 받은 요청의 provider 와 모델. 「범주를 쓸 수 있는 조건」 과 실행 해석 표의 줄마다 하나. 토큰을 지운 대화는 Hermes 요청이 0 번이고 실행 줄이 실패. 사람 없는 실행이 기본 범주, 기본 범주 없음, 토큰 없음에 따라 고르는 모델과, 다른 사용자의 실행이 이 사용자의 토큰 범주로 가지 않는 것 |
| REQ2, REQ3 | backend: 형식 거절, KEK 없음 거절, 데이터베이스와 로그, 응답에 원문이 없음(합성 토큰으로 전체 표 문자열 검색). 브라우저 테스트: 화면 안내 |
| REQ4, REQ11, REQ12 | hermes: 새 plugin 경로의 쓰기, 같은 값이면 쓰지 않음, 지우기, 관리 표식 없는 profile 거절. backend: 반영 차례, 사용자 경로와 관리자 경로의 공개 전환과 주인 변경의 거절과 지우기, 공개 전환과 겹친 저장이 공개 profile 에 쓰지 않음, 맞추기 주기가 자격 없는 profile 에 `DELETE` 를 보냄 |
| REQ6, REQ19, REQ20 | 실측 항목은 위 "보조 호출과 하위 에이전트" 의 사진 입력과 공용 실행 두 단락이 더한다. **실측 검사.** 고정 Hermes 와 고정 provider 플러그인을 받아 가짜 Claude Code CLI(사용량 답과 한도 사건, 402, 401, 529 를 정해 돌려주는 실행 파일)와 가짜 외부 endpoint 를 두고 실제 gateway 를 띄운다. 스펙 인수 조건을 그대로 본다. CI 에서는 `hermes/`, 선언, 틀이 바뀐 PR 과 하루 4번 도는 정기 실행에서 돈다. 가짜 Hermes 검사로 대신하지 않는다. 하위 에이전트는 가짜 CLI 로 위임 도구를 일으킬 수 없어 고정 Hermes 의 위임 경로 함수를 직접 부르고, 공용 실행은 공용 대역이 실패하면 Hermes 가 몇 분 동안 스스로 다시 시도해 공용 provider 의 보조 호출만 직접 일으킨다. 과부하도 같은 까닭으로 실측에 넣지 않는다(2026-12-04 개정, PR5) |
| REQ7, REQ8 | backend: 선언 패턴별 안내, 「인증 실패를 거절로 보는 조건」 의 단계마다 하나(새 값이 데이터베이스에만 커밋된 동안 옛 profile 값으로 시작한 실행의 인증 실패는 거절이 아님, 조건 확인 뒤 새 토큰을 저장하면 거절을 쓰지 않음, 같은 에이전트에 다른 실행이 도는 동안의 인증 실패가 `DELETE` 를 보내지 않음), 알림 하나, `UNAVAILABLE` 의 관리자 알림. 패턴 자체는 실측 검사가 실제 Hermes 실패 글로 확인한다 |
| REQ9 | backend: 고정 시계로 335일 지난 항목에 알림 하나, 다시 돌려도 하나, 범주가 꺼졌으면 없음 |
| REQ10 | backend: 비용 방식이 API 인 에이전트에서도 구독 환산이고 청구액이 비었음, 별칭과 꼬리 떼기로 가격을 찾음 |
| REQ13 | backend: 정리 참여자가 칸을 비움(PR3). 정리 참여자가 `DELETE` 를 보내고 사용자 줄과 함께 칸이 사라짐(PR4) |
| REQ15 | 운영 파일럿. 코디네이터가 운영 저장소 절차로 확인하고 이슈 #982 에 버전과 관찰을 남긴다 |

대화 동작을 바꾸는 PR2 와 PR5 는 기능 묶음 `claude-subscription` 에 공용 범주 문항을 더한다. 개인 구독 범주는 묶음 평가가 공용 범주로 돌아 묶음으로 확인할 수 없으므로 REQ15 의 사람 계정 왕복이 대신한다(AGENTS.md "배포 뒤 기능 묶음").

## 다른 기능의 규칙 변경

스펙 「범위」 의 「다른 기능의 규칙 변경」 마다 고칠 파일이다. 구현 PR 이 그 동작을 넣을 때 함께 고친다.

| 바뀌는 규칙 | 고칠 파일 | PR |
| --- | --- | --- |
| 모델 선택(범주와 단계, 쓸 수 없는 대화, 대화 없는 실행) | [`model-usage.md`](../model-usage/flow.md) 의 "모델 선택", [`chat.md`](../../chat/chat/flow.md) 의 "역할에 따라 응답에서 빼는 값"(범주 칸) | PR1, PR2 |
| 예약 작업의 모델 단계 | [예약 작업 흐름](../../proactive/schedule/flow.md) 의 모델 범주 서술에 "주인의 기본 범주로 돈다" | PR2 |
| 서버 비밀값 스펙의 구독 로그인 규칙 | [`secret-store/spec.md`](../../platform/secret-store/spec.md) 의 그 결정 줄에 개정 줄, [`code-architecture.md`](../../../code-architecture.md) 의 「비밀값을 두는 곳」 에 사용자 구독 토큰 줄 | PR3 |
| AI 계정을 그룹이 함께 쓰는 규칙 | [ADR-002](../../../../backend/docs/adr/ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md) 와 [ADR-20261101 / model-setting](../../../adr/ADR-20261101-model-setting.md) 의 "대체된 부분" 줄(이 PR), [`extension-points.md`](../../../../hermes/docs/contract/extension-points.md#우리가-더하는-것) 의 "우리가 더하는 것" | 이 PR, PR4 |
| Hermes 하위 에이전트와 보조 호출 | [`upgrade.md`](../../../../hermes/docs/contract/upgrade.md) 에 "보조 호출과 하위 에이전트의 provider" 절. 위 표의 사실과 실측 결과 | PR5 |
| 데이터 스키마 | [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 `app_user`, `conversation`, `installation_setting` 의 `MODEL`. PR3 은 「테이블을 추가하는 기준」 의 JSON 칸 예외 문단에 `provider_credentials` 를 더한다 | PR1, PR2, PR3 |
| 백엔드 층 순서 | `TopLevelPackageOrder` 의 `ORDER` 에 `subscription` 을 `mcp` 와 `connector` 사이에 더한다. 층 문서가 따로 있으면 함께 고친다 | PR3 |

## PR 나눔

스펙의 PR 나눔을 그대로 두고 경계만 정한다. 크기 상한을 넘으면 plan 이 더 나눈다.

| PR | 이 설계에서 정한 경계 |
| --- | --- |
| PR1 | 선언 파일과 선언 조회 경로(hermes), 모델 설정 JSON v2 와 v1 읽기, 관리자 화면, 공용 목록에서 개인 구독 provider 빼기와 공용 단계 안내, v1 로 되돌려 쓰는 길 |
| PR2 | 범주 컬럼 둘, 범주 판정 클래스, 단계 목록 응답과 고르기 경로, 실행 해석(실행 종류로 범주 정하기 포함), 위임, 입력창 |
| PR3 | `subscription` 패키지와 `provider_credentials` 칸, 「AI 구독」 화면과 경로, 정리 참여자. profile 에는 아직 쓰지 않으므로 이 PR 만 배포되면 범주가 보이지 않는다 |
| PR4 | 토큰 쓰기와 지우기 경로(hermes, 모델별 `supports_vision` 과 제외 provider 거절, 두 사진 판정의 거절 포함), 반영과 맞추기 주기, 에이전트별 잠금, 토큰 지우기를 `REMOVING` 으로 바꾸기, 사용자 정리 참여자의 profile 사본 `DELETE`. 공개 전환과 주인 변경은 맞추기 주기가 뒤에 지운다 |
| PR4b | 공개 전환과 주인 변경의 거절과 먼저 지우기(사용자, 관리자 경로 port), 새 비공개 에이전트를 만든 직후 쓰기, 관리형이 아닌 에이전트를 지우기 전 지우기, 개인 구독 실행 시작의 잠금, 사진 판정 경로 `image-check`(hermes)와 실행 전 확인(backend), 공용 실행의 제외 provider 막기 |
| PR4c | 틀 검사, 실측 검사의 틀과 REQ6, REQ19("사진 입력" 의 네 경우 포함). 보조 호출이 Claude provider 로 만들어지는지를 실측으로 가장 먼저 본다. 운영 파일럿에서 토큰을 넣기 전에 끝낸다 |
| PR5 | 실패 분류와 알림(`revision` 비교 포함), 만료 점검, 비용과 `providerLabel`, 계약 검사 항목, 실측 검사의 REQ20 과 실패 글, Hermes 계약 문서 |

## 토큰 자리의 갈림

#902 경계 검증이 사용자 구독 토큰을 profile 환경 파일에 두는 위험(같은 OS 계정의 다른 프로세스가 읽는다)을 사용자 결정 대기로 올렸다. 그 결정이 환경 파일을 막으면 바뀌는 것은 「토큰 반영」 의 쓰는 자리(대시보드 plugin 경로와 plugin 이 쓰는 파일)뿐이고, 데이터베이스 원본, 범주 해석, 실패 분류, 잠금은 그대로다. 그때 이 설계의 「토큰 반영」 과 DECISION3 을 고친다.

## Codex 계정으로 넓힐 때

다음 확장(각자 Codex 계정 연결)은 선언 파일 하나를 더해 같은 범주 장치로 붙는다. 범주 판정, 토큰 항목, 반영 경로가 모두 선언 id 로만 움직이기 때문이다.
막힐 수 있는 곳은 두 가지다. Codex 로그인이 env 한 줄이 아니라 profile 의 로그인 파일이면 선언의 `credential` 에 파일 모양을 더하고 plugin 경로가 그 파일을 써야 한다. 공용 범주가 이미 그룹의 Codex 구독으로 돌므로 그 확장에서는 공용 provider 와 개인 provider 가 같은 Hermes provider 이름을 쓰지 않게 선언이 따로 이름을 가져야 한다. 둘 다 그 확장의 스펙이 정한다.

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | provider 선언을 두는 곳 | 이 저장소의 `hermes/model-providers/<id>/provider.json`. 대시보드 plugin 이 읽어 낸다 | 작성자 | Hermes 에 설치하는 것은 `hermes/` 가 갖는다(AGENTS.md 「읽기 순서」). 사용자 플러그인 선언(`assistant.json`)에 두면 「외부 서비스 연결」 목록에 섞인다(스펙 DECISION17). 플러그인 폴더를 옮기는 PR #1001 과 겹치지 않는다 |
| DECISION2 | 토큰 항목을 두는 곳 | `app_user.provider_credentials` JSON 칸. 새 테이블을 만들지 않는다 | 작성자 | 사용자 하나와 선언 몇 개의 관계라 `push_devices` 와 같은 예외 근거가 맞는다. `server_secret` 은 사용자에 속하지 않는 값의 자리이고, 사용자 줄에 두면 사용자 정리가 함께 지운다 |
| DECISION3 | profile 에 쓰는 길 | 대시보드 plugin 의 새 경로가 provider 플러그인 폴더와 그 설정, 토큰 줄을 한 번에 쓰고 지운다. `PUT /api/env` 허용 key 는 넓히지 않는다 | 작성자 | `PUT /api/env` 로 쓴 값은 지울 곳이 없다. 셋을 한 경로로 다뤄야 지우기 반영 뒤에 provider 플러그인만 남는 상태가 없다 |
| DECISION4 | 반영이 끝났는지 아는 법 | 저장하지 않는다. 그 profile 의 Hermes 모델 목록에서 provider 가 인증됨인지로 본다 | 작성자 | 반영 상태를 따로 두면 Hermes 를 다시 만들 때 어긋난다. Hermes 가 실제로 부를 수 있는지가 「반영이 끝난」 의 뜻이다 |
| DECISION5 | 맞추기 방식 | 대시보드 plugin 이 파일의 값과 비교하고 다를 때만 쓴다. Control Plane 은 값의 해시를 저장하지 않는다 | 작성자 | 비밀 칸은 해시도 남기지 않는 규칙이다(`code-architecture.md` 「플러그인 비밀값을 두는 곳」). 비교를 plugin 이 하면 Control Plane 에 새 칸이 없다 |
| DECISION6 | 보조 호출 넘김을 막는 법 | v0.23.2 의 넘김 규칙이 이미 막는 조건(기본 provider 고정, 넘김 설정 비움)을 틀 검사와 계약 검사로 고정하고, 토큰을 읽을 수 있는 profile 의 공용 실행에서 Anthropic 직접 호출을 막는다. Hermes core 는 고치지 않는다 | 작성자 | 「보조 호출과 하위 에이전트」 의 소스 근거. 스펙 REQ20 이 기술 설계에 맡긴 결정이다 |
| DECISION7 | 모델 설정 JSON 을 옮기는 법 | 읽을 때 v1 을 v2 로 본다. 새 칸(공용 이름, 개인 구독)이 생긴 저장만 v2 로 쓴다. 공용 이름은 저장 전에는 비우고 화면이 이름 표로 채운다 | 작성자 | 이름 표(`provider-label.ts`)는 화면에만 있다. 데이터 마이그레이션으로 이름을 정하려면 그 표의 사본을 SQL 에 두어야 한다. 새 칸이 없으면 v1 으로 써서 이미지를 되돌릴 길을 남긴다 |
| DECISION8 | 실패 글을 읽는 곳 | 선언의 `failures` 가 패턴과 문구를 갖고 Control Plane 은 종류의 동작만 갖는다 | 작성자 | 스펙 DECISION4, DECISION13. 문구에 서비스 이름이 들어간다 |
| DECISION9 | 인증 실패가 줄 어긋남일 때 | 다시 맞추기가 줄을 고쳤으면 거절로 보지 않는다 | 작성자 | Hermes 를 다시 만든 뒤 맞추기 전에 온 실행이 「다시 넣어 주세요」 를 잘못 띄우지 않게 한다. 이번 실행은 그대로 실패다 |
| DECISION10 | 도는 실행이 있을 때의 공개 전환과 주인 변경 | 거절하고 다시 해 달라고 안내한다. 사용자 경로와 관리자 경로가 같은 port 를 부른다 | 작성자 | 연결이 붙은 에이전트의 공개 전환을 거절하는 지금 방식과 같다. 공개 대기 상태를 새로 두지 않는다 |
| DECISION11 | 실측 검사 | 고정 Hermes, 고정 provider 플러그인, 가짜 CLI 로 실제 gateway 를 띄우는 검사를 따로 두고 경로 조건과 하루 4번 도는 정기 실행에서 돌린다 | 작성자 | 스펙이 REQ6, REQ19, REQ20 을 가짜 Hermes 로 대신하지 못하게 정했다 |
| DECISION12 | 결정 기록 | 새 ADR [ADR-20261201 / personal-subscription](../../../adr/ADR-20261201-personal-subscription.md) 을 만들고 ADR-002 와 [ADR-20261101 / model-setting](../../../adr/ADR-20261101-model-setting.md) 에 대체된 부분 줄을 단다 | 작성자 | 그룹이 AI 계정을 함께 쓴다는 결정과 그룹에 단계표 하나라는 결정의 예외다. 되돌리면 데이터와 Hermes 계약을 함께 바꿔야 한다 |
| DECISION13 | 토큰 모듈의 자리 | 새 최상위 패키지 `subscription` 을 `mcp` 와 `connector` 사이에 둔다. 선언 캐시는 `model.provider` 에 둔다 | 작성자 | 토큰 반영이 `agent`, `usage`, `chat`, `notification` 을 부르므로 그보다 위여야 한다(`TopLevelPackageOrder`). 아래층이 부를 일은 port 로 뒤집는 지금 방식(`AgentConnectorBindings`)을 따른다. 독립 검토(2026-12-01)의 지적이다 |
| DECISION14 | 자격 없는 profile 의 토큰 | 맞추기 주기가 그룹의 에이전트마다 있어야 할 상태를 정해 `PUT` 이나 `DELETE` 를 보내고, 보내기 직전에 에이전트별 잠금 안에서 자격을 다시 읽는다 | 작성자 | 공개 전환과 겹친 저장, 관리자 경로의 주인 변경처럼 이벤트 하나를 놓쳐도 다음 주기가 지운다. 독립 검토(2026-12-01)의 지적이다 |
| DECISION15 | 실행 종류별 범주 | 사람 없는 새 실행은 그 사용자의 기본 범주로, 로그인 판단과 답 중 글 판단은 원래 실행의 범주에 정한 판단 단계로 돈다. 쓸 수 없거나 단계 칸이 비면 공용이다. 모델 고정이 없는 평가는 공용이다. 이미 시작한 일을 잇는 실행은 여기 들지 않고 원래 실행의 범주를 따르며, 쓸 수 없어도 공용으로 가지 않는다([하루 한도 스펙](../usage-daily-quota/spec.md) REQ6). "실행 종류별 범주" | 사용자 2026-12-20 개정 | 토큰을 넣고 범주를 고른 사용자의 실행은 사람이 없어도 같은 범주를 써야 한다 |
| DECISION16 | 사용자 기본에서 온 범주를 쓸 수 없을 때 | 공용으로 시작한다. 대화에 저장된 범주만 실패시킨다 | 작성자 | 스펙 REQ17 의 「사용자 기본 범주를 그 대화에서 쓸 수 없으면 그룹 기본 범주로 시작한다」. 사용자가 그 대화에서 고른 적이 없으므로 말없이 바꾸는 것이 아니다 |
| DECISION17 | 공용 실행이 사용자 토큰으로 가는 길 | 공용 범주의 실행 해석과 토큰 쓰기 두 곳에서 Anthropic 직접 호출 provider 를 막는다. 막는 범위는 DECISION21 이 정한다 | 작성자 | 독립 verify(2026-12-01)의 지적이다. 목록에서 빼는 것만으로는 이미 저장된 단계와 profile 기본값이 남는다 |
| DECISION18 | 사진 입력의 보조 vision 호출 | 모든 Claude 모델이 사진을 받는다고 보고, 토큰 쓰기가 profile 설정의 모델별 `supports_vision` 을 참으로 쓴다. Hermes core 는 고치지 않는다. 모델별 설정만으로는 보조 호출을 다 막지 못하므로 막는 판정은 DECISION22 가 정한다 | 작성자 | 독립 verify(2026-12-01)의 지적이다. 앞서는 칸(강제 입력 모드, 명시한 보조 vision, `model.supports_vision`)이 있다는 것은 세 번째와 네 번째 검증이 찾았다 |
| DECISION19 | 실행 시작과 지우기의 경합 | 개인 구독 범주 실행은 에이전트 잠금 안에서 자격을 다시 읽고 실행 줄을 만든다. 지우기 반영과 공개 전환은 에이전트의 `RUNNING` 실행 줄로 판단한다 | 작성자 | 독립 verify(2026-12-01)의 지적이다. 사용자 단위 `UserExecutionLimiter` 대신 에이전트 단위로 본다 |
| DECISION20 | 옛 토큰의 인증 실패 | profile 에 반영됐다고 확인한 `revision` 을 실행이 시작할 때 들고, 그 값이 지금 항목과 같고 다시 맞추기가 같은 번호를 확인했을 때만 사용자 줄 잠금 안에서 거절과 알림을 함께 쓴다. 인증 실패 처리는 토큰을 지우지 않는다 | 작성자 | 독립 verify 와 다시 검증(2026-12-01)의 지적이다. 실행 중에 바꾼 새 토큰을 옛 실패로 거절 표시하지 않고, 다른 실행이 도는 동안 토큰을 지우지 않는다 |
| DECISION21 | 공용 실행 막기의 범위 | 사용자 토큰을 읽을 수 있는 profile(비공개이고 주인에게 항목이 있음)의 공용 실행만 막는다. 공용 목록과 관리자 저장은 구독과 상관없이 지금 그대로 두고 안내만 보인다 | 작성자 | 다시 검증과 세 번째 검증(2026-12-01)의 지적이고, 공용 모델은 늘 고를 수 있게 둔다는 코디네이터 결정이다. 기능을 켜지 않은 설치와 토큰이 없는 profile 은 지금 실행과 목록을 지킨다(스펙 REQ1). 토큰이 남은 profile 은 켜짐과 상관없이 막아 사용자 토큰이 공용 실행에 쓰이지 않게 한다 |
| DECISION22 | 사진이 다른 provider 로 가는 길 | 설정 칸을 하나씩 막지 않고 Hermes 의 두 사진 판정(입력 모드, 실제 요청의 provider 와 모델의 지원)을 토큰 쓰기와 실행 전 두 자리에서 부른다. 입력 모드가 `native` 이고 모델 지원이 참일 때만 쓰고 보낸다 | 작성자 | 세 번째 검증(2026-12-01)의 지적이고, 막는 쪽으로 정한다는 코디네이터 결정이다. 명시한 보조 vision 설정처럼 판정에 앞서는 칸이 더 있어 칸 검사로는 빠짐이 생긴다. 네 번째 검증(2026-12-02)이 요청을 만들 때 모델 지원을 다시 본다는 것을 찾아 두 번째 판정을 더했다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 개인 구독 범주와 사용자 토큰 보관 | architecture | [ADR-20261201 / personal-subscription](../../../adr/ADR-20261201-personal-subscription.md) | 스펙, 이 설계의 「인터페이스와 데이터」 |
| 보조 호출 넘김을 막는 법 | 필요 없음 | 지금 틀의 값을 지키는 것이고, 계약 문서가 근거를 갖는다 | [`upgrade.md`](../../../../hermes/docs/contract/upgrade.md) |
| 모델 설정 JSON v2 | 필요 없음 | [ADR-20261101 / model-setting](../../../adr/ADR-20261101-model-setting.md) 이 정한 그룹 설정 줄 하나 안의 모양 변경이다 | [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 `installation_setting` |
