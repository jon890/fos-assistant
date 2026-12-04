# Phase 04. 기본값 바뀜 비교, 전체 미리보기, 품질 평가 시작, 문서

**Execution profile**: standard

## 목표

기본값이 바뀐 절의 세 글 비교와 두 단추, 목록 화면의 실행 종류별 전체 미리보기, 절 화면의 품질 평가 시작을 더하고, 메뉴와 화면 목록 문서와 기능 README 를 지금 동작으로 고친다.

**범위 외**: 실제 운영에서 평가 기록 한 줄이 생기는지 확인하는 것(배포 뒤 코디네이터, `remote-verification.md`).

## 컨텍스트

**요구사항**: REQ11, REQ12, REQ13

**근거 문서**: `docs/features/admin/shared-instructions/spec.md` 의 REQ11, REQ12, REQ13 과 DECISION9, DECISION20, `docs/features/admin/shared-instructions/design.md` 의 "화면(PR2)", "책임과 경계" 의 `web` 줄, 결정 DECISION10

- 절 화면 부품은 phase 03 의 `web/src/components/admin/shared-instruction-editor.tsx`, 목록은 `web/src/components/admin/shared-instruction-list.tsx`, 줄 비교 그림은 `web/src/components/admin/line-diff-view.tsx` 다.
- 기본값 바뀜 처리는 `changeSharedInstructionDefault(key, "ADOPT" | "KEEP", revision)`(phase 02). 읽기 결과의 `baseDefault` 는 상태가 `DEFAULT_CHANGED` 일 때만 있다.
- 미리보기는 `fetchSharedInstructionPreview(scope)` 가 `{text, chars}` 를 준다.
- 품질 평가 시작 창은 `web/src/components/admin/quality-eval-start.tsx` 의 `QualityEvalStart` 다. 지금은 처음 고른 묶음이 늘 전체다(`useState(() => bundles.map(...))`). 처음 값을 첫 마운트 때만 읽으므로 절 화면은 창을 열 때마다 `key` 를 바꿔 다시 마운트한다(설계 "책임과 경계").
- 시작 결과 안내는 `web/src/components/admin/quality-evals.tsx` 의 모듈 안 함수 `startOutcome` 이 한다(202 새로 시작, 200 이미 도는 평가, 오류는 `describeAdminError`). 설계 REQ13 대로 이 함수를 `web/src/lib/quality-eval-outcome.ts` 로 옮겨 두 화면이 함께 쓴다. 지금 200 안내의 "끝나면 결과가 여기에 보여요" 는 품질 화면에서만 맞으므로, 결과가 보이는 곳을 인자 `resultPlace`(품질 화면은 "여기에", 절 화면은 "품질 화면에")로 받는다. 품질 화면의 문구는 바뀌지 않는다.
- 묶음 목록은 `web/src/lib/quality-api.ts` 의 `fetchEvalBundles()`, 시작은 `startQualityEval(bundles, tier)` 다.
- 메뉴와 화면 문서: `docs/features/admin/admin-area/spec.md` 의 REQ1 과 DECISION1(비서 설정 줄 목록), `docs/features/platform/users/README.md` 의 관리자 메뉴 표, `web/docs/code-architecture.md` 의 화면 목록 표(`/admin/tools` 줄 아래).

## 의도 메모

- 전체 미리보기는 목록 화면 머리의 주 단추 "전체 미리보기" 가 여는 창이다. 실행 종류 셋 가운데 하나를 고르면 그 범위를 읽어 글자 수와 글을 보인다. 저장한 글로 만들고, 실행마다 바뀌는 지시(오늘 날짜, 맡길 수 있는 에이전트 목록, 질문 카드 형식 안내, 먼저 살펴보기 전용 지시)와 기억 구역은 넣지 않는다고 창 안에 적는다(REQ12).
- 평가 시작은 절 화면의 "품질 평가" 칸이다. 짝 묶음이 없는 절은 품질 화면(`/admin/quality`) 링크만 둔다(REQ13). 묶음 목록을 읽지 못하면 링크로 대신한다.
- `QualityEvalStart` 에 `initialBundles?: string[]` 를 더한다. 주지 않으면 지금처럼 전체다. 목록에 없는 id 는 무시한다.

## 작업 항목

### 1. `web/src/components/admin/shared-instruction-default-change.tsx`

상태가 `DEFAULT_CHANGED` 인 절 화면의 편집 영역 위에 둔다. "기본값이 바뀌었어요" 제목, 고칠 때의 기본값과 지금 기본값의 줄 비교, 지금 기본값과 고친 글의 줄 비교(`LineDiffView`), "새 기본값으로 바꾸기"(`ADOPT`)와 "고친 글 유지"(`KEEP`) 단추. 결과는 편집 화면과 같은 콜백(성공은 새 절로 바꾸기, 409 는 다시 읽기와 안내)으로 처리한다. 목록 화면의 표시는 phase 03 의 상태 배지다.

### 2. `web/src/components/admin/shared-instruction-preview.tsx`

`Dialog` 안에 실행 종류 셋의 라디오 묶음(`PREVIEW_SCOPES`), 고르면 읽고 "N자" 와 글(`<pre>` 에 줄바꿈 유지, 세로 스크롤)을 보인다. 실패는 `describeAdminError` 문구. 위 의도 메모의 안내 한 줄.

### 3. `web/src/components/admin/shared-instruction-list.tsx`

`PageFrame` 의 `action` 에 "전체 미리보기" 단추와 위 창.

### 4. `web/src/components/admin/shared-instruction-eval.tsx`

짝 묶음이 있으면 "품질 평가" 칸에 짝 묶음 이름과 "평가 시작" 단추. 누르면 `fetchEvalBundles()` 로 목록을 읽고 `QualityEvalStart` 를 `initialBundles={qualityBundles}` 로 연다. 시작하면 `startOutcome(startQualityEval(...), "품질 화면에")` 의 안내와 품질 화면(`/admin/quality`) 링크. 짝 묶음이 없으면 "이 절과 짝인 평가 묶음이 없어요" 와 품질 화면 링크.

### 5. `web/src/components/admin/shared-instruction-editor.tsx`

위 기본값 바뀜 칸과 품질 평가 칸을 배치한다.

### 6. `web/src/components/admin/quality-eval-start.tsx`, `web/src/components/admin/quality-evals.tsx`, `web/src/lib/quality-eval-outcome.ts`

`initialBundles` 속성. `startOutcome(request, resultPlace)` 와 `Message` 타입을 lib 로 옮기고 `quality-evals.tsx` 는 "여기에" 로 부른다.

### 7. 문서

- `docs/features/admin/admin-area/spec.md`: REQ1 과 DECISION1 의 "비서 설정" 줄 목록 끝에 공통 지침을 더하고 그 줄도 화면이 main 에 들어온 PR 이 더한다는 문장에 포함한다.
- `docs/features/platform/users/README.md`: 관리자 메뉴 설명과 표에 "공통 지침"(`/admin/instructions`)을 도구 뒤에.
- `web/docs/code-architecture.md`: 화면 목록 표에 `/admin/instructions` 와 `/admin/instructions/{key}` 두 줄(이 기능 README 링크).
- `docs/features/admin/shared-instructions/README.md`: `상태:` 를 `구현됨` 으로, "지금 동작" 에 화면(목록, 절 화면, 이력 비교, 기본값 바뀜, 전체 미리보기, 품질 평가 시작)과 preview API, covers 줄에 화면 부품 경로를 더한다. 그 뒤 `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

### 8. `web/test/browser/admin-shared-instructions.spec.ts`

- 상태 `DEFAULT_CHANGED` 인 절을 열면 세 글 비교와 두 단추가 보이고, 각 단추가 `ADOPT`, `KEEP` 요청을 보내 응답의 `MODIFIED` 나 `DEFAULT` 로 표시가 사라진다.
- "전체 미리보기" 에서 세 실행 종류를 차례로 고르면 `scope` 가 다른 요청이 나가고 응답의 글과 "N자" 가 보이며, 실행마다 바뀌는 지시를 넣지 않는다는 안내가 있다.
- "이 서비스의 기능" 절에서 평가 시작 창을 열면 `service-concepts` 만 골라져 있고, 시작하면 `{bundles: ["service-concepts"]}` 요청이 나간다. 묶음을 모두 고르면 창이 빈 목록을 보내므로 묶음 목록 응답에는 묶음을 둘 이상 넣는다. 200 응답이면 "이미 평가가 돌고 있어요" 와 "품질 화면에" 안내, 품질 화면 링크. 짝 묶음이 없는 "도구 호출" 절은 품질 화면 링크만 있다.

## 검증

```bash
cd web && pnpm typecheck && pnpm lint && pnpm format:check
cd web && node --test test/unit/line-diff.test.ts test/unit/shared-instructions-api.test.ts
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser admin-shared-instructions.spec.ts admin-area.spec.ts admin-quality.spec.ts
node --test test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/admin/shared-instruction-default-change.tsx` | 신규 |
| `web/src/components/admin/shared-instruction-preview.tsx` | 신규 |
| `web/src/components/admin/shared-instruction-eval.tsx` | 신규 |
| `web/src/components/admin/shared-instruction-list.tsx` | 수정 |
| `web/src/components/admin/shared-instruction-editor.tsx` | 수정 |
| `web/src/components/admin/quality-eval-start.tsx` | 수정 |
| `web/src/components/admin/quality-evals.tsx` | 수정 |
| `web/src/lib/quality-eval-outcome.ts` | 신규 |
| `web/test/browser/admin-shared-instructions.spec.ts` | 수정 |
| `docs/features/admin/admin-area/spec.md` | 수정 |
| `docs/features/platform/users/README.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
| `docs/features/admin/shared-instructions/README.md` | 수정 |
| `docs/features/admin/README.md` | 수정 |
