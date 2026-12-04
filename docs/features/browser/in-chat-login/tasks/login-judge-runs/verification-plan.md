# 로그인 판단 실행 기반 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ25 | 판단 표시를 적은 실행 줄과 그 session | 그 session 으로 tool-guard 를 묻고, 줄을 끝낸 뒤 다시 묻는다(`ToolGuardEndpointTest`) | 둘 다 block 이고 글에 "로그인 화면 판단" 이 있다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ25 | 판단 표시를 적은 실행 줄 | 루트 session 으로 MCP 호출의 origin 실행을 정한다(`SessionOwnerResolverTest`) | 도는 동안과 끝난 뒤 모두 거절된다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ25 | 끝난 판단 실행 | 판단 실행 하나를 돌린다(`HandoffLoginJudgeRunsTest`) | 실행 줄에 답을 적지 않고 session 과 기록 파일 지우기를 부른다. 20초를 넘기면 멈추고 실패로 남긴다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ25 | 판단 session 의 기록 파일과 요청 덤프, 이름이 비슷한 다른 session 의 파일 | plugin 의 지우기 입구를 부른다 | 그 session 의 파일만 지워진다 | Python 단위 테스트 | worker | 없음 | PR 전 |
| REQ22 | 합성 화면 요약 | 맞는 답, 없는 번호, 종류가 다른 요소, 모르는 단계, 등록 도메인이 아닌 제공자를 읽는다(`LoginJudgmentReaderTest`) | 맞는 답만 받고 나머지는 판단 실패이거나 그 단추만 빠진다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ25 | 배포한 Control Plane 과 plugin | 다음 PR 이 판단을 부른 뒤 Hermes 의 그 session 기록이 남지 않는지 운영 저장소 절차로 본다 | 판단 session 의 기록 파일이 없다 | 운영 | 코디네이터 | 배포 (다음 PR 이 판단을 부른 뒤) | PR 뒤 |
