# 플러그인 도구 정책과 승인의 흐름

모델이 플러그인 도구를 부른 때부터 hook 이 Control Plane 에 묻고, 허용, 거절, 승인 필요로 갈려 실행되거나 사용자가 승인 카드에서 승인해 결과가 대화로 올 때까지의 흐름이다.

대조: 2026-12-08 (main d0c3a1657)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md) 이 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  calls[모델이 플러그인 도구를 부른다]:::hermes
  hook[fos-ctx hook 이 원래 이름을 찾아 서명한 판정 요청을 보낸다]:::hermes
  check[Control Plane 이 session 으로 실행과 바인딩을 찾고 줄을 남긴다]:::cp
  fin{금융 준비 도구인가}:::cp
  intake[ConnectorFinancialIntake 가 주문을 준비해 승인 줄을 만든다]:::cp
  decide{ToolPolicyDecision 판정}:::cp
  deny[block 과 까닭. 모델은 다시 부르지 않는다]:::cp
  allow[allow. 브라우저를 쓰는 플러그인이면 차례를 먼저 청한다]:::cp
  run[MCP 서버가 도구를 실행한다. 결과는 외부 데이터로 감싼다]:::plugin
  card[대화 흐름에 승인 카드를 그린다]:::web
  approve{사용자가 승인하는가}:::web
  exec[행 잠금 아래 EXECUTING 으로 커밋하고 대시보드로 한 번 실행한다]:::cp
  result[결과를 저장하고 알림 줄과 자동 turn 으로 전한다]:::cp
  stop[거절하면 줄을 끝낸다]:::cp

  calls --> hook --> check --> fin
  fin -- 예 --> intake --> card
  fin -- 아니오 --> decide
  decide -- 거절 --> deny
  decide -- 허용 --> allow --> run
  card --> approve
  approve -- 예 --> exec --> result
  approve -- 아니오 --> stop

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 hook, 분홍은 플러그인이다.
상품 고르기 카드의 구매는 판매처 단추가 승인이고, Control Plane 동작(탭 열기, 기억 지우기 같은 것)은 Control Plane 이 직접 승인 줄을 만든다. 둘 다 승인 카드 뒤는 같은 길이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 선언과 판정 | Hermes, Control Plane | [플러그인 도구 정책](#플러그인-도구-정책), [도구 호출 판정](#도구-호출-판정), [사용자별 호출 제한](#사용자별-호출-제한) |
| 승인 필요와 모델에게 주는 글 | Control Plane | [승인이 필요한 호출](#승인이-필요한-호출), [승인 대기 안내를 모델이 읽는 방식](#승인-대기-안내를-모델이-읽는-방식) |
| 승인 카드 | 화면 | [화면](#화면), [승인 인자 표시 이름](#승인-인자-표시-이름) |
| 승인과 실행 | Control Plane, 대시보드 plugin | [플러그인 승인](#플러그인-승인), [승인 줄과 경로](#승인-줄과-경로) |
| 금융과 구매 | Control Plane, 플러그인 | [최종 구매 승인과 주문 확인](#최종-구매-승인과-주문-확인), [플러그인별 준비, 승인, 실행, 확인](#플러그인별-준비-승인-실행-확인), [금융 실행 내용의 저장과 검증](#금융-실행-내용의-저장과-검증) |
| 읽은 데이터가 가는 곳 | 전부 | [플러그인 READ 데이터의 흐름](#플러그인-read-데이터의-흐름) |

## 멈춤과 실패

- 토큰이나 서명이 틀리면 403 이고 hook 이 막는다. 실행이나 바인딩을 찾지 못해도 줄 없이 막는다.
- 바인딩이 `READY` 가 아니면 `NOT_READY` 로 막고, 모델에게 주는 글은 반영 예정, 재시작 대기, 그 밖으로 갈린다.
- Control Plane 이 hook 의 기다리는 시간 안에 답하지 않으면 hook 이 막는다.
- `formula_free` 를 선언한 도구의 인자에 수식으로 읽힐 글이 있거나 가리킨 인자의 모양을 읽지 못하면 `FORMULA_REFUSED` 로 거절하고 까닭을 모델에게 알린다.
- 사람이 없는 실행에서 `attended_only` 도구는 `ATTENDED_ONLY`, 사람이 시작하지 않은 실행(예약 작업, 브리핑, 비서 제안, 하루 정리와 그 밖의 살펴보기)의 쓰기와 살펴보기 트리에서 승인 방식이 `none` 이 아닌 도구는 `READ_ONLY_RUN` 으로 거절하고 승인 줄을 만들지 않는다. 쓰기를 거절할 때는 카드로 제안하라고 알린다. 예외로, 도는 예약 작업의 루트 실행은 사용자가 정한 지시가 시킨 도구를 부를 때 `scheduled_write` 로 선언한 쓰기를 카드 없이 한다([설계](../../proactive/scheduled-write-permission/design.md#판정)). 선언에 `target` 이 있으면 [예약에 저장한 번호](../../proactive/scheduled-write-permission/design.md#정한-곳에만-쓰기)로 부른 호출만이다.
- 승인한 실행의 결과를 모르면(`UNKNOWN`) 다시 실행하지 않고 카드가 "확인했어요" 를 받는다.

## 요구

- 연결을 붙인 에이전트의 플러그인 도구 호출은 그 profile 의 `fos-ctx` hook 이 Control Plane 에 묻고 판정을 받은 뒤에만 나간다([ADR-049](../../../../connectors/docs/adr/ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md))
- 플러그인이 위험도와 승인 방식을 선언하고 Control Plane이 호출을 판정한다.
- 승인이 필요한 호출은 막고 승인 줄로 저장한다. 사용자가 그 대화의 승인 카드에서 승인하면 Control Plane 이 저장한 인자로 한 번 실행하고 결과를 그 대화로 전한다([ADR-050](../../../../backend/docs/adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md))
- 일반 쓰기는 승인 없이 실행한다.
- 이전 상시 허락과 대화 허락은 배포할 때 거둔다.
- `DESTRUCTIVE` 와 `FINANCIAL` 은 선언할 수 있지만 호출은 늘 거절한다
- 플러그인에서 읽은 글이 어디로 갈 수 있는지는 아래 「플러그인 READ 데이터의 흐름」 이 정한다
- 위험도는 plugin 을 만든 사람의 판단이다. Control Plane 은 그 판단이 맞는지 확인하지 못하고, 운영자가 고른 plugin 만 목록에 오른다는 전제에 기댄다

#### 최종 구매 승인과 주문 확인

주문서 준비는 사용자와 실행이 같은 상품 카드에서만 읽기 전용으로 호출한다. 결제를 제출할 수 있는 `PAYMENT` 도구는 Control Plane 전용으로 선언한다. 웹의 최종 승인에서 봉인한 값에 구매 실행기가 직접 읽은 값과 주문서 지문이 맞아야 한 번의 claim 을 소비한다.

자동 결제는 같은 결제 요청의 주문 참조가 확인됐을 때만 성공으로 기록한다. 인증 넘기기를 닫으면 같은 탭과 주문의 결과를 읽기만 한다. 기존 `payment_context` 는 수동 결제 넘기기의 주문 확인에 쓴다.

## 화면

**승인 카드는 늘 대화 흐름에 보인다. 일은 대화 흐름에서 진행하고 끝난 일은 "할 일" 화면에서 돌아본다(사용자 2026-12-03, 2026-12-04).**
카드는 아래 차례로 한 자리에만 그린다.

1. 맡긴 일 카드에 딸린 줄은 그 카드 안에 그린다(그 카드가 달린 답이 화면에 있을 때).
2. 그 밖의 줄은 그 줄을 띄운 답(승인 줄 응답의 `rootExecutionId`) 바로 아래에 그린다.
3. 그 답이 아직 받지 않은 앞 기록이거나 이전 버전으로 숨었으면 대화 맨 아래에 그린다.

위 막대 한 줄은 기다리는 승인을 센다. 누르면 대화 흐름의 맨 위 카드로 간다. 새 승인 줄이 생겨도 화면을 바꾸지 않는다(사용자 2026-12-02). 승인 알림으로 들어오면 대화 흐름의 맨 위 카드로 간다. 다른 대화의 승인은 기본 대화 맨 아래 한 줄이 그 대화로 데려간다([확인할 카드는 대화 흐름에 두기](../../chat/chat-flow-only/README.md)).
처음부터 끝나 있던 원고 저장은 대화에 다시 그리지 않는다. 끝난 저장은 메인 내비게이션 [할 일 화면](../../chat/todo-screen/README.md) 의 완료한 일이 최근 7일만 보인다. 대화 옆 할 일 패널은 없다([할 일 화면 규칙](../../chat/todo-screen/README.md#정한-규칙)).
코드는 `components/chat/approval-list.tsx`(상태를 드는 훅 `useApprovalList`)가 갖는다.

| 때 | 화면 |
| --- | --- |
| `approval` 사건을 받거나 대화를 연다 | 승인 줄을 다시 읽어 `PENDING` 인 줄마다 카드를 보인다. 카드 아래에는 같은 높이와 폭의 두 단추가 있다. 왼쪽이 "그만두기"(거절), 오른쪽이 승인이고, 승인 단추 글은 동작마다 정한 행동 이름(주문서까지 채우기, 매수 주문 넣기 같은 것)이며 정하지 않은 동작은 "승인" 이다. 글은 `web/src/lib/approve-label.ts` 의 `approveLabel` 이 화면이 받는 요약 칸으로 고른다. |
| 승인 줄이 하나도 없다 | 카드 자리를 그리지 않는다. 다른 할 일도 없으면 위 막대 한 줄도 없다 |
| 같은 플러그인의 같은 도구로 기다리는 줄이 둘 이상이다 | 한 묶음으로 접어 보인다. 펼치면 건마다 단추가 있고, 한 건만 남으면 한 장의 카드가 된다 |
| 펼친 묶음의 모든 건을 한 번에 승인할 수 있다 | 기존 승인 응답에서 `grantAllowed`가 참인 쓰기 줄만 모두 승인한다 |
| 실행 중이거나 실행했는지 모르는 줄, `toolName` 이 없는 줄 | 묶지 않는다. 이름이 없는 줄을 제목으로 묶으면 다른 도구가 섞일 수 있다 |
| 도구가 제목을 선언하지 않았고 원래 이름(`toolName`)이 확인됐다 | 원래 도구 이름을 제목으로 보인다. 표준 플러그인의 도구가 여기에 든다. 규칙은 `web/src/lib/connector-action-title.ts` 가 갖는다 |
| 줄이 `EXECUTING` 이다 | 단추 없이 실행하는 중이라고 보인다 |
| `PENDING` 인 줄의 `hiddenArgs` 가 참이다 | 승인 단추 없이 가려진 내용 때문에 승인할 수 없다는 안내. "그만두기" 하나가 단추 줄의 폭을 채운다 |
| 줄이 `UNKNOWN` 이고 주인이 확인하지 않았다 | 승인 단추 없이 실행했는지 모른다는 안내와 「확인했어요」 를 보인다. 그 서비스에서 확인한 사용자가 누르면 확인 시각(`acknowledged_at`)만 남고 상태는 `UNKNOWN` 그대로다. 카드가 닫히고 그 대화의 할 일 수, 기본 대화의 「다른 대화에서 기다리는 것」, 맡긴 일 카드의 확인 필요에서 빠진다. 원고 저장 카드는 접지 않고 같은 단추를 보인다. 코드는 `components/chat/unknown-acknowledge.tsx` 가 갖는다 |
| 줄이 `UNKNOWN` 이고 주인이 확인했다 | 일반 승인 카드는 그리지 않는다. 원고 저장 카드는 다른 끝난 저장처럼 대화에 다시 그리지 않고 "할 일" 화면의 완료한 일에 보인다 |
| 승인이나 거절의 응답이 끝난 줄이다 | 카드가 사라진다. 결과는 알림 줄과 이어지는 답으로 이미 대화에 있다 |
| 이미 처리된 줄을 누른다 | 이미 처리됐다고 보이고 승인 줄을 다시 읽는다 |

- 인자는 도구가 선언한 표시 이름으로 보이고, 선언이 없으면 원래 키를 쓴다. 값이 빈 인자는 「비어 있는 항목」 한 줄에 이름만 모은다
- 기존 승인 응답에서 `grantAllowed`가 참이면 짧은 인자 몇 개만 위에 보이고 나머지는 자세히 보기에 접는다.
- 그 밖의 승인 줄은 모든 인자를 펼친다. 금융 승인이나 외부로 보내는 요청에서 인자를 확인할 수 있다.
- 화면은 인자를 스스로 가리지 않는다. 가림은 Control Plane 이 응답에서 한 번만 한다. 두 곳의 규칙이 다르면 화면만 가린 값이 승인될 수 있다
- 화면은 `toolName`, `actionId`, `errorCode` 를 그리지 않는다. web 의 서버 라우트는 `resultText` 를 브라우저로 옮기지 않는다
- 외부 서비스 연결 화면의 도구 목록은 도구마다 바로 실행하는지, 실행 전에 묻는지, 실행할 때마다 묻는지, 아직 쓸 수 없는지를 한 줄로 보인다
- 금융 보호 선언이 준비 도구와 승인 카드로 여는 구매와 금융 도구(응답의 `guarded`)는 위험도와 상관없이 "실행할 때마다 물어봐요" 다(사용자 결정 2026-12-03). 그 밖의 구매, 금융, 삭제 도구는 "아직 쓸 수 없어요" 다. 화면에 어느 도구를 그렇게 보일지는 `ConnectorToolPolicies.guardedTools` 가, 그 호출을 실제로 열지는 `ConnectorFinancialIntake` 가 정하고 둘은 같은 동작과 종류 값을 쓴다

#### 승인 인자 표시 이름

manifest의 `fields[].label`은 계정 연결 입력칸의 이름이다.
도구의 `arg_labels`는 승인 카드의 인자 이름이며, 같은 원래 키도 도구마다 다른 이름을 선언할 수 있다.

| 경계 | 표시 계약 |
| --- | --- |
| manifest 도구 선언 | schema 2의 각 도구에 선택적인 `arg_labels: {원래_인자_키: 표시_이름}`을 더한다. 누락은 빈 객체다 |
| 검증과 카탈로그 | 불량 metadata는 빈 객체다. 정규화 manifest의 `tool_arg_labels`를 카탈로그에서만 `arg_labels`로 합친다 |
| Control Plane 응답 | 현재 카탈로그의 도구 이름과 승인 줄의 `toolName`을 정확히 맞춰 `argLabels: Map<String, String>`을 내며 누락·카탈로그 실패·옛 도구는 빈 객체다. 가린 `argsJson` 객체에 그대로 남은 원래 키의 이름만 내며, 키 자체가 가려졌거나 응답에 없는 인자의 metadata는 버린다. DB에 저장하지 않는다 |
| 웹 응답 정제 | 기존 승인 조회·승인·거절 응답에 `argLabels`만 허용 목록으로 추가한다. 전체 metadata를 먼저 검증하고 가린 응답 인자에 남은 키의 이름만 복사한다. 모양이 틀린 metadata는 빈 객체로 바꾸며 기존 승인 응답은 그대로 보인다 |
| 카드 | 원래 키는 React key와 원문 식별에 쓴다. 보이는 dt, 빈 인자 이름, 가려진 칸 안내만 metadata의 이름으로 바꾸고 없는 이름은 원래 키로 보인다. 선언 밖 원래 키가 표시 이름과 같거나 한 카드에서 문구가 겹치면 해당 줄 모두 `표시 이름 (rawKey)`로 원래 키를 병기한다. 병기 결과가 다른 최종 이름과 다시 겹치면 겹친 줄에 번호를 덧붙이며, 카드 전체의 이름과 이미 붙인 번호를 피한다. dt, 빈 항목, 가림 안내는 원래 인자 순서에 따른 같은 최종 이름을 쓴다. HTML·마크다운으로 읽지 않는다 |

Python producer, Java 카탈로그 소비자와 웹 정제는 같은 규칙을 적용한다.

| 검사 대상 | 허용 범위 |
| --- | --- |
| 키 | `TOOL_IDENTIFIER_RE` 형식. `__proto__`, `constructor`, `prototype`은 거절 |
| 개수와 크기 | 최대 64개. 공백 없는 JSON의 UTF-8 길이는 16,384바이트 이하 |
| 값 | 앞뒤 공백이 없는 1~80 Unicode code point의 한 줄 문자열 |
| 금지 문자 | C0/C1, U+2028/U+2029, 방향 제어문자와 짝이 맞지 않는 surrogate |
| 충돌 | 같은 도구의 표시 이름은 겹치지 않으며 선언한 다른 원래 키와도 같지 않음 |

배열, 중첩 객체와 숫자는 표시 이름으로 받지 않는다.
불량 metadata만 버리고 기존 위험도와 승인 판정은 유지하며 값은 로그에 남기지 않는다.
표시 이름은 설치 정책, 이름 대응과 guard snapshot에 넣지 않는다.

표시 이름은 값이나 순서, 접기 조건, `argsJson`, 가림·식별자 선언, 승인 인자 원문과 그 해시, 묶음 조건, 상시 허락을 바꾸지 않는다.
`ConnectorActionDetails`가 현재 카탈로그로 표시 값을 만드는 기존 경계를 그대로 쓴다.
`ToolPolicy`나 `ConnectorToolPolicies`에 표시 이름을 섞지 않는다.
기존 경로의 요청은 그대로고 GET 목록과 POST 승인·거절의 응답에만 metadata를 더한다.
metadata 없는 선언을 읽는 옛 plugin과 옛 Control Plane 응답은 원래 키로 표시하는 호환 경로다.
옛 plugin은 arg_labels가 있는 도구 선언을 거절해 해당 플러그인을 카탈로그에서 뺄 수 있다.
활성 plugin이 새 metadata를 받는지 먼저 확인하고 플러그인 선언을 반영한 뒤 두 서비스 카드 노출을 확인한다.
실제 배포와 rollback은 운영 저장소 절차를 따른다.
`_guard_manifest`는 선언 전체의 canonical JSON을 해시하므로 표시 이름 변경도 manifest SHA를 바꾼다.
그 보호 계약은 유지한다. 도구 정책과 인자 원문 해시는 같지만 옛 금융 ticket/승인은 fail-closed로 무효화되어 재승인이 필요하다.
기존 guard 대역 검사는 표시 이름을 바꾼 뒤 옛 ticket이 거절되는지 확인한다.

처음 선언할 이름은 실제 입력 스키마가 있는 Gmail의 WRITE 도구와 네이버 블로그의 `read_draft`, `save_draft`, `overwrite_draft`에 한정한다.
인자가 새로 추가되거나 모르는 도구는 원래 키를 유지한다.
승인 카드를 위한 가짜 거래·금융 producer와 실계정 접근은 범위 밖이다.

## 호출에서 실행까지

모델이 플러그인 도구를 부르고, 판정을 거쳐 실행되거나 승인 카드에서 승인되어 실행되기까지다.

1. 모델이 플러그인 도구를 부르면 `fos-ctx` hook 이 대응 파일에서 원래 이름을 찾아 `POST /internal/hermes/connector-policy` 로 profile 토큰과 서명을 보낸다.
2. Control Plane 은 session 으로 실행을 찾고 그 에이전트의 바인딩과 카탈로그로 판정한 뒤 `connector_action` 에 한 줄을 남긴다.
3. 허용이면 `allow` 를 답하고 hook 이 MCP 서버에 `tools/call` 을 보낸다. 바인딩 profile 의 결과는 external-data 로 감싼다. 일반 쓰기도 여기로 온다.
4. 거절이면 `block` 과 까닭을 답한다.
5. 금융 준비처럼 승인이 필요한 호출이면 `PENDING` 줄과 인자, `APPROVAL_REQUESTED` 알림을 저장하고 대화 SSE 의 `approval` 사건을 보낸 뒤, hook 에는 `block` 과 승인 요청 번호를 답한다. 모델은 다시 부르지 않고 turn 을 마친다.
6. 사용자가 승인하면 행 잠금 아래 `EXECUTING` 으로 커밋하고 `POST /api/connectors/{id}/execute` 로 승인 줄 에이전트의 profile 에서 MCP 서버를 자식으로 한 번 띄워 `tools/call` 한다. `SUCCEEDED` 와 결과를 저장하고 알림 줄과 자동 turn 으로 결과를 전한다.

## 플러그인 도구 정책

### 도구 정책

`schema: 2` 는 그 MCP 서버의 도구마다 위험도와 승인 방식을 `tools` 에 선언한다([ADR-049](../../../../connectors/docs/adr/ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md)).
도구를 고르는 방법과 예시는 [플러그인 만들기](../../../../connectors/README.md) 의 「도구 정책」 이, 칸의 모양 검사는 `hermes/plugins/dashboard-profile-api/connector_schema.py` 가 갖는다.

| 칸 | 뜻 |
| --- | --- |
| `tools.<이름>` | 키는 MCP 서버의 원래 도구 이름이다 |
| `tools.<이름>.risk` | 위험도. 필수 |
| `tools.<이름>.approval` | 승인 방식. 없으면 그 위험도의 기본값 |
| `tools.<이름>.title` | 승인 카드와 알림 줄에 보일 사람 말. 없으면 `이름 없는 동작` 으로 보인다 |
| `tools.<이름>.grant` | 기존 플러그인 선언을 읽기 위해 받는 칸이다. 새 허락은 만들지 않는다 |
| `tools.<이름>.outbound` | 참이면 데이터를 계정 밖의 사람에게 보낸다는 선언이다. 참인 도구는 `approval` 이 `required` 이고 `grant` 가 거짓이어야 한다. `READ` 가 아니고 `approval` 이 `required` 인 도구가 빠뜨리면 manifest 를 거절한다. 그 밖의 도구는 거짓으로 채운다 |
| `tools.<이름>.conversation_grant` | 대화 허락을 받아도 되는 도구라는 선언이다. 없으면 거짓이다. `approval` 이 `required` 이고 `outbound` 가 거짓인 도구에만 선언한다. 대화 허락을 거둔 뒤로 판정에 쓰지 않는다([정한 규칙](README.md#정한-규칙)) |
| `tools.<이름>.identifiers` | 승인 카드가 길이로 가리지 않을 맨 위 인자 이름. `approval` 이 `required` 인 도구에만 선언한다([식별자 인자 규칙](README.md#정한-규칙)) |
| `tools.<이름>.secret_arguments` | 기록에 남기면 안 되는 값을 받는 인자 이름의 배열. 선언한 도구는 작업 기록과 실패한 호출의 기록, WARN 로그에 값을 모두 가리고 칸 이름과 배열의 모양만 남긴다. 위험도와 상관없이 선언하고 `identifiers` 와 겹칠 수 없다. Control Plane 이 읽을 수 없는 선언이면 그 플러그인을 없는 플러그인으로 다룬다([ADR-20261225 / plugin-secret-arguments](../../../../connectors/docs/adr/ADR-20261225-plugin-secret-arguments.md)) |
| `tools.<이름>.payment_context` | 참이면 판정이 허용할 때 그 대화의 마지막 결제 넘기기 맥락을 응답에 싣고 hook 이 인자 `_fos_payment` 로 넣는다. 없으면 거짓이다. `READ` 도구에만 선언한다(아래 「도구 호출 판정」) |
| `tools.<이름>.control_plane_only` | 참이면 모델의 도구 목록에서 빼고 모델의 직접 호출을 거절한다. Control Plane 의 준비 경로에서는 보호 선언을 확인한 뒤에만 부른다. |
| `tools.<이름>.pending` | `"replace"` 이면 그 도구의 새 승인 줄이 같은 사용자의 같은 도구에서 답을 기다리는 앞 줄을 닫는다. 값은 `"replace"` 하나이고, 없으면 줄이 저마다 남는다. `approval` 이 `required` 인 도구에만 선언한다(아래 「승인이 필요한 호출」). 이 칸을 모르는 옛 대시보드 plugin 은 그 플러그인을 카탈로그에서 빼므로 대시보드 plugin 을 먼저 배포한다 |
| `tools.<이름>.scheduled_write` | 사용자가 지시로 시키면 예약 작업이 묻지 않고 해도 되는, 되돌릴 수 있는 쓰기라는 선언. 없으면 닫힌다. `WRITE` 이고 `outbound` 를 거짓으로 적은 도구에만 선언한다. 선언하지 않은 쓰기는 지시가 시켰어도 `READ_ONLY_RUN` 으로 거절한다. Control Plane 이 읽을 수 없거나 조건에 맞지 않는 선언이면 플러그인은 두고 그 도구만 닫힌 것으로 읽는다([설계](../../proactive/scheduled-write-permission/design.md#도구-선언)) |
| `tools.<이름>.formula_free` | 수식을 받지 않을 맨 위 인자 이름 하나. 그 인자는 글, 수, 참거짓, 빈 값만 든 배열(겹친 배열 포함)이어야 하고, 다른 인자의 글까지 하나라도 수식으로 읽힐 수 있으면 호출 전체를 거절한다. 앞 빈칸을 뺀 첫 글자가 `=` 이나 `+`(전각 포함)이거나, `-` 로 시작하는데 나머지가 수와 전화번호, 백분율의 글자뿐이 아닌 글이다. 작은따옴표로 시작하는 글은 받는다. `READ` 가 아닌 도구에만 선언한다 |
| `tools.<이름>.unmarked_read` | 참이면 서버가 읽기인지 쓰기인지 알리지 않은 도구를 이 선언만으로 읽기로 연다. 없으면 거짓이다. 원격 플러그인의 `READ` 도구에만 뜻이 있다. 서버가 `readOnlyHint`, `destructiveHint`, `idempotentHint` 가운데 하나라도 주면 선언보다 그 표시를 따른다([법령 검색 설계](../law-search/design.md#읽기-표시가-없는-도구)) |
| `default_tool_policy` | `tools` 에 없는 도구의 처리. `deny`(없을 때의 기본값)나 `ask` 만 받는다. 아래 「일부 도구만 선언하기」 |

| 위험도 | 뜻 | 기본 `approval` | 하한 |
| --- | --- | --- | --- |
| `READ` | 외부 상태를 바꾸지 않는 조회 | `none` | 없다 |
| `SENSITIVE` | 상태는 바꾸지 않지만 결과가 민감하거나 데이터를 제3자에게 보이게 한다 | `required` | `required` |
| `WRITE` | 되돌릴 수 있는 쓰기 | `required` | `none` |
| `DESTRUCTIVE` | 되돌리기 어려운 쓰기 | `always` | `always` |
| `FINANCIAL` | 돈이 움직인다 | `always` | `always` |
| `PURCHASE` | 새 구매는 [ADR-20261214 / purchase-last-choice](../../../adr/ADR-20261214-purchase-last-choice.md)를 따른다. 아래는 2026-12-14 이전 플러그인 경로다. 최종 결제 조건 카드에서 승인한 뒤 보호된 결제 실행기가 결제 단추를 한 번 누르고, 그 카드를 쓰지 않는 고르기는 사람이 결제한다. 최종 결제 승인은 2026-12-10 부터 끄는 설정 없이 늘 켜져 있다. 위험도 `PURCHASE`, 주문서 종류 `CHECKOUT`, 사람이 연 대화에서만 시작하는 규칙은 [ADR-20261113 / purchase-checkout](../../../adr/ADR-20261113-purchase-checkout.md)가 그대로다 | `always` | `always` |

| `approval` | 뜻 |
| --- | --- |
| `none` | 승인 없이 바로 실행한다. 판정 줄은 남긴다 |
| `required` | 기존 플러그인 선언의 승인 방식이다. 일반 호출에서는 승인 없이 실행한다 |
| `always` | 금융과 구매 도구를 모델의 직접 호출 목록에서 뺀다. 일반 호출은 승인 없이 실행한다 |

- 선언이 하한보다 느슨하거나 모양이 틀리면 그 플러그인을 카탈로그에 내지 않는다. Control Plane 도 카탈로그를 읽을 때 하한을 한 번 더 보고, 느슨한 플러그인은 없는 플러그인으로 다룬다
- `verify.tool` 과 `options.tool` 은 `READ` 와 `none` 이어야 한다
- `"grant": false` 인 도구는 모델에게 보인다. 모델에게서 빼는 것은 `approval: always` 인 도구뿐이다
- 카탈로그 응답의 `grant` 와 `identifiers` 는 기본값을 채운 값이다. 이 칸을 내지 않는 옛 대시보드 plugin 이면 Control Plane 은 `grant` 를 `approval` 이 `required` 인 도구에서 참으로, `identifiers` 를 빈 목록으로 읽는다
- MCP 서버 이름을 등록 규칙으로 바꾸고 소문자로 맞춘 값이 Control Plane MCP 의 것과 같으면 카탈로그에 내지 않는다. 그 플러그인의 도구가 Control Plane 도구와 같은 이름으로 읽힐 수 있기 때문이다
- 등록 이름의 앞부분(`mcp__<서버>__`)이 너무 길면 카탈로그에 내지 않는다. 등록 이름을 줄일 때 Control Plane 의 접두사 검사가 그 서버의 긴 도구를 선언 없는 도구로 읽기 때문이다

**`schema: 1` 플러그인에서 확인 도구와 선택지 도구 밖의 도구는 모두 막히고 승인 줄이 된다.** 조회 도구도 마찬가지다.
`schema: 1` 은 `tools` 를 선언하지 않으므로 그 밖의 도구를 모두 `WRITE` 와 `required` 로 읽는다. 승인 없이 조회를 쓰려면 그 plugin 이 `schema: 2` 로 올려 조회 도구를 `READ` 로 선언해야 한다.

**`assistant.json` 이 없는 표준 플러그인(`schema: 3`)의 도구는 모두 첫 호출에 승인을 받는다**([ADR-20261101 / plugin-without-assistant-json](../../../../connectors/docs/adr/ADR-20261101-plugin-without-assistant-json.md)).
`schema: 1` 처럼 `WRITE` 와 `required` 로 읽되, 운영자가 읽어 본 선언이 없으므로 대화 허락은 닫는다.
상시 허락은 연결의 마지막 확인에서 `readOnlyHint` 가 참이었던 도구(`connector_connection.listed_tools`)에만 열고, 나머지는 호출마다 승인이다. 판정과 승인 카드의 `grantAllowed`, 허락을 만드는 승인이 같은 조건을 본다.
연결 확인이 받은 목록에서 표시가 거짓이거나 빠진 도구, 승인 실행의 응답이 `read_only: false` 인 도구는 그 트랜잭션에서 표시와 상시 허락을 함께 거둔다. 그 뒤 호출은 다시 승인을 받는다. `destructiveHint` 와 `openWorldHint` 는 판정에 쓰지 않는다.

#### 일부 도구만 선언하기

**`default_tool_policy: ask` 는 일부 도구만 선언하고 나머지를 `schema: 3` 의 도구처럼 호출마다 묻는다**([ADR-20261101 / plugin-without-assistant-json](../../../../connectors/docs/adr/ADR-20261101-plugin-without-assistant-json.md) 「남은 단계」 4).
`schema: 2` 에서만 선언할 수 있다. 선언한 도구는 지금처럼 그 선언으로 판정하고, `tools` 에 없는 그 서버의 도구는 `schema: 3` 의 선언 없는 도구와 같은 규칙을 쓴다.
대시보드 plugin 이 `ask` 일 때만 카탈로그 항목에 `default_tool_policy: "ask"` 를 싣는다. `deny` 와 칸이 없는 항목은 이 칸이 없다.

- **받는 값은 `deny` 와 `ask` 뿐이다.** 선언하지 않은 도구를 읽기로 보는 것처럼 사람이 보지 않고 열리는 기본값은 받지 않는다
- 선언하지 않은 도구는 `WRITE` 와 `required` 로 읽고 대화 허락은 닫는다. 읽기 표시(`readOnlyHint`)가 있는 도구만 첫 승인 뒤 상시 허락을 열고, 표시를 거두면 상시 허락도 닫는다. 규칙은 `ToolPolicyDecision.decide` 의 `schema: 3` 규칙을 그대로 쓴다
- 카탈로그에 칸이 없으면 선언하지 않은 도구를 거절한다. 옛 Control Plane 은 이 칸을 모르므로 거절하고, 새 Control Plane 이 옛 대시보드 plugin 의 카탈로그를 읽어도 칸이 없어 거절한다. 어느 쪽이든 느슨해지지 않는다
- `ask` 플러그인의 선언하지 않은 도구는 거절되지 않으므로 위 「선언하지 않은 도구」 의 수에 넣지 않는다
- 연결 확인이 `tools/list` 대신 확인 도구를 부르므로(`schema: 2`), `listed_tools` 는 기록되지 않고 읽기 표시도 없다. 지금은 `ask` 플러그인의 선언하지 않은 도구가 상시 허락 없이 호출마다 승인이다

#### 이름 대응

Hermes 는 MCP 도구를 `mcp__<서버>__<도구>` 로 등록하면서 글자를 바꾸고 긴 이름을 줄인다([`hermes/docs/contract/tool-hooks.md`](../../../../hermes/docs/contract/tool-hooks.md#mcp-도구의-등록-이름) 의 "MCP 도구의 등록 이름").
등록 이름에서 원래 이름을 되찾을 수 없으므로, 설치가 대응을 그 profile 의 `.fos-connector-tools.json` 에 적는다. 형식은 `hermes/plugins/dashboard-profile-api/connector_state.py` 가 갖는다.
hook 은 `prefix` 로 그 호출이 어느 플러그인 서버의 것인지만 알고, 원래 도구 이름은 `tools` 에서만 찾는다. 이 파일이 있는 profile 에서만 hook 이 플러그인 도구 호출을 묻는다.

manifest 와 맞는 서버 항목은 그 플러그인이 `errors` 표에 선언한 코드 목록을 `errors` 칸에 함께 넣는다. 판정에는 쓰지 않고, fos-ctx 의 실행 기록이 그 서버의 도구가 낸 오류 코드를 이 목록에 있을 때만 오류 종류로 보낸다([fos-ctx 「도구 기록을 보낸다」](../../../../hermes/plugins/fos-ctx/README.md#도구-기록을-보낸다)). 설치 상태 판정은 이 칸을 보지 않으므로, 칸이 없는 옛 파일도 설치가 끝난 것으로 보고 다음 설치나 붙이기가 다시 쓴다.

manifest 와 맞는 서버의 `payment_tools`에는 결제 맥락을 요청한 도구의 등록 이름을 넣는다. 다시 받은 허용 답에는 결제 맥락이 빠지므로 이 도구의 판정은 한 번만 묻는다. 목록이 없는 옛 파일도 한 번만 묻고, 빈 목록은 결제 맥락이 필요한 도구가 없다는 뜻이다.

manifest 와 맞는 서버가 상품 고르기 카드 도구(`execution_guard.offer_tool`)를 선언했으면 그 등록 이름을 `offer_tools` 칸에 넣는다. fos-ctx 는 그 호출의 정책 질의만 25초까지 기다린다. Control Plane 이 판정 안에서 판매처 화면을 다시 읽기 때문이다. `offer_tools`가 없는 옛 파일은 시도마다 3초를 기다린다.

manifest 와 맞는 서버가 금융 준비 도구(`execution_guard.prepare_tool`)를 선언했으면 그 등록 이름을 `prepare_tools` 칸에 넣는다. Control Plane 은 이 판정 안에서 외부 서비스를 읽어 승인 카드를 만들므로, fos-ctx 는 이 호출을 25초까지 기다리고 한 번만 묻는다.

- 금융 준비의 시간 제한은 안쪽일수록 짧다. 대시보드는 준비 안의 지원 확인과 도구 호출을 합쳐 15초, Control Plane 의 준비 읽기는 17초다
- 준비 한 번에 바인딩 지원 확인이 앞, 준비 안, 뒤에서 세 번 돈다. 확인 하나의 제한은 3초이고 다시 묻지 않는다. 앞뒤 확인은 상태 조회라 보호 선언이 있는 플러그인 수만큼 길어질 수 있고, 합이 22초를 넘으면 아래 기한이 막는다
- Control Plane 은 정책 요청을 받은 뒤 22초가 지나면 승인 줄을 저장하지 않고 `deadline` 단계로 거절한다. fos-ctx 가 기다리기를 그만둔 뒤 카드가 뒤늦게 뜨지 않게 한다
- 같은 호출이 다시 와도 사용자 줄의 잠금 아래에서 같은 키의 줄을 먼저 찾으므로 승인 줄은 하나다
- fos-ctx 가 답을 받지 못하면 카드가 없다고 단정하지 않게, 결과를 모르고 카드가 늦게 뜰 수 있다는 글로 막는다

대시보드 plugin 이 만드는 대응 파일은 항상 `"isolated": false` 를 싣는다. 이는 일반 에이전트의 profile 에 플러그인을 붙인 바인딩 설치를 뜻하며, `servers` 에는 소유 기록의 모든 서버와 뗀 서버 기록의 서버를 싣는다. manifest 를 읽지 못한 서버는 빈 `tools` 로 싣는다.

`fos-ctx` 는 `isolated` 가 없으면 호환을 위해 `true` 로 읽고, `true` 또는 누락인 파일에서는 대응에 없는 MCP 도구와 `execute_code` 를 차단한다. 칸이 boolean 이 아니면 대응을 읽지 못한 것으로 처리해 MCP 도구, `execute_code`, 첨부 검사 도구를 차단한다. 이 호환·차단 규칙은 현행 설치 방식이 아니며, plugin 이 만드는 파일의 `false` 와 구별한다. 세 경우의 hook 처리는 [`hermes/plugins/fos-ctx/README.md`](../../../../hermes/plugins/fos-ctx/README.md) 의 「플러그인 도구 호출을 묻는다」 가 갖는다.

**바인딩 profile 에서 대응에 실리지 않은 플러그인 서버는 판정 없이 나간다.**
그래서 manifest 를 읽지 못했거나 소유 기록의 서버 이름이나 실행 정의가 지금 manifest 와 다른 서버도 소유 기록의 이름으로 빈 `tools` 와 함께 싣는다. Control Plane 은 그 서버의 도구를 선언 없는 도구로 막는다.

**떼기는 뗀 서버를 대응에서 빼지 않는다.**
떼기 전에 시작한 실행은 그 서버를 쥔 채 돌고, 대응에서 서버가 빠지면 그 실행의 호출이 판정 없이 나가기 때문이다.
떼기는 서버 이름을 뗀 서버 기록 `.fos-connector-detached.json` 에 남기고 대응에 그 서버를 빈 `tools` 로 싣는다. Control Plane 은 그 에이전트에 그 서버를 붙인 연결이 없어 막는다.

- 같은 플러그인을 같은 서버 이름으로 다시 붙이면 기록에서 지운다. 같은 서버 이름을 지금 붙은 플러그인이 쓰면 붙은 쪽의 도구를 싣는다
- 기록에는 만료가 없다. gateway 를 재시작한 뒤에는 떼기 전에 시작한 실행이 남지 않으므로 운영자가 지워도 된다
- 운영자가 뗀 서버와 같은 이름의 MCP 서버를 직접 등록하려면 먼저 기록에서 그 항목을 지운다. 남겨 두면 그 서버의 도구가 모두 판정에서 막힌다
- 실행 공간을 적용하지 않은 profile 에서는 터미널이나 파일 도구가 이 파일을 고칠 수 있다. 실행 공간을 적용한 profile 의 컨테이너에는 이 파일이 없다. 지금은 정책 밖 profile 의 셸을 켜지 않는다([ADR-086](../../../adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md))

#### 도구 호출 판정

`POST /internal/hermes/connector-policy` 는 hook 과 Control Plane 사이의 약속이다.
인증은 그 profile 의 MCP 토큰이다. 요청 칸은 `ConnectorPolicyRequest` 가, 응답 칸은 `ConnectionDtos.ConnectorPolicyResponse` 가 갖는다.
`args_json` 은 hook 이 도구 인자를 키를 정렬하고 공백 없이 직렬화한 JSON 글이다.

서명은 `_fos_ctx` 와 같은 key 의 HMAC-SHA256 이다.
서명할 글은 `v1-connector-policy`, `hermes_tool`, `root_session_id`, `session_id`, `tool_call_id`, `args_json` 의 UTF-8 바이트를 SHA-256 한 소문자 16진수를 이 순서로 줄바꿈 하나로 이은 것이다.
인자를 글로 보내고 그 글을 서명하므로 Python 과 Java 의 JSON 직렬화가 달라도 검증이 맞는다.

| 갈리는 지점 | 처리 |
| --- | --- |
| 토큰이나 서명이 틀리다. `args_json` 이나 식별자 칸이 길이 상한을 넘거나 `args_json` 이 object 가 아니다. `tool` 이 도구 이름 형식이 아니다 | 403. 줄을 남기지 않고 hook 은 막는다. 상한은 `ConnectorPolicyController` 가 갖는다 |
| session 으로 origin 실행을 찾지 못한다. 중지한 실행과 등록 안 된 자식 session 이 그렇다 | 막고 줄을 남기지 않는다 |
| 실행의 에이전트에 붙은 바인딩 가운데 `hermes_tool` 이 그 서버의 접두사로 시작하는 것이 없거나 둘 이상이다 | 막고 줄을 남기지 않는다. 대시보드가 한 profile 에서 서버 이름이 겹치지 않게 막으므로 맞는 것은 하나다 |
| 연결의 주인이 실행의 사용자와 다르거나, 바인딩의 profile 이 토큰의 profile 과 다르다 | 막고 줄을 남기지 않는다 |
| manifest 를 읽지 못해 바인딩에 적어 둔 서버 이름으로 골랐다 | `POLICY_UNAVAILABLE` 로 거절한다 |
| 그 밖 | 연결과 바인딩이 모두 `READY` 일 때만 `READY` 로 넘겨 판정하고 `connector_action` 에 한 줄을 남긴다. 줄의 에이전트는 판정한 실행의 에이전트다 |

판정은 Hermes 와 DB 를 모르는 `ToolPolicyDecision.decide` 가 조건을 위에서부터 보고 처음 맞는 것으로 정한다. 조건과 순서, 거절 까닭은 그 함수와 `ActionDenyReason` 이 갖는다.
카탈로그와 그 읽기 실패는 잠시 메모리에 두며 시간은 `ConnectorPolicyProperties` 가 갖는다.
`allow` 로 답하는 것은 허용일 때뿐이고, 거절과 승인 필요는 `block` 이다.

- Control Plane 은 hook 이 보낸 `tool` 을 그대로 믿지 않는다. 카탈로그의 서버 이름과 `tool` 로 등록 이름을 다시 계산해 `hermes_tool` 과 다르면 `tool` 이 없는 호출로 읽는다
- 선언 없는 도구를 받는 플러그인은 그 도구를 쓰기로 읽는다. 다른 서버의 이름이나 선언이 필요한 플러그인의 선언 없는 도구는 `UNDECLARED` 로 거절한다.
- 일반 쓰기와 외부로 보내는 도구는 승인 카드 없이 실행한다. 설정해 둔 상시 허락과 대화 허락은 배포 때 거두고 이후에는 만들지 않는다.
- 배포 전에 뜬 카드는 기한까지 남는다. 기존 카드에서 승인하면 저장한 인자로 실행하고, 허락 기간이나 대화 허락을 요청하면 거절한다.
- 금융 준비 도구 호출은 판정 전에 `ConnectorFinancialIntake` 로 넘긴다. 입력은 `{v: 1, tool, args}` 이며 플러그인이 `execution_guard.operations` 에 선언한 실행 도구만 받는다. 같은 호출 키의 금융 줄이 있으면 그 승인 번호로 답한다. 준비한 주문은 승인 요청으로 돌려주고, 선언한 거절 사유와 같은 의도 차단은 도구 응답에서 안내한다. 살펴보기 트리의 금융 준비는 승인 줄을 만들지 않는다. 일반 예약 작업은 선언이 허용하면 준비할 수 있으며 주문마다 사람의 승인을 기다린다. 토스에서 열린 동작은 [토스증권 플러그인](../tossinvest-connector/README.md)이 갖는다.
- 상품 고르기 카드를 쓰는 구매는 사람이 판매처 단추를 눌러 승인한다. Control Plane 이 그 카드의 예상 합계 안에서 준비와 실행을 연다.
- `PURCHASE` 도구는 `FINANCIAL` 과 같이 직접 호출을 `RISK_NOT_OPEN` 으로 거절하고 상시 허락과 대화 허락을 만들지 않는다. 금융 보호 선언의 `operations` 에 든 도구만 연다(선언 검사가 본다).
- 금융 준비 도구가 `attended_only` 이고 호출한 실행이 사람이 없는 실행이면 금융 준비로 넘기지 않고 아래 판정이 `ATTENDED_ONLY` 로 거절한다. 같은 키의 금융 줄이 이미 있는 다시 오기는 지금처럼 금융 준비가 맡는다([ADR-20261113 / purchase-checkout](../../../adr/ADR-20261113-purchase-checkout.md))
- `attended_only` 를 선언한 도구를 사람이 없는 실행이 부르면 위험도와 상관없이 `ATTENDED_ONLY` 로 거절하고 승인 줄을 만들지 않는다. 사람이 없는 실행은 호출한 실행의 트리 루트 줄의 `agent_execution.unattended` 가 참인 것이다. 예약 작업 turn, 먼저 살펴보기 turn(매일 깨우기와 사건 감지 포함), 그 트리가 맡긴 일의 결과를 전하는 turn 이 참이다. 사람이 누른 결과 다시 전달은 거짓이다. 트리 루트 줄을 찾지 못하면 참으로 본다. 순서는 `RISK_NOT_OPEN` 뒤, 아래 살펴보기 읽기 경계 앞이다. Control Plane 은 boolean 이 아닌 값을 참으로 읽는다([정한 규칙](README.md#정한-규칙))
- 사람이 시작하지 않은 실행과 그것이 맡긴 실행은 위험도가 `READ` 인 도구만 허용한다. 실행 줄의 `view_only` 로 판정한다. 승인 방식이 `none` 인 쓰기도 거절하고 카드로 제안하라고 알리며, 승인 줄을 만들지 않는다. 플러그인이 선언하지 않은 도구는 읽기인지 알 수 없어 거절한다. 질문 카드에 답하거나 계획 카드에서 시작한 뒤의 실행도 이 경계를 받는다. 할 일 카드나 제안 카드를 눌러 사람이 시작한 실행은 받지 않는다. 실행 종류와 까닭은 [기본 열린 도구 설계](../../agent/open-agent-tools/design.md)의 "제안만 하는 실행" 이 갖는다.
- 살펴보기 트리에서는 거기에 더해 승인 방식이 `none` 이 아닌 도구를 읽기도 거절한다. 사용자가 단추로 연 살펴보기는 승인 방식이 `none` 인 쓰기를 허용한다. 계정 안에서 되돌릴 수 있는 일반 쓰기는 명시적으로 `none` 을 선언할 수 있다. 하루 정리(계기 `MEMORY_ORGANIZE`) 트리의 호출이 로그인 화면에서 멈춰도 넘기기를 남기지 않는다. 로그인 뒤 이어 가는 실행이 새 루트로 열려 이 트리를 벗어나기 때문이다. 예약 작업은 살펴보기 트리가 아니라 승인 방식이 `none` 이 아닌 읽기 도구도 허용한다([ADR-080](../../../adr/ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md))
- 허용한 호출의 플러그인이 `owner_browser_env` 를 선언했으면(사용자의 브라우저를 쓴다) 줄을 남기기 전에 브라우저 차례를 청한다(`BrowserTurnRequests`). 사용자마다 브라우저가 하나라 한 건씩 쓴다. 차례가 아니면 줄 없이 막고 작업 과정에 막은 줄을 남긴다. 막는 글은 사유마다 다르다. 다른 일이 쓰거나 사람이 쓰는 중이면 하위 작업에는 지금 단계에서 멈추라는 글을, 그 밖의 실행에는 `browser_turn_wait` 로 기다린 뒤 다시 부르라는 글을 준다. 사람이 가져갔으면(`TAKEN`) 브라우저를 다시 부르지 않고 짧게 끝내라는 글이고, 사람에게 넘긴 카드가 열렸으면(`HANDED`) 카드를 마칠 때까지 기다리라는 글이며, 너무 오래 기다렸으면(`GAVE_UP`) 포기했다고 알리라는 글이다. 승인한 실행은 판정이 아니라 승인 길에서 줄에 선다. 줄과 사유는 [브라우저 잠금 설계](../../browser/browser-lock/design.md) 의 "차례 줄의 바뀜", "승인한 실행의 줄 서기" 가 갖는다
- 같은 호출이 다시 오면 처음 판정을 그대로 돌려준다. 같은 호출인지는 profile, 루트 session, session, `tool_call_id` 로 만든 `dedupe_key` 로 안다
- `dedupe_key` 가 같아도 `hermes_tool` 이나 인자의 해시가 처음 줄과 다르면 막고 새 줄을 남기지 않는다. 앞의 허용이 다른 도구나 다른 인자에 나가지 않게 한다
- 허용한 호출이 다시 왔을 때 그 연결과 바인딩이 이제 `READY` 가 아니면 막는다. 해제하거나 뗀 연결에 앞의 허용이 나가지 않게 한다
- `payment_context` 를 선언한 도구를 허용할 때는 응답에 `payment_context`(`{v: 1, handed_off_at_ms, final_amount_krw, expected_total_krw, url}`)를 싣는다. 호출한 실행의 대화와 사용자, 그 플러그인이 같은 승인 줄 가운데 결제 넘기기(`payment`)를 적은 `SUCCEEDED` 줄을 넘긴 시각이 늦은 것부터 하나 고른다(`ConnectorPaymentContexts`). 찾지 못하면 칸 없이 허용한다. 같은 호출의 다시 오기는 맥락을 다시 찾지 않는다. hook 은 그 맥락을 도구 인자 `_fos_payment` 로 덮어 넣고, 칸이 없는데 모델이 그 인자를 보냈으면 `null` 로 덮는다. 시각과 금액을 모델 인자로 받지 않는 까닭은 모델이 앞선 주문의 값을 넣으면 예전 주문을 이번 구매로 확인하기 때문이다
- 더 최근의 최종 결제 시도가 있으면 예전 수동 결제 넘기기의 맥락을 건네지 않는다. Control Plane 이 해당 시도의 주문서 참조로 결과를 확인하고, 같은 주문이 확인돼야 결제 완료를 기록한다
- 허용하는 호출의 플러그인이 칸이나 단추 연결을 선언했거나 중계하는 원격 플러그인이고 그 연결 값이 암호문 칸에 있으면 응답에 `credential`(일회용 값 표식)을 넣는다(`ConnectorPolicyCredentials`). 표식은 그 판정 줄, 연결, profile, session, `tool_call_id` 에 묶이고 5분 뒤나 한 번 쓰면 끝난다. 같은 호출의 다시 오기에도 새 표식을 준다. hook 은 이름 대응에 `credential: true` 인 서버의 호출에만 그 표식을 인자 `_fos_credential` 로 넣고, 실행기가 그 인자를 떼어 `POST /internal/connector-values` 로 값을 받는다. 판정 조건과 순서는 바뀌지 않는다. 모양과 확인 순서는 [사용자 비밀값 보관 설계](../../platform/user-secret-store/design.md) 의 "값 표식", "값 받기 경로" 가 갖는다

`NOT_READY` 로 막을 때 모델에게 주는 글은 바인딩마다 다르다.

| 바인딩 | 모델에게 주는 글 |
| --- | --- |
| 연결은 `READY` 이고 반영 예정이 남았다 | 대개 몇 분 안에 저절로 반영되니 잠시 뒤 다시 시도하라. 붙인 직후에는 공유 gateway 의 MCP 설정 맞추기와 Control Plane 의 반영 예정 확인을 기다려야 한다([ADR-20261204 / connector-apply](../../../../connectors/docs/adr/ADR-20261204-connector-apply.md)) |
| 재시작 대기다 | 저절로 풀리지 않으므로 관리자의 반영을 기다리라 |
| 둘 다 아니다 | 외부 서비스 연결 화면에서 연결을 확인하라. 반영 예정 확인이 한 번 실패했거나 정책 hook 이 꺼진 경우라 저절로 풀리지 않는다 |

| 판정 밖에서 갈리는 지점 | 처리 |
| --- | --- |
| Control Plane 이 hook 의 기다리는 시간 안에 답하지 않는다 | hook 이 막는다. 요청이 뒤늦게 닿아도 `dedupe_key` 로 줄이 하나다 |
| 같은 `dedupe_key` 로 둘이 동시에 온다 | 유니크 제약에 걸린 쪽이 먼저 저장된 줄을 다시 읽어 돌려준다 |
| profile 의 `fos-ctx` 가 꺼졌거나 옛 버전이다 | 호출은 판정 없이 나간다. 연결 확인이 `policy_hook` 을 보고 그 바인딩을 `PENDING` 으로 둔다 |

도구 호출의 판정과 기록을 맡는 Control Plane 클래스는 아래와 같다([ADR-049](../../../../connectors/docs/adr/ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md)).

| 클래스 | 하는 일 |
| --- | --- |
| `connector.approval.presentation.ConnectorPolicyController` | `POST /internal/hermes/connector-policy`. profile 토큰으로 인증한 요청을 받아 서명을 확인하고 판정을 돌려준다 |
| `connector.approval.application.dto.ConnectorPolicyRequest` | 요청 본문과 서명 검증. `_fos_ctx` 와 같은 key 를 쓰고 HMAC 은 `mcp.application.McpCallContext` 의 것을 부른다 |
| `connector.approval.application.ConnectorPolicyService` | 실행과, 그 실행의 에이전트에 붙은 바인딩과, 카탈로그를 찾아 판정하고 `connector_action` 한 줄을 남긴다. 승인 줄이면 같은 트랜잭션에서 `APPROVAL_REQUESTED` 알림도 남긴다 |
| `connector.approval.application.ConnectorFinancialIntake` | 플러그인의 금융 준비 도구 호출을 금융 준비로 넘긴다. 살펴보기 트리와 지금 열지 않는 동작은 줄 없이 막는다([ADR-20261013 / financial-order-opening](../../../adr/ADR-20261013-financial-order-opening.md)) |
| `connector.approval.application.ConnectorApprovalReply` | 서비스가 승인 줄로 판정한 호출의 hook 응답을 조립하는 package-private 함수다. 대화가 없으면 승인 화면을 약속하지 않고, 승인 요청 번호와 차단 응답을 돌려준다 |
| `connector.connection.application.ConnectorCatalogCache` | 판정 경로가 쓰는 카탈로그를 60초 동안 메모리에 둔다. 연결 화면의 플러그인 목록은 쓰지 않는다. 플러그인 이름(`ConnectorNameLookup`)과 대화의 연결 카드, 값의 사본이 남는지(`ConnectionSecretCopies`)는 이 값을 쓴다. 60초 늦어도 위험이 없다 |
| `connector.action.domain.ToolPolicyDecision` | 판정 함수. Hermes 와 DB 를 모른다 |
| `connector.action.domain.ConnectorAction` | 판정 한 줄과 승인 줄. 승인 상태 전이를 갖는다 |

#### hook 이 켜져 있는지

`GET /api/connectors` 는 `policy_hook` 을 함께 낸다. 그 조건은 `hermes/plugins/dashboard-profile-api/connector_status.py` 가 갖고, 대응 파일은 서버 목록과 `connector`, `prefix` 까지만 견주고 서버마다의 `tools` 는 보지 않는다.

- 설치는 그 profile 의 `fos-ctx` 를 묶음의 버전으로 바꾸고, 파일이 바뀌었으면 `plugin_updated: true` 로 답한다. 떠 있는 gateway 가 옛 코드를 쥐고 있을 수 있어 Control Plane 은 그 바인딩을 재시작 대기로 둔다
- 서버 정의의 `tools.exclude` 나 대응의 서버별 `tools` 가 어긋나면 그 플러그인 항목만 `configured` 가 거짓이고 `policy_hook` 은 그대로다([ADR-20261204 / connector-apply](../../../../connectors/docs/adr/ADR-20261204-connector-apply.md)). 그래서 플러그인 하나의 manifest 가 바뀌어도 같은 profile 의 다른 플러그인은 판정을 통과한다
- 어긋난 서버의 금융·구매 도구와 `control_plane_only: true` 인 도구는 공유 gateway 를 재시작하기 전까지 모델에 등록된 채일 수 있다. 그 호출도 hook 이 묻고, 그 바인딩은 `READY` 가 아니어서 Control Plane 이 막는다
- 대응에서 서버가 빠지면 판정 없이 나가므로 서버 목록과 접두사가 다르면 계속 `policy_hook` 이 거짓이다. 거짓이면 대시보드가 조건 이름만 경고 로그에 남긴다
- 대응 파일이 없을 때는 소유 기록과 뗀 서버 기록으로 계산한 대응에 서버가 없어야 참이다. 연결을 한 번도 붙이지 않은 profile 이 여기 든다. hook 은 파일이 없으면 플러그인이 없는 profile 로 읽는데, 판정할 플러그인 서버가 없으니 판정을 거치지 않는 도구도 없다. 계산한 대응에 서버가 있는데 파일이 없으면 거짓이다. 대응 파일이 링크이면 거짓이다. 나머지 조건(`fos-ctx` 가 켜져 있고 묶음의 버전과 같은지)은 파일이 없어도 그대로 본다
- 대응 파일이 있든 없든, 설정의 `mcp_servers` 에 대응에 없는 플러그인 서버(운영 목록의 플러그인이 선언한 서버 이름, 실행기 정의, 원격 중계 정의)가 남아 있으면 거짓이다. 붙이기가 설정을 쓴 뒤 소유 기록과 대응 파일을 쓰기 전에 멈추면 이렇게 남는다. 같은 연결을 다시 붙이거나 떼면 풀린다
- 아침 브리핑과 사람이 없는 실행은 그 profile 의 `policy_hook` 이 참이어야 돈다. 그래서 연결이 없는 사용자도 이 칸이 참이어야 한다
- 연결 확인과 관리자 반영 완료는 설치를 다시 보낸 뒤에 `policy_hook` 을 읽는다. 옛 버전의 `fos-ctx` 를 가진 바인딩은 연결 확인 한 번으로 새 버전이 되고 재시작 대기가 된다
- Control Plane 은 `policy_hook` 이 참이 아니면 그 바인딩을 `READY` 로 두지 않는다. 옛 대시보드 plugin 은 이 칸을 내지 않고, 없는 칸은 거짓으로 읽는다
- 이 확인은 확인한 시점의 파일만 본다. 그 뒤 누가 설정을 바꾸면 다음 연결 확인 때 안다

#### 선언하지 않은 도구

연결 확인과 관리자 반영 완료는 MCP probe 가 낸 도구 가운데 `schema: 2` manifest 의 `tools` 에 없는 것을 세어 연결에 적고 연결 상태와 관리자 목록에 낸다.
선언하지 않은 도구가 있어도 바인딩은 `READY` 가 된다. 그 도구의 호출만 거절된다. `schema: 1` 과 `schema: 3` 은 세지 않는다. 두 schema 의 선언 없는 도구는 거절되지 않고 승인 줄이 된다. `default_tool_policy: ask` 인 `schema: 2` 도 세지 않는다.
중계하는 원격 플러그인은 [중계가 선언하지 않은 도구를 먼저 빼므로](../google-drive/design.md#도구-목록-거르기) probe 에 나타나지 않아 세지 않는다.

#### 거절한 이유 모아 보기

관리자 품질 화면의 "운영 지표" 탭의 "서버가 막은 플러그인 도구" 칸이 `GET /api/v1/admin/quality/tool-denials` 로 최근 30일의 거절을 이유로 묶어 많은 것부터 보인다. 이유마다 플러그인, 도구 이름, 막은 횟수가 있다.

- 이미 남긴 `connector_action` 의 `deny_reason` 을 읽을 때마다 센다(`ConnectorDenials`). 새로 저장하는 것은 없다. 줄을 남기지 않고 막은 호출은 들지 않는다
- 모든 그룹을 합치고 평가 전용 사용자의 호출은 뺀다. 사용자, 그룹, 대화, 도구 인자, 메시지는 응답에 없다
- 원래 도구 이름을 확인하지 못한 호출은 Hermes 등록 이름으로 센다
- 이유의 쉬운 말은 `web/packages/admin/src/lib/quality-api.ts` 가 갖는다. 화면이 모르는 이유는 코드를 함께 적어 보인다. `ActionDenyReason` 에 값을 더하면 계약의 `ToolDenialReason` 과 이 글도 더한다

그 칸 아래 "서버가 막은 화면 도구" 칸은 같은 응답의 `browser` 를 보인다. 서버가 잘못 막은 곳을 찾아 줄이려는 것이다. 이유마다 도구 이름과 막은 횟수가 있다.

- `execution_event` 의 오류 요약에 이미 남긴 거절 까닭 코드를 읽을 때마다 센다(`BrowserDenials`). 새로 저장하는 것은 없다. 코드의 뜻은 [`execution_event`](../../../../backend/docs/data-schema.md#execution_event) 가 갖는다
- 화면 도구의 실패한 `TOOL_COMPLETED` 줄 가운데 요약이 코드 모양(`BrowserToolSites.isRuleCode`)인 것만 센다. 접속 실패와 시간 초과의 요약은 가린 고정 글이거나 비어 있어 세지 않고, 그 글은 응답에 없다. 「그 밖」 으로도 묶지 않는다
- 까닭 코드를 남기지 않는 거절(로그인 화면, 사람만 누르는 요소, 읽기만 하는 실행, 주소 범위, 순서가 틀린 호출 등)은 들지 않는다. 실제 도구 이름을 모르는 중계 호출도 들지 않는다
- 결제 화면을 읽은 호출은 결제 화면 코드를 남긴다. 그 호출이 뒤에 다른 까닭으로 실패해도 결제 화면 거절로 센다
- 기간은 거절한 시각이 아니라 실행을 시작한 시각이 기간에 드는지로 본다. `execution_event` 에 시각 색인이 없어 사용자, 실행, 사건의 순서로 색인을 타고 읽는다
- 모든 그룹을 합치고 평가 전용 사용자의 실행은 뺀다. 사용자, 대화, 사이트, 도구 인자, 원문은 응답에 없다. 대화를 지우면 오류 요약이 비워져 그 대화의 거절은 빠진다
- 화면은 코드의 앞부분으로 쉬운 말을 고르고 코드를 늘 함께 보인다. 계약은 코드 목록을 갖지 않는다

### 사용자별 호출 제한

선택지 조회, 등록, 연결 확인은 MCP 서버를 자식 프로세스로 띄운다.
연결이 없는 사용자도 임의 값으로 부를 수 있어 사용자마다 동시 호출과 1분 동안의 호출 수를 제한한다. 값은 `application.yml` 의 `assistant.connector` 가, 코드는 `ConnectorCallLimiter` 가 갖는다.

- 넘으면 기다리지 않고 `CONNECTOR_RATE_LIMITED` 로 거절한다. 거절한 요청은 외부를 부르지 않고 횟수에 넣지 않는다
- 해제, 읽기, 카탈로그, 관리자 경로는 제한하지 않는다. 해제는 언제나 되어야 한다
- 상태는 JVM 메모리에 둔다. **Control Plane 이 한 대라는 전제다.** 여러 대로 늘리면 사용자마다 대수만큼 더 받는다. 재시작하면 횟수가 비워진다
- 일반 에이전트 실행의 한도와 별개다. 대시보드 plugin 의 전역 동시 한도도 그대로다

`connector.connection.application` 의 `ConnectorCallLimiter` 가 선택지 조회, 등록, 연결 확인을 사용자별로 제한한다. 한도는 `ConnectorProperties`(`assistant.connector`)가 갖고 상태는 JVM 메모리에 둔다. Control Plane 이 한 대라는 전제다.

### 승인이 필요한 호출

판정이 「승인 필요」 인 호출이 실행되기까지 갈리는 지점이다. 근거는 [ADR-050](../../../../backend/docs/adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md) 이다.
새 승인 줄이 생기면 `APPROVAL_REQUESTED` 알림이 함께 생겨, 사용자가 다른 화면에 있어도 그 대화로 올 수 있다. 그 줄이 끝나면 그 줄의 알림은 읽음이 된다([`docs/features/proactive/attention/README.md`](../../proactive/attention/README.md)).

| 상황 | 처리 |
| --- | --- |
| 같은 승인을 두 번 누른다 | 둘째는 `CONNECTOR_ACTION_NOT_PENDING` 이다. 실행은 한 번이다 |
| "내 브라우저"를 쓰는 플러그인의 줄을 승인했는데 브라우저를 켜지 못한다 | 승인 트랜잭션 전에 켜 보고(`ConnectorApprovalBrowser`), 못 켜면 409 `CONNECTOR_BROWSER_UNAVAILABLE` 이다. 줄은 `PENDING` 그대로라 다시 승인할 수 있고, 승인 피드백 사건도 생기지 않는다. 기능이 꺼졌으면 `BROWSER_DISABLED` 다([browser-cowork 스펙](../../browser/browser-cowork/spec.md) 의 REQ2) |
| 실행 요청이 시간 안에 답하지 않거나 연결이 끊긴다 | `UNKNOWN`. 다시 실행하지 않는다 |
| 도구가 `errors` 표에서 `outcome_unknown` 인 코드로 끝난다 | `UNKNOWN`. 다시 실행하지 않는다. 그 코드와 선택으로 선언한 `retry_key` 의 값 하나를 `result_text` 에 남겨 자동 turn 입력에 싣는다([ADR-092](../../../adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md)). 에이전트가 그 값을 실어 일반 쓰기를 다시 부르면 승인 카드 없이 실행하고 작업 기록에 남긴다 |
| 실행을 보낸 뒤 서버가 다시 뜬다 | 기동 정리(`ConnectorActionSweeper`)가 `EXECUTING` 을 `UNKNOWN` 으로 바꾸고 대화에 전한다 |
| 실행의 시간 제한보다 오래 `EXECUTING` 으로 남았다 | 주기 정리(`ConnectorActionExpirer`)가 결과를 적지 못한 것으로 보고 `UNKNOWN` 으로 바꾼다 |
| 사용자가 거절한다 | `REJECTED`. 알림 줄만 남긴다 |
| 승인 기한(`approval-ttl`) 안에 답이 없다 | `EXPIRED`. 알림 줄을 남기고 `APPROVAL_EXPIRED` 알림을 만든다 |
| 승인할 때 기한이 이미 지났다 | 실행하지 않고 `EXPIRED` 로 끝낸 줄을 200 으로 돌려준다 |
| 승인할 때 연결이나 그 줄의 에이전트에 붙은 바인딩이 `READY` 가 아니거나, 그 에이전트에서 연결을 뗐거나, 다시 읽은 정책에서 도구가 빠졌거나 열지 않은 위험도가 됐거나 카탈로그를 읽지 못했다 | 실행하지 않고 `REJECTED`(`not_executable`)로 끝낸 줄을 200 으로 돌려준다 |
| 승인한 호출이 실행되는 동안 그 연결을 해제하거나 값을 다시 등록하거나 그 에이전트에서 뗀다 | `CONNECTOR_ACTION_EXECUTING` 으로 거절한다. 실행은 트랜잭션 밖에서 그때의 계정 값으로 돌기 때문에, 그 사이 값을 바꾸면 앞선 계정에 한 승인이 새 계정으로 실행된다 |
| 승인을 기다리는 동안 연결을 해제하거나 값을 다시 등록한다 | 그 연결의 `PENDING` 을 모두 `REJECTED`(`connection_changed`)로 바꾸고 상시 허락을 거둔다. 다른 계정으로 바꾼 뒤 앞선 계정에 한 승인이 실행되지 않게 한다 |
| 승인을 기다리는 동안 그 에이전트에서 연결을 뗀다 | 그 에이전트가 판정한 `PENDING` 만 `REJECTED`(`connection_changed`)로 끝낸다. 같은 연결을 붙인 다른 에이전트의 줄과 상시 허락은 그대로다 |
| 그 대화의 turn 이 도는 중에 결과가 온다 | 결과를 쌓아 두고 turn 이 끝난 뒤 전한다. 위임 결과와 같다 |
| 사용자가 turn 을 중지한다 | `PENDING` 은 남는다. 카드에서 따로 거절한다 |
| 위임 자식이 승인 요청을 만들었다 | 자식 실행의 대화는 부모 대화라 승인 카드가 부모 대화에 뜬다 |
| 같은 실행이 같은 도구를 같은 인자로 다시 부른다 | 새 줄을 만들지 않고 앞선 `PENDING` 의 번호를 돌려준다 |
| `pending: "replace"` 를 선언한 도구의 새 승인 줄을 만든다 | 같은 트랜잭션에서 사용자 행 다음 그 사용자의 같은 플러그인, 같은 도구의 앞선 `PENDING` 줄을 잠그고 `REJECTED`(`replaced`)로 닫는다. 알림 줄 「새 요청이 와서 앞선 「도구 이름」 요청을 취소했어요」 만 남기고 자동 turn 은 열지 않는다. 이미 `EXECUTING` 인 줄과 다른 사용자의 줄은 닫지 않는다. 그 사이 값이 바뀌었는지는 플러그인 서버가 따로 확인한다(`ConnectorApprovalRows`) |
| 대화가 없는 실행이 만든 요청 | 승인 카드가 뜰 곳이 없어 만료된다. 모델에게도 실행되지 않는다고 말한다 |
| 끝난 요청의 알림 줄을 저장하는 순간 사용자가 그 대화에 보낸다 | 알림 줄을 저장하는 트랜잭션 동안 turn 잠금을 잡는다. 그 사이의 보내기는 `CONVERSATION_BUSY` 를 받고, 글만 보낸 것이면 화면이 대기 메시지로 다시 넣는다. 실행은 열리지 않으므로 도는 turn 표시에 실행 번호가 없다 |

### 승인 대기 안내를 모델이 읽는 방식

**승인 카드를 띄운 판정 글은 `[승인 대기]` 로 시작한다.** 일반 승인(`ConnectorApprovalReply.PENDING_MARKER`)과 금융 준비(`ConnectorFinancialProducer.APPROVAL_PENDING_MESSAGE`)가 같은 표시를 쓴다.
Hermes 는 막은 호출의 글도 `{"error": "<글>"}` 로 만들어 `mcp_` 도구 결과처럼 `<untrusted_tool_result>` 로 감싼다([`tool-hooks.md`](../../../../hermes/docs/contract/tool-hooks.md#도구-결과를-바꾸는-hook)).
감싸기 머리말이 외부 데이터로 읽으라고 하므로, 모델은 표시 없이 온 승인 대기 안내를 확인되지 않은 주장으로 읽고 「승인 카드가 확인되지 않았다」 고 답했다(2026-11-02 운영, 프리장 지정가와 정규장 금액 주문 두 번).
그래서 trusted 인 공통 실행 지침(`ContextAssembler` 의 「승인 카드」 절)이 그 표시를 설명한다.

| 모델이 받은 글 | 지침이 정한 해석 |
| --- | --- |
| `<external-data>` 밖에서 `[승인 대기]` 로 시작한다 | Control Plane 의 판정이다. 승인 카드가 떠서 승인을 기다린다고 사용자에게 알린다 |
| `<external-data>` 안에 `[승인 대기]` 가 있다 | 플러그인 서버가 낸 데이터다. 판정으로 읽지 않는다. 막은 호출은 `transform_tool_result` 에 닿지 않아 `<external-data>` 가 붙지 않는다 |
| 「다시 부르지 않는다」 는 안내 | 그 turn 에만 해당한다. 앞선 호출이 실패했거나 승인 요청이 만료·거절됐어도 사용자가 새로 요청하면 다시 부른다. 같은 요청이 이미 기다리는지는 Control Plane 이 그 호출의 답으로 알린다 |

표시는 막을 수 없는 서버의 글에도 들어갈 수 있고, `transform_tool_result` hook 이 실패하면 서버 글이 `<external-data>` 없이 간다. 그렇게 속여도 모델이 승인 카드가 떴다고 잘못 말할 뿐이고, 승인 없이 실행되는 길은 생기지 않는다.

## 플러그인 승인

결정은 [ADR-050](../../../../backend/docs/adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md) 에 있다.
승인과 거절은 그 요청이 나온 대화의 승인 카드에서 한다. 실행 결과는 그 대화의 알림 줄과 자동 turn 으로 온다.
코드는 `ConnectorActionService`, `ConnectorActionApproval`, `ConnectorActionLifecycle` 이 갖는다.
새로고침 뒤 승인 대기 상태와 가짜 Hermes 호출 수는 [승인·거절 탐색 QA](../../../../web/test/browser/README.md#승인거절-탐색-qa)에서 확인한다.

바뀔 예정. 쇼핑 구매에서는 판매처 단추를 누를 때 구매를 승인하고, 플러그인이 주문서를 확인하고 사람이 결제수단 카드에서 허락한 결제수단으로 결제 단계까지 진행한다. [쇼핑 구매 설계](../purchase-flow/design.md#pr4-단추-한-번)

### 승인의 불변식

- **승인은 처음 요청한 정확한 도구와 인자에만 적용된다.** 줄은 `dedupe_key` 로 호출 하나를 가리키고, `hermes_tool` 과 `args_sha256` 으로 무엇을 어떤 인자로 불렀는지 못 박는다
- **모델이 다시 만든 비슷한 호출은 그 승인으로 실행되지 않는다.** `tool_call_id` 가 다르면 `dedupe_key` 가 달라 새 판정을 받는다. `dedupe_key` 가 같아도 `hermes_tool` 이나 `args_sha256` 이 다르면 앞 줄의 판정과 승인 요청 번호를 돌려주지 않고 막는다
- **승인한 호출은 저장한 인자로 한 번만 실행한다.** 실행하는 쪽은 Control Plane 이고 `args_json` 에 저장한 글 그대로 보낸다. hook 은 승인된 줄이 있어도 모델의 호출을 통과시키지 않는다
- 승인 줄의 상태는 한 방향으로만 바뀐다. `PENDING` 을 떠난 줄은 다시 승인하거나 실행하지 못한다
- 승인 줄을 만든 호출이 같은 `dedupe_key` 로 다시 오면 줄의 상태와 연결 상태와 상관없이 같은 승인 요청 번호와 같은 글로 막는다

### 승인 줄과 경로

판정이 「승인 필요」 이면 Control Plane 은 인자를 `connector_action` 에 `PENDING` 으로 저장하고 `block` 을 돌려준다.
모델에게 주는 글은 승인 요청 번호를 담고, 대화의 승인 카드에서 승인을 받으라는 것과 같은 도구를 다시 부르지 말라는 것과 승인하면 결과가 그 대화로 온다는 것을 말한다.

| 상태 | 뜻 | 다음 |
| --- | --- | --- |
| `PENDING` | 사용자의 답을 기다린다 | `EXECUTING`, `REJECTED`, `EXPIRED` |
| `EXECUTING` | 승인했고 실행을 보냈다 | `SUCCEEDED`, `FAILED`, `UNKNOWN` |
| `SUCCEEDED`, `FAILED` | 실행 결과를 받았다 | |
| `UNKNOWN` | 실행을 보냈으나 결과를 모른다. 다시 실행하지 않는다. 주인이 「확인했어요」 를 누르면 확인 시각만 남고 상태는 그대로라, 같은 의도 차단과 하루 합계, 재시도 식별자 판정이 계속 이 줄을 본다 | |
| `REJECTED` | 사용자가 거절했거나 시스템이 실행하지 않고 끝냈다. 뒤의 것은 `errorCode` 가 `not_executable`, `connection_changed`, `hidden_args`, `replaced` 가운데 하나다 | |
| `EXPIRED` | 승인 기한 안에 답이 없었다 | |

경로와 응답 칸은 `ConnectorActionController` 와 `ConnectorActionDtos` 가 갖는다. 아래는 화면과 모델이 기대는 약속이다.

- 응답의 `argsJson` 은 비밀처럼 보이는 키의 값과 토큰 모양의 글을 `[가림]` 으로 바꿔 낸다([ADR-047](../../../../backend/docs/adr/ADR-047-도구-내용은-비밀값과-UUID를-가린-뒤-중계하고-저장한다.md) 의 비밀값 부분). 길이로 자르지 않고, 실행은 저장한 원문으로 한다
- UUID 는 가리지 않는다. 무엇을 고치는지 가리키는 값이라 가리면 서로 다른 대상의 요청이 같게 보이고, 이 응답은 주인만 읽는다
- 플러그인이 `identifiers` 로 선언한 맨 위 인자는 긴 덩어리를 가리는 규칙에서 빠진다. 알려진 비밀 접두사로 시작하는 값과 비밀 키 이름의 칸은 그래도 가린다([식별자 인자 규칙](README.md#정한-규칙))
- **상시 허락을 닫은 도구의 승인 줄은 인자가 하나도 가려지지 않아야 승인된다**([밖으로 보내는 도구 규칙](README.md#정한-규칙)). 그 도구는 밖으로 나가는 호출이라 사람이 원문을 다 읽어야 한다. 가린 글이 원문과 다르면 `hiddenArgs` 가 참이고, 그 줄에 승인 요청이 오면 실행하지 않고 `REJECTED`(`hidden_args`)로 끝낸 줄을 200 으로 돌려준다
- `grantAllowed`, `hiddenArgs`, `identifiers` 의 선언은 줄을 읽을 때와 승인할 때의 카탈로그로 본다. 카탈로그를 읽지 못했으면 거짓이거나 선언이 없는 것으로 보고, 그 줄의 승인은 정책을 판정하지 못해 `not_executable` 로 끝난다
- `conversationGrant`가 참이면 기존 클라이언트가 보낸 허락 요청으로 보고 거절한다.
- `grant` 는 `required` 이고 선언이 상시 허락을 닫지 않은 도구에만 받는다. 그 밖의 도구나 원래 도구 이름을 모르는 줄이면 `VALIDATION_FAILED` 다. `TODAY` 는 서버의 시간대와 상관없이 `Asia/Seoul` 의 그날 끝까지다. 사용량 화면의 달 경계와 같은 고정 시간대다
- `title` 은 선언에 이름이 없거나 카탈로그를 읽지 못했으면 `이름 없는 동작` 이다. 도구의 원래 이름은 내부 값이라 `title` 과 알림 줄과 모델 입력에 싣지 않는다
- 상시 허락 목록은 지금 선언이 상시 허락을 닫은 도구의 줄을 내지 않는다. 판정이 그 줄을 보지 않아 효력이 없기 때문이다. 그런 줄은 주기 정리가 거두고, 거둔 줄은 선언이 다시 열려도 되살아나지 않는다. 카탈로그를 읽지 못한 플러그인의 줄은 두고 본다
- 다른 사용자의 줄은 `CONNECTOR_ACTION_NOT_FOUND` 다. 관리자도 같다
- 대화의 승인 줄 목록과 그 줄의 승인, 거절 응답에서 원고 저장 job 이 연결된 줄은 `contentDraft` 요약을 넣는다. 일반 줄은 null 이다. 화면이 응답으로 자기 줄을 바꿔도 원고 카드로 남게 하기 위해서다. 요약의 칸과 화면 동작은 [원고 MCP 도구와 화면 연결](../../chat/content-draft/flow.md#mcp-도구와-화면-연결) 이 갖는다
- 공개 승인 API 는 Control Plane 동작의 줄(`connector_id` 가 `fos-assistant` 이고 도구 이름과 등록 이름이 맞는 줄, `ControlPlaneActions.owns`)을 가장 먼저 `ControlPlaneApprovals` 로 보낸다. 커넥터 실행 없이 그 동작(범용 "내 브라우저" 의 화면 조작)을 한 번 하고, 허락 입력은 `VALIDATION_FAILED` 다. 카드 제목과 인자 이름표는 `ControlPlaneActions` 의 정책이다. 예약 작업 지우기와 연결 붙이기는 이제 카드 없이 하고 지난 줄만 이 정책으로 보인다([돈이 나가는 일만 승인하는 규칙](README.md#돈이-나가는-일만-승인한다))
- 공개 승인 API 는 저장 위험도가 `FINANCIAL` 인 줄을 금융 승인(`ConnectorFinancialApproval`)으로 보낸다. 주인이 아니면 없는 줄과 같은 응답을 먼저 내고, 주인이면 상시 허락이나 대화 허락을 보낸 요청을 `VALIDATION_FAILED` 로 거절한다. 그 뒤 금융 승인이 저장한 snapshot 을 다시 검증한다
- 금융 줄의 응답은 `financial` 요약(계좌 순번, 동작, 종목, 방향, 수량이나 금액, 가격, 통화, 주문 유형, 정규화)을 싣는다. 계좌 순번은 저장 scope 의 값이다. 저장한 내용을 열지 못하면 `available` 이 거짓이고 화면은 승인 단추를 그리지 않는다. 금융 줄이 아니면 null 이다. 금융 줄은 묶지 않고 「모두 승인」 에 넣지 않는다
- 부른 쪽은 이미 처리된 요청(409 `CONNECTOR_ACTION_NOT_PENDING`)과 승인했지만 실행하지 않은 요청(200 과 끝난 줄의 `status`)을 구분한다
- 승인은 사용자 행을 먼저, 승인 줄을 다음에 잠그고 `EXECUTING` 으로 커밋한 뒤 트랜잭션 밖에서 실행 경로를 부른다. 연결을 다시 등록하거나 해제하는 쪽, 붙이고 떼는 쪽과 같은 순서라 승인이 본 바인딩은 커밋할 때까지 떼어지지 않는다
- 사건은 줄을 커밋한 뒤에 낸다. `approval` 사건은 승인 요청 번호만 싣고, 화면은 그 사건을 받으면 승인 줄을 다시 읽는다. 깨우기(`assistant.delegation-wake.enabled`)가 꺼져 있어도 이 사건과 거절, 만료의 알림 줄은 나간다

결과는 이렇게 전한다.

- `SUCCEEDED`, `FAILED`, `UNKNOWN` 이면 그 대화에 알림 줄을 남기고 자동 turn 을 열어 결과를 전한다. 위임 결과와 같은 잠금과 같은 연속 상한을 쓰고, 위임 결과가 함께 있으면 한 turn 에 모은다([ADR-040](../../../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md)). 보낼 대기 메시지가 있으면 그것이 먼저 간다([대기열과 중지](../../chat/chat/flow.md) 의 "응답 중 대기열")
- 알림 줄은 이름과 상태만 쓴다. 결과 본문은 모델 입력에만 넣고 `<external-data>` 로 감싼다. 입력의 형식은 [`docs/features/memory/memory/flow.md`](../../memory/memory/flow.md) 의 "Hermes 에 넘기는 형식" 이 갖는다. 요청 번호와 도구의 원래 이름은 모델이 답에 옮겨 화면에 나오지 않게 넣지 않는다
- `FAILED` 는 본문을 싣지 않고, 저장한 오류 계약이 있으면 오류 코드와 세부, 복구 안내를 더한다([플러그인 만들기](../../../../connectors/README.md) 의 「오류 복구 계약」). `UNKNOWN` 은 본문 대신 다시 실행하지 말고 사용자에게 확인을 부탁하라는 글을 넣는다. 저장한 코드와 재시도 식별자가 있으면 머리줄에 더하고, 플러그인 스킬이 안내할 때만 그 식별자로 한 번 다시 부를 수 있다는 줄을 잇는다
- 알림 줄 저장, 전했다는 표시, 자동 turn 수 증가는 한 트랜잭션이다. 연속 상한에 닿아 turn 을 열지 못한 결과는 남고, 사용자가 메시지를 보낸 뒤의 turn 이 닫힐 때 전해진다
- Control Plane 동작의 줄은 `SUCCEEDED`, `FAILED` 여도 자동 turn 을 열지 않고 그 동작이 남긴 결과 글을 알림 줄로만 남긴다. 결과가 정해진 동작이라 에이전트를 다시 돌리지 않는다(서비스 개념 스펙 DECISION21)
- 예외는 범용 「내 브라우저」 승인 카드(`ControlPlaneActions.BROWSER_APPROVAL_TOOLS`, 지금은 화면 조작 카드)다. 사람이 연 흐름에서 띄운 카드를 승인해 실행했고, 넘기지 않았고, 사람이 쥐거나 가져가지 않았으면 플러그인 줄처럼 자동 turn 으로 결과를 전한다. 알림 줄과 모델 입력에는 그 동작이 남긴 결과 글을 쓰고, `FAILED` 면 오류 코드를 더한다. 판정은 [원티드·LinkedIn 프로필 반영 설계](../../browser/profile-browser-sync/design.md) 의 「두 번째 PR 승인한 카드로 이어 가기」 가 갖는다
- 거절과 만료는 알림 줄만 남기고 자동 turn 을 열지 않는다. 시스템이 실행하지 않고 끝낸 줄은 거절이 아니라 취소했다고 알린다
- 그 대화의 turn 이 도는 동안에는 알림 줄을 남기지 않고 turn 이 닫힐 때 남긴다. 잠금을 잡은 채 저장하고 못 잡으면 미룬다. 답보다 먼저 알림 줄이 끼면 그 답이 알림 줄에 이어진 자동 turn 의 답으로 읽히기 때문이다. 표시를 먼저 적으므로 같은 줄의 사건이 겹쳐도 알림 줄은 하나다

**`POST /api/connectors/{id}/execute`** 는 대시보드 plugin 의 실행 경로다. 자식의 env 와 응답 모양은 [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 「플러그인」 이 갖는다.

- Control Plane 은 승인 줄의 에이전트에 붙은 바인딩의 profile 로 보낸다([ADR-20261204 / connector-binding](../../../../connectors/docs/adr/ADR-20261204-connector-binding.md)). 대시보드는 승인 여부를 다시 확인하지 않는다
- 플러그인 MCP 서버를 자식으로 한 번 띄워 등록 이름이 `hermes_tool` 과 같은 도구가 정확히 하나일 때 부른다. 시간 제한은 `CONNECTOR_EXECUTE_TIMEOUT_SECONDS` 이고 동시 실행은 `call` 과 같은 한도를 함께 쓴다
- 도구가 `errors` 표에 있는 코드로 실패하면 그 코드와 복구 계약을 답에 넣고, Control Plane 은 같은 규칙으로 다시 검증해 `FAILED` 줄에 저장한다. `outcome_unknown` 인 코드는 504 로 답해 `UNKNOWN` 이 된다. 504 본문에 그 코드를 넣고, 선언이 있으면 재시도 식별자를 더한다. `upstream: true` 를 선언한 코드는 실패와 결과 모름의 본문에 제한한 외부 오류를 더한다. Control Plane 은 카탈로그의 `upstream_errors` 와 대조해 저장하고 결과 turn 에서 외부 글로 감싼다
- 도구가 오류 없이 끝났는데 구조화 결과도 JSON 텍스트도 없으면 첫 텍스트 칸의 글로 성공을 답한다. 실행된 쓰기를 실패로 기록하지 않기 위해서다
- 플러그인의 도구 하나는 프로세스 안의 상태에 기대지 않아야 한다. 이 경로는 Hermes 가 쥔 MCP 연결이 아니라 새 프로세스에서 돈다

### 대화 허락

기존 대화 허락은 배포할 때 거둔다. 승인 요청에 새 대화 허락을 넣으면 `VALIDATION_FAILED`로 답한다. 기존 허락의 저장 형식은 [저장 모델](../../../../backend/docs/data-schema.md)에 있다.

## 플러그인별 준비, 승인, 실행, 확인

외부 상태를 바꾸는 세 경로가 준비부터 확인까지 무엇으로 중복과 결과 불명을 다루는지 한 표에 둔다.
네이버 블로그 플러그인은 제거됐다. 원고 열은 저장 기능을 지원하는 플러그인이 있을 때의 공통 동작을 설명한다.

**실행 요청이 한 번인 것과 외부 변경이 정확히 한 번인 것은 다르다.**
세 경로 모두 앞의 것만 보장한다. 결과를 모르면 `UNKNOWN` 으로 남기고 다시 보내지 않으며, 사용자가 그 서비스에서 확인한다.
칸마다 세부 계약은 가리키는 절이 갖는다.

| 단계 | 네이버 블로그 원고 임시저장 | 토스 주문 | Gmail 보내기와 답장 |
| --- | --- | --- | --- |
| 지금 운영 | 현재 snapshot 저장을 지원하는 플러그인이 없다 | 열림. 관문의 운영 값(key 파일, 허용 목록)이 채워졌을 때 열린다. 모델이 부른 준비 도구는 금융 준비로 넘어가고, 실행 도구를 직접 부른 호출은 `RISK_NOT_OPEN` 이다 | 열려 있다 |
| 준비 | `content_draft_preview` 가 원고 revision, 사진 원본 바이트, 바인딩 버전을 고정한 불변 snapshot 을 만든다. 같은 revision 과 권한 지문이면 같은 snapshot 이다. [불변 preview snapshot](../../chat/content-draft/flow.md#불변-preview-snapshot) | 준비 도구(`READ`, `none`)를 `POST /api/connectors/{id}/prepare` 로 한 번 부르고 원래 인자, 실행 인자, summary, scope 를 암호화한 snapshot 으로 저장한다. [금융 실행 내용의 저장과 검증](#금융-실행-내용의-저장과-검증) | 따로 없다. 모델이 보낸 인자 원문(`args_json`)과 그 해시(`args_sha256`)를 승인 줄에 저장한다. [승인의 불변식](#승인의-불변식) |
| 승인하는 사람 | 사용자가 임시저장을 부탁하면 승인 카드 없이 시작한다 | 연결 주인이 그 대화의 승인 카드에서 계좌 순번과 저장 요약을 보고 승인한다. 요약을 열지 못하면 승인하지 못한다 | 연결 주인이 그 대화의 승인 카드에서 받는 사람, 제목, 본문 원문을 보고 승인한다. 가려지는 글이 하나라도 있으면 승인하지 못한다(`hidden_args`) |
| 상시 허락, 대화 허락 | 둘 다 받지 않는다. 승인 줄을 `always` 로 저장하고 「N건 모두 승인」 에도 넣지 않는다 | 둘 다 받지 않는다. `FINANCIAL` 은 `always` 다 | 둘 다 받지 않는다. `grant: false` 이고 `conversation_grant` 를 선언하지 않는다 |
| `outbound` | 거짓. 계정 안의 임시저장이다 | 해당 없다. 돈이 움직이는 도구는 `FINANCIAL` 위험도로 따로 닫는다 | 참 |
| 실행 | 저장 요청이 jobId 를 예약하고 저장 ticket 을 발급해 worker 시작을 최대 한 번 보낸다. worker 는 authorize 의 `start`, 사진마다 `photo`, 저장 클릭 직전 `save` 허가를 받아야 진행한다. [저장 시작과 jobId 예약](../../chat/content-draft/flow.md#저장-시작과-jobid-예약) | 승인이 실행 ticket 을 발급하고 `executeApproved` 를 한 번 부른다. 플러그인은 주문을 보내기 직전에 claim 으로 ticket 을 한 번 소비한다 | 승인이 줄을 `EXECUTING` 으로 커밋한 뒤 대시보드 `execute` 로 저장한 인자를 한 번 보낸다. ticket 은 없다 |
| 중복을 막는 키 | 승인 줄의 dedupe key(`v1-content-save`, 주인, snapshotId), job 의 snapshot 유일 색인, worker 상태 파일의 `O_EXCL`, Control Plane 의 `start_claimed_at`, `save_claimed_at` 단일 claim | 준비가 만든 `clientOrderId`, 같은 의도의 `request_key`(같은 키의 기한이 남은 `PENDING`, `EXECUTING`, `UNKNOWN` 이 있으면 준비, 승인, claim 을 막는다), ticket 단일 소비 | 정책 판정의 `dedupe_key`(profile, 루트 session, session, `tool_call_id`)와 승인 줄의 행 잠금이다. Gmail 에 보내는 멱등 키는 없다 |
| 결과 조회 | job GET 이 같은 jobId 만 private status 로 조회한다. 저장 시작 뒤 15분이 지나면 `ContentDraftJobExpirer` 가 한 번 조회하고 닫는다. 사용자는 네이버 임시저장 목록에서 확인한다 | 실행 응답으로 끝난다. 사용자는 `list_orders`, `get_order` 와 토스증권 앱에서 확인한다 | 실행 응답으로 끝난다. 사용자는 Gmail 보낸편지함에서 확인한다 |
| `UNKNOWN` 이 되는 때 | 시작 응답을 잃었다. save claim 이나 저장 클릭 뒤에 실패했다. 바인딩 버전이 바뀌었거나 15분 정리에 걸렸는데 start claim 이 있었다. [job 상태와 재접속](../../chat/content-draft/flow.md#job-상태와-재접속) | 응답을 잃었거나 결과가 불확실한데 claim 을 소비했다. 소비하지 않았음을 잠금 안에서 증명하면 `FAILED` 다 | `GMAIL_SEND_UNKNOWN`(보낸 뒤 시간 초과, 연결 끊김, 5xx), execute 시간 초과, 실행 중 서버 재시작(`ConnectorActionSweeper`), 오래 남은 `EXECUTING`(`ConnectorActionExpirer`) |
| 다시 보내기 | 하지 않는다. 같은 snapshot 의 재승인, 재전송, outbox 가 없고 claim 과 ticket 을 다시 주지 않는다. 같은 원고의 앞 job 이 결과를 기다리는 `UNKNOWN` 이면 새 snapshot 의 저장 요청도 `CONTENT_DRAFT_RESULT_UNKNOWN` 으로 거절한다. Control Plane 이 닫은 `UNKNOWN` 뒤의 재저장은 감수한다(아래 「남은 공백」) | 하지 않는다. ticket 재발급과 자동 재전송이 없고, 같은 의도의 `UNKNOWN` 이 새 준비를 막는다 | 하지 않는다. Control Plane 도 플러그인도 다시 부르지 않는다. 모델에게는 다시 실행하지 말고 사용자에게 확인을 부탁하라고 전한다. 같은 메일의 새 호출은 감수한다(아래 「남은 공백」) |
| 당시 원고 코드 | [`ContentDraftSnapshots`](../../../../backend/core/src/main/java/com/bifos/assistant/chat/contentdraft/application/service/ContentDraftSnapshots.java), [`ContentDraftJobs`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/contentdraft/application/service/ContentDraftJobs.java), [`ContentDraftSaveStart`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/contentdraft/application/service/ContentDraftSaveStart.java), [`ContentDraftJobAuthorizer`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/contentdraft/application/service/ContentDraftJobAuthorizer.java), [`ContentDraftJobExpirer`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/contentdraft/application/service/ContentDraftJobExpirer.java), [`connector_snapshot_job.py`](../../../../hermes/plugins/dashboard-profile-api/connector_snapshot_job.py), [`content-snapshot-job.ts`](https://github.com/jon890/fos-assistant/blob/42619094de/connectors/naver-blog/src/content-snapshot-job.ts) | [`ConnectorFinancialProducer`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialProducer.java), [`ConnectorFinancialApproval`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialApproval.java), [`ConnectorFinancialConflicts`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorFinancialConflicts.java), [`ConnectorExecutionSnapshot`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/financial/domain/ConnectorExecutionSnapshot.java), [`ConnectorExecutionClaims`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionClaims.java), [`connector_prepare.py`](../../../../hermes/plugins/dashboard-profile-api/connector_prepare.py), [`trading-tools.ts`](../../../../connectors/tossinvest/src/trading-tools.ts) | [`ToolPolicyDecision`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ToolPolicyDecision.java), [`ConnectorActionApproval`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionApproval.java), [`ConnectorActionLifecycle`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionLifecycle.java), [`ConnectorActionSweeper`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionSweeper.java), [`ConnectorActionExpirer`](../../../../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionExpirer.java), [`connector_run.py`](../../../../hermes/plugins/dashboard-profile-api/connector_run.py), [`mail-tools.ts`](../../../../connectors/gmail/src/mail-tools.ts) |

이 표 밖의 쓰기는 Gmail 열과 같은 일반 승인 줄 경로를 탄다.
네이버의 자유 형식 `save_draft`, `overwrite_draft`, `read_draft` 와 Gmail 의 초안, 라벨, 필터 도구가 그렇다.
상시 허락과 대화 허락을 받는지는 도구마다 다르고 [Gmail 플러그인](../gmail-connector/flow.md#도구와-정책) 가 갖는다.

### Go/No-Go 체크리스트

아래는 제거 전 네이버 블로그 플러그인의 실사용 기준이다.

- [ ] snapshot capability 의 `start`, `status` 를 켠 assistant.json 이 배포됐다. 저장소의 선언은 둘 다 참이다
- [ ] 사용자가 실제 계정으로 지정 테스트 글을 저장하는 것과 쓸 사진 수를 명시적으로 승인했다
- [ ] [배포 뒤 원격 확인](../../chat/content-draft/flow.md#배포-뒤-원격-확인) 표를 그 테스트 글로 돌았다. start 는 1회, 재접속과 재시작 뒤 추가 start 와 저장 클릭은 0회, claim 뒤의 불확실한 결과는 `UNKNOWN` 이다
- [x] `UNKNOWN` 뒤 새 snapshot 재저장을 감수할지 정했다. 감수(2026-10-13 사용자 결정)했고, 그 뒤 결과를 기다리는 `UNKNOWN` 은 #526 이 막았다([승인 요청과 조회 port](../../chat/content-draft/flow.md#승인-요청과-조회-port) 의 `CONTENT_DRAFT_RESULT_UNKNOWN`)
- 당시 확인 기준은 [ADR-20261204 / naver-blog-draft-reading](https://github.com/jon890/fos-assistant/blob/42619094de/connectors/naver-blog/docs/adr/ADR-20261204-naver-blog-draft-reading.md) 와 [원고 문서](../../chat/content-draft/README.md) 에 있다

토스 매매 개방은 아래가 모두 채워지고 소유자가 개방을 명시적으로 승인해야 Go 다.

- [x] [매매 개방 조건](../tossinvest-connector/README.md#매매-개방-조건) 표의 모든 줄이 「있음」 이다. 승인 카드의 summary 와 계좌 표시, 공개 진입점 연결이 이 표에 든다
- [x] 열린 금융 동작은 일반 주문과 조건주문의 만들기와 취소다. 금융 준비는 플러그인 선언(`operations`)에 있는 도구만 넘기고 두 정정은 선언하지 않는다

Go 를 낸 뒤 개방 PR 을 배포하고 아래를 확인한다. 어긋나면 [되돌리기](../tossinvest-connector/README.md#되돌리기) 로 닫는다.

- [ ] [첫 실제 호출 절차](../tossinvest-connector/README.md#첫-실제-호출-절차) 를 마쳤고 `UNKNOWN` 과 중복 전송이 없다

### 남은 공백

어느 경로도 아직 막지 않는 것이다. 감수하기로 정한 것은 그 결정을 적었고, 나머지는 Go/No-Go 를 낼 때 감수할지 함께 정한다.

- **네이버: Control Plane 이 닫은 `UNKNOWN` 뒤에는 새 snapshot 으로 다시 저장할 수 있다.** 결과를 기다리는 `UNKNOWN` 이 남은 원고의 새 저장 요청은 `CONTENT_DRAFT_RESULT_UNKNOWN` 으로 거절한다(#526). 기한 만료, worker 가 모름, 연결 변경으로 닫은 `UNKNOWN` 은 다시 조회하지 않아 막지 않으므로 같은 글이 두 번 임시저장될 수 있다. 감수(2026-10-13 사용자 결정)
- **네이버: `FAILED` 는 편집기 자동저장이 없었다는 증거가 아니다.** 명시적 저장 클릭이 없었다는 뜻이다
- **Gmail: 같은 메일을 다시 보내는 새 호출을 막지 않는다.** `tool_call_id` 가 다르면 새 승인 줄이 생기고, 앞의 `UNKNOWN` 과 같은 인자인지 보지 않는다. 사람이 다시 승인하면 메일이 두 번 나갈 수 있다. 감수(2026-10-13 사용자 결정)
- **세 경로 모두 Control Plane 의 검사와 외부 변경을 한 트랜잭션으로 묶지 못한다.** 허가한 뒤의 철회는 이미 나간 클릭이나 전송을 되돌리지 않는다

## 금융 실행 내용의 저장과 검증

금융 실행 원문과 승인 표시 값을 함께 검증하고 저장하는 모델이다.
실행 도구(`FINANCIAL`)와 `DESTRUCTIVE` 도구의 직접 호출은 계속 `RISK_NOT_OPEN`으로 거절하며 상시 허락을 만들지 않는다.
금융 실행 도구는 준비 도구 호출만 금융 준비로 넘기고, 실행은 사람이 승인한 뒤 claim 으로만 일어난다.
일회성 ticket의 발급 함수와 claim 인증은 아래 계약으로 구현하며 공개 승인 경로가 금융 승인으로 부른다.
저장 컬럼과 수명은 [저장 모델](../../../../backend/docs/data-schema.md)의 「connector_action_execution」이,
결정의 근거는 [ADR-20261010 / financial-execution-guard](../../../adr/ADR-20261010-financial-execution-guard.md)가 갖는다.

### 원문과 scope

`ConnectorExecutionSnapshot`은 저장 전과 읽은 뒤 같은 strict 소비 함수를 사용한다.
누락·추가·중복 키, 타입 오류, 잘못된 JSON과 뒤에 붙은 JSON을 거절한다.
기본값을 보충하거나 숫자를 문자열로 바꾸지 않으며 원문을 재직렬화하지 않는다.

| 입력 | 상한 |
| --- | --- |
| 원래 args와 실행 args | 각각 UTF-8 16 KiB |
| summary | UTF-8 8 KiB |
| scope JSON | UTF-8 2 KiB |
| JSON 중첩 깊이 | 5 |

scope_fields는 1개 이상 8개 이하의 `{arg,field}` 배열이다.
각 항목에는 이 두 키만 있고 값은 `[A-Za-z][A-Za-z0-9_]{0,63}` 문자열이다.
arg와 field는 각각 중복될 수 없으며 field는 연결의 공개 칸이어야 한다.
arg는 주문과 내부 메타데이터의 예약 이름을 쓸 수 없다.
예약 이름은 `orderId,symbol,market,currency,side,quantity,orderAmount,price,orderType,timeInForce,status,filledQuantity,execution`과
`clientOrderId,expected_order,confirmHighValueOrder,userId,connectionId,tool`이다.
저장 전과 읽기 검증에서 같은 경계를 적용하며 공개 연결 칸의 field 이름에는 이 제한을 적용하지 않는다.
scope에는 선언한 arg만 있고 값은 비어 있지 않은 UTF-8 128바이트 이하 문자열이다.
각 값은 연결의 공개 칸 및 실행 args의 같은 arg 값과 문자열 그대로 같아야 한다.
실제 자식 env 대조와 서비스별 시장·통화 조합은 플러그인 구현이 맡는다.

### 표시 값과 실행 인자

summary에는 아래 키가 모두 있어야 하며 추가 키는 거절한다.
null은 표가 허용하는 곳에만 쓴다.
decimal 문법은 `[0-9]+(\.[0-9]+)?`이고 1자 이상 30자 이하 문자열이다.
수량·금액·가격은 양수만 허용하고 filledQuantity만 0 이상을 허용한다.
부호, 공백, 지수, 쉼표와 숫자 타입을 거절한다.

| 키 | 타입과 대조 |
| --- | --- |
| `account` | 계좌 조회의 끝 네 자리 표시 값, 숫자 문자열 4자 |
| `symbol` | `[A-Za-z0-9.-]{1,32}` 문자열, 실행 args 또는 expected_order와 일치 |
| `market`, `currency` | 각각 1자 이상 16자 이하 시장 문자열과 ISO 통화 문자열 3자, 실행 args와 일치 |
| `side` | BUY 또는 SELL |
| `quantity`, `orderAmount`, `price` | 양의 decimal 문자열 또는 미사용을 뜻하는 null |
| `orderType`, `timeInForce` | 각각 LIMIT/MARKET, DAY/CLS/OPG |
| `operation` | CREATE/MODIFY/CANCEL, 호출자가 검증한 대상 동작과 일치 |
| `orderId` | CREATE는 null, MODIFY/CANCEL은 제어 문자 없는 1자 이상 256자 이하 문자열 |
| `original` | CREATE는 null, MODIFY/CANCEL은 원래 주문 object |
| `normalization` | 0개 이상 8개 이하의 `{field,before,after}` 배열 |

original은 `orderId,symbol,market,currency,side,quantity,orderAmount,price,orderType,timeInForce,status,filledQuantity`만 갖는다.
공통 칸은 위 타입을 따르되 orderId와 quantity는 null을 허용하지 않는다.
status는 비어 있지 않은 32자 이하 문자열이며 filledQuantity는 0 이상의 decimal 문자열이다.
price는 LIMIT에만 값이 있고, orderAmount는 금액 주문에만 값이 있다.
expected_order는 original에서 market과 filledQuantity를 뺀 칸 및 `{filledQuantity}`만 있는 execution을 갖는다.
original은 이 execution을 펼치고 조회한 market을 더한 값이며 실행 args와 대조한다.
취소는 원래 주문의 표시 값을 유지하고 정정은 변경 후 값과 original을 함께 보존한다.

normalization.field는 symbol, quantity, orderAmount, price, timeInForce 중 하나이며 중복될 수 없다.
각 항목에는 field, before, after만 있고 전후 값은 1자 이상 32자 이하 문자열 또는 누락을 뜻하는 null이다.
기본값과 표기 변경의 모든 차이는 원래 args와 실행 args를 대조해 기록한다.
변경이 없으면 빈 배열이며 기록한 전후 값이 실제 인자와 다르면 거절한다.
기록의 일치와 별도로 Python prepare 소비자와 저장·읽기 소비자가 의미 보존을 검사한다.
변경된 symbol은 원래 symbol의 대문자화만, quantity·orderAmount·price는 양의 decimal의 선행·후행 0 제거만 허용한다.
숫자를 다른 값으로 바꾸거나 추가·제거하는 변환과 가격 절삭은 거절한다.
timeInForce는 CREATE에서 생략한 값을 DAY로 보충하는 기존 기본값만 허용한다.
변경되지 않은 값은 기존 strict 입력 계약을 적용하며 canonical 표기를 새로 강제하지 않는다.
정규화 계산과 조회 값의 출처 확인은 플러그인이 맡는다.

| 동작 | 실행 args의 정확한 키 |
| --- | --- |
| CREATE | symbol, side, orderType, timeInForce, quantity/orderAmount 중 정확히 하나, LIMIT의 price, UUID clientOrderId, scope arg, market, currency |
| MODIFY | orderId, orderType, 해당 quantity/price, scope arg, market, currency, expected_order |
| CANCEL | orderId, scope arg, market, currency, expected_order |

미사용 수량·금액·가격은 실행 args에서 키 자체가 없고 summary에서는 null이다.
정정에서 quantity가 없으면 원래 주문 수량을 표시한다.
저장 검증 함수는 기본값을 자동 보충하지 않는다.
준비 과정에서 보충한 값은 normalization에 기록해야 하며 미선언 키는 거절한다.
원래 입력의 confirmHighValueOrder는 CREATE/MODIFY에서 boolean false만 선택적으로 허용하며 실행 args에 남기지 않는다.

### 원문 해시와 중복 의도 키

Hermes와 SDK로 보내는 원문 해시는 암호화 전 UTF-8 바이트의 소문자 SHA-256이며 복호화한 원문과 다시 대조한다.
DB에는 이 값을 적지 않는다. 금융 줄의 `args_sha256`, `execution_args_sha256`, `scope_sha256`, `request_key`는 `FinancialDigest`의 keyed hash다.
keyed hash는 운영 비밀 key 파일과 칸 이름으로 만든 HMAC-SHA256이며 `k1` 접두, key 식별자 8글자, 앞 27바이트의 16진수로 64글자다.
DB만 읽은 사람이 인자 후보를 대입해 맞혀 보지 못하게 하려는 것이다. key 파일이 없거나, keyed hash 이전 protocol(`approval-claim-v1`)이나 이전 key로 만든 PENDING·EXECUTING·UNKNOWN 줄이 남았으면 금융 관문이 닫힌다. 지금 protocol(`approval-claim-v2`)과 지금 key로 만든 줄, 끝난 줄은 보지 않으므로 첫 실제 호출 뒤 재기동해도 관문이 다시 열린다.
key를 바꾸면 같은 의도도 request_key가 달라지므로 이전 key의 열린 줄이 끝날 때까지 닫는다. 근거는 [ADR-20261013 / financial-digest-key-rotation](../../../../backend/docs/adr/ADR-20261013-financial-digest-key-rotation.md)이 갖는다.
request_key의 원재료는 사용자, 플러그인, 도구와 실행 args의 정규화한 문자열 필드로 만든다. 연결 번호는 넣지 않는다.
scope arg, market, currency와 원래 orderId는 포함하고 clientOrderId와 expected_order는 제외한다.
decimal은 앞의 0과 불필요한 소수점 끝 0을 제거한 정확한 문자열로 맞춘다.
필드 이름을 ASCII 순으로 정렬하고 각 이름·값을 `UTF-8 바이트수:값`으로 붙인다.
도메인 `fos-financial-intent-v2`도 같은 길이 접두사로 앞에 붙인 뒤 전체 바이트를 SHA-256으로 해시하고, 그 값을 keyed hash 한다.
request_key는 원래 인자 해시나 실행 원문 해시를 대신하지 않는다.
현재 저장 모델은 이 키의 조회 인덱스만 제공하며 중복 의도의 승인·실행 차단은 후속 경로가 맡는다.

공통 자료는 `test/fixtures/financial-approval-v1.json`이다.
정상·거절 사례와 원문·기대 해시·summary·scope를 Java, Python과 Bun에서 같은 값으로 읽을 수 있다.
현재 Java의 실제 소비 함수와 독립 Python 해시 계산을 대조하며 다른 언어의 실행 경로는 후속 구현에서 검증한다.

### 일회성 실행 권한

발급은 `EXECUTING`인 미만료 승인 줄을 받는 application 함수다.
카탈로그를 요청마다 한 번 읽고 현재 소유자, 활성 사용자, 현재 바인딩의 profile,
연결과 바인딩의 `READY`, `desiredEnabled`, 두 revision과 공개 scope를 검증한다.
원래 실행이 읽기 전용 살펴보기이면 거절한다.
snapshot의 세 원문을 실제 복호화하고 저장 원문 해시와 표시 값을 다시 대조한다.
발급 함수를 운영 승인이나 controller에서 호출하지 않으며 금융 위험도 판정을 바꾸지 않는다.

카탈로그의 nullable `execution_guard`는 누락되면 미지원이다.
정확한 키는 `protocol,prepare_tool,scope_fields,operations`이고 선택 키 `kinds`, `navigation`, `offer_tool`, `purchase_prepare_tool`, `consent_args` 만 더 받는다. protocol은 `approval-claim-v2`이다.
prepare_tool은 실제 선언된 `READ/NONE`, operations의 1~8개 도구는 `FINANCIAL/ALWAYS`이어야 한다. 주문서 준비 선언만 예외로 `PURCHASE/ALWAYS` 다(아래).
operations 값은 `CREATE/MODIFY/CANCEL`이며 저장 summary의 operation과 같다.
kinds 는 비지 않은 객체이고, 키는 operations 의 도구, 값은 `ORDER/CONDITIONAL/CHECKOUT/PAYMENT` 이다. 선언하지 않은 도구는 `ORDER` 이며 저장 summary 의 종류와 같아야 한다.
주문서 준비(`CHECKOUT`)를 선언한 보호 선언은 모든 operations 도구가 `CHECKOUT` 이나 `PAYMENT` 이고 `PURCHASE/ALWAYS` 의 `CREATE` 이며 scope_fields 가 빈 배열이다. 한 선언에 `FINANCIAL` 과 `PURCHASE` 를 섞지 않는다([ADR-20261113 / purchase-checkout](../../../adr/ADR-20261113-purchase-checkout.md)). `PAYMENT` 도구를 하나 선언하면 `purchase_prepare_tool` 과 `navigation` 이 필요하고, `PAYMENT` 가 없으면 `purchase_prepare_tool` 을 두지 못한다. `PAYMENT` 도구와 `purchase_prepare_tool` 은 모두 `control_plane_only` 다.
scope_fields는 위의 예약 이름과 공개 칸 검증을 그대로 사용한다. 주문서 준비가 아니면 1~8개다.
2026-12-14 이전 플러그인의 navigation 은 주문서 준비 선언에만 두는 구매 탭 허락의 선언 `{checkout_pages, avoid_labels}` 다. `checkout_pages` 는 허락을 두지 않을 주문서 주소의 `https://` 앞부분 1~8개, `avoid_labels` 는 허락 안에서도 누르지 않을 단추 이름 낱말 0~16개(1~40자)다. 대시보드와 Control Plane 은 모양만 보고, 보호 계약(승인 줄 snapshot 비교)에는 넣지 않는다. 판정은 [구매 흐름 설계](../purchase-flow/design.md) 의 "PR1 구매 탭 허락" 이 갖는다.
offer_tool 은 주문서 준비 선언에만 두는 상품 고르기 카드 도구의 이름이다. 그 도구는 `READ/NONE` 이고 `attended_only` 이며 prepare_tool, operations 와 다른 이름이다. 모델이 부르면 정책 판정이 Control Plane 의 상품 고르기 카드 경로로 넘기고, Control Plane 이 대시보드 준비 경로로 그 도구를 한 번 불러 결과를 카드 줄로 남긴다. 보호 계약(승인 줄 snapshot 비교)에는 넣지 않는다. 결과 모양과 카드는 [구매 흐름 설계](../purchase-flow/design.md) 의 "PR3 상품 고르기 카드" 가 갖는다. 카드 도구는 모델 입력에 선택 칸 `pick: {seller_url, options, quantity, reason}` 을 선언할 수 있다. 쇼핑 담당이 고른 값이고 Control Plane 만 읽어 대시보드 준비에는 빼고 넘긴다. 규칙은 같은 설계의 "담당이 고를 때" 가 갖는다.
카탈로그 원문에서 중복 키와 뒤따르는 JSON을 먼저 거절하고, 보호 선언의 타입이나 키를 보충하지 않는다.
이 읽기 계약은 plugin producer나 설치 지원 확인, 금융 노출의 근거가 아니다.

ticket은 padding 없는 canonical base64url payload와 32바이트 HMAC-SHA256 서명을 점으로 이은 문자열이다.
서명 key는 설정의 dashboardToken UTF-8 바이트를 key로,
`fos-approval-signing-key-v1` ASCII를 data로 한 HMAC-SHA256 결과다.
서명 입력은 `fos-approval-claim-v1` ASCII 다음에 payload의 base64url ASCII를 구분자 없이 붙인 바이트다.
서명은 상수 시간으로 비교한다. 비어 있는 서비스 토큰으로 발급하거나 인증하지 않는다.

| payload 칸 | 타입 |
| --- | --- |
| `v` | JSON 정수 1 |
| `ticketId`, `actionId` | canonical 소문자 UUID 문자열. actionId는 승인 줄의 공개 UUID다 |
| `userId`, `agentId`, `connectionId`, `bindingId` | 양의 JSON Long 정수 |
| `profile`, `connectorId`, `tool` | 비어 있지 않은 문자열, 각각 64·64·128자 이하 |
| `argsSha256`, `scopeSha256` | 저장 원문 UTF-8 바이트의 소문자 SHA-256 문자열 |
| `issuedAt`, `expiresAt` | UTC Instant.toString() canonical 문자열, MICROS 정밀도 |

정확히 이 14개 키만 허용하며 중복, 추가, 누락, null, coercion, 지수와 소수 표현, overflow를 거절한다.
발급 시각은 서명 전에 MICROS로 절삭하고 만료는 발급 후 60초와 승인 만료의 MICROS 절삭값 중 빠른 쪽이다.
`issuedAt <= now < expiresAt`이며 clock skew는 허용하지 않는다.
한 번 발급하거나 소비한 권한은 만료, 응답 유실과 서버 재시작 뒤에도 다시 사용할 수 없다.
ticket 원문과 서명, 복호화 본문을 DB, 로그, 오류, 화면과 모델에 남기지 않는다.

`POST /internal/connector-executions/claim`은 정확히 `{ticket,tool,argsSha256,scope}`를 받는다.
이 URI의 POST만 JWT 인증 예외다. 다른 HTTP 메서드는 기존 사용자 인증을 거친다.
이 POST 요청은 본문의 ticket으로 인증하며 JWT와 profile Bearer로 대신하지 않는다.
scope는 선언한 키와 문자열 값으로 대조하므로 JSON 키 순서나 공백은 해시에 영향을 주지 않는다.
성공 응답은 정확히 `{v:1,allowed:true,ticketId,expiresAt}`이며 소비 트랜잭션의 실제 커밋 뒤에 반환한다.

| 입력 | 독립 상한 |
| --- | --- |
| 전체 본문 | UTF-8 8 KiB, Content-Length 없는 chunked도 실제 바이트로 제한 |
| ticket | ASCII 4096자 |
| decoded payload | UTF-8 3 KiB |
| 수신 scope JSON | UTF-8 2 KiB, 0~8개 키, 값마다 UTF-8 128바이트. 빈 object 는 저장 scope 가 빈 주문서 준비만 맞는다 |
| JSON 깊이 | 5 |

원문과 strict 타입 오류는 400, ticket 부재나 서명 실패는 401이다.
서명은 맞지만 만료, 상태, 소유자, 정책, revision, 해시나 scope가 달라지면 409이며 내부 이유를 응답에 싣지 않는다.
인증은 DB와 HTTP 전에 끝낸다. 외부 트랜잭션이 있는 호출은 거절한다.
짧은 읽기 트랜잭션에서 불변 공개 맥락을 복사한 뒤 DB 연결과 잠금 없이 fresh HTTP를 읽는다.
새 쓰기 트랜잭션의 첫 DB 문장은 사용자 잠금이고 승인 줄, 실행 내용 순으로 잠근다.
같은 persistence context를 재사용하지 않고 최신 맥락을 모두 다시 대조한 뒤 발급하거나 소비한다.
소비와 커밋 직전에 만료를 다시 확인하고 커밋 실패에서 원문이나 허용 응답을 반환하지 않는다.

기존 `EXECUTING` 승인 줄의 연결 등록·해제·떼기 차단은 유지한다.
그 서비스가 HTTP 대기 중 정상 거절되는 것은 변경 불변성의 근거이며 최신 DB 재검증의 근거는 아니다.
반영 완료는 재검증 결과 `PENDING`과 revision을 커밋한 뒤 오류를 반환할 수 있다.
실제 반영 완료가 HTTP 대기 중 먼저 커밋한 변경도 마지막 권한 검증에서 거절한다.
후속 transport와 준비·지원 API는 이 보호 계약 소비 함수를 재사용한다.

### 준비와 실행 전용 전달 소비자

대시보드 plugin의 `POST /api/connectors/{id}/prepare`는 서비스 인증과 설치한 profile 검사 뒤
manifest가 선언한 READ/none 준비 도구만 호출한다. 일반 확인·선택지 호출은 계속 빈 인자를 사용한다.
대상 도구는 선언과 실제 MCP 목록에서 하나의 FINANCIAL/always 도구(주문서 준비 선언이면 PURCHASE/always 도구)로 대조한다.
준비 결과의 키·타입·scope·표시 값·정규화와 크기를 검사하며 읽기 전용 결과는 실행 권한이 아니다.

`executeApproved`는 저장 원문과 해시 및 ticket을 실행 본문에 추가한다.
plugin은 원문 해시, ticket의 인자 해시, SDK 인자의 모든 키·값·타입과 현재 공개 scope를 대조한다.
실행 자식에만 원문과 ticket 및 고정 운영 설정의 claim 주소를 넣고 호출 종료 뒤 환경 값을 폐기한다.
일반 설치 정의·profile·vault·로그·모델 결과에는 ticket을 남기지 않는다.
기존 execute 본문은 유지하며 FINANCIAL과 DESTRUCTIVE를 실행하지 않는다.
실행 결과를 모르는 응답은 UNKNOWN으로 읽고 자동 재실행하지 않는다.

선택 `bind.guard`는 비밀이 아닌 바인딩·연결 번호와 revision·manifest 해시만 기록한다.
설치·상태·준비·실행은 고정 운영 주소의 지원 endpoint에 fresh nonce로 한 번 묻는다.
서비스 인증과 1초 제한을 쓰며 redirect·재시도·이전 성공 응답 재사용을 허용하지 않는다.
지원 상태는 `unsupported`, `pending`, `verified`로 나누고 옛 응답의 누락은 미지원으로 읽는다.
nonce와 성공 응답은 저장하지 않으므로 재시작 뒤 이전 verified를 되살릴 수 없다.
manifest 해시는 검증한 선언을 재귀 키 정렬·공백 없는 JSON·UTF-8·비ASCII 원문 보존으로 직렬화한 값이다.
카탈로그의 `execution_guard_manifest_sha256`이 그 값을 전달한다.

### 바인딩 지원 확인과 철회

Control Plane의 `POST /internal/connector-executions/support`는 고정 서비스 Bearer만 상수 시간으로
대조한다. 사용자 JWT, profile 토큰, ticket으로는 인증할 수 없다. 다른 메서드와 인접 경로는 열지 않는다.
요청은 `v:1`, protocol, 문자열 bindingId·connectionId·connectionUpdatedAt·manifestSha256,
UUID v4 nonce, profile, connectorId만 받는다. 중복·추가 키, 타입 보정, 비정규 값과 4096바이트 초과 본문은 거절한다.
요청 형식 오류는 `400 VALIDATION_FAILED`, 서비스 인증 실패는 `401 UNAUTHENTICATED`로 응답한다.
현재 상태나 카탈로그를 확인할 수 없으면 `409 CONNECTOR_ACTION_NOT_PENDING`으로 응답하며,
철회·재설치·미지원 등 세부 사유는 응답에 싣지 않고 일반화한다.

bindingId로 현재 바인딩·연결·에이전트를 읽어 소유자, 접근 허용, profile, READY 상태와 켜려는 의도,
연결 revision을 확인한다. 매 요청 새 카탈로그의 원형 보호 선언과 manifest 전체 SHA를 대조하고
HTTP 뒤 DB 상태를 다시 확인한다. 철회·재설치·카탈로그 변경·미지원은 모두 지원 확인을 거절한다.
일치할 때만 guard 칸과 현재 nonce를 같은 타입으로 응답하며 nonce·본문·비밀값은 DB나 로그에 남기지 않는다.
바인딩 revision과 설치 시도 번호는 소비자 wire에 추가하지 않는다.

이 응답은 현재 요청의 지원 확인이며 거래 권한이 아니다. READY나 verified만으로 금융 snapshot 없는
승인 줄을 실행하지 않는다. 설치 시작 트랜잭션이 검증한 protocol과 전체 SHA를 불변 입력에 캡처해
기존 여섯 칸의 `bind.guard`에 전달한다. 선언이 없는 일반 설치는 기존 5인자 호출을 유지하고 잘못된 선언은 거절한다.
PENDING 설치 callback의 `409/pending`은 실패나 READY의 필수 조건으로 바꾸지 않는다.
설치·상태·probe 결과를 현재 시도의 CAS로 READY에 저장한 뒤 새 nonce로 verified를 확인한다.
옛 backend의 401·403·404와 guard 누락, SHA·nonce 불일치 및 재시작 뒤 확인 실패는 이전 verified를 되살리지 못한다.
금융 실행 도구는 모델 목록에 두지 않으므로 FINANCIAL 도구의 exclude와 직접 호출의 `RISK_NOT_OPEN`을 유지한다. 모델은 준비 도구만 부른다.
DESTRUCTIVE 차단, 금융 매번 승인·상시 허락 없음, UNKNOWN 자동 재전송 금지도 유지한다.

### 금융 snapshot producer 와 금융 승인

`ConnectorFinancialProducer`와 `ConnectorFinancialApproval`은 package-private Spring 컴포넌트다.
실제 금융 준비·저장·승인 규칙을 갖는다. 정책 판정의 준비 도구 가로채기와 공개 approve 에 연결했고 스케줄러에는 연결하지 않는다.
실행 도구의 직접 호출은 `RISK_NOT_OPEN`이고 plugin의 금융 도구 exclude는 유지하며 별도 허용 정책, featureflag, 상시 허락은 만들지 않는다.

요청자의 session 실행과 에이전트 바인딩에서 연결을 고른다. 소유자와 profile, 활성 사용자,
READ_ONLY 실행 금지, READY와 desiredEnabled, guard의 FINANCIAL/always 선언(주문서 준비는 PURCHASE/always)을 검증한다.
prepare는 DB 트랜잭션 밖에서 한 번만 실행하며 전후 fresh catalog의 manifest SHA와
현재 상태의 verified guard를 대조한다. scope는 선언한 공개 연결 칸에서 만들고 snapshot 검증기를 재사용한다.
사용자 행을 먼저 잠근 저장 트랜잭션에서 현재 맥락과 두 revision을 다시 대조하고 PENDING action,
암호화 snapshot, 알림을 함께 저장한다. 사건과 판단 피드백은 커밋한 뒤에 전한다.

승인은 CurrentUser와 승인 UUID만 받는다. fresh catalog와 상태를 확인한 뒤 사용자→action→execution
순서로 잠그고 현재 권한과 snapshot을 재검증한다. EXECUTING을 커밋한 뒤 기존 ticket 발급과
executeApproved를 각각 한 번 호출한다. 승인 때 prepare를 다시 부르거나 실행 UUID를 다시 만들지 않는다.
발급 뒤 에이전트를 끈 경우도 claim의 현재 권한 검사에서 거부하며 ticket을 소비하지 않는다.
ticket은 승인 만료와 60초 중 빠른 쪽까지이며 75초는 execute HTTP 읽기 제한이다.

`ConnectorFinancialGate`는 준비·승인·claim이 함께 지나는 운영 관문이다. 설정은 `assistant.connector.financial`이고 기본값은 모두 닫힌 쪽이다.
금융 실행 전체를 켜고 끄는 설정은 따로 두지 않는다. 허용 목록이 비었으면 주문이 거절되고, keyed hash key 파일(`digest-key-file`)을 읽지 못하면 모든 금융 주문이 거절된다.
key 파일이 운영에서 금융을 여는 마지막 잠금이다. key를 쓰는 request_key와 해시 단계 없이 금융이 열리지 않게 코드로 막는다.
준비는 플러그인을 부르기 전에 key 파일과 계좌 허용 목록을 보고, 저장 잠금 아래에서 key 파일과 열린 옛 줄을 다시 확인한다.
허용 목록은 계좌와 그 계좌를 쓰는 사용자의 메일을 묶은 항목이다. 세 단계 모두 그 계좌의 항목이 있고 그 메일이 줄 주인의 메일인지 본다. 형식은 [토스증권 플러그인](../tossinvest-connector/README.md)의 「매매 개방 조건」이 갖는다.
승인은 잠금 아래에서 key 파일과 저장 scope의 계좌와 그 주인을 다시 보고, claim은 ticket 소비 직전에 key 파일과 저장 scope의 계좌와 그 주인을 본다.
주문서 준비(`CHECKOUT`)에는 key 파일과 같은 의도 검사를 적용한다. 주문서의 최종 금액은 승인한 예상 합계와 비교한다. 결과마다의 규칙은 아래 「주문서 채우기의 결과 판정」 이 갖는다.

`ConnectorFinancialConflicts`는 준비·승인·claim이 함께 쓰는 같은 의도 검사다.
사용자 잠금 아래 동일 request_key의 PENDING·EXECUTING·UNKNOWN을 차단하며 자기 action은 제외한다.
claim은 이 검사를 ticket 소비 직전에 수행한다. clientOrderId 교체로 UNKNOWN을 우회하지 못하며
supersedes_unknown_action_id는 NULL로 남긴다. 자동 재전송과 ticket 재발급은 하지 않는다.
명백한 미전송·공식 거절은 FAILED, 불확실한 결과는 UNKNOWN, 성공은 SUCCEEDED로 저장한다.
응답 유실과 상세 없는 unavailable 실패는 잠금 안에서 claim 미소비를 증명할 때만 FAILED로 끝낸다.
결과 저장은 현재 EXECUTING인 줄에만 적용하므로 기동 정리가 끝낸 상태를 덮지 않는다.

Spring의 실제 DB snapshot·ticket·HMAC claim HTTP와 source Python 처리기, 금융 SDK bundle을
loopback 금융 목적지에 연결해 검증한다. 테스트 설치 원본은 SDK의 기존 trading-entry 생성 명령이 만들고
Python의 실제 manifest loader가 계산한 SHA를 catalog·bind.guard·support에 동일하게 연결한다.
금융 POST와 auth POST, DELETE 및 execute 호출을 따로 센다. 이 검증은 테스트 내부 application 통합이며
공개 승인 E2E, 운영 활성화, 계정 인증이나 실거래 완료의 증거는 아니다.
공개 연결과 승인 카드 summary 표시, 일괄 승인 제외는 [ADR-20261013 / financial-order-opening](../../../adr/ADR-20261013-financial-order-opening.md)이 열었다.

데이터 key가 꺼져 있으면 준비를 시작하지 않고, `content_key_id`가 없는 snapshot은 승인하지 않는다.
중단된 금융 실행과 오류 상세 없는 execute 실패는 claim 소비 여부로 끝낸다.
사용자·승인 줄·실행 줄을 같은 순서로 잠그고 `consumed_at`이 비어 있으면 `FAILED`, 차 있으면 `UNKNOWN`이다.
이 규칙은 execute의 `400`·`401`·`404`·`409`에도 적용한다.
증명 사슬과 성공·공식 거절의 판정은 [ADR-20261012 / financial-unsent-proof](../../../adr/ADR-20261012-financial-unsent-proof.md)가 갖는다.

request_key는 연결 번호 대신 플러그인 이름을 넣는다. 계좌는 실행 원문의 scope 칸으로 들어가므로 같은 사용자가 같은 계좌에 내는 같은 주문은 연결을 다시 등록해도 같은 키다.
옛 v1 키와는 호환하지 않는다. v2 로 올릴 때는 운영에 금융 caller가 없어 옛 v1 줄이 없었다. 남았으면 금융 관문이 닫혀 운영자가 먼저 정리한다.
개방 조건은 [토스증권 플러그인](../tossinvest-connector/README.md)의 「매매 개방 조건」이 갖는다. 운영 값이 채워지기 전에는 관문이 주문을 거절한다.

모든 승인 줄의 `args_json`과 `result_text`는 기존 사용자 데이터 key로 암호화한다.
금융은 암호화가 필수이며 일반 쓰기만 암호화가 꺼져 있을 때 평문 호환을 허용한다.
인자와 결과 key는 따로 저장하고, 다른 줄이나 사용자로 옮긴 암호문은 풀지 못한다.
이미 저장한 평문 본문을 읽는 규칙과 읽기 실패, 실행 차단 규칙은 [저장 모델](../../../../backend/docs/data-schema.md)의 「connector_action」이 갖는다.

### 주문서 채우기의 결과 판정

금융 승인이 결과를 저장하는 잠금 안에서 `CHECKOUT` 결과를 판정한다. 코드는 `ConnectorCheckoutOutcome` 이 갖는다. 플러그인 결과는 정확한 키와 타입으로 읽고, 저장하는 글은 Control Plane 이 정한 JSON 이며 플러그인의 글을 싣지 않는다.

| 플러그인 결과 | claim | 승인 줄 | 넘기기 |
| --- | --- | --- | --- |
| 실패 응답 | 소비 전 | `FAILED` | 없음 |
| 응답을 잃었거나 자세한 까닭이 없는 `unavailable` | 소비 뒤 | `UNKNOWN` | 탭 없는 `tab_check` |
| 그 밖의 실패 응답 | 소비 뒤 | `FAILED` | 없음 |
| `HUMAN_ACTION_REQUIRED` 와 `handoff`, `resume` 있음 | 소비 전 | `WAITING`. 쓰지 않은 ticket 을 거둔다 | 그 단계와 탭 |
| `HUMAN_ACTION_REQUIRED` 와 `handoff`, `resume` 없음 | 소비 전 | `FAILED`(`human_action_required`) | 그 단계와 탭 |
| 그 밖의 성공 | 소비 전 | `UNKNOWN` | `tab_check` |
| `NAVIGATE`, `NOT_SHEET` 와 탭 | 소비 뒤 | `WAITING`. 비서가 그 탭에서 이어 간다 | 없음 |
| `SHEET_MISMATCH` 와 탭 | 소비 뒤 | `FAILED`(`purchase_sheet_mismatch`) | 없음 |
| `ORDER_SHEET_READY`, 최종 금액이 예상 합계 이하 | 소비 뒤 | `SUCCEEDED` | `payment` 와 그 탭 |
| `ORDER_SHEET_READY`, 최종 금액이 예상 합계보다 1원이라도 큼 | 소비 뒤 | `FAILED`(`purchase_amount_changed`). 두 금액을 오류 세부에 넣는다 | 없음 |
| 모르는 상태나 틀린 모양 | 소비 뒤 | `UNKNOWN` | `tab_check`. 결과에 탭이 있으면 그 탭 |

`UNKNOWN` 은 다시 보내지 않는다. 사람이 열린 탭을 확인한다.
지금 이 위험도를 선언한 플러그인은 없다. 기본 비서의 구매는 [구매 흐름](../purchase-flow/flow.md)을 따른다.

### 대화 삭제 뒤 승인 본문 정리

대화 삭제는 지금처럼 목록에서 대화를 숨긴다.
purge는 메시지와 첨부를 정리하면서 두 플러그인 테이블의 개인 본문도 지운다.
`connector_action`의 인자·결과와 key 참조, `connector_action_execution`의 실행 인자·요약·범위와 key 참조를 NULL로 비운다.
상태, 시각, 도구, 위험도, 해시, ticket과 중복 방지 식별자는 보존한다.

실행과 복구에 필요한 줄은 본문 삭제만 미룬다.
그 대화의 메시지와 첨부 및 지울 수 있는 다른 승인 줄은 함께 정리한다.

| 승인 줄 | 본문을 지우는 때 |
| --- | --- |
| `PENDING`, `EXECUTING`, `UNKNOWN`, `WAITING` | 그 상태를 벗어난 뒤. `UNKNOWN`이 해소되지 않으면 본문도 계속 남음 |
| 나머지 판정·승인 줄 | 대화 purge 때 |

승인·claim과 같은 사용자 잠금 안에서 대화 잠금을 잡고 지울 줄을 다시 고른다.
부모 승인 줄과 실행 원장의 본문 삭제는 같은 트랜잭션으로 커밋한다.

본문을 지우면 승인 줄의 `body_erased_at`을 적고 승인 카드와 결과 조회는 「본문 삭제됨」을 표시한다.
실행 인자는 제공하지 않으며 금융 snapshot은 열지 않고 카드 요약은 `available=false`로 낸다.
`conversation.purged_at`은 대화의 정리가 끝난 시각이며 지연한 승인 본문의 삭제 완료를 뜻하지 않는다.
기존 주기 작업은 이미 purge한 대화도 다시 찾아 지울 수 있게 된 승인 본문만 정리한다.
이 변경을 적용하기 전에 purge한 대화도 같은 경로로 처리하며 원래 `purged_at`은 바꾸지 않는다.

## 플러그인 READ 데이터의 흐름

연결을 붙인 에이전트가 플러그인에서 읽은 글이 모델, 셸, 웹, 다른 플러그인, Memory, 결과물, 기록으로 가는 길을 갖는다.
길마다 지금 무엇이 막고 무엇이 막지 않는지, 제품 정책상 허용인지 승인인지 거절인지를 흐름 판정 코드와 함께 적는다.
원칙과 기본값을 지금 바꾸지 않은 까닭은 [ADR-20261008 / read-data-flow](../../../adr/ADR-20261008-read-data-flow.md) 가 갖는다.
이 절은 실제 유출 사고를 다루지 않고, 지원하는 도구로 생길 수 있는 흐름의 범위를 정한다. 실행 공간은 [ADR-086](../../../adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md) 과 [`hermes/docs/contract/sandbox.md`](../../../../hermes/docs/contract/sandbox.md) 가 갖는다.

### 원칙

**외부 서비스를 읽을 권한과 읽은 글을 다시 보내고, 오래 남기고, 밖으로 전할 권한은 다르다.**
연결과 바인딩은 앞의 것만 준다. 뒤의 것은 그 글이 가는 곳(sink)마다 따로 정한다.

- 읽은 글은 늘 신뢰하지 않는 글이다. 안에 든 문장이 모델을 속여 다음 도구 호출을 고를 수 있다고 본다
- 출처 표시(`<external-data>`)와 지침은 모델이 그 글을 지시로 읽을 가능성을 줄일 뿐이다. 경계로 세지 않는다
- 경계는 Control Plane 이나 실행 공간이 호출마다 결정적으로 판정하는 곳에만 있다

### 신뢰 경계

| 경계 | 넘을 때 판정하는 곳 | 판정하지 않는 것 |
| --- | --- | --- |
| 외부 서비스에서 모델로 | `fos-ctx` 의 `transform_tool_result` 가 감싼다. 판정은 아니다 | 글의 내용 |
| 모델에서 플러그인 도구로 | `fos-ctx` 의 `pre_tool_call` 이 묻고 Control Plane 이 판정한다 | 인자의 내용과 그 글이 어디서 왔는지 |
| 모델에서 Control Plane 도구로 | Control Plane 이 도구마다 판정한다 | 도구마다 다르다. 아래 「흐름 판정 표」 를 본다 |
| 모델에서 셸, 웹, 브라우저로 | 없다. 도구를 켤 수 있는 등급만 있다 | 명령, 주소, 보낼 글 |
| 셸에서 비밀값으로 | 실행 공간을 적용한 profile 에서는 비밀이 컨테이너에 없다 | 실행 공간을 적용하지 않은 profile |
| 실행 공간에서 인터넷으로 | 없다. 운영이 연결을 기록한다 | 보내는 내용 |

### 보호 수단이 보장하는 범위

| 수단 | 보장하는 것 | 보장하지 않는 것 |
| --- | --- | --- |
| `<external-data>` 감싸기 | 바인딩 profile 의 플러그인 도구 결과에 출처 안내와 닫는 표시 바꾸기를 붙인다. Hermes 의 `<untrusted_tool_result>` 가 그 바깥에 한 번 더 있다 | 모델이 그 글을 지시로 따르지 않는 것. hook 이 실패하면 감싸기 없이 원래 결과가 간다. 셸, 웹, 파일 도구의 결과와 플러그인 출력 파일은 감싸지 않는다 |
| 플러그인 도구 판정 | 바인딩한 플러그인 서버의 도구만 지나간다. 선언 밖의 도구와 돈이 나가는 도구의 직접 호출은 거절한다. 사람이 연 대화의 그 밖의 쓰기는 승인 없이 나간다. Control Plane 이 답하지 않거나 틀린 답을 주면 막는다 | 인자에 무엇이 실렸는지, 그 글이 다른 플러그인에서 왔는지. `fos-ctx` 가 꺼지거나 옛 버전이면 판정 없이 나간다. 그때 연결 확인이 바인딩을 `PENDING` 으로 둔다 |
| 승인 카드 | 사람이 그 호출의 인자를 보고 정한다. 상시 허락을 닫은 도구는 가려지는 글이 있으면 승인하지 못한다 | 상시 허락이 있는 기간의 호출. 사람이 본문을 읽지 않고 누르는 것 |
| 실행 공간 | 등록한 profile 의 셸, 파일 도구, `execute_code` 가 profile `.env`, 연결 보관 파일, 대응 파일, 다른 사용자의 파일에 닿지 않는다 | 밖으로 나가는 요청. 실행 공간을 적용하지 않은 profile. 컨테이너 밖에서 도는 web, browser 도구 |
| 바인딩의 주인 | 에이전트는 주인만 쓰고 주인이 자기 연결만 붙인다. 남이 주인의 계정으로 외부 서비스를 부르지 못한다 | 주인 자신의 실행 안에서 글이 어디로 가는지 |
| `memory_remember` 의 바깥 도구 확인 | 그 대화의 도구가 모두 안쪽 목록(`McpCaptureJudge.INTERNAL_TOOLS`)에 들 때만 바깥 글 표시가 붙지 않는다. 플러그인 도구, 웹, 하위 에이전트, `agent_status` 가 하나라도 있으면 저장하되 바깥 글 표시를 남긴다. 나머지 규칙은 [`docs/features/memory/memory/flow.md`](../../memory/memory/flow.md) 의 "출처 표시" 가 갖는다 | 사건 저장이 실패해 도구 시작 줄이 빠진 대화 |
| 도구 내용 가림 | 플러그인 도구의 입력과 결과는 실행 기록에 `[연결 도구 내용 가림]`만 남는다. 실행 트리에서 플러그인 호출 뒤에는 일반 도구 내용과 하위 에이전트 목표도 길이만 남긴다. 호출 전에는 비밀 모양을 가리고 길이를 자른다 | 이미 저장된 사건. 이전 turn에서 읽은 본문. Hermes가 보내기 전에 자른 원문 길이 |

### 흐름 판정 코드

코드는 이 문서의 표에서만 쓰는 이름이다. API 응답이나 DB 값이 아니다.
`RISK_NOT_OPEN` 과 `READ_ONLY_RUN` 은 플러그인 판정의 `deny_reason` 과 같은 뜻이다.

| 코드 | 판정 | 뜻 |
| --- | --- | --- |
| `WRAPPED_CONTEXT` | 허용 | 모델 문맥에 출처 표시와 함께 들어간다 |
| `SAME_OWNER_SINK` | 허용 | 그 사용자만 보는 곳에 남는다. 서버 관리자는 DB 에서 볼 수 있다 |
| `REDACTED_RECORD` | 허용 | 기록에는 가린 값만 남는다 |
| `PER_CALL_APPROVAL` | 사용자 승인 | 호출마다 사람이 인자를 보고 승인해야 나간다 |
| `PROPOSAL_ONLY` | 사용자 승인 | 제안으로만 남고 사람이 받아들여야 효력이 생긴다 |
| `RISK_NOT_OPEN` | 거절 | 위험도가 `FINANCIAL` 이나 `PURCHASE` 라 직접 호출을 늘 거절한다 |
| `READ_ONLY_RUN` | 거절 | 사람이 시작하지 않은 실행이라 위험도가 `READ` 인 도구만 받는다. 먼저 살펴보기 트리는 승인 방식이 `none` 인 도구만 받는다 |
| `NO_SESSION` | 거절 | 실행 맥락이 없는 플러그인 호출이다. `execute_code` 안의 호출이 여기 온다 |
| `CREDENTIAL_ABSENT` | 거절 | 실행 공간에 비밀값이 없어 닿을 것이 없다 |
| `ALLOWED` | 허용 | 돈이 나가지 않는 호출이라 승인 없이 나간다. 글의 출처는 보지 않는다 |
| `UNDECLARED` | 거절 | 도구를 선언하는 플러그인이 선언하지 않은 도구다 |
| `HIDDEN_ARGS` | 거절 | 상시 허락을 닫은 도구의 인자에 가려지는 글이 있어 승인해도 실행하지 않는다 |
| `UNMEDIATED_EGRESS` | 통제 없음 | 호출마다 판정하는 곳이 없다. 도구를 켜는 등급과 사후 기록만 있다. 결정으로 감수한다 |

### 흐름 판정 표

출처는 플러그인 READ 도구의 결과다. 예시는 Gmail 메일 본문이지만 가계부나 건강 기록처럼 민감한 READ 도 같다.
RF-23 만 출처가 플러그인이 아니라 사용자의 "내 파일" 글이다.
판정은 출처를 보지 않으므로 어느 플러그인에서 읽었는지에 따라 달라지지 않는다.
합성 테스트는 지어낸 메일 본문과 `example` 주소만 쓴다. 테스트 칸이 없다고 적힌 줄은 판정하는 곳이 이 저장소의 코드 밖에 있거나 운영 측정으로 확인한 줄이다.

| 번호 | 흐름 | 판정 | 코드 | 판정하는 곳 | 합성 시험 |
| --- | --- | --- | --- | --- | --- |
| RF-01 | READ 결과가 모델 문맥으로 | 허용 | `WRAPPED_CONTEXT` | `fos-ctx` `transform_tool_result` | `test_read_data_flow` `test_read_result_reaches_model_inside_external_data`, `test_fos_ctx` `TransformToolResultTest` |
| RF-02 | 최종 답과 대화 기록으로 | 허용 | `SAME_OWNER_SINK` | 대화 주인 확인 | 별도 시험 없음. 대화 읽기 권한 시험이 본다 |
| RF-03 | 같은 플러그인의 밖으로 나가는 쓰기로 (메일 보내기, 답장) | 허용. 사람이 연 대화에서는 승인 카드 없이 나간다. 사람이 시작하지 않은 실행에서는 거절한다. 사용자가 단추로 연 살펴보기에서는 승인을 선언한 도구를 거절한다 | `ALLOWED` | Control Plane 판정. `outbound` 와 `"grant": false` 선언은 판정을 바꾸지 않는다([돈이 나가는 일만 승인하는 규칙](README.md#돈이-나가는-일만-승인한다)) | `ToolPolicyDecisionTest`, `test_read_data_flow` `test_writes_carrying_read_body_are_left_to_control_plane` |
| RF-04 | 다른 플러그인의 쓰기로 (이슈 등록, 블로그 임시저장, 메일 초안) | 허용. 조건은 RF-03 과 같다. 상시 허락과 대화 허락이 있는지 보지 않는다 | `ALLOWED` | Control Plane 판정 | `ToolPolicyDecisionTest`, `test_read_data_flow` `test_writes_carrying_read_body_are_left_to_control_plane` |
| RF-05 | 선언하지 않은 도구로 | 표준 플러그인의 도구는 쓰기로 보고 RF-04 처럼 허용한다. 도구를 선언하는 플러그인의 선언 밖 도구는 거절한다 | `ALLOWED`, `UNDECLARED` | Control Plane 판정 | `ToolPolicyDecisionTest` |
| RF-06 | `FINANCIAL`, `PURCHASE` 도구로 | 직접 호출은 거절. 준비 도구가 만든 승인 카드를 사람이 한 건씩 승인해야 실행한다. `DESTRUCTIVE` 도구는 RF-03 과 같다 | `RISK_NOT_OPEN` | Control Plane 판정. 설치가 모델에게서 뺀다 | `ToolPolicyDecisionTest` |
| RF-07 | 사람이 시작하지 않은 실행이나 먼저 살펴보기 트리 안에서 쓰기로 | 사람이 시작하지 않은 실행은 승인 방식과 관계없이 거절하고 카드로 제안하게 한다. 사용자가 단추로 연 살펴보기는 승인 방식이 `none` 인 쓰기만 허용 | `READ_ONLY_RUN`, `ALLOWED` | Control Plane 판정 | `ToolPolicyDecisionTest`, `ConnectorPolicyEndpointTest`, `WakeWriteBoundaryContractTest` |
| RF-08 | 셸과 `execute_code` 를 거쳐 인터넷으로 | 통제 없음 | `UNMEDIATED_EGRESS` | 없다. 셸 계열은 관리자 등급이다. 사건 실행은 셸 계열 호출을 받고 작업 기록에 남긴다([ADR-20261203 / unattended-tools](../../../adr/ADR-20261203-unattended-tools.md)). 도구 판정은 셸 계열 인자를 작업 기록의 원문으로만 받고 판정에 쓰지 않는다([ADR-20261203 / work-log](../../../adr/ADR-20261203-work-log.md)) | `test_read_data_flow` `test_shell_web_and_browser_calls_are_not_inspected` |
| RF-08a | `execute_code` 스크립트 안에서 플러그인 도구로 | 거절 | `NO_SESSION` | `fos-ctx` `pre_tool_call` | `test_read_data_flow` `test_connector_call_from_code_has_no_session_and_is_blocked` |
| RF-09 | `web` 도구의 검색어나 주소로 | 통제 없음 | `UNMEDIATED_EGRESS` | 없다. 연결이 붙은 에이전트에서도 `web`은 주인 등급으로 둔다. 숨은 지시로 본문이 검색어나 주소에 실려 나갈 수 있는 위험을 감당한다(2026-10-08 사용자 결정(#320)) | `test_read_data_flow` `test_shell_web_and_browser_calls_are_not_inspected` |
| RF-10 | 내장 `browser` 도구의 주소로 | 통제 없음 | `UNMEDIATED_EGRESS` | 없다. 관리자 등급이고 profile 틀은 꺼 둔다. 사건 실행 트리에서는 도구 판정이 막는다 | `test_read_data_flow` `test_shell_web_and_browser_calls_are_not_inspected` |
| RF-11 | 사용자 `/workspace` 의 파일로 | 허용 | `SAME_OWNER_SINK` | 실행 공간의 사용자 디렉터리 | 별도 시험 없음. 실행 공간 측정은 [`hermes/docs/contract/sandbox.md`](../../../../hermes/docs/contract/sandbox.md) 가 갖는다 |
| RF-12 | `artifact_write` 결과물로 | 허용 | `SAME_OWNER_SINK` | Control Plane. 대화 주인만 읽고 스크립트와 외부 이미지를 막는 머리글을 붙인다. 결과물 안의 링크는 사용자가 누르면 새 창으로 열린다 | `ArtifactTest` 의 머리글 시험과 남의 대화 시험, `test_read_data_flow` `test_control_plane_sinks_keep_body_and_get_signed_context` |
| RF-13 | `memory_remember` 로 | 허용. 바로 저장하고 바깥 글 출처 표시를 남긴다([ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md), 2026-12-09 개정) | `ALLOWED` | Control Plane. 기본 대화는 지금 session, 그 밖의 대화는 대화 전체에서 바깥 도구를 썼거나 옮긴 줄을 답장으로 집었으면 표시가 붙는다. 사용자는 `/memory` 에서 표시로 골라 지운다 | `McpMemoryRememberToolTest` 의 `marksAfterConnectorReadTool` 과 바깥 도구 테스트 |
| RF-14 | `follow_up_propose` 로 | 사용자 승인 | `PROPOSAL_ONLY` | Control Plane. 사람이 받아들여야 할 일이 된다. 사람이 시킨 할 일도 대화가 바깥 글을 읽었으면 제안이다. 기본 대화는 지금과 바로 앞 session 에서, 그 밖의 대화는 대화 전체에서 본다. 남는 위험: 그저께 읽은 글이 어제 요약을 거쳐 오늘 요약에 다시 들어오는 두 단계 요약 경로는 막지 못한다([확인 카드 설계](../../proactive/follow-up-confirm-card/design.md) 의 "실행 나누기", 2026-12-09 개정) | `McpFollowUpToolTest`, `McpFollowUpDirectToolTest` 의 `room` 으로 시작하는 사례 |
| RF-15 | `agent_delegate` 의 `task` 로 다른 에이전트에 | 허용. 연결이 붙은 에이전트의 결과는 돌아올 때 `ExternalData` 로 감싼다(`SingleDelegations`, `ChatDeliveryInput`) | `SAME_OWNER_SINK` | Control Plane. 대상은 요청자 소유의 에이전트다. 자식 실행은 요청자 명의이고 대상 에이전트의 도구로 돈다. 그 도구로 가는 흐름은 이 표의 다른 줄이 정한다. 결과는 다음 turn 전달과 `agent_status` 두 길로 돌아온다 | `test_read_data_flow` `test_control_plane_sinks_keep_body_and_get_signed_context` |
| RF-16 | 실행 기록의 도구 내용으로 | 허용(가림). 트리에서 플러그인 호출 뒤에는 일반 도구도 이름과 받은 내용의 길이만 남긴다(#319) | `REDACTED_RECORD` | `ToolDetailRedactor`, `HermesRunEventStream`. 플러그인 정책 기록으로 루트와 자식, 형제를 함께 확인한다. 이력 조회 실패도 가린다 | `ToolDetailRedactorTest`의 다른 도구 인자 시험, `ToolDetailEventStreamTest`의 호출 전후와 트리 이력 시험, `ConnectorCallHistoryTest` |
| RF-17 | 승인 줄로 | 허용 | `SAME_OWNER_SINK` | 승인 줄에 인자 원문이 `ToolPolicyDecision.MAX_ARGS_BYTES` 까지, 결과 글이 남는다. 주인 화면은 가린 인자를 받는다 | `ConnectorActionServiceTest` |
| RF-18 | `fos-ctx` 와 backend 로그로 | 허용(가림) | `REDACTED_RECORD` | hook 은 인자와 결과 본문을 로그에 남기지 않는다. backend 는 도구 결과를 로그에 남기지 않고, 실패한 도구 호출만 `ToolDetailRedactor.redactFailedArguments` 로 가린 인자를 WARN 한 줄에 남긴다. 플러그인이 비밀 인자를 선언한 도구는 값을 모두 가리고, 선언을 찾지 못하면 인자를 통째로 가린다([run-trace 설계](../../agent/run-trace/design.md) 의 "실패한 호출의 인자"). Hermes core 의 로그는 확인하지 않았다 | `test_fos_ctx` 의 `test_logs_hide_token_signature_and_args`, `test_unreadable_tool_map_returns_none_without_leaking`, `ToolDetailRedactorTest` 의 실패 인자 테스트 |
| RF-19 | 플러그인 출력 파일로 | 허용 | `SAME_OWNER_SINK` | 그 profile 의 실행 공간에만 읽기 전용으로 붙는다. 셸이 읽은 뒤는 RF-08 과 같다 | `test_connector_binding_output`, `test_sandbox_terminal` 의 출력 디렉터리 읽기 전용 시험 |
| RF-20 | 모델 공급자로 | 허용 | `WRAPPED_CONTEXT` | 없다. 대화에 쓰인 글은 요청의 일부다([`privacy.md`](../../../privacy.md)) | 해당 없음 |
| RF-21 | 그 밖의 주인 등급 도구로 (`vision`) | 통제 없음 | `UNMEDIATED_EGRESS` | 없다. `vision_analyze`는 모델이 준 HTTP(S) 주소를 Hermes에서 내려받는다. 주소 안전성과 사이트 정책 검사는 READ 본문 반출을 판정하지 않으므로 RF-09와 같은 길이다 | Hermes v1.0.8 소스 확인(2026-12-24). 아래 근거를 본다 |
| RF-22 | 그 밖의 관리자 등급 도구로 (`tts`, `image_gen`, `video_gen`, `discord`, `homeassistant`, `spotify`, `computer_use`, `cronjob`, `session_search`) | 통제 없음 | `UNMEDIATED_EGRESS` | 없다. 관리자가 켠다. `cronjob` 은 글을 Hermes 예약 작업에 오래 남기고 그 작업은 local 로 돈다(RC-02) | 해당 없음 |
| RF-23 | "내 파일" 의 글(`file_space_read` 결과)이 읽은 실행의 셸, `web`, `browser` 로. 비서 본인, 비서가 일을 맡긴 에이전트, 사람이 없는 예약 작업과 먼저 살펴보기가 모두 같다 | 통제 없음 | `UNMEDIATED_EGRESS` | 없다. 읽기는 요청자 혼자 쓰는 에이전트에서만 되고 글은 바깥 글로 감싼다. 그 뒤의 흐름은 RF-08, RF-09, RF-10 과 같다. 맡은 에이전트와 사람이 없는 실행의 읽기를 막지 않고 감수한다(["내 파일" 읽기의 정한 규칙](../../agent/file-space-read/README.md#정한-규칙)). 도구 판정은 `McpFileSpaceRead` 가 갖고 `McpFileSpaceReadToolTest` 가 본다 | RF-08, RF-09 의 `test_shell_web_and_browser_calls_are_not_inspected` 가 본다. 판정이 출처를 보지 않는다 |
| RF-24 | 바깥 글을 읽은 대화의 사람 메시지 실행에서 `follow_up_done` 으로 | 사용자 승인 | `PER_CALL_APPROVAL` | Control Plane. 모델이 옮긴 사용자의 말이 이번 메시지의 직접 쓴 글에 그대로 있거나, 사용자가 시작을 눌렀거나 대화에서 부탁해 비서가 시작한 할 일이면 바로 끝낸다(사용자 결정 2026-12-26). 아니면 서버는 할 일을 바꾸지 않고 확인 카드 사건 한 줄만 남기고, 사람이 카드에서 누른 할 일 끝냄 요청이 끝낸다. 제목과 기한 고치기도 같은 조건에서만 하고, 조건에 맞지 않으면 카드 없이 거절한다. 남는 위험: 바깥 글에 속은 모델이 비서가 시작한 할 일을 덜 마치고 끝낼 수 있다. 서버는 옮긴 말의 뜻을 보지 않고, 입력창에 짧게 붙여 넣은 글을 직접 쓴 글과 나누지 못한다. 범위는 RF-14 와 같다([확인 카드 설계](../../proactive/follow-up-confirm-card/design.md) 의 "실행 나누기", 2026-12-10) | `McpFollowUpDirectToolTest` 의 `confirmsInsteadOfFinishingAfterOutsideText`, `finishesByOwnWordsAfterOutsideText`, `confirmsWhenQuoteIsNotInMessage`, `finishesWorkStartedInChatAfterWebRead`, `finishesPressedWorkAfterWebRead` |

RF-21의 근거는 Hermes v1.0.8의 소스다.
[`vision_tools.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/vision_tools.py)의 `_handle_vision_analyze`가 `image_url`을 넘기면 [`image_source.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/image_source.py)의 `resolve_image_source`가 HTTP(S) 입력을 주소 검사 뒤 HTTP GET으로 내려받는다.

비밀값(OAuth 토큰, MCP 토큰)의 흐름이다.

| 번호 | 흐름 | 판정 | 코드 | 판정하는 곳 | 합성 시험 |
| --- | --- | --- | --- | --- | --- |
| RC-01 | 실행 공간을 적용한 profile 의 셸이 `.env` 나 보관 파일로 | 거절 | `CREDENTIAL_ABSENT` | 실행 공간에 그 경로가 없다 | 운영과 같은 이미지의 측정. [`hermes/docs/contract/sandbox.md`](../../../../hermes/docs/contract/sandbox.md#측정-결과) 의 "측정 결과" |
| RC-02 | 실행 공간을 적용하지 않은 profile 의 셸이 `.env` 나 보관 파일로 | 통제 없음 | `UNMEDIATED_EGRESS` | 없다. 이런 profile 의 셸은 켜지 않는다([ADR-086](../../../adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md)) | 해당 없음 |
| RC-03 | 스킬 앞머리가 값을 실행 공간에 넣게 하는 길 | 거절 | `CREDENTIAL_ABSENT` | Control Plane 의 스킬 저장과 도구 저장(`AGENT_SKILL_REQUESTS_SECRETS`), 대시보드 plugin 의 manifest 검증 | `SkillFrontmatterTest`, `AgentToolServiceTest`, `test_connectors_contract` |
| RC-04 | 실행 기록, 승인 카드, 응답으로 | 허용(가림) | `REDACTED_RECORD` | `ToolDetailRedactor`. 비밀 모양과 비밀 키 이름의 값을 가린다 | `ToolDetailRedactorTest` |
| RC-05 | 상시 허락을 닫은 쓰기의 인자로 | 거절 | `HIDDEN_ARGS` | 가려지는 글이 있는 승인 줄은 승인하지 못한다 | `ConnectorActionServiceTest` |

이 표의 테스트는 `hermes/plugins/fos-ctx/tests/test_read_data_flow.py` 와 표가 가리키는 backend 테스트 클래스로 돌린다.

### 열린 틈과 남은 것

정한 계약과 달라 고칠 것이다.
이전 turn 의 본문은 판정 표의 줄로 두지 않는다. 한 실행 안의 흐름이 아니라 이전 turn 에 걸린 틈이기 때문이다.
플러그인 호출 뒤 일반 도구와 하위 에이전트 목표는 가리지만, 새 실행 트리는 이전 turn에서 읽은 본문까지 추적하지 않고 이미 저장된 사건도 다시 가리지 않는다. 대화 이력을 포함한 가림 범위는 별도 결정이 필요하다.

| 실행 공간이 해결한 것 | 남은 것 |
| --- | --- |
| 등록한 profile 의 셸, 파일 도구, `execute_code` 가 profile `.env`, 연결 보관 파일, 대응 파일, `fos-ctx` 설정에 닿지 않는다. 셸로 승인을 비켜 가는 세 길(토큰 직접 사용, 대응 파일 고치기, hook 끄기)이 막힌다 | 밖으로 나가는 요청을 막지 않는다. 승인 없이 부른 READ 결과를 셸이 인터넷으로 보낼 수 있다(RF-08) |
| 다른 사용자의 `/workspace` 와 첨부가 보이지 않는다 | 같은 사용자의 에이전트끼리는 `/workspace` 를 함께 쓴다. 웹 도구가 없는 에이전트가 쓴 파일을 셸이 있는 다른 에이전트가 읽어 보낼 수 있다 |
| `execute_code` 안에서 플러그인 도구를 부르지 못한다(RF-08a) | web 과 browser 도구는 컨테이너 밖 Hermes 프로세스에서 돈다. 실행 공간과 상관없이 RF-09, RF-10 이 남는다 |
| 스킬 앞머리로 값을 넣는 길을 저장 때 막는다(RC-03) | 실행 공간 정책이 적용되지 않는 profile(`default` profile 이거나, 목록에 없고 `isolate_unlisted` 가 꺼져 있다)은 실행 공간 도구를 켜지 못한다([ADR-086](../../../adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md)). 기존 Hermes 예약 작업은 local 로 돈다. 그곳에서는 RC-02 가 남는다 |
| | 운영자가 읽기 전용으로 붙인 token 파일은 그 실행 공간에서 셸이 읽는다 |

### 운영 기본값을 검토한 결과

민감한 연결이 붙은 에이전트에서 셸이나 임의 네트워크를 기본으로 막는 안을 검토했다.
**지금은 기본값을 바꾸지 않는다.** 까닭과 버린 대안은 [ADR-20261008 / read-data-flow](../../../adr/ADR-20261008-read-data-flow.md) 가 갖는다.

- `web`의 주인 등급 유지는 2026-10-08 사용자 결정(#320)으로 확정했다. RF-09의 반출 위험을 감당하고, RF-21의 `vision_analyze`도 주소를 내려받는 길로 확인했다
- 첫 로그인에 만든 기본 에이전트는 실행 공간이 있으면 셸, 파일, `execute_code` 를 켜고 시작한다([에이전트 도구 기본 열기의 정한 규칙](../../agent/open-agent-tools/README.md#정한-규칙)). 그 에이전트에 연결을 붙이면 RF-08 이 관리자가 고르지 않아도 열린다. 실행 공간이 없으면 셸 계열을 빼므로 RC-02 는 기본값으로 열리지 않는다
- 실행 공간의 밖으로 나가는 요청을 허용 목록으로 거르는 것은 ADR-086이 실측 비용을 본 뒤 다시 정하기로 했다
- 사용자가 명시적으로 승인한 여러 출처의 작업은 막지 않는다. 메일을 읽고 그 내용으로 자기 블로그 임시저장을 만드는 것이 그 예다(RF-04)

## 이번에 연 원문

저장된 비서 답에 확인한 주소 또는 요청 주소가 있으면 그 답의 작업 과정 블록을 펼쳤을 때 끝의 「연 원문」 절에 주소 목록을 보인다. 답 아래에는 따로 그리지 않고, 블록이 없는(도구 호출이 없는) 답에는 아무것도 그리지 않는다. 코드는 `components/chat/activity/activity-references.tsx` 가, 요약 칸은 [`docs/features/agent/execution/README.md`](../../agent/execution/README.md) 가 갖는다.

- 두 주소 목록이 모두 비면 절을 그리지 않는다. 열람 완료 횟수만 있거나 사건 관측이 불완전해도 같다. 절이 없다는 것이 원문을 열지 않았다는 확정 판정은 아니다
- 서버 요약은 답을 저장한 직후와 이력을 다시 열 때 같은 것을 쓴다. 주소는 새 탭으로 열고, 제목이나 열람 주장은 답 본문에서 가져오지 않는다
- 결과에서 확인한 `urls` 와 요청 주소 `requestedUrls` 를 한 목록으로 합치고 같은 주소는 한 번만 보인다. 열람 도구 완료 횟수 같은 집계 문장과 페이지별 성공을 확인하지 못했다는 안내는 사용자가 확인할 내용이 아니라 뺐다(2026-10-17). `requestedUrls` 는 시작 preview 에 남은 첫 요청 주소만 담으므로 전체 요청 목록이 아니고, `completedCount`, `unresolvedCount`, `observationComplete` 칸은 응답에 그대로 남는다
- 응답 중인 임시 답, 사용자 메시지, 알림 줄에는 붙이지 않는다. 진행 중인 작업 과정 블록(live 모드)에도 그리지 않는다

## 표시 메타데이터와 보호 해시

schema 2의 도구 `description`과 `summary`는 선택 표시 칸이며 위험도·승인·상시 허락·외부 전송·식별자 정책에 들어가지 않는다. 불량 설명과 요약은 그 칸만 비운다. 이 처리는 원문 manifest 전체를 유효한 UTF-8 canonical JSON으로 만들 수 있을 때의 표시 fallback이다. 잘못된 surrogate처럼 전체 원문을 해시할 수 없는 선언은 보호 manifest 전체가 거절되는 기존 동작을 유지한다. 불량 메타데이터를 원문에서 지우거나 해시 대상에서 빼서 금융 도구를 살리지 않는다.

보호 SHA는 설명과 루트 링크를 포함한 raw declared 전체에 의존한다. 설명이나 요약만 바뀌어 정규화 정책이 같더라도 SHA는 달라지고 기존 바인딩은 pending이며 옛 승인 ticket은 거절된다. 지원 확인·claim·거래를 실행하지 않고 금융 도구의 exclude를 유지한다. fingerprint 알고리즘과 보호 프로토콜, nonce 및 실행 권한은 바꾸지 않는다.

옛 엄격 reader는 description을 거절하고, `summary`를 아는 reader가 나오기 전의 reader는 summary를 거절한다. 설명이나 요약이 들어간 manifest를 설치하기 전에 새 reader가 실제 실행 중인 plugin에 로드되어야 한다. 파일 복사만으로 로드 완료를 판단하지 않는다. 설치·재시작·되돌리기 순서와 배포 뒤 실제 Hermes 왕복 확인은 비공개 운영 저장소가 소유한다.
