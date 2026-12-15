# Phase 01. 저장한 로그인 펼침의 세 절과 펼칠 때 다시 받기

**Execution profile**: standard

## 목표

저장한 로그인 줄을 펼치면 서버가 준 `guide` 를 "할 수 있는 일", "알아 둘 점", "안전하게 지키는 방법" 의 차례로 보인다. 관리자가 작업 지식을 고친 뒤 같은 화면에서 다시 펼쳐도 고친 글이 보이게 펼칠 때마다 목록을 다시 받는다.

**범위 외**: 계약과 backend(PR1 에서 끝났다), 플러그인 연결 상세(`connector-tools.tsx`), 대화의 연결 카드(`components/chat/connection-card.tsx`), 지운 로그인의 기록 줄.

## 컨텍스트

- 목록 응답의 줄마다 필수 칸 `guide`(`abilities`, `notices`, `safety`)가 있다. 모양은 `contracts/control-plane/common.yaml` 의 `SavedLoginGuide` 다. 웹 타입은 `web/src/lib/saved-logins.ts` 의 `SavedLoginItem` 에서 꺼낸다.
- 줄 펼침은 `web/src/components/connector/saved-login-rows.tsx` 의 `SavedLoginRow` 가 `open` 상태로 그린다. 목록 상태는 `connector-catalog.tsx` 의 `saved` 가 갖고 `SavedLoginSection` 에 `onList` 로 넘긴다.
- 플러그인 연결 상세(`connector-tools.tsx`)에는 지금도 "할 수 있는 일" h2 가 있다. 지금 화면이라 그대로 두고, REQ1 테스트는 "안전하게 지키는 방법" 과 "알아 둘 점" 이 없음만 더한다.
- 대화의 연결 카드는 이 PR 이 고치지 않는다. 그 테스트 파일은 지시서 범위 밖이라 diff 로 바뀌지 않음을 보인다.
- 이 PR 은 PR1 의 backend 배포 뒤에 머지한다. 응답에 `guide` 가 없으면 펼침이 깨진다.
- Markdown 은 `@fos/shared/components/chat/markdown.tsx` 의 `Markdown` 을 `density="compact"` 로 쓴다(rule-57, HTML 은 그리지 않는다).

**요구사항**: REQ1, REQ2, REQ3, REQ5, REQ8, REQ10

**근거 문서**: `docs/features/connectors/connection-guide/spec.md`, `docs/features/connectors/connection-guide/design.md` 의 "화면", "계약", "로컬 실제 검증"

## 의도 메모

- 다시 받은 목록으로 목록 전체를 바꾸지 않고 펼친 줄의 `guide` 만 바꾼다. 스위치와 끊기 응답이 오는 중에 늦게 온 목록이 그 값을 되돌리지 않게 하려는 것이다.
- 다시 받기가 실패하면 앞 글을 그대로 둔다. 오류 문구를 띄우지 않는다(설명은 보조 정보다, 스펙 DECISION7).
- `name` 이 없는 능력 글과 `notices`, 안전 줄은 글자 그대로 그린다. `name` 이 있는 글만 Markdown 이다.

## 작업 항목

### 1. `web/src/components/connector/saved-login-guide.tsx` 신규

`SavedLoginGuide({ guide })` 부품. 세 절을 `h3` 제목과 함께 그린다. `notices` 가 비면 "알아 둘 점" 절을 그리지 않는다. 안전 줄 `li` 에 `data-safety-id` 로 `id` 를 둔다.

### 2. `saved-login-rows.tsx`, `connector-catalog.tsx` 수정

- `SavedLoginRow` 를 펼칠 때(`open` 이 거짓에서 참으로) `onExpand(item)` 을 부른다. 펼침 칸의 맨 위에 `SavedLoginGuide` 를 둔다.
- `SavedLoginSection` 에 `onGuide(key, guide)` 를 더하고, `onExpand` 에서 `fetchSavedLogins` 로 목록을 받아 같은 `savedLoginKey` 줄의 `guide` 를 넘긴다. 실패와 예외는 무시한다.
- `ConnectorCatalog` 는 `setSaved(prev => ...)` 로 그 줄의 `guide` 만 바꾼다.

### 3. 브라우저 테스트 `web/test/browser/saved-logins.spec.ts`

- 가짜 줄의 기본값에 `guide` 를 넣는다.
- 쿠팡 줄: 작업 지식 이름과 Markdown 요약, 알아 둘 점 한 줄, 안전 줄 세 개가 차례대로 지금 칸 위에 보인다(`@both`).
- 요약 없는 줄: 공통 글이 보이고 "알아 둘 점" 이 없다.
- 간편인증 줄: 공통 글과 간편인증 안전 줄 세 개.
- 다시 펼치기: 가짜 목록의 요약을 바꾼 뒤 접었다 펼치면 고친 글이 보이고, 다시 받기가 500 이면 앞 글이 남는다.
- `web/test/browser/connector-connection.spec.ts` 의 도구 목록 테스트에 "안전하게 지키는 방법" 제목이 없음을 더한다(REQ1).

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:browser saved-logins.spec.ts
cd web && pnpm test:browser connector-connection.spec.ts
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ2, REQ8 | 로컬 DB 의 쿠팡 공용 작업 지식에 summary 와 terms 절, 쿠팡 저장한 로그인 | 연결 화면에서 쿠팡 줄을 펼친다 | 쿠팡 요약, 약관 한 줄, 로그인 안전 줄 세 개 | 로컬 실제 검증 스택(슬롯 a), 실제 Chromium | worker | 없음 | PR 전 |
| REQ2 | 작업 지식이 없는 사이트의 저장한 로그인 | 그 줄을 펼친다 | 공통 글, 알아 둘 점 없음 | 로컬 실제 검증 스택(슬롯 a) | worker | 없음 | PR 전 |
| REQ3 | 간편 로그인 방식만 저장한 줄 | 그 줄을 펼친다 | `CREDENTIALS_SEALED` 줄이 없다 | 로컬 실제 검증 스택(슬롯 a) | worker | 없음 | PR 전 |
| REQ5 | 연결 화면을 연 채 | 관리자 API 로 올리브영 요약을 고친 뒤 줄을 접었다 다시 펼친다 | 고친 글 | 로컬 실제 검증 스택(슬롯 a) | worker | 없음 | PR 전 |
| REQ10 | 개인 요령에만 summary 를 둔 사이트 | 그 줄을 펼친다 | 공통 글 | 로컬 실제 검증 스택(슬롯 a) | worker | 없음 | PR 전 |
| REQ2 | (설계의 읽기 실패 칸) 로컬 DB 의 공용 파일 하나를 형식에 맞지 않게 고친다(local-stack README 의 DB 접속을 따른다) | 펼치고 스위치를 끄고 켜고 버려도 되는 줄을 끊는다 | 공통 글, 스위치와 끊기가 된다 | 로컬 실제 검증 스택(슬롯 a) | worker | 없음 | PR 전 |
| REQ2, REQ3, REQ5, REQ8, REQ10 | 사용자 본인 계정으로 실제 사이트에 로그인해 저장한 로그인을 만든다(사람 단계는 코디네이터에게 알린다) | 하지 못한 칸은 PR 본문에 까닭을 적는다 | 까닭이 적혀 있다 | 로컬 실제 검증 스택(슬롯 a) | worker | 없음 | PR 전 |
| REQ1 | 토스증권 연결 | 연결 상세를 연다 | 지금 화면 그대로 | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ2, REQ3 | 사람 계정의 네이버(작업 지식 여럿, 간편 로그인 계정), 간편인증 | 배포 뒤 펼친다 | 이름별 요약과 계정 글, 간편인증 줄 세 개 | 운영 사람 계정 | 코디네이터 | 배포: 이 PR | PR 뒤 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/connector/saved-login-guide.tsx` | 신규 |
| `web/src/components/connector/saved-login-rows.tsx` | 수정 (펼칠 때 다시 받기, 세 절) |
| `web/src/components/connector/connector-catalog.tsx` | 수정 (줄의 guide 만 바꾸기) |
| `web/src/lib/saved-logins.ts` | 수정 (`SavedLoginGuide` 타입, `withGuide`) |
| `web/test/unit/saved-logins.test.ts` | 수정 |
| `web/test/browser/saved-logins.spec.ts` | 수정 |
| `web/test/browser/connector-connection.spec.ts` | 수정 |
