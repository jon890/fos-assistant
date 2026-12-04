# Phase 05. 바뀐 동작을 책임 문서에 옮긴다

**Execution profile**: standard

## 목표

살펴보기 결과가 요약 알림 줄 대신 결과 메시지로 남는다는 것을 지금 동작 문서와 ADR 개정 줄에 옮기고, 기능 README 의 상태를 고친다.

**범위 외**: PR2 가 고칠 기본 대화 하나 설계.

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/proactive/check-result-message/design.md` 의 "함께 고칠 문서"

**테스트 예외**: 문서만 고친다. 문서 형식은 저장소 문서 테스트와 한국어 검사로 본다.

## 의도 메모

- 기능 README 는 지금 동작을 갖는다. 스펙과 설계를 다시 적지 않고 링크한다.
- 개정 줄은 날짜(2026-12-04)와 PR 이 아니라 기능 설계를 가리킨다. 계획서를 가리키지 않는다.

## 작업 항목

### 1. 지금 동작 문서

- `docs/features/proactive/proactive/README.md` 의 "대화에 남는 것": 요약 알림 줄을 결과 메시지로 바꾸고, 남기는 때를 다섯 칸 판정으로 고친다(단추 살펴보기도 새로 알릴 것이 없으면 남기지 않는다).
- `docs/features/proactive/check-result-message/README.md`: 상태를 구현 중으로, PR1 이 만든 지금 동작을 적는다. `covers:` 줄의 지운 `CheckRoomSummary.java` 를 `CheckResultLines.java`, `web/src/components/chat/result-message.tsx`, `web/src/lib/room.ts` 로 바꾼다.
- `docs/features/chat/history-removal/design.md` 의 "기본 대화의 요약 알림 줄(PR1)": 이 설계로 바뀌었다는 줄.
- `docs/features/proactive/personal-knowledge/design.md` 의 근거 지식 문서: 결과 메시지의 줄 종류 하나와 링크 종류 하나로 더한다고 고친다.
- `backend/docs/data-schema.md`: 옮긴 줄은 `[옮긴 결과] ` 와 `[결과 메시지] ` 두 머리로 알아본다.

### 2. ADR 개정 줄

`docs/adr/ADR-20261203-check-run-spot.md`, `docs/adr/ADR-20261130-room-results.md`, `backend/docs/adr/ADR-081-살펴보기-결과는-답-끝의-구조화-블록으로-받고-control-plane-이-검사해-그린다.md` 에 설계 표의 개정 줄을 단다.

### 3. 영역 목록

`node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

## 검증

```bash
node scripts/docs/move-features.ts
node --test test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/proactive/proactive/README.md` | 수정 |
| `docs/features/proactive/check-result-message/README.md` | 수정 |
| `docs/features/chat/history-removal/design.md` | 수정 |
| `docs/features/proactive/personal-knowledge/design.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/adr/ADR-20261203-check-run-spot.md` | 수정 |
| `docs/adr/ADR-20261130-room-results.md` | 수정 |
| `backend/docs/adr/ADR-081-살펴보기-결과는-답-끝의-구조화-블록으로-받고-control-plane-이-검사해-그린다.md` | 수정 |
| `docs/features/**/README.md` | 신규/수정 |
| `docs/features/README.md` | 수정 |
