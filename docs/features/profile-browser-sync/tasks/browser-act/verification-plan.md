# 두 번째 PR 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ27 | 고정 화면: 다른 문서 링크, `aria-expanded` 단추, `summary`, `href="#"` 링크, `aria-expanded` 링크, `aria-pressed` 단추, 제출 단추, 체크 칸, 스위치 | `web/test/browser/page-read-script.spec.ts` 의 쓰기 판정 테스트를 실제 Chrome 으로 돌린다 | 다른 문서 링크와 펼치기 단추, `summary` 만 `free_click` 이고 나머지는 없다 | 브라우저 테스트(Playwright, 실제 Chrome) | worker | 없음 | PR 전 |
| REQ27 | `data-method="post"` 링크와 `onclick` 이 기록을 남기는 링크 | `BrowserPageActsTest` 의 카드 없는 누르기 테스트(가짜 CDP)로 링크를 누른다 | 요소 `click` 식을 부르지 않고 `Page.navigate` 하나만 그 `href` 로 보낸다 | backend 테스트 | worker | 없음 | PR 전 |
| REQ27 | `free_click` 이 아닌 요소, 사람 몫 요소, 막는 사이트 탭, 쥔 탭 | `McpBrowserTabToolsTest` 로 `browser_page_click`, `browser_tab_open`, `browser_tab_close` 를 부른다 | `needs_approval`, `human_only`, `blocked_site`, `unknown_tab` 으로 거절하고 카드를 띄우지 않는다. 열기와 닫기는 카드 없이 실행되고 먼저 살펴보기 트리에서는 꺼진 브라우저를 켜지 않는다 | backend 테스트 | worker | 없음 | PR 전 |
| REQ17, REQ21 | 체크 칸, 스위치 역할 요소, 고르기 칸 | 읽기 식 브라우저 테스트 | `toggle`, `checked`, `selected`, `options` 가 설계 표대로다. `aria-checked="mixed"` 는 `checked` 칸이 없다 | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ16, REQ21 | Enter 를 받으면 글을 비우고 「보냄」 을 적는 가짜 편집기 | 브라우저 테스트가 문단 나눔 명령(`insertParagraph`)을 조각 사이에 부른다 | 문단이 둘이 되고 「보냄」 이 적히지 않는다 | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ21 | 고르기 칸, 한 줄 입력 칸 | `McpBrowserActPlanTest`, `BrowserPageActsTest` 로 `select` 단계와 `\n` 든 `type` 단계를 보낸다 | 선택지가 정확히 하나면 받아 실행하고, 한 줄 칸의 `\n` 은 `invalid_step` 이다 | backend 테스트 | worker | 없음 | PR 전 |
| REQ25 | 켜진 스위치를 끄는 카드를 승인한 뒤 사람이 그 스위치를 끔 | `BrowserPageActsTest` 로 켜짐 상태가 바뀐 화면에서 실행한다 | 그 단계를 하지 않고 `SCREEN_CHANGED` 다. 카드 줄은 「끄기」 다 | backend 테스트 | worker | 없음 | PR 전 |
| REQ26 | 사람 메시지 turn 이 띄운 화면 조작 카드, 먼저 살펴보기 트리의 카드, 거절·넘기기·`taken_over` 카드 | `ControlPlaneApprovalsTest` 와 결과 전달 통합 테스트(가짜 Hermes)로 승인한다 | 사람 흐름의 카드만 자동 turn 이 열리고 모델 입력에 결과 글이 있다. 승인 때 자동 turn 수가 0 이 된다. 나머지는 알림 줄만 남는다 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ26, REQ27 | 배포된 서버와 사람 계정의 「내 브라우저」 | LinkedIn 이 아닌 공개 페이지에서 접힌 글 펼치기, 링크로 옮기기, 탭 열기·닫기를 부탁하고, 스위치를 바꾸는 카드를 승인한다 | 카드 없이 펼치고 옮기고 열고 닫는다. 승인하면 자동 turn 이 이어진다 | 배포 뒤 사람 계정 | 코디네이터 | 배포 | PR 뒤 |
