# Phase 01. 대화 안에 로그인 원격 화면 열기

**Execution profile**: standard

## 목표

플러그인이 요청한 로그인을 답 아래 카드에서 원격 화면으로 마친 뒤 맡긴 일을 잇는다.

**범위 외**: 아이디·비밀번호·인증번호 입력 칸, 로그인 전용 탭과 중계 보호, 에이전트 도구의 로그인 감지. 같은 기능의 후속 PR에서 함께 진행한다.

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/in-chat-login/spec.md`, `docs/features/in-chat-login/design.md`

`ConnectorHandoffs`가 돌려주는 실행 번호로 카드를 답에 붙인다. 원격 화면과 넘기기를 닫는 API를 재사용한다.

## 의도 메모

- 카드를 연 답을 찾지 못하면 대화 흐름 끝에 둔다. 로그인 카드는 「할 일」 집계에서 제외한다.

## 작업 항목

### 1. 대화의 로그인 넘기기를 답 아래에 붙인다

열린 로그인 넘기기의 실행 번호를 웹에 전한다. 알림으로 들어올 때 해당 카드로 이동하고 옆 패널은 열지 않는다.

### 2. 로그인 원격 화면에서 맡긴 일을 잇는다

카드가 기존 원격 화면의 탭을 연다. 「다 했어요」는 기존 닫기 API에서 처음 닫은 경우에만 정해 둔 글을 보낸다. `web/test/browser/login-card.spec.ts`와 `web/test/unit/notification.test.ts`로 확인한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorHandoffEndpointTest' --tests '*ElsewhereWaitsTest'
cd web && pnpm test:browser login-card.spec.ts handoff-card.spec.ts
node scripts/dev/check-local.ts --fast
```

실행할 때는 무거운 검사 대기열로 감싼다.

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/**` | 수정 (카드와 집계) |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffEndpointTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/ElsewhereWaitsTest.java` | 수정 |
| `web/src/components/chat/**` | 신규·수정 (대화의 카드) |
| `web/src/lib/handoff.ts` | 수정 |
| `web/src/lib/notification.ts` | 수정 |
| `web/test/unit/notification.test.ts` | 수정 |
| `web/test/browser/login-card.spec.ts` | 신규 |
| `web/test/browser/*.spec.ts` | 수정 (다른 넘기기 카드 검증) |
| `docs/features/in-chat-login.md` | 수정 |
| `docs/features/in-chat-login/design.md` | 수정 |

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 열린 로그인 넘기기가 있는 대화 | 알림에서 들어가 답 아래 카드를 열고 원격 화면에서 완료한다 | 해당 탭이 화면에 보이고, 로그인을 마치면 정해 둔 글을 한 번만 보낸다 | 테스트 브라우저와 합성 넘기기 | worker | 없음 | PR 전 |
| REQ1 | 실제 사이트의 로그인 넘기기 | 대화 안 카드의 원격 화면에서 로그인하고 완료한다 | 에이전트가 맡긴 일을 잇는다 | 배포한 환경 | 코디네이터 | 배포 후 사람 계정 | PR 뒤 |
