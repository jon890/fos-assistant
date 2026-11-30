# Phase 05. 사용 사례 탭이 플러그인이 필요 없는 사례를 보이고 「시작하기」 로 기본 대화에 보낸다

**Execution profile**: standard

## 목표

`/use-cases` 가 `GET /api/v1/use-cases` 의 위 묶음 카드를 보이고, 「시작하기」 가 그 글을 기본 대화에 보낸다.

**범위 외**: 플러그인 사례와 아래 묶음의 내용, 연결할 때 저절로 붙이기(PR2). 아래 묶음은 비면 그리지 않는다.

## 컨텍스트

**요구사항**: REQ5(PR1 몫)

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「사용 사례」 의 「시작하기」, design DECISION20

- 브라우저의 API 호출은 같은 주소의 서버 라우트를 거친다(rule-55, `web/src/app/api/` 아래의 다른 라우트를 본다).
- 기본 대화의 보내기는 `components/chat/use-conversation-send.ts` 가 하고 답이 도는 중이면 대기열에 넣는다.

## Blocked 조건

- 앞 phase 까지의 운영 코드 변경이 상한(1500줄)의 80% 를 넘으면 이 phase 를 다음 PR 로 미루고 코디네이터에게 알린다. 탭 바의 「사용 사례」 자리를 어떻게 둘지 묻는다.

## 의도 메모

- 글은 `sessionStorage` 에 두고 기본 대화의 입력이 처음 그려질 때 꺼내 지운 뒤 보낸다. 주소에 넣지 않는다.

## 작업 항목

### 0. 사용 사례 API(새 최상위 패키지 `usecase`)

- `backend/src/main/resources/use-cases/general.json`: `id`, `title`, `prompt`, `description` 배열.
- `usecase/application/UseCases`: 자원 파일을 읽고 `available`(플러그인이 필요 없는 사례), `connectable`(빈 목록) 을 낸다.
- `usecase/presentation/UseCaseController`: `GET /api/v1/use-cases`. 통합 테스트 `UseCaseControllerTest` 가 위 묶음의 일반 사례를 본다.
- `TopLevelPackageOrder.ORDER` 의 `connector` 뒤에 `usecase` 를 둔다.

### 1. `app/api/use-cases/route.ts`(신규), `lib/use-cases.ts`(신규: 응답 모양 검사와 「시작하기」 글 저장·꺼내기)

### 2. `app/use-cases/page.tsx`(신규), `components/usecase/use-case-list.tsx`(신규)

### 3. 기본 대화가 처음 그려질 때 꺼낸 글을 보낸다(`use-conversation-session.tsx` 또는 `use-conversation-send.ts` 의 기존 보내기 길)

### 4. 테스트

- `web/test/node/use-cases.test.ts`: 응답 모양 검사, 저장한 글을 한 번만 꺼낸다.
- 브라우저 `use-cases.spec.ts`: 카드가 보이고 「시작하기」 가 대화 탭으로 가 보낸 메시지로 보인다. 도는 답이 있으면 대기열.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
cd web && node --test test/node/use-cases.test.ts
cd web && pnpm test:browser test/browser/use-cases.spec.ts
cd backend && ./gradlew test --tests '*UseCase*' --tests '*ArchitectureRules*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/usecase/application/UseCases.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usecase/presentation/UseCaseController.java` | 신규 |
| `backend/src/main/resources/use-cases/general.json` | 신규 |
| `backend/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/usecase/UseCaseControllerTest.java` | 신규 |
| `web/src/app/api/use-cases/route.ts` | 신규 |
| `web/src/lib/use-cases.ts` | 신규 |
| `web/src/app/use-cases/page.tsx` | 신규 |
| `web/src/components/usecase/use-case-list.tsx` | 신규 |
| `web/src/components/chat/use-conversation-send.ts` | 수정 |
| `web/test/node/use-cases.test.ts` | 신규 |
| `web/test/browser/use-cases.spec.ts` | 신규 |
