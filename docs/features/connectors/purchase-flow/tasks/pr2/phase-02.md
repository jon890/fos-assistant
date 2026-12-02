# Phase 02. 자주 산 상품 찾기와 탐색 한도 걷기, 문서

**Execution profile**: standard

## 목표

스킬이 "자주 산 ○○" 에서 지난 구매 내역 찾기를 먼저 부르고, 판매처 목록으로 기준별 최저가를 글로 말하며, 검색과 상세 읽기의 숫자 한도를 없앤다.

**범위 외**: 상품 고르기 카드(PR3), 판매처 단추 승인(PR4).

## 컨텍스트

**요구사항**: REQ1, REQ10

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md` 의 "요구사항 연결" 과 "다른 기능의 규칙 변경"

## 의도 메모

- 스킬 검사는 설계가 적은 `hermes/tests/test_connectors_contract.py` 대신 플러그인 안 `tests/skill.test.ts` 에 둔다. 스킬과 도구 설명이 같은 폴더에 있고 플러그인 테스트와 함께 돈다. 도구가 한 번에 읽는 양(결제 15건, 검색어 100자)은 걸지 않는다.
- 코드는 바꾸지 않는다. 고르는 기준은 모델이 정한다(스펙 DECISION6).
- 품질 묶음 문항은 평가 사용자에게 네이버 계정 연결이 없어 늘 실패하므로 더하지 않고, PR 본문에 사람 확인 까닭을 적는다.

## 작업 항목

### 1. `connectors/naver-shopping/skills/naver-shopping/SKILL.md`

- "자주 산 ○○" 은 맞는 주문이 여럿이어도 묻지 않고 담당이 골라 이름, 최근 구매가, 구매 날짜를 쓴다. 0건이면 알리고 묻지 않고 상품 찾기로 이어 간다
- "판매처 비교" 절: 기준별 최저가(전체, 바로 결제, 배송 표시), 읽지 못한 칸, `offers_unknown` 이면 화면 읽기
- "5번까지", "최대 5개", "호출 한도", "한 번 더 부를 수 있다" 를 지우고 그만 찾은 때와 까닭을 답에 쓰게 한다

### 2. `connectors/naver-shopping/tests/skill.test.ts`(새 파일)

스킬과 도구 설명에 "N번까지", "최대 N개" 같은 탐색 한도가 없고, "자주 산" 이 지난 구매 내역 찾기를 가리키는지 본다.

### 3. 문서

`docs/features/connectors/naver-shopping/README.md` 의 "쇼핑 담당의 탐색", "상품 정보", "화면 읽기", "실제 계정으로 확인하기", `docs/features/connectors/naver-shopping/spec.md` DECISION34 개정 줄, `docs/features/connectors/purchase-flow/README.md` 의 지금 동작.

## 검증

```bash
cd connectors/naver-shopping && bun test tests/skill.test.ts
cd connectors/naver-shopping && bun test
node scripts/checks/check-connectors.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `connectors/naver-shopping/skills/naver-shopping/SKILL.md` | 수정 |
| `connectors/naver-shopping/tests/skill.test.ts` | 신규 |
| `docs/features/connectors/naver-shopping/README.md` | 수정 |
| `docs/features/connectors/naver-shopping/spec.md` | 수정 |
| `docs/features/connectors/purchase-flow/README.md` | 수정 |
