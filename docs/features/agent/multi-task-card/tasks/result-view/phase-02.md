# Phase 02. 결과 보기 부품과 하위 작업이 하나인 일 카드

**Execution profile**: standard

## 목표

보고 하나를 그리는 부품(맨 앞, 바뀐 칸 목록, 행동 단추, 접힌 작업 과정)을 만들고, 하위 작업이 하나인 일 카드가 그 보고를 시안대로 보인다.

**범위 외**: 여러 줄 카드(phase 03). 일이 아닌 맡긴 일 카드는 지금 그대로다(DECISION51).

## 컨텍스트

하위 작업이 하나인 일 카드는 `taskId` 가 비고 `workId` 가 있으며 `subtasks` 가 한 줄이다. `web/src/components/chat/task-card.tsx` 의 `SingleTaskCardView` 가 그린다. 머리는 이미 맡은 에이전트 이름표와 `<에이전트>에게 맡긴 일` 이다. 맨 앞의 일 이름은 그 줄의 이름(`subtasks[0].name`)이다(설계 "카드 응답에 더하는 칸" 의 `workTitle`).

화면 규칙: 색은 테마 토큰과 Badge 의 의미 색(rule-56), 보고의 글은 모델이 쓴 글이라 평문 텍스트로만 그리고 HTML 로 해석하지 않는다(rule-57), 문구는 해요체(rule-58). 아이콘은 `lucide-react` 에서 고른다.

**요구사항**: REQ11, REQ12

**근거 문서**: `docs/features/agent/multi-task-card/spec.md`, `docs/features/agent/multi-task-card/design.md`

## 의도 메모

- 단추는 줄이 끝남이고 넘기기, 로그인, 승인 카드가 없을 때만 보인다(DECISION54). 진행 중, 확인 필요, 실패면 칸은 보이고 단추는 없다.
- 끝난 일 카드는 보고가 있으면 접지 않는다(DECISION46). 그만둔 카드는 지금처럼 접는다. 실패한 카드는 보고가 있으면 칸을 보인다(DECISION54).
- 확인 필요인 일 카드는 지난 시간을 보이지 않는다(DECISION56, 상태 글이 이미 "확인 필요" 다).
- 가린 칸(`sensitive`)은 전과 후 없이 칸 이름과 알약만 보인다(DECISION44).

## 작업 항목

### 1. `web/src/components/chat/work-report-view.tsx`(신규)

- `WorkReportLead({ title, report })`: 일 종류 아이콘(`kind` 에서, 모르면 기본), 일 이름, 부제(`basis` 와 칸 셈을 ` · ` 로), 결과 한 줄.
- `WorkReportFields({ report })`: 칸마다 상태 아이콘(체크, 모래시계, 빈 원, DECISION48), 칸 이름, 알약(Badge), 반영한 칸의 취소선 전 값과 후 값.
- `WorkReportLinks({ report })`: `reportLinks` 의 단추를 새 탭 링크(`target="_blank" rel="noopener noreferrer"`)로.
- `data-testid`: `work-report`, `work-report-lead`, `work-report-summary`, `work-report-basis`, `work-report-field`, `work-report-links`.

### 2. `web/src/components/chat/work-steps.tsx`(신규)

`작업 과정 보기(조작 N번)` 단추(조작 수가 0이면 없음). 처음 펼칠 때 `actions.subtaskSteps` 를 한 번 읽고 줄마다 `stepText`, 실패와 막힘 표시, 300줄을 넘었으면 "앞 300번만 보여요". 읽지 못하면 그 자리에 알리고 다시 펼칠 때 다시 읽는다. 늦게 온 답은 표지로 버린다(`work-subtask-row.tsx` 의 `useSubtaskResult` 와 같은 방식).

### 3. `web/src/components/chat/task-card.tsx`

일 카드의 상태 글은 `workStateText`, 지난 시간은 `workElapsedText`. 보고가 있으면 머리 아래에 맨 앞, 칸, 단추, 작업 과정 순으로 그리고 그 아래에 넘기기, 로그인, 승인 카드(DECISION42). 보고가 있는 끝난 카드는 접힌 모양(`px-3 py-2`)이 아니다.

### 4. 브라우저 테스트 `web/test/browser/work-report.spec.ts`(신규)

LinkedIn 예시 보고(헤드라인 applied, 소개 waiting "저장 기다림", NHN 경력 not_yet, 이메일 칸 sensitive)로 끝난 일부 끝남 카드의 머리, 맨 앞, 칸 목록(취소선 전 값, 가린 칸의 값 없음), 두 단추의 주소와 새 탭 속성을 본다. 진행 중 카드의 `N분째`, 승인을 기다리는 줄의 보고 아래 승인 카드와 단추 없음, `작업 과정 보기(조작 N번)` 를 펼친 목적 문장, 보고 없는 일의 지금 모양을 본다. 데스크톱과 360px 폭.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:browser work-report.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/work-report-view.tsx` | 신규 |
| `web/src/components/chat/work-steps.tsx` | 신규 |
| `web/src/components/chat/task-card.tsx` | 수정 |
| `web/test/browser/work-report.spec.ts` | 신규 |
