# 어제 멈춘 일 PR2 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ6 | 만료 전 승인에서 멈춘 일을 짚은 브리핑 답 | `backend/src/test/java/com/bifos/assistant/task/BriefingResumeJudgeTest.java` 의 살아 있는 승인 사례와 `web/test/browser/briefing-resume.spec.ts` 의 승인 사례를 돌린다 | API 가 `LIVE` 와 그 승인을 대상으로 돌려주고 승인 상태는 그대로다. 화면이 그 승인 카드로 스크롤되고 승인 결정 요청이 나가지 않는다 | backend 통합 테스트(H2, 가짜 Hermes), 브라우저 테스트 두 폭 | worker | 없음 | PR 전 |
| REQ6 | 기본 대화 밖 대화의 승인에서 멈춘 일 | 같은 두 테스트의 다른 대화 사례 | `defaultChat` 거짓과 그 대화 번호, 화면은 "다른 대화에서 기다리는 것" 의 그 대화 줄로 간다 | backend 통합 테스트, 브라우저 테스트 두 폭 | worker | 없음 | PR 전 |
| REQ7 | 탭이 사라진 로그인, 만료 승인, 하루가 지난 선택 카드에서 멈춘 일 | `backend/src/test/java/com/bifos/assistant/task/BriefingResumeTest.java` 의 다시 시키기 사례와 `briefing-resume.spec.ts` 의 `RESUMED` 사례 | 기본 대화에 정해 둔 글이 내 메시지로 저장되고 turn 입력에 그 일의 이름, 멈춘 자리, 질문 전문이 든 기록 구역이 있다. 화면에 내 말풍선과 비서의 답이 보인다 | backend 통합 테스트, 브라우저 테스트 두 폭 | worker | 없음 | PR 전 |
| REQ7 | 기본 대화에서 답이 도는 중 | `BriefingResumeTest` 의 답이 도는 중 사례 | 글이 대기 줄에 남았다가 그 답이 끝난 뒤 보낸 turn 입력에 기록 구역이 있다 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ7, REQ8 | 선택 카드 이름표와 일 이름이 모델이 쓴 값인 일 | `BriefingResumeTest` 의 이름표 사례 | 다시 시키는 글에 모델이 쓴 값이 없고 기록 구역에만 있다 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 같은 항목, 동시 두 요청 | `BriefingResumeTest` 의 동시 사례와 `briefing-resume.spec.ts` 의 빠른 두 번 누름 | 사용자 메시지는 하나, 다른 요청은 `ALREADY_RUNNING`. 화면은 요청 한 번, 말풍선 하나 | backend 통합 테스트, 브라우저 테스트 두 폭 | worker | 없음 | PR 전 |
| REQ8 | 로그인을 마친 일, 그만둔 일 | `BriefingResumeJudgeTest` 의 닫힌 넘기기 사례와 `briefing-resume.spec.ts` 의 문구 사례 | `ALREADY_RUNNING` 은 "이미 이어 가고 있어요", `STOPPED` 는 "그만둔 일이에요" 가 보이고 메시지가 가지 않는다 | backend 통합 테스트, 브라우저 테스트 두 폭 | worker | 없음 | PR 전 |
| REQ8 | 메시지 저장 전 실패, 대기 글 취소, 대기 줄 가득 참 | `BriefingResumeTest` 의 실패와 취소 사례 | 표시가 비워져 다시 누를 수 있고, 이 기능이 닫은 넘기기와 그만둔 하위 작업은 다시 시킬 멈춤으로 센다 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 일 카드의 하위 작업 넘기기에서 멈춘 일 | `BriefingResumeTest` 의 하위 작업 사례 | 그 하위 작업은 그만둠이 되고 깨어나지 않는다 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ3 | 다시 시킨 turn 이 다시 로그인에서 멈춘 일, 살아 있는 승인으로만 간 일 | `BriefingResumeTest` 의 다음 날 사례 | 다음 날 모으기에 새 일로 들어가고, 살아 있는 승인으로만 간 일은 들어가지 않는다 | backend 통합 테스트(고정 시계) | worker | 없음 | PR 전 |
| REQ6, REQ7 | 운영의 사람 계정에 선택 카드와 로그인 카드에서 멈춘 일 | 배포 뒤 다음 날 아침 브리핑의 [이어 하기] 를 한 번씩 누른다 | 선택 카드는 그 카드로 가거나 다시 시키고, 로그인 카드는 다시 시킨 turn 이 새 로그인 카드를 띄운다 | 운영 기본 대화 | 코디네이터 | 배포 | PR 뒤 |
