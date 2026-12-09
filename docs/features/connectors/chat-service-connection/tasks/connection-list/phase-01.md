# Phase 01. 연결 화면 한 목록과 필터, 끊기

**Execution profile**: standard

## 목표

`/connections` 에서 연결한 플러그인과 저장한 로그인을 한 목록으로 보고 끊게 한다. 새 연결은 대화로 보낸다.

**범위 외**: 서버의 끊기와 쿠키 삭제(main 에 있음, `SavedLogins.delete`, `SavedLoginCookieClearTest`). 연결 하나 화면의 입력 칸. 간편인증 정보(PR8).

## 컨텍스트

**요구사항**: REQ4

**근거 문서**: `docs/features/connectors/chat-service-connection/spec.md`, `docs/features/connectors/chat-service-connection/design.md` 의 "PR3 연결 관리 화면"

- 연결 목록은 `web/src/components/connector/connector-catalog.tsx`, 저장한 로그인은 `web/src/components/browser/saved-logins.tsx` 가 그린다.
- 사용 사례의 "시작하기" 는 `web/src/components/use-cases/use-case-list.tsx` 의 `sendInChat` 으로 탭 사이 저장소에 글을 두고 `/` 로 간다.
- 서버의 `DELETE /api/v1/browser/saved-logins/{site}` 는 사람 잠금이나 카드 입력 중이면 409 `BROWSER_LOGIN_BUSY` 를 낸다.

## 의도 메모

- 필터는 서버 페이지가 `searchParams` 로 읽어 넘긴다. 클라이언트에서 `useSearchParams` 를 쓰면 Suspense 경계가 더 필요하다.
- 연결 안 된 플러그인 카드는 상세 화면 대신 대화로 보낸다. 상세 화면의 입력 칸은 주소로는 그대로 열린다.

## 작업 항목

### 1. `web/src/lib/connection-filter.ts` 신규

`filter` 값 읽기(모르는 값은 전체), 플러그인과 저장한 로그인의 필터 판정, 연결 요청 글 `"○○ 연결해 줘"`.

### 2. 대화로 보내기 공용 함수

`web/src/lib/use-cases.ts` 에 `sendInChat(text, push)` 를 두고 사용 사례 목록, 사용 사례 상세의 "연결하기", 연결 화면이 함께 쓴다.

### 3. 연결 화면

`connector-catalog.tsx` 가 두 API 를 함께 읽고 필터 칩, 등급 구역, 저장한 로그인 구역, 지운 로그인의 기록(전체에서만)을 그린다. 저장한 로그인 줄은 `web/src/components/connector/saved-login-rows.tsx` 로 옮기고 "지우기" 를 "끊기" 로 바꾼다. 줄을 누르면 세부가 펼쳐진다.

### 4. `/browser` 에서 저장한 로그인을 뺀다. 알림의 저장한 로그인 링크를 `/connections` 로 바꾼다.

### 5. 테스트

`web/test/node/connection-filter.test.ts`, `web/test/browser/saved-logins.spec.ts`(주소를 `/connections` 로), `web/test/browser/connector-connection.spec.ts`, `web/test/browser/use-cases.spec.ts`, 새 `web/test/browser/connections-list.spec.ts`.

## 검증

```bash
cd web && pnpm typecheck && pnpm lint && pnpm test:node
cd web && node --test test/node/connection-filter.test.ts
cd web && pnpm test:browser saved-logins.spec.ts connector-connection.spec.ts use-cases.spec.ts connections-list.spec.ts
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ4 | 연결한 플러그인, 연결 안 한 플러그인, 저장한 로그인, 지운 로그인 기록 | `/connections` 를 열고 필터 세 개를 차례로 고른 뒤 새로 고침 | 전체는 모두와 지운 기록, 연결함은 연결한 플러그인과 저장한 로그인, 연결 안 함은 연결 안 한 플러그인만. 주소의 `filter` 가 남음 | 가짜 응답을 쓰는 로컬 브라우저 테스트(`connections-list.spec.ts`) | worker | 없음 | PR 전 |
| REQ4 | 저장한 로그인 하나, 끊기가 409 를 내는 경우와 성공하는 경우 | "끊기" 를 누르고 확인 | 409 면 "지금은 끊을 수 없어요" 와 목록 유지, 성공하면 지운 기록으로 옮김 | 로컬 브라우저 테스트(`saved-logins.spec.ts`) | worker | 없음 | PR 전 |
| REQ4 | 연결 안 한 플러그인과 연결이 필요한 사용 사례 카드 | "연결하기" 를 누름 | 대화 탭으로 가 "○○ 연결해 줘" 가 보낸 메시지로 보임 | 로컬 브라우저 테스트(`connections-list.spec.ts`, `use-cases.spec.ts`) | worker | 없음 | PR 전 |
| REQ4 | 브라우저 화면 | `/browser` 를 엶 | 저장한 로그인 부분이 없음 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/connection-filter.ts` | 신규 |
| `web/src/components/connector/saved-login-rows.tsx` | 신규(옮김) |
| `web/src/components/connector/connector-catalog.tsx` | 수정 |
| `web/src/app/connections/page.tsx` | 수정 |
| `web/src/app/browser/page.tsx` | 수정 |
| `web/src/lib/use-cases.ts` | 수정 |
| `web/src/lib/notification.ts` | 수정 |
| `web/src/components/use-cases/use-case-list.tsx` | 수정 |
| `web/src/components/use-cases/use-case-detail.tsx` | 수정 |
| `web/test/node/connection-filter.test.ts` | 신규 |
| `web/test/browser/connections-list.spec.ts` | 신규 |
| `web/test/browser/saved-logins.spec.ts` | 수정 |
