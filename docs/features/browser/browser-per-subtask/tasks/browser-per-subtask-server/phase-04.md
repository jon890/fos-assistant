# Phase 04. 카드로만 그 일의 화면 열기

**Execution profile**: deep

## 목표

원격 화면은 입력을 부탁한 열린 카드에서만 열고, 그 카드의 일이 쓰는 브라우저만 보이고 조작된다.

**범위 외**: 대기 안내와 끝난 화면의 문구 다듬기는 다음 PR 이다.

## 컨텍스트

지금 화면 열기와 입력은 사용자 번호로 열린 화면 하나를 찾는다. 웹의 `web/src/components/browser/use-screen-stream.ts` 가 카드 번호 없이 부른다.

**요구사항**: REQ2, REQ6, REQ10

**근거 문서**: `docs/features/browser/browser-per-subtask/spec.md`, `docs/features/browser/browser-per-subtask/design.md`

## 의도 메모

- 서버만 먼저 배포하면 로그인 카드의 화면이 열리지 않는다. 그래서 웹을 같은 커밋 묶음에 넣는다.
- 가져오기와 돌려주기, 평소 보기 진입은 서버와 웹에서 함께 지운다.

## 작업 항목

### 1. 계약

`contracts/control-plane/browser.yaml` 의 화면 열기와 입력에 카드 번호를 필수로 두고 가져오기, 돌려주기, 만들기, 켜기 경로를 지운다. 생성 타입을 다시 만든다.

### 2. 서버 권한

카드의 주인, 열림, 단계, 만료, 만든 시각과 브라우저를 켠 시각을 화면을 열 때와 입력할 때마다 확인한다.

### 3. 웹 연결

로그인 카드와 넘기기 화면이 카드 번호를 보낸다. 답 안 브라우저 카드와 설정 화면의 보기 진입, 가져오기 띠를 지운다.

### 4. 테스트

`UserBrowserControllerTest` 에서 다른 일의 카드, 끝난 카드, 다른 사용자, 카드 없는 요청을 거절하는지 본다. 웹은 `use-screen-stream` 을 쓰는 브라우저 테스트를 두 폭에서 돌린다.

## 검증

```bash
orch slot heavy -- ./backend/gradlew -p backend :core:test --tests 'com.bifos.assistant.browser.presentation.*' --tests 'com.bifos.assistant.connector.handoff.*'
pnpm --dir web test
pnpm --dir web typecheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/browser.yaml` | 수정 |
| `contracts/control-plane/chat.yaml` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/**/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/**/*.java` | 수정 |
| `web/src/**/*.ts` | 수정 |
| `web/src/**/*.tsx` | 수정 |
| `web/packages/shared/src/lib/browser-api.ts` | 수정 |
| `web/test/**/*.ts` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/**/*.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/**/*.java` | 수정 |
