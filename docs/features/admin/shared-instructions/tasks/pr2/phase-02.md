# Phase 02. web 서버 라우트, API 함수, 줄 비교 함수

**Execution profile**: standard

## 목표

화면이 부를 서버 라우트와 lib API 함수, 줄 단위 비교 함수, 공통 지침 오류 코드의 안내 문구를 만든다. 화면은 phase 03 과 04 가 그린다.

**범위 외**: 화면 부품과 페이지, 메뉴 줄.

## 컨텍스트

**요구사항**: REQ10(줄 비교), REQ12(미리보기 라우트)

**근거 문서**: `docs/features/admin/shared-instructions/design.md` 의 "관리자 API", "책임과 경계" 의 `web` 줄, 결정 DECISION11, `docs/code-rules/rule-55.md`

- Control Plane 경로는 `/api/v1/admin/shared-instructions` 아래 다섯이다. 목록 `GET`, `preview?scope=` `GET`, `/{key}` `GET` 과 `PUT`(`{body, revision}`), `/{key}/restore` `POST`(`{toRevision, revision}`), `/{key}/default-change` `POST`(`{action, revision}`). 응답 칸은 `backend/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminDtos.java` 의 `SectionView`, `VersionView`, `PreviewView` 와 같다.
- 오류 코드: `SHARED_INSTRUCTION_BLANK`(400), `SHARED_INSTRUCTION_CONFLICT`(409), `SHARED_INSTRUCTION_UNKNOWN`(404), `SHARED_INSTRUCTION_VERSION_NOT_FOUND`(404), `SHARED_INSTRUCTION_UNREADABLE`(500).
- 서버 라우트의 선례: `web/src/app/api/admin/quality/evals/route.ts`(쓰기 요청의 `rejectCrossOrigin`, `readJsonBody`, `callControlPlane`, `errorResponse`), `web/src/lib/agent-tools-route.ts`(경로 변수 검사를 한 함수에 모은 것).
- lib API 함수의 선례: `web/src/lib/quality-api.ts`(타입과 `fetch` 를 돌려주는 함수).
- 관리자 오류 문구: `web/src/components/error-message.ts` 의 `ADMIN_MESSAGES` 와 `describeAdminError`.
- node 단위 테스트는 `web/test/unit/*.test.ts` 이고 `pnpm test:node` 가 돈다.

## 의도 메모

- 비교 라이브러리를 더하지 않는다(설계 DECISION11). 글이 수천 자, 수십 줄이라 줄 단위 LCS 표(줄 수 곱)로 충분하다.
- 라우트는 Control Plane 의 상태 코드와 오류 코드를 그대로 넘긴다. 화면이 409 와 500 `UNREADABLE` 을 구분해야 한다.
- 경로 열쇠는 `^[A-Z_]{1,32}$` 형식만 확인한다. 모르는 열쇠의 404 는 Control Plane 이 낸다.

## 작업 항목

### 1. `web/src/lib/shared-instructions-api.ts`

- 타입 `InstructionScopeCode = "CONVERSATION" | "SCHEDULED" | "PROACTIVE"`, `SharedInstructionState = "DEFAULT" | "MODIFIED" | "DEFAULT_CHANGED"`, `SharedInstructionVersion`, `SharedInstruction`(목록과 한 절, `versions?`, `qualityBundles`), `SharedInstructionPreview = {text, chars}`.
- 상수 `SECTION_KEY = /^[A-Z_]{1,32}$/`, `PREVIEW_SCOPES`(세 범위와 화면 이름 "대화 실행", "예약 작업 실행", "먼저 살펴보기 실행").
- 문구 함수 `scopeLabel(scopes)`: 셋이면 "모든 실행", `CONVERSATION` 하나면 "대화 실행", `CONVERSATION` 과 `SCHEDULED` 면 "대화와 예약 작업 실행", 그 밖은 화면 이름을 "와" 로 연결한다. `stateLabel(state)`: "기본값", "고침", "기본값이 바뀜".
- 호출 함수: `fetchSharedInstructions()`, `fetchSharedInstruction(key)`, `saveSharedInstruction(key, body, revision)`, `restoreSharedInstruction(key, toRevision | null, revision)`, `changeSharedInstructionDefault(key, action, revision)`, `fetchSharedInstructionPreview(scope)`. 모두 `Promise<Response>` 를 돌려준다(선례 `quality-api.ts`).

### 2. `web/src/lib/shared-instructions-route.ts`

`sharedInstructionRoute(request, key, suffix, method)` 가 열쇠 형식(400 `VALIDATION_FAILED`), 쓰기의 `rejectCrossOrigin` 과 `readJsonBody`, `callControlPlane`, 오류의 `errorResponse` 를 한 곳에서 한다. 성공은 `NextResponse.json(result.data, { status: result.status })`.

### 3. 서버 라우트 다섯

- `web/src/app/api/admin/shared-instructions/route.ts`: `GET` 목록.
- `web/src/app/api/admin/shared-instructions/preview/route.ts`: `GET`. `scope` 가 세 값이 아니면 400 `VALIDATION_FAILED`.
- `web/src/app/api/admin/shared-instructions/[key]/route.ts`: `GET`, `PUT`.
- `web/src/app/api/admin/shared-instructions/[key]/restore/route.ts`: `POST`.
- `web/src/app/api/admin/shared-instructions/[key]/default-change/route.ts`: `POST`.

### 4. `web/src/lib/line-diff.ts`

`diffLines(before: string, after: string): DiffLine[]`, `DiffLine = { kind: "same" | "added" | "removed"; text: string }`. `\n` 으로 나눈 줄의 LCS 로 만든다. 빠진 줄을 더한 줄보다 먼저 낸다. `countChanges(lines)` 가 더한 줄과 뺀 줄 수를 낸다.

### 5. `web/src/components/error-message.ts`

`ADMIN_MESSAGES` 에 다섯 코드의 문구를 더한다. `SHARED_INSTRUCTION_UNREADABLE` 은 "저장된 공통 지침 가운데 읽지 못한 절이 있어요. 실행은 그 절을 기본값으로 쓰고 있어요. 개발자에게 알려 주세요." 처럼 무엇이 멈췄고 무엇이 계속 도는지를 말한다. `SHARED_INSTRUCTION_CONFLICT` 는 다른 관리자가 먼저 저장했다는 것과 쓰던 글이 남아 있다는 것을 말한다.

### 6. `web/test/node/shared-instructions-route.test.ts`

선례 `web/test/node/task-stop-route.test.ts` 처럼 TypeScript 를 변환해 `vm` 에서 돌린다. `@/lib/control-plane` 의 `callControlPlane` 을 바꿔 끼워 받은 경로와 `init` 을 모은다. 도우미 `shared-instructions-route.ts` 를 먼저 읽고, 라우트 다섯 파일은 그 도우미와 `shared-instructions-api.ts` 를 받아 읽는다. `rejectCrossOrigin` 은 통과시키는 대역을 준다.
- 라우트마다 Control Plane 경로와 메서드, 본문이 설계 "관리자 API" 와 같다(예: `restore` 는 `POST /api/v1/admin/shared-instructions/SERVICE_CONCEPTS/restore` 와 `{toRevision, revision}`).
- 열쇠가 `../x` 나 소문자면 400 이고 Control Plane 을 부르지 않는다. `scope` 가 세 값이 아니면 400 이다.
- Control Plane 의 409 `SHARED_INSTRUCTION_CONFLICT` 와 500 `SHARED_INSTRUCTION_UNREADABLE` 이 같은 상태와 코드로 넘어간다.

### 7. `web/test/unit/line-diff.test.ts` 와 `web/test/unit/shared-instructions-api.test.ts`

- 줄 비교: 같은 글은 모두 `same`, 한 줄 더함과 한 줄 바꿈의 결과, 빈 글과의 비교, `countChanges`.
- API 함수: `scopeLabel` 의 세 경우, `SECTION_KEY` 가 `SERVICE_CONCEPTS` 를 받고 `../x` 와 소문자를 거절하는지.

## 검증

```bash
cd web && pnpm typecheck && pnpm lint
cd web && node --test test/unit/line-diff.test.ts test/unit/shared-instructions-api.test.ts test/node/shared-instructions-route.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/shared-instructions-api.ts` | 신규 |
| `web/src/lib/shared-instructions-route.ts` | 신규 |
| `web/src/lib/line-diff.ts` | 신규 |
| `web/src/app/api/admin/shared-instructions/route.ts` | 신규 |
| `web/src/app/api/admin/shared-instructions/preview/route.ts` | 신규 |
| `web/src/app/api/admin/shared-instructions/[key]/route.ts` | 신규 |
| `web/src/app/api/admin/shared-instructions/[key]/restore/route.ts` | 신규 |
| `web/src/app/api/admin/shared-instructions/[key]/default-change/route.ts` | 신규 |
| `web/src/components/error-message.ts` | 수정 |
| `web/test/node/shared-instructions-route.test.ts` | 신규 |
| `web/test/unit/line-diff.test.ts` | 신규 |
| `web/test/unit/shared-instructions-api.test.ts` | 신규 |
