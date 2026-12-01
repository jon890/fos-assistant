# 저장한 로그인 보관 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ3 | 합성 사용자와 막지 않는 사이트 | `SavedLoginsTest` 로 save 를 두 번 부르고 줄을 읽는다 | 처음은 `SAVED`, 두 번째는 `REPLACED` 와 `READY`, 사이트마다 한 줄 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ3, REQ9 | 스위치를 끈 줄 | save 를 부르고 줄을 읽는다 | 값이 바뀌지 않고 `DISABLED` | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 합성 비밀번호와 아이디 | save 뒤 모든 테이블의 문자열 칸을 훑는다 | 어느 칸에도 원문이 없고 다른 줄의 AAD 로는 풀리지 않는다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ6, REQ14 | KEK 가 없거나 설정 값이 꺼짐 | save 를 부른다 | 줄이 생기지 않고 `UNAVAILABLE` | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ9 | 저장한 줄 둘, 하나는 스위치 꺼짐 | 목록 API, PATCH, DELETE 를 부른다 | 지운 줄은 `items` 에서 빠지고 `deleted` 에 스위치 상태 그대로 보인다. 응답에 비밀번호가 없다 | MockMvc 와 H2 | worker | 없음 | PR 전 |
| REQ9 | 가짜 서버 라우트 응답 | `web/test/browser/saved-logins.spec.ts` | 목록, 스위치, 지우기, 「지운 로그인의 기록」, 꺼진 기능 안내가 보인다 | Playwright 브라우저 테스트(CI) | worker | 없음 | PR 뒤 |
| REQ10 | 막는 사이트, 관리자가 더한 사이트, 계정 로그인 화면 호스트 | save 를 부른다 | 앞 둘은 `BLOCKED`, `nid.naver.com` 은 저장 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ11 | 합성 사용자 둘 | B 로 A 의 사이트를 PATCH, DELETE 하고 목록을 읽는다 | 404 이고 A 의 줄이 보이지 않는다. 브라우저 줄을 지워도 저장 줄은 남는다 | MockMvc 와 H2 | worker | 없음 | PR 전 |
| REQ11 | 분류 표 | `PurgeClassificationTest` 와 CI 의 `PurgeCoverageMysqlTest` | 사용자 정리 뒤 줄이 없다 | H2 와 CI MySQL | worker | 없음 | PR 뒤 |
| REQ13 | 프로필에 저장 비밀번호 파일 | `FileBrowserProfileStoreTest` 에서 ensure | 파일이 지워지고 링크가 가리키는 곳은 그대로 | 로컬 파일 시스템 | worker | 없음 | PR 전 |
| REQ13 | 운영 이미지 | Chrome 정책으로 비밀번호 관리자가 꺼졌는지 운영 저장소 절차로 확인 | 정책이 켜져 있다 | 운영 홈서버 | 코디네이터 | 배포 | PR 뒤 |
| REQ15 | 기록이 있는 줄 | `SavedLoginHistoryTest` 와 지우기 뒤 목록 | 날마다 묶이고 90일이 지난 항목이 빠지며, 지워도 기록이 남고 값과 아이디가 없다 | 단위와 H2 | worker | 없음 | PR 전 |
| REQ6 | KEK 는 있지만 데이터 key 를 풀지 못하는 암호화 | `SavedLoginsTest` 의 `keyFailureLeavesNoRowAndListStillWorks` | 빈 줄도 남지 않고 `UNAVAILABLE`. KEK 가 없어도 목록, 스위치, 지우기가 되고 아이디는 빈 값 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ10 | 저장한 줄, 뒤에 관리자가 그 사이트를 막음 | `SavedLoginsTest` 의 `listsBlockedAfterAdminBlocks`, `saved-logins.spec.ts` 의 상태 표시 | 값은 남고 목록에 `blocked: true`, 화면에 「막힌 사이트」 | H2 통합 테스트와 Playwright(CI) | worker | 없음 | PR 전 |
| REQ11 | 관리자 계정과 MEMBER 계정 | `SavedLoginControllerTest` 의 `hidesOtherUsersRows`, 브라우저 지우기는 `SavedLoginsTest` 의 `UserBrowserPurge` 경로 | 관리자도 남의 줄을 보지 못하고 404. 브라우저 정리 뒤에도 저장 줄이 남는다 | MockMvc 와 H2 | worker | 없음 | PR 전 |
| REQ11 | 「내 브라우저」 지우기 확인 창 | `user-browser.spec.ts` 의 지우기 확인 창 문구 | 「저장한 로그인은 남아요」 가 보인다 | Playwright(CI) | worker | 없음 | PR 뒤 |
| REQ6 | 운영 조회 계정 | 운영 저장소 절차로 `browser_saved_login` 의 두 암호문 칸을 뺀 권한을 준다 | 운영 조회 계정이 두 칸을 읽지 못한다 | 운영 홈서버 | 코디네이터 | 배포 | PR 뒤 |
| REQ9 | 배포한 Control Plane 과 웹 | 사람 계정으로 `/browser` 를 연다 | 마이그레이션이 적용되고 「저장한 로그인」 이 빈 목록으로 보인다 | 운영 홈서버 | 코디네이터 | 배포 | PR 뒤 |

