# 플러그인 정기 작업(F1a) 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 가짜 카탈로그에 `scheduled_tasks`(`0 20 L * *`, 스킬 하나)를 선언한 플러그인, 사용자의 READY 연결과 그 연결이 붙은 전문 에이전트 | `ConnectorScheduledTasksTest` 로 연결 준비 뒤 작업을 보고, `ConnectorTaskFiringTest` 로 말일 20:00 발화를 돌린다 | 작업 하나가 켜진 채 다음 시각이 말일 20:00(Asia/Seoul)이다. 발화하면 그 전문 에이전트 실행이 선언한 스킬 입력으로 돌고, 기본 대화에 질문 하나와 비서 답 하나가 남는다 | H2 와 가짜 Hermes 의 backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ1 | 같은 작업의 첫 발화가 성공했다 | 연결 값을 다시 등록한 뒤(A→B, A→B→A) 다시 발화한다 | 등록 전 두 번째 발화의 Hermes 입력은 첫 발화 시작 시각을, 등록 뒤 첫 발화는 「직전 실행 시각: 없음」 을 갖는다. 저장된 질문 글에는 두 줄이 없다 | H2 와 가짜 Hermes 의 backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ1 | `0 20 L * *` cron | `TaskScheduleTest` 의 말일 사례 | 말일이 아닌 날의 다음 시각이 그 달 말일 20:00 이다 | backend 단위 테스트 | worker | 없음 | PR 전 |
| REQ1 | 대시보드 plugin 의 테스트 플러그인 | `hermes/tests/test_connector_scheduled_tasks.py` | 맞는 선언만 카탈로그에 나오고 틀린 항목만 빠진다 | Python 단위 테스트 | worker | 없음 | PR 전 |
| REQ1 | 운영 배포와 정기 작업을 선언한 가계부 플러그인 연결 | 사람 계정으로 연결 화면과 작업 화면을 보고, 말일 발화나 작업 시각을 몇 분 뒤로 바꾼 발화를 한 번 왕복시킨다 | 작업 화면에 「말일 지출 리뷰」 가 「매달 말일 20:00」 으로 보이고, 발화 결과가 기본 대화에 비서 답 하나와 푸시로 남는다 | 운영 | 코디네이터 | 배포: 이 PR 과 fos-accountbook A2 의 운영 배포 | PR 뒤 |
| REQ6 | 연결이 만든 작업 | `ConnectorScheduledTasksTest` 로 해제, 다시 연결, 사람의 멈춤과 지움, 상한, 매일 돌기를 본다 | 해제하면 멈추고 다시 연결하면 지금 뒤 다음 시각으로 켜진다. 사람이 멈추거나 지운 작업은 그대로다. 상한이면 만들지 않고 응답이 `LIMIT_REACHED` 다. 매일 돌기가 해제된 연결의 켜진 작업을 멈춘다 | H2 backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 연결이 없는 사용자 | 같은 테스트에서 연결 없이 매일 돌기를 돌린다 | 작업이 생기지 않는다 | H2 backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 웹 | `web/test/unit/task-schedule.test.ts`, `web/test/unit/connection-scheduled-tasks.test.ts` | 말일 cron 이 「매달 말일」 로 읽히고 되돌아가며, `LIMIT_REACHED` 만 안내 줄이 된다 | Node 단위 테스트 | worker | 없음 | PR 전 |
| REQ6 | 사람이 멈춘 작업과 시각을 바꾼 작업 | 지금 테스트 `TaskServiceTest` 의 멈춤·시각 바꾸기 사례와 `TaskFiringTest` 의 멈춘 작업 발화 사례 | 멈춘 작업은 발화하지 않고, 시각을 바꾸면 다음 시각이 바뀐 시각이다 | H2 backend 테스트 | worker | 없음 | PR 전 |
| REQ1 | 묶음 형식 | `EvalBundlesTest`, `EvalRunnerTest` 의 `requires` 와 `{declaredTaskInstruction}` 사례 | 정기 작업을 선언한 연결이 없으면 그 문항은 건너뜀이고, 있으면 첫 선언의 지시로 채워진다 | backend 단위·통합 테스트 | worker | 없음 | PR 전 |
| REQ1 | 운영 배포와 평가 전용 사용자의 정기 작업 선언 연결 | 관리자 「품질」 화면이나 `scripts/dev/run-eval.ts --bundle spending-review` 로 묶음을 돌린다 | 연결이 있으면 문항이 통과하고, 없으면 「건너뜀」 이다 | 운영 | 코디네이터 | 배포: 이 PR 의 운영 배포 | PR 뒤 |
