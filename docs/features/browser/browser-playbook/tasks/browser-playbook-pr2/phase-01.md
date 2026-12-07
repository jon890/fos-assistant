# Phase 01. 품질 화면의 공통 요령 읽은 비율 칸

**Execution profile**: standard

## 목표

관리자 품질 화면에 "브라우저 일에서 공통 요령을 먼저 읽은 비율" 칸을 더한다. 서버 PR1 이 낸 주별 값을 관리자가 화면에서 보게 한다.

**범위 외**: 서버 판정과 집계(PR1 에서 끝났다), 계약 변경, 품질 묶음.

## 컨텍스트

- 응답 형식은 `contracts/control-plane/admin.yaml` 의 `BrowserGuideReportView`, `BrowserGuideWeek` 다. 서버는 실행이 없는 주도 넣어 요청한 주 수만큼 최근 주부터 낸다(`backend/admin/src/main/java/com/bifos/assistant/admin/quality/application/dto/BrowserGuideReportView.java`).
- "한 번에 끝난 비율" 칸 `web/packages/admin/src/components/admin/quality-task-outcomes.tsx` 와 서버 라우트 `web/src/app/api/admin/quality/task-outcomes/route.ts` 의 꼴을 그대로 따른다(rule-55).
- 품질 화면 `web/packages/admin/src/components/admin/quality-checks.tsx` 의 맨 아래에 `<QualityTaskOutcomes />` 다음으로 둔다. 평가 사용자 준비와 상관없이 보인다.

**요구사항**: REQ7(화면)

**근거 문서**: `docs/features/browser/browser-playbook/spec.md`, `docs/features/browser/browser-playbook/design.md` 의 "읽은 비율" 과 "화면"

## 의도 메모

- 기존 맡긴 일 칸에 섞지 않고 칸을 따로 둔다. 판정 대상(구매 일과 브라우저 실행)과 분모가 달라 한 표에 두면 읽는 사람이 헷갈린다.
- 모든 주의 `runs` 와 `undecided` 가 0 이면 빈 안내를 보인다. 0 줄만 여덟 개 그리는 것보다 아직 셀 실행이 없다는 사실이 바로 읽힌다.

## 작업 항목

### 1. `web/src/app/api/admin/quality/browser-guide/route.ts`

`task-outcomes/route.ts` 와 같이 `weeks` 가 1~2자리 숫자일 때만 넘기고 `callControlPlane("/api/v1/admin/quality/browser-guide...")` 결과를 그대로 낸다.

### 2. `web/packages/admin/src/lib/quality-api.ts`

`BrowserGuideWeek`, `BrowserGuideReport` 타입과 `fetchBrowserGuide(weeks = 8)` 를 더한다.

### 3. `web/packages/admin/src/components/admin/quality-browser-guide.tsx`

`QualityBrowserGuide` 칸. 제목 "브라우저 일에서 공통 요령을 먼저 읽은 비율", 설명(첫 화면 도구 전에 읽은 비율, 같은 대화의 앞 답에서 읽어도 센다, 모든 그룹 합계, 평가 사용자 실행 제외), 표(주, 실행 수 `runs`, 먼저 읽음 `Math.round(rate * 100)%`, 판정 못 함 `undecided`). 주 칸 아래에 `guideChangeDates` 를 "공통 요령 변경 <날짜>" 로 보인다. `rate` 가 null 이면 "-". 불러오기 실패는 `LoadFailure` 와 "다시 읽기", 모든 주의 `runs` 와 `undecided` 가 0 이면 `EmptyState`.

### 4. `web/packages/admin/src/components/admin/quality-checks.tsx`

`<QualityTaskOutcomes />` 다음에 `<QualityBrowserGuide />` 를 둔다.

### 5. `web/test/browser/admin-quality.spec.ts`

`fakeQuality` 가 `browser-guide` 도 대역으로 답하게 하고(null 을 주면 대역 없이 테스트용 Control Plane 에 묻는다) 시나리오 셋을 더한다. `admin-quality-scenarios.spec.ts` 의 `fakeScenarios` 도 `browser-guide` 를 빈 값으로 답하게 해 다른 칸 테스트가 실제 서버 값에 기대지 않게 한다.

- 주별 실행 수, 먼저 읽은 비율, 판정 못 한 수, 공통 요령 변경 날짜를 보이고 판정한 실행이 없는 주(`runs` 0, `undecided` 2)는 표에 남아 비율이 "-" 다
- 대역 없이 서버 라우트와 테스트용 Control Plane 을 거쳐 8주 응답을 받고 실패 안내 없이 표나 빈 안내를 보인다
- 기존 "확인 기록을 읽지 못해도" 시나리오에서 새 칸의 빈 안내도 보인다(평가 사용자 준비와 상관없이 보인다)
- 화면 도구를 쓴 실행이 없으면 빈 안내, 불러오기에 실패하면 "다시 읽기" 안내를 보이고 누르면 표를 보인다

### 6. 문서

`docs/features/browser/browser-playbook/README.md` 상태를 구현으로, `docs/features/admin/agent-quality/README.md` 의 `covers` 와 품질 화면 칸 설명에 새 칸을 더한다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm format:check
cd web && pnpm test:browser admin-quality.spec.ts admin-quality-scenarios.spec.ts
node scripts/dev/check-local.ts --fast
```

PR 본문에 `admin-quality.spec.ts` 를 데스크톱과 모바일로 돌린 결과를 적는다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ7 | 관리자 로그인, `browser-guide` 응답 대역(두 주, 한 주는 실행 있음과 변경 날짜, 한 주는 판정한 실행 없음) | `admin-quality.spec.ts` 를 데스크톱과 모바일로 돌린다 | 품질 화면에 칸이 보이고 주별 실행 수, 먼저 읽은 비율, 판정 못 한 수, 공통 요령 변경 날짜가 보인다. 판정한 실행이 없는 주는 "-" 다 | 로컬 Playwright 와 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ7 | 관리자 로그인, 모든 주가 0 인 응답과 500 응답 | 같은 spec 의 빈 안내, "다시 읽기" 시나리오 | 빈 안내 글과 "다시 읽기" 뒤 표가 보인다 | 로컬 Playwright 와 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ7 | 관리자 로그인, `browser-guide` 대역 없음 | 같은 spec 의 "서버 라우트를 거쳐 Control Plane 의 주별 값을 읽어" 시나리오 | 웹 서버 라우트가 200 과 8주 응답을 내고 칸이 실패 안내 없이 표나 빈 안내를 보인다 | 로컬 Playwright 와 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ7 | 배포된 운영 서비스 | 관리자 품질 화면을 열어 새 칸을 본다 | 실패 안내 없이 주별 표나 빈 안내가 보인다 | 운영 관리자 화면 | 코디네이터 | 배포 | PR 뒤 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/admin/quality/browser-guide/route.ts` | 신규 |
| `web/packages/admin/src/lib/quality-api.ts` | 수정 |
| `web/packages/admin/src/components/admin/quality-browser-guide.tsx` | 신규 |
| `web/packages/admin/src/components/admin/quality-checks.tsx` | 수정 |
| `web/test/browser/admin-quality.spec.ts` | 수정 |
| `web/test/browser/admin-quality-scenarios.spec.ts` | 수정 (대역 한 줄) |
| `docs/features/browser/browser-playbook/README.md` | 수정 |
| `docs/features/admin/agent-quality/README.md` | 수정 |
