# Phase 01. 사용량 화면의 응답 시간 탭

**Execution profile**: standard

## 목표

관리자 사용량 화면(`/admin/usage`)에 "응답 시간" 탭을 더해, 일의 종류마다 20건 묶음의 추이와 같은 품질 묶음 평가끼리의 비교를 본다. 날짜별 "첫 반응 시간" 절은 이 탭이 대신하므로 지운다.

**범위 외**: 실행 상세의 왕복 목록과 준비 내역(REQ12, PR4). 서버 API 와 계약 변경. 기존 서버 API `GET /api/v1/admin/usage/latency` 는 남긴다(설계 "PR3과 PR4의 조회와 화면").

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ6, REQ7, REQ10, REQ11, REQ13, REQ14

**근거 문서**: `docs/features/admin/response-time-trends/spec.md`, `docs/features/admin/response-time-trends/design.md`

- 응답 모양은 `contracts/control-plane/admin.yaml` 의 `ResponseTimeView`, `ResponseTimeKindView`, `ResponseTimeBundleView`, `ResponseTimeMetricView`, `ResponseTimeRoundTripView`, `EvalResponseTimeRow`, `EvalBundleView` 다. 웹은 `@/lib/contracts/generated/control-plane` 의 `components["schemas"]` 타입과 서버에서 `callContract` 를 쓴다.
- 서버 조회: `GET /api/v1/admin/usage/response-times?tier&kind&before` 는 네 종류(`DELEGATED`, `BROWSER`, `TOOL`, `CHAT`)마다 최근 10묶음과 `nextBefore`(앞 묶음이 없으면 null)를 준다. `kind` 와 `before` 를 주면 그 종류만 준다. `tiers` 는 그룹에 채운 단계다. 컨트롤러는 `backend/admin/.../usage/presentation/ResponseTimeAdminController.java`.
- 품질 비교: `GET /api/v1/admin/quality/eval-bundles` 가 묶음 목록, `GET /api/v1/admin/quality/eval-bundles/{bundleId}/response-times` 가 평가마다 한 줄이다.
- 화면 패턴: 서버 컴포넌트 `web/src/components/usage/usage-screen.tsx` 가 고른 탭의 조회만 한다. 브라우저 조회는 rule-55 대로 `web/src/app/api/**` 서버 라우트와 `web/src/lib/usage-api.ts` 도우미를 거친다(예: `breakdown-section.tsx`, `paged-execution-list.tsx`). 탭 링크는 `prefetch={false}` 다(rule-61).

## 의도 메모

- 첫 화면은 서버에서 읽고, 단계 변경과 더 보기만 브라우저가 서버 라우트로 다시 읽는다. 탭 전체를 브라우저 조회로 바꾸면 첫 그림이 비고 레이아웃이 밀린다(rule-69).
- 단계를 바꾸는 중에 늦게 온 더 보기 응답이 새 단계 묶음에 섞이지 않게 조회 세대 번호로 버린다.
- 단계 변경이 실패하면 이전 단계와 그 묶음을 그대로 두고 탭 안에 실패 문구를 보인다. 고른 값과 보이는 값이 어긋나지 않게 한다.
- 품질 비교는 첫 묶음의 비교를 서버에서 함께 읽고, 다른 묶음을 고르면 브라우저가 다시 읽는다.

## 작업 항목

### 1. `web/src/components/usage/usage-tabs.tsx`

`USAGE_TABS` 에 `{ value: "response-times", label: "응답 시간" }` 을 더한다.

### 2. 서버 라우트와 도우미

- `web/src/app/api/admin/usage/response-times/route.ts`: `tier`, `kind`, `before` 만 넘겨 `callContract` 로 부른다.
- `web/src/app/api/admin/quality/eval-bundles/[bundleId]/response-times/route.ts`: 묶음 id 만 넘긴다.
- `web/src/lib/usage-api.ts`: `fetchResponseTimes({ tier, kind, before })`, `fetchEvalResponseTimes(bundleId)`. 더 보기도 지금 고른 `tier` 를 함께 보낸다. 서버는 `tier` 가 없으면 모든 단계 번호로 자르기 때문이다.

### 3. `web/src/components/usage/response-time-section.tsx` (신규, 클라이언트)

- 단계 선택(`모든 단계` 와 `tiers`), 종류마다 절(맡긴 큰 작업, 브라우저 일, 도구를 쓰는 답, 짧은 대화), `결과 대기 N건`, 빈 종류는 "아직 실행이 없어요".
- 묶음 줄: 날짜 범위, 건수, 실패와 취소 수, 첫 표시를 맨 앞에 두고 첫 글자, 완료(중앙값 / 90번째), 준비 시간 중앙값, 앞 turn 대기 건수와 중앙값, 왕복 수 중앙값, 왕복당 시간, 캐시 읽기 비율(값이 없으면 빈 칸)과 "캐시 값 없음 N건", "왕복 기록 없음 N건".
- 데스크톱은 표, 모바일은 카드.
- 종류마다 "더 보기" 는 `kind` 와 `before=nextBefore` 로 읽어 붙인다. 단계를 바꾸면 모든 종류의 커서를 처음으로 돌린다.

### 4. `web/src/components/usage/eval-response-time-section.tsx` (신규, 클라이언트)

묶음 고르기와 평가마다 한 줄(평가 시각, 단계 또는 고정 모델, 세 지표 중앙값, 잰 문항 수). 평가가 없으면 빈 상태, 실패는 그 절에만 보인다.

### 5. `usage-screen.tsx` 와 지울 것

`tab === "response-times"` 일 때만 두 조회를 한다. 실패는 탭 자리에 문구로 보인다. `latency-section.tsx` 와 `/api/v1/admin/usage/latency` 화면 호출, `web/test/browser/usage-latency.spec.ts` 를 지운다.

### 6. 브라우저 테스트 `web/test/browser/usage-response-times.spec.ts`

- 화면에서 질문을 보낸 뒤 탭에 짧은 대화 묶음이 보이고, 다른 종류는 "아직 실행이 없어요" 다.
- 단계를 바꾸면 그 단계로 다시 읽고, 실패하면 탭 안에만 실패 문구가 보인다(서버 라우트 응답을 가로챈다).
- 더 보기가 앞 묶음을 붙이고, 단계를 바꾸면 커서가 처음으로 돌아간다(대역 응답).
- 캐시 값 없음과 왕복 기록 없음이 보인다(대역 응답).
- `MEMBER` 역할이 서버 라우트를 부르면 403 이다.

### 7. 문서

`docs/features/admin/model-usage/flow.md` 의 사용량 화면 표와 "첫 반응 시간" 절이 새 탭을 가리킨다. 응답 시간 추이 README 의 구현 상태를 맞춘다.

## 검증

```bash
cd web && pnpm lint && pnpm format:check && pnpm typecheck && pnpm test:node
cd web && pnpm test:browser usage-response-times.spec.ts
cd web && pnpm test:browser usage.spec.ts admin-area.spec.ts
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

첫 화면은 서버 컴포넌트가 Control Plane 을 직접 불러 `page.route` 로 바꿀 수 없다. 대역 사례는 단계를 하나 고르거나(그룹에 채운 단계가 있어야 한다) 다른 평가 묶음을 골라 브라우저 조회를 먼저 일으킨 뒤 그 응답만 바꾼다. 같은 부품이 첫 화면과 다시 읽은 화면을 그린다.
대역은 화면이 값을 그리는 방식과 요청에 넣는 값만 증명한다. 단계별 다시 묶기(REQ7), 묶음 경계 고정(REQ5), 기록 전 평가 제외(REQ11)는 서버 PR1 테스트가 증명한다.
빈 상태와 실패 사례는 `test-support/usage/admin-user` 로 같은 그룹에 만든 실행 없는 관리자로 돌린다. 공용 관리자는 다른 테스트의 실행이 섞여 다른 종류가 비었다고 단정할 수 없다.
서버 첫 조회의 실패 문구는 브라우저 테스트로 만들 수 없어 리뷰로 본다(기존 탭과 같은 `<p>` 문구 패턴).

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ14 | 실행 없는 격리 관리자 | `web/test/browser/usage-response-times.spec.ts` 의 "실행이 없는 관리자의 응답 시간 탭" 사례를 데스크톱과 모바일로 실행 | 네 종류 모두 "아직 실행이 없어요", 단계는 "모든 단계", 품질 평가 비교 절이 보이고 요약 탭의 첫 반응 시간 절은 없다 | 로컬 브라우저 테스트(웹, Control Plane, 가짜 Hermes) | worker | 없음 | PR 전 |
| REQ5, REQ6 | 공용 관리자 | 같은 spec 의 "화면에서 보낸 질문이 끝나면" 사례. 보낸 뒤 서버 라우트를 `expect.poll` 로 읽어 늘어난 종류를 찾고 탭을 연다 | 그 종류의 최근 묶음 줄이 건수와 함께 보인다 | 같은 환경 | worker | 없음 | PR 전 |
| REQ6, REQ7 | 격리 관리자, 그룹에 채운 단계 | 같은 spec 의 단계와 더 보기 사례. 단계를 고르면 대역 10묶음과 `nextBefore=3`, 더 보기는 대역 2묶음 | 10개 뒤 12개, 단계 요청에 `tier` 가 있고 `before` 가 없다, 더 보기 요청에 `kind`, `before=3`, 같은 `tier` 가 있다, 모든 단계로 돌아가면 `tier` 와 `before` 없이 다시 읽어 더 보기가 다시 보인다 | 같은 환경 | worker | 없음 | PR 전 |
| REQ7 | 같은 준비, 더 보기 응답을 붙잡아 둔다 | 같은 spec 의 늦은 응답 사례 | 단계를 바꾼 뒤 풀린 옛 더 보기 응답이 새 묶음에 붙지 않는다 | 같은 환경 | worker | 없음 | PR 전 |
| REQ4, REQ10 | 실패, 취소, 대기, 캐시 미보고(null), 캐시 0, 왕복 없음이 든 대역 | 같은 spec 의 묶음 줄 사례 | "실패 1건", "취소 2건", "앞 turn 대기 2건, 18.0초", "캐시 읽기 -", "캐시 값 없음 4건", "왕복 기록 없음 20건", 0 은 "캐시 읽기 0%". "결과 대기 2건" 은 단계와 더 보기 사례가 본다 | 같은 환경 | worker | 없음 | PR 전 |
| REQ14 | 단계 조회가 500 | 같은 spec 의 실패 사례 | 탭 안에만 "응답 시간을 불러오지 못했어요.", 단계 선택은 "모든 단계" 로 남고 앞 묶음, 탭 줄, 평가 비교 절은 그대로 | 같은 환경 | worker | 없음 | PR 전 |
| REQ11 | 평가 묶음 둘 이상(실제 묶음 파일), 대역 평가 두 줄 | 같은 spec 의 품질 비교 사례 | 고른 묶음 id 로 요청하고, 줄마다 평가 시각, 고정 모델 또는 단계, 첫 표시 중앙값, 잰 문항 수가 보인다 | 같은 환경 | worker | 없음 | PR 전 |
| REQ13 | `MEMBER` 세션 | 같은 spec 의 권한 사례 | 두 서버 라우트 모두 403 | 같은 환경 | worker | 없음 | PR 전 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/usage/usage-tabs.tsx` | 수정 (탭 추가) |
| `web/src/components/usage/usage-screen.tsx` | 수정 (응답 시간 탭 조회, 첫 반응 시간 절 제거) |
| `web/src/components/usage/response-time-section.tsx` | 신규 |
| `web/src/components/usage/response-time-bundles.tsx` | 신규 (묶음 표와 카드) |
| `web/src/components/usage/eval-response-time-section.tsx` | 신규 |
| `web/src/components/usage/latency-section.tsx` | 삭제 |
| `web/src/app/api/admin/usage/response-times/route.ts` | 신규 |
| `web/src/app/api/admin/quality/eval-bundles/[bundleId]/response-times/route.ts` | 신규 |
| `web/src/lib/usage-api.ts` | 수정 |
| `web/test/browser/usage-response-times.spec.ts` | 신규 |
| `web/test/browser/usage-latency.spec.ts` | 삭제 |
| `docs/features/admin/model-usage/flow.md` | 수정 |
| `docs/features/admin/response-time-trends/README.md` | 수정 |
| `docs/features/admin/response-time-trends/design.md` | 수정 (흐름 문서 링크) |
| `docs/prd.md` | 수정 (첫 반응 시간 줄이 새 탭을 가리킨다) |
| `web/test/browser/usage.spec.ts` | 수정 (탭 목록) |
| `web/test/browser/admin-area.spec.ts` | 수정 (탭 목록) |
