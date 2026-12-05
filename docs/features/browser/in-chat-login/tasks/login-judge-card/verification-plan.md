# 로그인 카드 판단(PR8a2) 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ22 | 판단 대역이 아이디, 비밀번호 칸과 간편 로그인 단추를 고른 로그인 화면 | `BrowserLoginsTest` 에서 카드를 처음 읽고, 판단이 끝난 뒤 다시 읽는다 | 처음은 `JUDGING`, 다음은 `CREDENTIALS` 와 칸 둘, 간편 로그인 선택지. 같은 지문은 판단을 한 번만 부른다 | 단위 테스트(가짜 CDP, 판단 대역) | worker | 없음 | PR 전 |
| REQ22 | 판단 대역이 로그인 화면이 아니라고 답한 화면, 판단 실패, 호출 20번 | `BrowserLoginsTest` 의 같은 흐름 | `NOT_LOGIN` 과 `screen: primary`, 실패와 상한은 `UNKNOWN` 과 `screen: primary` | 단위 테스트 | worker | 없음 | PR 전 |
| REQ22 | 웹 카드, 서버 대역이 `JUDGING` 뒤 `CREDENTIALS` 를 준다 | `pnpm --dir web test:browser login-card.spec.ts`(데스크톱, 모바일) | 읽는 중 표시 뒤 칸이 보이고, 원격 화면은 저절로 열리지 않는다. `NOT_LOGIN` 은 큰 "화면에서 직접 할게요" 와 "로그인을 마쳤어요" | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ23 | "비밀번호 보기" 단추가 로그인 단추 앞에 있는 합성 화면, 판단이 로그인 단추를 고름 | `BrowserLoginDriverTest` 의 넣기 | 판단이 고른 단추 좌표를 누르고, 판단의 제출 단추가 없거나 다른 양식이면 Enter 를 보낸다 | 단위 테스트(가짜 CDP) | worker | 없음 | PR 전 |
| REQ23 | 비밀번호 칸이 둘이거나 새 비밀번호 표시가 있는 화면, `https` 가 아닌 화면 | `BrowserLoginDriverTest` 의 넣기 | 값을 넣지 않는다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ18 | 판단 대역이 승인 화면과 단추 쓰임(다시 보내기, 목록 밖 단추)을 고름 | `LoginApprovalsTest`, `BrowserLoginsTest` | 카드 단추가 쓰임 값 `RESEND` 와 화면 글 그대로(30자에서 자르지 않음)를 갖고, 누르면 같은 문서의 같은 요소만 누른다. 같은 지문을 2초 뒤 다시 읽으면 남은 초가 줄어 있다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ22 | 제출 뒤 화면에 합성 아이디가 그대로 보이는 화면 | `BrowserLoginsTest` 에서 넣은 뒤 카드를 읽는다 | 판단 대역이 받은 입력에 합성 아이디와 비밀번호가 없고 `[입력한 값]` 이 있다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ18 | 펼친 카드가 칸 단계일 때 서버 상태가 승인 기다림으로 바뀜 | `login-card.spec.ts` | 2초 안에 다시 읽어 승인 카드로 바뀐다. 긴 단추 글은 줄을 바꿔 다 보인다 | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ20 | 판단 대역이 칸과 간편 로그인 단추 둘을 고름 | `ProviderLoginsTest` 에서 선택지를 고른다 | 판단이 고른 같은 글의 단추만 누르고, 판단에 없는 글이면 누르지 않는다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ28 | 코드 전체 | `grep -c -e APPROVE -e SHAPES -e GENERAL backend/src/main/resources/browser/login-screen.js` 와 `LoginJudgeNoSiteRulesTest` | 승인 낱말과 단추 글 모양 규칙이 없고(개수 0) 판단 코드와 지시문에 사이트 이름과 도메인 목록이 없다 | 작업 공간, 단위 테스트 | worker | 없음 | PR 전 |
| REQ28 | 운영 배포 뒤, 처음 보는 합성 로그인 화면 묶음과 실제 사이트 하나 | 운영 저장소 절차로 카드를 띄워 판단이 칸, 제출 단추, 승인 화면을 고르는지 본다(설계 "사람 계정 확인" 의 PR8 행) | 사이트별 코드 없이 칸과 단추가 맞게 오른다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
| REQ22 | 플러그인 로그인 넘기기 결과 | `python3 -m unittest discover -s hermes/tests -p "test_fos_ctx.py"` | 알림이 받아지면 결과 글이 대화의 로그인 카드를 가리키고, 실패하면 원래 글이다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ22 | 운영 배포 뒤 판단 실행 | 운영 저장소 절차로 판단 session 의 기록 파일이 Hermes 에 남지 않는지 본다 | 기록 파일이 없다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
