# Phase 02. 알림 줄 링크와 문서

**Execution profile**: standard

## 목표

처음 채우기가 기본 대화에 남긴 알림 줄 끝의 `/memory` 링크를 웹이 단추로 그리고, 기능 README, 스키마 문서, 기억 README 를 지금 동작에 맞춘다.

**범위 외**: 지식 제안의 검토 목록(나 PR).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/proactive/personal-knowledge/design.md` 의 "처음 채우기(PR1)" 와 "다른 기능의 규칙 변경"

- 알림 줄 끝의 링크는 `web/src/components/chat/system-message.tsx` 의 `[내 브라우저 설정](/browser)` 처리와 같은 방식으로 그린다. 서버는 줄 끝에 ` [검토할 기억 열기](/memory)` 를 붙인다.

## 의도 메모

- 알림(`notification` 표)으로 만들지 않는다. 설계가 기본 대화의 알림 줄 하나로 정했고, 알림으로 만들면 웹 푸시가 함께 간다.

## 작업 항목

### 1. `web/src/lib/system-line-link.ts` 와 `web/src/components/chat/system-message.tsx`

알림 줄 끝의 링크를 읽는 순수 함수 `systemLineLink(content)` 를 새 파일로 빼고 `/browser` 와 `/memory` 두 끝맺음을 표로 둔다. `system-message.tsx` 는 그 함수를 쓴다. `web/test/unit/system-line-link.test.ts` 가 두 끝맺음과 링크 없는 줄을 본다.

### 2. 문서

- `docs/features/proactive/personal-knowledge/README.md`: 나눈 PR 표의 다 행을 구현됨으로, 지금 동작에 처음 채우기 단락을 더한다.
- `backend/docs/data-schema.md`: `knowledge_seed` 표.
- `docs/features/proactive/proactive/README.md`: 계기 목록에 `KNOWLEDGE_SEED` 한 줄.
- `docs/features/memory/memory/README.md`: 처음 채우기 트리의 기록 상한 5.

## 검증

```bash
cd web && node --test test/unit/system-line-link.test.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/system-message.tsx` | 수정 |
| `web/src/lib/system-line-link.ts` | 신규 |
| `web/test/unit/system-line-link.test.ts` | 신규 |
| `docs/features/proactive/personal-knowledge/README.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/proactive/proactive/README.md` | 수정 |
| `docs/features/memory/memory/README.md` | 수정 |
