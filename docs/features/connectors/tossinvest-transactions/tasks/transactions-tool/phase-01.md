# Phase 01. 공식 계약을 1.2.32 로 갱신한다

**Execution profile**: standard

## 목표

토스증권 공식 OpenAPI fixture 를 1.2.32 로 바꾸고 생성 계약을 다시 만든다. 동작은 바꾸지 않는다.

**범위 외**: `getTransactions` 등록과 도구(phase 02), `getInvestorTradingRankings` 등록(spec DECISION8 로 하지 않음).

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/connectors/tossinvest-transactions/design.md` 의 "공식 계약 갱신(PR1)"

1.2.32 는 1.2.24 에 operation 둘(`getTransactions`, `getInvestorTradingRankings`)과 호출 한도 그룹 `TRANSACTION` 을 더했다. 원문은 공식 주소에서 받은 그대로 둔다.
테스트 여러 개가 fixture 경로를 직접 적으므로 경로를 한 곳에 모은다.

## 작업 항목

### 1. fixture 와 생성 스크립트

- `connectors/tossinvest/tests/fixtures/openapi-1.2.32.json` 을 공식 원문 그대로 더하고 `openapi-1.2.24.json` 을 지운다.
- `connectors/tossinvest/scripts/official-openapi.ts` 에 fixture 파일 이름, 버전, URL 을 둔다. `scripts/generate-contract.ts` 가 이것을 읽고, 생성 구간 머리 주석의 버전도 이 값을 쓴다.
- `bun run scripts/generate-contract.ts` 로 `src/api-contract-generated.ts` 를 다시 만든다.

### 2. 테스트의 fixture 경로와 개수

- fixture 를 직접 읽던 테스트가 `scripts/official-openapi.ts` 의 값을 읽게 한다.
- `test/resources/conditional-snapshot-v1.json` 의 `officialFixture` 경로를 새 파일로 바꾼다. 조건주문 상세 예시는 두 버전이 같다.
- 공식 버전, operation 수(41 → 43), 그룹 수(19 → 20), 미등록 operation 수를 적은 단언을 새 fixture 에 맞춘다. 공식 랭킹 예시를 모두 투영하는 테스트는 등록한 operation 만 본다.

### 3. 문서의 fixture 링크

- `docs/features/connectors/tossinvest-connector/README.md` 와 `hermes/docs/hermes-contract.md` 의 fixture 링크를 새 파일로 바꾼다. `hermes-contract.md` 의 개수 문장은 원본(`CURRENT_OPERATIONS`)을 가리키게 고친다.

## 검증

```bash
cd connectors/tossinvest && bun run scripts/generate-contract.ts --check && bun run build && bun test ./src ./tests ./scripts && bunx tsc --noEmit
python3 -m unittest discover -s hermes/tests -p 'test_connector_conditional_validation.py'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/tossinvest/tests/fixtures/openapi-1.2.32.json` | 신규 |
| `connectors/tossinvest/tests/fixtures/openapi-1.2.24.json` | 삭제 |
| `connectors/tossinvest/scripts/official-openapi.ts` | 신규 |
| `connectors/tossinvest/tests/official-fixture.ts` | 신규 |
| `docs/features/connectors/tossinvest-connector/README.md` | 수정 |
| `hermes/docs/hermes-contract.md` | 수정 |
| `connectors/tossinvest/scripts/generate-contract.ts` | 수정 |
| `connectors/tossinvest/src/api-contract-generated.ts` | 수정 |
| `connectors/tossinvest/tests/*.ts` | 수정 |
| `test/resources/conditional-snapshot-v1.json` | 수정 |
