# Phase 02. 실행 트리의 판단 줄과 브라우저 테스트, 문서

**Execution profile**: standard

## 목표

판단 실행 줄의 `INTENT_JUDGED` 를 실행 상세 트리에 한 줄로 보이고, 판단 화면을 브라우저 테스트로 지킨다.

**범위 외**: 서버 동작.

## 컨텍스트

**요구사항**: REQ9, REQ2, REQ3, REQ4, REQ8, REQ10

**근거 문서**: `docs/features/chat/mid-turn-message/design.md` 의 "판단 기록", "화면(화면 PR)", "검증 전략"

실행 트리는 `web/packages/shared/src/components/execution/` 의 `execution-tree.tsx`, `execution-node.tsx`, `execution-event-row.tsx` 가 그린다. 대화의 작업 과정은 `web/src/components/chat/activity/activity-state.ts` 의 `fromTree` 다.
`INTENT_JUDGED` 의 `detail` 은 JSON(`pendingId`, `intent`, `ambiguous`, `target`, `card`, `followUp`, `applied`, `failure`, `elapsedMs`)이고 사용자 글이 없다.
브라우저 테스트는 테스트 지원 경로(`PUT /api/v1/test-support/mid-turn/me`)로 그 사용자만 켜고, 가짜 Hermes 판정 표식(`test/e2e/fake-hermes/scenario-fixtures.ts` 의 `judgeVerdictFor`)을 쓴다. 표식이 없으면 새 요청이다.

## 의도 메모

- 판단 줄은 사용자의 대화 작업 과정에 도우미 줄로 보이지 않게 뺀다. 판단은 사용자가 말풍선 한 줄로 이미 본다.

## 작업 항목

### 1. 실행 트리의 판단 줄

`ExecutionEventType` 에 `INTENT_JUDGED`, `mergeEvents` 의 `judge` 줄과 한 줄 문구("판단: 방향 바꾸기, 지금 답에 넣음", 실패면 사유). 판단 노드의 이름을 "답 중 글 판단" 으로 둔다. `fromTree` 가 판단 노드를 건너뛴다. 단위 테스트를 더한다.

### 2. 브라우저 테스트 `web/test/browser/chat-steer.spec.ts`

방향 바꾸기("지금 답에 반영할게요"), 새 요청과 "지금 반영", 순수 중지("멈췄어요" 행, "답을 받지 못했어요" 없음)를 데스크톱과 모바일로 본다. 기다림은 화면 상태로만 한다(rule-60).

### 3. 문서

기능 README 의 화면 줄 상태, `docs/features/chat/instant-bubble/README.md` 의 입력창 위 상자 줄.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm test:node
cd web && pnpm test:browser chat-steer.spec.ts chat-queue.spec.ts ask-card.spec.ts open-ask-cards.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/packages/shared/src/components/execution/execution-tree.tsx` | 수정 |
| `web/packages/shared/src/components/execution/execution-node.tsx` | 수정 |
| `web/packages/shared/src/components/execution/execution-event-row.tsx` | 수정 |
| `web/src/components/chat/activity/activity-state.ts` | 수정 |
| `web/test/browser/chat-steer.spec.ts` | 수정 |
| `web/test/unit/activity-state.test.ts` | 수정 |
| `docs/features/chat/mid-turn-message/README.md` | 수정 |
| `docs/features/chat/instant-bubble/README.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
| `web/packages/shared/src/lib/intent-judgment.ts` | 신규 |
| `web/test/unit/intent-judgment.test.ts` | 신규 |
