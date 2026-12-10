# Phase 03. 다른 기능 문서와 흐름 문서를 새 화면에 맞춘다

**Execution profile**: standard

## 목표

설계 "다른 기능 문서의 고침" 표가 2번에 둔 본문 개정과, `/browser` 화면을 지금 동작으로 적은 문서를 고친다.

**범위 외**: 지시서 경로 밖의 루트 `README.md`, `README.ko.md`, `connectors/` 의 글(네이버 쇼핑 README, 커리어 플러그인 안내 글)은 다음 일로 넘긴다. 지난 결정과 측정 기록에 남은 `/browser` 언급(보관 ADR, 지난 설계의 결정 근거)은 그때의 기록이라 고치지 않는다.

## 컨텍스트

**요구사항**: REQ9, REQ10

**근거 문서**: `docs/features/browser/handoff-screen/design.md` 의 "다른 기능 문서의 고침"

## 작업 항목

### 1. 다른 영역 스펙 셋의 본문 개정 문장

- `docs/features/connectors/chat-service-connection/spec.md`: REQ4 의 마지막 문장(설정의 "내 브라우저")과 DECISION19 의 링크에 `개정(handoff-screen 스펙 2026-12-09)` 문장을 붙인다. 머리 고침 줄의 "(아직 구현하지 않았다)" 를 지운다.
- `docs/features/chat/app-shell/spec.md`: REQ4 의 "연결" 묶음과 주소 목록에서 `/browser` 를 빼는 개정 문장. 고침 줄 정리.
- `docs/features/chat/single-chat-ui/spec.md`: REQ3, DECISION19 의 탭 바를 숨기는 곳에서 `/browser` 를 빼는 개정 문장. 고침 줄 정리.

### 2. 지금 동작을 적은 문서

- `docs/features/browser/user-browser/flow.md`: 사용자가 `/browser` 에서 만들고 켜는 설명, 도구 줄과 시작 주소 설명, "내 브라우저" 화면에서 켜는 길, `user-browser-screen.spec.ts` 가 보는 것을 새 꼴(연결 화면의 브라우저 칸, 무대 모드만)로 고친다.
- `docs/features/browser/user-browser/README.md`: covers 의 `web/src/app/browser/` 를 지우거나 새 칸 파일로 바꾼다.
- `web/docs/code-architecture.md`: 주소 표의 `/browser`, 탭 바를 숨기는 곳, 설정 틀 주소 목록.
- `docs/features/browser/agent-browser/flow.md`, `docs/features/browser/in-chat-login/flow.md`, `docs/features/platform/users/flow.md`, `docs/features/proactive/attention/flow.md`: `/browser` 를 지금 화면으로 적은 줄.
- `web/docs/adr/ADR-20261210-handoff-stage.md`: "메뉴의 `/browser` 화면은 이 결정에 들지 않고 지금 꼴이다" 를 고친다.
- `docs/features/browser/handoff-screen/README.md`: 2번 구현을 적고 상태 줄을 맞춘다. 배포 뒤 사람 확인에 브라우저 칸 확인 한 줄을 더한다.

## 검증

```bash
node scripts/dev/check-local.ts --fast
grep -rn '/browser`' docs/features/browser/user-browser/flow.md web/docs/code-architecture.md
```

**테스트 예외**: 문서만 바꾼다. 문서 검사는 `check-local.ts --fast` 가 돈다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/connectors/chat-service-connection/spec.md` | 수정 |
| `docs/features/chat/app-shell/spec.md` | 수정 |
| `docs/features/chat/single-chat-ui/spec.md` | 수정 |
| `docs/features/browser/user-browser/flow.md` | 수정 |
| `docs/features/browser/user-browser/README.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
| `docs/features/browser/handoff-screen/README.md` | 수정 |
| `docs/features/browser/agent-browser/flow.md` | 수정 |
| `docs/features/browser/in-chat-login/flow.md` | 수정 |
| `docs/features/platform/users/flow.md` | 수정 |
| `docs/features/proactive/attention/flow.md` | 수정 |
| `web/docs/adr/ADR-20261210-handoff-stage.md` | 수정 |
