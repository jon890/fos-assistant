# Phase 02. 관리자 실행 상세 화면에 준비 내역과 왕복 목록을 그린다

**Execution profile**: standard

## 목표

`/admin/executions/[id]` 와 `/admin/quality/executions/[id]` 의 요약 아래에 준비 시간 칸과 session 별 왕복 표를 그린다.

**범위 외**: MEMBER 의 `/executions/[id]` 와 대화의 작업 과정 패널. 이 둘은 새 조회를 부르지 않는다.

## 컨텍스트

**요구사항**: REQ12, REQ13

**근거 문서**: `docs/features/admin/response-time-trends/spec.md`, `docs/features/admin/response-time-trends/design.md`

- 공용 상세는 `web/packages/shared/src/components/execution/execution-detail.tsx` 다. shared 는 admin 패키지를 import 하지 않으므로 상세에 선택 슬롯(`summaryExtra`)을 두고, 관리자 페이지가 admin 패키지의 부품을 넣는다.
- 브라우저 호출은 `web/src/app/api/...route.ts` 의 서버 라우트와 `callContract` 를 거친다(rule-55). 기존 예: `web/src/app/api/admin/quality/executions/[id]/tree/route.ts`.
- 응답 타입은 생성 타입 `components["schemas"]["ExecutionResponseTime"]` 을 쓴다.

## 의도 메모

- 빈 경우 셋의 문구: 측정을 열지 않았고 왕복도 없으면 "기록 없음", session 이 완전하지 않으면 "받은 왕복 n / 예상 m" 또는 "끝 보고 없음" 표시, 캐시 읽기가 null 이면 "미보고"(0 과 구별).
- 다른 에이전트에 맡긴 실행은 트리에서 그 노드를 열어 그 실행의 상세에서 본다. 이 표에는 그 실행의 왕복을 합치지 않는다.
- 색과 간격은 테마 토큰(rule-56), 문구는 해요체(rule-58). 표는 좁은 화면에서 가로 스크롤 영역 안에 둔다.

## 작업 항목

### 1. 서버 라우트 두 개와 lib 도우미

- `web/src/app/api/admin/usage/executions/[id]/response-time/route.ts`, `web/src/app/api/admin/quality/executions/[id]/response-time/route.ts`.
- `web/src/lib/usage-api.ts` 의 `fetchAdminExecutionResponseTime`, `web/packages/admin/src/lib/quality-api.ts` 의 `fetchQualityExecutionResponseTime`.

### 2. `web/packages/admin/src/components/admin/execution-response-time.tsx`

- 읽는 중, 실패, 기록 없음, 준비 칸 목록, session 별 왕복 표.

### 3. 관리자 페이지 연결

- `web/src/app/admin/executions/[id]/page.tsx` 는 관리자 전용 상세 부품(`AdminExecutionDetail`)을 쓰고, `quality-execution-detail.tsx` 는 슬롯에 품질 조회를 넣는다.

### 4. 브라우저 테스트 `web/test/browser/execution-response-time.spec.ts`

- 응답을 가로채 준비 칸과 왕복 네 줄, 불완전 session 표시, 캐시 미보고, 기록 없음, 품질 상세 경로를 본다. 데스크톱과 모바일 둘 다 가로로 넘치지 않는다.

## 검증

```bash
cd web && pnpm lint && pnpm format:check && pnpm typecheck && pnpm test:node
cd web && orch slot heavy -- pnpm test:browser execution-response-time.spec.ts execution-tree.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/admin/usage/executions/[id]/response-time/route.ts` | 신규 |
| `web/src/app/api/admin/quality/executions/[id]/response-time/route.ts` | 신규 |
| `web/src/lib/usage-api.ts` | 수정 |
| `web/packages/admin/src/lib/quality-api.ts` | 수정 |
| `web/packages/admin/src/components/admin/execution-response-time.tsx` | 신규 |
| `web/packages/admin/src/components/admin/quality-execution-detail.tsx` | 수정 |
| `web/packages/shared/src/components/execution/execution-detail.tsx` | 수정 |
| `web/src/app/admin/executions/[id]/page.tsx` | 수정 |
| `web/test/browser/execution-response-time.spec.ts` | 신규 |
| `docs/features/admin/response-time-trends/README.md` | 수정 |
| `docs/features/admin/response-time-trends/design.md` | 수정 |
