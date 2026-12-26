# ADR-20261202 / repo-and-runtime-boundary: 저장소 하나에 백엔드와 웹을 두고 백엔드는 Java 로 만든다

- **status**: `accepted`

**저장소 하나를 `backend/` 와 `web/` 으로 나눠 쓴다. Control Plane 은 Java 로 만들고 Hermes 와는 HTTP 로만 만나며, Redis 와 메시지 큐, vector 데이터베이스를 두지 않는다.**

## 왜

기존 개인 서비스가 이미 Java, Spring Boot, Next.js 로 돌고 있었다. 새 기술을 고르면 배포와 운영 방식을 하나 더 익혀야 한다.

백엔드와 웹이 주고받는 모양은 자주 바뀐다. 예를 들어 응답에 칸 하나를 더할 때 저장소가 둘이면 PR 을 둘 맞춰야 한다.

## 정한 것

- **저장소**: 하나로 두고 안에서 모듈로 나눈다.
- **Control Plane 의 언어**: Java 다. Hermes 는 Python 이지만 HTTP 로만 부르므로 같은 언어일 필요가 없다.
- **비동기 실행**: Hermes 의 Runs API 가 제출과 조회로 나뉘어 있어 우리 쪽에 작업 큐를 두지 않는다.
- **vector 검색**: 전용 데이터베이스를 두지 않는다. 까닭은 [ADR-20261015 / memory-hybrid-selection](../../backend/docs/adr/ADR-20261015-memory-hybrid-selection.md) 이 갖는다.

## 고르지 않은 방법

- **웹과 백엔드를 저장소 둘로 나눈다**: 주고받는 모양이 자주 바뀌는 동안에는 두 저장소를 계속 맞춰야 한다.
- **백엔드를 Python 으로 만든다**: Hermes 와 언어가 같다는 것 말고 이점이 없다.
- **Redis 나 메시지 큐로 작업 큐를 만든다**: 실행은 Hermes 가 이미 맡는다.

## 감수하는 점

- Hermes 와는 HTTP 로 열린 만큼만 쓸 수 있다.

---

- 날짜: 2026-12-02
- 관련 문서: 모듈의 경계는 [`docs/code-architecture.md`](../code-architecture.md) 가 갖는다. 의존성은 `backend/build.gradle.kts` 와 `web/package.json` 에 있다.
