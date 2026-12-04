## ADR-20261201 / personal-subscription: 모델은 범주마다 단계표를 두고, 개인 구독 범주는 사용자 자기 토큰으로 그 사용자의 비공개 profile 에서만 돈다

- **status**: `accepted`
- Date: 2026-12-01
- **decision-type**: `architecture`
- **areas**: `security, data, operations`
- **현재 규칙의 원본**: 스펙 [`docs/features/admin/claude-subscription/spec.md`](../features/admin/claude-subscription/spec.md)(사용자 확인 2026-12-01), 구조는 설계 [`docs/features/admin/claude-subscription/design.md`](../features/admin/claude-subscription/design.md), 지금 동작은 [`docs/features/admin/model-usage/README.md`](../features/admin/model-usage/README.md) 의 「모델 선택」
- 범주 단계표, provider 선언 읽기, 사용자의 범주 고르기, 토큰 보관과 profile 반영, 실패 분류와 알림, 만료 미리 알림까지 구현했다. 지금 동작은 [Claude 구독 README](../features/admin/claude-subscription/README.md) 가 갖는다.
- [ADR-002](../../backend/docs/adr/ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md) 의 「AI 계정은 그룹이 함께 쓴다」 에 개인 구독 범주의 예외를 둔다. 함께 쓰는 것이 기본인 것은 그대로다.
- [ADR-20261101 / model-setting](ADR-20261101-model-setting.md) 의 「그룹에 단계표 하나」 를 「그룹에 범주마다 단계표」 로 바꾼다. 그룹 설정 줄 하나, 단계의 이름과 차례, 사용자가 모델 id 를 고르지 않는 것은 그대로다.

### 결정

**관리자가 범주(공용 하나와 provider 선언마다 개인 구독 하나)마다 단계표를 정하고, 사용자는 대화에서 범주와 단계를 고른다. 개인 구독 범주는 사용자가 넣은 자기 구독 토큰으로만 돌고, Control Plane 이 그 토큰을 주인의 데이터 key 로 암호화해 사용자 줄에 두고 그 사용자의 비공개 에이전트 profile 에만 쓴다.**

| 항목 | 정한 것 |
| --- | --- |
| 서비스마다 다른 값 | 이 저장소 `hermes/model-providers/` 의 provider 선언이 갖는다. Control Plane 코드는 서비스 이름을 분기 조건으로 쓰지 않는다 |
| 토큰의 원본 | `app_user` 의 JSON 칸. 사용자 정리가 줄과 데이터 key 를 지우면 함께 사라진다 |
| 토큰의 사본 | 그 사용자의 비공개 profile `.env`. 대시보드 plugin 의 전용 경로만 쓰고 지운다. 공개 profile 에는 쓰지 않는다 |
| 넘김 | 개인 구독 범주의 실패는 다른 범주나 다른 과금 경로로 넘어가지 않는다. 보조 호출의 넘김은 profile 틀의 값(기본 provider 고정, 넘김 설정 비움)으로 막는다 |

### 맥락

이슈 #982 가 Claude Pro·Max 구독으로 자기 에이전트를 돌리는 선택형 파일럿을 요청했다. 사용자는 토큰을 Control Plane 데이터베이스에서 관리하고, 모델은 관리자가 정하며, 사용자는 넓은 범주와 단계만 고르기로 정했다(스펙 DECISION1, DECISION17, DECISION25).
ADR-002 는 OAuth 로그인이 profile 로 갈리지 않아 그룹이 계정을 함께 쓰기로 했다. 구독 토큰은 env 한 줄이라 profile `.env` 로 갈린다. 다만 같은 OS 계정의 프로세스가 그 파일을 읽는 경계 없음은 그대로 남는다.
소비자 약관이 로그인 공유를 막으므로 개인 구독은 주인 한 사람의 비공개 에이전트에서만 쓴다.
다음 확장으로 각자 Codex 계정을 붙이는 방향이 있어 Claude 전용 코드를 Control Plane 에 두지 않는다.

### 대안 기각

- **사용자에게 보이는 플러그인으로 다룬다**: 사용자가 모델을 고르게 되고, 관리자가 모델을 정한다는 결정(스펙 DECISION17)과 맞지 않는다.
- **토큰을 `server_secret` 에 둔다**: 서버 비밀값은 KEK 로 바로 감싸고 사용자에 속하지 않는다. 사용자 정리와 데이터 key 삭제로 함께 지워지지 않는다.
- **새 테이블에 둔다**: 사용자 하나와 선언 몇 개의 관계이고 사용자 줄과 수명이 같다. 웹 푸시 기기와 같은 JSON 칸 예외를 쓴다([ADR-20261120 / web-push](ADR-20261120-web-push.md)).
- **`PUT /api/env` 허용 key 를 넓힌다**: 그 경로로 쓴 값은 지울 곳이 없고, 플러그인 폴더와 설정을 함께 다룰 수 없다.
- **그룹이 함께 쓰는 Claude 구독**: 약관의 로그인 공유 금지 때문에 두지 않는다(스펙 DECISION29).

### 결과

- 얻는 것: 사용자가 자기 구독 한도로 자기 대화를 돌리고, 다른 사용자와 공용 실행은 바뀌지 않는다. 다음 provider 는 선언 파일 하나로 붙는다.
- 감당할 것: profile `.env` 에 토큰 평문 사본이 남는다(스펙 DECISION8). 보조 호출의 넘김을 Hermes 의 동작에 기대므로 Hermes 를 올릴 때 계약 검사와 실측 검사를 다시 통과해야 한다. 공유 gateway 의 동시 CLI 수를 모든 개인 구독 실행이 나눠 쓴다.

### 확인 방법

설계의 「검증 전략」 이 정한다. 넘김은 고정 Hermes 와 고정 provider 플러그인, 가짜 CLI 로 도는 실측 검사가, profile 틀의 값은 틀 검사가, Hermes 의 넘김 규칙은 계약 검사가 지킨다.
