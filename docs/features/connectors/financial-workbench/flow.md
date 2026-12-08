# 금융 워크벤치 플러그인의 흐름

사용자가 워크벤치에서 발급한 연동 토큰으로 연결한 때부터, 에이전트가 그래프를 조회하고 체결을 기록하며 해석을 제안으로 올려 사람이 워크벤치에서 승인할 때까지의 흐름이다.

대조: 2026-12-08 (main d0c3a1657)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md) 이 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  token[사용자가 외부 서비스 연결에 워크벤치 연동 토큰을 넣는다]:::web
  check[대시보드가 get_connection 으로 토큰과 범위를 확인한다]:::plugin
  bind[연결을 에이전트에 붙인다]:::cp
  ask[사용자가 대화에서 종목이나 근거를 묻는다]:::web
  read[에이전트가 조회 도구로 원격 MCP 를 읽는다]:::hermes
  write{체결 기록이나 제안이 필요한가}:::hermes
  approve[Control Plane 이 쓰는 호출을 판정한다. 일반 쓰기는 승인 카드 없이 허용한다]:::cp
  send[대시보드가 Bearer 헤더로 원격 서버에 보낸다]:::plugin
  trades[체결은 주인만 보는 기록으로 바로 저장된다]:::plugin
  proposal[해석은 대기 제안으로 올라간다]:::plugin
  human[사람이 워크벤치의 더보기, 제안에서 승인해야 반영된다]:::web

  token --> check --> bind --> ask --> read --> write
  write -- 아니오 --> ask
  write -- 예 --> approve --> send
  send --> trades
  send --> proposal --> human

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 사람이 보는 화면(마지막 칸은 워크벤치 화면), 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인과 원격 워크벤치다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 토큰 등록과 연결 확인 | 화면, 플러그인 | [등록 칸](#등록-칸), [운영 값](#운영-값) |
| 조회 | Hermes, 플러그인 | [도구와 정책](#도구와-정책) |
| 체결 기록과 제안 | Control Plane, 플러그인 | [쓰는 도구의 선언](#쓰는-도구의-선언) |
| 오류 전달 | 플러그인, Hermes | [오류](#오류) |
| 지키는 것 | 전부 | [보안](#보안) |

## 멈춤과 실패

- "조회만"(`READ`) 토큰은 등록되지만 쓰는 도구가 `INSUFFICIENT_SCOPE` 로 끝나 새 토큰을 받으라고 안내한다.
- 토큰이 없거나 틀리면 원격 서버가 `401` 로 답하고 연결 확인은 `credential_rejected` 다.
- 쓰기를 보낸 뒤 답을 받지 못하면 결과 모름이다. 같은 체결과 같은 `dedupeKey` 는 두 번 생기지 않으므로 조회한 뒤 다시 보낼 수 있다.
- 승인한 실행의 오류는 코드와 복구만 에이전트에 가고 `message` 와 세부는 가지 않는다. 자세한 규칙은 [오류](#오류) 가 갖는다.


## 코드와 다른 곳

아래 절의 승인 카드, 상시 허락, 대화 허락 서술은 2026-12-04 이전의 정책이다. 지금 `ToolPolicyDecision.decide` 는 선언한 승인 방식(`required`, `always`)과 상관없이 일반 쓰기 도구를 허용해 승인 카드 없이 실행하고, 상시 허락과 대화 허락은 거뒀다. 지금 판정은 [플러그인 도구 정책과 승인](../connector-policy/flow.md) 의 "도구 호출 판정" 이 갖는다. 도구 표의 승인 칸은 `assistant.json` 의 선언 값으로 읽는다.

## 등록 칸

| 칸 | 비밀 | 무엇 |
| --- | --- | --- |
| `token` | 그렇다 | 워크벤치의 「더보기 → 연동 토큰」 에서 「조회와 기록」(`READ_WRITE`) 범위로 발급한 개인 연동 토큰. `^fwb_[A-Za-z0-9_-]{43}$` 만 받는다 |

필수다. env 는 `FINANCIAL_WORKBENCH_TOKEN` 이고, 값은 `Authorization: Bearer` 헤더로만 원격 서버에 간다. 옛 로컬 커넥터와 env 이름이 같지만 플러그인 이름이 달라 연결은 새로 만든다.
확인 도구는 `get_connection` 이다. 등록할 때 사용자 표시 이름과 연결 범위가 읽히면 저장한다.
「조회만」(`READ`) 토큰도 등록은 된다. 조회 도구는 그대로 쓰고, 쓰는 도구는 `INSUFFICIENT_SCOPE` 로 끝난다. 범위는 `get_connection` 결과의 `token.scope` 에 보인다.
원격 서버가 받는 OAuth 로그인은 쓰지 않는다. 원격 MCP ADR 의 「인증」 이 미뤘다.
받은 스킬의 연결 안내는 Claude Code·Codex 의 OAuth 로그인 기준이라, 연동 토큰을 넣는 이 저장소의 등록 방식과 다를 수 있다. 스킬은 워크벤치 저장소가 갖는다.

### 운영 값

운영 목록 항목은 `{"root": <워크벤치 checkout 의 plugin 디렉터리>, "url": <운영자가 띄운 워크벤치의 /mcp 주소>}` 다.
값과 checkout 갱신 절차는 운영 저장소가 갖고 이 저장소에는 적지 않는다. `.mcp.json` 의 주소는 무시한다.

| 선언 | 값 | 까닭 |
| --- | --- | --- |
| `single_binding` | 선언하지 않는다 | 토큰은 사람마다 여러 개를 따로 발급하고, 서로를 무효로 만들지 않는다. 같은 연결을 여러 에이전트에 붙여도 된다 |
| `sandbox_required` | 선언하지 않는다 | 셸이 `.env` 의 토큰을 읽어도 할 수 있는 것은 이 플러그인의 도구와 같다. 돈이 움직이지 않고, 체결 기록은 주인이 워크벤치에서 지울 수 있으며, 제안은 사람이 승인해야 반영된다 |

토스증권 플러그인은 두 선언을 모두 참으로 둔다. 두 선언은 토스증권 연결에만 걸리므로, 실행 공간이 있는 에이전트 하나에 토스증권과 워크벤치를 함께 붙일 수 있다.

## 도구와 정책

MCP 서버 이름은 `valuation-ontology` 다. 조회 도구는 서버에서 `readOnlyHint` 가 참이고, 쓰는 도구는 `readOnlyHint` 가 거짓, `destructiveHint` 가 거짓, `idempotentHint` 가 참이다.

| 도구 | 위험도 | 승인 | 하는 일 |
| --- | --- | --- | --- |
| `get_connection` | `READ` | 없음 | 토큰을 확인하고 사용자 표시 이름과 연결 범위를 읽는다 |
| `get_ontology` | `READ` | 없음 | 노드 타입, 관계 종류, 주장 predicate 를 읽는다 |
| `get_ontology_yaml` | `READ` | 없음 | 온톨로지 정의 전체와 버전을 읽는다 |
| `search_nodes` | `READ` | 없음 | 이름과 종목 코드로 항목을 찾는다 |
| `get_node` | `READ` | 없음 | 항목 하나의 속성과 관계, 주장, 근거 문서, 개념을 읽는다 |
| `trace_node` | `READ` | 없음 | 근거 사슬을 위로 따라가고 비어 있는 단계를 보인다 |
| `get_neighborhood` | `READ` | 없음 | 한두 홉 안의 항목과 관계를 읽는다 |
| `lookup_security` | `READ` | 없음 | 시장과 종목 코드로 종목, 투자 결정, 밸류에이션을 함께 읽는다 |
| `list_my_knowledge` | `READ` | 없음 | 토큰 주인의 공부 목록을 읽는다 |
| `record_trades` | `WRITE` | `required`, 대화 허락 | 토스증권 체결을 내 체결 기록에 저장한다 |
| `list_my_trades` | `READ` | 없음 | 내 체결 기록과 이어진 투자 결정을 읽는다 |
| `submit_proposals` | `WRITE` | `required`, 대화 허락 | 해석을 사람이 승인할 제안으로 올린다 |
| `propose_ontology_change` | `WRITE` | `required`, 대화 허락 | 온톨로지 정의를 고치는 제안을 올린다 |
| `list_my_proposals` | `READ` | 없음 | 내 제안의 상태와 거절 까닭을 읽는다 |

선언하지 않은 도구는 지금처럼 거절한다(`default_tool_policy: deny`). 서버가 도구를 더하면 `assistant.json` 에 선언해야 쓴다.

### 쓰는 도구의 선언

| 선언 | 값 | 까닭 |
| --- | --- | --- |
| `risk`, `approval` | `WRITE`, `required` | 워크벤치의 상태를 바꾸지만 되돌릴 수 있다. 정책의 하한이다 |
| `outbound` | 거짓 | 데이터가 토큰 주인 계정의 워크벤치로만 간다. 체결 기록과 제안은 그 주인만 본다 |
| `conversation_grant` | 참 | 체결 여러 건을 기록하고 제안을 올리는 일이 한 대화에서 이어진다. 체결은 주인만 보는 기록이고 주인이 지울 수 있으며, 같은 체결과 같은 `dedupeKey` 는 두 번 생기지 않는다. 제안은 워크벤치에서 사람이 다시 승인해야 반영된다 |
| `grant` | 선언하지 않는다(참) | 같은 까닭으로 상시 허락도 연다 |

`propose_ontology_change` 는 `submit_proposals` 에 온톨로지 변경 한 건을 담은 것과 같아 같은 정책을 쓴다. 온톨로지 변경은 워크벤치의 관리자가 승인해야 반영된다.

## 오류

원격 서버는 도구 오류를 `isError` 결과의 `{code, message, details}` 로 돌려준다. 대시보드는 이 모양에서 `assistant.json` 의 `errors` 에 선언한 코드와 정수 세부만 넘기고 `message` 는 버린다([플러그인 연결](../connector/flow.md) 의 "대시보드 plugin 계약").
워크벤치의 선언은 세부(`details`)를 넘기지 않는다. 항목 번호와 `retryAfterSeconds` 같은 세부는 승인한 실행에서는 에이전트에 가지 않는다.
대화 허락이나 상시 허락으로 바로 실행한 호출은 Hermes 가 결과 글을 그대로 모델에 주므로 `message` 와 세부가 보인다.
그래서 승인한 `propose_ontology_change` 가 `ONTOLOGY_INVALID` 로 실패하면 에이전트는 코드와 `fix_input` 만 받고, 정의의 어느 곳이 틀렸는지(`details.errors`)는 받지 못한다.

| 코드 | 공통 어휘 | 복구 |
| --- | --- | --- |
| `UNAUTHENTICATED` | `credential_rejected` | `reconnect` |
| `FORBIDDEN` | `forbidden` | |
| `INSUFFICIENT_SCOPE` | `forbidden` | `reconnect` |
| `VALIDATION_FAILED`, `ONTOLOGY_VIOLATION`, `ONTOLOGY_INVALID`, `NOT_FOUND`, `ARCHIVED`, `REVISION_CONFLICT`, `PAYLOAD_TOO_LARGE` | `invalid_input` | `fix_input` |
| `PROPOSAL_LIMIT`, `INTERNAL_ERROR` | `unavailable` | |
| `TRANSIENT_CONFLICT`, `RATE_LIMITED`, `QUERY_TIMEOUT`, `DATABASE_UNAVAILABLE` | `unavailable` | `retry_later` |

토큰이 없거나 틀리면 원격 서버가 HTTP `401` 로 답하고, 대시보드의 연결 확인은 `credential_rejected` 다.
쓰기를 보낸 뒤 답을 받지 못하면 대시보드가 결과 모름으로 다룬다. 같은 체결과 같은 `dedupeKey` 는 두 번 생기지 않으므로 조회 도구로 확인한 뒤 다시 보낼 수 있다.

## 보안

- **공유 지식을 바로 바꾸는 도구가 없다.** 외부 글이 모델을 속여도 노드와 관계, 이해 표시, 온톨로지 정의는 사람이 제안을 승인해야 바뀐다. 속은 모델이 바로 할 수 있는 것은 주인만 보는 체결 기록을 더하는 것과 대기 제안을 쌓는 것이다. 체결은 주인이 지우고, 제안은 거절한다
- 읽은 내용을 다른 도구(셸, 웹)로 내보내는 길은 [READ 데이터 흐름](../connector-policy/README.md) 의 RF-08, RF-09 와 같다. 쓰는 도구는 주인의 워크벤치로만 보내므로 `outbound` 가 거짓이다
- 워크벤치의 메모, 주장, 근거 문서 발췌는 사용자와 다른 사람이 쓴 글이다. 스킬은 워크벤치 저장소가 갖고 이 저장소의 검사는 스킬 본문을 보지 않는다. 속은 모델에 대한 방어는 쓰는 도구의 승인 정책과, 사람이 승인해야 반영되는 제안 구조가 맡는다
- 토큰은 그 사용자의 역할로 인증된다. 새면 그 사용자가 볼 수 있는 워크벤치 내용이 읽히고, 「조회와 기록」 토큰이면 체결 기록과 제안이 더해진다. 워크벤치에서 그 토큰을 폐기하면 바로 막힌다
- 주소는 운영 목록만 정한다. 사용자가 주소를 넣는 칸이 없고, 플러그인 갱신으로 토큰의 목적지가 바뀌지 않는다
- 원격 서버가 도구 설명이나 목록을 바꾸면 이 저장소의 검사는 모른다. 운영자가 믿은 checkout 만 운영 목록에 올린다
- 투자 결정과 근거, 공부 목록, 체결의 금액과 수량이 모델 공급자에게 간다. 사용자가 받아들였다
