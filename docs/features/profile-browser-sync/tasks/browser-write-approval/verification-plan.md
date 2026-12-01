# 범용 「내 브라우저」 쓰기 판정과 이어 가기 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ27 | 다른 문서 링크, 같은 문서 조각 링크, `href="#"` 링크, `aria-expanded` 단추와 링크, `summary`, 양식 제출 단추, 스위치가 있는 고정 화면 | `web/test/browser/page-read-script.spec.ts` 를 실행한다 | 다른 문서 링크, `aria-expanded` 단추, `summary` 만 `free_click` 이고 나머지는 없다 | 로컬 Playwright Chrome | worker | 없음 | PR 전 |
| REQ27 | 카드 없이 누를 수 있는 링크가 있는 화면(가짜 CDP. 설계는 실제 Chrome 을 적었지만 링크는 페이지 식을 부르지 않고 서버가 `Page.navigate` 만 보내므로, 페이지의 클릭 처리가 돌지 않는 것은 CDP 로 보낸 명령으로 확인한다) | `BrowserPageActsTest` 의 카드 없는 누르기 사례를 실행한다 | 요소를 누르는 식 없이 `Page.navigate` 하나만 간다. `free_click` 이 아닌 요소와 사람 몫 요소는 누르지 않는다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ27 | 공개 웹 탭, 막는 사이트 탭, 다른 작업이 쥔 탭, 먼저 살펴보기 실행 | `McpBrowserTabToolsTest` 를 실행한다 | 카드 없이 누르기, 열기, 닫기가 되고 막는 사이트와 쥔 탭은 그대로 막힌다. `free_click` 이 아닌 요소는 `needs_approval`, 사람 몫 단추와 양식 제출 단추는 `human_only` 로 거절한다. 먼저 살펴보기와 예약 작업 실행에서도 누르기·열기·닫기는 거절되지 않고 같은 실행의 글자 넣기는 카드를 받는다. 살펴보기 트리에서 꺼진 브라우저를 켜지 않는다. 도구 줄에 사이트 이름만 남는다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ17, REQ25 | 체크 칸, 스위치 역할 요소, 고르기 칸이 있는 화면 | `page-read-script.spec.ts`, `PageReadScriptTest`, `BrowserPageActsTest` 를 실행한다 | `checked`, `selected`, `options` 가 읽히고, 고르기 명령이 `change` 를 낸다. 승인 뒤 스위치 상태가 바뀌면 그 단계를 하지 않는다 | 로컬 Playwright Chrome, 로컬 Gradle | worker | 없음 | PR 전 |
| REQ16, REQ21 | Enter 로 보내는 가짜 편집기, `beforeinput` 문단 나눔에 글을 비우는 편집기, 한 줄 입력 칸 | `page-read-script.spec.ts`, `BrowserPageActsTest`, `McpBrowserActPlanTest` 를 실행한다 | 문단이 둘이 되고 보내지 않는다. 글을 비우는 편집기는 `editor_cleared` 로 멈춘다. 한 줄 칸의 `\n` 은 `invalid_step` 이다. 카드에 고를 선택지의 이름과 들여 쓴 여러 줄 글이 보인다(`BrowserTabRequesterTest`) | 로컬 Playwright Chrome, 로컬 Gradle | worker | 없음 | PR 전 |
| REQ17, REQ25 | 체크 칸을 누르면 다른 칸이 사라지는 화면 | `BrowserPageActsTest` 의 화면 구성 변화 사례를 실행한다 | 체크 칸 뒤의 이름이 하나뿐인 「저장」 단계는 하고, 이름이 같은 요소가 여럿인 뒤 단계는 `STOPPED` 로 멈춘다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ26 | 가짜 Hermes, 사람이 연 대화, 위임 결과를 전하는 turn, 예약 작업과 먼저 살펴보기 트리 | `ControlPlaneBrowserWakeTest` 를 실행한다 | 이어 가는 카드의 승인 결과는 자동 turn 을 열고 입력에 결과 글과 오류 코드가 든다. 위임 결과 turn 이 띄운 카드도 이어 간다. 거절, 만료, 넘긴 카드, 사람이 쥔 결과, 사람 없는 트리, 깨우기 설정 끔은 알림 줄만 남는다. 앞 자동 turn 이 띄운 카드를 열한 번 이어 승인해도 열한 번째까지 열린다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ26, REQ27 | 배포한 서버와 실제 「내 브라우저」 | LinkedIn 이 아닌 공개 페이지에서 접힌 글 펼치기, 링크로 옮기기, 탭 열기·닫기를 부탁하고 스위치를 바꾸는 카드를 승인한다 | 앞의 넷은 카드 없이 되고, 카드 승인 뒤 자동 turn 이 이어진다 | 운영 서버와 사람 계정 | 코디네이터 | 배포: 이 PR 의 배포 | PR 뒤 |

1~7행은 phase 의 개발 테스트를 다시 돌리는 행이다. 독립 verify 는 이 행들을 직접 다시 돌리고, 테스트가 인수 조건을 증명하는지 코드를 읽어 본다. 8행은 실제 「내 브라우저」 에서만 보이는 동작이라 기능 묶음 문항으로 대신하지 못하고, 그 까닭을 PR 본문에 적는다.
