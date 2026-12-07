# Phase 04. 담당이 `prepare_offer` 의 `pick` 으로 같은 호출에서 카드를 고른다

**Execution profile**: standard

## 목표

`prepare_offer` 의 모델 입력에 선택 칸 `pick: {seller_url, options, quantity, reason}` 을 더하고, 최종 결제 승인을 쓸 수 있는 카드면 Control Plane 이 카드를 봉인한 같은 트랜잭션에서 `CHOSEN`(`by` 는 `DELEGATED` 나 `SINGLE`)으로 바꾼다. 조건이 맞지 않으면 카드를 `OPEN` 으로 두고 그 까닭을 모델에 준다.

**범위 외**: 다시 찾기 입력의 `pick` 안내(뒤 PR).

## 컨텍스트

- 규칙은 `docs/features/connectors/purchase-flow/design.md` 의 "담당이 고를 때" 와 [ADR-20261207 / purchase-agent-pick](../../../../../adr/ADR-20261207-purchase-agent-pick.md) 다.
- `ProductOfferIntakeService.create` 가 모델 인자(`call.argsJson()`)를 대시보드 준비(`hermes.prepareOffer`)에 그대로 넘긴다. `pick` 은 Control Plane 이 읽고 대시보드에는 빼고 넘긴다.
- 사람이 고를 때의 계산은 `ProductOffers.chooseLocked` 와 `OfferSnapshot.price(seller, options, quantity)` 다. 최종 결제 승인 조건은 `CheckoutDrafts.enabled()` 와 `drafts.supports(offer)` 다.
- 모델 입력 정의는 `connectors/naver-shopping/src/server.ts` 의 `inputSchema`, 도구 설명은 `connectors/naver-shopping/assistant.json`, 쓰는 요령은 `connectors/naver-shopping/skills/naver-shopping/SKILL.md` 다. MCP SDK 는 선언하지 않은 키를 지운다.
- 사용자 결정(2026-12-07): 이 PR 에서 `connectors/naver-shopping` 의 입력 정의, 설명, 스킬 한 단락과 테스트를 함께 고친다.

**요구사항**: REQ14

**근거 문서**: `docs/features/connectors/purchase-flow/design.md`, `docs/adr/ADR-20261207-purchase-agent-pick.md`

## 의도 메모

- 고르기를 맡겼는지와 후보 수는 담당이 정한다. Control Plane 은 낱말이나 사이트로 판단하지 않는다.
- 플러그인 쪽은 `pick` 을 받아도 쓰지 않는다. 선언만 해 모델이 넣을 수 있게 한다.

## 작업 항목

### 1. Control Plane 의 `pick`

- `ProductOfferIntakeService` 가 인자에서 `pick` 을 읽고(모양이 틀리면 버린다) 대시보드 인자에서 뺀다. 메시지 없는 준비 권한은 phase 3 의 규칙(같은 하위 작업, 아니면 같은 실행 트리)을 그대로 쓴다.
- 카드를 봉인한 같은 트랜잭션에서 최종 결제 승인을 쓸 수 있고 `seller_url` 이 원문 판매처 가운데 있고 `OfferSnapshot.price` 가 값을 내면 `ProductOffer.choose` 로 `by`, `chosen_at`, `final_purchase` 를 적는다. 승인 줄은 만들지 않는다.
- 결과 글: 고르면 "카드 <번호> 를 골랐다. approval_resume 의 offer 에 그 번호를 넣어 주문서 준비를 이어 간다", 꺼져 있으면 "최종 결제 승인이 꺼져 있어 사람이 고르게 카드를 열어 두었다", 계산할 수 없으면 "고른 값이 카드에 없어 사람이 고르게 카드를 열어 두었다". 뒤 둘은 지금 카드를 띄운 글에 붙인다.

### 2. 플러그인 입력 정의

`server.ts` 에 선택 칸 `pick` 을 더하고, `assistant.json` 의 `prepare_offer` 설명과 스킬에 언제 넣는지(맡김이면 `delegated`, 후보 하나면 `single`, 사용자가 직접 고르겠다고 했으면 넣지 않음) 한 단락을 더한다.

### 3. 테스트

- `SubtaskProductOffersTest`: 최종 결제 승인이 켜져 있으면 `pick` 이 맞을 때 `CHOSEN` 이고 `by` 가 맞으며 승인 줄과 사용자 메시지가 없다. 판매처가 없거나 옵션이 틀리면 `OPEN`. 꺼져 있으면 `OPEN` 이다. 대시보드 인자에 `pick` 이 없다.
- 담당이 고른 카드로 같은 하위 작업 실행이 `approval_resume` 을 카드 번호와 함께, 또 번호 없이 부르면 주문서 채우기 승인 줄(`connector_action`)이 생기지 않고 번호와 함께 부른 쪽은 준비가 시작된다. 다른 하위 작업 실행은 그 카드를 준비하지 못한다. 담당이 고른 카드는 기다림이 아니다.
- `connectors/naver-shopping/tests/naver-shopping.test.ts`: `pick` 을 넣은 호출이 입력 검사를 통과한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.connector.approval.application.SubtaskProductOffersTest' --tests 'com.bifos.assistant.connector.approval.application.ProductOffersTest'
cd connectors/naver-shopping && bun run typecheck && bun run test
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOfferIntakeService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/OfferPicks.java` | 신규 |
| `connectors/naver-shopping/src/server.ts` | 수정 |
| `connectors/naver-shopping/assistant.json` | 수정 |
| `connectors/naver-shopping/skills/naver-shopping/SKILL.md` | 수정 |
| `connectors/naver-shopping/tests/naver-shopping.test.ts` | 수정 |
| `connectors/naver-shopping/.claude-plugin/plugin.json` | 수정 (버전 0.9.0) |
| `connectors/naver-shopping/CHANGELOG.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 수정 |
