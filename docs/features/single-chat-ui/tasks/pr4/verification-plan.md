# 기본 대화 하나 PR4 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ9 | 같은 turn 이 맡긴 진행 중 위임 둘, 그 하나의 `PENDING` 승인과 열린 넘기기, 손자 위임 | `backend/src/test/java/com/bifos/assistant/connector/handoff/DelegatedTaskStopTest.java` 를 `./gradlew test --tests '*DelegatedTaskStopTest'` 로 돌린다 | 그만둔 위임과 손자는 `CANCELLED`, 카드는 `STOPPED`, 승인은 `REJECTED`(`task_stopped`), 넘기기는 `STOPPED`, `findUndeliveredResults` 가 그 위임을 고르지 않는다. 다른 위임은 돌고 끝나면 결과가 전달 대상이다 | 격리된 H2 Control Plane 통합 테스트, 가짜 Hermes(`StubHermesRunsClient`) | worker | 없음 | PR 전 |
| REQ9 | `EXECUTING` 승인이 든 카드, `WAITING` 승인이 든 카드, 끝난 카드, 비서가 바로 부른 넘기기의 루트 카드 | 같은 테스트 클래스 | 각각 `APPROVED_RUNNING`(아무것도 바뀌지 않음), 넘기기만 닫힘(승인 그대로), `ALREADY_ENDED`, 넘기기만 `STOPPED` 이고 루트 실행은 그대로다. 「다 했어요」 로 이어 간 도는 turn 은 멈춘다. 다른 대화의 카드 번호와 남의 카드 번호는 `CONVERSATION_NOT_FOUND`, 실제 HTTP 답은 `{result, card}` 모양 | 격리된 H2 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ9 | 진행 중 카드 하나 | 같은 테스트 클래스에서 `StubHermesRunsClient.onStop` 으로 첫 요청의 멈춤을 붙잡은 채 둘째 요청을 보낸다 | 둘째는 `ALREADY_ENDED`, 풀면 첫째는 `STOPPED`, Hermes 중지는 한 번 | 격리된 H2 Control Plane 통합 테스트 | worker | 없음 | PR 전 |
| REQ9 | 카드 목록과 그만두기 답을 대역한 대화 | `web/test/browser/task-card.spec.ts` 를 `pnpm test:browser task-card` 로 돌린다(desktop, mobile 360px) | 상태마다 「⋯」 항목이 다르고, 「진행 내역 보기」 가 작업 과정 패널을 열며, 확인 창 취소는 부르지 않고, 확인하면 「그만뒀어요」, `ALREADY_ENDED` 는 「이미 끝났어요」, `APPROVED_RUNNING` 은 「승인한 작업을 마무리하는 중이에요」 | Playwright, 빌드한 웹과 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ10 | 가짜 원격 화면(`fake-screen.ts`), 클립보드 대역 | `web/test/browser/user-browser-screen.spec.ts` 를 `pnpm test:browser user-browser-screen` 로 돌린다 | 붙여넣기가 `text` 입력 하나로 가고, 읽기 거절이면 칸과 「넣기」 로 가며, 에이전트가 쥔 탭에서 단추가 꺼진다(확대는 된다). 두 손가락 확대가 그림 배율만 바꾸고 원격 입력을 보내지 않으며, 확대 중 끌기는 이동, 옮긴 뒤 가운데에서 벗어난 점의 누르기는 변환을 푼 좌표다 | Playwright mobile 프로젝트(360px) | worker | 없음 | PR 전 |
| REQ10 | 없음 | `web/test/unit/screen-zoom.test.ts` 를 `node --test` 로 돌린다 | 배율 1~4 자르기, 가운데 고정, 가장자리에서 멈춤 | Node 테스트 | worker | 없음 | PR 전 |
| REQ9, REQ10 | 운영에 배포한 웹과 Control Plane, 사람의 휴대폰 홈 화면 앱 | 휴대폰에서 쇼핑을 맡겨 진행 중 카드의 「⋯」 로 그만둔다. 로그인 넘기기의 「내 브라우저」 화면에서 복사한 글을 「휴대폰에서 붙여넣기」 로 넣고 두 손가락으로 벌려 작은 글자를 읽은 뒤 확대한 채 눌러 본다 | 카드가 「그만뒀어요」 로 접히고 결과 답이 오지 않는다. 붙인 글이 원격 칸에 들어가고, 확대와 이동, 확대 중 누르기가 맞는 자리에 닿는다 | 운영 환경의 실제 휴대폰 | 코디네이터 | 배포 | PR 뒤 |

마지막 행은 사람이 실제 휴대폰에서만 볼 수 있는 동작(두 손가락 확대, 휴대폰 클립보드)이라 품질 묶음 문항으로 돌리지 못한다. PR 본문 「확인」 에 그 까닭과 함께 배포 뒤 확인 항목으로 적는다(루트 AGENTS.md 「배포 뒤 기능 묶음을 돌려 보고, 묶음으로 못 보는 것만 왕복시켜 본다」).
