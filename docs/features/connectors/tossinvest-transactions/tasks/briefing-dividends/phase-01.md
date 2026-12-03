# Phase 01. 브리핑 줄 도구에 배당 줄을 더한다

**Execution profile**: standard

## 목표

`get_briefing_lines` 가 직전 24시간에 처리된 배당을 종목별 실수령액(그 통화)으로 참고 줄이 아닌 한 줄에 낸다.

**범위 외**: 개발 문서와 기능 README 갱신(phase 02). Control Plane, 웹, Hermes 는 고치지 않는다.

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/connectors/tossinvest-transactions/spec.md` 의 REQ7, DECISION14, DECISION18, `docs/features/connectors/tossinvest-transactions/design.md` 의 "브리핑 배당 줄(PR2)" 와 결정 DECISION4

- 지금 줄 도구는 `connectors/tossinvest/src/briefing-tools.ts` 의 `registerBriefingTools` 다. 보유(`/api/v1/holdings`)와 주문(`recentOrders`)을 나란히 읽고, 자산 줄(`assetLine`)과 조건주문 줄(`conditionalLines`)을 만든 뒤 `fitLines` 로 2,000자 안에 맞춘다.
- 공용 값과 도우미는 `connectors/tossinvest/src/briefing-common.ts`(`BRIEFING_BUDGET`, `PAGE_LIMIT`, `DAY_MS`, `kstDate`, `label`, `optional`, `rows`)에 있다.
- 지금 종목 이름 조회는 `conditionalLines` 안에서 보유 종목 이름을 먼저 쓰고 모르는 기호만 `/api/v1/stocks` 로 한 번 읽는다(마감 `BRIEFING_BUDGET.names`).
- 거래내역 `GET /api/v1/transactions` 는 호출 한도 그룹 `TRANSACTION` 이라 보유, 주문 읽기와 나란히 돈다. 공식 칸: `transactionType`, `symbol`(null 가능), `assetClass`, `isinCode`, `currency`, `netAmount`(부호 없는 decimal 글, null 가능), `transactionTime`(KST date-time, 배당은 늘 있음), `isCancellation`. query 는 `transactionTypes`, `from`, `to`(결제일, KST), `limit`(1~100), `cursor`.
- 테스트 대역은 `connectors/tossinvest/tests/support.ts` 의 `FakeToss` 다. 등록하지 않은 경로는 404 를 준다.

## 의도 메모

- 사용자 원칙(spec DECISION2): 줄은 사실만 넘긴다. 세전과 세금, 원화 환산은 넣지 않는다.
- 금액은 부동소수로 바꾸지 않고 decimal 글을 정확히 더한다. `numberOf` 를 쓰지 않는다.
- 둘째 쪽부터 끊기면 읽은 건으로 줄을 만들고 일부만 읽었다는 표시는 붙이지 않는다(설계의 "실패").
- 배당 줄이 길면 이 줄을 먼저 줄이고, 조건주문 줄의 생략 줄이 들어갈 자리는 남긴다. 지금 `fitLines` 는 생략 줄이 늘 들어간다고 가정한다.

## 작업 항목

### 1. `connectors/tossinvest/src/briefing-dividends.ts` 신규

- `recentDividends(client, now, started): Promise<Row[] | null>`: `transactionTypes=DIVIDEND`, `from=kstDate(now - DAY_MS)`, `to=kstDate(now)`, `limit=PAGE_LIMIT` 로 `account: true` 요청을 쪽마다 `optional(..., started + BRIEFING_BUDGET.optional)` 로 감싼다. 첫 쪽이 null 이면 null(배당 줄 없음), 둘째 쪽부터 null 이거나 예산이 다하면 모은 것을 돌려준다. `transactionTime` 이 `(now - DAY_MS, now]` 인 건만 남긴다.
- `dividendEntries(transactions, names): DividendEntry[]`: 종목(기호, 없으면 `isinCode`)과 통화, 취소 여부로 묶어 `netAmount` 를 정확히 더한다. 이름은 `names` 에서, 없으면 기호, 기호가 없으면 `isinCode` 다. `netAmount` 가 decimal 글이 아니면 그 건을 뺀다. 입금 항목을 먼저, 취소 항목을 뒤에 두고 각각 처음 나온 순서를 지킨다.
- `dividendLine(entries, maxChars): string | null`: `배당 입금: 애플 10.49달러, 삼성전자 3,054원. 배당 취소: 삼성전자 3,054원` 꼴. `KRW` 는 `원`, `USD` 는 `달러`, 그 밖은 ` <통화>` 를 붙인다. 정수 부분에만 자릿점을 넣고 소수 부분은 받은 자릿수 그대로 둔다. 길이가 `maxChars` 를 넘으면 앞 항목부터 넣고 ` 외 N종목` 을 붙인다. 하나도 못 넣으면 null.
- 종목 조회에 넣을 기호를 모으는 `dividendSymbols(transactions)`. `assetClass` 가 `STOCK` 이고 기호가 공식 `symbols` 패턴(`^[A-Za-z0-9.,\-]+$` 의 한 항목)에 맞는 것만 넣는다. 어긋난 기호가 섞이면 조회 전체가 실패해 조건주문 줄의 이름까지 잃는다.
- decimal 글 판정은 `^\d+(\.\d+)?$` 이다(부호와 지수는 거절). 합의 소수 자릿수는 더한 값 가운데 가장 긴 것이고 받은 끝자리 0 은 그대로 둔다. 잘린 항목에 취소가 있으면 ` 외 N종목(배당 취소 포함)` 이다. N 은 입금과 취소 항목을 함께 센다.

### 2. `connectors/tossinvest/src/briefing-orders.ts` 수정

- `conditionalLines` 를 둘로 나눈다. `triggeredOrders(client, orders, started)` 는 조건주문을 맞춰 보일 주문과 `matched` 를 돌려주고, `orderLines(shown, matched, names)` 는 이름 지도를 받아 줄을 만든다. 이름 조회는 이 파일에서 뺀다.
- `fitLines(asset, dividends: DividendEntry[], orderLines)` 로 바꾸고 안에서 `dividendLine(dividends, 남은 글자 수)` 를 부른다. 자산 줄, 배당 줄, 확인한 발동 줄, 확인하지 못한 주문 줄 차례다. 배당 줄의 상한은 남은 글자 수에서, 주문 줄이 있으면 `omittedLine(orderLines.length)` 의 길이를 뺀 값이다.

### 3. `connectors/tossinvest/src/briefing-tools.ts` 수정

- `recentDividends` 는 도구 시작에 띄우고, 기다리는 곳은 이름 조회 바로 앞 하나다. 보유와 주문 읽기가 끝나면 `assetLine` 과 `triggeredOrders` 를 마치고 배당을 기다린 뒤 `stockNames(client, holdings, symbols, started)` 를 부르는 흐름을 나란히 돌린다(설계 DECISION4). 배당 읽기가 마감까지 걸려도 자산 줄과 조건주문 맞추기가 늦어지지 않게 하려는 것이다. 기호는 주문 기호 먼저, 배당 기호 다음이다. 보유 종목 이름을 먼저 쓰고 모르는 기호만 `/api/v1/stocks` 로 읽으며 마감은 `BRIEFING_BUDGET.names` 다.
- 도구 머리 주석에 배당 줄을 더한다.

### 4. 선언과 버전

- `connectors/tossinvest/assistant.json` 의 `get_briefing_lines` `summary` 와 `description` 에 직전 24시간 배당 입금(종목별 실수령액) 줄을 더한다. `briefing.instruction` 은 그대로 둔다.
- `connectors/tossinvest/.claude-plugin/plugin.json` 의 `version` 을 `0.4.0` 으로, `connectors/tossinvest/CHANGELOG.md` 맨 위에 `## 0.4.0 - 2026-12-03` 항목을 사용자가 읽는 말로 더한다.
- `connectors/tossinvest/README.md` 의 "할 수 있는 일" 과 도구 목록의 브리핑 소식 보기 줄을 새 `summary` 와 맞춘다.
- `description` 이 바뀌어 보호 선언 해시가 바뀐다. 배포 뒤 연결을 다시 동기화해야 하고 기다리던 주문 승인 카드가 무효가 된다는 것을 PR 본문에 적는다(설계의 "실패와 일관성").

### 5. 이 phase 를 검증하는 테스트

- `connectors/tossinvest/tests/briefing-dividends.test.ts` 신규. 가짜 시계와 `FakeToss` 로 본다.
  - 24시간 안의 AAPL(보유에 없음, 종목 조회로 이름)과 삼성전자(보유) 배당은 한 줄, 24시간 밖은 빠짐. query 가 `transactionTypes=DIVIDEND`, 어제와 오늘 날짜, `limit=100` 이고 계좌 헤더가 감.
  - 같은 종목 두 건은 실수령액을 더함, 이름이 없으면 기호, 기호가 없으면 `isinCode`, 취소는 `배당 취소` 로 뒤에 붙음. `addDecimals` 는 부동소수로는 틀리는 큰 값(`12345678901234567890.01` 과 `0.99`)도 정확히 더함.
  - 첫 쪽이 실패하거나 마감을 넘기면 배당 줄만 없고 다른 줄은 나옴. 둘째 쪽이 실패하면 첫 쪽 건으로 줄을 냄. 거래내역이 마감까지 걸려도 자산 줄의 기준 거래일과 조건주문 발동 줄이 그대로 나옴. 배당이 없으면 줄 없음. 배당 줄만 있는 날은 참고 줄이 아닌 줄 하나.
  - 조건주문 줄과 배당 줄의 모르는 기호를 모아 `/api/v1/stocks` 를 한 번만 부름.
  - `dividendLine` 이 상한을 넘으면 ` 외 N종목` 으로 줄고 잘린 취소가 있으면 그렇다고 밝힘. `fitLines` 가 자산 줄, 배당 줄, 확인한 발동 줄, 확인하지 못한 줄 차례이고, 긴 배당 줄과 많은 주문 줄이 함께여도 생략 줄이 들어가며 합이 2,000자를 넘지 않음.
- `connectors/tossinvest/tests/briefing-tools.test.ts` 수정: `fitLines` 의 새 인자 순서로 고치고, 선언 테스트에 요약이 배당을 말하는지 더한다.

## 검증

```bash
cd connectors/tossinvest && bun install --frozen-lockfile && bun run typecheck
cd connectors/tossinvest && bun test tests/briefing-dividends.test.ts tests/briefing-tools.test.ts
cd connectors/tossinvest && bun run test
node scripts/checks/check-plugin-versions.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/tossinvest/src/briefing-dividends.ts` | 신규 |
| `connectors/tossinvest/src/briefing-orders.ts` | 수정 |
| `connectors/tossinvest/src/briefing-tools.ts` | 수정 |
| `connectors/tossinvest/assistant.json` | 수정 |
| `connectors/tossinvest/.claude-plugin/plugin.json` | 수정 |
| `connectors/tossinvest/CHANGELOG.md` | 수정 |
| `connectors/tossinvest/README.md` | 수정 |
| `connectors/tossinvest/tests/briefing-dividends.test.ts` | 신규 |
| `connectors/tossinvest/tests/briefing-tools.test.ts` | 수정 |
