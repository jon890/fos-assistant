# ADR-001: Hermes 는 고치지 않고 실행 엔진으로만 쓴다

- **status**: `accepted`

**에이전트 실행은 Hermes Agent 에 맡기고 그 코드(core)는 한 줄도 고치지 않는다. 우리 서비스는 그 앞에서 사용자와 권한, 기록을 맡는 Control Plane 이 된다.**

## 왜

Hermes 는 도구, 스킬, 하위 에이전트, 대화 이어 가기(session)를 이미 갖췄다. 가족용 비서에 필요한 실행 기능은 대부분 여기 있다.

그런데 Hermes 를 고쳐 쓰면 새 버전이 나올 때마다 우리 수정본을 다시 얹어야 한다. 예를 들어 하위 에이전트의 끝을 알리는 코드를 core 에 넣으면, 그 부분이 바뀐 버전으로 올릴 때마다 손으로 다시 맞춘다.

## 정한 것

- **쓰는 확장 지점**: profile 설정, HTTP API, plugin hook 만 쓴다.
- **Control Plane 이 맡는 것**: 사용자, Memory 접근 권한, AI 계정 연결, 모델 고르기, 사용량 집계다.
- **Hermes 를 고쳐야 할 것 같을 때**: 아래 순서로 먼저 찾는다.
  1. profile 설정으로 되는가
  2. Runs API 나 다른 HTTP 경로로 되는가
  3. plugin hook 으로 되는가
  4. 셋 다 아니면 상류에 제안한다

## 고르지 않은 방법

- **Hermes 를 fork 해 고친다**: 상류를 따라가는 비용이 계속 든다.
- **에이전트 실행을 직접 만든다**: 도구와 하위 에이전트를 다시 만들어야 한다.
- **Hermes 를 라이브러리로 품는다**: Python 런타임과 Java 서비스가 한 배포 단위로 묶인다.

## 감수하는 점

- Hermes 가 주지 않는 값은 우리도 갖지 못하거나 plugin 으로 따로 받아야 한다.
- plugin 이 기대는 hook 의 동작이 바뀔 수 있어 Hermes 를 올릴 때마다 [계약 문서](../../hermes/docs/contract/INDEX.md)를 다시 확인한다.

---

- 날짜: 2026-09-17
- 지키는 규칙: [rule-63](../code-rules/rule-63.md)
- 관련 결정: 설치하는 plugin 을 어디에 두는지는 [ADR-041](ADR-041-hermes-에-설치하는-plugin-과-profile-틀은-이-저장소가-소유한다.md), 다른 실행 엔진을 붙이는 경계는 [ADR-20261121 / acp-runtime](ADR-20261121-acp-runtime.md) 이 정한다.
