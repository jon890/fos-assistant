# Phase 04. 연결 화면의 에이전트 고르기를 지우고 붙인 결과를 보인다

**Execution profile**: standard

## 목표

연결을 마친 화면이 고르는 화면 없이 「「Gmail 담당」 에 붙였어요」 와 사용 시점 안내를 보이고, 만들지 못했으면 「다시 만들기」 하나를, 기본 비서에만 붙은 배포 전 연결이면 지금의 전문 에이전트 만들기 제안을 보인다.

**범위 외**: 사용 사례 탭(PR1b 뒤). 에이전트 상세의 붙이기와 떼기는 그대로 둔다.

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「연결할 때 저절로 붙이기(PR2)」, `docs/features/connector.md` 의 「연결 뒤 에이전트 고르기」 와 「연결 뒤 전문 에이전트 제안」

- 연결 화면은 `web/src/components/connector/connector-connection-panel.tsx` 다. 연결을 마치면 `justConnected` 가 참이 되고 `ConnectorOnboarding`(`components/agent/connector-onboarding.tsx`)이 제안이나 고르기(`components/connector/connector-agent-chooser.tsx`)를 그린다. 붙인 에이전트 목록은 `components/connector/connector-bound-agents.tsx` 이고 「쓸 에이전트 고르기」·「다른 에이전트에도 붙이기」 단추가 있다.
- 단추 연결은 `components/connector/oauth-callback.tsx` 가 완료를 보내고 `/connections/<id>?oauth=CONNECTED` 로 옮긴다. 응답에 `autoSpecialist` 가 없으므로 그 화면은 연결을 다시 읽은 바인딩으로 정한다.
- 기본 비서의 번호는 `fetchChatAgents`(`lib/chat-api.ts`)의 `primary` 로 안다(`lib/agent.ts` 의 `primaryCode`).
- 사용 시점 안내는 `lib/connector-onboarding.ts` 의 `boundReadiness`, 다시 만들기는 `lib/specialist-agent.ts` 의 `createSpecialistAgent` 와 `specialistDraft` 다.

## 작업 항목

### 1. `web/src/lib/connection.ts`

연결 응답 타입에 `autoSpecialist?: { status: "ATTACHED" | "SKIPPED" | "FAILED"; agentCode: string | null; agentName: string | null; reason: string | null } | null` 을 더한다.

### 2. `web/src/lib/connector-onboarding.ts`

`agentChoices` 와 그 타입을 지우고 `connectedNotice(input: { status, available, autoSpecialist, bindings, primaryCode, justConnected }): ConnectedNotice | null` 을 더한다. **막 연결했는지와 상관없이 정한다.** 이미 준비됐는데 전문 에이전트가 없는 연결(배포 전 연결, 사용자가 뗀 연결, 기본 비서에만 붙은 연결)이 막다른 길이 되지 않게 하려는 것이다(spec DECISION24, design 「사용 사례」 의 기본 비서에만 붙은 연결 문단).

| 입력 | 결과 |
| --- | --- |
| 연결이 `READY` 가 아니거나 카탈로그에 없다 | null |
| `autoSpecialist.status` 가 `FAILED` | `{ kind: "failed" }` |
| `autoSpecialist.status` 가 `ATTACHED` | `{ kind: "attached", agentName, readiness }`. 글은 「「{이름}」에 붙였어요.」 |
| 기본 비서가 아닌 바인딩이 있고 막 연결했다(단추 연결의 돌아오기, `SKIPPED`) | `{ kind: "using", agentName, readiness }`. 글은 「「{이름}」에서 이 서비스를 써요.」. 새로 붙였는지 알 수 없어 「붙였어요」 라고 하지 않는다 |
| 기본 비서가 아닌 바인딩이 있고 막 연결하지 않았다 | null. 「붙인 에이전트」 목록이 보인다 |
| 기본 비서가 아닌 바인딩이 없다(바인딩이 없거나 기본 비서뿐) | `{ kind: "offer" }` |

`readiness` 는 그 바인딩의 `boundReadiness` 다. 쓰이지 않게 되는 `lib/specialist-agent.ts` 의 `shouldOfferSpecialist` 와 그 테스트를 지운다.

### 3. `web/src/components/connector/connector-connected-notice.tsx`(신규)

`connectedNotice` 결과를 그린다. `attached` 와 `using` 은 위 표의 글과 readiness 한 줄, 비서에게 부탁하면 그 에이전트에게 맡긴다는 지금 안내 한 줄, 닫기. `failed` 는 「전문 에이전트를 만들지 못했어요.」 와 「다시 만들기」(그 플러그인 제목의 `specialistDraft`, `detach: false`, 색 없음으로 `createSpecialistAgent`)이고 성공하면 바인딩을 다시 읽는다. `offer` 는 지금의 `SpecialistAgentOffer` 를 그대로 쓰되 「고른 에이전트에 붙이기」 를 빼고 「나중에」 만 둔다.

### 4. 지우고 고치기

- `connector-agent-chooser.tsx`, `components/agent/connector-onboarding.tsx` 를 지운다
- `connector-connection-panel.tsx` 는 등록과 확인 응답의 `autoSpecialist` 를 기억하고, 연결이 `READY` 이면 기본 비서 번호를 읽어 `ConnectorConnectedNotice` 를 그린다. 닫으면 그 화면에서는 다시 그리지 않는다. 고르기를 여는 분기와 `chooser` 상태를 지운다. `?agent=` 로 온 경우는 아래 「`?agent=` 로 온 연결」 을 따른다
- `connector-bound-agents.tsx` 의 `onChoose` 와 단추를 지운다
- `specialist-agent-offer.tsx` 에서 「고른 에이전트에 붙이기」 를 지운다(그 단추를 부르는 `onDecline` 은 「나중에」 로 바꾼다)

### 5. `?agent=` 로 온 연결(spec DECISION53)

에이전트 상세의 「외부 서비스 연결하기」(`components/agent/agent-connections-section.tsx`)를 지운다. 연결 목록과 연결 화면은 `?agent=` 를 읽지 않는다. `connector-catalog.tsx` 의 안내와 카드 링크, `app/connections/page.tsx` 와 `app/connections/[id]/page.tsx` 의 `preferredAgent`, `lib/connection-oauth.ts` 의 시작 메모와 `oauth-callback.tsx` 의 `agent` 전달, `connector-oauth.tsx` 의 그 인자를 지운다.

### 6. 이 phase 를 검증하는 테스트

- `web/test/unit/connector-onboarding.test.ts`: `agentChoices` 사례를 지우고 위 표의 네 줄과 `ATTACHED` 가 가리키는 에이전트를 고르는 사례를 둔다
- `web/test/browser/connector-onboarding.spec.ts`: 고르기 사례(「연결을 마치면 같은 자리에서 고른 에이전트에 붙이고…」, 「에이전트 화면에서 외부 서비스 연결하기로 가면…」, 셸 도구 확인 창 두 사례, 「붙일 수 있는 에이전트가 없으면…」)를 지우고 아래로 바꾼다. 등록 응답에 `autoSpecialist: ATTACHED` 가 오면 고르기 없이 「「검사용 메모 담당」에 붙였어요.」 가 보인다. `FAILED` 면 「다시 만들기」 가 보이고 누르면 붙였다는 안내로 바뀐다. 기본 비서에만 붙은 연결과 붙은 곳이 없는 준비된 연결을 열면(막 연결하지 않아도) 제안이 보인다. 단추 연결로 돌아와 바인딩에 전문 에이전트가 있으면 「「…」에서 이 서비스를 써요.」 가 보인다
- `web/test/browser/connector-connection.spec.ts`: testid `connector-agent-chooser` 와 「쓸 에이전트 고르기」, 「다른 에이전트에도 붙이기」 를 찾는 곳을 새 동작으로 바꾼다
- `web/test/unit/specialist-agent.test.ts`: `shouldOfferSpecialist` 사례를 지운다

## 검증

```bash
cd web && node --test test/unit/connector-onboarding.test.ts test/unit/specialist-agent.test.ts
cd web && npx tsc --noEmit
cd web && npx eslint src/components/connector src/components/agent src/lib/connector-onboarding.ts src/lib/connection.ts
cd web && npx playwright test --config test/browser/playwright.config.ts connector-onboarding.spec.ts connector-connection.spec.ts connector-oauth.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/connection.ts` | 수정 (`autoSpecialist`) |
| `web/src/lib/connector-onboarding.ts` | 수정 (`agentChoices` 를 지우고 `connectedNotice`) |
| `web/src/components/connector/connector-connected-notice.tsx` | 신규 |
| `web/src/components/connector/connector-agent-chooser.tsx` | 삭제 |
| `web/src/components/agent/connector-onboarding.tsx` | 삭제 |
| `web/src/components/connector/connector-connection-panel.tsx` | 수정 (고르기 대신 붙인 결과) |
| `web/src/components/connector/connector-bound-agents.tsx` | 수정 (고르기 단추 삭제) |
| `web/src/components/agent/specialist-agent-offer.tsx` | 수정 (「고른 에이전트에 붙이기」 삭제) |
| `web/src/components/agent/agent-connections-section.tsx` | 수정 (「외부 서비스 연결하기」 삭제) |
| `web/src/components/connector/connector-catalog.tsx` | 수정 (`?agent=` 삭제) |
| `web/src/app/connections/page.tsx` | 수정 (`?agent=` 삭제) |
| `web/src/app/connections/[id]/page.tsx` | 수정 (`?agent=` 삭제) |
| `web/src/lib/connection-oauth.ts` | 수정 (시작 메모의 에이전트 삭제) |
| `web/src/components/connector/oauth-callback.tsx` | 수정 (에이전트 전달 삭제) |
| `web/src/components/connector/connector-oauth.tsx` | 수정 (에이전트 인자 삭제) |
| `web/test/unit/connector-onboarding.test.ts` | 수정 |
| `web/test/browser/connector-onboarding.spec.ts` | 수정 |
| `web/test/browser/connector-connection.spec.ts` | 수정 |
| `web/src/lib/specialist-agent.ts` | 수정 (`shouldOfferSpecialist` 삭제) |
| `web/test/unit/specialist-agent.test.ts` | 수정 |
