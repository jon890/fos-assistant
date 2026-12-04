# Phase 03. 메뉴 줄, 절 목록, 절 편집과 이력

**Execution profile**: standard

## 목표

관리자 메뉴 "비서 설정" 끝에 "공통 지침" 줄을 더하고, 절 목록 화면과 절 하나의 편집 화면(경고, 글자 수, 저장, 충돌, 이력과 비교, 되돌리기)을 만든다.

**범위 외**: 기본값 바뀜의 세 글 비교와 두 단추, 전체 미리보기, 품질 평가 시작(phase 04).

## 컨텍스트

**요구사항**: REQ8, REQ9, REQ10

**근거 문서**: `docs/features/admin/shared-instructions/spec.md` 의 REQ8, REQ9, REQ10, `docs/features/admin/shared-instructions/design.md` 의 "화면(PR2)", 결정 DECISION12, `docs/code-rules/rule-58.md`, `docs/code-rules/rule-69.md`

- 메뉴는 `web/src/components/shell/admin-shell.tsx` 의 `GROUPS` 다. "비서 설정" 의 지금 마지막 줄은 도구(`/admin/tools`)다. 설계 DECISION12 대로 그 뒤에 `{ href: "/admin/instructions", label: "공통 지침", icon: ScrollText }` 를 더하고, 머리 주석의 기억 줄 안내를 "기억 줄은 그 화면을 만드는 PR 이 공통 지침 앞에 더한다" 로 고친다.
- MEMBER 는 `web/src/app/admin/layout.tsx` 가 막는다. 페이지는 `web/src/app/admin/quality/page.tsx` 처럼 `auth()` 와 `redirectMemberHome()` 을 부른다.
- 화면 머리 틀은 `web/src/components/ui/page-frame.tsx` 의 `PageFrame` 이다. 실패 안내와 뼈대는 `web/src/components/ui/page-state.tsx` 의 `LoadFailure`, `ListSkeleton`, 읽는 중 화면은 `web/src/app/admin/models/loading.tsx` 의 `PageSkeleton` 이다.
- 시각 표시는 `web/src/lib/format.ts` 의 `formatWhen`.
- 데이터 호출과 문구 함수는 phase 02 의 `web/src/lib/shared-instructions-api.ts`, 줄 비교는 `web/src/lib/line-diff.ts` 다.
- 브라우저 테스트는 Control Plane 응답을 `page.route` 로 바꿔 끼운다(선례 `web/test/browser/admin-model-tiers.spec.ts`). 실제 저장하면 다른 검사가 보는 그룹 지침이 바뀌므로 쓰기 요청도 가로챈다.
- 메뉴 줄 순서는 `web/test/browser/admin-area.spec.ts` 가 단언한다. 그 목록에 "공통 지침" 을 도구 뒤에 넣는다.

## 의도 메모

- 편집 중의 글(`draft`)은 화면 상태에 두고, 다시 읽기와 409 로 덮지 않는다(rule-69). 저장이 성공했을 때만 `draft` 를 응답의 `body` 로 맞춘다.
- 409 를 받으면 쓰던 글을 남긴 채 절을 다시 읽고, 다시 읽은 지금 글과 쓰던 글의 줄 비교를 보인다. 다시 읽은 `revision` 으로 다시 저장할 수 있다.
- 마지막으로 고친 사람 칸: `lastReason` 이 `DEFAULT_CAUGHT_UP` 이면 "배포로 기본값과 같아짐", 시각은 있는데 이름이 없으면 "지운 사용자", 버전이 없으면 "-".
- 글자 수는 JavaScript `length` 다. Control Plane 의 `String.length()` 와 같은 단위다(설계 "관리자 API").
- 이력 버전의 비교 기준은 "지금 글" 과 "기본값" 둘 중에서 고른다. 기본값으로 되돌린 버전은 본문 대신 "기본값으로 되돌린 버전" 을 보이고, 되돌리면 기본값을 따르게 된다고 알린다.

## 작업 항목

### 1. `web/src/components/shell/admin-shell.tsx`

위 메뉴 줄과 주석.

### 2. `web/src/app/admin/instructions/page.tsx` 와 `web/src/app/admin/instructions/loading.tsx`

메타 제목 "공통 지침". `SharedInstructionList` 를 그린다.

### 3. `web/src/components/admin/shared-instruction-list.tsx`

`PageFrame` 제목 "공통 지침", 한 줄 설명(모든 에이전트 실행에 들어가는 공통 지침을 절마다 고친다는 것). 표의 줄마다 절 이름(절 화면 링크, `prefetch={false}`), 넣는 실행(`scopeLabel`), 상태(`stateLabel`, `DEFAULT_CHANGED` 는 눈에 띄는 배지), 마지막으로 고친 사람과 때, 지금 글자 수. 읽기 실패는 `LoadFailure` 에 `describeAdminError(code)` 문구를 넣어 `SHARED_INSTRUCTION_UNREADABLE` 을 안내한다. 화면이 좁으면 표 안에서 가로로 스크롤한다. `PageFrame` 의 `action` 자리는 phase 04 의 전체 미리보기 단추가 쓴다.

### 4. `web/src/app/admin/instructions/[key]/page.tsx`

`SECTION_KEY` 가 아니면 `notFound()`. `SharedInstructionEditor` 에 열쇠를 넘긴다.

### 5. `web/src/components/admin/shared-instruction-editor.tsx`

- 머리: 뒤로 가기("공통 지침"), 제목은 절 이름, 설명은 넣는 실행.
- 경고가 있으면 편집 영역 위에 경고 `Notice`(role="note").
- `Textarea`(label "본문"), 그 아래 "지금 N자, 기본값보다 +M자"(같으면 "기본값과 같은 길이") 와 "늘어난 글은 {넣는 실행} 마다 입력에 매번 들어가요." 한 줄.
- "저장" 단추는 `draft` 가 지금 글과 다르고 공백뿐이 아닐 때만 켠다. "기본값으로 되돌리기" 는 상태가 `DEFAULT` 가 아닐 때만 보인다(`restoreSharedInstruction(key, null, revision)`).
- 저장 결과: 200 이면 상태와 `draft` 를 새 절로 바꾸고 "저장했어요" 안내. 409 면 위 의도 메모의 충돌 흐름. 그 밖은 `describeAdminError` 문구.

### 6. `web/src/components/admin/shared-instruction-history.tsx`

버전 목록(새것부터. 번호, 저장한 사람, 때, `restoredFrom` 이면 "버전 N 으로 되돌림", 기본값 표시 버전이면 "기본값으로 되돌림"). 한 버전을 고르면 비교 기준(지금 글, 기본값) 선택과 `LineDiffView`, "이 버전으로 되돌리기" 단추(`restoreSharedInstruction(key, revision, currentRevision)`). 되돌리기 결과는 편집 화면과 같은 방식으로 처리한다(부모가 넘긴 콜백).

### 7. `web/src/components/admin/line-diff-view.tsx`

`diffLines` 결과를 줄마다 그린다. 더한 줄은 `+` 와 초록 배경, 뺀 줄은 `-` 와 빨강 배경, 같은 줄은 그대로. 색만으로 구분하지 않도록 줄 앞 기호와 `sr-only` "더한 줄", "뺀 줄" 을 둔다. 위에 "더한 줄 N, 뺀 줄 M" 요약.

### 8. `web/test/browser/admin-shared-instructions.spec.ts`

목록과 한 절 응답을 바꿔 끼우고 쓰기 요청은 가로채 본문을 모은다.
- 메뉴의 "비서 설정" 아래 "공통 지침" 링크가 있고, 목록에 절마다 한 줄, 고친 절은 "고침" 과 고친 사람 이름이 보인다.
- 목록 응답이 500 `SHARED_INSTRUCTION_UNREADABLE` 이면 그 안내가 보인다.
- "정리된 결과" 와 "연결 카드" 절에는 경고가, "답변 형식" 에는 경고가 없다. 경고가 있는 절도 저장 요청이 나간다.
- 글을 100자 늘리면 "+100자" 가 보이고, 저장 뒤 상태가 "고침" 이다.
- 저장이 409 면 쓰던 글이 편집 영역에 남고 비교가 보인다. 다시 저장하면 두 번째 요청의 `revision` 이 다시 읽은 절의 `revision` 이다.
- 이력에서 버전을 고르면 더한 줄과 뺀 줄이 보이고 "이 버전으로 되돌리기" 가 `toRevision` 을 담은 요청을 보낸다.

### 9. `web/test/browser/admin-area.spec.ts`

메뉴 줄 순서 단언에 "공통 지침" 을 "도구" 뒤에 더한다. MEMBER 가 관리자 주소를 열면 돌려보내는 기존 검사에 `/admin/instructions` 를 더한다.

## 검증

```bash
cd web && pnpm typecheck && pnpm lint && pnpm format:check
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser admin-shared-instructions.spec.ts admin-area.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/shell/admin-shell.tsx` | 수정 |
| `web/src/app/admin/instructions/page.tsx` | 신규 |
| `web/src/app/admin/instructions/loading.tsx` | 신규 |
| `web/src/app/admin/instructions/[key]/page.tsx` | 신규 |
| `web/src/components/admin/shared-instruction-list.tsx` | 신규 |
| `web/src/components/admin/shared-instruction-editor.tsx` | 신규 |
| `web/src/components/admin/shared-instruction-history.tsx` | 신규 |
| `web/src/components/admin/line-diff-view.tsx` | 신규 |
| `web/test/browser/admin-shared-instructions.spec.ts` | 신규 |
| `web/test/browser/admin-area.spec.ts` | 수정 |
