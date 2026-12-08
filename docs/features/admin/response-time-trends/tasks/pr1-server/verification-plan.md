# 응답 시간 PR1 서버 인수 검증 계획

설계의 검증 전략 표 가운데 PR1 세 줄(대화와 실행 저장, 위임과 묶음과 권한, 품질)을 인수 조건으로 쓴다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ3, REQ8 | 가짜 런타임이 도구 먼저, 안내 먼저, 글 먼저 스트림을 보낸다. 고정 시계 | `ChatResponseTimeTest` 를 돌린다 | 도구 먼저는 첫 표시가 첫 글자보다 짧다. 서버 시작 사건은 첫 표시가 아니다. 준비 칸 합이 제출까지 시간과 같다 | 로컬 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ3 | 답하는 중에 글 둘을 보낸다 | 같은 테스트의 대기 글 사례 | 다음 turn 의 시작이 먼저 보낸 글의 시각이고 앞 turn 대기 칸이 찬다 | 로컬 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ1 | 예약 turn, 결과 전달 turn, 다시 시도 | 같은 테스트의 측정 여부 사례 | 예약과 결과 전달은 측정하지 않고, 답을 받지 못한 질문의 다시 시도는 측정한다 | 로컬 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ2 | 도구 조합이 다른 실행들과 지운 대화 | `ResponseKindsTest` | 브라우저와 다른 도구는 브라우저, 웹 검색만은 도구, 맡기기와 브라우저는 맡긴 큰 작업, 대화를 지운 뒤에도 같다 | 로컬 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ4, REQ5 | 결과 둘을 따로 전하는 맡긴 큰 작업, 루트보다 먼저 전해진 결과, 루트 뒤에 생긴 하위 작업, 실패한 부모, 동시 종료 | `ResponseTimeLedgerTest` | 두 번째 결과 전달 때 순번이 붙고 끝난 시각이 그 시각이다. 먼저 전해진 결과도 시각이 맞다. 실패한 부모는 기다리지 않는다. 순번이 겹치지 않고 닫힌 묶음이 바뀌지 않는다 | 로컬 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ5, REQ7, REQ10 | 종류 하나에 45건, 단계 섞음, 왕복 기록 일부 | `ResponseTimeBundlesTest`, `RoundTripSummaryTest`, `ResponseTimeRoundTripJobTest` | 묶음 5, 20, 20건. 단계 필터는 그 단계로 다시 묶는다. 왕복 기록 없음과 캐시 값 없음이 수로 보인다. 마감 뒤 보고는 집계에 들지 않는다 | 로컬 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ6 | 종류 하나에 묶음 12개 | `ResponseTimeBundlesTest` 의 더 보기 사례 | 처음 10묶음과 다음 커서, 커서로 나머지 2묶음 | 로컬 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ13 | 관리자 둘, `MEMBER` 역할 하나 | `ResponseTimeAdminControllerTest`, `QualityAdminControllerTest` | 관리자마다 자기 실행만, `MEMBER` 는 거절 | 로컬 MockMvc 테스트 | worker | 없음 | PR 전 |
| REQ11 | 처음과 뒤 차례 응답이 다른 평가 문항, 통과해 지운 문항, 예약 문항, 판정 전 실패, 시간 초과 | `EvalResponseTimesTest` | 첫 차례 값만 남고, 실패와 시간 초과는 관측한 값만, 측정 전 평가는 비교에서 빠진다 | 로컬 H2 Spring 테스트 | worker | 없음 | PR 전 |
| REQ11 | 운영에 배포된 PR1 | 관리자 품질 화면에서 묶음 하나를 "지금 돌리기" 로 돌리고 비교 API 와 문항 결과를 읽는다 | 문항마다 세 지표가 남고 비교 API 에 그 평가가 한 줄로 나온다 | 운영 배포 뒤 관리자 화면 | 코디네이터 | 배포 | PR 뒤 |
