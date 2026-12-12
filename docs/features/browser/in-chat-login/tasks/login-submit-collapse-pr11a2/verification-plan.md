# PR11a2 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ37 | 가짜 운전기와 가짜 판단, 고정 시계 | `LoginCardFollowTest`, `BrowserLoginsTest` 를 돌린다 | 누르기 응답이 `WORKING` 과 누른 종류다. 따라가기가 끝이면 저장하고 `finished` 한 번, 사람이 할 단계면 `reopened` 한 번이다. 같은 지문의 제출 전 판단으로 펼치지 않는다. 120초와 판단 실패는 승인 패널 없는 `SETTLED` 다. `WORKING` 동안 다른 누르기는 `BROWSER_LOGIN_BUSY` 다 | 로컬 Gradle 단위 테스트 | worker | 없음 | PR 전 |
| REQ37 | 넘기기 줄과 알림 저장소 | `HandoffLoginSignalsTest` 를 돌린다 | 다시 펼칠 때마다 알림 한 건, 끝이면 5초 뒤 열린 넘기기만 닫고 알림이 없다 | 로컬 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ38 | 가짜 판단의 `rejected` 답, 창 글이 든 화면 요약 | `LoginJudgingRejectedTest`, `LoginScreenScriptTest`, `LoginDialogsTest`, `web/test/browser/login-screen-script.spec.ts` 를 돌린다 | `REJECTED` 와 사이트 문구, 넣은 값이 든 문구는 null, 첫 물음의 `rejected` 는 `UNKNOWN`. 창 글이 요약 맨 앞에 남는다. alert 는 닫고 글이 요약에 든다. confirm 은 `UNKNOWN` 이다. 넣은 칸이 글 없이 다시 보이면 `RETURNED` 다 | 로컬 Gradle 테스트와 Playwright Chromium | worker | 없음 | PR 전 |
| REQ38 | 알림 줄 | `HandoffLoginSignalsTest` 를 돌린다 | 알림 줄 글이 설계 표와 같고 문구가 100자에서 잘리며 줄바꿈이 없다 | 로컬 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ39 | 가짜 저장소 | `BrowserLoginsRejectedTest`, `BrowserReloginTest` 를 돌린다 | 거부를 만난 카드 값이 `UNVERIFIED` 로 저장되고 `saved` 가 `unverified` 다. 저장하지 않으면 쥔 값을 지운다. 자동 로그인의 거부는 다음 방식으로 가고 까닭 `site_rejected` 다. 글 없이 돌아옴은 `UNVERIFIED` 만 `RECHECK` 다 | 로컬 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ38 | 배포한 서버와 사람 계정 | 쿠팡 로그인 카드에 값을 넣고 제출한다 | 카드가 접힌 뒤 사이트 거부 카드로 다시 펼치고 알림 한 건과 알림 줄이 생긴다 | 운영 환경 | 코디네이터 | 배포 | PR 뒤 |
