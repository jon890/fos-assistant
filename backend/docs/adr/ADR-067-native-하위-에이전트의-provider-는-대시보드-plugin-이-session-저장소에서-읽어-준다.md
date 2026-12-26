# ADR-067: 하위 에이전트가 쓴 provider 는 대시보드 plugin 이 Hermes 의 session 저장소를 읽어 알려 준다

**대시보드 plugin `dashboard-profile-api` 가 자식 session 한 줄의 provider 와 모델만 돌려주는 읽기 경로를 연다.**
Control Plane 은 그 값으로 자식의 금액을 환산한다.

## 왜

금액을 환산하려면 어느 provider 의 어떤 모델인지 알아야 한다.
Hermes 의 session API 는 provider 를 주지 않아, [ADR-062](ADR-062-native-하위-에이전트의-사용량과-금액은-재조회-작업-행에-적어-합계에-더한다.md) 가 적는 자식의 금액이 모두 비었다.

값은 Hermes 안에 있다. 2026-10-02 에 자식 session 115줄을 세어 보니 저장소의 줄마다 provider 가 적혀 있었다.
Hermes core 는 고치지 않으므로 plugin 으로 읽는다([ADR-001](../../../docs/adr/ADR-001-hermes를-런타임으로-두고-core를-고치지-않는다.md)).

## 정한 것

- **여는 경로**: `GET /api/profiles/<이름>/sessions/<session id>/provider` 하나다.
- **나가는 값**: provider 와 모델뿐이다. 대화 본문, system prompt, 토큰 수는 나가지 않고, 하위 에이전트의 session 이 아니면 답하지 않는다.
- **읽기 전용**: 저장소를 SQLite 의 읽기 전용 방식으로 연다. 이 경로가 저장소를 바꿀 수 없다.
- **먼저 쓰는 값**: session 응답에 provider 가 있으면 그것을 쓰고 이 경로를 부르지 않는다.
- **읽지 못할 때**: 자식이 끝난 뒤 10분 동안만 다시 부르고, 그 뒤에는 `PROVIDER_UNKNOWN` 으로 적는다. 금액을 짐작하지 않는다.
- **provider 를 바꿔 가며 돈 자식**: 값을 주지 않는다. 한 줄에 금액 하나를 적는 원장으로는 환산할 수 없다.

## 고르지 않은 방법

- **모델을 부를 때마다 plugin hook 이 provider 를 보낸다**: 호출마다 HTTP 를 한 번 더 기다리는데, 필요한 것은 자식이 끝난 뒤의 값 하나다.
- **`subagent_stop` hook 에서 받는다**: 이 hook 은 provider 를 넘기지 않는다.
- **API 응답을 감싸 provider 를 더한다**: Hermes core 를 고치는 것과 같다.
- **Hermes 의 `SessionDB` 를 가져다 쓴다**: 스키마가 낡았으면 쓰기 연결로 고치는 단계를 거친다. 값 하나를 읽는 길이 저장소를 바꿀 수 있게 된다.
- **Hermes 가 이 값을 줄 때까지 기다린다**: 기한이 없고, 그동안 금액이 모두 빈다.

## 감수하는 점

- Hermes 가 약속하지 않은 저장소의 표와 칸 이름에 기댄다. Hermes 버전을 올릴 때마다 다시 확인한다.
- 이름이 바뀌면 이 경로는 503 을 주고 자식은 가격 미확인으로 남는다. 틀린 금액이 적히지는 않는다.
- plugin 을 Control Plane 보다 먼저 배포해야 한다. 그 사이 읽지 못한 자식은 다시 조회하지 않는다.

## 기록

- 날짜: 2026-10-02 에 처음 적었다
- **status**: `accepted`
- 관련 문서: [자식 session 의 provider 는 저장소에만 있다](../../../hermes/docs/contract/delegation.md#자식-session-의-provider-는-저장소에만-있다), [plugin 경로의 계약](../../../hermes/README.md), [모델과 사용량 흐름](../../../docs/features/admin/model-usage/flow.md)
