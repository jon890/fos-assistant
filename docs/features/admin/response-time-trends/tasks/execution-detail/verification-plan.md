# 관리자 실행 상세의 응답 시간 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ12 | 측정을 연 실행에 준비 내역과 한 turn 의 왕복 네 건, 끝 보고(예상 4) | `ExecutionResponseTimesTest` 를 실행 | 준비 칸 일곱 개와 루트 session 의 왕복 네 줄, 완전함 | 격리된 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 측정 칸이 빈 옛 실행, 끝 보고 없는 실행, 캐시 미보고 왕복 | 같은 테스트와 `execution-response-time.spec.ts` 를 데스크톱과 모바일로 실행 | "기록 없음", 불완전 표시, 캐시 "미보고" 가 각각 다르게 보인다 | 격리된 통합 테스트와 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ13 | MEMBER 역할, 다른 관리자의 실행, 평가 사용자가 아닌 실행 | `ResponseTimeAdminControllerTest`, `QualityAdminControllerTest`, `ExecutionResponseTimesTest` 실행 | MEMBER 403, 남의 실행과 평가 밖 실행 404 | 격리된 MockMvc 와 통합 테스트 | worker | 없음 | PR 전 |
| REQ13 | 왕복과 준비 내역이 있는 실행 | `UsageControllerTest` 로 일반 실행 트리를 읽는다 | 응답에 `preparation`, `sessions`, `measured` 칸이 없다 | 격리된 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 배포 뒤 묶음 평가 한 번 | 품질 화면에서 문항 실행 상세를 연다 | 왕복 줄과 캐시 값이 차 있다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
