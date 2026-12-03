# Phase 02. 거래내역 조회 도구 list_transactions 를 연다

**Execution profile**: standard

## 목표

연결의 계좌 거래내역 한 쪽을 기간과 유형으로 읽는 READ 도구를 더한다. 합계나 정리는 하지 않는다(spec DECISION2).

**범위 외**: 스킬 지침(phase 03), 브리핑 배당 줄(PR2).

## 컨텍스트

**요구사항**: REQ1, REQ2

**근거 문서**: `docs/features/connectors/tossinvest-transactions/design.md` 의 "거래내역 도구(PR1)"

`get_order`(`connectors/tossinvest/src/order-read-tools.ts`)처럼 `officialFields` 로 공식 칸만 남긴다. 날짜 검사는 `account-tools.ts` 의 `orderQuery` 와 같은 규칙이다.

## 의도 메모

- 전체 건수는 주지 않는다. 공식 응답에 없고 미리 끝까지 읽으면 도구가 강해진다(설계 DECISION3).
- 기본 limit 은 50 이다(설계 DECISION2).

## 작업 항목

### 1. 계약과 한도

- `src/api-contract.ts` 의 `CURRENT_OPERATIONS` 에 `getTransactions` 를 더한다.
- `src/rate-limit.ts` 의 `GROUP_LIMITS` 에 `TRANSACTION: 5` 를 더한다.
- `src/official-response.ts`: `allOf` 가 `$ref` 하나뿐이고 그 schema 에 `properties` 가 없으면 값을 그 schema 로 투영하는 갈래를 더한다(`Transaction.marketCountry`, `currency`).

### 2. 도구

- `src/transaction-tools.ts` 의 `registerTransactionTools` 가 `list_transactions` 를 등록한다. 인자는 `transactionTypes`(공식 enum 배열, 겹치면 한 번), `from`, `to`(`YYYY-MM-DD`, 실제 날짜, from ≤ to), `cursor`, `limit`(1~100, 기본 50). 결과는 `{result: {transactions, nextCursor, hasNext}, count, metadata: {}}` 다.
- `src/server.ts` 에서 등록한다.
- `assistant.json` 에 `risk: READ`, `approval: none`, 제목 "거래내역 보기" 와 설명을 더하고 플러그인 설명에 거래내역을 넣는다. 설명에는 기간이 결제일 기준이고 미결제가 먼저 오며, 금액에 부호가 없고 취소 내역은 원래 유형을 유지하며, 전체 건수는 없고 `hasNext` 로 다음 쪽을 안다는 것과 쪽 넘기기 칸을 적는다.
- `.claude-plugin/plugin.json` 버전을 `0.3.0` 으로 올리고 `CHANGELOG.md` 에 항목을 쓴다.

### 3. 테스트

- `tests/transaction-tools.test.ts`: query 모양, 입력 거절, 계좌 헤더, 공식 예시 보존, 커서, 커서 400.
- `tests/official-response.test.ts`: `allOf` 단일 참조 갈래.
- `tests/read-union-cases.ts` 에 사례를 더하고, 도구와 operation 수를 적은 단언을 맞춘다. `rest-coverage.test.ts` 의 등록 operation(35 → 36), 미등록(8 → 7), 성공 예시 수(78 → 84), 조회 GET 수, 묶음 도구 수(37 → 38)와 `read-union-stdio.test.ts` 의 READ 도구와 GET 수다.
- `tests/rest-rate-limit.test.ts` 에 `GROUP_LIMITS.TRANSACTION` 이 5 라는 단언을 두고 테스트 제목의 그룹 수를 지운다.
- `hermes/tests/test_connector_manifest.py` 의 토스증권 READ 도구 이름 목록에 `list_transactions` 를 더한다.

### 4. 문서

- `connectors/tossinvest/README.md` 와 `docs/features/connectors/tossinvest-connector/README.md` 의 도구 표, 인자와 결과 표, 계좌 조회 호출 간격 표의 `TRANSACTION`, operation 표의 `getTransactions` 행, "서버와 검사" 와 "토스증권 REST 전체 지원" 의 개수와 공식 기준(1.2.32, SHA).
- PR 본문에 배포 뒤 토스증권 연결을 다시 동기화해야 새 도구가 보이고 기다리던 주문 승인 카드가 무효가 된다는 것을 적는다(설계 "실패와 일관성").

## 검증

```bash
cd connectors/tossinvest && bun test tests/transaction-tools.test.ts tests/official-response.test.ts tests/rest-rate-limit.test.ts && bun run build && bun test ./src ./tests ./scripts && bunx tsc --noEmit
python3 -m unittest discover -s hermes/tests -p 'test_connector_manifest.py'
python3 -m unittest discover -s hermes/tests -p 'test_plugin_versions.py'
node scripts/checks/check-plugin-versions.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/tossinvest/src/transaction-tools.ts` | 신규 |
| `connectors/tossinvest/tests/transaction-tools.test.ts` | 신규 |
| `connectors/tossinvest/src/api-contract.ts` | 수정 |
| `connectors/tossinvest/src/rate-limit.ts` | 수정 |
| `connectors/tossinvest/src/official-response.ts` | 수정 |
| `connectors/tossinvest/src/server.ts` | 수정 |
| `connectors/tossinvest/assistant.json` | 수정 |
| `connectors/tossinvest/.claude-plugin/plugin.json` | 수정 |
| `connectors/tossinvest/CHANGELOG.md` | 수정 |
| `connectors/tossinvest/README.md` | 수정 |
| `connectors/tossinvest/tests/*.ts` | 수정 |
| `hermes/tests/test_connector_manifest.py` | 수정 |
| `docs/features/connectors/tossinvest-connector/README.md` | 수정 |
