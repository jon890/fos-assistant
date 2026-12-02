# purchase-flow PR2 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ2 | 가짜 가격비교 판매처 응답(스마트스토어 둘, 다른 쇼핑몰 하나, 칸 빠진 항목) | `cd connectors/naver-shopping && bun test tests/parse.test.ts tests/tools.test.ts` | 판매처마다 이름, 가격, 배송비, 바로 사는지, 배송 표시, 주소가 나오고 스마트스토어만 바로 산다. 읽지 못한 칸은 `null`, 응답이 없으면 `offers_unknown` | 로컬 bun 테스트 | worker | 없음 | PR 전 |
| REQ2 | 다른 묶음 번호(2000)의 판매처 응답 주소와 가격비교 호스트가 아닌 주소 | `cd connectors/naver-shopping && bun test tests/parse.test.ts` | 연 묶음(1000)의 응답만 고른다 | 로컬 bun 테스트 | worker | 없음 | PR 전 |
| REQ2 | 사진 칸이 `https`, `http`, 없음인 상태 | 같은 테스트 | `https` 일 때만 `image_url` 이 있다 | 로컬 bun 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ10 | 스킬과 선언 | `cd connectors/naver-shopping && bun test tests/skill.test.ts` | 숫자 한도가 없고 "자주 산" 이 지난 구매 내역 찾기를 먼저 부르게 한다 | 로컬 bun 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ2, REQ10 | 실제 네이버 계정이 연결된 사용자 | 네이버 쇼핑 기능 파일의 "실제 계정으로 확인하기" 에 더한 절차 | 자주 산 상품의 이름, 최근 구매가, 날짜와 기준별 최저가가 답에 보인다. 읽지 못한 칸은 읽지 못했다고 말한다. 어디까지 찾았고 왜 멈췄는지 쓴다. 지난 구매에 없으면 알리고 상품 찾기로 이어 간다. 판매처를 플러그인에서 읽었는지 화면 읽기로 대신 읽었는지 기록한다 | 배포 뒤 운영 대화 | 코디네이터 | 배포 | PR 뒤 |
