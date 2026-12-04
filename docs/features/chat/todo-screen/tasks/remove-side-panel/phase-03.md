# Phase 03. 문서와 ADR

**Execution profile**: standard

## 목표

옆 패널이 없어지고 넘기기 원격 화면이 카드 자리로 옮긴 지금 동작을 책임 문서와 ADR 에 남긴다.

**범위 외**: 코드 변경(phase 01, 02). 서버와 넘기기 계약([ADR-20261111 / connector-handoff](../../../../../adr/ADR-20261111-connector-handoff.md))은 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ6, REQ7, REQ8

**근거 문서**: `docs/features/chat/todo-screen/design.md` 의 "다른 기능 문서의 개정" 표와 "결정" 의 ADR 두 줄, `docs/adr/INDEX.md` 의 작성과 정렬 규칙

## 작업 항목

### 1. ADR

- `web/docs/adr/ADR-20261204-no-side-panel.md`: 대화 옆 할 일 패널을 없애고 할 일과 완료한 일은 메인 내비게이션 "할 일" 화면에서 본다. [ADR-20261204 / side-panel-tasks](../../../../../../web/docs/adr/archive/ADR-20261204-side-panel-tasks.md) 를 전체 대체한다.
- `web/docs/adr/ADR-20261204-handoff-in-card.md`: 넘기기 원격 화면은 그 카드 자리(1024px 미만 전체 화면)에서 펼치고 한 번에 하나만 펼친다. [ADR-20261204 / handoff-panel](../../../../../../web/docs/adr/archive/ADR-20261204-handoff-panel.md) 을 전체 대체한다.
- 대체한 둘은 status 를 `superseded` 로 바꿔 `web/docs/adr/archive/` 로 옮기고 `web/docs/adr/INDEX.md` 의 목록과 보관 표를 고친다. 옮긴 ADR 을 가리키는 링크(`docs/adr/ADR-20261111-connector-handoff.md`, `docs/adr/INDEX.md`, 기능 문서, 테스트 주석)를 새 자리나 새 ADR 로 고친다.

### 2. 다른 기능 문서의 개정 줄과 지금 동작

설계의 "다른 기능 문서의 개정" 표의 PR2 줄을 모두 고친다.

- `docs/features/chat/single-chat-ui/spec.md` 의 DECISION53, DECISION19 와 `design.md` 의 DECISION36 에 개정 줄
- `docs/features/chat/chat-flow-only/spec.md` 의 REQ6 개정 줄, `README.md` 의 "옆 패널 할 일 탭" 절과 카드 자리 표의 옆 패널 칸
- `docs/features/browser/user-browser/README.md` 의 "대화 위 화면" 을 카드 자리의 원격 화면으로 다시 쓴다
- `docs/features/proactive/attention/README.md` 의 알림 갈 곳(넘기기 알림이 그 카드로 간다)
- `docs/features/browser/in-chat-login/design.md` 의 "PR1 카드의 자리(웹)" 개정 줄
- `web/docs/code-architecture.md` 의 위 막대 "할 일" 단추, 옆 패널 그림, 탭 바를 숨기는 곳

### 2-1. 옆 패널을 지금 동작으로 적은 그 밖의 문서

`docs/features/connectors/connector-policy/README.md`(끝난 저장이 옆 패널에 남는다는 줄과 옮길 ADR 링크), `docs/features/chat/assistant-presence/README.md`, `docs/features/chat/app-shell/README.md`, `docs/features/chat/single-chat-ui/README.md`, `docs/features/chat/chat/README.md`, `docs/prd.md` 의 옆 패널과 "할 일" 단추 줄을 지금 동작으로 고친다. 옮기는 ADR 을 가리키는 `web/docs/adr/archive/ADR-20261112-handoff-drawer.md`, `web/docs/adr/archive/ADR-20261113-todo-tab.md` 의 링크도 고친다. 설계 검증 전략의 REQ8 줄이 가리키는 보관함 진입 테스트를 `room-follow-ups.spec.ts` 로 고친다.

### 3. 이 기능의 README 와 설계

- `docs/features/chat/todo-screen/README.md` 의 `상태:` 를 `구현됨` 으로, 지금 동작에 옆 패널이 없고 넘기기 원격 화면이 카드 자리라는 것을, "아직 하지 않은 것" 을 지운다. `covers:` 를 확인한다.
- `docs/features/chat/todo-screen/design.md` 첫 머리의 "PR2 는 아직이다" 를 고친다.
- `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

### 4. 계획 폴더 지우기

이 PR 은 경로를 지우고 화면 흐름을 바꾸므로 `검사:전체` 라벨 대상이다(설계 "검증 전략"). PR 본문에 적고 코디네이터에게 라벨을 요청한다.

이 계획 폴더 `docs/features/chat/todo-screen/tasks/remove-side-panel/` 를 마지막 커밋에서 지운다.

## 검증

```bash
node --test test/repo/adr-index.test.ts test/repo/doc-files.test.ts
node scripts/dev/check-local.ts --fast
```

**테스트 예외**: 문서만 바꾸는 phase 다. 저장소 문서 검사가 링크와 목록을 본다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/docs/adr/ADR-20261204-no-side-panel.md` | 신규 |
| `web/docs/adr/ADR-20261204-handoff-in-card.md` | 신규 |
| `web/docs/adr/archive/ADR-20261204-side-panel-tasks.md` | 신규 (옮김) |
| `web/docs/adr/ADR-20261204-side-panel-tasks.md` | 삭제 (옮김) |
| `web/docs/adr/archive/ADR-20261204-handoff-panel.md` | 신규 (옮김) |
| `web/docs/adr/ADR-20261204-handoff-panel.md` | 삭제 (옮김) |
| `web/docs/adr/INDEX.md` | 수정 |
| `docs/adr/ADR-20261111-connector-handoff.md` | 수정 |
| `docs/features/chat/single-chat-ui/spec.md` | 수정 |
| `docs/features/chat/single-chat-ui/design.md` | 수정 |
| `docs/features/chat/chat-flow-only/spec.md` | 수정 |
| `docs/features/chat/chat-flow-only/README.md` | 수정 |
| `docs/features/browser/user-browser/README.md` | 수정 |
| `docs/features/proactive/attention/README.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
| `docs/features/chat/todo-screen/README.md` | 수정 |
| `docs/features/chat/todo-screen/design.md` | 수정 |
| `docs/features/connectors/connector-policy/README.md` | 수정 |
| `docs/features/chat/assistant-presence/README.md` | 수정 |
| `docs/features/chat/app-shell/README.md` | 수정 |
| `docs/features/chat/single-chat-ui/README.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
| `docs/prd.md` | 수정 |
| `web/docs/adr/archive/ADR-20261112-handoff-drawer.md` | 수정 |
| `web/docs/adr/archive/ADR-20261113-todo-tab.md` | 수정 |
| `docs/adr/INDEX.md` | 수정 (옮긴 ADR 링크) |
| `docs/features/chat/README.md` | 수정 (영역 목록 상태) |
| `docs/features/chat/mobile-default-chat/README.md` | 수정 (covers) |
| `docs/features/connectors/naver-shopping/design.md` | 수정 (지운 파일 이름) |
