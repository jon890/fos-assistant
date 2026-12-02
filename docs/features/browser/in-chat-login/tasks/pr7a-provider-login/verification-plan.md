# 간편 로그인 고르기와 따라가기 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ20 | 사이트 칸과 "모모로 로그인", "Continue with Zeta" 단추가 있는 합성 로그인 화면 | 승인 읽기 식의 `providers` 를 실제 Chromium 에서 돌린다 | 두 단추가 이름과 함께 나오고 "로그인" 제출 단추와 "이메일로 로그인" 은 빠진다 | `web/test/browser/login-screen-script.spec.ts` | worker | 없음 | PR 전 |
| REQ20 | 자기 아이디 저장값이 없는 사이트의 멈춘 탭 | 카드 `GET` 을 부른다 | `options` 가 있다. 저장값이 있거나 로그인을 막는 사이트면 없다 | `BrowserLoginsTest` | worker | 없음 | PR 전 |
| REQ20 | 가짜 CDP 의 로그인 탭과 그 탭이 연 다른 등록 도메인의 팝업 | `method` 를 부르고 팝업의 판정을 아이디와 비밀번호 화면으로 둔다 | 카드가 계정 사이트 이름과 칸을 보이고, 팝업은 에이전트 도구 목록에서 빠지며 카드가 닫히면 함께 닫힌다 | `ProviderLoginsTest` | worker | 없음 | PR 전 |
| REQ20 | 계정 사이트 줄의 저장값, `login_host` 가 같은 팝업과 다른 팝업 | `method` 뒤 넣기 | 같으면 넣고 계정 줄 시도가 하나 늘며, 다르면 넣지 않고 `BLOCKED` 기록과 막음 알림이 없다 | `ProviderLoginsTest`, `SavedLoginFillTest` | worker | 없음 | PR 전 |
| REQ20 | 다른 등록 도메인 문서 요청 뒤 곧바로 사이트로 돌아오는 같은 탭, 1초 안에 닫히는 팝업 | `method` 를 부른다 | 값을 넣지 않고 `DONE`. 다른 도메인 문서 요청 없이 같은 도메인에 남은 팝업은 간편 로그인이 아니다 | `ProviderLoginsTest` | worker | 없음 | PR 전 |
| REQ20 | 실제 Chromium 의 `window.open`, `noopener`, `target=_blank`, 다른 탭이 연 탭 | 브라우저 수준 CDP 의 `Target.targetCreated` 를 받는다 | 앞 셋은 `openerId` 가 연 탭이고 마지막은 다르다 | `web/test/browser/provider-targets.spec.ts` | worker | 없음 | PR 전 |
| REQ20 | 화면 폭 390px 과 1280px 의 선택지가 있는 카드 | 카드를 펼치고 고른다 | 선택지가 칸 위에 보이고 간편 로그인을 고르면 `method` 본문이 `{name, label}` 이다 | `web/test/browser/login-card.spec.ts`, 스크린샷 | worker | 없음 | PR 전 |
| REQ20 | 사람 계정과 간편 로그인 단추가 있는 실제 사이트 | 카카오를 골라 팝업이나 같은 탭 이동을 따라 끝나는지, 카카오 세션이 남은 첫 로그인이 값을 넣지 않고 끝나는지 본다 | 카드가 닫히고 맡긴 일이 이어진다 | 운영 배포 뒤 사람 계정 | 코디네이터 | 배포 | PR 뒤 |
