# Phase 04. 다른 기능 문서에 원 배지가 없어진 것을 적고 계획서를 지운다

**Execution profile**: standard

## 목표

설계 "다른 기능의 규칙 변경" 표의 PR2 행을 반영하고, 이 기능 README 의 상태와 지금 동작을 고친다. 구현을 마친 계획서를 지운다.

**범위 외**: 코드.

## 컨텍스트

**요구사항**: REQ6, REQ7

**근거 문서**: `docs/features/chat/assistant-presence/design.md` 의 "다른 기능의 규칙 변경"

- PR2 행의 원본: `docs/features/chat/agent-avatar/spec.md`(DECISION1, DECISION27 의 맨 위 `고침:` 줄), `docs/features/chat/agent-avatar/design.md`("캐릭터 색과 배지(PR3)"), `web/docs/code-architecture.md`(색 표와 부품 자리), `docs/features/agent/agent-team/spec.md` DECISION3, `docs/features/agent/agent-team/design.md`(REQ2 줄, 화면 자리 표, 결과 줄 이름표 문단, 기본 비서 판정 문단), `docs/features/agent/agent-team/README.md`(이름표 표, 목록 응답 `primary` 문단), `docs/features/chat/agent-avatar/README.md`(이모지 이름표 줄, 전문 에이전트 배지 줄), `docs/features/chat/chat/README.md`(답 이름표 줄), 이 기능의 README.
- 원본마다 이미 있는 `고침:` 줄 형식을 따른다(PR1 이 단 줄이 예시다).

## 작업 항목

### 1. 원본 문서의 개정 줄과 지금 동작

위 원본마다 "이름표가 원 배지가 아니라 젤리이고, 이모지를 고르지 않으면 배지 없는 색 젤리다", "관리자 목록에도 주인 기준 `primary` 가 있다" 를 해당 자리에 적는다.

### 2. 이 기능 README

`상태:` 줄을 `구현됨` 으로 바꾸고 PR2 의 지금 동작을 적는다. `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

### 3. 계획서 삭제

`docs/features/chat/assistant-presence/tasks/jelly-name-tags/` 를 지운다.

## 검증

```bash
node --test test/repo/doc-files.test.ts test/repo/doc-links.test.ts test/repo/doc-references.test.ts test/repo/doc-code-references.test.ts
```

**테스트 예외**: 문서만 바꾸므로 새 테스트가 없다. 문서 검사 테스트를 돌린다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/chat/agent-avatar/spec.md` | 수정 |
| `docs/features/chat/agent-avatar/design.md` | 수정 |
| `docs/features/chat/agent-avatar/README.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
| `docs/features/agent/agent-team/spec.md` | 수정 |
| `docs/features/agent/agent-team/design.md` | 수정 |
| `docs/features/agent/agent-team/README.md` | 수정 |
| `docs/features/chat/assistant-presence/README.md` | 수정 |
| `docs/features/chat/README.md` | 수정 |
| `docs/features/README.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
