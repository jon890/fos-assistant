# 할 일 화면 PR1b 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 열린 할 일이 없는 격리 사용자 | `web/test/browser/todo-screen.spec.ts` 의 곳과 점 사례, `shell.spec.ts` 를 360px 과 1280px 로 실행 | 탭 바와 옆 막대가 대화, 할 일, 사용 사례, 연결, 설정 순서, 탭 높이 44px 이상, "할 일" 을 누르면 `/todo` 가 열리고 골라진 모양, 할 일을 더하면 점, 끝내면 점 없음 | 로컬 웹 빌드와 Control Plane(H2), 가짜 Hermes | worker | 없음 | PR 전 |
| REQ2 | 제안 하나, 기한 다른 열린 할 일 셋(하나는 기한 없음) | `todo-screen.spec.ts` 의 챙기는 할 일 사례 실행 | 열린 할 일만 기한 이른 순, 기한 없는 것은 뒤. 끝냄 뒤 그 줄이 챙기는 할 일에서 빠지고 완료한 일 오늘 묶음에 "끝남" 으로 보임. 할 일 더하기가 줄을 더함. 없으면 "챙기는 할 일이 없어요" | 로컬 웹 빌드와 Control Plane(H2) | worker | 없음 | PR 전 |
| REQ3 | 완료한 일 응답 대역(오늘, 어제, 사흘 전 묶음, 비서가 한 일 일곱 줄) | `todo-screen.spec.ts` 의 완료한 일 사례와 `web/test/node/finished-work.test.ts` 실행 | 날짜 머리 "오늘", "어제", "12월 2일(화)" 가 최근부터, 줄마다 제목, 종류, 상태 표시, 비서가 한 일은 다섯 줄과 "비서가 한 일 2건 더 보기", 누르면 펼침, 빈 응답이면 "최근 7일 동안 끝난 일이 없어요". 줄 분류는 backend `FinishedWorkServiceTest` 가 이미 본다 | 로컬 웹 빌드, 대역 응답 | worker | 없음 | PR 전 |
| REQ4 | 기본 대화에 가짜 Hermes 답 하나, 그 실행 번호를 가리키는 완료한 일 줄 대역, 안의 줄 일곱 개 맡긴 일, 대상 이름이 든 승인 묶음 | `todo-screen.spec.ts` 의 펼침과 "대화에서 보기" 사례, backend `ApprovalItemLabelTest`, `web/test/node/approval-item-label.test.ts` 실행 | 줄을 누르면 결과 한 줄과 "대화에서 보기", 다시 누르면 접힘. 안의 줄 다섯과 "2건 더 보기". 묶음은 대상 이름. "대화에서 보기" 가 대화 탭으로 가 그 답이 보이고 주소의 `at` 이 지워짐. `chat` 이 없는 줄은 단추가 없음 | 로컬 웹 빌드와 Control Plane(H2), 가짜 Hermes | worker | 없음 | PR 전 |
| REQ5 | 두 격리 사용자, 한 사람의 열린 할 일 | `todo-screen.spec.ts` 의 다른 사용자 사례(남의 할 일 공개 번호로 끝냄, 그만둠, 고치기 요청) | 세 요청 모두 404, 그 할 일은 열린 채. 완료한 일 응답의 요청자 범위는 backend `FinishedWorkControllerTest` 가 본다 | 로컬 웹 빌드와 Control Plane(H2) | worker | 없음 | PR 전 |
