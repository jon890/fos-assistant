# Phase 01. 토스증권 브리핑 줄 도구와 뉴스 안내

**Execution profile**: standard

## 목표

토스증권 플러그인이 아침 브리핑에 자산 변동 참고 줄과 조건주문 발동 줄을 내고, 보유 종목 뉴스를 찾아 요약하라는 안내를 선언한다.

**범위 외**: Control Plane 과 대시보드의 공통 장치(PR1 에서 머지됨). 배포 뒤 사람 계정 왕복 확인(코디네이터).

## 컨텍스트

**요구사항**: REQ8, REQ9

**근거 문서**: `docs/features/proactive/briefing-lines/spec.md`, `docs/features/proactive/briefing-lines/design.md` 의 "토스증권의 줄 도구와 안내(PR2)", `hermes/connectors/README.md` 의 "브리핑 선언"

- 도구 등록은 `hermes/connectors/tossinvest/src/tool-registration.ts` 의 `RegisterTool` 과 `assistant.json` 의 도구 설명을 쓴다. 새 도구는 `server.ts` 에 등록한다.
- 토스 요청은 `Tossinvest.request` 가 속도 제한 큐(`rate-limit.ts`)를 거친다. 시각은 `clock.now()` 로 읽어 테스트가 `spyOn` 으로 고정한다.
- 대역은 `tests/support.ts` 의 `FakeToss` 다.

## 의도 메모

- 합계 `Price.krw` 는 국내 종목만의 합이다(공식 OpenAPI 의 `Price` 설명). 원화 총액은 `usd` 를 `GET /api/v1/exchange-rate`(USD→KRW 매매기준율 `midRate`)로 바꿔 더한다. 환율을 읽지 못하면 통화별 금액을 따로 쓴다. 설계의 "지금 구조" 와 PR2 표를 같은 커밋에서 고친다.
- 미국 장 일정은 날짜 없이 부르지 않고 미국 동부 현지 날짜를 넘긴다. 공식 `date` 인자가 미국 현지 날짜이고, 생략할 때의 기본 날짜는 공식 문서가 정하지 않았다. 국내는 Asia/Seoul 날짜를 넘긴다.
- 조건주문 목록의 정렬 순서는 공식 문서(OpenAPI 1.2.24)에 없다. 순서에 기대지 않고 7초 예산으로 멈춘다.
- 시장 일정, 환율, 종목 이름 조회가 실패하면 그 부분만 대신 쓰고, 보유 종목과 주문 목록 조회가 실패하면 도구가 실패한다(backend 가 그 플러그인 줄 없이 브리핑한다).
- 시간 예산(`BRIEFING_BUDGET`)은 진행 중인 요청에도 건다(`rate-limit.ts` 의 `withDeadline`). 다음 쪽만 막으면 예산 직전에 시작한 느린 요청 때문에 대시보드의 10초를 넘겨 줄을 모두 잃는다(critic 지적).
- 전체 비율은 개요의 `dailyProfitLoss.rate`(원화 환산 기준) 그대로 쓴다. 주문 목록의 `OPEN` 은 쪽 없이 전량이고, `CLOSED` 는 쪽마다 100건을 예산 안에서 다음 쪽까지 읽는다.
- 체결되지 않은 발동 주문은 상태로 문구를 나눈다. `CANCELED`, `REJECTED` 는 "체결되지 않고 끝남", 그 밖은 "아직 체결되지 않음" 이다.
- 발동 뒤 취소된 조건주문이 목록에 나오는지는 공식 문서로 확인하지 못했다. 나오지 않으면 그 주문은 사람이 넣은 주문으로 보여 줄이 빠진다. PR 본문의 남은 범위에 적는다.

## 작업 항목

### 1. `hermes/connectors/tossinvest/src/briefing-tools.ts` 신규

`registerBriefingTools(register, client)` 가 인자 없는 `get_briefing_lines` 를 등록한다. 결과는 `{"lines": [...]}` 다.
- 자산 줄: 보유 종목이 있으면 `{text, reference: true}` 하나. 총 평가금액(원), 어제 대비 손익 금액(원)과 비율, 전일 대비 비율 절댓값 상위 3종목(비율 0 제외, 그 종목 통화), 시장마다 기준 거래일.
- 조건주문 줄: 주문 목록(OPEN, CLOSED 쪽마다 100건, 어제부터 오늘)에서 24시간 안 주문을 모으고, 조건주문 목록(OPEN, CLOSED 쪽마다 100건)의 `first`/`second.triggeredOrderId` 와 맞춘다. 불린 뒤 7초가 지나면 다음 쪽을 읽지 않고, 맞추지 못한 주문은 "조건주문으로 나간 주문인지 확인하지 못함" 을 붙인다.
- 계좌번호와 바깥 글을 넣지 않는다.

### 2. `assistant.json`, `server.ts`

도구 정책(`READ`, 승인 `none`, `title`, `summary`, `description`)과 `briefing: {tool, instruction}` 을 더한다. 안내 글은 500자 안이다.

### 3. 테스트

- `hermes/connectors/tossinvest/tests/briefing-tools.test.ts`: spec REQ8 의 인수 조건(아래 인수 검증 계획)과 개발 테스트를 대역으로 본다. 개발 테스트는 장 일정과 환율 실패의 대신 쓰는 값, 종목 이름 조회가 마감을 넘길 때의 종목 코드, 보유 종목과 주문 목록 실패의 도구 실패, 조건주문 목록의 다음 쪽 읽기, 읽는 중인 느린 쪽을 마감에 끊는 것이다.
- 도구 목록과 개수를 고정한 기존 테스트(`tests/*.test.ts`, `hermes/tests/test_connector_manifest.py`)에 새 도구를 더한다.
- `hermes/tests/test_connectors_contract.py`: 선언한 `briefing` 이 카탈로그에서 빠지면 위반으로 센다. 틀린 선언을 넣은 복사본이 위반으로 잡히는지도 본다.

### 4. 문서와 묶음

- `hermes/connectors/tossinvest/README.md`, `docs/features/connectors/tossinvest-connector/README.md` 에 도구를 더한다.
- `docs/features/proactive/briefing-lines/README.md` 의 지금 동작을 맞춘다.
- `backend/src/main/resources/quality/bundles/briefing-lines.json` 에 시장마다 기준 거래일이 다른 참고 줄과 발동 줄 문항을 더한다.
- `backend/src/test/java/com/bifos/assistant/proactive/BriefingRunTest.java` 에서 끈 서비스는 안내도 없고 다시 켜면 안내가 들어가는 것을 본다.

## 검증

```bash
cd hermes/connectors/tossinvest && bun run typecheck
cd hermes/connectors/tossinvest && bun run test
python3 -m pytest hermes/tests/test_connectors_contract.py hermes/tests/test_connector_manifest.py hermes/tests/test_tool_guard_contract.py -q
cd backend && ./gradlew test --tests '*BriefingRunTest'
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ8 | 국내와 미국 종목을 가진 계좌, 두 시장 일정, 환율 | `get_briefing_lines` 를 부른다 | 참고 줄 하나에 원화 총액과 손익, 종목 통화의 상위 종목, 국내와 미국 기준 거래일이 따로 있다 | 토스 대역(bun test) | worker | 없음 | PR 전 |
| REQ8 | 오늘이 휴장일인 국내 장 일정 | 같은 호출 | 자산 줄이 나오고 기준 거래일이 전 영업일이다 | 토스 대역 | worker | 없음 | PR 전 |
| REQ8 | 20시간 전 체결된 발동 주문, 25시간 전(어제 날짜) 발동 주문, 사람이 넣은 주문, 체결되지 않은 발동 주문, 취소된 발동 주문 | 같은 호출 | 20시간 안의 발동 주문만 체결 여부와 함께 참고 줄이 아닌 줄에 나오고 사람 주문과 25시간 전 주문은 없다 | 토스 대역 | worker | 없음 | PR 전 |
| REQ8 | 오래전 만든 조건주문이 방금 발동, 조건주문 이력이 7초 예산 안에 다 읽히지 않음, 예산 직전에 시작한 쪽이 느림 | 같은 호출, 시계를 앞당기거나 예산을 줄인다 | 오래된 조건주문의 발동 줄이 나오고, 예산 밖 주문은 확인하지 못함 표시와 함께 나온다 | 토스 대역 | worker | 없음 | PR 전 |
| REQ8 | 보유 종목과 주문이 없음 | 같은 호출 | `{"lines": []}`, 조건주문 목록을 읽지 않는다 | 토스 대역 | worker | 없음 | PR 전 |
| REQ8 | 휴장일 아침에 참고 줄만 있고 모델이 `[SILENT]` | 브리핑을 돌린다(`BriefingRunTest.referenceLineAloneLeavesNothing`) | 대화와 알림이 없다 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 선언 | 계약 테스트와 대시보드 검사 | 도구가 `READ`, 승인 `none` 이고 카탈로그에 `briefing` 이 남는다. 결과 글에 계좌번호가 없다 | pytest, bun test | worker | 없음 | PR 전 |
| REQ9 | 안내를 선언한 플러그인과 다른 서비스의 연결 | 안내 플러그인만 끈 브리핑과 다시 켠 브리핑(`BriefingRunTest.disabledConnectionGuideLeavesInput`) | 끄면 입력에 그 안내가 없고 보지 않는 서비스에 제목이 있으며, 켜면 안내가 있다 | backend 통합 테스트(BriefingRunTest) | worker | 없음 | PR 전 |
| REQ9 | 토스 선언 | 선언 테스트 | 안내에 보유 종목 뉴스와 웹 검색 요약 지시가 있고 Control Plane 코드에 서비스 이름이 없다(`test/repo/connector-neutral.test.ts`) | bun test, node test | worker | 없음 | PR 전 |
| REQ9 | 브리핑 트리의 `web_search` | 판정 plugin 의 안전 목록 검사(`hermes/tests/test_tool_guard_contract.py`, PR1 전부터 있음) | `web_search`, `web_extract` 가 묻지 않는 도구다 | pytest | worker | 없음 | PR 전 |
| REQ9 | 운영 배포 | 소유자의 다음 아침 브리핑을 본다 | 자산 줄과 뉴스 요약이 보이고, 끄면 다음 날 없다 | 운영(확인 방법은 fos-home-infra) | 코디네이터 | 배포 뒤 PR1, PR2 가 운영에 있다 | PR 뒤 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/connectors/tossinvest/src/briefing-tools.ts` | 신규 |
| `hermes/connectors/tossinvest/src/server.ts` | 수정 |
| `hermes/connectors/tossinvest/assistant.json` | 수정 |
| `hermes/connectors/tossinvest/tests/briefing-tools.test.ts` | 신규 |
| `hermes/connectors/tossinvest/README.md` | 수정 |
| `docs/features/connectors/tossinvest-connector/README.md` | 수정 |
| `docs/features/proactive/briefing-lines/README.md` | 수정 |
| `docs/features/proactive/briefing-lines/design.md` | 수정 |
| `backend/src/main/resources/quality/bundles/briefing-lines.json` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/BriefingRunTest.java` | 수정 |
| `hermes/tests/test_connectors_contract.py` | 수정 |
| `hermes/tests/test_connector_manifest.py` | 수정 |
| `hermes/connectors/tossinvest/tests/*.test.ts` | 수정 (도구 목록과 개수) |
