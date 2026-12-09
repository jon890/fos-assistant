# 브라우저 화면 하나 PR2 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ4 | 가짜 화면 SSE 가 `screen` 사건을 보낸다 | `pnpm --dir web test:browser user-browser-screen.spec.ts` | 도구 줄에 탭 고르기가 없고 주소 칸과 제목이 `screen` 사건을 따른다. `tab` 입력을 보내지 않는다. 데스크톱과 모바일 모두 통과 | 로컬 Playwright | worker | 없음 | PR 전 |
| REQ4 | 열린 넘기기 카드와 가짜 화면 SSE | `pnpm --dir web test:browser handoff-card.spec.ts login-card.spec.ts` | 카드 화면이 시작 탭 없이 열린다. 딸린 창(`attached` 참)의 사건으로는 끝을 묻지 않고, 바탕 화면의 주소가 바뀌면 "화면이 바뀌었어요. 다 마치셨나요?" 가 보인다 | 로컬 Playwright | worker | 없음 | PR 전 |
| REQ4 | 플러그인이 넘긴 탭이 지금 화면인 넘기기 카드 | `pnpm --dir web test:browser handoff-card.spec.ts` 와 `cd backend && ./gradlew :core:test --tests '*BrowserCurrentScreenTest'` | 플러그인 창은 `attached` 거짓으로 오고, 그 탭의 주소가 바뀌면 끝을 묻는다 | 로컬 Playwright, 로컬 Gradle(H2) | worker | 없음 | PR 전 |
| REQ4 | fake CDP 의 원격 화면 세션 | `cd backend && ./gradlew :core:test --tests '*BrowserScreenSessionTest'` | 화면을 열 때와 지금 화면의 주소, 제목, 딸린 창 여부가 바뀔 때 `screen` 사건이 가고 `tab` 입력은 버려진다 | 로컬 Gradle(H2) | worker | 없음 | PR 전 |
| REQ5 | 루트 실행이 화면을 적은 뒤 `screenSince` 가 그보다 나중이 된 브라우저 | `cd backend && ./gradlew :core:test --tests '*BrowserRunFramesTest' --tests '*BrowserFrameControllerTest'` | 카드 응답에 `tabId` 가 없고 `changed` 가 참이며 그림은 204 다. 넘어가지 않았으면 `changed` 가 거짓이다 | 로컬 Gradle(H2) | worker | 없음 | PR 전 |
| REQ5 | `changed` 가 참인 카드 응답 | `pnpm --dir web test:browser browser-card.spec.ts` | 카드가 그림 대신 "화면이 다른 작업으로 바뀌었어요" 를 보이고 눌러도 원격 화면이 열리지 않는다. 데스크톱과 모바일 모두 통과 | 로컬 Playwright | worker | 없음 | PR 전 |
| REQ6 | 붙잡힌 자리 때문에 기다리는 답과 하위 작업 줄 | `pnpm --dir web test:browser work-card.spec.ts`, `pnpm --dir web test:node` 와 `cd backend && ./gradlew :app:test --tests '*WorkTaskCardsTest'`, `cd backend && ./gradlew :core:test --tests '*BrowserTurnsTest'` | 기다림 칸이 `HELD` 와 붙잡은 대화의 공개 번호를 주고, 화면은 "다른 작업이 확인을 기다리며 브라우저를 붙잡고 있어요" 와 그 대화 링크를 보이며 "돌려주기" 단추는 없다 | 로컬 Playwright, 로컬 Gradle(H2) | worker | 없음 | PR 전 |
| REQ4 | 배포된 서비스와 사람 계정 | 사람이 "직접 할게요" 로 가져가 주소 칸으로 다른 페이지를 연 뒤 돌려주고 "지금 화면 요약해 줘" 를 보낸다. 간편 로그인 팝업이 원격 화면에 보였다가 닫힌 뒤 앞 화면으로 돌아오는지 본다 | 비서가 그 페이지를 읽어 답하고, 팝업이 닫힌 뒤 앞 화면이 로그인된 상태다 | 운영 배포 | 코디네이터 | 배포 | PR 뒤 |

사람의 가져오기와 원격 화면 입력은 품질 묶음 문항으로 만들 수 없어 마지막 행만 사람 계정 왕복으로 본다(설계 "검증 전략").
