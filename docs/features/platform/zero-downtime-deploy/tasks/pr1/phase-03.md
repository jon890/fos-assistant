# Phase 03. 정상 종료와 SSE 먼저 끝내기

**Execution profile**: standard

## 목표

Control Plane 을 내릴 때 처리 중인 짧은 요청은 마저 끝내고, 열린 SSE 연결이 정상 종료를 붙잡지 않게 먼저 끝낸다.

**범위 외**: 받지 않기 상태(phase 1, 2).

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/platform/zero-downtime-deploy/design.md` 의 "정상 종료"

- SSE 를 만드는 곳은 `chat/turn/presentation/ChatEventStreams`(두 곳), `notification/presentation/NotificationEventStreams`, `browser/presentation/BrowserScreenStream` 이다. `ChatController` 의 스트림 응답도 `ChatEventStreams` 를 거친다.
- `browser` 와 `notification` 은 층 순서에서 `deploy` 아래라 `deploy` 를 부르지 못한다. 그래서 등록 자리 `SseShutdown` 은 모든 층이 쓰는 `shared` 에 둔다(`shared/web/SseShutdown`). 설계의 자리 표를 같은 커밋에서 고친다.

## 의도 메모

- `SmartLifecycle` 의 phase 를 웹 서버 정상 종료(`WebServerGracefulShutdownLifecycle`)보다 늦게 시작해 먼저 멈추게 한다. `stop` 은 등록된 emitter 를 모두 `complete` 한다.
- 시한은 `spring.lifecycle.timeout-per-shutdown-phase: 20s` 로 둔다. 운영의 컨테이너 정지 대기는 이보다 길게 두라고 운영 요청에 넣는다.

## 작업 항목

### 1. `shared/web/SseShutdown` 과 등록

등록과 끝날 때 빼기, `stop` 에서 모두 끝내기. 네 SSE 원본이 만들 때 등록한다.

### 2. 설정

`server.shutdown: graceful`, `spring.lifecycle.timeout-per-shutdown-phase`.

### 3. 테스트

`SseShutdownTest`: 등록한 emitter 가 `stop` 뒤 끝나고, 끝난 emitter 는 빠진다. 설정 값을 확인한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*SseShutdown*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/shared/web/SseShutdown.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatEventStreams.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/notification/presentation/NotificationEventStreams.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/presentation/BrowserScreenStream.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/java/com/bifos/assistant/shared/SseShutdownTest.java` | 신규 |
