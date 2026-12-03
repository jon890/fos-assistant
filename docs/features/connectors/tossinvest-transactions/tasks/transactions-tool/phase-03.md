# Phase 03. 거래내역과 배당 스킬 지침을 쓴다

**Execution profile**: standard

## 목표

에이전트가 거래내역을 끝까지 읽고, 세 금액과 환율을 해석하고, 기간을 문맥으로 고르게 하는 지침을 토스증권 스킬에 더한다. 비서에게 할 일을 시키지 않고 사실만 남긴다(spec DECISION21).

**범위 외**: 가계부 등록 제안(spec DECISION21), 브리핑 배당 줄(PR2).

## 컨텍스트

**요구사항**: REQ2, REQ3, REQ4, REQ5, REQ6

**근거 문서**: `docs/features/connectors/tossinvest-transactions/design.md` 의 "스킬 지침(PR1)" 과 "기간을 묻는 자리"

조회 조건을 바꾸면 커서를 빼고 첫 쪽부터 읽는다는 공식 설명도 쪽 넘기기에 넣는다.

## 작업 항목

### 1. `connectors/tossinvest/skills/tossinvest/SKILL.md`

- "거래내역과 배당" 절: 원칙, 기간, 쪽 넘기기, 금액, 환율, 해석, 이름, 답의 모양.
- 기간: 정해 둔 기본 기간은 없다(spec DECISION10). 근거가 없으면 무난한 기간을 골라 읽고 그렇게 골랐다고 밝히며 다른 후보를 적는다. "이번 달" 은 예시로만 쓴다.
- 금액: `netAmount` 가 null 이면 실수령액을 추측해 채우지 않고 비었다고 말한다(spec DECISION16).
- "읽기" 절에 `list_transactions` 한 줄, "합계와 비중" 절이 거래내역에도 적용된다는 문장, description 에 거래내역.

### 2. `connectors/tossinvest/tests/skill-guide.test.ts`

- 스킬 지침이 `list_transactions` 와 지침이 기대는 공식 거래 칸(`netAmount`, `tax`, `amount`, `exchangeRate`, `isCancellation`, `settled`, `nextCursor`, `hasNext`)을 이름으로 가리키고, 그 칸이 공식 `Transaction`, `PaginatedTransactionResponse` schema 에 있는지 본다. 칸 이름이 바뀌면 지침이 낡았다는 것을 잡는다.

### 3. 기능 README

- `docs/features/connectors/tossinvest-transactions/README.md` 의 상태 줄과 지금 동작. `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

## 검증

```bash
cd connectors/tossinvest && bun test tests/skill-guide.test.ts
python3 -m unittest discover -s hermes/tests -p 'test_connectors_contract.py'
node scripts/docs/move-features.ts --check
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/tossinvest/skills/tossinvest/SKILL.md` | 수정 |
| `connectors/tossinvest/tests/skill-guide.test.ts` | 신규 |
| `docs/features/connectors/tossinvest-transactions/README.md` | 수정 |
| `docs/features/connectors/README.md` | 수정 |
