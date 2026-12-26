## ADR-046: 운영 비밀은 다른 칸으로 선언하게 하고, 안전하게 넘길 길이 생길 때까지 받지 않는다

**운영자가 주는 비밀은 `operator_env` 가 아니라 `operator_secrets` 칸에 선언한다. 지금은 이 칸이 비어 있지 않은 플러그인을 카탈로그에 올리지 않는다.**

## 왜

`operator_env` 의 값은 플러그인을 붙일 때 사용자 profile 의 설정과 설치 기록에 그대로 복제된다.
서비스 주소는 복제돼도 되지만, 서비스 계정 key 를 같은 칸에 적으면 사용자마다 원문이 디스크에 남는다.

값 대신 `${이름}` 참조만 두는 방법도 막혀 있다.
여러 profile 을 함께 띄우는 Hermes gateway 는 그 profile 에 없는 이름을 프로세스 env 에서 찾지 않는다. 다른 profile 의 값이 새지 않게 하려는 설계다.

## 정한 것

- **운영 설정**: `operator_env` 에는 서비스 주소처럼 비밀이 아닌 값만 둔다.
- **운영 비밀**: `operator_secrets` 에 이름만 선언한다. 원문은 사용자 profile, 설치 기록, 설정 백업, 데이터베이스, 응답 어디에도 두지 않는다.
- **지금의 동작**: `operator_secrets` 를 쓴 플러그인은 검증에서 거절하고 까닭을 로그에 남긴다.
- **여는 조건**: 운영 비밀이 필요한 플러그인이 생기면 Hermes 의 외부 비밀 저장소 기능부터 조사한다.

## 고르지 않은 방법

- **`operator_env` 에 함께 둔다**: 원문이 사용자 profile 마다 복제된다.
- **사용자 profile 의 `.env` 에 쓴다**: 원문이 profile 마다 남고, 값을 바꿀 때 모든 profile 을 고쳐야 한다.
- **연결 확인에서만 지원한다**: 확인은 통과하는데 실제 실행은 실패하는 플러그인이 된다.
- **Hermes 의 전역 이름 목록을 고친다**: Hermes core 는 고치지 않는다.

## 감수하는 점

- 운영 비밀이 필요한 플러그인은 지금 붙일 수 없다.
- `operator_env` 에 비밀을 잘못 적었는지는 코드가 알 수 없다. 운영자가 지킨다.

## 기록

- **날짜**: 원문에 없음
- **status**: `accepted`
- **정한 사람**: 원문에 없음
- **관련 코드**: [`connector_manifest.py`](../../../hermes/plugins/dashboard-profile-api/connector_manifest.py)
- **형식**: [플러그인 만들기](../../README.md) 의 「assistant.json」
