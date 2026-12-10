# 내 브라우저 화면 없애기 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ9 | 로그인한 테스트 사용자 | `web/test/browser/connections-list.spec.ts` 의 옛 주소 테스트: `/browser?tab=x` 로 들어간다 | 주소가 `/connections#browser` 이고 "브라우저" 칸 머리가 보인다 | 로컬 브라우저 테스트(데스크톱, 모바일) | worker | 없음 | PR 전 |
| REQ9 | 로그인한 테스트 사용자 | `web/test/node/settings-area.test.ts`, `web/test/browser/page-frame.spec.ts`, `web/test/browser/shell.spec.ts`: 설정 묶음과 연결 화면 머리를 본다 | 설정 묶음에 "연결" 묶음과 "내 브라우저" 줄이 없고 연결 화면 머리에 "내 브라우저" 링크가 없다 | 로컬 node 테스트, 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ10 | `GET /api/browser` 를 브라우저가 있는 상태로 대역 | `connections-list.spec.ts` 의 브라우저 칸 테스트: 칸 안의 단추와 스위치를 세고 "모든 사이트에서 로그아웃" 을 눌러 확인한다 | 칸에는 "에이전트가 이 브라우저를 쓰게 하기" 스위치와 "모든 사이트에서 로그아웃" 만 있고, 만들기, 켜기, 끄기, 화면 열기 단추가 없다. 확인 창 뒤에 `DELETE /api/browser` 가 한 번 간다. 취소하면 가지 않는다 | 로컬 브라우저 테스트(데스크톱, 모바일) | worker | 없음 | PR 전 |
| REQ10 | 브라우저 기능이 꺼진 응답(`enabled: false`)과 브라우저가 없는 응답(`exists: false`) | 같은 spec 에서 두 응답으로 연다 | 꺼졌으면 칸이 없다. 없으면 로그아웃 단추가 비활성이다 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ10 | 사용자 스위치를 끈 상태 | `ConversationBrowserRefusalsTest`, `BrowserToolAccessTest` | 알림 줄 글 끝이 `[브라우저 설정](/connections#browser)` 이고, 비서 도구 거절 결과의 `link` 가 `/connections#browser` 다 | 로컬 Gradle 단위 테스트 | worker | 없음 | PR 전 |
| REQ10 | 옛 줄과 새 줄 | `web/test/unit/system-line-link.test.ts` | 둘 다 글과 "브라우저 설정" 단추(`/connections#browser`)로 나뉜다 | 로컬 node 테스트 | worker | 없음 | PR 전 |
| REQ10 | 스위치를 끈 알림 줄(새 끝맺음, 옛 끝맺음)이 있는 대화, 서비스 목록 응답 지연 | `connections-list.spec.ts` 의 알림 줄 링크 테스트: "브라우저 설정" 을 누른다 | 주소가 `/connections#browser` 이고 "브라우저" 칸 머리가 화면 안에 보인다 | 로컬 브라우저 테스트(데스크톱, 모바일) | worker | 없음 | PR 전 |
| REQ10 | 바뀐 웹 코드 | `grep -rn "브라우저 만들기\|화면 열기" web/src` 로 관리자 화면 밖에 남은 단추를 찾는다 | 관리자 화면(`web/src/app/admin`, `web/packages/admin`) 밖에는 없다 | 로컬 | worker | 없음 | PR 전 |
| REQ10 | 배포된 웹, 스위치를 끈 사람 계정 | 비서에게 브라우저 일을 맡겨 알림 줄을 받고 "브라우저 설정" 을 누른다 | 연결 화면이 열리고 브라우저 칸으로 내려간다 | 운영 웹 | 코디네이터 | 배포 | PR 뒤 |
