# Phase 01. 네이버 쇼핑 prepare_offer 와 사람 없는 실행의 거절

**Execution profile**: standard

## 목표

네이버 쇼핑 플러그인이 판매처마다 상품 화면을 다시 읽어 상품 고르기 카드 원문을 내고, 사람이 없는 실행은 그 도구를 부르지 못한다.

**범위 외**: 웹 카드(phase 02), 서버의 카드 줄과 API(PR3a 에서 머지).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md` 의 "PR3 상품 고르기 카드"

- 결과 모양은 `test/resources/offer-snapshot-v1.json` 과 Control Plane `OfferSnapshot` 이 검사한다. 플러그인 결과는 그 모양(`v, title, image_url, last_purchase, compare_url, sellers, others, defaults`)을 낸다.
- 선언 `execution_guard.offer_tool` 은 READ/none 이고 `attended_only` 인 도구다(`ConnectorExecutionGuard.offerTool`).
- 사람 없는 실행의 거절은 정책 판정 `ToolPolicyDecision` 의 `ATTENDED_ONLY` 이고, 카드 가로채기(`ProductOfferIntake`)보다 앞이어야 한다.
- 앞 worker 의 브랜치 `jon890/purchase-pr3b-wip` 의 플러그인 커밋 둘을 가져왔다.

## 작업 항목

### 1. `connectors/naver-shopping/src/offer.ts`, `server.ts`, `assistant.json`

`prepareOffer` 와 도구 등록, 선언의 `tools.prepare_offer` 와 `execution_guard.offer_tool`. 버전 0.4.0 과 CHANGELOG, 스킬 안내.

### 2. `connectors/naver-shopping/tests/offer.test.ts`

가짜 탭의 판매처 둘과 가격비교 화면으로 결과 모양, 14초 예산, 바로 살 수 없는 판매처가 `others` 에만 들어가는지 본다. 결과 하나를 `offer-snapshot-v1.json` 의 모양 규칙과 같은 칸으로 낸다.

### 3. `ProductOffersTest` 에 사람 없는 실행의 거절

실행을 `unattended` 로 바꾼 뒤 카드 도구를 부르면 `ATTENDED_ONLY` 로 거절되고 대시보드 카드 도구 호출과 카드 줄이 없다.

## 검증

```bash
cd connectors/naver-shopping && bun run test
cd backend && ./gradlew test --tests '*ProductOffersTest'
node scripts/checks/check-connectors.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/naver-shopping/src/offer.ts` | 신규 |
| `connectors/naver-shopping/src/server.ts` | 수정 |
| `connectors/naver-shopping/assistant.json` | 수정 |
| `connectors/naver-shopping/.claude-plugin/plugin.json` | 수정 |
| `connectors/naver-shopping/CHANGELOG.md` | 수정 |
| `connectors/naver-shopping/README.md` | 수정 |
| `connectors/naver-shopping/skills/naver-shopping/SKILL.md` | 수정 |
| `connectors/naver-shopping/tests/offer.test.ts` | 신규 |
| `connectors/naver-shopping/tests/naver-shopping.test.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/ProductOffersTest.java` | 수정 |
| `docs/features/connectors/naver-shopping/README.md` | 수정 |
