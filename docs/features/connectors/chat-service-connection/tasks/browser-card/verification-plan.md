# 브라우저 카드 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ9 | 루트와 하위 실행, 열린 승인 유무 | `BrowserRunTabsTest` 실행 | 하위 실행이 루트로 적힘, 끝난 실행은 열린 카드가 없으면 지워지고 있으면 카드가 닫힐 때 지워짐 | Gradle 단위 테스트 | worker | 없음 | PR 전 |
| REQ9 | 남의 대화, 다른 대화의 실행, 항목 없음, 꺼진 브라우저 | `BrowserFrameControllerTest` 실행 | 그림 없음(404 또는 204), 그림 응답은 `no-store` | Gradle 웹 계층 테스트 | worker | 없음 | PR 전 |
| REQ9, REQ11 | 브라우저 도구를 쓴 답과 쓰지 않은 답 | `pnpm test:browser browser-card` | 쓴 답에만 카드, 상태 세 가지, 끝난 카드에 그림 없음, 화면 밖 카드는 그림을 부르지 않음 | 브라우저 테스트(가짜 Control Plane) | worker | 없음 | PR 전 |
| REQ10 | 로그인·승인·넘기기 카드와 도는 도구 조합 | `node --test test/node/status-line.test.ts` | 설계 표의 우선순위, 도구 사이 앞 상태 유지, 앞 답의 카드는 세지 않음 | node 단위 테스트 | worker | 없음 | PR 전 |
| REQ10 | 도는 브라우저 도구가 있는 기본 대화, 폭 360px | `pnpm test:browser test/browser/browser-card.spec.ts` | 머리 줄과 위 막대에 「웹 둘러보는 중」, 좁은 화면에서 앱 이름 자리가 상태 줄로 바뀜, 누르면 그 답의 카드로 옮김 | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ11 | 로그인 카드, 넘기기 카드, 브라우저 카드 | 세 카드를 띄운 화면에서 `data-card-frame` 틀을 대조 | 세 카드가 같은 머리, 내용, 단추 자리 | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ13 | 기본 대화, 멘션 답, 보관함 대화 | `pnpm test:browser conversation-header` | 기본 비서 이름 없음, 맡김 줄은 「○○ 담당에게 맡김」, 멘션 답과 보관함 대화는 그대로 | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ9, REQ10, REQ13 | 독립 verify 가 띄운 로컬 웹과 Control Plane(가짜 Hermes), 브라우저 도구를 부르는 대화 | 실제 화면을 넓은 폭과 360px 로 열어 카드, 상태 줄, 이름 자리를 본다 | 카드가 답 안에 생기고 상태가 바뀌며, 끝나면 그림이 사라짐 | 로컬 웹과 Control Plane | worker | 없음 | PR 전 |
| REQ9 | 실제 「내 브라우저」 로 웹을 읽는 대화 | 배포 뒤 사람 계정으로 한 번 | 카드 그림이 2초마다 바뀌고 끝나면 사라짐 | 운영 | 코디네이터 | 배포 | PR 뒤 |
