# 타임트리와 구글 캘린더를 함께 읽고 쓰기

상태: 일부 구현

covers: `connectors/google-calendar/`, `backend/core/src/main/java/com/bifos/assistant/context/application/CalendarInstructions.java`

비서가 타임트리와 구글 캘린더의 일정을 함께 읽고, 부탁받은 일정을 등록하고 고치고 지우는 기능이다.
**지금은 구글 캘린더의 일정을 읽고 등록하고 고치고 옮기고 지우고 되살리는 것(PR1, PR2)과, 비서가 쓰는 캘린더를 함께 보고 넣을 곳을 고르는 지침(PR3)까지 있다.** 타임트리는 화면으로 읽고 쓰며, 일정을 넣고 고치는 순서를 적은 화면 요령(작업 지식)은 아직 없다. 고르는 지침은 대역 캘린더와 실제 모델로 확인했다.

처음 볼 곳은 이렇다.

- 코드: [`connectors/google-calendar/`](../../../../connectors/google-calendar). 선언은 `connectors/google-calendar/assistant.json`, 전용 테스트는 [`tests/`](../../../../connectors/google-calendar/tests)
- 고르는 지침: `CalendarInstructions`. 공통 지침의 "일정" 절이고 [관리자 화면](../../admin/shared-instructions/README.md)에서 그룹마다 고칠 수 있다
- 사용자 안내: [구글 캘린더 플러그인 README](../../../../connectors/google-calendar/README.md)
- 요구와 사용자 결정: [스펙](spec.md). 지금 흐름과 바꿀 흐름의 그림, 도구의 인자와 결과, 오류 코드, PR 나눔: [설계](design.md)
- 연결 단추와 토큰은 [연결 단추](../connector-oauth/README.md), 사이트 로그인은 [대화로 하는 서비스 연결](../chat-service-connection/README.md), 화면 조작 요령은 [작업 지식](../../memory/task-knowledge/README.md)이 갖는다

## 서버와 검사

TypeScript 서버를 의존성까지 `dist/google-calendar-mcp.js` 하나로 묶는다. 빌드와 묶음 검사는 다른 플러그인과 같이 공용 `connectors/plugin-build.ts` 와 `connectors/plugin-check-bundle.ts` 를 쓴다.
전용 테스트는 로컬 HTTP 대역으로만 돌고 실제 계정에 접속하지 않는다. 타입 검사와 테스트, 묶음 파일 비교는 `node scripts/checks/plugins/check-connectors.ts` 로 실행한다.

| 테스트 파일 | 보는 것 |
| --- | --- |
| `google-calendar.test.ts` | 연결과 토큰 통로, 여러 캘린더와 여러 쪽의 일정 합치기, 읽지 못한 캘린더, 종일 일정과 자정의 0분 일정, 바쁨 표시, 결과 길이 상한, 일정 하나의 상세 |
| `write-tools.test.ts` | 등록의 중복과 끊긴 답, 읽은 `etag` 와 제목, 시작의 대조, 412 뒤 달라진 점, 참석자와 반복 전체의 거절, 고치기, 옮기기, 지우기, 되살리기. 대역이 `If-Match` 를 판정한다 |
| `errors.test.ts` | 오류 코드와 진단 줄, 다시 읽기, 허용 목록 밖 읽기와 쓰기의 차단 |
| `contracts.test.ts` | 빌드한 entry 와 선언의 도구, 쓰기 도구의 선언, 오류 코드, 권한, 연결 화면의 안내 글, 스킬이 ID 와 `etag` 를 함께 넘기게 하는지 |

2026-12-24 부터 25일 사이에 실제 구글 계정으로 확인했다.

- 연결과 읽기: 연결, 권한 일부를 거절한 연결, 이번 주 일정, 낱말로 찾기, 자정의 0분 일정을 봤다
- 쓰기: 확인용 캘린더와 실제 모델로 등록, 고치기, 옮기기, 지우기, 되살리기를 봤다
- 목록과 일정 하나 읽기가 같은 `etag` 를 준다. 옛 `etag` 로 고치거나 옮기면 구글이 412 로 거절하고 일정은 그대로다
- 지운 한 번짜리 일정과 반복 일정의 하루가 모두 API 로 되살아난다. 제목과 시간이 돌아오고, 지운 동안 구글 화면의 휴지통에도 보인다

2026-12-25 에 운영 비서와 실제 타임트리 계정으로 한 번씩 확인했다. 확인하려고 만든 캘린더에서만 했고 끝난 뒤 지웠다.

- 읽기, 캘린더 만들기, 등록, 시간만 고치기, 캘린더째 지우기가 됐다. 등록과 고치기는 2~3분 걸렸다
- 같은 등록을 다시 부탁하면 이미 있다고 답하고 새로 넣지 않는다
- 반복 일정은 정한 대로 만들지 않고 앱에서 만드는 방법을 안내한다
- 지운 뒤 되살리기와 다른 참여자에게 알림이 가는지는 확인하지 않았다

시간만 공개된 캘린더, 비공개 일정, 공유받은 캘린더는 실제 계정으로 아직 확인하지 않았다. 확인한 계정에 공유받은 캘린더가 없었다. 항목별 결과는 [설계](design.md)의 "실제 계정으로 확인" 이 갖는다.
