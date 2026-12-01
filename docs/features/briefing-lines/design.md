# 브리핑 줄 기술 설계

스펙은 [spec.md](spec.md), 지금 동작은 [기능 파일](../briefing-lines.md)이 갖는다.
줄을 받는 길과 선언 칸의 결정은 [ADR-20261130 / plugin-routines](../../adr/ADR-20261130-plugin-routines.md) 가 갖고, 이 기능이 바꾼 부분은 그 ADR 머리의 「브리핑 줄 개정」 이 갖는다.

## 지금 구조

| 무엇 | 지금(2026-12-01 main) |
| --- | --- |
| 브리핑 발화 | `task` 의 `BriefingTargets.start` 가 기본 비서와 판정 plugin 을 보고, 요청자가 주인인 켜진 전문 에이전트 가운데 `READY` 연결이 붙고 판정 plugin 이 있는 것의 code 를 모아 `ProactiveCheckService.startBriefing` 에 넘긴다. 없으면 `NO_CONNECTIONS` 로 건너뛴다 |
| 브리핑 입력과 지시 | `ProactiveCheckRun.briefingInput` 이 시작 문구, 지금 시각(Asia/Seoul), 맡길 수 있는 에이전트 code 를 넣는다. 지시는 고정 글 `ProactiveCheckInstructions.BRIEFING_RULES` 하나다 |
| 답 처리 | `ProactiveCheckResults.briefingAnswer` 가 비었거나 `[SILENT]` 면 `NOTHING_NEW`, 아니면 답 그대로 `FINDINGS` 다. `BriefingFinish` 가 `FINDINGS` 일 때 `MORNING_BRIEFING` 알림을 만든다 |
| 설정 | `BriefingController`(`GET`·`PUT /api/v1/briefing`)와 `BriefingSchedules` 가 켜짐과 시각만 다룬다. 화면은 `web/src/components/settings/briefing-settings.tsx` 다 |
| 실행 밖 도구 호출 | 대시보드 `POST /api/connectors/<id>/call` 이 `manifest["call_tools"]`(확인 도구와 선택지 도구)만 받는다. 시간 제한 10초, 대시보드 전체 동시 4개이고 넘치면 기다리지 않고 `unavailable` 이다(`connector_run.py`). backend 는 `HermesConnectorClient.callWithVault` 로 연결의 보관 파일(`ConnectorConnection.vaultOf`) 값을 써서 부른다(`ConnectorVerifier`) |
| 플러그인 선언 | 대시보드가 `assistant.json` 을 검사해 카탈로그로 내고 backend 는 `ConnectorCatalogDecoder` 로 `ConnectorManifest` 를 읽는다. 도구마다 화면용 `title`, `summary` 가 카탈로그에 있다 |
| 연결 행 | `connector_connection` 은 `(user_id, connector_id)` 가 유일하고 해제해도 행이 남는다([`data-schema.md`](../../../backend/docs/data-schema.md) 의 `connector_connection`) |
| 층 순서 | 아래에서 위로 `hermes` < `proactive` < `connector` < `task` 다(`TopLevelPackageOrder`). `task` 는 `connector` 와 `proactive` 를 바로 부를 수 있다 |

스펙을 쓸 때 대조한 사실 가운데 설계가 기대는 것이다.

- 플러그인마다 브리핑에 넣을지 정하는 설정은 없다. 비슷한 선례는 에이전트 상세의 「새 항목 살펴보기」(사건 감지) 스위치로, 에이전트에 붙은 연결마다 켜고 끈다(기본 꺼짐).
- 토스증권 플러그인은 보유 종목을 `get_holdings` 로 읽는다. 토스 API 의 보유 종목 개요(`HoldingsOverview`)는 연결한 계좌 하나(연결의 「계좌」 칸, 헤더 `X-Tossinvest-Account`)의 총 매입금액, 평가금액, 손익, 전일 대비 손익(`dailyProfitLoss`, 금액과 비율)을 주고, 합계 금액은 원화(`krw`, 늘 있음)와 달러(`usd`, 없을 수 있음)를 함께 준다. 종목마다(`HoldingsItem`) 이름, 통화(`KRW`·`USD`), 평가금액, 손익, 전일 대비 손익이 그 종목의 통화로 있다. 개요에는 기준 날짜 칸이 없다(`hermes/connectors/tossinvest/src/api-contract-generated.ts`, `account-tools.ts`).
- 토스증권 플러그인은 조건주문을 목록과 상세로 읽는다(`list_conditional_orders`, `get_conditional_order`, 승인 `none`). 조건주문 상세에는 발동 시각 칸이 없고, 발동으로 나간 주문 번호(`triggeredOrderId`)를 주문 상세(`get_order`)로 읽으면 주문 시각(`orderedAt`)과 체결 시각(`execution.filledAt`)이 나온다(같은 파일, `conditional-body.ts`).
- 브리핑 트리에서 웹 검색과 웹 페이지 읽기(`web_search`, `web_extract`)는 fos-ctx 의 안전 목록이라 막히지 않는다([`fos-ctx` README](../../../hermes/plugins/fos-ctx/README.md) 의 「도구 판정」). 다만 그 도구가 있으려면 실행하는 profile 에 `web` toolset 이 켜져 있어야 하고, 운영의 기본 비서와 토스증권 전문 에이전트에 켜져 있는지는 이 저장소에서 확인하지 못한다. 바깥 글을 읽은 날은 기본 대화의 기억이 제안 카드로 남는다([기억](../memory.md) 의 「바로 저장 판정」 조건 4).

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 대시보드가 `briefing.tool` 을 검사하고 `call` 허용 목록에 더한다. 발화마다 `BriefingTargets` 가 대상 연결의 줄 도구를 `call` 로 부르고, 결과를 검사해 `proactive` 의 브리핑 문맥(`BriefingContext`)으로 넘긴다. `ProactiveCheckRun` 이 입력의 「플러그인 브리핑 줄」 구역과 지시 줄을 더하고, 답이 비었거나 `[SILENT]` 면 참고 줄이 아닌 줄로 답을 만든다. 아래 「발화」, 「브리핑 입력과 지시」, 「답 처리」 |
| REQ2 | `connector_connection.briefing_enabled` 컬럼에 둔다. `GET /api/v1/briefing` 이 `READY` 연결 목록과 켜짐을 함께 주고, `PUT /api/v1/briefing/connectors/{connectorId}` 가 바꾼다. 꺼진 연결은 줄 도구를 부르지 않고, 입력의 「브리핑에서 보지 않는 서비스」 에 제목이 들어가며, 붙은 연결이 모두 꺼진 전문 에이전트는 맡길 곳에서 빠진다. 아래 「플러그인별 켜짐」, 「발화」 |
| REQ3 | 컬럼 기본값이 참이라 새 연결 행과 배포 전 행이 켜짐이다. 해제는 행을 지우지 않고 다시 연결은 같은 행을 다시 쓰므로 끈 값이 남는다 |
| REQ4 | 줄 받기의 모든 실패를 그 플러그인의 줄 없음으로 다루고 로그를 남긴다. 빈 줄 목록이면 입력과 지시가 지금과 같다. 아래 「줄 도구의 결과」, 「실패와 일관성」 |
| REQ5 | 꺼진 브리핑은 `PAUSED` 라 발화가 없고 `BriefingTargets` 가 불리지 않는다. 플러그인별 켜짐은 브리핑 줄과 다른 행에 있어 브리핑 켜짐과 따로 읽고 바꾼다 |
| REQ6 | 줄은 실행 객체(`ProactiveCheckRun`)가 쥐고 저장하지 않는다. 플러그인 하나의 줄 글자 수 합이 2,000자를 넘으면 그 플러그인의 줄을 버린다. 바깥 글 금지와 참고 줄의 기준 날짜 계약은 PR1 이 `hermes/connectors/README.md` 에 새로 두는 브리핑 선언 절이 갖는다 |
| REQ7 | 목록과 켜짐 쓰기는 요청자의 `user_id` 로만 찾고 바꾼다. 발화도 브리핑 줄 주인의 연결만 읽는다 |
| REQ8 | 토스증권 플러그인에 줄 도구 하나를 더하고 `briefing` 을 선언한다. 아래 「토스증권의 줄 도구와 안내(PR2)」. 대역에 오래전에 만든 조건주문이 방금 발동한 사례와 같은 시간대에 사람이 넣은 주문을 넣는다 |
| REQ9 | 플러그인이 `briefing.instruction` 으로 브리핑 안내 글을 선언하고, Control Plane 이 켜진 대상 플러그인의 안내를 그 플러그인 제목과 함께 입력에 넣는다. 토스증권은 이 안내로 보유 종목 뉴스를 찾아 요약하게 한다. Control Plane 코드와 지시에는 서비스 이름이 없다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| 대시보드 plugin(`hermes/plugins/dashboard-profile-api`) | `briefing` 선언 검사, 카탈로그 노출, `call_tools` 에 `briefing.tool` 더하기. 결과의 모양은 보지 않는다 |
| `hermes`(backend) | `ConnectorCatalogDecoder` 가 `briefing` 을 `ConnectorManifest` 의 새 칸 `briefing`(`tool`, `instruction`)으로 읽는다 |
| `connector`(backend) | `briefing_enabled` 컬럼과 그 조건부 쓰기, 사용자의 `READY` 연결과 `READY` 바인딩 에이전트 목록 읽기, 보관 파일과 단추 연결 토큰을 써서 줄 도구를 한 번 부르기(`ConnectorVerifier` 와 같은 자리 값 처리) |
| `task`(backend) | `BriefingTargets` 가 대상 연결을 고르고 줄 도구를 부르고 결과를 검사해 브리핑 문맥을 만든다. `BriefingController` 가 목록과 켜짐 API 를 낸다 |
| `proactive`(backend) | `BriefingContext` 타입, 기본 대화가 바쁜지의 읽기 확인(`startBriefing` 이 쓰는 대화와 자리 판정을 열지 않고 본다), 입력 구역과 지시 줄, 답이 비었을 때의 대체 답 |
| web | 「아침 브리핑」 화면의 플러그인 목록과 스위치 |
| 토스증권 플러그인(`hermes/connectors/tossinvest`, PR2) | 줄 도구, `briefing` 선언, 뉴스 안내 글 |

Control Plane 과 대시보드 plugin 은 서비스 이름을 갖지 않는다(rule-65). 선언 칸 이름과 뜻이 일반 플러그인 계약이다.
새 테이블은 없다. `connector_connection` 에 컬럼 하나를 더한다.
줄 검사를 대시보드가 아니라 backend 에 두는 까닭은 `call` 이 확인 도구와 선택지 도구에도 쓰는 범용 길이라 결과 모양을 모르기 때문이다. 카탈로그를 읽고 줄을 받는 쪽이 검사한다.

## 인터페이스와 데이터

### 브리핑 선언

`assistant.json` 의 `briefing` 객체다. `schema: 2` 플러그인만 받는다. `schema: 1` 은 도구 정책을 저절로 채우고 `schema: 3` 은 `assistant.json` 이 없다.

| 칸 | 뜻과 검사 |
| --- | --- |
| `tool` | 선택. 줄 도구 이름. `tools` 에 `READ`, 승인 `none` 으로 선언한 도구여야 한다. 대시보드가 부를 때 `tools/list` 의 `readOnlyHint: true` 도 본다(확인 도구와 같다). 인자는 없다 |
| `instruction` | 선택. 브리핑을 쓰는 모델에게 주는 그 플러그인의 브리핑 안내 글. 앞뒤 빈칸을 뺀 500자까지 |

둘 다 없거나 다른 칸이 있거나 검사에 어긋나면 `briefing` 만 빼고 경고 로그를 남긴다. 플러그인은 카탈로그에 남는다. 사용 사례(`use_cases`)와 같은 방식이다.
카탈로그는 선언이 있을 때만 `briefing: {tool?, instruction?}` 을 낸다. 옛 Control Plane 은 이 칸을 읽지 않으므로 배포 순서가 자유롭다(rule-66).
`instruction` 은 운영자가 설치한 플러그인이 정한 고정 글이다. 스킬 본문과 같은 신뢰라 `<external-data>` 로 감싸지 않는다. 사용자의 데이터와 바깥 글은 담지 못한다.

### 줄 도구의 결과

도구 결과는 `{"lines": [...]}` 다. 배열 항목은 둘 가운데 하나다.

| 항목 | 뜻 |
| --- | --- |
| 글 `"..."` | 참고 줄이 아닌 줄 |
| 객체 `{"text": "...", "reference": true}` | `reference` 가 참이면 참고 줄, 거짓이거나 없으면 참고 줄이 아닌 줄 |

글 항목을 그대로 받는 까닭은 [월말 지출 리뷰 설계](../spending-review/design.md) 의 AB7 이 이미 그 모양으로 요청됐고, 늘 넣는 줄은 표시가 없어야 하기 때문이다(spec DECISION21).

backend 가 다시 검사한다. 줄 수와 줄 길이의 상한은 없다(spec DECISION19).

| 규칙 | 값 |
| --- | --- |
| 줄 | 앞뒤 공백을 뗀 글. 빈 줄은 버린다. 줄 안의 줄바꿈은 빈칸 하나로 바꾼다 |
| 크기 상한 | 한 플러그인에서 남은 줄 글자 수의 합이 2,000자를 넘으면 그 플러그인의 줄을 모두 버리고 로그를 남긴다 |
| 모양이 틀림 | `lines` 가 없거나 배열이 아니거나, 항목이 글도 위 객체도 아니면 그 플러그인의 줄을 모두 버리고 로그를 남긴다 |
| 실패 | `call` 의 `ok: false`, 예외, 시간 초과, 동시 한도의 `unavailable` 은 그 플러그인의 줄 없음이다. 로그에 플러그인 id 와 까닭 낱말만 남기고 줄 글은 남기지 않는다 |

참고 줄은 스스로 기준 날짜를 적는다(spec DECISION23). 이 계약과 바깥 글 금지는 플러그인이 지킬 계약이라 [`hermes/connectors/README.md`](../../../hermes/connectors/README.md) 에 PR1 이 브리핑 선언 절을 새로 두고 적는다. Control Plane 은 내용을 검사하지 못한다.

### 플러그인별 켜짐

| 자리 | 값 |
| --- | --- |
| 컬럼 | `connector_connection.briefing_enabled BOOLEAN NOT NULL DEFAULT TRUE`. 버전은 PR1 의 계획이 예약한다. 칸 설명은 `backend/docs/data-schema.md` 의 `connector_connection` 에 PR1 이 더한다 |
| 쓰기 | 엔티티 저장이 아니라 `UPDATE connector_connection SET briefing_enabled = ? WHERE user_id = ? AND connector_id = ?` 하나다. 연결 확인과 해제가 같은 행을 엔티티로 저장해도 이 칸을 덮지 않게 엔티티의 넣기와 고치기에서 뺀다(rule-68, `event_watch_enabled` 와 같은 방식) |
| 조회 | `GET /api/v1/briefing` 응답에 `connectors` 를 더한다. 요청자의 `READY` 연결 가운데 카탈로그에 있는 플러그인마다 `{connectorId, title, lineSummary, enabled}` 이고 제목 순이다. `lineSummary` 는 `briefing.tool` 을 선언했을 때 그 도구의 `summary`, 아니면 null 이다. 카탈로그를 읽지 못하면 `connectors` 는 null 이고 켜짐과 시각은 그대로 준다 |
| 바꾸기 | `PUT /api/v1/briefing/connectors/{connectorId}` 본문 `{enabled}`. 요청자의 그 연결 행이 없으면 404 `CONNECTOR_NOT_FOUND` 다. 연결 상태는 보지 않는다. 응답은 `GET` 과 같은 모양이다 |

목록의 기준이 연결 상태 `READY` 하나인 까닭은 spec DECISION9 다. 어느 에이전트에도 붙지 않은 연결도 보이지만 브리핑이 보지 못한다(spec DECISION24).
브리핑이 꺼져 있어도 두 API 는 그대로 동작한다(spec REQ5). 기존 `PUT /api/v1/briefing` 의 본문은 바뀌지 않고 응답은 `GET` 과 같은 모양(`connectors` 포함)이다.

### 발화

`BriefingTargets.start` 의 순서다. 줄 도구 호출은 DB 트랜잭션 밖에서 한다. 지금처럼 시작 단계는 작업 줄 잠금을 쥐지 않는다.

| 단계 | 하는 일 |
| --- | --- |
| 1. 막는 까닭 | 기본 비서 없음(`AGENT_UNAVAILABLE`), 판정 plugin 없음(`BLOCKED`)은 지금 그대로다 |
| 2. 연결 읽기 | 요청자의 `READY` 연결마다 켜짐과, 그 연결이 `READY` 바인딩으로 붙은 에이전트 번호를 한 번에 읽는다 |
| 3. 맡길 곳 | 지금 규칙(요청자가 주인인 켜진 전문 에이전트, 판정 plugin 있음)에 「켜진 `READY` 연결이 `READY` 바인딩으로 하나 이상 붙었다」 를 더한다. 꺼진 연결만 붙은 에이전트는 빠진다 |
| 4. 대상 연결 | 켜진 `READY` 연결 가운데 3 의 맡길 곳이나 기본 비서에 `READY` 바인딩으로 붙은 것이다(spec DECISION24) |
| 5. 카탈로그 | 한 번 읽는다. 읽지 못하면 줄과 안내 없이 6 을 건너뛰고 로그를 남긴다 |
| 6. 줄과 안내 | 바쁜지 먼저 본다. 기본 대화에 도는 turn 이 있거나 사용자 자리가 없으면 줄 도구를 부르지 않고 발화를 `QUEUED` 로 둔다(지금 `USER_BUSY`, `CONVERSATION_BUSY` 와 같은 결과). 아니면 대상 연결마다 `briefing.tool` 이 있으면 줄 도구를 부른다. 플러그인마다 차례로 부른다. 대시보드의 동시 한도 4 를 한 사용자의 브리핑이 다 쓰지 않게 하려는 것이다. `instruction` 이 있으면 안내로 모은다. 사용자의 연결 화면 호출 제한(`ConnectorCallLimiter`)에는 세지 않는다. 같은 시각에 연결 화면을 쓰는 날 줄이 빠지지 않게 하려는 것이다 |
| 7. 건너뛰기 | 맡길 곳도, 참고 줄을 포함한 줄도 없으면 `NO_CONNECTIONS` 다(spec DECISION24). 모든 플러그인을 끈 사용자가 여기서 끝난다. 안내만 있고 맡길 곳과 줄이 없는 날(기본 비서에만 붙은 연결)도 건너뛴다 |
| 8. 시작 | `startBriefing(owner, primaryCode, delegates, context, beforeRun)` 에 `BriefingContext` 를 넘긴다 |

`BriefingContext` 는 `proactive` 의 값 타입이다. `task` 가 위층이라 `proactive` 에 둔다.

| 칸 | 뜻 |
| --- | --- |
| `lines` | 플러그인마다 `{title, agents, lines: [{text, reference}]}`. 줄이 없는 플러그인은 넣지 않는다 |
| `guides` | 플러그인마다 `{title, agents, instruction}`. `agents` 는 그 연결이 `READY` 바인딩으로 붙은 맡길 곳의 code 이고, 기본 비서에만 붙었으면 빈 목록이다 |
| `excluded` | 꺼진 `READY` 연결의 플러그인 제목. 카탈로그를 읽지 못했으면 제목 대신 플러그인 id 를 쓴다 |

줄 도구는 `ConnectorVerifier.vault` 와 같은 값으로 부른다. 보관 파일은 연결의 `vaultOf(connectionId)`, 사용자 브라우저를 쓰는 플러그인은 요청자의 호출 표식 주소, 단추 연결 플러그인은 본 자리 토큰(`oauth: current`)이다. 이 처리를 `connector` 의 한 메서드로 두고 `ConnectorVerifier` 와 같이 쓴다.
6 의 확인과 시작 사이에 바빠져 시작이 `USER_BUSY` 나 `CONVERSATION_BUSY` 로 미뤄지면 받은 줄을 버리고, 다음 시도가 줄을 다시 받는다. 발화기는 미뤄진 줄을 30초마다 다시 집으므로, 먼저 확인하지 않으면 바쁜 동안 줄 도구가 되풀이해 불리고 다른 사용자의 발화도 밀린다. 줄 도구는 읽기라 다시 불러도 해가 없고, 저장하지 않는다는 spec DECISION4 를 지킨다.

### 브리핑 입력과 지시

입력은 지금 글 뒤에 아래 구역을 더한다. 줄이 없고 안내와 꺼진 서비스도 없으면 입력과 지시가 지금과 같다(spec REQ4).

| 구역 | 넣을 때 | 모양 |
| --- | --- | --- |
| 어제 날짜 | 줄 구역이 있을 때 | `어제: YYYY-MM-DD (Asia/Seoul)` 한 줄. 참고 줄의 기준 날짜를 비교할 기준이다 |
| 맡길 수 있는 에이전트 code | 늘 | 지금 줄. 맡길 곳이 없으면 `없음` 이다 |
| 플러그인 브리핑 줄 | `lines` 가 있을 때 | 플러그인 제목과 그 서비스를 맡길 곳(`agents` 의 code, 비었으면 「기본 비서가 직접 읽는다」) 아래에 줄마다 한 줄. 참고 줄은 앞에 `[참고]` 를 붙인다. 구역 전체를 `<external-data>` 로 감싼다 |
| 플러그인 브리핑 안내 | `guides` 가 있을 때 | 플러그인 제목, 그 서비스를 맡길 곳(줄 구역과 같은 꼴), 안내 글 |
| 브리핑에서 보지 않는 서비스 | `excluded` 가 있을 때 | 제목을 쉼표로 잇는다 |

지시는 `BRIEFING_RULES` 뒤에 구역이 있을 때만 해당 줄을 더한다. 글은 `ProactiveCheckInstructions` 가 갖는다.

| 구역 | 더하는 지시 |
| --- | --- |
| 줄 | 「플러그인 브리핑 줄」 의 줄은 그 플러그인이 사용자의 데이터로 만든 소식이다. `[참고]` 가 없는 줄의 내용은 빠뜨리지 않고 답에 넣되 말은 다듬어도 된다. 그런 줄이 있으면 `[SILENT]` 로 답하지 않는다. `[참고]` 줄은 줄에 적힌 기준 날짜가 모두 어제보다 앞이면 직전 브리핑 뒤 바뀐 것이 없다고 보고 뺀다 |
| 안내 | 「플러그인 브리핑 안내」 는 그 플러그인의 서비스를 브리핑에서 다루는 방법이다. 안내대로 하되 읽기만 한다 |
| 꺼진 서비스 | 「브리핑에서 보지 않는 서비스」 는 사용자가 브리핑에서 뺀 서비스다. 읽지도 맡기지도 않고, 맡긴 에이전트에게도 그 서비스는 읽지 말라고 적는다 |

기준 날짜 지시는 Control Plane 의 공통 지시라 PR1 이 넣는다(spec REQ1). 플러그인마다 다시 적지 않는다.
여러 서비스가 붙은 에이전트가 꺼진 서비스를 읽지 않는 것은 이 지시의 준수를 믿는다(spec DECISION17). 꺼진 연결만 붙은 에이전트는 지시가 아니라 코드가 막는다. 아래 「맡기기 대상」 이다.

### 맡기기 대상

브리핑 트리의 맡길 곳은 발화의 3 단계 목록 하나다. 모델이 보는 목록과 실행 단계의 판정이 같은 기준을 쓴다.

| 자리 | 바뀌는 것 |
| --- | --- |
| 지시문의 맡길 수 있는 에이전트 구역 | 지금은 브리핑 turn 에도 보통 대화와 같은 전체 목록(`ChatTurnRunner` 의 `delegationTargets.appendTo`)이 들어간다. 브리핑이면 그 구역을 3 단계의 맡길 곳만으로 거른다. `CheckTurn` 이 맡길 곳 code 를 내고 `ChatTurnRunner` 가 그 목록으로 거른다 |
| 실행 단계의 판정 | `ProactiveCheckGuard.briefingDelegateAllowed` 에 「대상 에이전트에 켜진 `READY` 연결이 `READY` 바인딩으로 하나 이상 붙었다」 를 더한다. `proactive` 가 `connector` 보다 아래라 `proactive` 에 port(`BriefingDelegateConnections`)를 두고 `connector` 가 구현한다. `user` 의 `FirstSignInListener` 를 위층이 구현한 것과 같은 방식이다 |

판정은 맡길 때의 켜짐을 읽는다. 브리핑 도중 끈 서비스의 에이전트는 그때부터 맡기지 못하고, 도중 켠 서비스의 에이전트는 목록에 없어 모델이 고르지 않는다. 시작할 때 읽은 설정을 쓴다는 spec DECISION14 와 어긋나는 쪽이 늘 「덜 보는」 쪽이라 받아들인다.

### 답 처리

`ProactiveCheckResults.briefingAnswer` 가 문맥의 줄을 받는다.

| 답 | 결과 |
| --- | --- |
| 비었거나 `[SILENT]` 이고 참고 줄이 아닌 줄이 있다 | 그 줄마다 `<플러그인 제목>: <줄>` 로 쓰고 줄바꿈으로 이어 답으로 쓴다. 인사와 머리말은 없다(spec DECISION27). `FINDINGS` 라 지금처럼 기본 대화의 답 하나와 `MORNING_BRIEFING` 한 건이 생긴다 |
| 비었거나 `[SILENT]` 이고 참고 줄만 있거나 줄이 없다 | 지금처럼 `NOTHING_NEW` 다. 대화와 푸시가 없다 |
| 답이 있다 | 답 그대로다. 줄을 덧붙이지 않는다(spec DECISION19) |

대체 답은 Control Plane 이 줄로 만든 글이다. 줄은 `<external-data>` 로 감싸 모델에 준 글이지만 답으로는 사람에게 보이는 글이라 감싸지 않는다. 알림의 제목과 본문은 지금처럼 정한 글이라 줄이 잠금 화면에 보이지 않는다.

### 화면

설정의 「아침 브리핑」 화면에 「브리핑에 넣을 서비스」 소절을 더한다.

| 상태 | 보이는 것 |
| --- | --- |
| 목록이 있다 | 플러그인마다 제목과 스위치. `lineSummary` 가 있으면 제목 아래에 그 요약 |
| 목록이 비었다 | 「연결한 서비스가 없어요」 한 줄과 외부 서비스 연결 화면으로 가는 링크 |
| `connectors` 가 null | 「서비스 목록을 읽지 못했어요」 한 줄. 켜짐과 시각은 그대로 바꿀 수 있다 |

스위치는 누를 때마다 `PUT` 하나를 보내고, 응답이 오기 전에는 그 스위치만 막는다. 실패하면 되돌리고 오류 한 줄을 보인다. 켜짐과 시각의 「저장」 단추와 따로 저장된다.
화면은 스위치 응답에서는 그 요청의 플러그인 한 줄의 켜짐만, 「저장」 응답에서는 켜짐과 시각만 고친다. 목록 전체는 처음 읽을 때(`GET`)만 바꾼다. 서로 다른 스위치의 응답이 역순으로 와도 앞 응답이 뒤 스위치의 값을 되돌리지 않고, 저장하지 않은 시각 입력을 스위치 응답이 덮지 않으며, 시각 저장이 목록을 지우지 않게 하려는 것이다(rule-69). 같은 스위치는 응답 전까지 막혀 있어 그 스위치의 응답은 차례가 바뀌지 않는다.

### 토스증권의 줄 도구와 안내(PR2)

spec DECISION15 가 기술 설계에 맡긴 값이다.

| 무엇 | 정한 값 |
| --- | --- |
| 도구 | `get_briefing_lines`. `READ`, 승인 `none`, 인자 없음. 화면용 `title` 과 `summary`(「총 평가금액과 어제 대비 손익, 많이 오르내린 종목, 어제 발동한 조건주문을 브리핑에 한 줄씩 보여 줘요」 꼴) |
| 자산 줄 | 보유 종목이 있으면 참고 줄 하나. 총 평가금액(원화), 어제 대비 손익의 금액(원화)과 비율, 많이 오르내린 종목, 시장마다의 기준 거래일 |
| 많이 오르내린 종목 | 종목의 전일 대비 비율(`dailyProfitLoss.rate`)의 절댓값이 큰 순으로 3종목까지. 비율이 0 인 종목은 뺀다. 종목은 그 종목 통화의 금액과 비율로 쓴다. 금액은 보유분 전체의 전일 대비 손익(`HoldingsItem.dailyProfitLoss.amount`)이다 |
| 기준 거래일 | 보유 종목이 있는 시장(국내, 미국)마다 그 시장의 장 운영 일정(`getKrMarketCalendar`, `getUsMarketCalendar`)으로 구한다. 오늘이 거래일이고 정규장이 이미 끝났으면 오늘, 아니면 `previousBusinessDay` 다. 일정을 읽지 못하면 그 시장의 기준 거래일 없이 「기준 거래일 모름」 을 쓴다. 모델은 날짜가 없으면 뺄지 스스로 고른다 |
| 조건주문 줄 | 발동 시각으로 후보를 찾는다. 먼저 주문 목록(`getOrders`)을 `OPEN` 과 `CLOSED` 로 각각 어제와 오늘(Asia/Seoul) 날짜 범위로 읽고, 주문 시각(`orderedAt`)이 도구가 불린 시각부터 거꾸로 24시간 안인 주문을 모은다. 없으면 조건주문은 읽지 않는다. 있으면 조건주문 목록을 `OPEN` 과 `CLOSED` 로 읽어 조건(`first`, `second`)의 `triggeredOrderId` 가 모은 주문과 같은 것을 찾는다. 모은 주문을 모두 맞추면 멈추고, 아니면 쪽마다 100건씩 상한까지 읽는다. 맞춘 주문마다 참고 줄이 아닌 줄 하나. 종목 이름(보유 종목에 있으면 그 이름, 없으면 종목 조회 API), 매수·매도, 체결 여부(`execution.filledAt` 이 있으면 체결, 없으면 「아직 체결되지 않음」). 맞추지 못한 주문은 사람이 넣은 주문으로 보고 줄을 내지 않는다 |
| 빈 결과 | 보유 종목도 발동한 조건주문도 없으면 `{"lines": []}` |
| 넣지 않는 것 | 계좌번호, 뉴스 글, 종목 코드 밖의 바깥 글 |
| 문구 예 | `총 평가금액 1,234만 원, 어제 대비 +12만 원(+1.0%). 많이 오르내린 종목: 삼성전자 +3.2%(+2,100원), Apple -2.1%(-4.10달러). 기준 거래일: 국내 2026-11-30, 미국 2026-11-28` |
| 안내 글(`briefing.instruction`) | 「이 서비스가 붙은 에이전트에게 연결한 계좌의 보유 종목 전체를 읽게 맡기고, 직전 24시간 안에 나온 보유 종목 뉴스 가운데 눈여겨볼 것만 웹 검색으로 찾아 한두 줄로 요약해 넣는다. 웹 검색 도구가 없거나 눈여겨볼 뉴스가 없으면 넣지 않는다」 꼴. 500자 안 |

뉴스 안내를 플러그인 스킬이 아니라 선언에 두는 까닭은 spec DECISION16 이 짚은 대로, 브리핑이 그날 토스증권 에이전트에게 맡기지 않으면 스킬이 읽히지 않기 때문이다. 선언의 안내는 켜진 대상 플러그인이면 맡기기와 상관없이 입력에 들어간다.
보유 종목 목록은 줄이나 입력으로 주지 않고 맡긴 에이전트가 `get_holdings` 로 읽는다(spec DECISION26). 바깥 글인 뉴스는 실행 안의 `web_search`, `web_extract` 로만 읽는다. 두 도구는 fos-ctx 판정의 안전 목록이라 브리핑 트리에서 막히지 않는다.
토스 API 호출 수는 자산 1회, 시장 일정 최대 2회, 주문 목록 2회 이상(24시간 안 주문이 100건을 넘으면 쪽을 더 읽는다), 24시간 안 주문이 있을 때만 조건주문 목록 최대 6회(`OPEN`, `CLOSED` 각 3쪽, 300건), 종목 조회 최대 1회(이름을 모르는 종목을 한 번에)다. 도구 하나의 10초 안에 끝나게 상한을 둔다. 주문 상세는 읽지 않는다. 주문 목록이 주문 시각과 체결을 함께 준다.
오래전에 만든 조건주문이 방금 발동해도 주문 쪽에서 찾으므로 빠지지 않는다. 빠지는 경우는 `CLOSED` 조건주문 이력이 300건을 넘고 그 조건주문이 목록의 앞 300건에 없을 때뿐이다. 목록의 순서(최근 바뀐 순인지)를 PR2 가 공식 문서와 토스 대역으로 확인해 적고, 오래전에 만든 조건주문이 방금 발동한 사례와 사람이 넣은 주문이 섞인 사례를 대역 테스트에 넣는다.
미국 장 일정을 날짜 없이 부를 때 `today` 가 미국 날짜인지 PR2 가 토스 대역 테스트에서 고정한다. 07시(Asia/Seoul)에는 두 나라 날짜가 달라 기준 거래일이 하루 틀릴 수 있다. 플러그인의 속도 제한(`rate-limit.ts`) 안에서 돈다.

## 실패와 일관성

- **배포 순서.** 대시보드 plugin 과 Control Plane 은 어느 쪽이 먼저여도 된다. 옛 대시보드는 `briefing` 을 내지 않아 줄이 없고, 옛 Control Plane 은 그 칸을 읽지 않는다. 마이그레이션은 기본값이 있는 컬럼 추가라 옛 코드와 함께 돈다. PR2 의 토스 선언은 PR1 의 대시보드가 배포된 뒤 받는다. 그 전 대시보드는 `assistant.json` 의 최상위 칸 집합을 검사하지 않아(`connector_manifest.py`) `briefing` 선언을 무시한다. backend `ConnectorCatalogDecoder` 도 모르는 칸을 무시한다
- **동시 한도.** 대시보드의 `call` 동시 한도 4 는 확인 도구, 선택지, 줄 도구가 함께 쓴다. 차 있으면 그날 그 플러그인의 줄이 빠진다. 같은 시각의 브리핑은 발화기가 차례로 여므로 한 번에 한 사용자의 줄 도구만 돈다
- **느린 줄 도구.** 플러그인 하나에 10초까지 기다린다. 대상 플러그인이 여럿이면 그만큼 시작이 늦고, 그 사이 뒤의 발화도 밀린다. 월말 지출 리뷰 설계의 「브리핑 줄 도구가 느리다」 와 같은 판단으로 받아들인다
- **설정을 바꾸는 중의 브리핑.** 시작할 때 읽은 켜짐을 그 브리핑 끝까지 쓴다(spec DECISION14). 켜짐 쓰기는 한 행의 조건부 update 라 다른 쓰기와 겹쳐도 그 칸만 바뀐다
- **카탈로그를 읽지 못한 날.** 줄과 안내가 없고, 꺼진 서비스는 제목 대신 플러그인 id 로 알린다. 모델이 id 로 서비스를 알아보지 못하면 그날 섞인 에이전트가 꺼진 서비스를 읽을 수 있다. 하루짜리 장애라 받아들인다
- **꺼진 서비스와 맡기기 판정.** 꺼진 연결만 붙은 에이전트는 목록에서도 빠지고 판정도 거절한다(위 「맡기기 대상」). 켜진 서비스와 꺼진 서비스가 함께 붙은 에이전트는 둘 다 지나가고 지시의 준수를 믿는다(spec DECISION17)
- **카탈로그에서 빠진 플러그인.** 목록에 보이지 않고 줄 도구도 부르지 않는다. 행의 켜짐 값은 남아 다시 들어오면 그대로다
- **서버 재시작.** 줄은 실행 객체에만 있어 도는 브리핑이 재시작으로 끊기면 지금 복구 규칙대로 알림 줄 하나로 끝난다. 줄은 다시 보내지 않는다
- **Hermes session.** 브리핑 입력은 다른 turn 처럼 Hermes 의 그 대화 session 에 남는다. Control Plane 테이블에는 남지 않는다(spec REQ6 의 「브리핑 답 밖의 테이블」)

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | 대시보드 단위 테스트로 `briefing` 검사(도구 정책, `schema`, 길이, 다른 칸), 카탈로그 노출, `call` 이 `briefing.tool` 을 받는 것을 본다. backend 통합 테스트(H2, 가짜 카탈로그, 가짜 `call`, 가짜 Hermes)로 줄 도구 호출 한 번, 입력의 `<external-data>` 안 줄과 `[참고]` 표시, 지시의 세 문장(빠뜨리지 않기, `[SILENT]` 금지, 기준 날짜로 빼기), `[SILENT]` 때 제목 붙은 대체 답과 알림 한 건, 맡길 곳 없이 줄만 있는 브리핑, 참고 줄만 있을 때 무소식, 고쳐 쓴 답에 덧붙이지 않음을 본다. 결과 검사 규칙은 단위 테스트다 |
| REQ2 | 웹 브라우저 테스트로 연결 셋의 목록, 스위치, 요약 줄과, 서로 다른 두 스위치의 응답을 역순으로 받아도 두 값이 모두 남는 것을 본다. backend 통합 테스트로 끈 플러그인의 호출 0회, 입력의 꺼진 서비스 구역, 맡길 곳에서 빠지는 에이전트, 모두 끈 사용자의 `NO_CONNECTIONS`, 다시 켠 뒤의 호출을 본다. API 테스트로 `GET` 의 목록 기준과 `PUT` 의 404 를 본다. 꺼진 연결만 붙은 에이전트로 맡기는 요청이 판정에서 거절되고 지시문의 맡길 곳 목록에 없는 것도 본다 |
| REQ3 | backend 통합 테스트로 새 연결의 켜짐, 끈 뒤 해제와 다시 연결의 꺼짐을 본다. 마이그레이션 뒤 기존 행의 켜짐은 마이그레이션 테스트와 CI 의 `backend-mysql` 이 본다 |
| REQ4 | backend 통합 테스트로 빈 목록이면 입력과 지시가 지금 글과 같은 것, 실패·시간 초과·모양 틀림의 로그와 다른 플러그인 줄의 유지를 본다 |
| REQ5 | backend 통합 테스트로 `PAUSED` 브리핑의 호출 0회와 대화·푸시 없음, 꺼진 채 바꾼 켜짐이 다시 켠 뒤 쓰이는 것을 본다 |
| REQ6 | README 의 계약 문장은 문서 리뷰가 본다. backend 통합 테스트로 브리핑 뒤 줄 글이 브리핑 답 밖의 테이블(살펴보기, 알림, 실행 기록)에 없는 것과 2,000자 상한을 본다 |
| REQ7 | API 테스트로 다른 사용자의 연결 번호로 바꾸지 못하는 것, 통합 테스트로 같은 그룹의 다른 사용자가 끈 값이 내 브리핑에 쓰이지 않는 것을 본다 |
| REQ8 | 토스증권 플러그인 테스트(토스 대역)로 spec REQ8 의 인수 조건을 본다. 선언 검사는 `test_connectors_contract.py` 다 |
| REQ9 | backend 통합 테스트로 켜진 플러그인의 안내가 입력에 있고 끄면 없는 것을 본다. Control Plane 코드와 지시에 서비스 이름이 없는 것은 `test/repo/connector-neutral.test.ts` 가 본다. 첫 실제 확인은 배포 뒤 사람 계정의 왕복이다(spec 「요구사항과 인수 조건」) |

브리핑은 사람이 묻지 않은 turn 이라 기능 묶음 문항이 타지 않는다. 배포 뒤 사람 계정으로 한 번 왕복시켜 보는 까닭은 PR 본문에 적는다. 확인 방법은 `fos-home-infra` 가 갖는다.

## PR 나눔

spec 의 「범위」 두 PR 그대로다(spec DECISION22). 둘 다 이 설계를 쓴다.
PR1 은 운영 코드가 대시보드(선언 검사), backend(컬럼, API, 발화, 입력, 답), web(소절 하나)에 걸친다. 크기 검사의 경계 후보가 상한을 넘기면 backend 의 API 와 화면을 뒤로 빼지 않는다. 화면 없이 서버만 나가면 끄는 길이 없이 줄이 들어가기 때문이다(spec DECISION22). 그때는 대시보드 선언 검사를 앞 PR 로 뗀다.

## 월말 지출 리뷰와의 겹침과 순서

[월말 지출 리뷰](../spending-review/spec.md) 는 스펙과 설계만 머지했고 구현하지 않았다.

| 그 설계의 조각 | 이 기능과의 관계 |
| --- | --- |
| F1b(브리핑 줄 선언과 꼭 넣을 줄) | 이 기능의 PR1 이 대신한다. 줄 수와 길이 검사, 답 끝 덧붙이기는 없어지고 2,000자 상한과 참고 줄 표시가 생긴다 |
| AB7(가계부 줄 도구), AB8 의 `briefing` 선언 | fos-accountbook 의 일이라 그대로 남는다. 결과 모양은 지금 요청(`{"lines": ["..."]}`)이 이 기능의 참고 줄이 아닌 줄과 같아 바꿀 것이 없다. 「플러그인당 3줄과 줄당 200자」 만 2,000자 상한으로 바뀐다 |
| F1a(정기 작업), F1c(앞 카드 닫기), A1, A2 | 이 기능과 겹치지 않는다 |

순서는 PR1 이 먼저다. 그 뒤 브리핑 줄을 처음 쓰는 플러그인은 이 기능의 PR2(토스증권)와 fos-accountbook 의 A2 가운데 먼저 배포되는 쪽이다. A2 는 A1 배포를 기다리므로 보통은 PR2 가 먼저다.
월말 지출 리뷰를 보드에 다시 올릴지는 이 설계가 정하지 않는다.

## 다른 문서의 결정 변경

스펙의 결정에 따라 바뀌는 문서다. 계획과 결정 문서(다른 스펙과 설계, ADR)는 이 설계 PR 이 고쳤고, 지금 동작 문서([먼저 살펴보기](../proactive.md), `hermes/connectors/README.md`)는 PR1 이 고친다.

| 문서 | 바꿀 내용 | 근거 |
| --- | --- | --- |
| [월말 지출 리뷰 스펙](../spending-review/spec.md) 의 DECISION21, REQ5 | 80% 줄은 사용자가 「아침 브리핑」 화면에서 가계부를 켜 둔 동안만 들어간다. 줄을 글자 그대로 넣지 않고 모델이 말을 다듬을 수 있다. 80% 줄은 참고 줄로 표시하지 않으므로 다른 고를 것이 없어도 줄 하나로 답과 푸시가 생기는 것은 그대로다 | 사용자 2026-12-01(spec DECISION18, DECISION19), 작성자(spec DECISION21) |
| [월말 지출 리뷰 설계](../spending-review/design.md) 의 「브리핑 줄 선언」 의 줄 수·줄 길이 규칙, 「브리핑의 꼭 넣을 줄」 의 덧붙이기, 「요구사항 연결」 의 REQ5, 「실패와 일관성」 의 덧붙이기 줄, 「검증 전략」 의 REQ5, 「PR 나눔」 의 F1b, AB7 의 「플러그인당 3줄과 줄당 200자」, 결정 DECISION5 와 DECISION7 | 줄 수와 길이 검사, 답 끝 덧붙이기를 없애고 플러그인당 2,000자 상한 하나를 둔다. 결과에 참고 줄 표시를 더한다. F1b 는 이 기능의 PR1 이 대신한다 | 사용자 2026-12-01(spec DECISION19), 작성자(spec DECISION21), 사용자 2026-12-01(spec DECISION22) |
| [ADR-20261130 / plugin-routines](../../adr/ADR-20261130-plugin-routines.md) 의 결정 가운데 줄을 답에 꼭 넣고 빠뜨리면 덧붙인다는 줄, 「감당할 것」 의 줄 수·길이 제한과 덧붙이기, 「확인 방법」 의 덧붙이기 | 답이 `[SILENT]` 일 때만 참고 줄이 아닌 줄을 답으로 쓰고, 덧붙이기는 없앤다. 사용자가 끈 플러그인은 부르지 않는다 | 사용자 2026-12-01(spec DECISION17, DECISION19), 작성자(spec DECISION21) |
| [ADR-20261130 / morning-briefing](../../adr/ADR-20261130-morning-briefing.md) 의 결정 가운데 무엇을 넣을지 모델이 고른다는 줄, 머리의 「꼭 넣을 줄 예외」(참고 줄은 답과 푸시를 만들지 않는다), [기본 대화 하나 스펙](../single-chat-ui/spec.md) 의 DECISION14 | 사용자가 끈 플러그인은 브리핑이 보지 않는다. 켜 둔 서비스 안에서는 지금처럼 모델이 고른다 | 사용자 2026-12-01(spec DECISION17) |

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 꼭 넣을 줄의 덧붙이기를 없애고 참고 줄과 플러그인별 켜짐을 더한다(spec DECISION17, DECISION19, DECISION21) | domain-policy | 새 ADR 을 만들지 않는다. [ADR-20261130 / plugin-routines](../../adr/ADR-20261130-plugin-routines.md) 와 [ADR-20261130 / morning-briefing](../../adr/ADR-20261130-morning-briefing.md) 머리에 개정 줄을 달았다 | 이 설계와 [먼저 살펴보기](../proactive.md) 의 「아침 브리핑」(PR1 이 고친다) |
| 브리핑 안내 선언(DECISION2) | architecture | 새 ADR 을 만들지 않는다. 플러그인 선언으로 브리핑에 넣을 것을 주는 같은 경계의 칸 하나라 plugin-routines 의 개정 줄에 함께 적었다 | 이 설계의 「브리핑 선언」, PR1 뒤 `hermes/connectors/README.md` |
| 나머지 | 해당 없음 | 기존 관례(사건 감지의 연결 컬럼과 조건부 쓰기, 사용 사례 선언 검사, `ConnectorVerifier` 의 보관 파일 호출)를 따르는 내부 선택이다 | 이 설계 |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 플러그인별 켜짐을 두는 곳 | `connector_connection.briefing_enabled`, 기본 참 | 작성자 | 사용자와 플러그인마다 하나라 연결 행의 값이다. 해제해도 행이 남아 끈 값이 남고(spec DECISION10), 기본값이 새 연결과 배포 전 연결을 켬으로 둔다(spec REQ3). 새 테이블이 없다 |
| DECISION2 | 뉴스 지시를 두는 곳(spec DECISION16) | 플러그인 선언 `briefing.instruction`. Control Plane 이 켜진 대상 플러그인의 안내를 입력에 넣는다 | 작성자 | 스킬에 두면 맡기지 않은 날 닿지 않는다. 선언은 Control Plane 이 서비스를 모른 채 다룬다(rule-65). 사용 사례 선언처럼 플러그인이 주는 고정 글이다 |
| DECISION3 | 참고 줄 표시의 모양(spec DECISION21) | `lines` 항목을 글 또는 `{text, reference}` 객체로 받는다. 글은 참고 줄이 아니다 | 작성자 | 이미 요청한 가계부 줄 도구(AB7)의 모양을 바꾸지 않고, 늘 넣는 줄은 표시가 없어 지금 규칙 그대로다 |
| DECISION4 | 줄 검사의 자리 | backend 가 결과를 검사한다. 대시보드는 `call` 허용만 더한다 | 작성자 | `call` 은 결과 모양을 모르는 범용 길이고, 카탈로그와 문맥을 가진 쪽이 줄을 쓴다 |
| DECISION5 | 2,000자의 셈 | 한 플러그인에서 빈 줄을 버린 뒤 남은 줄 글자 수의 합 | 작성자 | 줄 수와 줄 길이는 코드가 정하지 않는다(spec DECISION19). 합 하나로 입력 크기만 막는다 |
| DECISION6 | 줄 도구를 부르는 차례 | 대상 플러그인마다 차례로 부른다 | 작성자 | 대시보드의 동시 한도 4 를 한 브리핑이 다 쓰면 다른 사용자의 연결 확인이 `unavailable` 이 된다 |
| DECISION7 | 시작이 미뤄질 때의 줄 | 줄 도구를 부르기 전에 바쁜지 본다. 확인 뒤 바빠져 미뤄지면 받은 줄을 버리고 다음 시도가 다시 받는다 | 작성자 | 저장하지 않는다(spec DECISION4). 미뤄진 발화는 30초마다 다시 집혀, 먼저 보지 않으면 바쁜 동안 줄 도구가 되풀이해 불린다 |
| DECISION8 | 입력과 지시를 늘리는 조건 | 구역이 있을 때만 그 구역과 지시 줄을 더한다. 어제 날짜는 줄 구역이 있을 때만 넣는다 | 작성자 | 줄이 없으면 지금 브리핑과 같아야 한다(spec REQ4). 어제 날짜는 기준 날짜 비교의 기준이라 모델이 계산하지 않게 준다 |
| DECISION9 | 꺼진 서비스를 지키는 자리 | 줄 도구를 부르지 않고, 입력에 제목을 주고, 꺼진 연결만 붙은 에이전트를 지시문의 맡길 곳 목록과 실행 단계의 맡기기 판정에서 함께 뺀다. 섞인 에이전트는 지시로 막는다 | 작성자 | spec DECISION17 이 모델에 맡긴 범위는 섞인 에이전트뿐이다. 목록에서만 빼면 지시문의 전체 목록과 판정이 그 에이전트를 여전히 허용한다(독립 verify 지적) |
| DECISION10 | 켜짐 API 의 모양 | `GET /api/v1/briefing` 에 `connectors` 를 더하고 플러그인마다 `PUT /api/v1/briefing/connectors/{connectorId}` | 작성자 | 화면이 한 번에 읽고, 스위치마다 한 행만 바꿔 다른 스위치와 시각 저장을 덮지 않는다 |
| DECISION11 | 토스 「많이 오르내린」 기준과 기준 거래일(spec DECISION15) | 전일 대비 비율 절댓값이 큰 3종목, 시장마다 장 일정으로 정규장이 끝난 가장 최근 거래일 | 작성자 | 문턱 값 없이 순위만 두어 모델이 줄을 다듬는다. 시장 일정 도구가 이미 있다 |
| DECISION12 | 줄과 안내에 맡길 곳을 붙이기 | 플러그인마다 그 연결이 붙은 맡길 곳의 code 를 함께 준다 | 작성자 | 지금 입력에는 어느 에이전트에 어느 서비스가 붙었는지 없어, 안내의 「이 서비스가 붙은 에이전트에게 맡긴다」 를 모델이 code 이름으로 맞혀야 한다. 바인딩 값이라 서비스 이름을 코드에 두지 않는다 |
| DECISION13 | 토스 조건주문을 찾는 길 | 24시간 안의 주문을 주문 목록에서 먼저 모으고, 조건주문 목록에서 그 주문을 낸 조건을 찾는다. 조건주문 목록은 쪽마다 100건, 상태마다 3쪽까지다 | 작성자 | 조건주문 목록에는 발동 시각이 없고 `createdAt` 만 있어 만든 순으로 상한을 두면 오래전에 만든 조건주문이 방금 발동한 것을 놓친다. 주문 목록은 날짜 범위를 받고 주문 시각과 체결을 함께 준다(독립 verify 지적) |
