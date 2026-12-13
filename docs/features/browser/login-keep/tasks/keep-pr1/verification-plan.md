# 로그인 유지 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 꺼진 "로그인 상태 유지" 체크가 있는 합성 로그인 화면과 가짜 판단 답 | `LoginFillTest` 의 유지 체크 사례와 `login-keep-script.spec.ts` 의 숨은 체크 상자 사례를 돌린다 | 제출 직전 체크가 켜져 있고 켠 사이트에 그 등록 도메인이 있다. 체크가 없는 화면은 그대로 제출된다. 켜기 실패에도 제출은 되고 켠 사이트가 비어 있다 | 로컬 Gradle 단위 테스트와 Playwright Chrome | worker | 없음 | PR 전 |
| REQ1 | 저장한 로그인으로 카드 없이 다시 로그인하는 흐름 | `SavedLoginFillTest` 의 유지 사례를 돌린다 | 같은 `LoginFill` 자리에서 체크가 켜지고 끝날 때 포트가 그 사이트로 불린다 | 로컬 Gradle 단위 테스트 | worker | 없음 | PR 전 |
| REQ2 | 인증번호 단계의 기기 기억 체크, 승인 화면의 기기 기억, 로그인 뒤 유지 질문 화면의 가짜 판단 | `LoginFillTest`, `LoginJudgingTest`, `SavedLoginFillTest`, `ProviderLoginsTest` 의 유지 사례를 돌린다 | 기기 기억이 켜진 채 제출되고, 유지 질문은 유지 단추가 눌린 뒤 다시 판단되어 일이 이어진다 | 로컬 Gradle 단위 테스트 | worker | 없음 | PR 전 |
| REQ3 | `LOGIN_KEPT` 사건이 있는 실행과 평가 사용자 | `LoginKeepNoticeTurnTest` 를 돌린다 | 처음인 사이트만 답 끝에 한 줄, 다른 대화와 예약 작업에는 다시 없음, 하위 작업은 결과를 전하는 답에 붙음, 알릴 것 없는 예약 작업과 알림 줄에는 없음 | 스프링 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ3 | 사이트를 동시에 더하는 두 트랜잭션 | `SiteNoticesTest` 의 동시 더하기 사례를 돌린다 | 한쪽만 더한 사이트로 받는다 | 스프링 통합 테스트(H2), MySQL 은 PR CI 의 backend-mysql | worker | 없음 | PR 전 |
| REQ3 | 운영 배포와 사람 계정의 쿠팡 로그인 | `remote-verification.md` 의 사람 계정 왕복 행 | 일이 끝난 답 끝에 "쿠팡 로그인 상태 유지를 켜 두었어요" 가 한 번 있다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
| REQ4 | 원격 화면 카드의 `credentials` 판단과 마우스 응답을 늦추는 가짜 연결 | `BrowserLoginsTest` 의 원격 화면 사례를 돌린다 | 넘기기 전에 체크가 켜지고, `human` 과 판단 없는 카드에서는 켜지지 않으며, 창이 뜨면 제한 안에 화면을 넘기고 켠 사이트에 더하지 않는다. 제출 감지 켜짐이 거짓이면 더하지 않는다 | 로컬 Gradle 단위 테스트 | worker | 없음 | PR 전 |
| REQ4 | 실제 Chrome 에서 유지 체크 클릭이 `confirm` 을 띄우는 합성 화면 | `login-keep-dialog.spec.ts` 가 페이지 타깃 WebSocket 을 직접 열어 누른 뒤 닫고 다시 연다. 창은 `page.on("dialog")` 로 붙잡아 두기만 한다 | 창이 남아 있고 `confirm` 반환값이 참이 아니며 새 연결이 창을 다시 받는다. 어긋나면 연결을 닫지 않는 대안으로 바꾸고 보고에 적는다 | Playwright Chrome(`web/test/browser`), 필수 | worker | 없음 | PR 전 |
| REQ6 | 운영에서 쿠팡과 네이버에 유지를 켜고 로그인한 사용자 | `remote-verification.md` 의 브라우저 재기동 행 | 다음 날 브라우저가 다시 켜져도 로그인 화면 없이 주문 내역이 열린다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
| REQ7 | "로그인 상태 유지", "아이디 저장", "마케팅 정보 수신 동의" 가 함께 있는 화면, 모달 로그인 화면, 유지와 동의가 한 체크로 묶인 화면, 혜택 알림이 함께 있는 유지 질문 대화 상자 | `ConsentWordsTest`, `LoginFillTest` 의 동의 사례, `login-keep-script.spec.ts` 의 동의 재료 사례를 돌린다 | 유지 체크만 켜지고, 묶인 체크와 혜택 유지 질문 단추는 눌리지 않는다. 모달 안의 따로 있는 마케팅 체크는 유지 체크를 막지 않는다 | 로컬 Gradle 단위 테스트와 Playwright Chrome | worker | 없음 | PR 전 |
