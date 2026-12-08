# Phase 04. 문서와 품질 묶음

**Execution profile**: standard

## 목표

지금 동작을 적는 문서를 알림 도구와 도구 거절 기준으로 고치고, 이 계획 폴더를 지운다.

**범위 외**: PR9b 의 문서 개정(넣는 범위, 바로 로그인, 동의와 계정 고르기).

## 컨텍스트

**요구사항**: REQ25, REQ31

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8, PR9 나눔과 다른 문서" 표

- 기능 README 는 지금 동작만 적는다(ADR-20261102 / feature-loop). 상태 줄은 PR9b 가 남아 "일부 구현" 그대로다.
- 품질 묶음 `backend/core/src/main/resources/quality/bundles/in-chat-login.json` 의 `login-points-to-card` 문항(쿠팡 주문 내역)은 로그인하지 않은 평가 브라우저에서 비서가 로그인 화면을 만나 카드를 안내하는지 본다. 이 PR 뒤에는 비서가 `browser_login_needed` 를 불러야 같은 결과가 나오므로 그 문항이 이 PR 의 대화 회귀 문항이다. 새 문항은 더하지 않는다. 간편 로그인 단추만 있는 화면은 평가 브라우저에서 고정해 열 사이트가 없어 묶음으로 보지 못한다. PR 본문의 남은 범위에 적는다.

## 검토 반영

- 품질 묶음 `login-points-to-card` 문항의 기대에 `"tools":["browser_login_needed"]` 를 더해 비서가 알림 도구를 실제로 불렀는지 본다.
- 결정 표에 적을 것: 알림 도구의 탭 경계가 읽기와 조작과 같은 탭 목록이라는 까닭, 먼저 살펴보기 트리에서 받는 까닭(`service_connect` 와 달리 옛 신호가 그 트리에서도 카드를 냈다), 요소를 덜어 맞추는 판단 입력, 남는 위험(사이트 경로가 302 로 승인 주소에 가는 것, 실행 수 한도로 판단이 거절되면 조작도 거절되는 것).

## 작업 항목

### 1. 설계 문서

`docs/features/browser/in-chat-login/design.md`

- "PR1 에이전트 도구의 로그인 신호" 의 개정 줄을 "PR9a 에서 알림 도구로 바꿨다. 아래 판정 식 신호는 지웠다" 로 고치고, 줄과 `dedupe_key`, 열린 카드 가리키기 설명은 알림 도구에 그대로 쓰인다고 적는다. 판정 식 두 줄(계정 로그인 호스트 목록 포함)과 화면 글을 결과에 넣는 문단은 지운다.
- "PR9 비서의 로그인 알림": 인자 `{tab}` 를 `{tab_id}` 로, `BrowserAgentTabs` 를 "그 실행이 볼 수 있는 탭 목록(`BrowserTabControl.list` 의 범위)" 로 고친다. 판단이 실패하거나 상한이면 카드를 낸다는 줄과 `https` 가 아니면 거절한다는 줄, 먼저 살펴보기 트리에서도 받는다는 줄을 더한다. "`LoginForm.step` ... 을 지운다" 에서 `LoginForm.step` 은 카드 흐름의 기본 카드가 쓰므로 남긴다고 고친다.
- "PR9 비서 도구 거절": 거절 status(`login_screen`, `login_check_failed`), `UNREADABLE` 도 확인 못 함으로 거절, 구매 탭 허락보다 먼저 본다는 줄을 더한다.
- 결정 표에 위 세 가지(인자 이름, 실패하면 카드, `LoginForm.step` 남김)를 작성자 결정으로 더하거나 기존 DECISION43, DECISION44 에 개정 줄을 단다.

### 2. 기능 README 와 흐름

- `docs/features/browser/in-chat-login/README.md`: 처음 볼 곳에 알림 도구와 거절 파일을 더하고, "남은 것" 에서 PR9a 몫을 빼 PR9b 만 남긴다.
- `docs/features/browser/in-chat-login/flow.md`: 비서가 로그인 화면을 만나는 흐름을 알림 도구 기준으로 고친다(158줄 근처 "PR1 에이전트 도구의 로그인 신호" 를 가리키는 곳 포함).
- `docs/features/browser/agent-browser/design.md` 의 "PR2 막는 사이트" 와 "PR2 페이지 읽기": 읽기가 로그인 신호를 내지 않고, 로그인 화면이면 비서가 알림 도구를 부르며, 계정 로그인 호스트 목록은 없다고 고친다.
- 다른 문서에서 `BrowserLoginSignal`, `login_required`, `ACCOUNT_LOGIN`, `LoginPages.asks` 를 가리키는 곳을 찾아 고친다.

### 3. 계획 폴더 지우기

`docs/features/browser/in-chat-login/tasks/login-pr9/` 를 지운다(AGENTS.md "tasks 는 구현 문서만 담는다").

## 검증

```bash
git grep -n "BrowserLoginSignal\|ACCOUNT_LOGIN\|LoginPages.asks\|accountLogin" -- docs backend/core/src/main || true
node --test test/repo/doc-files.test.ts
node scripts/dev/check-local.ts --fast
```

**테스트 예외**: 문서만 고치는 phase 다. 위 검사가 문서 자리와 링크를 본다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/browser/in-chat-login/design.md` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/features/browser/in-chat-login/flow.md` | 수정 |
| `docs/features/browser/agent-browser/design.md` | 수정 |
| `docs/features/browser/in-chat-login/tasks/login-pr9/` 의 모든 파일 | 삭제 |
| `backend/core/src/main/resources/quality/bundles/in-chat-login.json` | 수정 |
