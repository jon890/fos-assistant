## ADR-20261202 / package-layer-direction: 최상위 패키지는 아래에서 위로 한 방향 순서를 따르고 거꾸로 가는 의존은 이동이나 port 로 끊는다

- **status**: `accepted`
- **decision-type**: `architecture`
- Date: 2026-12-02
- **현재 규칙의 원본**: 순서는 [`TopLevelPackageOrder.java`](../../app/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java) 가, 까닭과 예외는 [rule-3](../../../docs/code-rules/rule-3.md) 과 [rule-4](../../../docs/code-rules/rule-4.md) 가, 패키지마다 자리를 둔 까닭은 [`backend/docs/code-architecture.md`](../code-architecture.md) 의 "최상위 패키지의 층 순서" 가 갖는다
- **결정**: backend 의 최상위 패키지를 아래에서 위로 한 방향 순서에 둔다. 위 패키지는 아래 패키지를 쓰고, 아래 패키지는 위 패키지를 import 하지 않는다. `shared` 는 이 순서 밖이고 어느 도메인 패키지도 쓰지 않는다. 순서를 거꾸로 가는 의존은 타입을 아래로 옮기기, 아래 패키지에 port 를 두고 위 패키지가 구현하기, 조율을 위 패키지의 서비스로 옮기기 가운데 하나로 끊는다
- **옮겨 온 곳**: [ADR-068](archive/ADR-068-최상위-패키지는-한-방향-층-순서를-따르고-거꾸로-가는-의존은-port-나-이동으로-끊는다.md) 의 결정 가운데 오래 남길 것만 옮겼다. 원본의 당시 맥락과 작업 기록은 원본에 남는다

### 맥락

최상위 패키지 사이의 순환이 기준 파일에 얼려 있었고([ADR-042](../../../docs/adr/ADR-042-코드-품질-규칙은-도구-설정이-갖고-기존-위반은-기준-파일에-둔다.md)), 도메인 패키지 대부분이 한 순환 덩어리였다.
`shared` 도 `user` 와 `mcp` 를 쓰고 있었다.
원인은 셋으로 모였다.

- 아래 층이어야 할 `user` 와 `agent` 가 조율을 직접 한다.
- 값 타입이 쓰는 쪽보다 위 패키지에 있다.
- 서비스가 다른 패키지의 엔티티를 통째로 받아 값 둘만 읽는다.

### 결정

순서 목록은 이 문서에 옮기지 않는다. `TopLevelPackageOrder.ORDER` 가 아래에서 위로 적어 갖고, 새 최상위 패키지를 만들면 그 자리를 정해 넣는다.
패키지 안의 층 방향(`presentation`, `application`, `infra`, `domain`)은 이 결정과 따로다. 그 방향과 `admin` 을 순서의 맨 위에 둔 것은 [ADR-20261015 / package-layout](ADR-20261015-package-layout.md) 이 갖는다.

거꾸로 가는 의존은 아래 셋 가운데 하나로 끊는다. 위의 세 원인에 하나씩 대응한다.

- 타입을 아래 패키지로 옮긴다.
- 아래 패키지에 port 인터페이스를 두고 위 패키지의 `application` 이 구현한다. 원본은 port 를 아래 패키지의 `application` 에 두었고, 지금은 [ADR-20261015 / package-layout](ADR-20261015-package-layout.md) 에 따라 `application.port` 에 둔다.
- 조율하는 일을 위 패키지의 서비스로 옮긴다.

`shared` 가 도메인 패키지를 쓰던 세 곳은 이렇게 끊었다.

- `UserRole` 은 `shared.domain.type` 에 둔다.
- `ControlPlaneJwtFilter` 는 `shared.auth` 의 port 로 사용자를 받고 `user` 가 구현한다.
- `SecurityConfig` 는 `shared.auth` 의 필터 타입으로 MCP 토큰 필터를 받고 `mcp` 가 그 타입을 구현한다.

### 대안 기각

- **`user` 를 `agent` 위에 둔다**: 끊을 참조는 하나 적지만 `user` 가 첫 로그인에 에이전트를 만드는 구조가 굳고, `chat`, `mcp`, `people` 이 모두 `user` 를 아래로 본다.
- **`chat` 을 `orchestration` 위에 둔다**: `orchestration` 이 `chat` 을 쓰는 참조가 반대 방향보다 많아 끊을 것이 더 많다.
- **모델 선택 타입(`ModelChoice`, `ModelTier`)을 `usage` 에 둔다**: 옮길 것이 가장 적지만 모델 단계와 숨김, 기본 모델이 `usage` 의 것으로 읽힌다. 이 값들은 따로 커지는 영역이라 `model` 패키지를 따로 두었다.
- **저장소와 store 같은 `infra` 클래스가 다른 패키지의 port 를 바로 구현한다**: 당시 `LAYER_DIRECTION` 은 패키지를 넘어서도 `infra` 가 `application` 을 쓰는 것을 막았다. 그 뒤 [ADR-20261015 / package-layout](ADR-20261015-package-layout.md) 이 `infra` 가 `application.port` 를 쓰도록 층 방향을 고쳤다.
- **`CurrentUser` 가 역할 대신 관리자 여부만 갖는다**: 생성 호출 120여 곳이 바뀌고 권한 문자열을 만드는 자리가 역할 이름을 다시 적어야 한다.
- **`SecurityConfig` 를 새 최상위 패키지로 뺀다**: 필터 하나를 받으려고 패키지를 하나 만든다.

### 결과

- 얻는 것: 한 패키지를 고칠 때 함께 읽어야 하는 범위가 그 아래 패키지로 정해진다. 새 의존이 어느 방향이어야 하는지가 순서 하나로 답해진다. 스키마와 저장 값은 바뀌지 않는다.
- 감당할 것: port 인터페이스가 늘어 호출을 따라 읽을 때 구현을 한 번 더 찾아야 한다. 새 최상위 패키지를 만들 때마다 순서의 어느 자리인지 정해야 한다.
