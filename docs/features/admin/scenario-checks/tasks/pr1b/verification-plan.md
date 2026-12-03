# 시나리오 점검 PR1b 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 할 일 카드가 뜨고 받아들인 뒤 이어 묻는 시나리오 | `ScenarioRunnerTest` 의 정상 통과 사례 | 보내기, 카드 확인, 누르기, 이어 묻기가 순서대로 `PASSED` 이고 누르기는 `FollowUpService.accept` 를 부른다 | 대역 단위 테스트 | worker | 없음 | PR 전 |
| REQ1 | 누른 뒤 카드 상태가 기대와 다르고 마지막 답은 기대와 같음 | `ScenarioRunnerTest` 의 카드 오선택 사례 | 누르기 단계가 `FAILED`(`CARD_MISMATCH`)이고 뒤 단계는 `NOT_RUN`, 줄은 `FAILED` | 대역 단위 테스트 | worker | 없음 | PR 전 |
| REQ1 | 기대 의미와 다른 표현의 답 | `ScenarioRunnerTest` 의 같은 의미 사례와 `ScenarioMeaningJudgeTest` | 판정기가 일치라고 답하면 통과, 판정 실행이 실패하거나 형식이 틀리면 `ERROR` | 대역 단위 테스트, 가짜 런타임 | worker | 없음 | PR 전 |
| REQ1, REQ6 | 단계 마감 안에 답이 끝나지 않음 | `ScenarioRunnerTest` 의 시간 초과 사례 | 그 단계 `TIMED_OUT`, 뒤 단계 `NOT_RUN`, 줄은 `PASSED` 가 아님 | 대역 단위 테스트 | worker | 없음 | PR 전 |
| REQ6 | RUNNING 시나리오 줄과 RUNNING, NOT_RUN 단계 | `EvalCleanerTest` 의 재기동 복구 사례와 `ScenarioApiTest` 의 끊김 표시 사례 | 시도한 단계 `INTERRUPTED`, 안 한 단계 `NOT_RUN`, 줄 `FAILED`, 상세의 `interrupted` 참 | 실제 DB 통합 테스트 | worker | 없음 | PR 전 |
| REQ5, REQ8 | 마감으로 끝낸 줄에 실행기가 늦게 기록 | `EvalCleanerTest` 의 늦은 기록 사례 | `INTERRUPTED` 와 `FAILED` 가 유지되고 기록은 거절됨 | 실제 DB 통합 테스트 | worker | 없음 | PR 전 |
| REQ5 | 평가 사용자와 기본 에이전트 | `ScenarioApiTest` 의 시작과 진행 중 사례 | 시작 202, 같은 그룹 도는 시나리오 200 과 그 줄, 같은 그룹 도는 평가 409 `QUALITY_RUN_BUSY` 이고 그 줄은 응답에 없음. 반대로 도는 시나리오가 있을 때 평가 시작도 409 | 실제 DB 통합 테스트, 가짜 Hermes 대역 | worker | 없음 | PR 전 |
| REQ5, REQ8 | 마감이 지난 RUNNING 평가와 시나리오가 슬롯을 쥠 | `EvalApiTest`, `ScenarioApiTest` 의 마감 사례 | 새 시작이 202, 앞 줄은 `FAILED` 와 격리 시각, 슬롯은 새 줄이 쥠 | 실제 DB 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | `MEMBER` 와 다른 그룹 관리자 | `ScenarioApiTest` 의 권한 사례 | `MEMBER` 는 모든 경로 403, 다른 그룹 관리자는 상세 404, 응답에 대화 번호와 정리 상태 없음 | 실제 DB 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 비우기를 마치지 못한 끝난 시나리오 줄 | `EvalCleanerTest` 의 시나리오 다시 비우기 사례 | 줄의 대화를 대화 번호로 비우고 비우기 끝남과 슬롯 반납을 적음 | 대역 단위 테스트 | worker | 없음 | PR 전 |
| REQ5, REQ6 | 경로를 가로챈 관리자 화면 | `web/test/browser/admin-quality.spec.ts` 의 시나리오 사례 | 고른 id 만 보내고, 진행 중 안내, 실패 단계의 기대와 관측, 중단 표시가 보임 | 로컬 웹 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ1 | 웹의 할 일 카드 | `web/test/browser/room-follow-ups.spec.ts` 와 `ScenarioRunnerTest` | 웹 "받아들이기" 와 시나리오 `accept` 가 같은 서버 동작(`FollowUpService.accept`)을 부름 | 로컬 웹 브라우저 테스트, 대역 단위 테스트 | worker | 없음 | PR 전 |
| REQ5, REQ6 | 배포된 운영과 준비된 평가 사용자 | 관리자 품질 화면에서 `follow-up-card` 하나를 실행하고 결과를 펼친다 | 실행이 끝나고 단계마다 상태가 보이며, 실패하면 실패 단계의 기대와 관측이 보임 | 운영 품질 화면 | 코디네이터 | 배포 | PR 뒤 |
