# 평가 사용자를 실제 사용자처럼 쓰기 기술 설계

[스펙](spec.md)의 서버 변경은 [구현 PR #1698](https://github.com/jon890/fos-assistant/pull/1698)에 들어갔다.
웹은 구글 로그인 때 허용 판정을 묻고([`web/src/auth.ts`](../../../../web/src/auth.ts) 의 `signIn` 콜백), 이후 요청은 세션의 주소로 Control Plane 토큰을 만들어 보낸다. Control Plane 이 평가 사용자 토큰을 받아 기존 웹 세션 경로를 그대로 쓴다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | `AllowedUserResolver.resolveCurrentUser` 가 토큰의 주소로 역할이 `MEMBER` 인 `CurrentUser` 를 만든다. 리소스 소유 여부와 관리자 권한은 사람과 같은 규칙으로 확인한다 |
| REQ2 | 요청마다 `SignInRevocation.revoked` 가 평가 사용자의 꺼진 줄을 막는다(ADR-059). 웹은 `ACCESS_REVOKED` 를 받으면 세션을 끊는다 |
| REQ3 | `SignInPolicy.admit` 과 `recordCompletion` 이 구글 로그인 흐름에서 평가 사용자를 거절한다 |
| REQ4 | 웹 세션에서 만든 토큰도 REQ1 의 경로를 탄다. 실제 화면은 REQ6 과 함께 확인했다 |
| REQ5 | 사람 화면과 지표에서 평가 활동을 뺄 때 들어온 경로와 상관없이 `app_user.evaluation` 표시를 쓴다([에이전트 품질 설계](../agent-quality/design.md#평가-전용-사용자) 의 "숨기는 곳") |
| REQ6 | 배포 뒤 운영에서 지우기 왕복을 한 번 확인했다([완료 증거](README.md#완료-증거)) |
| REQ7 | 접근 판정 `UserAccessPolicy.allowed` 가 평가 사용자를 사람처럼 판정한다. 구매와 금융 승인은 진입점 세 곳이 같은 판정으로 평가 사용자를 거절하고, 품질 실행기는 그 판정으로 카드를 건너뛴다(아래 "구매와 금융 승인"). 브라우저 켜기는 가족 몫과 평가 몫을 따로 센다(아래 "브라우저 동시 수") |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `user` | 로그인 판정(`SignInPolicy.admit`, `recordCompletion`)과 접근 판정(`AllowedUserAccessPolicy`)을 따로 답한다. 평가 사용자 거절은 로그인 판정에만 남는다 |
| `user` | 매 요청 인증(`AllowedUserResolver`). 꺼진 줄만 막고 평가 사용자를 막지 않는다 |
| `connector` | 구매와 금융 승인의 평가 사용자 거절. 판정 하나를 두고 승인 카드 승인, 판매처 고르기, 최종 결제 승인이 같은 판정을 부른다 |
| `quality` | 실행기가 승인 카드를 누르기 전에 `connector` 의 판정을 물어 구매와 금융 카드를 건너뛴다. 정리의 거절은 그대로다 |
| `browser` | 켜기의 동시 수를 가족 몫과 평가 몫으로 나눠 센다 |

새 모듈, 새 테이블, 새 설정은 없다. 평가 사용자인지는 모두 기존 `app_user.evaluation` 으로 읽는다. `connector` 와 `browser` 는 이미 `user` 의 `AppUserRepository` 를 읽는다.

## 인터페이스와 데이터

### 로그인 판정과 접근 판정

평가 사용자를 준비할 때 `PersonRegistrar.register` 가 허용 목록에 켜진 줄을 만든다. 브라우저 게이트웨이, 사진 보기와 상품 페이지 읽기와 원고 저장 MCP 도구, 원고 저장 바인딩, 금융 플러그인의 안전 확인은 로그인 판정과 별도로 허용 목록을 확인한다.

| 판정 | 동작 |
| --- | --- |
| `SignInPolicy.admit(email)` | 평가 사용자 주소면 거절한다. 그 밖의 주소는 `enabled(email)` 로 확인한다 |
| `SignInPolicy.recordCompletion(email)` | 평가 사용자 주소면 로그인 완료를 기록하지 않고 거짓을 돌려준다 |
| `SignInPolicy.enabled(email)` | 평가 표시와 상관없이 그 주소의 켜진 허용 목록 줄을 돌려준다 |
| `AllowedUserAccessPolicy.allowed(userId)` | 사용자의 주소를 `SignInPolicy.enabled` 로 확인한다 |
| `AllowedUserAccessPolicy.revoked(userId)` | 인터페이스 기본값(`!allowed`)을 쓴다. 허용 목록 줄이 꺼졌거나 없으면 참이다. 브라우저 정리(`UserBrowserSweeper.stopRevoked`)도 이 판정을 쓴다 |
| `AllowedUserAccessPolicy.allowedForUpdate` | 주소에 해당하는 허용 목록 줄을 잠그고 켜져 있는지 확인한다 |
| `AllowedUserResolver.resolveAllowed` | 토큰의 주소로 `SignInRevocation.revoked` 를 확인한다. 허용 목록 줄이 꺼져 있으면 거절한다. 줄이 없을 때는 [ADR-059](../../../adr/ADR-059-꺼진-사용자는-control-plane-이-요청마다-막고-웹이-세션을-끊는다.md) 의 매 요청 인증 규칙대로 통과한다 |

### 구매와 금융 승인

평가 사용자 뒤에는 사람이 없으므로, 구매와 금융 승인은 들어온 길(품질 실행기, 일반 토큰, 웹 세션)과 상관없이 서버가 거절한다(이 문서 DECISION1). 거절과 취소는 막지 않는다.

| 진입점 | 지금 하는 일 | 평가 사용자일 때 |
| --- | --- | --- |
| 승인 카드 승인(`ConnectorActionService.approve`, 저장 위험도 `FINANCIAL` 과 `PURCHASE`) | 금융 주문 실행, 주문서 준비 같은 구매 앞 단계 승인 | 거절. 카드는 `PENDING` 으로 남고 실행하지 않는다 |
| 판매처 고르기(`ProductOffers.choose`) | 사람이 판매처 단추를 누르면 주문서 채우기의 사람 승인이 된다([ADR-20261214 / purchase-last-choice](../../../adr/ADR-20261214-purchase-last-choice.md)) | 거절. 카드는 고르기 전 상태로 남는다 |
| 최종 결제 승인(`ProductOffers.decidePurchase` 의 `APPROVE`) | 일회성 결제 권한을 열고 결제 실행기가 결제 단추를 누른다 | 거절. 승인 아닌 결정 `STOP`(그만두기)과 `MANUAL`(사람이 직접 결제하는 넘기기)은 그대로 받는다 |

- `connector.financial.application.EvaluationSpendGuard` 가 사용자 번호로 `app_user.evaluation` 을 읽어 참이면 403 `EVALUATION_SPEND_FORBIDDEN` 을 돌려준다. 승인 카드와 구매 제안 양쪽에서 이 판정을 부른다.
- 판정은 각 진입점에서 줄을 바꾸기 전에, 브라우저를 켜거나 차례 줄에 서기 전에 돈다. 그래서 거절된 요청이 브라우저를 켜거나 차례를 잡지 않는다. 진입점마다 자리는 아래와 같다.
  - 승인 카드: `ConnectorActionService.approve(user, actionId, grant, conversationGrant)` 안에서 줄이 이 사용자의 것이고 위험도가 구매나 금융(`ConnectorFinancialIntake.owns`)인 것을 확인한 뒤, `approvalBrowser.require` 보다 앞이다. 남의 줄은 지금처럼 없는 줄과 같은 응답을 먼저 내, 403 이 줄이 있다는 것을 알리지 않는다.
  - 판매처 고르기: `ProductOffers.choose` 에서 카드가 이 사용자의 것인지 확인한 뒤, `turns.runCardTurn` 과 하위 작업 쪽 트랜잭션 앞이다.
  - 최종 결제 승인: `ProductOffers.decidePurchase` 에서 카드가 이 사용자의 것인지 확인한 뒤, 결정이 `APPROVE` 일 때 `owners.human` 확인과 `approvals.enter` 앞이다.
- 이미 승인한 뒤에 이어 가는 길(`ConnectorApprovalResume`, 결과 불명 처리)은 막지 않는다. 평가 사용자에게는 승인된 구매와 금융 줄이 생길 수 없어 닿지 않는다.
- 담당이 고르기를 맡아 주문서 준비를 시작하는 길은 막지 않는다. 담당이 고른 준비는 결제 권한을 만들지 않고, 그 뒤 승인 카드와 최종 결제 승인이 위 판정에 걸린다.
- 오류 코드는 [Control Plane 공통 계약](../../../../contracts/control-plane/common/error.yaml)에 있다. 웹은 일반 오류로 표시한다.

**품질 실행기.** `EvalCards.pressApprovals` 는 문항의 `card` 가 `approve` 일 때 카드마다 위 판정을 먼저 묻는다. 거절될 카드면 누르지 않고 `PENDING` 으로 둔 채 다음 카드로 간다. 실패로 세지 않고, 마지막으로 누른 카드(`lastCard`)에도 넣지 않는다. 판정을 묻는 메서드는 `connector` 가 공개하고, 실행기는 카드의 위험도를 직접 해석하지 않는다.
`reject` 는 지금처럼 누른다. 문항이 끝난 뒤 `EvalCleaner.rejectPending` 이 남은 카드를 거절로 닫는 것도 그대로다.

**기존 묶음 문항에 주는 영향.** 2026-12-10 기준으로 `backend/quality/src/main/resources/quality/bundles/` 의 문항 가운데 `card` 를 `approve` 로 적은 문항은 없다(`reject` 하나, `leave` 하나). 그래서 이 규칙으로 결과가 바뀌는 문항은 없다. `purchase-flow` 묶음은 담당의 판단을 묻는 문항이라 카드를 누르지 않는다.
같은 날 사진 보기, 상품 페이지 읽기, 원고 저장 도구의 접근 실패(`MCP_CALL_CONTEXT_INVALID`, `user-blocked`)를 기대한 문항도 없었다.

### 브라우저 동시 수

`UserBrowserService.beginStart` 가 켜기 잠금 안에서 `BrowserShares.requireRoom` 을 불러 해당 사용자의 몫을 확인한다.

| 켜는 사람 | 세는 줄 | 상한 |
| --- | --- | --- |
| 평가 사용자가 아닌 사용자 | 주인이 평가 사용자가 아닌 줄 | 지금 운영 값(`maxRunning`) |
| 평가 사용자 | 주인이 평가 사용자인 줄(그룹 상관없이 전체) | `BrowserShares.EVALUATION_MAX_RUNNING` 의 한 대 |

- `STARTING`, `RUNNING`, 끄다 실패해 컨테이너가 남은 `FAILED` 줄은 주인 쪽 몫에 센다(이 문서 DECISION3).
- 넘으면 지금과 같은 `BROWSER_CAPACITY` 다. 다른 그룹의 평가 사용자 브라우저가 이미 켜져 있으면 두 번째 평가 사용자도 이 오류를 받는다.
- `UserBrowserRepository` 가 사용자 번호로 `app_user` 의 평가 표시를 확인한다. 가족 몫은 `not exists` 로 세므로 주인 행이 없는 줄도 가족 몫에 들어간다. 쿼리는 [rule-50](../../../code-rules/rule-50.md) 을 따른다.
- 평가 몫 상한을 설정 값으로 두지 않는다. 스펙 DECISION13 이 "한 대" 로 정했고, 바꾸려면 스펙을 고쳐야 한다.

## 실패와 일관성

- 접근 판정과 매 요청 인증은 지금처럼 요청이 시작될 때 한 번 한다(ADR-059). 끈 뒤에도 이미 열린 SSE 와 시작한 실행은 끝까지 간다. 사람과 같다.
- 구매와 금융 판정은 줄을 바꾸는 트랜잭션 앞에서 읽기만 한다. 평가 표시는 준비 때 한 번 켜고 바뀌지 않으므로 잠금이 필요 없다.
- 브라우저 세기는 기존 켜기 잠금이 두 몫을 함께 지킨다. 한 Control Plane 을 전제로 한 지금 잠금과 같다.
- 서버 변경에 필요한 마이그레이션은 없다. 변경을 되돌리면 평가 사용자 토큰의 요청은 다시 거절된다.

## 검증

| 요구사항 | 경계와 환경 |
| --- | --- |
| REQ1 | 백엔드 통합 테스트(H2)가 평가 사용자 주소로 서명한 토큰으로 에이전트 작업 폴더 상태, 목록, 지우기를 부르고 사람 토큰과 같은 응답을 본다. 같은 토큰으로 관리자 API 는 403, 다른 사용자의 대화와 작업 폴더 파일은 사람과 같은 거절이다. 작업 폴더의 도우미는 기존 가짜 도우미를 쓴다 |
| REQ2 | 같은 통합 테스트가 허용 목록 줄을 끄면 다음 요청이 401 `ACCESS_REVOKED`, 다시 켜면 통과하는지 본다. 웹 세션이 끊기는 것은 웹의 기존 `ACCESS_REVOKED` 처리 테스트가 지킨다 |
| REQ3 | `SignInPolicyTest` 와 로그인 허용 판정 API 테스트가 평가 사용자 주소를 거절하는지 본다 |
| REQ4 | REQ6 의 운영 왕복으로 웹 세션과 웹 서버를 거쳐 파일이 지워지는지 확인했다 |
| REQ5 | 기존 화면과 집계 테스트가 평가 사용자 표시를 기준으로 구분하는 동작을 확인한다 |
| REQ6 | 2026-12-11 운영에서 화면, API 목록, 권한 도우미 감사 기록을 확인했다([완료 증거](README.md#완료-증거)) |
| REQ7 | `SignInPolicyTest` 가 `AllowedUserAccessPolicy` 의 평가 사용자 접근 허용과 철회를 확인한다. 금융 플러그인 안전 확인은 가짜 연결을 붙인 평가 사용자로 사람과 같은 판정을 하는지 통합 테스트가 본다. 평가 사용자의 구매와 금융 승인 카드 승인, 판매처 고르기, 최종 결제 승인은 403 `EVALUATION_SPEND_FORBIDDEN` 이고 줄이 바뀌지 않고 결제와 금융 실행이 돌지 않으며, 브라우저를 켜지 않고 차례 줄에 서지 않는지 서비스 테스트가 본다. 남의 줄과 카드는 403 이 아니라 지금과 같은 없는 줄의 응답인지, 카드 거절(`ConnectorActionService.reject`)과 최종 결제의 `STOP`, `MANUAL` 은 통과하는지도 본다. 최종 결제 승인은 사람이 브라우저를 쥔 상태(`owners.human` 이 참이라 차례 줄을 거치지 않는 길)에서 보낸 `APPROVE` 도 같은 403 인지 본다. `EvalRunnerTest` 가 `approve` 차례에서 구매 카드는 `PENDING` 으로 남고 폼 제출 같은 쓰기 카드는 승인되는지 본다. `UserBrowserService` 테스트가 가족 브라우저가 상한까지 켜져 있어도 평가 사용자 브라우저가 켜지고, 그 반대도 되고, 다른 그룹의 평가 사용자 브라우저가 켜져 있으면 두 번째가 `BROWSER_CAPACITY` 인지, 컨테이너가 남은 `FAILED` 줄이 주인 쪽 몫에 세는지 본다 |

이 기능의 작업 폴더 지우기는 운영에서 실제 화면으로 확인했다(REQ6).

## 시나리오 확인의 실행 한정 평가 세션

[시나리오 확인](../scenario-checks/design.md)은 평가 사용자의 일반 토큰과 웹 세션을 쓰도록 설계를 바꿨다(이 문서 DECISION2). 품질 실행기가 웹 세션을 얻는 방법은 시나리오 확인에서 정한다.

## 관련 계약

- [사용자 접근 철회 ADR](../../../adr/ADR-059-꺼진-사용자는-control-plane-이-요청마다-막고-웹이-세션을-끊는다.md)은 매 요청 인증과 웹 세션 종료를 정한다.
- [에이전트 품질 설계](../agent-quality/design.md#평가-전용-사용자)는 평가 사용자 준비와 숨기기를 정한다. [단일 채팅 설계](../../chat/single-chat-ui/design.md)는 기본 비서의 옛 대화를 이어 쓸 때의 평가 사용자 예외를 정한다.
- [구매 승인 경계 ADR](../../../adr/ADR-20261214-purchase-last-choice.md)은 구매를 사람이 승인하는 경계를 정하고 [구매 설계](../../connectors/purchase-flow/design.md)가 평가 사용자의 승인 거절을 연결한다.
- [사용자 브라우저 ADR](../../../../browser-image/docs/adr/ADR-20261007-user-browser.md)은 가족과 평가 사용자의 브라우저 동시 수를 따로 세는 결정을 기록한다.

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 평가 사용자의 구매와 금융 승인을 막는 자리 | 서버가 막는다. 승인 카드 승인, 판매처 고르기, 최종 결제 승인이 같은 판정으로 평가 사용자를 거절하고, 품질 실행기도 그 판정으로 카드를 건너뛴다. 거절과 취소는 막지 않는다 | 사용자 2026-12-10 | 평가 사용자 뒤에는 사람이 없어 "결제는 평가에서도 사람만 누른다"(스펙 DECISION15)를 지키려면 길마다 따로 막지 않고 한 판정으로 막아야 한다. 실행기만 막는 안은 운영 쪽 스크립트가 평가 사용자 토큰으로 승인 API 를 부르는 길이 남아 고르지 않았다 |
| DECISION2 | 시나리오 확인의 실행 한정 평가 세션 | 만들지 않고 일반 토큰과 웹 세션으로 합친다. 시나리오 확인 설계의 해당 서술을 같은 PR 에서 고친다 | 사용자 2026-12-10 | 좁은 세션이 지키던 "평가 사용자는 일반 API 를 못 쓴다" 는 전제가 스펙 DECISION1 로 없어졌고, 구현 전이라 버리는 비용이 없다. 남기면 같은 사용자에게 인증 분기가 둘이 된다 |
| DECISION3 | 컨테이너가 남은 `FAILED` 브라우저를 세는 몫 | 그 브라우저 주인 쪽 몫에 센다 | 작성자 | 남은 컨테이너가 쓰는 메모리는 주인의 브라우저 것이다. 평가 브라우저가 실패해 남았을 때 가족 몫을 줄이지 않고, 그 반대도 같다 |
| DECISION4 | 구매와 금융 카드의 범위 | 저장 위험도가 `PURCHASE` 나 `FINANCIAL` 인 승인 카드 전부와 판매처 고르기, 최종 결제 승인이다. 주문서 준비 같은 구매 앞 단계도 든다 | 작성자 | 코드가 구매와 금융을 위험도로 나누고(`ConnectorFinancialIntake.owns`), 판매처 단추는 주문서 채우기의 사람 승인이다. 결제 카드만 막으면 앞 단계가 사람 없이 승인된다. 지금 이 카드를 승인하는 묶음 문항은 없어 영향이 없다 |
| DECISION5 | 거절 단추 | 막지 않는다. 문항의 `reject` 와 정리의 거절은 지금처럼 누른다 | 작성자 | 거절은 결제나 금융 실행을 일으키지 않는다. 막으면 정리에서 보류 카드가 남아 다음 문항의 브라우저 호출이 막힐 수 있다 |
| DECISION6 | 평가 브라우저 몫의 상한 값 | 코드 상수 1 로 둔다. 설정 값을 더하지 않는다 | 작성자 | 스펙 DECISION13 이 한 대로 정했다. 운영 값으로 두면 스펙과 다른 값이 운영에서 정해질 수 있다 |
| DECISION7 | 웹 PR | 두지 않는다 | 작성자 | 웹은 로그인 때만 허용 판정을 묻고 그 뒤로는 세션 주소로 토큰을 만든다. 새 오류 코드는 평가 사용자만 받고 웹이 일반 오류로 보인다 |
