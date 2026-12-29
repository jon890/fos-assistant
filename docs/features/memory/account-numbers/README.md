# 저장한 계좌

상태: 일부 구현

covers: `backend/core/src/main/java/com/bifos/assistant/browser/bankaccount/`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/account/`, `backend/core/src/main/java/com/bifos/assistant/connector/accountcard/`, `web/src/app/api/me/accounts/`, `web/src/components/profile/saved-accounts-card.tsx`, `web/src/components/profile/use-saved-accounts.ts`, `web/src/components/account/`, `web/src/lib/saved-accounts.ts`, `web/src/lib/saved-accounts-route.ts`, `web/src/app/api/chat/conversations/[conversationId]/account-cards/`, `web/src/components/chat/use-account-cards.tsx`, `web/src/components/chat/use-account-entry.ts`, `web/src/components/chat/account-card.tsx`, `web/src/components/chat/ask-save-account.tsx`, `web/src/components/chat/saved-account-line.tsx`, `web/src/lib/account-card.ts`, `web/src/lib/account-card-route.ts`, `docs/features/memory/account-numbers/spec.md`, `docs/features/memory/account-numbers/design.md`, `docs/features/memory/account-numbers/flow.md`

환불받을 계좌나 돈을 받을 계좌를 암호화해 저장해 두고, 비서가 물을 때마다 다시 말하지 않게 하는 기능이다.
예를 들어 "생활비 계좌로 환불 신청해 줘" 라고 하면 비서는 저장한 계좌 가운데 「생활비」 를 고르고, 번호는 서버가 신청서의 칸에 넣는다. 비서에게는 은행과 별명, 뒤 네 자리만 보인다.

서버의 저장과 `/api/v1/me/accounts` API, 설정의 「내 프로필」(`/settings/profile`)에서 보고 더하고 고치고 지우는 카드, 비서 도구 `account_list`, `account_save`, `account_card` 와, 번호를 넣고 바꾸고 다시 보고 계좌를 지우는 대화 카드와 저장한 줄을 서버와 화면까지 구현했다. 비서는 이 도구들을 받아 대화에서 계좌를 저장하고 고친다. 말만 한 번호는 부탁한 일이 끝난 뒤 저장할지 한 번 묻는 카드로 보이고, 저장하지 않기로 하면 다시 묻지 않는다. 이 카드에서는 누구 계좌인지와 은행, 예금주, 별명을 고쳐 저장할 수 있다.
저장과 카드 띄우기는 사람이 직접 쓴 메시지에 답하는 실행만 하고, 목록은 그 대화가 맡긴 하위 작업도 읽는다. 예약 작업과 거기서 이어진 실행, 아침 브리핑, 먼저 살펴보기는 셋 다 쓰지 못한다.
번호 바꾸기와 지우기는 설정 화면이나 대화의 카드에서 사람이 눌러야만 되고, 비서의 도구는 카드만 띄운다.
처음 볼 코드는 서버의 [`BankAccounts`](../../../../backend/core/src/main/java/com/bifos/assistant/browser/bankaccount/application/service/BankAccounts.java), 화면의 [`SavedAccountsCard`](../../../../web/src/components/profile/saved-accounts-card.tsx), 도구의 [`McpAccountSaveTool`](../../../../backend/core/src/main/java/com/bifos/assistant/mcp/tool/account/application/service/McpAccountSaveTool.java), 카드의 화면인 [`useAccountCards`](../../../../web/src/components/chat/use-account-cards.tsx), 카드의 답을 받는 [`AccountCardAnswers`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/accountcard/application/service/AccountCardAnswers.java), 묻는 카드를 숨겼다 보이는 [`AccountCardAsks`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/accountcard/application/service/AccountCardAsks.java) 이다.
신청서 같은 화면의 칸에 번호를 넣는 일은 브라우저 서비스까지만 구현했고, 비서는 아직 부르지 못한다. 비서의 도구 `browser_secret_fill` 에 계좌번호를 더하는 일과 사이트마다 한 번 묻는 허락 카드가 남았다(PR5). 그 전에는 "번호 보기" 로 복사해 쓴다. 기억에는 지금도 계좌번호를 남기지 않는다. 거르는 곳은 [기억 저장 기준](../memory-capture-rules/README.md) 의 `MemorySecrets` 이고, 사람이 직접 적은 계좌번호면 거절 글이 `account_save` 를 알린다.

요구와 결정은 [스펙](spec.md), 지금 흐름과 바꿀 흐름은 [흐름](flow.md), 저장하는 자리와 도구, PR 나눔과 검증할 칸은 [기술 설계](design.md) 가 갖는다.

## 다른 기능과의 관계

- [기억](../memory/README.md) 에는 계좌번호를 계속 저장하지 않는다. 기억 본문은 비서에게 그대로 보이고 요약은 매 대화에 들어가기 때문이다.
- [사용자 프로필](../user-profile/README.md) 과 따로 둔다. 화면만 「내 프로필」 에 함께 둔다.
- 본인 정보 한 벌과 같은 테이블, 같은 암호화를 쓴다. 그 저장은 [대화로 하는 서비스 연결 설계](../../connectors/chat-service-connection/design.md) 가 갖는다.
- 값을 화면의 칸에 넣고 다시 읽을 때 가리는 일은 [비서가 이어서 하는 로그인 설계](../../browser/assistant-login/design.md) 의 길(`secret.fill`)을 쓴다.
- 송금과 이체는 이 기능에 없다. 돈이 나가는 화면은 [결제 화면은 비서가 판단하기](../../connectors/money-screen-judgment/README.md) 를 따른다.
