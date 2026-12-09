# 플러그인 연결의 흐름

사용자가 플러그인에 계정을 연결한 때부터 그 연결이 에이전트에 붙어 도구가 반영되고, 떼거나 해제할 때까지의 흐름이다.

대조: 2026-12-08 (main d0c3a1657)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  enter[사용자가 외부 서비스 연결에서 칸 값을 넣거나 단추로 연결한다]:::web
  verify[대시보드가 확인 도구를 부른다]:::plugin
  ok{확인 도구가 통과했는가}:::cp
  reject[연결을 저장하지 않고 까닭을 보인다]:::web
  ready[연결 READY. 값은 암호문 칸에 감싸 쓴다]:::cp
  auto{어느 에이전트에도 붙지 않았는가}:::cp
  specialist[서비스 담당 전문 에이전트를 만들어 붙인다]:::cp
  bind[사용자가 에이전트 상세에서 연결을 붙인다]:::web
  install[대시보드에 바인딩 설치를 보낸다]:::cp
  kind{대시보드 답}:::plugin
  pending[반영 예정 시각이 지나면 다시 설치하고 probe 한다]:::cp
  restart[그 서버만 껐다 켜고 다시 설치하고 probe 한다]:::cp
  bready[바인딩 READY. 도구 호출이 판정을 통과한다]:::cp
  failed[자동 반영이 실패하면 관리자에게 알리고 다시 확인을 받는다]:::cp
  unbind[떼면 남은 승인 줄을 끝내고 설치를 끈다]:::cp

  enter --> verify --> ok
  ok -- 아니오 --> reject
  ok -- 예 --> ready --> auto
  auto -- 예 --> specialist --> install
  auto -- 아니오 --> bind --> install
  install --> kind
  kind -- reload_pending --> pending --> bready
  kind -- restart_required --> restart --> bready
  pending -.-> failed
  restart -.-> failed
  bready --> unbind

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 분홍은 대시보드 plugin 과 플러그인이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 화면에서 연결하기 | 화면 | [도구 이름과 요약](#도구-이름과-요약), [화면](#화면) |
| 등록, 확인, 해제 | Control Plane, 대시보드 plugin | [연결의 등록, 확인, 해제](#연결의-등록-확인-해제), [단추 연결(OAuth)](#단추-연결oauth) |
| 전문 에이전트에 붙이기 | Control Plane, 화면 | [연결 뒤 전문 에이전트에 붙이기](#연결-뒤-전문-에이전트에-붙이기), [에이전트 사용 시작 안내](#에이전트-사용-시작-안내) |
| 붙이기와 반영 | Control Plane, 대시보드 plugin | [붙이기와 떼기](#붙이기와-떼기), [바인딩의 반영 맞추기](#바인딩의-반영-맞추기), [반영 예정 확인](#반영-예정-확인), [껐다 켜기](#껐다-켜기), [재시작 감지](#재시작-감지) |
| 실패와 관리자 | Control Plane | [관리자 알림](#관리자-알림), [관리자 다시 확인](#관리자-다시-확인), [정의 어긋남 점검](#정의-어긋남-점검) |
| 대시보드와 MCP 계약 | 대시보드 plugin | [대시보드 plugin 계약](#대시보드-plugin-계약), [MCP SDK 계약](#mcp-sdk-계약) |
| API | Control Plane | [플러그인 연결 API](#플러그인-연결-api) |

## 멈춤과 실패

- 확인 도구가 통과하지 않으면 연결은 `READY` 가 되지 않는다.
- 바인딩이 `READY` 가 되기 전의 호출은 판정이 `NOT_READY` 로 막는다. 그 에이전트의 다른 도구는 그대로 돈다.
- 자동 반영이 실패했거나 하루 넘게 끝나지 않은 바인딩은 관리자에게 알리고, 관리자 "다시 확인" 으로 다시 맞춘다.
- 전문 에이전트 만들기가 실패해도 연결은 `READY` 그대로이고, 화면이 "다시 만들기" 를 보인다.

## 도구 이름과 요약

상세 화면은 도구마다 사람 말 이름(`title`)과 한두 문장의 요약(`summary`)을 위험도·승인 배지와 함께 보인다.
**도구 목록에는 실제 도구 이름(`search_messages` 같은 것)과 모델이 읽는 설명이 보이지 않는다.** 승인 카드만 제목이 없는 도구에 원래 이름을 보인다.
이름이 없거나 공백이면 「이름 없는 도구」 를 보이고, 요약이 없거나 불량이면 요약 줄을 그리지 않는다. 요약은 접거나 줄 수로 자르지 않고 개행을 유지한다. 목록 카드는 기존 도구 요약(도구 수)을 유지한다.
`assistant.json` 이 없는 표준 플러그인(`standardPlugin`)은 선언한 도구가 없어, 목록 카드와 상세 화면이 「모든 도구를 쓸 때마다 확인해요.」 를 보이고 상세 화면은 마지막 연결 확인에서 받은 도구 수와 읽기 표시가 있는 도구 수(`listedTools`, `readOnlyTools`)를 더한다. 칸의 표시 이름은 env 이름이고 모든 칸을 가리는 입력으로 받는다.

제목이 없을 때의 대체 문구는 그 자리가 다루는 말을 따른다.
도구 목록은 도구를 나열하므로 「이름 없는 도구」 다.
승인 카드와 알림, 「묻지 않고 실행하는 동작」 은 호출 하나나 허락 하나를 다루므로 `ConnectorActionView.UNNAMED_TITLE` 의 「이름 없는 동작」 이다.
둘을 하나로 합치지 않는다. 합치면 한쪽 화면의 제목과 대체 문구가 서로 다른 낱말을 쓰게 된다.

| 칸 | 읽는 쪽 | 쓰는 법 |
| --- | --- | --- |
| `tools.<이름>.title` | 화면, 승인 카드, 알림 | 한글 도구 이름. 1자에서 80자. 승인 카드는 같은 칸을 제목으로 쓰고, 없으면 확인된 원래 도구 이름을, 그것도 없으면 「이름 없는 동작」 을 보인다. 알림은 「이름 없는 동작」 이다 |
| `tools.<이름>.summary` | 화면, 플러그인 README | 「~해요」체 한두 문장, 200자 안. 무엇을 하는지와 사용자가 알아야 할 한 가지(본문을 열지 않는다, 보내지 않는다, 승인을 받는다)만 적는다. 인자 이름, 반환 칸, ID, scope 같은 내부 말을 쓰지 않는다 |
| `tools.<이름>.description` | 모델 | 기능, 중요한 입력, 결과의 제한과 부작용. Gmail 과 네이버 블로그는 이 JSON 을 정적으로 import 하여 SDK 등록에도 같은 설명을 쓴다. 화면에 닿지 않는다 |

정본은 schema 2 의 `assistant.json` 이다. 카탈로그를 읽을 때 MCP 서버를 실행하거나 서비스 API 에 묻지 않는다.
Hermes 의 `tool_descriptions` 와 `tool_summaries` 는 정책과 분리하고 카탈로그의 `tools` 에만 합친다.
요약은 Control Plane 의 `ConnectorTool` → `ConnectorToolSummary` → `ConnectorToolView` 와 웹 응답 정제를 거쳐 표시한다. 모델용 설명은 `ConnectorTool` 까지만 읽고 `ConnectorToolSummary` 에 싣지 않는다.

요약과 설명은 같은 문자 규칙으로 정제한다. 앞뒤 공백을 자른 뒤 1자부터 2,000 Unicode code point 까지, UTF-8 8,192바이트 이하이다. 탭·CR·LF 는 허용하고 그 밖의 C0, DEL, C1, 방향 제어문자와 잘못된 surrogate 는 금지한다. HTML 이나 Markdown 도 React 텍스트로 그린다. 문자와 공백 경계는 Python·Java·웹이 공통 fixture 로 검사한다.
200자 상한과 필수 여부, 도구 이름이 문구에 들지 않았는지, 플러그인 README 의 도구 표가 같은 문구인지는 `hermes/tests/test_connectors_contract.py` 가 플러그인마다 본다.
200자는 쓰는 사람에게 거는 작성 규칙이다. 실행 중의 plugin, Control Plane, 웹은 설명과 같은 2,000자 규칙으로 읽는다. 운영 목록에 이 저장소 밖의 플러그인이 들어와도 요약이 길다는 까닭만으로 화면에서 사라지지 않게 하고, 세 언어의 정제 규칙을 하나로 유지하기 위해서다.

## 요구

**플러그인은 에이전트에게 도구를 쥐어 주는 것이고, 에이전트의 역할을 넓혀 주는 것이다.**
플러그인은 따로 도는 실행 주체가 아니라 에이전트가 쓰는 외부 서비스의 MCP 도구 묶음이다([ADR-20261204 / connector-binding](../../../adr/ADR-20261204-connector-binding.md)).

- 사용자는 「외부 서비스 연결」 화면에서 플러그인마다 계정을 한 번 연결한다. 이것이 **연결**이고 사용자와 플러그인마다 하나다
- 그 연결을 자기 에이전트의 상세에서 붙이고 뗀다. 이것이 **바인딩**이고 에이전트와 연결은 다대다다
- 붙인 에이전트는 그 플러그인의 도구를 같은 turn 에서 직접 부른다. 호출의 판정과 승인은 [플러그인 도구 정책](../connector-policy/flow.md) 이 갖는다
- 붙이고 떼는 사람은 그 에이전트의 주인이고 자기 연결만 붙인다. 관리자도 남의 에이전트에 붙이거나 떼지 못하고 「다시 확인」 만 누른다
- 어떤 플러그인이 있고 무엇을 입력받는지는 plugin 의 `assistant.json` 이 선언하고, Control Plane 은 연결의 공통 흐름을 맡는다. 원격 서버 주소는 대시보드 카탈로그에서 받는다([ADR-20261204 / connector-generic-connection](../../../../backend/docs/adr/ADR-20261204-connector-generic-connection.md))
- 임의 plugin 을 설치하는 화면은 없다. 연결할 수 있는 플러그인은 운영자가 대시보드 plugin 에 준 목록뿐이다
- 이 저장소가 갖는 범용 플러그인은 `connectors/` 에 있다([ADR-20261203 / general-purpose-plugins](../../../../hermes/docs/adr/ADR-20261203-general-purpose-plugins.md)). 만드는 방법과 칸은 [플러그인 만들기](../../../../connectors/README.md) 가, 도구 목록은 플러그인마다의 `assistant.json` 이 갖는다. 플러그인 하나의 개발 내용은 [Gmail 플러그인](../gmail-connector/README.md), [토스증권 플러그인](../tossinvest-connector/README.md) 처럼 `<id>-connector.md` 가 갖는다

충족은 두 상태로 관측한다.

| 상태 | `READY` 의 뜻 |
| --- | --- |
| 연결 | 등록이나 연결 확인에서 확인 도구가 통과했다. 값이 확인돼 쓸 수 있는가만 뜻한다 |
| 바인딩 | 그 에이전트의 profile 에 바인딩 방식으로 설치가 켜져 있고 configured 이며, `policy_hook` 이 참이고, MCP probe 가 도구를 냈고, 재시작 대기도 반영 예정도 아니다. probe 는 공유 gateway 의 실제 실행 확인을 대신하지 않는다 |

플러그인 도구는 연결과 바인딩이 모두 `READY` 일 때만 판정을 통과한다.
바인딩 상태는 에이전트를 켜거나 끄지 않으므로 그 에이전트의 다른 도구는 그대로 돈다.

### 플러그인 코드의 범위

근거는 [ADR-20261129 / plugin-safety-boundary](../../../adr/ADR-20261129-plugin-safety-boundary.md) 가 갖는다.

- 플러그인 코드는 틀리면 돈이나 계정에 해가 가는 안전 경계(금액과 재고 확인, 구매 승인 카드, 결제 직전 멈춤과 승인 금액 비교, 주문 확인)만 맡는다. 사이트 화면을 찾아 다니는 일은 에이전트가 범용 「내 브라우저」 도구(`browser_page_read`, `browser_page_act`)로 한다
- 새 플러그인 PR 이 화면 탐색용 선택자를 더하면 리뷰가 범용 도구로 대신할 수 있는지 묻는다

### 화면

카드와 플러그인 하나의 연결 화면에 보이는 버전과 "바뀐 점" 절은 [플러그인 버전과 바뀐 점](../plugin-version/README.md) 이 갖는다.

에이전트 상세의 「이 에이전트가 쓰는 연결」 절은 `components/agent/agent-connections-section.tsx` 가 그린다. 주인에게만 보인다.
계정 연결은 이 절이 하지 않는다. 연결은 "외부 서비스 연결" 화면이나 대화([서비스 연결](../chat-service-connection/README.md))에서 하고, 이 절은 이미 연결한 서비스를 붙이고 뗀다([기본 대화 하나 스펙](../../chat/single-chat-ui/spec.md) DECISION54).

| 때 | 보이는 것 |
| --- | --- |
| 연결 목록을 읽지 못했다 | 절 안에 실패 문구만 그린다 |
| 내 연결이 하나도 없다 | 서비스 계정을 연결하면 이 에이전트에 바로 붙일 수 있다는 안내 |
| 붙일 수 있다 | 연결마다 「붙이기」 나 「떼기」. 붙었고 바인딩이 `READY` 이며 재시작 대기가 아니면 「붙음」, 아니면 「붙이는 중」 |
| 연결이 아직 준비되지 않았다 | 「붙이기」 없이 외부 서비스 연결 화면에서 연결을 확인하라는 안내 |
| 그룹에 공개된 에이전트다 | 「붙이기」 없이 비공개 에이전트에만 붙일 수 있다는 안내. 비공개로 되돌리면 다시 붙일 수 있다 |
| 붙인 플러그인의 에이전트용 스킬 가운데 설치하지 못한 것이 있다 | 그 연결 아래에 스킬 이름과 고치는 방법. 문구와 순서는 [에이전트용 스킬 스펙](../../agent/agent-skill/spec.md) 의 REQ9 가 갖는다 |
| 설치될 스킬이 있는데 `skills` 도구가 꺼져 있다. 설치하지 못한 스킬만 있으면 띄우지 않는다 | 지침을 쓰려면 스킬 도구를 켜라는 안내. 붙이기는 `skills` 를 켜지 않는다([ADR-029](../../../../backend/docs/adr/ADR-029-에이전트-도구는-control-plane-이-등급으로-판정하고-hermes-설정-api-로-쓴다.md)) |

「붙이기」 는 확인 창을 거친다. 실패하면 창이 남아 까닭을 보인다.
확인 창은 「이 에이전트가 이 서비스의 도구를 직접 써요. 명령 실행이나 파일 도구를 함께 쓰면 연결 정보에 접근할 수 있어요. 읽은 내용이 다른 도구를 통해 인터넷으로 나갈 수도 있어요.」를 늘 알린다.
셸, 파일, 코드 실행 도구가 켜져 있으면 "셸이 켜진 에이전트는 실행 공간 안에서 읽은 내용을 인터넷으로 보낼 수 있어요."를 더한다.
셸은 사용자별 실행 공간에서만 돈다([ADR-086](../../../adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md), [ADR-20261120 / no-local-shell](../../../adr/ADR-20261120-no-local-shell.md)).
READ 데이터의 인터넷 전파 위험은 [플러그인 도구 정책](../connector-policy/flow.md#플러그인-read-데이터의-흐름)이 갖는다.

대화에서 에이전트에게 부탁해도 붙일 수 있다. 에이전트가 「이 에이전트에 붙이기」 승인 카드를 띄우고, 승인하면 같은 붙이기가 돈다([서비스 개념 설계](../../agent/service-concepts/design.md) 의 「PR4 연결 붙이기 승인 카드」).

「바인딩」 은 화면에 보이지 않는다. 「붙이기」, 「떼기」, 「이 에이전트가 쓰는 연결」, 「붙이는 중」 이라 쓴다.

**"외부 서비스 연결" 화면**은 연결한 플러그인과 저장한 로그인을 한 목록에서 보고 끊는 관리 화면이다. 떼기는 에이전트 화면에서 한다([대화로 하는 서비스 연결 스펙](../chat-service-connection/spec.md) REQ4, 구조는 [설계](../chat-service-connection/design.md) 의 "PR3 연결 관리 화면").

- 새 연결은 대화가 기본이다. 연결할 수 있는데 아직 연결하지 않은 카드와 그 "연결하기" 는 대화 탭으로 가서 "○○ 연결해 줘" 를 보낸 메시지로 보낸다. 사용 사례 상세 창의 "연결하기" 도 같다. 목록에서 연결 하나의 화면으로 가는 것은 이미 연결한 카드뿐이다
- 목록 위의 "전체", "연결함", "연결 안 함" 필터는 주소의 `filter`(`connected`, `not_connected`)에 남는다. "연결함" 은 확인을 기다리거나 다시 연결이 필요한 것까지 연결한 플러그인과 저장한 로그인, "연결 안 함" 은 쓸 수 있는데 아직 연결하지 않은 플러그인이다. 모르는 값은 전체로 읽는다
- 저장한 로그인은 등급 구역 뒤에 서비스 이름 순으로 두고, "지운 로그인의 기록" 은 전체에서만 맨 아래에 둔다. 줄의 내용과 "끊기" 는 [대화 안 로그인 흐름](../../browser/in-chat-login/flow.md) 이 갖는다

- 목록은 안정 구역을 먼저, 실험 구역을 다음에 보이고 위쪽 탭이 같은 화면의 구역으로 옮긴다. 구역 안은 연결한 것(준비 중 포함)을 먼저 두고, 빈 구역과 그 탭은 그리지 않는다. 등급과 구역은 [안정 플러그인과 실험 플러그인](../connector-tiers/README.md)이 갖는다
- 연결한 카드에는 붙인 에이전트 수를 보인다. 지금 쓸 수 있는 플러그인이 연결됐는데 쓰는 에이전트가 없으면 눌러서 전문 에이전트를 만들라고 안내한다
- 연결 하나의 화면은 붙인 에이전트마다 상세로 가는 링크와 붙이는 중 표시를 보인다
- 「연결 다시 확인」 은 쓸 수 있는 서비스의 준비 중인 연결과 연결된 계정 모두에 보인다. 실패하면 오류를 보이고 상태는 서버 응답을 따른다
- 연결 확인이 `CONNECTOR_NOT_CONNECTED` 로 끝나면 값을 다시 입력하라고 안내하고 연결을 다시 읽는다. 서버가 연결을 `PENDING` 으로 커밋했기 때문이다
- 운영 목록에서 빠진 플러그인의 기존 연결은 「쓸 수 없음」 으로 보이고 해제만 된다
- 카드의 설명은 줄 수를 자르지 않고 모두 보인다. 그래서 카드 높이는 줄마다 다를 수 있고, 같은 줄의 카드는 같은 높이로 늘어나 주 단추가 카드 바닥에 놓인다
- 카드와 연결 하나의 화면은 사이트 로그인 안내와 「내 브라우저에서 로그인」 링크를 그리지 않는다. 로그인은 Control Plane 이 대화에서 맡는다. 비서가 로그인 화면에서 멈추면 대화의 넘기기 카드가 사람에게 넘기고, 대화 안 로그인([스펙](../../browser/in-chat-login/spec.md))이 로그인 카드로 이어 간다. 플러그인은 그 사이트를 쓰는 방법만 갖는다(사용자 결정 2026-12-01)
- 단추 연결을 선언하고 앱이 설정된(`oauth.ready`) 플러그인은 단추 밖 칸을 위에, 「GitHub 으로 연결」 단추를 그 아래에 보인다. 단추가 대신하는 칸과 「연결하기」 는 접힌 「직접 입력」 안에 있다. 앱이 설정되지 않았으면 지금처럼 입력 칸만 보이고 관리자에게만 서버 비밀값 안내와 링크를 보인다
- 연결 하나의 화면의 상태 줄은 상태 뱃지와 연결 방식, 마지막 확인 시각만 보인다. 칸 값은 비밀 여부와 상관없이 보이지 않는다. 비밀 칸의 앞부분은 서비스마다 같은 접두어라 구분에 쓸모가 없고, 비밀이 아닌 칸 값(OAuth 클라이언트 ID, 블로그 아이디, 계좌)도 이 화면에서 볼 까닭이 없기 때문이다(사용자 결정 2026-12-04). API 응답의 `secretPrefixes` 와 `values` 는 그대로 둔다
- 단추를 쓸 수 없는 플러그인(단추 연결을 선언하지 않았거나 앱이 설정되지 않은 플러그인)의 입력 칸과 저장 단추는 연결이 `READY` 이고 다시 연결이 필요하지 않으면 "값 바꾸기" 로 접는다. 연결 전과, 확인에 실패해 `PENDING` 이 된 연결, 다시 연결이 필요한 연결은 펼친다. 저장해 `READY` 가 되면 다시 접힌다(사용자 결정 2026-12-04)
- 단추 연결을 선언한 플러그인의 연결은 "단추로 연결함" 이나 "직접 입력함" 을 보인다. 직접 입력으로 등록했지만 단추가 대신하는 선택 칸(GitHub token)을 비웠으면 "직접 입력함" 을 보이지 않는다. 그 서비스 도구는 쓸 수 없는데 연결이 "연결됨" 이라 값이 들어간 것처럼 읽히기 때문이다. 단추로 연결했으면 단추는 "GitHub 으로 다시 연결" 이 되고, 설치 화면이 있는 서비스는 "GitHub 에서 저장소 바꾸기" 링크를 보인다. 다시 연결 필요면 끊겼다는 안내를 보인다
- 서비스 화면에서 돌아오면 그 연결 화면에 결과를 보인다. 실패면 까닭과 「다시 시도」 다. 어느 플러그인인지 알 수 없는 결과는 돌아오는 화면이 까닭과 목록 링크를 보인다
- 단추 연결을 해제하면 `oauthRevoke` 에 따라 허락을 직접 거두는 안내와 설정 링크, 앱 설치를 지우는 링크를 보인다

목록 위의 「내 브라우저」 입구는 유지한다. 연결 확인이 값을 확인하지 못하면 오류 문구만 보인다.
실행할 수 없어 취소된 요청의 알림 줄은 「외부 서비스 연결에서 연결을 확인해 주세요」로 안내한다.
준비되지 않은 연결의 모델 안내와 Gmail 스킬·토큰 발급 스크립트·플러그인 README도 같은 화면 이름인 「외부 서비스 연결」을 쓴다.

외부 서비스 연결 화면의 「묻지 않고 실행하는 동작」 은 상시 허락을 읽은 결과만 보인다. 이 연결의 허락이 없으면 그 절을 그리지 않는다.
허락을 읽지 못하면 앞서 보이던 허락을 지우고 「다시 확인」 을 보인다. 해제나 다시 등록 뒤에 다시 읽을 때도 같다. 해제가 서버에서 허락을 거뒀는데 화면에 옛 허락이 남지 않게 한다.
읽지 못했다고 허락을 거두는 요청을 보내지 않는다.

관리자 패널은 바인딩마다 사용자, 플러그인, 에이전트 번호, 상태(「자동 반영 중」, 「반영 실패」, 「붙음」)를 보인다.
「다시 확인」 단추는 자동 반영이 실패했거나 대기가 생긴 뒤 24시간이 넘은 줄에만 있다. 이 조건은 Control Plane 이 관리자 목록의 `recheckable` 로 정한다. 패널 설명은 「자동 반영이 실패했을 때만 누르세요」 다.
성공하든 거절되든 목록을 다시 읽는다.

붙인 직후 안내와 에이전트 화면의 연결 줄은 관리자를 기다린다고 말하지 않는다. 재시작 대기면 「자동으로 반영하고 있어요. 대화가 없는 틈에 반영돼서 조금 걸릴 수 있어요.」, 그 밖의 `PENDING` 은 「몇 분 안에 자동으로 반영돼요.」, 자동 반영이 실패했으면 「반영하지 못했어요. 관리자에게 알렸어요.」 다(연결 응답의 `applyFailed`). 재시작 대기와 실패한 바인딩은 화면이 다시 읽지 않는다.

플러그인 선언에는 그 플러그인이 맡는 사이트를 적는 칸(`owned_sites`)이 있다([대화로 하는 서비스 연결 설계](../chat-service-connection/design.md) 의 "PR2 맡는 사이트").

### 연결 뒤 전문 에이전트에 붙이기

연결을 마치면 고르는 화면 없이 그 연결만 맡는 「<서비스> 담당」 전문 에이전트에 저절로 붙는다([기본 대화 하나 스펙](../../chat/single-chat-ui/spec.md) DECISION48, DECISION54). 에이전트를 고르는 영역은 없다.

**서버.** 값 등록과 "연결 다시 확인" 이 끝나면 연결 화면의 컨트롤러가 `SpecialistAgentCreator.createIfUnbound` 를 부른다. 단추 연결의 돌아오기와, 대화 카드에서 칸 없는 플러그인을 직접 등록하거나 로그인 뒤 다시 확인해 연결이 `READY` 가 된 때는 `ConnectionReadyFollowUps` 가 같은 메서드를 부른다. 연결이 `READY` 이고 어느 에이전트에도 붙지 않았을 때만 "<서비스> 담당", "<서비스> 일을 맡아요", 🤖 의 비공개 전문 에이전트를 만들어 붙인다. 만들기와 거두기는 아래 [에이전트 팀](../../agent/agent-team/flow.md) 의 "전문 에이전트 만들기" 와 같다.

| 상황 | 하는 일 | `autoSpecialist` |
| --- | --- | --- |
| 붙은 곳이 없다 | 만들어 붙인다 | `ATTACHED` 와 그 에이전트 번호, 이름 |
| 이미 어느 에이전트에 붙었다. 기본 비서에만 붙은 배포 전 연결도 여기다 | 하지 않는다 | `SKIPPED`, `ALREADY_BOUND` |
| 연결이 준비되지 않았다 | 하지 않는다 | `SKIPPED`, `NOT_READY` |
| 만들기가 거절되거나 실패했다(개수 상한, profile 만들기 실패 등) | 연결은 `READY` 그대로다. 경고 로그를 남긴다 | `FAILED` 와 오류 코드 |

같은 연결로 두 요청이 함께 와도 사용자와 플러그인마다 JVM 잠금 안에서 바인딩을 다시 읽고 만들어 하나만 생긴다. Control Plane 한 대 전제다. 응답의 연결은 `ATTACHED` 와 `ALREADY_BOUND` 이면 잠금 뒤에 다시 읽은 것이라, 잠금을 기다린 요청도 먼저 붙은 에이전트를 받는다. 승인 카드의 만들기와 화면의 「다시 만들기」 는 이 잠금 밖이라 드물게 둘이 생길 수 있고, 그때는 사용자가 하나를 지운다.
서비스(`ConnectorConnectionService`, `ConnectorOAuthFlows`) 안에서 부르지 않는다. 그 서비스를 직접 부르는 다른 흐름이 에이전트를 만들지 않게 하려는 것이다.

**화면.** `components/connector/connector-connected-notice.tsx` 가 연결 하나의 화면 맨 위에 그린다. 막 연결했는지와 상관없이 준비된 연결마다 정한다(`lib/connector-onboarding.ts` 의 `connectedNotice`).

| 때 | 보이는 것 |
| --- | --- |
| 등록이나 확인 응답이 `ATTACHED` | 「「검사용 메모 담당」에 붙였어요.」, 비서에게 부탁하면 그 에이전트에게 맡긴다는 안내, 사용 시점 안내 |
| 응답이 `FAILED` | 「전문 에이전트를 만들지 못했어요」 와 「다시 만들기」 하나. 누르면 같은 기본값으로 만들고 붙였다는 안내로 바뀐다 |
| 막 연결했고(단추 연결의 돌아오기 포함) 그 연결을 쓰는 전문 에이전트가 있다 | 「「…」에서 이 서비스를 써요.」 와 사용 시점 안내. 단추 연결의 돌아오기 응답에는 결과가 없어 새로 붙였는지 모르므로 「붙였어요」 라고 하지 않는다 |
| 기본 비서가 아닌 바인딩이 없다(붙은 곳이 없거나 기본 비서뿐) | 「이 서비스만 맡는 전문 에이전트를 만들까요?」 제안(`components/agent/specialist-agent-offer.tsx`). 「만들기」 는 미리 채운 만들기 화면을 열고 기본 비서에 붙어 있으면 「「비서」에서는 떼고 맡기기만」 칸을 켜 둔다. 「나중에」 는 닫는다 |

- 기본 비서는 `/api/agents` 의 `primary` 로 안다. 읽지 못하면 모든 바인딩을 전문 에이전트로 본다
- 붙인 전문 에이전트를 알리는 안내(붙였어요, 쓰고 있어요, 다시 만들기와 만들기 제안의 결과)에는 `components/connector/specialist-start.tsx` 가 셸 안내와 시작 단추를 더한다. 셸이 필요한 플러그인(`needsShell`)이면 그 에이전트의 도구(`/api/agents/{code}/tools`)를 한 번 읽어 `terminal` 이 켜졌을 때 도구 확인 창과 같은 셸 경고를 보인다. 바인딩에 빠진 스킬이 있으면 셸이 꺼졌을 때 "이 에이전트에는 셸이 없어 일부 기능을 쓸 수 없어요", 켜졌을 때 빠진 스킬 문구를 보인다
- 시작 단추는 플러그인이 고른 시작 사례(`startUseCase`)의 제목이다. 안내가 보이는 동안 계속 그리고, 바인딩이 `READY` 이고 재시작 대기와 반영 실패가 없으며 실행 공간 까닭(`terminal_off`, `sandbox_unregistered`, `sandbox_env_missing`)으로 빠진 스킬이 없을 때만 누를 수 있다. 누르면 맡길 일 탭의 "시작하기" 와 같이 글을 넘기기 자리에 넣고 기본 대화로 간다. 이 단추는 단계 없이 시작 사례의 글만 보낸다
- 붙인 바인딩이 `PENDING` 이고 재시작 대기가 아니면 `web/packages/shared/src/lib/binding-poll.ts` 의 간격으로 연결을 다시 읽어 서버가 `READY` 로 바꾸면 새로 고치지 않아도 사용 시점 안내가 "바로 쓸 수 있어요." 로 바뀐다. 목록에서 `PENDING` 이 없어지거나 상한에 닿으면 멈춘다
- 다른 에이전트에도 쓰려면 그 에이전트 상세의 「이 에이전트가 쓰는 연결」 에서 붙인다. 연결 화면과 목록은 `?agent=` 를 읽지 않는다

### 에이전트 사용 시작 안내

에이전트 상세는 성격 뒤에 연결 절과 도구 절을 차례로 그린다. 읽지 못한 절도 같은 순서다.
주인과 관리자의 권한은 그대로 유지한다.

붙은 연결은 제목과 도구 수 아래에 `boundReadiness({status, restartRequired, applyFailed})`의 안내를 보인다.

| 바인딩 상태 | 안내 |
| --- | --- |
| 자동 반영 실패(`applyFailed`). 다른 조건보다 먼저 본다 | 반영하지 못했어요. 관리자에게 알렸어요. |
| 재시작 대기. `READY`여도 이 조건을 먼저 본다 | 자동으로 반영하고 있어요. 대화가 없는 틈에 반영돼서 조금 걸릴 수 있어요. |
| `READY`이고 재시작 대기가 아니다 | 바로 쓸 수 있어요. |
| 나머지 | 몇 분 안에 자동으로 반영돼요. |

붙지 않은 연결에는 사용 시점 안내가 없다. 「몇 분」은 기존 추정 안내이며 완료 시각을 보장하지 않는다.
에이전트 상세도 같은 규칙으로 연결 목록을 다시 읽어, 붙인 뒤 서버가 반영을 마치면 새로 고치지 않아도 「붙음」 으로 바뀐다. 붙이거나 떼는 요청이 도는 동안에는 읽지 않는다.
붙이기가 실패해도 서버에 바인딩이 남을 수 있으므로 목록을 다시 읽어 상태를 맞춘다.

셸, 파일, 코드 실행 도구는 주인 등급이라 확인 창 없이 켠다([ADR-20261203 / open-tool-tiers](../../../adr/ADR-20261203-open-tool-tiers.md)).
에이전트 상세는 도구를 읽지 못하면 켜져 있다고 보고 붙이기 확인 창에서 경고한다. 연결 뒤 저절로 만든 전문 에이전트도 운영 설정의 기본 도구를 켠 채 만들어진다.
확인 창은 항상 승인받는다고 보장하지 않는다. READ·WRITE의 승인과 FINANCIAL·DESTRUCTIVE의 거절 정책은 바꾸지 않는다.

## 등록, 붙이기, 반영, 떼기

등록, 붙이기, 반영, 떼기의 정상 흐름이다. 대화 turn 안에서 붙은 도구를 부르는 흐름은 [플러그인 도구 정책](../connector-policy/flow.md) 의 "도구 호출 판정" 이 갖는다.

1. 화면이 `POST /api/v1/connections/{id}` 로 칸 값을 보내면 Control Plane 이 DB 트랜잭션 밖에서 대시보드의 확인 도구(`verify.tool`)를 부른다.
2. 통과하면 사용자 행을 잠그고 승인 줄을 정리한 뒤 연결을 `READY` 로 둔다. 값은 암호문 칸에 감싸 쓰고 비밀은 앞부분만 저장한다.
3. 화면이 `PUT /api/v1/agents/{code}/connections/{connectorId}` 로 붙이면 사용자 행과 에이전트 행을 잠그고 주인, `PRIVATE`, 연결 `READY` 를 확인한 뒤 대시보드에 `PUT /api/connectors` 로 bind vault 와 값 받기 주소를 보낸다.
4. 뗀 기록에 없는 새 서버 이름을 더했으면 대시보드가 `reload_pending` 을 답한다. 바인딩은 `PENDING` 이고 반영 예정 시각을 적는다. 공유 gateway 의 MCP 설정 맞추기가 새 서버를 연결하고, 예정 시각이 지나면 Control Plane 이 설치를 다시 보내 상태와 MCP probe 를 본 뒤 `READY` 로 둔다.
5. 이미 있던 서버가 바뀌었거나 뗀 이름을 다시 붙였으면 대시보드가 `restart_required` 를 답한다. 바인딩은 `PENDING`, 재시작 대기이고 Control Plane 이 그 서버만 껐다 켠다(fos-ctx 변경이면 재시작 감지). 설치를 다시 보내 상태와 MCP probe 를 본 뒤 `READY` 로 둔다.
6. 화면이 `DELETE /api/v1/agents/{code}/connections/{connectorId}` 로 떼면 그 에이전트가 판정한 `PENDING` 승인 줄을 끝내고 대시보드에 `enabled false` 를 보낸 뒤 204 를 준다. 다음 실행부터 그 도구가 막힌다.

- 뗀 기록에 없는 새 이름을 더한 붙이기는 공유 gateway 를 재시작하지 않는다. Control Plane 이 반영 예정 시각이 지나면 스스로 확인한다([ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md))
- 관리자 「다시 확인」 은 자동 반영이 실패했거나 하루 넘게 끝나지 않은 바인딩에만 쓴다. 자세한 흐름은 「껐다 켜기」, 「재시작 감지」, 「관리자 알림」 이 갖는다
- 바인딩이 `READY` 가 되기 전의 호출은 판정이 `NOT_READY` 로 막는다. 그 에이전트의 다른 도구는 그대로 돈다

## 설치와 실패 처리

연결은 에이전트를 만들지 않는다([ADR-20261204 / connector-binding](../../../adr/ADR-20261204-connector-binding.md)).
연결의 등록, 확인, 해제는 값의 원본인 연결 줄의 암호문 칸을 다루고, 에이전트에 닿는 것은 붙이기와 떼기가 하는 바인딩 설치다.
재시작 대기는 profile 마다 생기므로 연결이 아니라 바인딩이 갖는다.
Control Plane 은 도구 목록을 직접 쓰지 않는다. 바인딩 설치가 서버 이름을 더하고 빼며, 도구 저장과 스킬 게시는 붙은 플러그인 서버 이름을 함께 보낸다(아래 「대시보드 plugin 계약」).
코드는 `ConnectorConnectionService`, `ConnectorBindingService`, `ConnectorBindingApplier` 가 갖는다.

### 연결의 등록, 확인, 해제

바뀔 예정: 플러그인이 연결 칸이 비었거나 서비스가 그 값을 거절해 멈추면, 그 답 아래 대화 흐름에 「○○ 연결이 필요해요」 카드가 뜬다. 단추 연결을 쓸 수 있으면 「○○ 으로 연결」 단추만, 못 쓰면 가린 입력 칸과 「만드는 방법」 을 보이고, 저장은 이 절의 등록과 같은 검사와 저장 경로로 한다. 저장이 끝나면 정해 둔 글을 다음 메시지로 보내 맡긴 일을 잇는다([로그인 정보 보관과 대화 안 로그인 스펙](../../browser/in-chat-login/spec.md) REQ17, DECISION45, DECISION46, 사용자 2026-11-30. 구조는 [설계](../../browser/in-chat-login/design.md) 의 「PR5 연결 칸을 대화에서 받기」). 아직 구현하지 않았다.

선택지 조회와 확인 도구 호출은 저장하지 않으므로 사용자 행을 잠그지 않는다.
확인 도구는 자식 프로세스를 띄워 오래 걸릴 수 있어 DB 트랜잭션 밖에서 부르고, 저장할 때 다시 잠가 본다.

| 단계 | 갈리는 지점 | 처리 |
| --- | --- | --- |
| 등록 | 확인 도구가 실패한다 | 공통 어휘의 오류로 끝나고 아무것도 저장하지 않는다 |
| 등록 | 그 연결에 `EXECUTING` 인 승인 줄이 있다 | 거절한다. 까닭은 [플러그인 도구 정책](../connector-policy/flow.md) 의 "플러그인 승인" 이 갖는다 |
| 등록 | KEK 나 주인의 데이터 key 를 쓸 수 없다 | 확인 도구를 부르기 전에(또는 감싸기에서) `SECRET_STORE_UNAVAILABLE`(409)로 끝나고 아무것도 저장하지 않는다. 화면은 "지금은 연결 값을 저장할 수 없어요. 관리자에게 알려 주세요." 를 보인다 |
| 등록 | 붙은 바인딩이 있다 | 바인딩마다 설치를 다시 보낸다. 값이 바뀌었으므로 대개 그 서버만 껐다 켜는 단계가 된다(`plugin_updated` 가 참이면 재시작 대기). 아래 「붙이기와 떼기」 와 「껐다 켜기」 가 갖는다. 하나가 실패해도 연결은 저장하고 그 바인딩만 `PENDING` 이다 |
| 확인 | 해제된 연결이다. 확인 도구를 부르는 사이 해제된 것도 같다 | 아무것도 바꾸지 않는다 |
| 확인 | 암호문이 없다. 옮기기가 "다시 연결 필요" 로 둔 연결도 같다 | 연결을 `PENDING` 으로 커밋하고 `CONNECTOR_NOT_CONNECTED`. 값을 다시 등록해야 한다. 카탈로그에서 빠진 플러그인은 다시 등록할 수 없어 오류 없이 `PENDING` 이다 |
| 확인 | 확인 도구가 실패한다 | 연결을 `PENDING` 으로 커밋하고 공통 어휘의 오류로 끝낸다. 바인딩은 건드리지 않는다 |
| 확인 | 통과한다 | 연결을 `READY` 로(카탈로그에서 빠진 플러그인은 `PENDING`) 두고 붙은 바인딩마다 「바인딩의 반영 맞추기」 를 한다. 바인딩의 외부 호출이 실패하면 그 바인딩만 `PENDING` 으로 커밋하고 `CONNECTOR_OPERATION_FAILED` |
| 해제 | 정상 | 붙은 바인딩을 모두 떼고, 단추 연결이면 서비스 쪽 허락 취소를 시도한 뒤 두 암호문 칸을 비운다. Hermes 쪽 옛 보관 파일을 지우는 경로는 부르지 않는다. 취소 결과는 아래 "단추 연결(OAuth)" 의 `oauthRevoke` 가 갖는다. 연결은 `DISCONNECTED` 로 두고 칸 값을 비우며, 행은 이력을 위해 남긴다 |
| 해제 | 중간에 실패한다 | 연결을 `PENDING` 으로 커밋하고 `CONNECTOR_OPERATION_FAILED`. 이미 뗀 바인딩 행은 지워진 채이고 남은 바인딩과 암호문 칸은 그대로다. 다시 해제하면 남은 바인딩부터 잇는다. 화면은 연결을 다시 읽어 `PENDING` 이면 다시 해제를 누르라고 안내한다 |
| 해제 | 카탈로그에서 빠진 플러그인다 | Control Plane 이 env 이름을 몰라 설치만 끈다. env 는 대시보드가 소유 기록으로 지운다 |

등록과 해제는 그 연결의 `PENDING` 승인 줄을 끝내고 상시 허락을 거둔다. 그 규칙은 「플러그인 승인」 이 갖는다.

### 붙이기와 떼기

| 붙일 때 갈리는 지점 | 결과 |
| --- | --- |
| 이미 붙어 있다 | 지금 상태를 돌려준다 |
| 읽을 수 없는 에이전트다. 읽을 수 있어도 주인이 아니다 | `AGENT_NOT_FOUND`, `FORBIDDEN` |
| 화면의 붙이기이고 그 에이전트가 요청자의 기본 비서다 | `PRIMARY_AGENT_NO_CONNECTIONS`. 전문 에이전트 만들기가 실패해 비서에서 뗀 연결을 되돌려 붙이는 길은 막지 않는다 |
| 에이전트가 `PRIVATE` 가 아니다 | `AGENT_CONNECTIONS_REQUIRE_PRIVATE` |
| 내 연결이 `READY` 가 아니거나 암호문 칸에 값이 없다 | `CONNECTOR_NOT_CONNECTED` |
| 플러그인이 카탈로그에 없다 | `CONNECTOR_NOT_FOUND` |
| `single_binding` 플러그인이고 그 연결이 다른 에이전트에 붙어 있다 | `CONNECTOR_SINGLE_BINDING`. 사용자 행 잠금 안에서 보므로 같은 사용자의 다른 붙이기와 겹치지 않는다([ADR-20261008 / connector-binding-guards](../../../adr/ADR-20261008-connector-binding-guards.md)) |
| 플러그인의 스킬 이름이 그 profile 의 스킬과 겹친다 | `SKILL_NAME_TAKEN` |
| 대시보드가 409 `sandbox_unavailable` 로 거절한다 | `AGENT_SANDBOX_UNAVAILABLE`. 아래 「바인딩 설치」 의 실행 공간 조건이다 |
| 대시보드가 그 밖의 409 로 거절한다. `fos-ctx` 가 꺼진 profile 도 여기 든다 | `CONNECTOR_BIND_CONFLICT` |
| 대시보드가 401 로 거절한다. 표식이 없는 profile 이다 | `CONNECTOR_PROFILE_NOT_READY` |
| 그 밖의 외부 실패 | 바인딩을 `PENDING` 으로 남기고 `CONNECTOR_OPERATION_FAILED`. 대시보드가 반쯤 반영했을 수 있어 다음 연결 확인이 설치를 다시 보낸다 |

대시보드가 409 나 401 로 거절하면 대시보드는 아무것도 바꾸지 않았다. 결과 트랜잭션이 같은 설치 시도의 새 바인딩 행만 지운다.
붙인 바인딩은 늘 `PENDING` 이다. 답의 `restart_required` 가 참이고 `cycle_available` 이면 재시작 대기 대신 그 서버만 껐다 켜는 단계(`IDLE_WAIT`)로 둔다(아래 「껐다 켜기」). 그 밖에 `restart_required` 나 `plugin_updated` 가 참이면 재시작 대기로 두고 그 시각을 적는다. 둘 다 거짓이고 `reload_pending` 이 참이면 `assistant.connector.binding.apply-delay` 뒤를 반영 예정 시각으로 적는다.
답의 `skipped_skills`(설치하지 못한 에이전트용 스킬과 까닭)는 바인딩의 `skipped_skills` 에 덮어쓰고 연결 목록 응답의 `skippedSkills` 로 낸다. 칸이 없는 옛 대시보드 plugin 의 답은 빈 목록이고, 설치가 실패하면 옛 기록을 둔다.
설치 상태 조회(`GET /api/connectors`)도 바인딩한 항목마다 지금 profile 기준의 `skipped_skills` 를 낸다. 정의 어긋남 점검이 설치가 반영된 바인딩에서 그 답으로 기록을 맞춘다. 이름이 겹친 스킬은 설치 판정이 어긋남으로 보지 않아 재설치가 없으므로, 설치 응답만으로는 까닭이 남지 않기 때문이다. 조회 응답에 칸이 없으면 기록을 두고, 빈 목록이면 비운다.
그 시간을 정한 까닭은 `ConnectorBindingProperties` 의 주석과 [ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md) 가 갖는다.

떼기는 이렇게 갈린다.

- 붙어 있지 않으면 아무것도 하지 않는다
- 그 에이전트가 판정한 `PENDING` 승인 줄을 `REJECTED`(`connection_changed`)로 끝낸다. 그 줄이 `EXECUTING` 이면 `CONNECTOR_ACTION_EXECUTING` 으로 거절한다. 상시 허락은 사용자와 플러그인에 묶여 같은 연결을 붙인 다른 에이전트에도 걸리므로 둔다
- 외부 호출이 실패하면 `CONNECTOR_OPERATION_FAILED` 로 끝나고 트랜잭션이 되돌려져 행이 남는다
- 떼기는 도구 목록에서 서버 이름을 빼므로 재시작을 기다리지 않고 다음 실행부터 그 도구가 막힌다. 떼기 전에 시작한 실행의 호출도 판정이 막는다. 까닭은 [플러그인 도구 정책](../connector-policy/flow.md) 의 "이름 대응" 이 갖는다

**연결이 붙은 에이전트는 비공개로 남는다.** 남이 주인의 계정으로 외부 서비스를 쓰지 못하게 하기 위해서다.

| 바인딩이 있는 에이전트에 | 차례 | 결과 |
| --- | --- | --- |
| 주인이 공개 범위를 바꾼다 | 에이전트 행을 기다려 잠근 뒤 바인딩을 읽는다 | `GROUP` 이면 `AGENT_CONNECTIONS_REQUIRE_PRIVATE` |
| 관리자가 고친다 | 첫 읽기가 에이전트 행 잠금이다. 경합하면 기다리지 않고 `AGENT_BUSY` | `GROUP` 이면 `AGENT_CONNECTIONS_REQUIRE_PRIVATE`. 주인은 바꿀 수 없다 |
| 주인이나 관리자가 지운다 | 주인의 사용자 행, 에이전트 행 차례로 잠근다. 주인이 그 사이 바뀌었으면 `AGENT_BUSY` | 바인딩을 모두 뗀 뒤 profile 을 거둔다. 떼거나 거두다 실패하면 지우지 않고 그 오류를 돌려준다 |

사람이 만든 profile 은 지워도 거두지 않는다. 그래서 지우기가 먼저 떼지 않으면 그 profile 에 플러그인 서버와 값이 남는다.

### 바인딩의 반영 맞추기

연결 확인, 반영 예정 확인, 정의 어긋남 점검, 관리자 다시 확인이 바인딩마다 한다. 결과는 `READY` 거나 `ResyncOutcome` 의 까닭 하나와 함께 `PENDING` 이다.

다시 보내는 설치는 소유 기록의 실행 정의가 지금 manifest 와 다르다는 이유로 거절하지 않는다.
설정의 서버 정의가 소유 기록과 같을 때만 그 플러그인을 새 manifest 의 실행 정의(로컬은 command, args, env, 원격은 url, headers)로 다시 설치하고, 연결 값과 같은 profile 의 다른 플러그인은 유지한다.
입력 칸의 env 이름이 바뀌면 옛 env 줄을 지우고 같은 값을 새 이름에 쓴다. 새 이름이 이 바인딩이 소유하지 않은 설정과 겹치면 409 다.
운영자가 서버를 바꾸거나 지웠으면 409 다. MCP 서버 이름을 바꾸는 것은 이 재설치로 옮기지 않는다.
조회와 실행, probe 는 늘 지금 manifest 와 맞는지 보므로 재설치 전의 낡은 정의로 실행하지 않는다.

**뗀 이름을 다시 붙이면 probe 가 통과해도 재시작을 기다린다.**
`READY` 는 probe 가 새로 띄운 프로세스에서 도구를 확인했다는 뜻이고, gateway 가 쥔 연결의 정의까지 확인한 것은 아니다.
떼기와 다시 붙이기가 MCP 설정 맞추기 한 주기 안에 끝나면 gateway 는 이름이 계속 있다고 보고 옛 연결을 쓸 수 있다. 떼기 뒤에는 옛 정의와 비교할 수도 없다.

| 갈리는 지점 | 처리 |
| --- | --- |
| 껐다 켜기 단계다 | 연결 확인과 반영 예정 확인, 정의 어긋남 점검은 설치를 보내지 않고 `CYCLE_PENDING` 으로 둔다. 등록은 꺼진 동안 끈 채로 새 값을 쓴다. 관리자 다시 확인은 아래 「관리자 다시 확인」 이 갖는다 |
| 재시작 대기이거나 반영 예정 시각이 아직 오지 않았다 | 연결 확인과 반영 예정 확인은 설치를 다시 보내지 않고 `PENDING` 으로 둔다. 관리자 다시 확인은 재시작이 끝났다고 보고 재시작 대기에도 보내지만, 반영 예정 시각 전이면 보내지 않는다. gateway 가 서버를 연결하기 전에 probe 만 통과해 `READY` 가 되는 것을 막는다 |
| 카탈로그에서 빠진 플러그인다 | 서버를 확인할 수 없어 다시 보내지 않고 `PENDING` |
| 바인딩의 서버 이름이 비었다 | manifest 로 채운다. 마이그레이션이 만든 옛 바인딩이 그렇다 |
| 다시 보낸 설치가 재시작이나 `reload_pending` 을 요구한다 | 그 시각으로 대기나 반영 예정을 새로 적고 멈춘다 |
| 다시 읽은 설치가 켜져 있고 configured 이며 `policy_hook` 이 참이고 바인딩 방식이며, probe 가 도구를 냈다 | `READY`. 재시작 대기와 반영 예정을 함께 비우고 선언하지 않은 도구 수를 연결에 적는다. 켜진 내장 도구는 보지 않는다. 붙인 에이전트의 도구는 주인이 정한다 |
| 외부 호출이 실패한다 | 예외로 알리지 않고 그 바인딩만 `PENDING` 으로 둔다. 부른 쪽이 실패를 모아 `CONNECTOR_OPERATION_FAILED` 로 끝낸다 |

재설치에서 어긋난 칸 이름과 실패 단계, 플러그인 id, 예외 종류만 로그에 남긴다. env 값과 경로, 비밀값, 예외 본문은 남기지 않는다.

### 반영 예정 확인

재시작 없이 반영될 바인딩 설치를 Control Plane 이 스스로 확인한다([ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md)).
`ConnectorBindingApplier.applyDue` 가 `assistant.connector.binding.apply-cron` 마다 예정 시각이 지난 바인딩을 읽고, 바인딩마다 연결 사용자 행, 에이전트 행 차례로 잠근 뒤 다시 읽는다.

| 갈리는 지점 | 처리 |
| --- | --- |
| 그 사이 지워졌거나 재시작 대기가 됐거나 예정이 미뤄졌다 | 건너뛴다 |
| 연결 사용자가 없거나 에이전트가 지워졌거나 주인이 연결 사용자와 다르다 | 비운 예정만 저장하고 건너뛴다. 그대로 두면 매 주기 다시 집는다 |
| 카탈로그를 읽지 못한다 | 바인딩을 `PENDING` 으로 두고 실패 표시(`apply_failed_at`)와 비운 예정을 함께 커밋한다. 예외로 끝내면 트랜잭션이 되돌려져 예정이 살아난다 |
| probe 가 실패해 `PENDING` 이 된다 | 실패 표시를 남기고 다시 부르지 않는다. 사용자의 연결 확인이나 관리자 다시 확인이 다시 맞추고 표시를 비운다 |
| 다시 보낸 설치가 또 `reload_pending` 이다 | 반영 맞추기가 새 시각을 적는다 |
| 한 바인딩이 실패한다 | 경고 로그를 남기고 다음 바인딩으로 간다 |

이 확인은 gateway 의 연결을 직접 보지 못한다. probe 가 성공해도 gateway 쪽 연결만 실패한 경우는 첫 실제 호출의 오류로 드러난다.

### 정의 어긋남 점검

manifest 가 바뀐 뒤 설치가 다시 보내지지 않은 바인딩을 Control Plane 이 찾아 다시 맞춘다([ADR-20261009 / connector-install-drift](../../../adr/ADR-20261009-connector-install-drift.md)).
`ConnectorBindingApplier` 가 `assistant.connector.binding.drift-cron` 마다 `READY` 바인딩을 앞 주기가 멈춘 번호 뒤부터 `assistant.connector.binding.drift-batch` 개씩 읽는다. 배포나 플러그인 동기화 뒤 운영자가 할 일은 없다.

| 갈리는 지점 | 처리 |
| --- | --- |
| 설치 상태를 읽지 못한다 | 경고 로그를 남기고 건너뛴다 |
| "바인딩의 반영 맞추기" 의 설치 판정을 통과하고, 금융 보호를 선언한 플러그인이면 설치된 guard 의 선언 해시가 지금 카탈로그와 같다 | 어긋나지 않았다. 연속으로 센 값을 지운다. 해시가 다르면 `GUARD_STALE` 로 어긋남이다 |
| 어긋났다 | 플러그인 id 와 어긋난 조건 이름을 로그에 남기고, 반영 예정 확인과 같은 차례로 잠근 뒤 다시 맞춘다. 서버 정의가 바뀌므로 대개 껐다 켜기 단계가 되고, `fos-ctx` 가 바뀌었으면 재시작 대기가 된다 |
| 잠근 뒤 다시 읽으니 지워졌거나 `READY` 가 아니다 | 건너뛴다 |
| 다시 맞춰 `READY` 가 된 뒤 또 어긋나기를 연속 상한만큼 되풀이했다 | 설치를 보내지 않고 `PENDING` 과 실패 표시로 둔다. 상한은 `ConnectorBindingApplier` 가 갖는다 |
| 다시 맞춘 바인딩이 재시작 대기, 껐다 켜기, 반영 예정, `PENDING` 으로 남았다 | 점검은 알리지 않는다. 실패 표시나 대기 시각으로 「관리자 알림」 이 맡는다 |

다시 맞춘 바인딩은 `READY` 가 아니어서 다음 주기의 대상이 아니다. 그래서 같은 어긋남에 설치를 되풀이해 보내지 않는다.
점검 위치와 연속 횟수는 JVM 메모리에 둔다. Control Plane 이 한 대라는 전제다.

### 껐다 켜기

이미 있던 서버의 정의나 값이 바뀐 설치와 뗀 이름을 다시 붙인 설치는 공유 gateway 를 재시작하지 않고 그 profile 의 그 서버만 껐다 켠다([ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md)).
`ConnectorBindingCycles` 가 반영 예정 확인과 같은 주기에 돈다. `IDLE_WAIT` 바인딩은 주인의 실행이 비거나 `assistant.connector.binding.cycle-idle-max`(10분)가 지나면 끄기 설치를 보내고, `OFF` 바인딩은 `apply-delay` 가 지나면 보통 설치로 켠다. 켠 설치의 반영 예정은 반영 예정 확인이 `READY` 로 만든다.
단계는 보낸 요청이 아니라 설치의 답이 정하고, 자동 시도가 실패하면 실패 표시를 남기고 다시 집지 않는다. 단계 표와 실패 처리는 [연결 반영 자동화 설계](design.md) 가 갖는다.

### 재시작 감지

재시작 대기 바인딩은 공유 gateway 가 다시 뜬 것을 Control Plane 이 알아채고 스스로 반영 맞춘다([ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md)). 재시작은 운영의 배포 단계와 정기 작업이 한다.
`ConnectorGatewayRestarts` 가 반영 예정 확인과 같은 주기에 돈다. 실패 표시가 없고 껐다 켜기 단계가 아니며 반영 예정 시각이 없거나 지난 재시작 대기 바인딩이 있을 때만 대시보드 plugin 의 `GET /api/gateway` 로 기동 시각을 읽는다.
`restart_required_since`(결과 트랜잭션 시각)가 기동 시각보다 2초 넘게 앞선 바인딩마다 잠근 뒤 다시 확인하고 `afterRestart` 로 반영 맞추기를 돌린다. 자동 경로라 실패하면 실패 표시를 남긴다.

| 갈리는 지점 | 처리 |
| --- | --- |
| 기동 시각을 읽지 못한다(404, `null`, 실패) | 아무것도 바꾸지 않는다. 읽히던 것이 못 읽히게 되면 경고 한 줄, 다시 읽히면 info 한 줄을 남긴다 |
| 대기가 기동 시각 뒤에 생겼다 | 그 gateway 는 옛 파일로 떴다. 대기로 남아 다음 재시작이 맡는다 |
| 카탈로그를 읽지 못한다 | 이번 주기를 건너뛴다. 대기는 그대로 남는다 |
| 에이전트가 지워졌거나 주인이 연결 사용자와 다르다 | 건너뛴다 |

### 관리자 알림

`ConnectorBindingAlerts` 가 반영 예정 확인과 같은 주기의 마지막에 돈다([ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md)).
`admin_notified_at` 이 빈 `PENDING` 바인딩 가운데 실패 표시가 있거나 `waiting_since` 에서 `assistant.connector.binding.admin-alert-after`(24시간)가 지난 것을 바인딩마다 잠근 뒤 다시 확인하고, 연결 주인의 그룹의 차단되지 않은 관리자마다 `CONNECTOR_REINSTALLED` 알림 한 건을 남긴다. 본문은 「연결 반영 확인」 에서 「다시 확인」 을 누르라고 쓴다.
자동으로 끝날 대기(껐다 켜기, 재시작 대기, 반영 예정)에는 바로 알리지 않는다. 한 대기에 한 번만 보내고, `READY` 나 사람이 시작한 설치가 두 칸을 비워 새 대기를 처음부터 센다. 칸의 뜻은 [`data-schema.md`](../../../../backend/docs/data-schema.md) 가 갖는다.

### 관리자 다시 확인

화면의 단추 이름은 「다시 확인」 이고 API 경로(`.../confirm`)와 응답은 그대로다.
실패 표시가 있던 바인딩을 다시 확인했는데 또 실패하면 실패 표시를 다시 남긴다. 사용자 화면이 계속 실패를 보이고 관리자 알림 대상이 된다.
재시작 감지가 실패 표시를 남긴 재시작 대기 바인딩과, gateway 기동 시각을 읽지 못하는 동안의 재시작 대기 바인딩을 관리자가 다시 확인한다. `fos-ctx` 갱신과, `cycle_available` 을 답하지 않는 옛 대시보드 plugin 의 값 교체가 재시작 대기가 된다.
껐다 켜기 단계의 바인딩에 누르면 실패 표시를 비우고 그 단계의 다음 설치(`IDLE_WAIT` 면 끄기, `OFF` 면 켜기)를 실행을 기다리지 않고 바로 보낸다. 응답은 아직 반영 중이라는 `CONNECTOR_APPLY_SCHEDULED` 다.
반영 예정 확인이 실패해 남았거나 정의 어긋남 점검이 `PENDING` 으로 둔 바인딩도 관리자가 눌러 다시 확인한다.

에이전트 번호와 주인은 트랜잭션 밖에서 읽는다. 트랜잭션의 첫 읽기가 잠금이어야 MySQL 의 REPEATABLE READ 에서 등록이 커밋한 재시작 시각을 보기 때문이다.
그 뒤 주인의 사용자 행, 에이전트 행을 붙이기와 같은 차례로 잠근다.

| 갈리는 지점 | 결과 |
| --- | --- |
| 잠근 뒤 그 에이전트의 주인이 바뀌었다 | `AGENT_BUSY` |
| 지금 주인이 관리자와 같은 그룹이 아니다 | `AGENT_NOT_FOUND`. 403 과 404 가 갈리면 다른 그룹의 에이전트 코드가 있는지 드러난다 |
| 바인딩의 재시작 시각이 본문의 `restartRequiredSince` 보다 늦거나 본문이 비었다 | `CONNECTOR_RESTART_AGAIN`. 관리자가 목록을 본 뒤에 다시 설치돼 재시작한 gateway 가 아직 보지 못했을 수 있다 |
| 재시작 대기 줄(껐다 켜기 단계가 아니다)이고, 잠그기 전에 읽은 gateway 기동 시각이 대기 시각보다 2초 넘게 늦지 않다 | `CONNECTOR_RESTART_NOT_DONE`. 아무것도 바꾸지 않는다. 재시작 없이 눌러 옛 값으로 `READY` 가 되는 것을 막는다. 기동 시각을 읽지 못하거나, 마이그레이션이 대기 시각을 채우지 못한 옛 바인딩이면 이 확인을 건너뛰고 지금처럼 진행한다 |
| 시작한 설치의 결과를 아직 적지 않았다(시도가 10분 안에 시작됐다) | `CONNECTOR_APPLY_SCHEDULED`. 새 시도가 진행 중인 설치의 결과를 버리지 않게 한다. 관리자 목록도 이 줄에는 단추를 보이지 않는다 |
| 바인딩에 재시작 시각이 없다 | 본문을 보지 않는다. 재시작이 필요 없던 바인딩의 다시 확인이다 |
| 반영 맞추기 뒤에도 `READY` 가 아니다 | 바인딩 상태를 커밋한 뒤 까닭별 오류로 끝낸다. 외부 호출 실패만 `CONNECTOR_OPERATION_FAILED` 이고, 대응은 `ConnectorErrors.notApplied` 가 갖는다 |

### 동시 요청과 잠금

- 같은 사용자의 등록, 확인, 해제, 붙이기, 떼기, 승인은 각 저장 단계에서 사용자 행 잠금으로 순서대로 처리한다. 그래서 승인이 본 바인딩은 커밋할 때까지 떼어지지 않는다
- 붙이기, 떼기, 관리자 다시 확인, 반영 예정 확인, 지우기는 사용자 행을 먼저, 에이전트 행을 다음에 잠근다. 공개 범위 변경과 관리자 수정도 같은 에이전트 행을 잠그므로, 동시에 와도 한쪽이 다른 쪽의 커밋을 보고 판정한다
- 바인딩의 `desired_enabled` 는 이번 설치가 끝까지 성공해 활성화 후보가 되었는지를 뜻한다. 설치를 보내기 전에 거짓으로 두고 성공한 뒤에만 참으로 둔다
- 외부 호출이 실패하면 `PENDING` 을 커밋한다. 이전 값으로 실행할 수 있는 상태로 되돌리지 않는다
- DB 커밋 자체가 실패하면 이미 반영한 설치는 되돌리지 못한다. 다시 등록하거나 연결 확인을 눌러 상태를 맞춘다
- 지우기가 profile 에서 뗀 뒤 행 삭제가 실패해 되돌려지면 행은 남고 profile 에서는 떼어진 상태다. 다음 연결 확인이 설치가 configured 가 아닌 것을 보고 그 바인딩을 `PENDING` 으로 둔다

### 설치 호출의 커밋 경계

등록, 연결 확인, 붙이기, 관리자 다시 확인과 예약·드리프트 확인은 같은 설치 경계를 쓴다.
`ConnectorInstallAttempts`가 트랜잭션 경계를 맡고 `ConnectorBindingInstalls`가 불변 입력으로 외부 호출을 실행한다.

1. 시작 트랜잭션은 소유 사용자, 에이전트 순서로 잠근 뒤 바인딩을 다시 읽는다. 관리자 확인과 예약·드리프트도 소유자의 접근 철회를 확인한다. 바인딩마다 새 `install_attempt_id`와 `PENDING`을 적고 설치 입력을 반환한다. 설치를 보낼 때는 `desired_enabled=false`로 내리고, 재시작·반영 예정만 기다리는 확인은 기존 의도를 유지한다.
2. 시작을 커밋한 뒤 DB 트랜잭션 밖에서 설치, 상태 조회와 probe를 실행한다. 입력에는 커밋된 연결 revision과 profile, credential, 연결 id 와 manifest의 선언만 담는다. JPA 엔티티와 lazy 참조는 넘기지 않는다.
3. 결과 트랜잭션은 같은 잠금 순서로 현재 바인딩을 다시 읽는다. 접근 권한·소유자·profile·credential·연결 상태와 revision·시도 UUID가 모두 맞을 때만 결과를 적고 UUID를 비운다.

늦은 성공과 실패, 중복 결과는 새 시도를 덮거나 지운 바인딩을 다시 만들지 못한다.
새 붙이기의 명시적 거절도 현재 시도만 지우며, 외부 설치를 뒤늦게 떼는 정리 호출은 하지 않는다.
연결 revision은 시작 단계에서 DB의 마이크로초 정밀도로 단조 증가하며 결과 단계에서는 바꾸지 않는다.
verify를 보내기 전에 본 revision이 달라졌으면 이전 계정의 성공과 실패를 버리고 지금 연결을 돌려준다.
응답을 잃거나 결과 저장이 실패하면 커밋된 `PENDING`을 남기고 기존 연결 확인으로 복구한다.
옛 바인딩의 설치 전 상태 조회가 실패하거나 꺼진 설치를 보면, 결과 CAS를 통과한 시도만 기존 활성화 의도를 복원한다.
설치 요청을 보낸 뒤 실패했으면 의도를 복원하지 않는다. 어느 경우든 반영 확인 전에는 `PENDING`이라 도구를 허용하지 않는다.
드리프트 처리 횟수는 결과 커밋 뒤에만 증가한다.

callback이 없는 vault 저장·가져오기·삭제와 detach 자체는 기존 잠금과 부분 해제 계약을 유지한다.
진행 중인 설치 HTTP는 떼기나 에이전트 삭제·정리를 기다리게 하지 않는다.
떼기가 외부 설치와 바인딩 행을 지운 뒤 앞선 설치가 늦게 성공하면 profile에 행 없는 설치가 남을 수 있다.
에이전트 정리로 행이 사라진 경우도 결과는 버리지만 외부 설치를 자동으로 지우지는 않는다.
정책 hook은 실행의 에이전트에 붙은 바인딩을 찾지 못하면 차단하며, 남은 설치만으로 도구 권한이 생기지는 않는다.
앞선 성공 뒤 무조건 detach를 보내면 다시 붙인 새 설치까지 지울 수 있어 정리 호출을 추가하지 않는다.
외부 설치까지 원자적으로 정리하려면 Hermes가 설치의 식별자를 대조하는 조건부 설치·삭제 계약을 제공해야 한다.
현재 시도 UUID는 DB 안에서만 쓰므로, 지금 계약은 DB 권한 차단까지 보장하고 남은 외부 상태의 자동 정리는 보장하지 않는다.
READ·WRITE의 설치, 재시작 대기와 반영 예정 계약은 그대로이며 FINANCIAL·DESTRUCTIVE는 계속 `RISK_NOT_OPEN`이다.

### guard 설치와 지원 확인

시작 트랜잭션은 카탈로그의 `execution_guard`를 기존 선언 검사기로 검증하고 protocol과 전체 manifest SHA를
불변 설치 입력에 캡처한다. 선언이 없으면 기존 5인자 설치를 쓴다. 선언이나 SHA가 잘못됐으면 설치를 보내지 않는다.
설치 입력에는 엔티티와 가변 JSON을 보관하지 않으며, 일반 바인딩의 유효한 선언만 6인자 `bindConnector`에 연결한다.

`bind.guard`는 `v`, `protocol`, `bindingId`, `connectionId`, `connectionUpdatedAt`, `manifestSha256`만 갖는다.
번호는 문자열이고 연결 revision은 시작 트랜잭션이 커밋한 값이다. 시도 UUID와 바인딩 revision, nonce는 설치 wire에 넣지 않는다.
manifest가 바뀌면 새 설치 시도가 새 SHA를 캡처하며 과거 verified를 재사용하지 않는다.

| 순서 | 관측하는 상태 |
| --- | --- |
| 시작 커밋 | 새 시도와 `PENDING`, 커밋된 연결 revision |
| Python 설치 callback | 실제 support가 `409`로 거절하고 plugin은 `pending`을 반환 |
| 설치·상태·probe와 결과 CAS | 재시작·반영 예정 계약에 따라 현재 시도만 `READY`로 전이 |
| READY 뒤 상태 조회 | 새 nonce로 실제 support를 확인하고 일치하면 `verified` |

READY 이전의 verified를 설치 완료 조건으로 요구하지 않는다. 지원 확인 실패는 금융 차단 상태이며 일반 설치의
configured·enabled·mode·policy hook과 probe 판정을 대신하지 않는다. verified도 거래 권한이 아니므로
금융 도구의 exclude와 상시 허락 없음, `RISK_NOT_OPEN`을 유지한다.
실제 Spring MVC·DB와 Python 설치·상태·support 소비자의 왕복은 H2와 새 Flyway MySQL DB에서 같은 시험으로 확인한다.
왕복 fixture의 전송 계수는 그 Python 프로세스의 urllib 요청 시도만 관측한다.
loopback 대역의 인증 경로(`/oauth/token`) POST와 금융 경로(`/financial/orders`) POST·DELETE를 따로 센다.
support POST와 다른 경로는 금융 계수에 넣지 않으며, 독립 loopback 수신 회귀가 각 1회 요청의 증가를 확인한다.
연결 실패도 시도로 세지만 MCP 자식과 다른 HTTP 라이브러리의 전송은 관측하지 않는다.
운영 배포와 실제 실행 왕복의 확인 절차는 `fos-home-infra`가 소유한다.

### 재시작

이미 떠 있는 MCP 프로세스는 env 파일이 바뀌어도 옛 값을 쓴다.
바인딩 설치가 `restart_required`, `plugin_updated`, `reload_pending` 을 돌려받는 조건은 [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 플러그인 표가 갖는다.
profile 하나의 MCP 를 다시 붙이는 다른 경로를 쓰지 않는 까닭은 [ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md) 의 "대안 기각" 이 갖는다.

- 공유 gateway 재시작은 사용자 요청에서 실행하지 않는다
- 저장된 대기 값과 설치 응답의 `restart_required`, `plugin_updated` 는 논리 OR 로 누적한다. 도중 호출이 실패해도 앞선 참을 보존한다
- 토큰 폐기는 사용자가 그 서비스에서 한다. 폐기하면 다음 요청부터 거절되므로 재시작을 기다리지 않고 외부 접근을 막을 수 있다
- 배포한 뒤 확인할 것은 [도구 hook 과 승인](../../../../hermes/docs/contract/tool-hooks.md#배포한-뒤-확인할-것) 의 "배포한 뒤 확인할 것" 에 모았다

## 대시보드 plugin 계약

카탈로그 도구의 `arg_labels`는 도구별 승인 인자 표시 이름이다.
정책과 분리한 `tool_arg_labels`를 카탈로그에서만 합치며 DB와 설치 정책에는 저장하지 않는다.
현재 도구 이름과 정확히 맞추고, 가린 인자 객체에 그대로 남은 원래 키의 표시 이름만 승인 조회·승인·거절 응답의 `argLabels`로 전달한다.
검증과 옛 응답 호환은 [승인 인자 표시 이름](../connector-policy/flow.md#승인-인자-표시-이름)이 갖는다.

Control Plane 이 대시보드 plugin(`hermes/plugins/dashboard-profile-api`)의 플러그인 경로에 기대는 약속이다.
경로마다의 요청과 응답, 바인딩 표식은 [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 「dashboard-profile-api 가 여는 것」 과 그 아래 「플러그인」 이 갖는다. 카탈로그를 읽는 쪽은 `HttpHermesConnectorClient` 다.

설치는 일반 에이전트의 profile 에 연결을 붙이는 **바인딩 설치** 하나다([ADR-20261204 / connector-binding](../../../adr/ADR-20261204-connector-binding.md)).
`PUT /api/connectors` 는 `enabled: true` 일 때 `bind: {vault}` 를 반드시 받고, 없거나 모양이 맞지 않으면 400 이다. `enabled: false` 는 `bind` 없이 그 바인딩을 뗀다.

- 원격 플러그인의 `bind.relay_url` 은 그 바인딩의 Control Plane 중계 주소다. plugin 은 값 사본 없이 그 주소를 가리키는 헤더 없는 정의를 쓴다. 중계가 원격 서버에 붙을 주소와 헤더 틀은 카탈로그의 `remote` 로 받는다. 모양과 옮기기의 purge 본문은 plugin README 와 [사용자 비밀값 보관 설계](../../platform/user-secret-store/design.md) 의 "PR3 원격 중계" 가 갖는다
- `bind.cycle` 은 `"off"` 만 받는다. 답의 `cycle_available`, `cycle_off` 가 없는 옛 응답은 거짓으로 읽는다([ADR-20261204 / connector-apply](../../../adr/ADR-20261204-connector-apply.md)). 뜻은 위 "껐다 켜기" 와 plugin README 가 갖는다
- `call` 은 `options.tool` 과 `verify.tool` 만 받고 디스크에 쓰지 않는다. 칸 값은 Control Plane 이 넣은 본문의 `values` 에서만 온다
- `call` 과 `tools` 의 시간 제한과 동시 한도는 `CONNECTOR_CALL_TIMEOUT_SECONDS`, `CONNECTOR_CALL_LIMIT` 이다. 넘거나 차 있으면 기다리지 않고 `unavailable` 이다
- 카탈로그의 `icon`, `link`, `readme_url`은 Control Plane이 [플러그인 만들기](../../../../connectors/README.md)의 「아이콘과 링크」 규칙으로 다시 검사하고, 어긋난 칸만 null로 읽는다
- Control Plane은 웹에 `readmeUrl`, `linkKind`를 전달한다. 옛 응답의 README 주소는 null이고, `link_kind`가 없거나 `project`, `own`이 아니면 `service`로 읽는다. 목록 카드와 상세 머리는 `link`를 "공식 사이트", "프로젝트 GitHub", "서비스 열기"(`own`)로, `readmeUrl`을 "플러그인 README"로 표시하고 각각 새 탭으로 연다. 두 링크와 카드의 도구 수와 위험도별 수는 "자세히" 로 접어 두고 펼쳐야 보인다. 다만 `own`의 `link`는 목록 카드 아래 "서비스 열기" 단추로 바로 보이고 "자세히" 에는 넣지 않는다. 에이전트 화면의 연결 줄에 있는 도구 수도 같다
- 카탈로그의 `owned_sites` 는 맡는 사이트가 있을 때만 온다. 없거나 모양이 틀리면 빈 목록으로 읽고 플러그인은 카탈로그에 남긴다. 대화의 사이트 연결이 이 칸으로 맡는 플러그인을 찾는다([ADR-20261203 / plugin-owned-sites](../../../adr/ADR-20261203-plugin-owned-sites.md))
- 카탈로그의 `single_binding` 이 없으면 거짓으로 읽고, boolean 이 아니면 카탈로그 읽기를 실패로 다룬다
- 카탈로그의 `upstream_errors` 는 `errors` 에서 `upstream: true` 를 선언한 코드 목록이다. 없거나 모양이 틀리면 외부 오류를 전달하지 않는다.
- 카탈로그의 `unknown_errors` 는 `outcome_unknown` 코드마다 선언한 `retry_key` 이름이나 null 이다. 없거나 모양이 틀리면 어느 코드도 받지 않는 것으로 읽고 플러그인은 카탈로그에 남긴다([ADR-20261013 / unknown-retry-key](../../../adr/ADR-20261013-unknown-retry-key.md))
- 운영 목록에서 빠진 플러그인도 그 profile 에 소유 기록이 남아 있으면 `enabled: false` 를 받고 그 기록이 참조하던 env 를 지운다. 소유 기록도 없으면 끌 것이 없어 `changed: false` 로 성공한다. 카탈로그에서 빠진 연결의 해제와 관리자 다시 확인이 끝까지 가게 하기 위해서다
- `GET /api/connectors` 의 `mode` 는 설치 여부와 관계없이 `bind` 다. 목록에 없는 플러그인은 설치 안 됨으로 읽는다
- 플러그인 표식만 있는 profile 의 떼기는 소유 기록에 그 항목이 없어도 `changed: false` 로 답한다. 다시 보낸 떼기가 401 로 실패하면 Control Plane 의 바인딩 행이 지워지지 않기 때문이다

**도구 목록은 설치와 Control Plane 의 도구 저장이 나눠 쓴다.**
토큰으로 부른 `PUT /api/config` 가 `platform_toolsets` 를 보내면, 소유 기록의 바인딩 항목이 설치한 서버 이름이 요청의 `api_server` 목록에 모두 있어야 한다. 하나라도 빠지면 409 다.
Hermes 처리기가 목록을 통째로 바꾸므로 조용히 지워지는 길을 남기지 않는다.
그래서 Control Plane 의 도구 저장과 스킬 게시는 붙은 플러그인 서버 이름을 함께 보낸다. 스킬 경로만 쓰는 요청은 이 검사를 하지 않는다.

### 플러그인 형식과 원격 MCP

대시보드 plugin 은 운영 목록의 디렉터리를 Claude Code 플러그인이나 Codex 플러그인으로 읽고, assistant 쪽 정보는 `assistant.json`(옛 이름 `connector.json`)에서 읽는다([ADR-20261026 / plugin-standard-format](../../../../hermes/docs/adr/ADR-20261026-plugin-standard-format.md)).
MCP 서버가 `type: http` 이면 자식 프로세스 대신 그 원격 서버에 붙고, 연결의 칸 값은 헤더로만 간다([ADR-20261026 / remote-mcp-plugin](../../../../hermes/docs/adr/ADR-20261026-remote-mcp-plugin.md)).
Control Plane 이 보는 카탈로그, 연결, 바인딩, 승인의 흐름은 전송과 무관하게 같다.
도구 오류는 `{"error": {...}}` 와 함께 원격 서버가 흔히 쓰는 맨 위 `{code, message, details}` 모양도 읽는다. 선언한 코드와 복구 계약을 넘긴다. `upstream: true` 를 선언한 코드는 제한한 외부 오류도 전한다([ADR-092](../../../adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md)).
읽기 규칙과 운영 목록 항목은 [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 「플러그인」 이 갖는다.
다른 저장소의 원격 플러그인을 받은 예는 [금융 워크벤치 플러그인](../financial-workbench/README.md) 이다.

**`assistant.json` 이 없는 표준 플러그인도 카탈로그에 `schema: 3` 으로 오른다**([ADR-20261101 / plugin-without-assistant-json](../../../../hermes/docs/adr/ADR-20261101-plugin-without-assistant-json.md)).
입력 칸은 MCP 정의의 env 와 헤더 참조에서 추론하고, 확인 도구(`verify`)는 null 이고 `tools` 는 비어 있다.
Claude Code, Codex, ChatGPT 플러그인 형식의 비교와 받지 않는 것은 그 ADR 이 갖는다.
ChatGPT 이식형 묶음의 root `plugin.json`, `mcp.json`, `skills/` 도 읽는다. `streamable-http` 는 기존 원격 전송으로 바꾸고 `auth.api_key` 의 bearer·custom header 는 입력 칸으로 만든다. 파일의 주소 대신 운영 목록의 `url` 만 쓰며, 지원하지 않는 인증이나 manifest 이름 불일치, MCP 정의 파일 중복은 항목 전체를 카탈로그에서 뺀다.

- 카탈로그는 `GET /api/connectors/catalog?include=standard` 로 청할 때만 `schema: 3` 항목을 싣는다. Control Plane 은 늘 이 query 를 붙인다. 이 query 를 모르는 옛 Control Plane 은 `verify.tool` 이 없는 항목 하나로 카탈로그 전체를 읽지 못하기 때문이다
- Control Plane 은 `schema: 3` 이면 확인 도구와 `tools` 가 비어 있고 선택지 칸이 없을 때만 읽을 수 있는 플러그인으로 다룬다
- `schema: 3` 연결의 등록과 확인은 확인 도구 대신 대시보드의 `POST /api/connectors/<id>/tools` 로 그 MCP 서버의 `tools/list` 가 성공하는지 본다. 도구는 부르지 않고, 원격 서버의 401 과 403 은 `credential_rejected` 다
- 받은 도구 이름과 읽기 표시(`readOnlyHint`)는 연결의 `listed_tools` 에 적고 확인할 때마다 덮어쓴다. 연결 응답의 `listedTools` 와 `readOnlyTools` 가 그 수다. 받는 도구는 256개까지이고, 넘으면 확인하지 못한 것(`unavailable`)으로 둔다

### 바인딩 설치

`PUT /api/connectors` 의 `enabled: true` 요청은 `bind: {vault}` 와 값의 자리(로컬은 값 받기 주소, 칸 있는 원격은 중계 주소, 그 밖의 원격은 값)로 그 profile 에 플러그인을 붙인다.
그 profile 의 Control Plane MCP 등록, 다른 도구 이름, `SOUL.md` 는 건드리지 않는다.

받는 profile 의 조건이다. 하나라도 어기면 409 이고 파일이 하나도 바뀌지 않는다. 표식이 없으면 401 이다.

- `platform_toolsets.api_server` 목록이 있고 그 안에 Control Plane MCP 가 있다. 목록이 없는 profile 에 이름 하나만 든 목록을 만들면 내장 도구와 Control Plane MCP 가 모두 닫히고, MCP 이름이 없던 목록에 이름을 더하면 운영자의 다른 MCP 서버가 막히기 때문이다
- `fos-ctx` 가 켜져 있다. 설치는 plugin 파일만 맞추고 profile 의 plugin 설정은 쓰지 않으므로, 꺼진 profile 에 붙이면 도구 호출이 판정 없이 나간다. 이 조건은 새로 붙일 때만 본다. 이미 붙은 플러그인의 재설치는 받고, 그 바인딩은 `policy_hook` 이 거짓이라 `PENDING` 에 남는다
- 플러그인의 env 이름, 서버 이름, 스킬 디렉터리가 그 플러그인의 소유 기록 없이 이미 있거나 다른 것과 겹치지 않는다
- manifest 가 `sandbox_required` 를 선언했으면 그 profile 이 실행 공간 정책에 있다. 아니면 409 `sandbox_unavailable` 이다. 다시 설치할 때도 보므로 정책에서 빠진 profile 의 바인딩은 그때 `PENDING` 이 된다([ADR-20261008 / connector-binding-guards](../../../adr/ADR-20261008-connector-binding-guards.md))

원격 플러그인에 보낸 값의 키 가운데 지금 칸 선언에 없는 것은 버린다. 칸을 뺀 플러그인의 연결도 연결 확인으로 다시 설치되게 하려는 것이다. 남은 값이 칸 선언과 맞지 않으면 400 이다.

Control Plane 은 바인딩을 붙이거나 뗄 때 그 에이전트의 `sandbox_owner` 를 보낸다. 대시보드는 그 값으로 기존 docker 셸의 플러그인 설치본 마운트를 갱신한다.
보내기 전에 그 주인의 첨부 디렉터리를 최선 노력으로 만들고, 만들지 못해도 요청을 보낸다. 첨부나 새 셸 마운트가 필요한 붙이기는 첨부 경로 검사를 통과해야 한다. 일반 플러그인은 첨부 검사에 실패해도 기존 셸 설정으로 붙일 수 있다.
manifest 가 선언한 주인 env 는 plugin 이 서버 정의에 직접 넣는다.

| 선언 | 넣는 값 | 갈리는 지점 |
| --- | --- | --- |
| `owner_attachments_env` | 그 주인의 첨부 디렉터리([ADR-20261007 / connector-owner-attachments](../../../adr/ADR-20261007-connector-owner-attachments.md)) | 정책이 없거나 디렉터리를 중간 링크 없이 확인하지 못하면 409 `sandbox_unavailable` 이고 붙이기는 `AGENT_SANDBOX_UNAVAILABLE` 이다 |
| `owner_output_env` | 그 profile 과 플러그인의 출력 디렉터리([ADR-20261008 / connector-output-files](../../../../hermes/docs/adr/ADR-20261008-connector-output-files.md)) | 만들 수 없으면 빈 값을 넣고 붙이기는 그대로 한다. 플러그인은 파일 출력만 거절한다. 떼면 그 디렉터리를 지운다 |
| `owner_browser_env` | 그 바인딩의 표식을 실은 중계 주소([ADR-20261008 / browser-gateway-token](../../../../backend/docs/adr/ADR-20261008-browser-gateway-token.md)) | 중계가 꺼졌으면 빈 값이다. 같은 바인딩은 늘 같은 주소를 받으므로 재설치가 서버 정의를 바꾸지 않아 `restart_required` 가 참이 되지 않는다 |

붙이고 뗄 때의 파일 변경에서 지켜야 하는 것이다.

- 붙이기는 한 묶음으로 쓰고 실패하면 이 요청이 쓴 파일만 되돌린다. 쓰기 전에 설정, 소유 기록, 이름 대응 파일, 뗀 서버 기록을 떠 두되 `.env` 와 스킬 파일은 떠 두지 않는다
- 스킬은 plugin 의 스킬 디렉터리를 그 profile 의 `skills/` 로 복사한다. 앞머리가 환경 값이나 자격 증명 파일을 요청하는 스킬이 있으면 그 플러그인을 카탈로그에 내지 않는다([ADR-086](../../../adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md))
- `assistant.json` 의 `agent_skills` 가 선언한 에이전트용 스킬도 같이 복사하되, 셸 env 를 요구하는 스킬은 그 에이전트의 셸 설정이 이름을 모두 넘길 때만 복사한다. 빠진 스킬은 응답의 `skipped_skills` 로 낸다. 요구와 결정은 [에이전트용 스킬 스펙](../../agent/agent-skill/spec.md) 이 갖는다
- 떼기는 소유 기록을 지금 manifest 와 견주지 않고 형식만 본다. 운영자가 실행 정의를 바꾼 뒤에도 떼어야 `.env` 에 비밀이 남지 않는다. 기본 key 는 지우지 않는다
- 떼기는 서버를 이름 대응에서 빼지 않고 뗀 서버 기록에 남긴다. 까닭은 [플러그인 도구 정책](../connector-policy/flow.md) 의 "이름 대응" 이 갖는다
- 서버 정의나 이름 대응이 지금 manifest 와 어긋난 바인딩 항목은 그 항목만 `configured: false` 이고 `policy_hook` 을 거짓으로 만들지 않는다. 같은 profile 의 다른 플러그인은 붙이기, probe, 실행이 그대로 된다([ADR-20261009 / connector-install-drift](../../../adr/ADR-20261009-connector-install-drift.md))

### 연결 값을 두는 곳

연결의 칸 값의 원본은 `connector_connection` 의 암호문 칸이다. 주인의 데이터 key 로 감싸고, 비밀이 아닌 칸 값과 비밀 칸의 앞부분은 지금처럼 `fields` 에도 둔다.
모양, 실행기가 값을 받는 길, 배포 때 옮기기는 [사용자 비밀값 보관 설계](../../platform/user-secret-store/design.md) 가 갖는다.

- **로컬 플러그인**: 바인딩 설치에 값 대신 값 받기 주소(`bind.values_url`)를 보내 값 없는 중계 정의로 붙인다. 실행기는 도구 호출의 일회용 값 표식으로 `POST /internal/connector-values` 에서 값을 받는다. 값을 바꿔도 정의가 그대로라 재설치와 재시작 대기가 없다
- **원격 플러그인**: 칸 있는 원격 플러그인은 그 바인딩의 Control Plane 중계 주소(`bind.relay_url`, `/internal/connector-relay/r<바인딩 번호>.<서명>`)로 붙여 사본이 없다. 중계는 도구 호출의 값 표식을 값 받기와 같이 확인한 뒤에만 헤더 값을 넣는다. 등록과 연결 확인이 원격 서버의 `initialize` 와 `tools/list` 결과를 `relay_tools` 에 둔다. 마지막 목록이 없는 옛 원격 연결과 칸 없는 원격 플러그인은 지금처럼 설치 본문에 값(`bind.values`)을 넣는다. 옛 원격 연결은 배포 뒤 옮기기가 마지막 목록을 쓰고 원격 purge 로 중계 정의로 바꾼다
- **실행 밖 호출**: 확인, 선택지, 브리핑 줄, 사건 감지, 원고 스냅샷, 승인 실행, 금융 준비는 Control Plane 이 요청 본문에 그 연결의 값을 넣는다
- **암호문이 없는 연결**: 보관 파일로 확인하거나 실행 밖에서 부르지 않는다. 바인딩은 `bind.vault` 만으로 설치를 보내고 대시보드가 400 으로 거절한다. 다시 등록하면 풀린다

대시보드는 옛 보관 파일과 OAuth 파일을 쓰지도 읽지도 않는다. 남은 파일은 대시보드가 기동 때 세어 알리고, 옮기기의 purge 가 그 연결의 남은 파일을 이름으로 지운다([`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 "실행기 정의와 옛 보관 파일"). 옛 암호화 결정은 [ADR-20261103 / connector-vault-key](../../../../hermes/docs/adr/archive/ADR-20261103-connector-vault-key.md) 에 남아 있다.
옮기기가 값을 옮기지 못한 연결은 `PENDING` 과 "다시 연결 필요"(`auth.reconnectRequired`)로 두고 파일은 남긴다. 화면은 직접 입력 연결에도 "값을 다시 넣어 연결해 주세요" 를 보이고, 다시 등록하거나 다음 주기에 옮겨지면 표시가 지워진다.
**이전 이미지로 되돌리면 옮긴 연결은 다시 등록한다.** 평문으로 되돌리는 경로는 두지 않는다.

## MCP SDK 계약

대시보드 plugin 의 `call` 은 공식 `mcp` Python SDK 로 플러그인 서버를 부른다. plugin 은 SDK 를 스스로 설치하지 않고 Hermes 가 설치한 버전을 쓴다.

- **지원 범위는 `mcp>=2.0,<3` 이다.** 검사는 `mcp==2.0.0` 으로 돈다
- plugin 이 기대는 이름은 `mcp.ClientSession`, `mcp.StdioServerParameters`, `mcp.client.stdio.stdio_client`, `ToolAnnotations.read_only_hint`, `CallToolResult.structured_content`, `CallToolResult.is_error`, `CallToolResult.content` 다. 원격 MCP 플러그인을 위해 `mcp.client.streamable_http.streamable_http_client`(`http_client` 인자를 받는다)와 `httpx2.AsyncClient` 도 기댄다
- 1.x 는 이 속성을 `readOnlyHint`, `structuredContent`, `isError` 로 둔다. 1.x 에서 `is_error` 를 기본값으로 읽으면 도구 오류가 성공으로 읽힌다. 그래서 plugin 은 속성을 직접 읽고, 이름이 없으면 실패한다
- plugin 은 올라올 때와 `call` 마다 SDK 버전과 위 속성을 확인한다. 범위 밖이거나 속성이 없으면 자식을 띄우지 않고 `unavailable` 로 답하며, 버전과 까닭을 운영 로그 한 줄로 남긴다
- `call` 이 예외로 실패하면 묶음 예외(`ExceptionGroup`)를 풀어 가장 안쪽 예외의 종류와 SDK 버전을 로그에 남긴다. 예외 본문과 칸 값은 남기지 않는다
- Hermes 는 `mcp` 를 정확한 버전 하나로 고정하므로 이 값은 Hermes 이미지를 올릴 때만 바뀐다. 올릴 때 확인할 것은 [버전 변경과 실측](../../../../hermes/docs/contract/upgrade.md) 에 있다

## 플러그인 연결 API

경로와 요청, 응답 칸은 `ConnectorConnectionController`, `AgentConnectionController`, `ConnectorConnectionAdminController`, `AdminAgentConnectionController` 와 `ConnectionDtos`, `ConnectionAdminDtos` 가 갖는다.
아래는 화면이 기대는 약속이다.

- 응답에는 env 이름, 보관 파일 이름, 서버 이름을 담지 않는다. 비밀 칸은 앞부분만 담는다. 관리자 목록에는 다른 사용자의 칸 값과 비밀 앞부분을 넣지 않는다
- 카탈로그에서 빠졌지만 내 연결이 `DISCONNECTED` 가 아닌 플러그인은 `available: false` 와 빈 칸으로 함께 낸다. 화면이 해제하러 들어갈 길을 남기기 위해서다. 모르는 `id` 는 `CONNECTOR_NOT_FOUND` 다
- `values` 의 키, 필수 칸, `pattern`, 길이는 외부에 반영하기 전에 검사하고 어기면 `VALIDATION_FAILED` 다
- 선택지 조회와 확인은 후보 값을 저장하지 않고 응답에 되돌려 담지 않는다
- 선택지 조회, 등록, 연결 확인은 사용자별 호출 제한을 먼저 지난다. [플러그인 도구 정책](../connector-policy/flow.md) 의 "사용자별 호출 제한" 이 갖는다
- 에이전트의 연결 목록은 그 에이전트의 주인만 읽는다. 해제한 연결은 빠지고, 붙일 수 없는 까닭은 `blockedReason` 이 `AgentConnectionsView` 의 값으로 준다
- 바인딩마다 재시작 대기가 있다. 연결 상태 응답의 `bindings[]` 와 관리자 목록이 바인딩 상태와 재시작 대기를 함께 낸다
- 카탈로그의 한 줄은 `singleBinding` 으로 연결 하나를 에이전트 하나에만 붙이는지 알린다. 전문 에이전트 만들기 화면이 떼기 칸을 잠그는 데 쓴다
- 카탈로그의 한 줄은 `startUseCase`(`{id, title, prompt}`, 고르지 않았으면 null)로 연결 완료 안내의 시작 단추를, `needsShell` 로 셸이 필요한 플러그인인지 알린다. 카탈로그에서 빠진 연결은 null 과 거짓이다
- `bindings[]` 의 줄마다 `skippedSkills`(`{name, reasons}`)가 그 에이전트에 설치하지 못한 에이전트용 스킬과 까닭이다. 에이전트의 연결 목록과 같은 꼴이다
- 단추 연결을 선언한 플러그인의 카탈로그는 `oauth` 에 제공자, 단추가 대신하는 칸, 제공자의 설정 주소를 낸다. `ready` 는 그 플러그인의 OAuth 앱 값이 모두 있고 토큰 통로 주소를 만들 수 있을 때 참이다. 수동 연결에 쓰는 입력 칸은 같이 준다
- 연결 상태 응답의 `auth` 는 연결 방식(`method`: `oauth` 나 `manual`), 제공자, 다시 연결 필요(`reconnectRequired`)를 준다
- `POST /api/v1/connections/{id}/specialist` 는 그 연결만 맡는 전문 에이전트를 만든다. 칸과 순서는 [에이전트 팀](../../agent/agent-team/flow.md) 의 "전문 에이전트 만들기" 가 갖는다
- 등록(`POST /api/v1/connections/{id}`)과 확인(`.../check`) 응답에만 `autoSpecialist`(`status`, `agentCode`, `agentName`, `reason`)가 있다. 뜻은 위 「연결 뒤 전문 에이전트에 붙이기」 의 표다. 그 밖의 연결 응답에서는 null 이고, 단추 연결 완료(`oauth/complete`) 응답 모양은 그대로다
- `GET /api/v1/use-cases` 는 맡길 일 탭의 템플릿 묶음 `{available, connectable}` 이다. 카드는 `{connectorId, connectorTitle, id, title, prompt, description, category, icon, steps}` 이고 플러그인이 필요 없는 사례는 `connectorId`, `connectorTitle` 이 null 이다. 나누는 기준은 [기본 대화 하나 설계](../../chat/single-chat-ui/design.md) 의 "사용 사례(PR1, PR2)" 가 갖는다. 카탈로그를 읽지 못하면 플러그인이 필요 없는 사례만 위에 있다

### 단추 연결(OAuth)

| 경로 | 하는 일 |
| --- | --- |
| `POST /api/v1/connections/{id}/oauth/start` | 본문 `redirectUri`(웹이 만든 돌아오는 주소)와 `values`(단추 밖 칸 값)를 받아 `authorizeUrl` 을 답한다. 단추가 대신하는 칸의 값이 오면 `VALIDATION_FAILED`, 앱 값이나 통로 주소가 없으면 409 `CONNECTOR_OAUTH_NOT_CONFIGURED` 다 |
| `POST /api/v1/connections/oauth/complete` | 서비스 화면에서 돌아온 주소의 `state`, `code`, `error`, `setupAction` 을 받아 연결을 만든다. 실패도 HTTP 200 의 `outcome` 으로 답한다 |
| `GET /internal/connector-token/{표식}` | 플러그인 프로세스가 지금 유효한 access token 을 받는 통로다. 로그인 없이 경로의 표식으로 인증한다 |

`outcome` 은 `CONNECTED`, `REAUTHORIZE`(함께 온 `authorizeUrl` 로 한 번 더 보낸다), `DENIED`, `INVALID_STATE`, `SCOPE_DENIED`, `APP_REJECTED`, `VERIFY_FAILED`(`reason` 에 확인 도구의 오류 코드), `SUPERSEDED`, `UNAVAILABLE` 가운데 하나다. `connectorId` 는 돌아갈 연결 화면의 플러그인이고 상태 값을 믿을 수 없으면 비어 있다.
단추 연결은 확인을 통과한 뒤 등록과 같은 길로 저장한다. 사용자 행 잠금 안에서 연결 커밋과 같은 트랜잭션에 refresh token 을 암호문 칸에 쓰고 붙은 바인딩을 다시 설치한다. 시작한 흐름이 끝나기 전의 연결 행은 `DISCONNECTED` 다.
값을 붙여 넣어 다시 등록하거나 해제하면 그 연결의 토큰 통로는 닫히고 끊김 알림은 읽음이 된다. 단추 연결의 해제는 바인딩을 모두 뗀 뒤 서비스 쪽 허락 취소를 시도하고, 그 응답에만 `oauthRevoke`(`status`: `revoked` 나 `failed`, `settingsUrl`, `installSettingsUrl`)를 준다. `failed` 여도 연결은 해제된다. `settingsUrl` 은 사용자가 허락을 직접 거둘 화면이고 `failed` 일 때만 있다. `installSettingsUrl` 은 앱 설치를 지울 수 있는 화면이고 그런 서비스(GitHub App)만 준다. 그 밖의 응답과 붙여 넣은 연결의 `oauthRevoke` 는 null 이다. 단추 연결의 「연결 다시 확인」 은 토큰을 먼저 새로 받고 본 자리의 토큰 통로 주소로 확인 도구를 부른다. 서비스가 갱신을 거절했으면 확인 도구 없이 `CONNECTOR_CREDENTIAL_REJECTED`, 서비스나 앱 설정 문제로 받지 못했으면 `CONNECTOR_UNAVAILABLE` 이다. 다시 연결 필요였던 연결이 새 토큰을 받으면 그 표시가 지워진다.
순서와 실패 처리, 표식과 갱신, 끊김 알림은 [플러그인 OAuth 연결 설계](../connector-oauth/design.md) 가 갖는다.

### 관리자 OAuth 앱 설정

`ADMIN` 은 `GET /api/v1/admin/secrets/connector-oauth/apps` 에서 카탈로그가 선언한 앱과 서버 비밀값 저장소 상태를 읽는다. 목록의 `connectorId` 를 경로 뒤에 붙여 `PUT` 으로 `clientId`, `clientSecret`, 플러그인별 앱의 `appSlug` 를 저장하고 `DELETE` 로 비운다. 공유 앱은 같은 제공자의 플러그인이 한 설정을 쓴다.

플러그인이 카탈로그에서 빠진 뒤에도 이미 저장한 플러그인별 GitHub 앱은 같은 `connectorId` 로 비울 수 있다.

응답은 client ID와 App 이름, 비밀값의 입력 여부와 앞부분, 마지막 변경을 준다. 저장 위치와 연결 흐름은 [플러그인 OAuth 연결 설계](../connector-oauth/design.md) 가 갖는다.

### 관리자 단추 연결 서명 비밀

상태 값과 토큰 통로 표식을 서명하는 비밀은 서버가 만들고 사람이 넣지 않는다. `ADMIN` 만 부른다.

| 경로 | 하는 일 |
| --- | --- |
| `GET /api/v1/admin/secrets/connector-oauth/signing` | 저장소를 쓸 수 있는지(`storeAvailable`), 비밀이 만들어졌는지(`set`), 마지막으로 새로 만든 사람과 시각(`updatedBy`, `updatedAt`), 통로 주소를 만들 설정이 있는지(`passageConfigured`), 해제되지 않은 단추 연결 수(`connectionCount`)를 준다 |
| `POST /api/v1/admin/secrets/connector-oauth/signing/regenerate` | 비밀을 새로 만들고 단추 연결마다 새 통로 주소를 다시 쓴다. 바뀐 상태(`signing`)와 다시 쓴 결과(`rewrite.total`, `rewrite.failed`)를 준다 |

새로 만들면 옛 표식은 바로 401 이다. 바인딩을 다시 설치하지 않으며, 떠 있는 플러그인 프로세스는 다음 프로세스부터 새 주소를 받는다. 응답에 원문과 통로 주소는 없다.

## 커리어 플러그인 이전 설계

커리어는 운영자가 연결 정보를 제공하고 노트북에서도 실행기를 쓰므로 범용 플러그인과 같은 `connectors/` 아래의 서비스 전용 모듈 `connectors/career/`에 둔다. `plugin/`은 설치 단위이고 `scripts/`는 로컬 실행기와 사용량 수집기의 소스를 갖는다. 현재 이 모듈에는 MCP 서버와 도구(GitHub 프로필, 원티드 이력서, "내 브라우저" 중계), 도구 선언 `assistant.json`, 공통 오류 처리, 에이전트 스킬 `agent-skills/` 와 그 검사(`connectors/career/plugin/scripts/agent-skills.ts`), 설치본 선언 `.mcp.json` 과 `.claude-plugin/plugin.json`, 아이콘이 있다. 로컬 실행기의 소스와 테스트는 `scripts/` 에 있고, 실행기가 번들에 넣는 질문 소스 설정은 `config/`, 공개 질문 은행은 `public/question-bank/` 에 있다. 노트북 사용량 수집기와 월별 차트, 그 수집기를 매일 돌리는 launchd 관리 스크립트는 `connectors/career/scripts/agent-usage/` 에 있다. 수집기는 Claude Code 와 Codex 의 세션 기록을 세어 끝난 달마다 노트북의 JSON 파일 하나에 쓰고, 커리어 Backend 를 부르지 않는다.
측정값은 캐시 읽기를 포함한 처리 토큰과 에이전트 시간(세션마다 기록 간격 5분 이하 구간을 각각 더한 값), 실제로 일한 시각(같은 구간을 겹치지 않게 합친 값)이다. 계산 방법은 `agent_usage.py` 의 머리말이 갖는다.
`profile_bundle.ts` 가 그 파일로 Tokens 배지, Agent hours 배지, 설명 줄, 월별 차트를 한 묶음(JSON)으로 만들고, 사용자가 묶음을 대화에 붙여 넣으면 비서가 `update_github_profile` 의 선택 인자 `chart` 로 README 와 `agent-usage.svg` 를 한 커밋에 올린다. 비서가 노트북 파일을 읽는 경로는 두지 않는다. 재지 못한 달은 지어내지 않고 "기록 없음" 으로 그린다.
수집기를 인자 없이 실행하면 노트북 현지 날짜별 사용량을 `~/.fos-career/agent-usage/daily.json` 에 쌓는다. 같은 날짜를 다시 재어 Claude Code 또는 Codex 토큰이 줄면 저장해 둔 값을 쓴다. 끝난 달에 기록이 빠진 날은 남은 날의 하루 평균으로 채우고, 월별 스냅샷과 차트, 프로필 설명에 추정으로 표시한다. 보이는 날이 하나도 없는 달은 기록 없음으로 남긴다. 이미 월별로 쌓아 둔 값에는 다른 기기나 지워진 기록이 들어 있을 수 있어 자동 수집에서 보존한다. 기존 월이 일부 측정된 값임을 확인했고 남은 표본이 월말 등에 몰렸다면 `collect_usage.ts --estimate <YYYY-MM>` 으로 다시 추정한다. 추정 표시가 없는 인접 월이 있으면 그 달의 하루 평균에 대상 달의 일수를 곱한다.

macOS 에서 날마다 모으려면 [launchd 템플릿](../../../../connectors/career/scripts/agent-usage/launchd/agent-usage.plist.template)을 쓴다. 템플릿은 아래처럼 매일 오전 10시에 수집 명령을 실행한다. 자리 표시에는 Bun 실행 파일, 저장소, 로그 폴더의 절대 경로를 넣는다.

```xml
<key>ProgramArguments</key>
<array>
  <string>/Users/&lt;사용자&gt;/&lt;Bun 실행 파일&gt;</string>
  <string>--no-env-file</string>
  <string>/Users/&lt;사용자&gt;/&lt;저장소&gt;/connectors/career/scripts/agent-usage/collect_usage.ts</string>
</array>
<key>StartCalendarInterval</key>
<dict>
  <key>Hour</key><integer>10</integer>
  <key>Minute</key><integer>0</integer>
</dict>
```

`scripts/` 는 의존성과 잠금 파일을 따로 가진 패키지다. 빌드한 두 실행 파일과 설치본 선언은 옮기기 전 설치본과 바이트 단위로 같고, 스킬은 금지어에 걸린 한 낱말만 고쳤다.

설치본은 `plugin/` 의 추적 파일과 빌드한 `dist/` 다. 기존 ID `fos-career`, 버전 `0.14.1`, MCP 서버, 에이전트 스킬, 로컬 실행기 번들 `dist/career-local.js` 가 들어 있다. 기존 `connector.json`은 같은 내용의 `assistant.json`으로 옮겼고, MCP 서버가 도구 설명을 이 파일에서 읽는다. `plugin/scripts/build.ts` 가 Bun과 패키지 전용 잠금 파일로 두 실행 파일을 빌드한다. 로컬 실행기 번들은 `scripts/` 패키지의 의존성으로 만들므로 그 패키지를 먼저 설치한다. CI는 변경 경로에 맞춰 두 패키지의 테스트와 타입 검사를 실행한다. MCP 실행 파일만으로 서버가 뜨는지, 로컬 실행기 번들이 저장소 밖에서 도는지, 스킬이 적은 실행기 명령이 번들 사용법에 있는지는 플러그인 테스트가 확인한다.

`dist/` 는 Git 에서 추적하지 않으므로 저장소 checkout 에는 실행 파일이 없다. 설치본은 다른 플러그인과 같은 커넥터 배포 묶음에 들어간다. 묶음 빌더 `connectors/package.ts` 가 `plugin/` 을 바깥 플러그인으로 받아 `connectors/career/plugin/scripts/build.ts` 의 `distBuilds` 로 두 실행 파일을 빌드하고, 묶음 안 자리는 다른 플러그인과 같은 `hermes/connectors/<id>/` 이고(저장소의 `connectors/` 로 옮기기 전 자리를 운영 배포가 그대로 읽는다), `<id>` 는 `assistant.json` 의 id 인 `fos-career` 다. 묶음 이미지는 `plugin/` 과 `scripts/` 의 의존성을 이 순서로 먼저 설치한다. 묶음과 그 Docker 빌드의 계약은 [플러그인 만들기의 배포 묶음](../../../../connectors/README.md#배포-묶음)이 갖는다. CI 의 묶음 검사(`scripts/ci/check-connector-package.ts`)는 묶음에 설치 선언, 스킬, 실행 파일이 들어갔는지와 묶음 안 MCP 실행 파일만으로 서버가 뜨고 선언한 도구를 내는지 본다. <!-- ref-ignore: 묶음 안 자리이고 저장소 경로가 아니다 -->

경력 근거는 에이전트 스킬 `career-evidence` 가 그 사용자의 작업 폴더 `evidence/` 에 받아 두고, 실행기 `evidence extract` 가 PDF 와 DOCX 를 읽을 사본으로 바꾼다. 운영이 근거 폴더를 붙이거나 정하지 않는다. 커리어 스킬이 셸에 요구하는 env 는 `CLAUDE_PLUGIN_ROOT` 하나이고 작업 폴더는 기본 자리 `/workspace/career` 를 쓴다. 자세한 동작은 [커리어 근거 문서](../career-evidence/README.md)가 갖는다.

남은 일은 운영 목록의 설치 자리를 기존 패키지에서 이 배포 묶음의 설치본으로 바꾸는 것이다. 서비스의 동작 계약과 유효한 설계 결정은 해당 코드와 함께 문서에 남긴다. 운영 주소와 계정은 운영 저장소에서 관리한다. 테스트에는 가상 지원 자료를 쓴다.

### 커리어 플러그인 오류 코드

`assistant.json` 의 `errors` 가 오른쪽 칸의 공통 어휘로 잇는다. 비어 있는 코드는 `errors` 에 넣지 않으며 fos-assistant 가 `unavailable` 로 읽는다. `connectors/career/plugin/scripts/assistant-config.test.ts` 가 이 표와 `errors` 가 같은지 본다.

| 오류 코드 | 조건 | 공통 어휘 |
| --- | --- | --- |
| `CAREER_INVALID_RESPONSE` | GitHub 이나 토큰 통로의 응답에서 필요한 구조를 읽지 못함 | `unavailable` |
| `CAREER_INVALID_INPUT` | 도구 입력 검증 실패 | `invalid_input` |
| `CAREER_GITHUB_NOT_CONFIGURED` | GitHub token 도 토큰 통로 주소도 없음, 토큰 통로 주소가 HTTP 나 HTTPS 주소가 아님, 또는 토큰 통로가 404 로 답함(연결이 없거나 해제됨) | `credential_rejected` |
| `CAREER_GITHUB_UNAUTHORIZED` | GitHub 가 401 로 답함, 또는 토큰 통로가 401(주소의 표식이 틀림)이나 409(다시 연결해야 함)로 답함. `assistant.json` 은 recovery `reconnect` 를 함께 선언한다 | `credential_rejected` |
| `CAREER_GITHUB_FORBIDDEN` | GitHub 가 401, 409, 422, 429 를 뺀 4xx 로 답함. 주로 403 과 404 이며 연결한 계정의 프로필 저장소(`<계정>/<계정>`)가 없거나 token 에 그 저장소의 권한이 없다. 프로필 저장소 요청에서 나면 오류의 `repo` 가 그 저장소 이름이다 | `forbidden` |
| `CAREER_GITHUB_CONFLICT` | branch 를 옮기는 마지막 요청에서만 GitHub 가 409 나 422 로 답함. 그 사이 다른 커밋이 올라왔다 | `unavailable` |
| `CAREER_GITHUB_STALE_REVIEW` | 실행할 때의 기본 branch 나 그 끝 커밋이 `expectedBranch`, `expectedHead` 와 다름. 검토한 뒤 저장소가 바뀌었고 GitHub 에 아무것도 쓰지 않았다 | `invalid_input` |
| `CAREER_GITHUB_PUBLISH_UNKNOWN` | branch 를 옮기는 마지막 요청에서 연결이나 시간 초과로 실패했거나 GitHub 가 5xx 로 답했고, branch 를 다시 읽어도 시도한 커밋인지 확인하지 못함. 다시 읽은 branch 가 그 커밋이면 성공으로 돌려준다. 다른 커밋이어도 그 위에 다른 커밋이 올라왔을 수 있어 미게시로 단정하지 않는다. 승인 줄은 실패가 아니라 `UNKNOWN` 으로 남는다 | `outcome_unknown` |
| `CAREER_GITHUB_UNAVAILABLE` | GitHub 의 429, branch 를 옮기기 전 단계의 5xx 와 409, 422, 연결과 시간 초과 실패. 토큰 통로의 503(갱신을 지금 못 함)과 그 밖의 실패 응답, 통로 연결과 시간 초과 실패도 든다 | `unavailable` |
| `CAREER_BROWSER_UNREACHABLE` | 「내 브라우저」 중계 주소가 비었거나 브라우저에 닿지 못함. 원티드 도구는 아무 칸도 건드리지 않았다 | `unavailable` |
| `CAREER_BROWSER_IN_USE` | 사람이 「직접 할게요」 로 「내 브라우저」 를 쥐고 있음. 읽기 도구는 오류 대신 이 코드를 `code` 로 한 화면 넘기기(`human_browser`)를 돌려준다 | `unavailable` |
| `CAREER_WANTED_LOGIN_REQUIRED` | 원티드 로그인이나 보안 확인 화면. 읽기 도구는 이 코드를 `code` 로 한 화면 넘기기(`login`)를 돌려준다. `assistant.json` 은 recovery `reconnect` 를 함께 선언한다 | `credential_rejected` |
| `CAREER_WANTED_PAGE_CHANGED` | 원티드 화면이나 칸 구조, API 응답이 예상과 다름. 이력서 목록은 목록 화면이 부르는 목록 API 로 읽으며, 원티드 이력서가 하나도 없는 경우도 든다. 읽기 도구는 오류 결과에 멈춘 단계 `stage` 를 함께 낸다(`list_page` 목록 주소, `list_api` 목록 API, `list_items` 빈 목록, `edit_page` 편집 주소, `edit_ready` 편집 칸이 그려지지 않음, `resume_api` 이력서 API, `periods` 기간 칸, `script` 화면 표현식 실패). 화면 글자와 이력서 내용은 넣지 않는다. 쓰기 도구는 오류 대신 칸의 `reason: page_changed` 로 멈춘다 | `unavailable` |
| `CAREER_WANTED_RESUME_NOT_FOUND` | 받은 `resumeKey` 의 이력서가 없음. 쓰기 도구는 첫 칸을 건드리기 전에만 이 오류를 낸다 | `invalid_input` |
| `CAREER_UNKNOWN_TOOL` | 서버가 내지 않는 도구 이름으로 불림 | `invalid_input` |
| `CAREER_INTERNAL` | 선언하지 않은 예외로 도구가 끝남. 서버가 표준 오류에 도구 이름과 예외 종류를 담은 `career_diagnostic` 줄을 남긴다 | `unavailable` |

`message` 는 사람에게 보일 고정 문구다. GitHub 과 원티드의 응답 본문, token, 프로필 본문을 담지 않는다.
