# 완료한 일 API 인수 검증 계획

이 PR 은 스펙의 REQ3, REQ4, REQ5 가운데 서버가 지는 부분만 담는다. 화면에서 관측하는 인수 조건(날짜 머리 글, "비서가 한 일 N건 더 보기" 접기, 펼치고 접기, "대화에서 보기" 이동, 360px 과 1280px 브라우저 테스트)은 뒤 PR 의 인수 검증 계획이 갖는다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ3 | 시계를 한국 시각 12월 4일 정오로 두고, 11월 27일 23:59 와 11월 28일 00:00 에 닫은 할 일 | `FinishedWorkServiceTest` 의 범위 사례 | 11월 28일 것만 있다. `today` 는 12월 4일, `from` 은 11월 28일 | H2 통합 테스트(`./gradlew test --tests '*FinishedWorkServiceTest'`) | worker | 없음 | PR 전 |
| REQ3 | 끝난 맡긴 일, 닫은 할 일, 승인해 실행한 줄, 결과가 찬 쓰기를 상태별로 | `FinishedWorkServiceTest` 의 네 종류 사례 | 종류(`TASK`, `FOLLOW_UP`, `APPROVAL`, `AGENT`)와 상태(`DONE`, `FAILED`, `DROPPED`, `UNKNOWN`)가 설계 "상태 대응" 표와 같고 끝난 시각 내림차순이다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ3 | 예약 작업 루트 아래 쓰기와 위임 자식의 카드, 점검 대화의 쓰기, 셸과 비밀값 줄, 결과 빈 줄, 거절과 만료 승인, 받아들이기 전 제안 | `FinishedWorkServiceTest` 의 빠지는 것 사례 | 어느 것도 줄이 아니다. 예약 작업이 띄운 승인을 사람이 승인한 줄은 승인한 일 줄이다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ3 | 승인 카드를 거친 쓰기, 같은 답의 같은 도구 승인 둘 | `FinishedWorkServiceTest` 의 한 번만 사례와 묶음 사례 | 작업 기록 쪽 줄이 없고 승인한 일 줄 하나다. 묶음은 `approvals:` 한 줄과 `members` 둘이다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ3, REQ4 | 끝난 맡긴 일 카드 안의 쓰기와 승인, 실행 중인 카드 안의 쓰기 | `FinishedWorkServiceTest` 의 맡긴 일 안 사례, `FinishedTaskCardsTest` | 끝난 카드 안의 것은 그 줄의 `detail.lines` 에만 있다. 실행 중인 카드 안 쓰기는 어디에도 없다. 카드 상태가 대화의 카드 응답과 같다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 끝남과 실패 맡긴 일, 기본 대화와 지운 대화의 줄, 대화 없이 더한 할 일 | `FinishedWorkServiceTest` 의 결과 한 줄 사례와 갈 곳 사례 | 끝남은 `detail.result` 가 결과 답 첫 문장, 실패는 `detail.errorCode`. 기본 대화 줄은 `chat` 이 기본 대화 공개 번호와 루트 실행 번호, 맡긴 일은 `card` 까지 찬다. 지운 대화와 대화 없는 할 일은 `chat` 이 null 이다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 같은 답의 같은 도구 승인 둘 | `FinishedWorkServiceTest` 의 묶음 사례, `ApprovalItemLabelTest`(phase 05 를 이 PR 에서 했을 때만) | `members[].label` 이 대화의 묶음 카드와 같은 첫 짧은 인자 값이다. phase 05 를 미뤘으면 null 이다 | H2 통합 테스트와 단위 테스트 | worker | 없음 | PR 전 |
| REQ4 | 마크다운 결과 답 | `FirstSentenceTest` | 기호를 지운 첫 문장, 120자 상한 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ5 | 두 사용자의 할 일, 맡긴 일, 승인, 작업 기록 | `FinishedWorkServiceTest` 의 다른 사용자 사례, `FinishedWorkControllerTest` | 요청자 것만 나온다. 컨트롤러는 웹 토큰의 사용자로만 부른다 | H2 통합 테스트와 standalone MockMvc | worker | 없음 | PR 전 |
| REQ5 | 다른 사용자의 열린 할 일 | `FollowUpServiceTest` 의 남의 할 일 사례(끝냄은 기존, 그만둠과 고치기는 이 PR) | 셋 모두 `FOLLOW_UP_NOT_FOUND` 이고 그 할 일의 상태와 제목이 그대로다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ3 | 운영 데이터 | `remote-verification.md` 의 줄 수 실측 행 | 사용자별 7일 줄 수와, 질의 하한(만든 시각 14일 전)에 걸려 빠지는 끝난 줄 수가 결과 수치로 나온다. 빠지는 줄이 있으면 하한을 다시 정한다 | 운영 DB 읽기 전용 | 코디네이터 | 없음 | PR 전 |
| REQ3 | 배포한 서버 | `remote-verification.md` 의 응답 실측 행 | 응답 크기와 읽는 시간이 결과 수치로 나온다. 감당하지 못하면 잘라 보이는 동작을 spec 으로 돌려보낸다(설계 "완료한 일 응답(PR1)" 의 응답 크기) | 운영 서버 | 코디네이터 | 배포 | PR 뒤 |
| REQ3 | 운영 MySQL 방언 | PR CI 의 `backend-mysql` job | 새 질의가 MySQL 에서도 통과한다 | PR CI | 코디네이터 | push | PR 뒤 |
