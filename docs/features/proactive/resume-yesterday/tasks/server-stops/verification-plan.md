# 어제 멈춘 일 PR1 인수 검증 계획

브리핑은 사람이 묻지 않은 turn 이라 품질 묶음 문항으로 보지 않는다(스펙 "요구사항과 인수 조건" 머리). 아래는 backend 통합 테스트(가짜 Hermes, 고정 시계)와 단위 테스트로 본다.
배포 뒤 왕복 확인은 코디네이터가 맡는다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 연결된 전문 에이전트가 있고 어제 15시에 네이버 로그인 넘기기에서 멈춘 일이 있는 사용자 | `BriefingResumeRunTest` 의 입력 사례를 돌리고 가짜 Hermes 가 받은 입력과 저장된 답을 본다 | 입력에 "멈춘 일" 구역(번호, 이름 후보, 멈춘 자리, 멈춘 때)이 있고, 답의 첫 결과 블록 첫 항목이 그 일이다 | 격리된 backend 통합 테스트(H2, 가짜 Hermes) | worker | 없음 | PR 전 |
| REQ1 | 같은 사용자 | 가짜 Hermes 가 그 일을 뒤에 쓰거나 빠뜨리거나 빈 답이나 `[SILENT]` 로 답하는 사례를 `BriefingResumeRunTest` 와 `BriefingStopLinesTest` 로 돌린다 | 모든 사례에서 그 일의 줄이 맨 앞이고 빠진 일은 정해 둔 줄 "<멈춘 자리>에서 멈췄어요" 로 채워진다. 값이 든 블록만 있으면 새 블록이 생긴다 | 격리된 backend 통합 테스트와 단위 테스트 | worker | 없음 | PR 전 |
| REQ2 | 로그인, 연결, 승인, 만료 승인, 결과를 모르는 승인, 플러그인이나 내 브라우저를 쓴 답의 답하지 않은 선택 카드, 일 카드의 열린 질문, 다른 대화의 승인, 결과를 전한 답의 선택 카드와 들어가지 않을 사례들(웹 검색만 한 답, 그만둔 카드, 도는 일 포함) | `BriefingStopsTest` 를 돌린다 | 들어갈 것만 모은 결과에 있고, 한 일의 둘 이상 멈춤은 한 항목이며, 50건을 넘으면 이른 50건만 있다 | 격리된 backend 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ2 | 공용 예시 파일 `test/fixtures/ask-answered.json`, `test/fixtures/result-block.json` | `AnswerBlocksTest` 와 웹 `ask-answered-fixture.test.ts`, `result-block-fixture.test.ts` 를 돌린다 | 두 쪽이 사례마다 같은 답함 판정과 같은 결과 블록 해석을 낸다. 서버가 쓴 멈춘 일 줄도 웹이 같게 읽는다 | backend 단위 테스트와 웹 node 테스트 | worker | 없음 | PR 전 |
| REQ2 | 다시 만든 답, 고친 내 글, 나눈 말풍선이 있는 대화 | `OpenAsksTest` 를 돌린다 | 마지막 버전만 보고 답하지 않은 카드만 나온다 | 격리된 backend 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ1, REQ3 | 멈춘 일을 넘긴 브리핑 | `BriefingStopRecordTest` 를 돌린다 | 답을 남기면 `resume_items` 에 열쇠가 있고 Hermes 가 실패하면 비어 있다 | 격리된 backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ3 | 멈춘 일이 있는 사용자 | `BriefingResumeRunTest` 에서 7시 브리핑 뒤 다음 날 7시를 다시 돌리고, Hermes 실패 날과 8일 된 일 사례를 돌린다 | 짚은 일은 다음 날 입력에 없고, 실패한 날의 일은 다음 날 있고, 8일 된 일은 없다. 브리핑 줄의 `resume_items` 에 그 일의 열쇠가 있다 | 격리된 backend 통합 테스트(고정 시계) | worker | 없음 | PR 전 |
| REQ4 | 연결도 맡길 에이전트도 없고 선택 카드에서 멈춘 일 하나만 있는 사용자 | `BriefingResumeRunTest` 의 연결 없는 사례를 돌린다 | 기본 대화에 답 하나와 웹 푸시 한 건이 남는다. 멈춘 일이 없는 같은 사용자는 `NO_CONNECTIONS` 로 건너뛴다 | 격리된 backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ5 | 멈춘 일이 있는 사용자 | 브리핑 줄을 끈 사례와 `assistant.task.briefing-resume.enabled=false` 사례를 `BriefingResumeRunTest`, `BriefingResumeOffTest` 로 돌린다 | 브리핑을 끄면 7시에 아무것도 돌지 않고 다시 켠 다음 날 그사이 일이 들어간다. 설정을 끄면 입력에 멈춘 일이 없고 연결 없는 사람은 건너뛴다 | 격리된 backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ2 | 운영 배포된 서버와 사람 계정의 선택 카드에서 멈춘 일, 로그인 카드에서 멈춘 일 | 다음 날 아침 브리핑을 받아 본다 | 브리핑 맨 앞에 두 일이 단추 없이 글 줄로 보인다 | 운영 서버의 사람 계정 | 코디네이터 | 배포 | PR 뒤 |
