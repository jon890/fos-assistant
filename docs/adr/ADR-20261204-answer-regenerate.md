## ADR-20261204 / answer-regenerate: 마지막 답의 다시 생성은 같은 session 에 새 버전으로 쌓는다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `domain-policy`
- 이전 기록: [ADR-022](archive/ADR-022-답을-다시-생성하거나-메시지를-고치면-같은-session-에-새-버전으로-쌓는다.md). 사용자 메시지 수정을 없앤 결정은 [ADR-024](ADR-024-메시지-수정을-없애고-중지한-뒤-다시-보낸다.md) 가 갖는다.

### 결정

다시 생성은 대화의 마지막 답에만 연다. 원래 사용자 메시지의 글과 첨부로 같은 Hermes session 에 새 turn 을 보내고, 새 답이 이전 답을 `replaces_message_id` 로 가리킨다.
화면은 가장 최근 버전을 보이고 이전 버전으로 넘겨 볼 수 있게 한다. 이전 버전은 지우지 않는다.
실행 입력의 `instructions` 에 이것이 다시 생성이라고 적는다. 모델은 앞선 답을 본 채로 다시 쓰고, 그 사실을 숨기지 않는다.
같은 대화에서 도는 실행이 있으면 다시 생성을 거절한다.

### 맥락

대화의 맥락은 `conversation.hermes_session_id` 가 가리키는 Hermes session 이 갖는다. Hermes session 을 특정 지점으로 되감거나 나누는 경로는 확인하지 못했다. 그래서 되감지 않고 같은 session 에 쌓는다.

### 대안 기각

- **그 지점까지를 담은 새 대화를 만든다**: 원래 session 의 도구 결과와 요약을 옮길 수 없어 맥락이 같지 않고 입력 토큰이 는다.
- **마지막 답 밖에서도 연다**: 모델은 그 뒤의 대화를 모두 기억한다. 사용자는 그 지점부터 새로 시작했다고 믿게 된다.
- **Hermes session 을 나누는 방법을 먼저 조사한다**: 나눌 방법이 확인되면 이 ADR 을 대체한다.

### 결과

- 얻는 것: Hermes 를 고치지 않고 다시 생성을 쓴다. 이전 버전이 사라지지 않는다.
- 감당할 것: 버전마다 실행 한 번만큼 비용이 든다. 두 실행이 같은 session 에 겹치면 어느 답이 어느 질문의 것인지 모델도 모르므로 도는 실행이 있을 때는 거절한다.
- 현재 동작: [대화 README](../features/chat/chat/README.md) 의 다시 생성 절과 [`backend/docs/data-schema.md`](../../backend/docs/data-schema.md) 의 `replaces_message_id`.
