## ADR-20261228 / subscription-token-refresh: 갱신하는 구독 토큰은 Control Plane 만 갱신하고, 공용 계정과 다른 provider 이름으로 쓴다

**단추로 연결한 구독의 갱신 토큰은 Control Plane 만 갖고 갱신하며, Hermes 에는 곧 만료되는 접근 토큰만 우리 이름의 provider 로 준다.**

## 왜

ChatGPT 와 Grok 의 갱신 토큰은 쓸 때마다 바뀐다. 한 사용자의 비공개 에이전트가 여럿이면 profile 도 여럿이라, 저마다 갱신하면 서로의 로그인을 끊는다.

Hermes 의 기본 provider 는 profile 에 로그인이 없으면 공용 로그인으로 답한다.
제목을 짓는 보조 호출은 회사가 401 로 거절하면 주소만 보고 공용 로그인을 골라 다시 보낸다.
가짜 회사 서버로 재어 보니 막는 장치를 빼면 실제로 공용 토큰이 나갔다.

## 정한 것

- **갱신 토큰의 자리**: 주인의 데이터 key 로 암호화해 Control Plane 의 데이터베이스에만 둔다. Hermes 의 파일에는 쓰지 않는다.
- **갱신하는 곳**: Control Plane 하나다. 대시보드 plugin 은 부탁받은 갱신을 한 번 하고 결과를 돌려준다.
- **profile 에 쓰는 것**: 접근 토큰 한 줄이다. 도는 실행의 토큰이 만료되면 플러그인은 그 줄을 다시 읽기만 한다.
- **provider 이름**: 공용 계정이 쓰는 이름과 다른 이름을 우리가 만든 provider 플러그인으로 등록한다.
- **거절될 때**: 플러그인이 다른 로그인으로 바꾸기와 다른 provider 로 넘기기를 끈다. 토큰이 없으면 요청을 보내지 않고 실패한다.
- **지키는 방법**: Hermes 버전을 올릴 때 가짜 회사 서버가 받은 토큰을 세는 실측 검사와 계약 검사를 다시 통과한다.

## 고르지 않은 방법

- **갱신 토큰을 profile 마다 복사하기**: 한 profile 이 갱신하면 나머지의 로그인이 끊긴다.
- **사용자마다 로그인 파일 하나를 두고 profile 에서 링크하기**: 갱신 토큰이 평문 파일로 남고, 공용 로그인과 같은 provider 이름을 써야 한다.
- **Hermes 의 기본 provider 를 그대로 쓰기**: 개인 토큰이 빠지면 말없이 공용 계정으로 답한다.
- **Hermes core 를 고쳐 공용 로그인을 막기**: 버전을 올릴 때마다 우리 변경을 다시 맞춰야 한다.

## 감수하는 점

- **Control Plane 이 멈추면 갱신도 멈춘다**: 접근 토큰의 수명이 지나면 그 구독의 실행이 실패한다.
- **갱신한 답을 저장하기 전에 서버가 꺼지면 로그인을 잃는다**: 사용자가 다시 연결해야 한다.
- **갱신의 답만 잃을 수 있다**: 회사가 토큰을 바꾼 뒤 답이 끊기면, 옛 갱신 토큰으로 다시 시도해도 거절될 수 있다.
  그때는 사용자가 다시 로그인한다. 이 경우를 늘리지 않도록 갱신은 Control Plane 한 곳에서만 하고 plugin 과 Hermes 는 스스로 다시 시도하지 않는다.
- **우리가 돌볼 플러그인이 는다**: Hermes 의 훅 이름이나 뜻이 바뀌면 플러그인을 함께 고친다.

---

- **status**: `accepted`
- **날짜**: 2026-12-28
- **정한 사람**: 설계한 세션. 사용자가 [스펙](../features/admin/ai-subscription-providers/spec.md)과 설계를 확인했다
- **관련 문서**: [설계](../features/admin/ai-subscription-providers/design.md)
- **코드**: [Grok 구독 선언과 플러그인](../../hermes/model-providers/grok-subscription), [실측 검사](../../hermes/tests/live/grok_subscription/run.py)
- **다른 ADR**: 토큰을 어느 에이전트에서 쓰는지는 [ADR-20261201 / personal-subscription](ADR-20261201-personal-subscription.md) 이 갖는다
