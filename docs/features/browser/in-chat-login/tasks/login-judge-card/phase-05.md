# Phase 05. 로그인 넘기기의 도구 결과 글과 문서

**Execution profile**: standard

## 목표

플러그인이 로그인 넘기기를 내고 Control Plane 이 카드를 받으면, 비서가 받는 도구 결과 글이 "내 브라우저" 대신 그 대화의 로그인 카드를 가리키게 한다. 기능 README 와 설계, 계약 문서를 맞춘다.

**범위 외**: 비서 신호를 알림 도구로 바꾸는 것(PR9).

## 컨텍스트

**요구사항**: REQ22

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8 단계와 카드" 의 2026-12-05 줄

- 넘기기 알림은 `hermes/plugins/fos-ctx/handoff.py` 의 `report_handoff`, 결과 글 바꾸기는 `hooks.py` 의 플러그인 도구 결과 후처리다. 다시 로그인했으면 이미 `RELOGGED_RESULT` 로 바꾼다.
- Control Plane 의 넘기기 기록 입구(`ConnectorHandoffController.record`)는 카드를 만들지 않아도(대화 밖 실행, 같은 호출의 두 번째 알림) 200 과 빈 본문을 준다. 그래서 카드를 만든 로그인 넘기기에만 `{"card": true}` 를 주고, 플러그인은 그 칸이 있을 때만 글을 바꾼다. 없으면 플러그인의 원래 글이 "내 브라우저" 를 안내한다.

## 의도 메모

- 플러그인마다 글을 고치지 않고 fos-ctx 한 곳에서 바꾼다. 카드를 실제로 받은 때만 바꿔야 하기 때문이다.
- 모델 지시문과 같은 무게라 PR 에 `검사:전체` 라벨을 붙인다.

## 작업 항목

### 1. `hermes/plugins/fos-ctx/handoff.py`, `hooks.py`

로그인 넘기기 알림의 답에 `card: true` 가 있으면 `REPORTED_LOGIN` 을 돌려주고, 후처리가 정해 둔 글 `LOGIN_CARD_RESULT` 로 바꾼다.

### 1-1. `ConnectorHandoffController.record`

기록한 로그인 넘기기(대화 안, 처음 기록)가 다시 로그인하지 않았으면 `{"card": true}` 를 돌려준다. 옛 플러그인은 모르는 칸을 무시한다.

### 2. 테스트

`hermes/tests/test_fos_ctx.py` 의 넘기기 테스트에 로그인 넘기기 결과 글과, 알림 실패나 `card` 칸이 없을 때 원래 글이 남는 경우를 더한다. `ConnectorHandoffControllerTest` 에 대화 안 로그인 넘기기는 `card: true`, 대화 밖 실행은 빈 본문인 사례를 더한다.

### 3. 문서

기능 README 의 지금 동작, 설계 "PR8 화면 요약" 의 요소 번호 방식과 "PR8 단계와 카드" 의 PR8a2 개정 줄(단추 쓰임 값과 웹의 이름, 단추 글 80자, 간편 로그인 본문 `{name, label}` 유지), fos-ctx README 를 고친다.

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p "test_fos_ctx.py"
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*ConnectorHandoffControllerTest'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/**/*.java` | 수정 |
| `hermes/plugins/fos-ctx/handoff.py` | 수정 |
| `hermes/plugins/fos-ctx/hooks.py` | 수정 |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `hermes/tests/test_fos_ctx.py` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
