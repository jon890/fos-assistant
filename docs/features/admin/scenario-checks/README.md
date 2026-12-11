# 시나리오 검증

상태: 일부 구현

사용자가 거치는 대화와 카드, 외부 서비스, 브리핑, 휴대폰 화면을 평가 전용 환경에서 확인하는 기능이다. 검증 범위와 인수 조건은 [스펙](spec.md)이 갖는다.

covers: `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java`, `backend/core/src/main/java/com/bifos/assistant/quality/application/QualityRunSlot.java`, `backend/core/src/main/java/com/bifos/assistant/quality/application/ScenarioRunner.java`, `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalService.java`, `backend/core/src/main/java/com/bifos/assistant/quality/application/ScenarioMeaningJudge.java`, `backend/core/src/main/java/com/bifos/assistant/quality/infra/ScenarioBriefingNews.java`, `backend/core/src/main/java/com/bifos/assistant/quality/application/ScenarioUnattended.java`, `backend/core/src/main/java/com/bifos/assistant/quality/infra/ScenarioNoticeClock.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingSchedules.java`

관리자는 품질 화면의 시나리오 절이나 관리자 API로 대화와 할 일 카드 시나리오, 사용자 메시지 없이 아침 브리핑이 기본 대화에 소식을 남기는 시나리오, 사람 없는 예약 작업이 셸을 써도 셸 알림을 남기지 않는지, 아침 브리핑의 쓰기 0건 시나리오를 골라 돌리고 단계별 결과와 모델 호출 수를 읽을 수 있다. 외부 서비스, 휴대폰 화면, 하루 한 번 예약과 알림은 후속 범위다.
정의 파일, 실행 한 번의 흐름, 관리자 API, 품질 화면의 시나리오 절은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 정의 파일: `backend/core/src/main/resources/quality/scenarios/`
- 실행기: `backend/core/src/main/java/com/bifos/assistant/quality/application/ScenarioRunner.java`
- 실행 슬롯: `backend/core/src/main/java/com/bifos/assistant/quality/application/QualityRunSlot.java`
