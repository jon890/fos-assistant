# Phase 02. 품질 화면의 맡긴 일 표

**Execution profile**: standard

## 목표

관리자 "품질" 화면에 "맡긴 일이 한 번에 끝난 비율" 칸을 더해 플러그인마다 주별 일 수, 한 번에 끝난 비율, 일당 token, 판정 대기 수를 보인다.

**범위 외**: playbook 과 공용 작업 지식이 바뀐 때 표시(PR2, PR4b). 백엔드 판정(phase 01).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/memory/task-knowledge/spec.md` 의 REQ9, `docs/features/memory/task-knowledge/design.md` 의 "화면" 과 "구매 일 판정(PR1)"

- 화면은 `web/src/components/admin/quality-checks.tsx` 의 `QualityChecks` 가 그린다. 둘째 칸 `QualityEvals`(`web/src/components/admin/quality-evals.tsx`) 처럼 자기 데이터를 스스로 읽는 칸을 하나 더한다. 평가 사용자 준비와 상관없이 보인다
- API 프록시는 `web/src/app/api/admin/quality/evaluation-user/route.ts` 의 GET 모양을 따른다(rule-55)
- 문구 규칙은 rule-58, 브라우저 테스트는 rule-60 부터 rule-62 를 따른다
- 응답 모양과 칸의 뜻은 phase 01 의 작업 항목 4 가 정한다

## 의도 메모

- 표의 줄은 주이고 칸은 주 시작일, 일 수, 한 번에 끝난 비율, 일당 token 이다. 휴대폰 폭에서는 줄마다 카드로 접는다(기존 `QualityCheckRow` 의 목록 모양)
- 비율은 분모가 0 이면 "-" 로 보인다. 일 수를 함께 보여 표본이 적은 주를 알 수 있게 한다(스펙 REQ9)
- 사용자 이름, 그룹, 대화 링크를 그리지 않는다

## 작업 항목

### 1. `web/src/app/api/admin/quality/task-outcomes/route.ts`

GET 이 `weeks` 를 그대로 넘겨 `/api/v1/admin/quality/task-outcomes` 를 부른다.

### 2. `web/src/lib/quality-api.ts`

`TaskOutcomeReport` 타입과 `fetchTaskOutcomes(weeks)` 를 더한다.

### 3. `web/src/components/admin/quality-task-outcomes.tsx` 와 `quality-checks.tsx`

새 칸 컴포넌트. 제목 "맡긴 일이 한 번에 끝난 비율", 플러그인마다 소제목(플러그인 제목), 판정 대기 수, 주별 표. 데이터가 없으면 빈 상태 "아직 판정한 일이 없어요". 읽기 실패는 다시 시도 단추가 있는 실패 안내다. `QualityChecks` 의 확인 기록 읽기 실패 분기 밖, 평가 사용자 준비와 상관없이 맨 아래에 둔다.

### 4. `web/test/browser/admin-quality.spec.ts`

`fakeQuality` 에 task-outcomes 대역을 더하고 새 테스트를 둔다. 주별 값과 비율, 판정 대기 수가 보이고, 분모가 0 인 주는 "-", 사용자 이름 같은 칸이 없다.

### 5. `docs/features/memory/task-knowledge/README.md`, `docs/features/admin/agent-quality/README.md`

작업 지식 README 의 `상태:` 를 `일부 구현` 으로 바꾸고 지금 동작(판정과 품질 화면 칸)을 적는다. 품질 README 의 `covers:` 에 새 화면 파일과 `quality/taskoutcome` 를 더하고 칸 하나를 한 줄로 적는다. `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm format:check
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser admin-quality.spec.ts
node scripts/docs/move-features.ts --check
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/admin/quality/task-outcomes/route.ts` | 신규 |
| `web/src/lib/quality-api.ts` | 수정 |
| `web/src/components/admin/quality-task-outcomes.tsx` | 신규 |
| `web/src/components/admin/quality-checks.tsx` | 수정 |
| `web/test/browser/admin-quality.spec.ts` | 수정 |
| `docs/features/memory/task-knowledge/README.md` | 수정 |
| `docs/features/admin/agent-quality/README.md` | 수정 |
| `docs/features/README.md` | 수정 |
