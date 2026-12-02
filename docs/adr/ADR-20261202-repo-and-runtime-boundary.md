## ADR-20261202 / repo-and-runtime-boundary: 저장소 하나에 backend 와 web 을 두고, Control Plane 은 Java 로 만들어 Hermes 를 HTTP 로만 쓴다

- **status**: `accepted`
- **decision-type**: `architecture`
- Date: 2026-12-02
- **현재 규칙의 원본**: 모듈 경계는 [`docs/code-architecture.md`](../code-architecture.md), 의존성은 `backend/build.gradle.kts` 와 `web/package.json` 이 갖는다
- **결정**: 저장소는 하나로 두고 안에서 `backend/` 와 `web/` 으로 나눈다. Control Plane 은 Python 이 아니라 Java 로 만들고 Hermes 는 HTTP 로만 쓴다. Redis, 메시지 큐, vector 데이터베이스를 두지 않는다
- **옮겨 온 곳**: [ADR-005](archive/ADR-005-기존-개인-저장소의-스택을-그대로-쓴다.md) 의 결정 가운데 오래 남길 것만 옮겼다. 원본의 당시 맥락과 작업 기록은 원본에 남는다

### 맥락

가족 단위로 쓰는 기존 개인 서비스가 이미 Java 와 Spring Boot, Next.js 로 돌고 있었다.
새 스택을 고르면 배포와 운영 방식을 하나 더 익혀야 한다.
에이전트 실행은 Hermes 가 맡고, 이 저장소는 그 앞의 Control Plane 과 웹을 만든다.

### 대안 기각

- **프런트와 백엔드를 저장소 둘로 나눈다**: 초기에는 둘 사이의 계약이 자주 바뀌어 두 저장소를 계속 맞춰야 한다. 계약이 굳으면 그때 나눈다.
- **백엔드를 Python 으로 만든다**: Hermes 와 언어가 같다는 것 말고 이점이 없다. Hermes 를 HTTP 로만 쓰므로 같은 언어로 얻는 것이 없고, 운영과 익숙함은 Java 쪽이 앞선다.
- **Redis, 메시지 큐를 두고 비동기 작업 큐를 만든다**: 실행은 Hermes 가 맡고, Runs API 자체가 제출과 조회로 나뉘어 있어 우리 쪽에 비동기 작업 큐가 필요 없다. vector 데이터베이스를 두지 않는 까닭은 [ADR-20261015 / memory-hybrid-selection](../../backend/docs/adr/ADR-20261015-memory-hybrid-selection.md) 이 갖는다.

### 결과

- 얻는 것: 기존 서비스와 같은 방식으로 배포하고 운영한다. 자주 바뀌는 계약을 한 저장소 안에서 backend 와 web 이 함께 맞춘다. 운영할 저장소가 늘지 않는다.
- 감당할 것: Hermes 와는 HTTP 계약으로만 만난다. 계약이 굳어 저장소를 나누기로 하면 새 ADR 로 이 결정을 대체한다.
