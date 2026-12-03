# 토스증권 거래내역 PR1 인수 검증 계획

평가 전용 사용자에게 토스증권 연결이 없어 기능 묶음 문항은 이 길을 타지 못한다(설계 DECISION5). 모델 동작(쪽을 끝까지 읽는지, 실수령액을 먼저 말하는지, 기간을 밝히거나 선택 카드로 묻는지)은 배포 뒤 사람이 실제 계정으로 한 번 확인하는 것이 유일한 확인이다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 로컬 HTTP 대역(FakeToss)에 공식 1.2.32 거래내역 예시 | `cd connectors/tossinvest && bun test tests/transaction-tools.test.ts` | 유형 배열이 쉼표 하나의 query 로 가고 빈 배열이면 빠진다. 틀린 유형, 없는 날짜, from 이 to 보다 늦은 인자는 HTTP 전에 `TOSSINVEST_INVALID_INPUT`. 계좌 헤더가 간다. 공식 예시 6개의 칸이 그대로 남는다 | 로컬 Bun 테스트 | worker | 없음 | PR 전 |
| REQ1 | manifest 와 stdio 묶음 | `cd connectors/tossinvest && bun test tests/rest-coverage.test.ts tests/tossinvest.test.ts` | `list_transactions` 가 READ, 승인 none, readOnlyHint 이고 빌드한 묶음에서 getTransactions 에 닿는다 | 로컬 Bun 테스트 | worker | 없음 | PR 전 |
| REQ1 | 호출 한도 | `cd connectors/tossinvest && bun test tests/rest-rate-limit.test.ts` | TRANSACTION 그룹이 초당 5회 간격을 지킨다 | 로컬 Bun 테스트 | worker | 없음 | PR 전 |
| REQ2 | 대역의 커서 응답과 커서 400 | `cd connectors/tossinvest && bun test tests/transaction-tools.test.ts` | cursor 가 그대로 가고 nextCursor, hasNext 가 그대로 오며 count 가 이 쪽 건수와 같다. 커서 400 은 `TOSSINVEST_INVALID_INPUT` | 로컬 Bun 테스트 | worker | 없음 | PR 전 |
| REQ2, REQ3, REQ4, REQ5, REQ6 | 스킬 지침 | `cd connectors/tossinvest && bun test tests/skill-guide.test.ts` 와 `skills/tossinvest/SKILL.md` 의 "거래내역과 배당" 절을 설계의 "스킬 지침" 표와 대조 | 쪽 넘기기, 세 금액, 환율, 계산 도구, 기간 고르기 지침이 모두 있고 비서에게 할 일을 시키지 않는다 | 문서 대조 | worker | 없음 | PR 전 |
| REQ1, REQ2, REQ3, REQ4, REQ5, REQ6 | 실제 토스증권 연결이 붙은 사용자 | 배포 뒤 연결을 다시 동기화하고 "9월 거래내역 보여줘", "배당만", "이번 달 배당 얼마야?", "배당금 얼마 받았어?" 를 묻는다 | 승인 카드 없이 답한다. 배당은 실수령액이 먼저이고 세 값이 있다. 달러 배당에 원화 환산이 있다. 기간 없는 질문에 기간을 밝히거나 후보를 보인다 | 운영 저장소의 실제 계정 확인 절차 | 코디네이터 | 배포 | PR 뒤 |
