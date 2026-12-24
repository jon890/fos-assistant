# 지금 화면과 알림, 할 일 흐름

에이전트가 할 일을 제안해 사람이 받아들이거나 거절할 때까지와, 알림의 원인이 생겨 기본 대화의 알림 줄과 웹 푸시로 사람에게 닿을 때까지의 흐름이다.

대조: 2026-12-07 (main b4065e16b)

기능의 핵심과 문서 자리는 [README](README.md) 가, 웹 푸시의 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  propose[에이전트가 follow_up_propose 로 할 일을 낸다]:::hermes
  owner[호출의 origin 실행에서 주인과 대화를 정한다]:::cp
  direct{사용자가 직접 시킨 할 일인가}:::cp
  open[바로 OPEN 으로 챙긴다]:::cp
  suppress{제안 억제에 걸리나}:::cp
  drop[새 줄을 만들지 않거나 거절한다]:::cp
  proposed[PROPOSED 줄을 만든다]:::cp
  card[기본 대화의 그 답 아래 제안 카드]:::web
  decide{사람이 고른다}:::web
  accept[OPEN 이 되어 할 일 화면에서 챙긴다]:::web
  closed[REJECTED 가 되거나 기한이 지나 만료된다]:::cp
  done[끝냄과 그만둠으로 DONE, DROPPED]:::web
  cause[승인 요청, 예약 작업 결과, 사건 감지 같은 원인이 생긴다]:::cp
  noti[원인과 같은 트랜잭션에 notification 줄을 만든다]:::cp
  send[커밋 뒤 사용자 단위 SSE 와 웹 푸시로 보낸다]:::cp
  line[기본 대화의 알림 줄. 누르면 기본 대화로 간다]:::web
  read[원인이 끝나면 알림을 읽음으로 바꾼다]:::cp

  propose --> owner --> direct
  direct -- 예 --> open --> done
  direct -- 아니오 --> suppress
  suppress -- 예 --> drop
  suppress -- 아니오 --> proposed --> card --> decide
  decide -- 받아들임 --> accept --> done
  decide -- 거절 --> closed
  proposed -- 만료 --> closed
  cause --> noti --> send --> line
  noti --> read

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 할 일 제안과 억제 | Hermes, Control Plane | [제안 도구](#제안-도구), [제안 억제](#제안-억제) |
| 제안 카드와 받아들이기 | 화면, Control Plane | [상태](#상태), [API(할 일)](#api할-일) |
| 알림 만들기 | Control Plane | [알림 종류](#알림-종류), [갈리는 지점(알림)](#갈리는-지점알림) |
| 알림 보내기와 보이기 | Control Plane, 화면 | [웹 푸시](#웹-푸시), [API(알림)](#api알림), [화면(알림)](#화면알림) |
| 지금 화면의 판정 | Control Plane | [후보와 trigger](#후보와-trigger), [억제 신호](#억제-신호), [API(먼저 알리기와 지금 화면의 판정)](#api먼저-알리기와-지금-화면의-판정) |
| 노출과 제어 기록, 지표 | Control Plane | [저장](#저장), [지표(먼저 알리기와 지금 화면의 판정)](#지표먼저-알리기와-지금-화면의-판정) |

받아들이기 전의 제안은 그 답 아래 카드나, 그 답이 화면에 없으면 대화 맨 아래에 보이고 위 막대 한 줄에는 세지 않는다.

## 멈춤과 실패

- 대화가 없는 실행에서 부른 제안 도구는 거절한다. 대화가 없거나 지운 대화의 승인 줄은 알림을 만들지 않는다.
- 알림 저장이 실패하면 원인의 저장(승인 줄, 만료)도 되돌린다.
- 화면이 하나도 열려 있지 않으면 SSE 사건은 버린다. 웹 푸시가 실패하면 정한 횟수만 다시 보낸다. 어느 쪽이든 알림 줄은 남는다.
- 판정은 원래 기록을 읽지 못한 source 의 카드만 `UNAVAILABLE` 로 낸다. 숨기기와 미루기를 읽지 못하면 판정 응답이 통째로 실패한다.

## 요구

"지금 볼 것" 화면과 알림 목록은 없다. 할 일과 제안은 기본 대화의 카드와 메인 내비게이션의 [할 일 화면](../../chat/todo-screen/README.md), 새 알림은 기본 대화의 알림 줄로 보이고, 대화로 가는 알림은 모두 기본 대화를 연다([기본 대화 하나 스펙](../../chat/single-chat-ui/spec.md) DECISION7, DECISION43, DECISION47). 판정 층(`attention`)과 그 API 는 관리자 지표가 노출 사건을 읽어 남겨 두었고 부르는 화면은 없다([설계](../../chat/single-chat-ui/design.md) DECISION25).

- **지금 화면의 판정**은 요청자 자신의 Control Plane 기록에서 지금 볼 항목을 골라 정해진 카드에 모은다. 판정은 Hermes 를 부르지 않고 실행, 플러그인 호출, Memory 쓰기, 할 일 만들기를 시작하지 않는다. 기본값이 알리지 않음인 까닭은 [ADR-072](../../../adr/ADR-072-먼저-알리기의-기본값은-알리지-않음이고-control-plane-기록에서-정한-신호만-화면-안에-올린다.md), 원래 기록을 읽어 만든 view 인 까닭은 [ADR-074](../../../../web/docs/adr/archive/ADR-074-지금-화면은-원래-기록을-읽어-만든-view-이고-정해진-카드-넷만-그린다.md) 가 갖는다
- 항목마다 왜 보였는지를 정해진 문구로 보인다. 모델이 쓴 글로 이유를 만들지 않는다
- 사용자는 항목을 숨기거나 미룬다. 제어는 원래 기록을 바꾸지 않는다
- **할 일**은 에이전트가 제안하고 사람이 받아들인 것만 챙긴다. 무엇과 다른지와 결정은 [ADR-073](../../../adr/ADR-073-할-일은-에이전트가-제안하고-사람이-받아들인-것만-챙긴다.md) 에 있다. 예외로 사용자가 직접 시킨 할 일은 바로 챙긴다(아래 「할 일」, [ADR-20261120 / agent-service-writes](../../../../backend/docs/adr/ADR-20261120-agent-service-writes.md))
- **알림**은 `notification` 표의 줄이고 사용자 단위 SSE 로 어느 화면에든 온다. 근거와 서버 한 대 전제는 [ADR-070](../../../adr/ADR-070-알림은-control-plane-의-notification-테이블이-원장이고-웹은-사용자-단위-sse-로-받는다.md) 이 갖는다. 대화 안에 끼우는 안내 줄(`SYSTEM` 메시지)은 "알림 줄" 이라 부르고 둘을 섞지 않는다
- 충족은 아래 「지표(먼저 알리기와 지금 화면의 판정)」 로 관측한다

### 주소와 화면

- `/now` 와 전의 알림 주소 `/notifications` 는 `/` 로 넘겨 기본 대화를 연다. 북마크와 홈 화면 앱의 주소가 막다른 길이 되지 않게 남긴다
- 판정 API(`GET /api/v1/attention`, `/summary`)와 숨기기·미루기·사건 API 는 Control Plane 에 남았다. 웹에는 그것을 부르는 화면과 경로가 없다
- 아래 「이유 문구」 는 관리자 지표가 판정의 종류를 그릴 때 쓴다

### 카드

판정 응답과 제어 API 의 계약이다. 이 응답을 그리던 「지금 볼 것」 화면은 없다(위 「주소와 화면」).

| 열쇠 | 제목 | 비었을 때 |
| --- | --- | --- |
| `failures` | 실패 | 「실패한 일이 없어요」 |
| `needs_me` | 내 차례 | 「확인할 것이 없어요」 |
| `delegated` | 맡긴 일 | 「맡긴 일이 없어요」 |
| `continue` | 빈 카드. 기존 카드 열쇠를 유지한다 | |
| `reports` | 보고 | 「새 보고가 없어요」 |

- "맡긴 일" 칸은 대화를 가리지 않고 도는 위임과 최근 끝난 위임을 보인다. 대화 안의 맡긴 일 카드([채팅](../../chat/chat/flow.md) 의 "맡긴 일 카드")는 그 대화의 맡긴 일을 그 답 아래에 보이는 따로 만든 view 다. 둘은 같은 실행 줄을 읽지만 서로의 수를 쓰지 않는다
- 카드 순서는 서버가 정해 응답에 담는다([ADR-074](../../../../web/docs/adr/archive/ADR-074-지금-화면은-원래-기록을-읽어-만든-view-이고-정해진-카드-넷만-그린다.md) 의 3번. 화면을 지워 그 ADR 은 퇴역했다)
- 건수(`nowCount`, `moreCount`)와 `status: UNAVAILABLE` 은 아래 「API(먼저 알리기와 지금 화면의 판정)」 가 정한다

**보고 카드**는 매일 깨우기나 단추로 연 살펴보기의 보고를 원래 `proactive_check` 기록에서 읽는다.
보고는 `LATER` 라 건수가 늘지 않고, 보고 안의 남은 승인은 「내 차례」 카드에서 센다.
보고를 열거나 점검 대화, 기본 대화를 읽으면 보고를 연 것으로 기록되어 다음에 읽을 때 카드가 사라진다.

할 일의 출처 「대화에서」 와 「직접 더함」 은 `followUp.agentProposed` 로 정하고, 에이전트 제안을 받아들인 뒤에도 「대화에서」 를 유지한다.

### 이유 문구

| `trigger` | `signals` | 문구 |
| --- | --- | --- |
| `EXECUTION_FAILED` | `NOT_RETRIED` | 답을 만들지 못했고 아직 다시 보내지 않았어요 |
| `EXECUTION_FAILED` | 없음 | 답을 만들지 못했어요 |
| `DELIVERY_FAILED` | `DELIVERY_NOT_DONE` | 결과는 도착했는데 정리한 답을 만들지 못했어요 |
| `DELIVERY_FAILED` | 없음 | 결과를 정리한 답을 만들지 못했어요 |
| `APPROVAL_PENDING` | 없음 | 승인을 기다리고 있어요 |
| `APPROVAL_PENDING` | `EXPIRES_SOON` | 승인을 기다리고 있어요. 곧 만료돼요 |
| `MEMORY_PROPOSED` | 없음 | 에이전트가 기억할 것을 제안했어요 |
| `MEMORY_SUPERSEDE_PROPOSED` | 없음 | 새 기억이 옛 기억을 대신하자는 제안이 왔어요 |
| `FOLLOW_UP_PROPOSED` | 없음 | 에이전트가 챙길 것을 제안했어요 |
| `FOLLOW_UP_OPEN` | `DUE_SOON` | 기한이 다가왔어요 |
| `FOLLOW_UP_OPEN` | `OVERDUE` | 기한이 지났어요 |
| `FOLLOW_UP_OPEN` | `LINKED_UPDATE` | 연결한 대화에 결과가 도착했어요 |
| `FOLLOW_UP_OPEN` | `WAITING` 만 | 기다리는 중이에요 |
| `FOLLOW_UP_OPEN` | 없음 | 챙기고 있는 할 일이에요 |
| `DELEGATION_RUNNING` | `LONG_RUNNING` | 맡긴 일이 오래 걸리고 있어요 |
| `DELEGATION_RUNNING` | 없음 | 맡긴 일이 진행 중이에요 |
| `DELEGATION_FINISHED` | 없음 | 맡긴 일이 끝났어요 |
| `PROBLEM_SURFACED` | 없음 | 에이전트가 먼저 다룰 문제로 골랐어요 |
| `PROACTIVE_REPORT_TRIGGER` | 없음 | 새 보고가 있어요 |

`signals` 가 여럿이면 표의 위쪽 줄을 쓴다. 표에 없는 조합은 그 `trigger` 의 「없음」 줄을 쓴다.
모든 `trigger` 에 「없음」 줄이 있다. 관리자 지표 표의 종류 열은 이 「없음」 줄의 문구로 `trigger` 를 그린다.

### 동작

판정 응답과 제어 API 의 계약이다. 이 응답을 그리던 「지금 볼 것」 화면은 없다(위 「주소와 화면」).

| 항목 | 단추 |
| --- | --- |
| 실패한 turn | 「대화 열기」 |
| 결과 전달 실패 | "대화 열기". 다시 전달은 그 대화의 알림 줄 아래 "결과 다시 전달"([`docs/features/agent/agent-skill/flow.md`](../../agent/agent-skill/flow.md) 의 "결과 다시 전달")이 한다 |
| 승인 대기 | 「대화에서 보기」 |
| Memory 제안 | 「기억에서 보기」 |
| 할 일 제안 | 「받아들이기」, 「거절」, 「고치기」 |
| 열린 할 일 | 「끝냄」, 「그만둠」, 「고치기」 |
| 맡긴 일 | 「작업 과정 보기」 |

원래 기록으로 가는 것은 `OPENED`, 받아들이기와 끝냄 같은 동작은 `ACTED` 사건이다. 사건을 남기지 못해도 동작은 그대로 한다.

### 사용자 제어

- **숨기기**: 그 항목에 새 변화(`stateKey` 가 바뀜)가 올 때까지 숨긴다
- **미루기**: 「내일 아침」 은 다음 날 오전 9시(`Asia/Seoul`), 「일주일 뒤」 는 7일 뒤 같은 시각이다. 부르는 쪽이 기한을 계산해 보낸다
- 제어는 원래 기록을 바꾸지 않는다. 숨긴 승인 대기도 그 대화의 승인 카드에는 그대로 있고, 웹 알림의 읽음 상태도 바뀌지 않는다
- 제어는 카드마다 따로 걸린다

### 화면(알림)

- 알림 목록 화면은 없다. 새 알림은 기본 대화에 알림 줄로 남고, 기본 대화에 같은 일이 이미 보이는 종류(승인, 넘기기, 예약 작업 결과, 사건 감지 보고)와 배포 뒤 확인 실패(`QUALITY_CHECK_FAILED`)는 줄을 적지 않는다. 규칙은 [기본 대화 하나 설계](../../chat/single-chat-ui/design.md) 의 「할 일과 알림의 새 자리(PR1)」 가 갖는다
- 알림을 누르면 가는 곳(`notificationHref`)은 대화 쪽이면 모두 기본 대화(`/`)다. 승인 알림은 `?todo=open` 을 붙여 기본 대화로 가고, 대화 흐름의 맨 위 카드로 간다. 다른 대화에서 기다리는 것은 기본 대화 맨 아래의 한 줄이다([확인할 카드는 대화 흐름에 두기](../../chat/chat-flow-only/README.md), 사용자 2026-12-03). 화면 넘기기 알림은 넘기기가 생긴 대화 번호를 붙인다(`?handoff=<대화 번호>`). 기본 대화의 넘기기면 가장 최근 넘기기 카드로 가서 그 자리에 원격 화면을 펼치고, 보관함 대화의 넘기기면 기본 대화 맨 아래의 "다른 대화에서 기다리는 것" 줄로 간다. 번호가 없는 옛 주소(`?handoff=open`)는 기본 대화의 넘기기로 본다. `/` 가 기본 대화 주소로 넘길 때 그 두 값만 옮긴다
- 사용자 단위 SSE 는 그대로 받고, 기본 대화의 맡긴 일 카드와 다른 대화에서 기다리는 것을 다시 읽는 신호로만 쓴다. 읽지 않은 수는 화면에 보이지 않는다

## 먼저 알리기와 지금 화면의 판정

사용자가 묻지 않았는데 보일 항목의 후보, 억제와 중복 규칙, 사용자 제어, 지표를 갖는다.
판정은 최상위 패키지 `attention` 이 맡고, 읽기만 하며 다른 패키지의 기록을 고치지 않는다. 고치는 동작은 카드의 단추가 각 패키지의 기존 API 로 보낸다.
**`attention` 은 다른 패키지의 `infra` 를 import 하지 않는다.** 원래 기록은 그 패키지의 `application` 에 둔 읽기 메서드로 읽는다. 저장 방식이 바뀌어도 판정을 고치지 않게 하려는 것이다.

### 후보와 trigger

판정 셋(`NOW`, `LATER`, `SUPPRESSED`)의 뜻과 기본값이 `SUPPRESSED` 인 까닭은 ADR-072 가 갖는다. 아래 표의 후보 조건을 채운 기록만 판정을 받는다.
`stateKey` 는 숨긴 항목이 다시 보이게 하는 변화다. 재료가 바뀌어야 숨긴 항목이 다시 보인다.

| `trigger` | 카드 | 원래 기록 | 후보 조건 | `NOW` 조건 | 해결된 상태 | `stateKey` 의 재료 | 확신도 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `EXECUTION_FAILED` | `failures` | 사용자가 보낸 대화 turn 의 루트 실행. 자동 turn 의 실패는 `DELIVERY_FAILED` 가 맡는다 | `FAILED` 이고 `finished_at` 이 `failure-window` 안 | 늘 | 같은 대화에 그 뒤 `SUCCEEDED` 루트 실행이 있다. 대화를 지웠다 | 그 대화의 마지막 실패 실행 번호 | `CONTROL_PLANE` |
| `DELIVERY_FAILED` | `failures` | 결과 전달 묶음 `result_delivery`([ADR-075](../../../adr/ADR-075-자동-turn-이-넘기는-결과는-전달-묶음-한-행과-마지막-시도로-남기고-사용자는-저장된-결과만-다시-전달한다.md)) | `FAILED` 이고 `updated_at` 이 `failure-window` 안. `DELIVERING` 은 시도가 도는 중이라 후보가 아니다 | 늘 | `DELIVERED`, `STOPPED`. 대화를 지웠다 | 묶음 번호와 `attempt_count`. 실패한 turn 과 합치면 그 실행 번호도 함께 | `CONTROL_PLANE` |
| `APPROVAL_PENDING` | `needs_me` | `connector_action` | `PENDING` 이고 `expires_at` 전. 요청자의 지우지 않은 대화에 속한다 | 늘 | 승인, 거절, 만료 | `status` | `CONTROL_PLANE` |
| `MEMORY_PROPOSED` | `needs_me` | 주인의 `USER` Memory | `PROPOSED` | 아니다 | 받아들임, 거절 | `revision` | `MODEL_INFERRED` |
| `MEMORY_SUPERSEDE_PROPOSED` | 없음 | 대체 제안 기능을 지워([ADR-20261202 / table-drop-steps](../../../../backend/docs/adr/ADR-20261202-table-drop-steps.md)) 후보를 내지 않는다. 이미 저장된 사건을 읽으려고 이름만 남긴다 | 없음 | 없음 | 없음 | 없음 | 없음 |
| `FOLLOW_UP_PROPOSED` | `needs_me` | `follow_up`. 제안 카드이고 `SuggestionCandidates` 가 낸다 | `PROPOSED` 이고 `expires_at` 전 | 아니다 | 받아들임, 거절, 만료 | `updated_at` | `MODEL_INFERRED` |
| `FOLLOW_UP_OPEN` | `needs_me` | `follow_up` | `OPEN` | 기한이 `due-soon` 안이거나 지났다. 또는 연결한 대화에 결과가 도착했다 | 끝냄, 그만둠 | `updated_at`, 기한 구간(없음, `DUE_SOON`, `OVERDUE`), 연결한 대화의 마지막 결과 전달 시각 | `USER_CONFIRMED` |
| `DELEGATION_RUNNING` | `delegated` | 주인의 위임 실행 | `RUNNING`. 요청자의 지우지 않은 대화에 속한다 | 시작한 지 `long-running-after` 를 넘었다 | 끝남 | `status` | `CONTROL_PLANE` |
| `DELEGATION_FINISHED` | `delegated` | 주인의 위임 실행 | 끝났고 `finished_at` 이 `delegated-window` 안. 요청자의 지우지 않은 대화에 속한다 | 아니다 | 없다 | `status` | `CONTROL_PLANE` |
| `PROACTIVE_REPORT_TRIGGER` | `reports` | 요청자의 `proactive_check` | 검사를 거친 보고가 있고 점검 대화가 지워지지 않았다 | 아니다 | 보고 열람 | `proactive_check` 번호 | `CONTROL_PLANE` |

기간과 개수 이름은 `assistant.attention` 설정이고 기본값은 `application.yml` 과 `AttentionProperties` 가 갖는다.

제안 카드는 「먼저 다룰 문제」(`PROBLEM_SURFACED`) 자리를 대신한다([ADR-20261101 / proactive-suggestion](../../../adr/ADR-20261101-proactive-suggestion.md)). 먼저 살펴보기의 제안과 대화 중 에이전트가 낸 할 일 제안이 모두 같은 `PROPOSED` 줄이다. 받아들이면 같은 줄이 `OPEN` 이 되어 `FOLLOW_UP_OPEN` 후보가 되고, 받아들임은 쓰기 승인이 아니다. `PROBLEM_SURFACED` 값은 옛 사건을 읽으려고 enum 에만 남고 후보를 내지 않는다.

**같은 대화에 실패한 turn 과 결과 전달 실패가 함께 있으면 한 항목으로 합친다.**
`trigger` 는 둘 가운데 더 최근 쪽이고, `signals` 와 `sources` 는 둘을 함께 담는다.
`stateKey` 는 둘이 함께 있으면 두 재료를 모두 담는다. 더 최근인 쪽만 바뀌어서는 `stateKey` 가 바뀌지 않아 숨긴 항목이 다시 보이지 않는다.

승인 대기와 맡긴 일은 요청자의 지우지 않은 대화에 속한 것만 후보가 된다.
대화 없이 생긴 승인 대기는 보이지 않는다. 승인 카드가 대화 안에만 있어 「대화에서 보기」 로 갈 곳이 없기 때문이다.

「사용자가 보낸 turn」 은 그 실행의 `started_at` 전에 그 대화에 저장된 메시지 가운데 `ASSISTANT` 가 아닌 가장 최근 메시지가 `USER` 라는 뜻이다.
실패한 turn 에는 답 메시지가 없을 수 있어 실행의 시작 시각으로 질문을 찾는다. 답 없는 질문의 다시 시도도 들고, 자동 turn 은 그 메시지가 `SYSTEM` 이라 빠진다.
예약 작업의 turn 도 든다. 지시를 `USER` 메시지로 저장하고, 사용자가 맡긴 일이 실패한 것이라 화면에 올린다.

「연결한 대화에 결과가 도착했다」 는 그 대화의 맡긴 일이나 승인한 동작의 결과가 할 일의 `accepted_at` 보다 뒤에 전해졌다는 뜻이다.
`SYSTEM` 메시지로 판정하지 않는다. 자동 turn 한도 안내와 승인 거절이나 만료 알림도 `SYSTEM` 메시지라 결과 도착과 구분하지 못한다.
사용자가 그 대화에서 주고받는 답은 세지 않는다. 대화하는 동안 할 일이 계속 `NOW` 가 되지 않게 하려는 것이다.
연결한 대화를 지웠으면 그 할 일은 남고 `conversationId` 는 `null` 이며 결과 도착을 보지 않는다.

`MEMORY_PROPOSED` 는 기억 메뉴의 제안 건수에 이미 센다. 지금 화면의 건수에는 세지 않는다.
`MEMORY_SUPERSEDE_PROPOSED` 는 대체 제안을 지우기 전에 저장한 사건을 읽으려고 이름만 남겼다([`docs/features/memory/memory/flow.md`](../../memory/memory/flow.md) 의 "기억의 대체").
`DELIVERY_FAILED` 는 결과 전달 묶음의 상태를 읽기만 한다. 그 상태를 저장하고 다시 전달하는 일은 `chat` 의 `ResultDeliveryRecorder` 가 갖는다.

### 억제 신호

후보 조건의 기간을 벗어난 기록은 후보를 읽을 때 빠진다. 후보가 된 뒤에는 아래를 위에서부터 보고 하나라도 맞으면 `SUPPRESSED` 다.

| 순서 | 신호 | 맞는 경우 |
| --- | --- | --- |
| 1 | 숨김 | 사용자가 같은 카드의 같은 `itemKey` 와 같은 `stateKey` 를 숨겼다 |
| 2 | 미룸 | 사용자가 같은 카드의 그 항목을 미룬 기한이 아직 지나지 않았다 |
| 3 | 해결됨 | 위 표의 「해결된 상태」 다 |
| 4 | 중복 | 같은 `itemKey` 가 앞선 카드에 이미 있다. 앞선 카드는 `CardKey` 의 선언 순서다. 같은 카드 안에 같은 열쇠가 둘 오면 먼저 온 후보만 남긴다. 제안과 할 일의 두 소스가 따로 읽는 사이에 받아들인 줄이 그렇다 |

`MODEL_INFERRED` 항목은 위에 걸리지 않아도 `NOW` 가 되지 못하고 `LATER` 다.

**원래 기록을 읽지 못한 source 는 추정하지 않는다.** 그 source 의 카드만 `status: UNAVAILABLE` 로 내고 다른 카드는 그대로 낸다.

### 왜 보였는가

항목마다 `why` 칸을 낸다. 칸의 모양은 `AttentionDtos.WhyView` 가 갖고, 아래 두 표는 그 값의 뜻이다. 화면은 이 코드를 위 「이유 문구」 로 그린다.

| `signals` 의 값 | 뜻 |
| --- | --- |
| `NOT_RETRIED` | 실패 뒤 같은 대화에서 다시 돌리지 않았다 |
| `DELIVERY_NOT_DONE` | 결과는 저장됐지만 부모 답을 만들지 못했다 |
| `EXPIRES_SOON` | 승인 기한이 `ApprovalCandidates.EXPIRES_SOON_WITHIN` 안이다 |
| `DUE_SOON`, `OVERDUE` | 할 일의 기한이 다가왔다, 지났다 |
| `LINKED_UPDATE` | 할 일에 연결한 대화에 결과가 도착했다 |
| `WAITING` | 할 일이 기다리는 중이다. 제안에도 붙는다 |
| `LONG_RUNNING` | 맡긴 일이 오래 돌고 있다 |

「출처 이름」 은 `sources[].source` 의 글이다. 아래 표가 전부다.
`EXECUTION_STATE` 와 `FOLLOW_UP` 은 [`docs/features/memory/memory/flow.md`](../../memory/memory/flow.md) "참여하는 source" 의 이름이고, 나머지는 판정에만 쓰는 이름이다.
`ref` 는 문맥 묶음의 참조와 같은 형식이다([`docs/features/memory/memory/flow.md`](../../memory/memory/flow.md) 의 "항목의 칸").

| `source` | `asOf` | 쓰는 trigger |
| --- | --- | --- |
| `EXECUTION_STATE` | 판정 시각(`readAt`) | `EXECUTION_FAILED`, `DELEGATION_RUNNING`, `DELEGATION_FINISHED` |
| `APPROVAL_REQUEST` | 승인 줄의 `created_at` | `APPROVAL_PENDING` |
| `MEMORY_PROPOSAL` | Memory 의 `updated_at` | `MEMORY_PROPOSED` |
| `FOLLOW_UP` | 할 일의 `updated_at` | `FOLLOW_UP_PROPOSED`, `FOLLOW_UP_OPEN` |
| `RESULT_DELIVERY` | 묶음의 `updated_at` | `DELIVERY_FAILED` |
| `PROACTIVE_CHECK` | 살펴보기의 `finished_at` | `PROACTIVE_REPORT_TRIGGER` |

응답에 실행의 오류 코드, 모델, 금액을 싣지 않는 까닭은 [ADR-063](../../../adr/ADR-063-관리자-전용-표시와-동작은-관리자-영역에만-두고-일반-경로의-응답은-서버가-역할에-따라-줄인다.md) 이 갖는다.

### 카드의 단추와 승인 경계

먼저 알리기는 보이기만 한다. 단추는 이미 있는 경로로 보내고, 사용자가 누를 때만 돈다.

- 실패한 turn과 결과 전달 실패는 `/chat/{대화 공개 식별자}` 로 간다. 다시 보낼지는 사람이 대화에서 정하고, 결과 전달 실패의 응답에서 묶음 번호는 빠진다
- 승인 대기는 그 대화의 승인 카드로 가고, 승인과 거절은 기존 플러그인 승인 경로다. Memory 제안은 `/memory`, 맡긴 일은 `/executions/{번호}`, 할 일은 아래 「API(할 일)」 로 간다

### API(먼저 알리기와 지금 화면의 판정)

경로와 본문, 응답 칸은 `AttentionController`, `AttentionAdminController`, `AttentionDtos`, `AttentionAdminDtos` 가 갖는다.
모두 웹 JWT 로 부르고 요청자 자기 것만 읽고 쓴다. `GET /api/v1/attention` 만 응답에 실린 `NOW` 와 `LATER` 항목마다 `SHOWN` 사건을 한 번 남기고, `summary` 는 사건을 남기지 않는다.

`itemKey` 에 `:` 와 UUID 가 들어 있어 경로 대신 본문으로 받는다.
**제어 사건을 남기지 못하면 숨기기, 미루기, 되돌리기도 실패한다.** 현재 숨김과 미루기를 그 사건에서 구하므로, 사건 없이 성공한 응답은 사용자가 숨긴 항목을 다시 보이게 한다.
**제어는 카드마다 따로 둔다.** 한 카드에서 숨긴 것이 다른 카드의 제어를 덮어쓰지 않는다.
`hide`, `snooze`, `restore`, `events` 는 같은 요청을 다시 보내도 같은 성공 응답이다.
`hide`, `snooze`, `restore` 는 선택 칸 `requestKey`(1자부터 100자)를 받는다. 같은 사용자의 같은 동작, 카드, 항목, `requestKey` 는 사건 하나로 합친다. 키가 없으면 지금 마지막 제어가 이미 같은 결과(같은 상태로 숨김, 같은 기한으로 미룸, 이미 복원)일 때만 사건을 더하지 않는다.

| 상황 | 응답 |
| --- | --- |
| `itemKey` 나 `stateKey` 가 비었거나 칸 길이를 넘는다 | 후보를 읽기 전에 400 |
| `hide`, `snooze` 의 `itemKey` 가 지금 요청자의 후보에 없다 | 404. 남의 항목과 없는 항목을 같은 응답으로 숨긴다 |
| 카드의 출처를 모두 읽지 못했다 | 그 카드의 후보가 비어 `hide` 와 `snooze` 도 404 |
| 여러 출처 가운데 일부만 실패해 카드가 `UNAVAILABLE` 이다 | 읽은 출처의 후보는 받는다 |
| `events` 의 항목이 지금 후보에 없지만 같은 `itemKey` 와 `stateKey` 의 `SHOWN` 사건이 있다 | 받는다. 받아들이기와 끝냄이 성공하면 항목이 후보에서 빠지므로, 그 뒤의 `ACTED` 를 잃지 않게 하려는 것이다 |
| `restore` 할 것이 없다 | 성공 |

**숨기기와 미루기를 읽지 못하면 두 `GET` 이 통째로 실패한다.** 반응 기록의 마지막 제어 사건을 읽지 못한 채 판정하면 숨긴 항목이 다시 보이기 때문이다. 출처 하나를 읽지 못했을 때 그 카드만 `UNAVAILABLE` 로 내는 것과 다르다.

**건수는 서버가 한 가지로 센다.** 카드의 `nowCount` 는 그 카드에서 `NOW` 인 항목 수이고 상한으로 자르기 전에 센다. 응답 맨 위와 `summary` 의 `nowCount` 는 카드 `nowCount` 의 합이다.
상한 때문에 보이지 않는 `NOW` 항목은 `moreCount` 에 함께 든다.

`title` 은 대화 제목이나 할 일 제목이나 승인 줄의 동작 이름이다. 제안이면 모델이 쓴 제안 제목이다. 화면은 평문으로 그린다(ADR-009).
항목 종류에 따라 `execution`, `followUp`, `report`, `actionId` 중 해당하는 필드를 더 채운다. 화면이 `itemKey` 를 잘라 식별자를 얻지 않게 하려는 것이다.

### 저장

표의 칸과 유일 제약은 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 「decision_feedback_event」 가 갖는다. 노출, 열기, 동작, 숨김, 미루기, 복원을 모두 이 표의 사건으로 남긴다([ADR-20261101 / proactive-suggestion](../../../adr/ADR-20261101-proactive-suggestion.md) 의 순서 5).

| 사건 | 종류 | 쓰기 계약 | 열쇠 |
| --- | --- | --- | --- |
| 응답에 실림 | `SHOWN` | 관측용. 줄마다 새 트랜잭션이고 실패해도 응답을 낸다 | `shown:<해시>` |
| 열기, 단추 동작 | `OPENED`, `ACTED` | 관측용 | `opened:<해시>`, `acted:<해시>` |
| 숨김 | `DISMISSED`, 까닭 `ATTENTION_HIDE` | **필수.** 부르는 쪽의 짧은 트랜잭션에서 저장하고 실패하면 요청도 실패한다 | `control:<해시>`(요청 키가 있을 때) |
| 미루기 | `POSTPONED`, 까닭 `ATTENTION_SNOOZE` | 필수 | 위와 같다 |
| 복원 | `RESTORED`, 까닭 `ATTENTION_RESTORE` | 필수 | 위와 같다 |

- 제안 항목(할 일과 제안, Memory, 승인 줄. 옛 사건에는 먼저 다룰 문제도 있다)의 숨김과 미루기는 그 제안의 열쇠와 종류로 남기고 제안한 대화와 실행을 채운다. 대화를 지우면 그 제안의 사건과 함께 지워진다. 그 밖의 항목(실패한 대화, 맡긴 일, 보고, 최근 대화)과 노출, 열기, 복원은 `ATTENTION_ITEM` 이다
- 제어 사건에는 `card_key` 가 있다. 숨김은 숨긴 상태의 지문을 `subject_version` 에, 미루기는 끝나는 시각을 `until_at` 에 둔다. 미루기의 `subject_version` 은 그때 후보의 상태다
- **현재 제어는 카드와 항목마다 마지막 제어 사건(`DISMISSED`, `POSTPONED`, `RESTORED`)이다.** `(user_id, card_key, subject_key, id)` 색인으로 읽고, 가장 큰 `id` 를 마지막으로 본다. `RESTORED` 가 마지막이면 제어가 없다
- 노출, 열기, 동작의 `reason_code` 는 `<계기>@<판정>` 이다. 같은 항목, 상태, 판정, 종류는 `event_key` 로 한 줄이 된다
- 동시에 같은 요청 키가 오면 유일 제약이 한쪽을 거절하고, 그 키의 사건이 이미 있으면 성공으로 본다. 사용자 줄을 잠그지는 않는다. 사건 순서가 `id` 라 마지막 사건이 하나로 정해지고, 어느 요청이 먼저 들어가도 현재 제어는 마지막 사건과 같다
- **마지막 제어 사건은 보관 기간이 지나도 지우지 않는다.** `DecisionFeedbackCleaner` 가 제안 단위로 지울 때 카드마다 항목마다 마지막 숨김과 기한이 안 지난 미루기를 남긴다. 복원과 만료된 미루기는 지운다. 대화에 묶인 제안은 대화를 지울 때 함께 지운다. 그 밖의 항목은 원래 기록을 지워도 제어가 남는다. 열쇠가 가리키는 기록이 없으면 판정 후보가 되지 않아 보이지 않는다
- 노출, 열기, 동작 사건은 `AttentionEventCleaner` 가 `event-retention` 이 지난 것을 하루 한 번 지운다

옛 `attention_control` 과 `attention_event` 테이블은 지웠다.

**옛 표의 값은 지우기 전에 마이그레이션이 한 번 복사했다.** 옛 현재값 한 줄은 처음 제어 사건 하나가 된다(`event_key` 는 `legacy:attention_control:<번호>`). 숨김은 상태 지문을, 미루기는 기한을 그대로 옮겨 이관 전에 숨기거나 미룬 항목이 이관 뒤에도 같은 상태로 숨고 미뤄지며 그 시각에 풀린다. 노출, 열기, 동작 사건도 `legacy:attention_event:<번호>` 로 옮긴다. 옛 숨김과 미루기 사건, 판정(`attention` 컬럼), 신선도는 옮기지 않는다. 판정이 없는 옮긴 노출은 `NOW` 로 보인 항목에 들지 않아 이관 전 구간의 `NOW` 헛보임은 비어 있다.

### 지표(먼저 알리기와 지금 화면의 판정)

#160 의 알림 피로와 #161 의 UX 지표를 반응 기록의 지금 화면 사건(노출, 열기, 동작, 카드가 있는 숨김과 미루기)으로 센다.
`GET /api/v1/admin/attention/metrics` 는 비율을 내지 않고 아래 계산의 분자와 분모를 센 수로 낸다.

| 지표 | 계산 |
| --- | --- |
| 숨김 비율 | `HIDDEN` 이 있는 항목 수 ÷ `SHOWN` 항목 수 |
| 미루기 비율 | `SNOOZED` ÷ `SHOWN` |
| 행동 비율 | `OPENED` 나 `ACTED` 가 있는 항목 ÷ `SHOWN` |
| `NOW` 의 헛보임 | `NOW` 로 보였다가 행동 없이 숨긴 항목 ÷ `NOW` 로 보인 항목. false positive 의 대리값이다 |
| 첫 행동까지 시간 | 같은 항목의 첫 `SHOWN` 에서 첫 `OPENED` 나 `ACTED` 까지의 중앙값 |
| 오래된 항목 비율 | `SHOWN` 때 출처의 신선도가 `STALE` 이던 항목 ÷ `SHOWN` |

**항목 하나는 `(사용자, itemKey, stateKey)` 다.** 기간 안에 `SHOWN` 이 있는 항목만 세고, 그 항목의 `trigger` 는 기간 안의 첫 `SHOWN` 의 것이다.
지금의 후보는 모두 판정할 때 읽은 기록이라 신선도가 늘 `FRESH` 다. 오래된 항목 비율은 결과 source 가 후보에 들어오기 전까지 0 이다.

**아직 재지 않는 것**: 지금 화면을 본 뒤 같은 것을 찾으려고 대화나 검색으로 돌아간 비율이다. 화면 사이의 이동을 기록하는 길이 없다.
첫 반응 시간은 [`docs/features/admin/model-usage/flow.md`](../../admin/model-usage/flow.md) 의 "첫 반응 시간" 이 갖는다.

## 할 일

에이전트가 제안하고 사람이 받아들인 할 일의 상태, MCP 도구, 제안 억제 규칙, API 를 갖는다.

### 상태

에이전트가 제안하면 `PROPOSED` 이고, 사람이 받아들이면 `OPEN`, 거절하면 `REJECTED` 다. 사람이 직접 더하면 바로 `OPEN` 이다.
`OPEN` 은 끝냄으로 `DONE`, 그만둠으로 `DROPPED` 가 된다. 전이는 모두 사람이 하고, 상태의 뜻은 `FollowUpStatus` 가 갖는다.
끝냄과 그만둠으로 닫은 할 일은 "할 일" 화면의 완료한 일이 사용자와 닫은 시각(`closed_at`)으로 읽는다.
`PROPOSED` 와 `OPEN` 은 제목, 기한, 기다리는 중을 고칠 수 있다. 끝난 세 상태는 고치지 못한다. 허용하지 않는 전이는 409 다.
메인 내비게이션 "할 일" 보드([작업 트리](../../agent/work-tree/flow.md#보드))의 대기 열 머리에 있는 "할 일 더하기" 는 "고치기" 와 같은 창을 연다. 대화를 고르지 않고 더한다. 기한은 `Asia/Seoul` 의 날짜와 시각으로 넣고, 읽을 수 없으면 저장하지 않는다. "고치기" 에서 기한을 비우면 기한을 지운다.

### 제안 도구

Control Plane MCP 서버가 `follow_up_propose` 를 둔다. 먼저 살펴보기 트리에서도 이 도구를 받는다([ADR-085](../../../adr/ADR-085-매일-깨우기는-기존-예약-작업-기능을-다시-쓰고-다섯-항목으로-된-보고를-지금-화면에-보인다.md)).
**사용자가 직접 시킨 할 일만 바로 챙기는 `OPEN` 으로 만들고, 그 밖에는 `PROPOSED` 만 만든다**([ADR-20261120 / agent-service-writes](../../../../backend/docs/adr/ADR-20261120-agent-service-writes.md)). 바로 만드는 것은 모델이 `requested` 를 주었고, 사람이 보낸 메시지의 실행(그 대화가 바깥 글을 읽지 않음)이거나 예약 작업의 실행일 때다. 스스로 판단한 할 일, 먼저 살펴보기와 맡긴 실행, 바깥 글을 읽은 대화의 할 일은 관리자의 쓰기 도구 허용 설정과 관계없이 제안이다.
챙기는 할 일을 읽는 `follow_up_list` 와 끝내는 `follow_up_done` 도 같은 서버에 있다. 끝내기는 바로 만드는 조건과 같은 실행에서만 상태를 바꾼다. 바깥 글을 읽은 대화에서 사람이 끝내 달라고 하면 `follow_up_done` 은 할 일을 바꾸지 않고 답 아래에 확인 카드를 만들고, 사람이 카드에서 누른 요청만 할 일을 끝낸다([확인 카드 흐름](../follow-up-confirm-card/flow.md)).
판정 자리는 [`docs/features/platform/mcp/flow.md`](../../platform/mcp/flow.md) 의 "Control Plane MCP" 가, 실행 출처의 판정과 대상 찾기는 [서비스 개념 설계](../../agent/service-concepts/design.md) 의 "PR3 할 일과 기억 도구" 가, 도구 정의와 결과 글은 `McpToolCatalog`, `McpFollowUpTools`, `McpToolService.proposeFollowUp` 이, `due_at` 형식은 `FollowUpDueAt` 이 갖는다.

- **주인과 대화는 호출의 origin 실행에서 정한다.** `McpCallerResolver` 가 찾은 origin 실행의 `user_id` 가 주인이고 `conversation_id` 가 대화다. 인자로 받지 않는다. 대화가 없는 실행에서 부르면 거절한다
- **fos-ctx 가 이 도구를 서명 필수로 안다.** `hermes/plugins/fos-ctx/hooks.py` 의 `REQUIRED_TOOLS` 에 넣는다
- **실행 사건에 할 일 도구(제안, 목록, 끝내기)의 인자와 결과 원문을 남기지 않는다.** `HermesRunEventStream` 이 시작 사건과 끝 사건의 `detail` 을 비운다. 끝내기 도구가 성공하면 서버가 정한 완료 또는 확인 상태만 끝 사건에 남긴다. 제목과 결과 원문은 관리자가 읽을 수 없다
- 값이 틀린 인자에는 `isError` 와 무엇이 틀렸는지 한 줄로 답한다. 모델이 고쳐 다시 부를 수 있게 하려는 것이다

### 제안 억제

기간과 상한의 값은 `FollowUpService` 의 상수가 갖는다.

| 규칙 | 판정 |
| --- | --- |
| 같은 사용자의 `PROPOSED` 나 `OPEN` 에 같은 `title_key` 가 있다 | 새 줄을 만들지 않는다 |
| 같은 대화에서 `REJECTED_COOLDOWN` 안에 `REJECTED` 된 같은 `title_key` 가 있다 | 거절한다 |
| 같은 대화의 `PROPOSED` 가 `MAX_OPEN_PROPOSALS_PER_CONVERSATION` 에 닿았다 | 거절한다. 점검 대화는 `CHECK_PROPOSAL_WINDOW` 안에 만든 제안만 센다 |
| 한 실행이 `MAX_PROPOSALS_PER_EXECUTION` 만큼 이미 제안했다 | 거절한다 |

바로 챙기는 줄은 위 표의 억제 규칙을 쓰지 않는다. 같은 제목의 제안이 있으면 받아들이고, 한 실행의 상한은 `FollowUpAgentRequests` 가 따로 갖는다.

「한 실행」 은 호출의 origin 실행이다. 그 실행이 부른 하위 에이전트의 호출도 함께 센다.
두 상한은 세는 것과 저장하는 것 사이에 잠금을 두지 않는다. 같은 대화에서 나란히 제안하면 상한을 한두 개 넘을 수 있다.
같은 제안이 동시에 두 번 오면 `(user_id, title_key, open_marker)` 유일 제약이 하나만 남긴다([`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 「follow_up」).
점검 대화에서 창을 넘긴 제안은 상한에서만 빠지고 줄은 그대로 남아 「내 차례」 에서 받아들이거나 거절한다.

### API(할 일)

경로와 요청, 응답 칸은 `FollowUpController` 와 `FollowUpDtos` 가 갖는다.
웹 JWT 로 부르고 주인만 읽고 쓴다. 남의 할 일과 없는 할 일은 같은 404 로 답한다.

- **직접 더할 때 같은 `title_key` 의 열린 줄이 있으면 새 줄을 만들지 않는다.** 그 줄이 `PROPOSED` 면 사람이 받아들인 것으로 보고 `OPEN` 으로 바꿔 돌려주고, `OPEN` 이면 그대로 돌려준다
- 직접 더할 때 고른 대화는 요청자의 지우지 않은 대화여야 한다. 아니면 404 다
- 고칠 때 본문에 없는 칸은 그대로 둔다. 기한만 `null` 로 보내 지울 수 있다
- 바꾼 제목의 `title_key` 가 같은 사용자의 다른 열린 할 일과 같으면 409 다
- 기본 대화는 `GET /api/v1/chat/conversations/{id}/follow-ups` 로 그 사용자의 열린 할 일과 제안을 읽는다. 기본 대화의 답이 낸 줄에는 그 답의 루트 실행 번호를 붙인다. 기본 대화가 아닌 대화를 물으면 빈 목록이다. 경로는 `ConversationFollowUpController` 가, 화면의 자리는 [기본 대화 하나 설계](../../chat/single-chat-ui/design.md) 의 「할 일과 알림의 새 자리(PR1)」 가 갖는다

**제목을 로그, 실행 사건, 알림 줄에 남기지 않는다.** 제목은 모델이 쓴 글일 수 있어 화면은 평문으로 그린다(ADR-009).
할 일을 대화의 `instructions` 에 싣지 않고([`docs/features/memory/memory/README.md`](../../memory/memory/README.md)), 할 일에서 Hermes 실행이나 플러그인 호출을 시작하지 않는다.

## 알림

사용자에게 대화 밖에서 알리는 일이다. 칸은 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 가, 보관 기간과 SSE 간격은 `NotificationProperties` 가 갖는다.

### 알림 종류

종류의 값은 `NotificationKind` 가, 누르면 갈 곳의 값은 `NotificationTargetType` 이 갖는다. 제목과 본문 글은 그 알림을 만드는 클래스가 갖는다.

| 원인 | 받는 사람 | 누르면 |
| --- | --- | --- |
| 플러그인 호출이 새 승인 줄을 만들었거나, 그 줄이 승인 기한 안에 답을 받지 못해 만료됐다 | 승인 줄의 주인 | 그 요청이 나온 대화 |
| 정의 어긋남 점검이 다시 맞춘 바인딩에 관리자가 할 일이 남았다. 한 주기에 그룹마다 한 건이다 | 연결 주인 그룹의 차단되지 않은 관리자들 | 관리자 「연결 반영 확인」(`/admin/connections`) |
| 예약 작업의 발화가 끝났다 | 작업 주인 | [예약 작업](../schedule/flow.md) 의 "알림(예약 작업)" 이 갖는다 |
| 사건 감지가 연 살펴보기가 알릴 항목을 골랐다. 조용한 시간에 미룬 것은 끝난 뒤 한 건으로 묶는다 | 그 바인딩의 연결 주인 | 그 점검 대화. 언제 만들고 무엇을 싣는지는 [먼저 살펴보기](../proactive/flow.md) 의 "사건 감지" 가 갖는다 |
| 사건 감지의 목록 조회가 연결 문제로 정한 횟수만큼 연달아 실패했다 | 그 바인딩의 연결 주인 | 외부 서비스 연결(`/connections`). 목록이라 공개 식별자가 없다 |
| 단추로 만든 연결의 갱신을 서비스가 거절했다. 같은 끊김에 한 건이고 다시 연결하거나 해제하면 읽음이 된다 | 그 연결의 주인 | 외부 서비스 연결(`/connections`). 끊김의 판정은 [플러그인 OAuth 연결 설계](../../connectors/connector-oauth/design.md) 의 「끊김과 알림」 이 갖는다 |
| 서비스가 OAuth 앱 자격을 거절했다. 같은 앱의 읽지 않은 알림이 있으면 더 만들지 않고, 관리자가 그 앱 설정을 저장하면 읽음이 된다 | 연결 주인 그룹의 차단되지 않은 관리자들 | 관리자 「서버 비밀값」. 목록이라 공개 식별자가 없다 |
| 관리자가 웹 푸시 VAPID 키를 새로 만들어 이 사용자의 등록 기기가 모두 해제됐다. 기기가 있던 사용자마다 한 건이고 푸시로는 보내지 않는다(`PUSH_DEVICES_RESET`) | 기기가 해제된 사용자 | 설정의 「알림」(`/settings/notifications`). 목록이라 공개 식별자가 없다. 서버 비밀값 스펙 REQ6 |
| Control Plane 이 기본 비서에 스스로 켜려던 기본 도구("그림 만들기")를 켜지 못했다. 에이전트와 까닭마다 한 건이고 켜지면 읽음이 된다 | 비서 주인 그룹의 차단되지 않은 관리자들 | 갈 곳이 없다. 본문에 사용자와 까닭이 있다([비서가 만든 이미지](../../chat/generated-image/flow.md) 의 "기본 비서에 켜기") |
| 배포 뒤 확인(품질 묶음 평가)에서 통과하지 못한 기능이 있다(`QUALITY_CHECK_FAILED`). 본문은 실패한 기능 이름만 담는다 | 그 그룹의 차단되지 않은 관리자들 | 관리자 「품질」. 목록이라 공개 식별자가 없다 |
| 아침 브리핑이 기본 대화에 답을 남겼다(`MORNING_BRIEFING`). 본문은 모델이 답 끝에 쓴 요약 한 줄이고 없으면 정한 글이다. 받는 사람의 조용한 시간에 끝났으면 끝 시각에 낸다 | 브리핑 주인 | 기본 대화. 언제 만드는지는 [먼저 살펴보기](../proactive/flow.md) 의 "아침 브리핑" 이 갖는다 |
| 플러그인이나 화면 조작이 사람이 해야 하는 화면에서 멈춰 넘기기를 열었다(`HANDOFF_REQUESTED`). 대화 밖에서 돈 실행이면 알리지 않는다. 저장한 로그인으로 다시 로그인하는 로그인 넘기기는 다시 로그인이 끝나지 않았을 때만 낸다 | 그 실행의 주인 | 그 대화 |
| 맡은 에이전트가 일 카드에 질문을 올렸다(`DELEGATED_QUESTION`). 제목은 그 에이전트 이름, 본문은 첫 질문의 `header` 다. 답하거나 그 줄이 끝나면 읽음이 되고, 대화에 알림 줄로는 남기지 않는다 | 그 실행의 주인 | 그 대화. [맡은 에이전트의 질문 카드 설계](../../agent/delegated-ask/design.md) 의 "알림" |
| 저장한 로그인을 꺼내려는 것을 막았다(`SAVED_LOGIN_BLOCKED`). 사용자와 사이트마다 읽지 않은 알림이 있으면 더 만들지 않는다 | 저장한 로그인의 주인 | "외부 서비스 연결"(`/connections`). 목록이라 공개 식별자가 없다. [대화 안 로그인 설계](../../browser/in-chat-login/design.md) 의 "PR3 꺼내기 전 확인" |
| 배포가 끊길 일이 없다는 답을 받은 뒤 15분 안에 받지 않기를 풀지 않아 서버가 풀었다(`DEPLOY_NOT_RELEASED`) | 모든 그룹의 차단되지 않은 관리자들 | 없음. 볼 화면이 없다. [무중단 배포 설계](../../platform/zero-downtime-deploy/design.md) |
| 개인 구독 토큰이 인증 실패로 거절돼 "다시 넣어 주세요" 가 됐다(`SUBSCRIPTION_TOKEN_REJECTED`). 다시 넣기 전까지 하나다 | 토큰 주인 | 설정 "AI 구독"(`/settings/ai-subscription`). 목록이라 공개 식별자가 없다. [Claude 구독 설계](../../admin/claude-subscription/design.md) 의 "실패 분류" |
| 개인 구독 토큰이 곧 끝난다(`SUBSCRIPTION_TOKEN_EXPIRING`). 넣은 날마다 하나다 | 토큰 주인 | 설정 "AI 구독". [Claude 구독 설계](../../admin/claude-subscription/design.md) 의 "토큰 보관" |
| 사람이 없는 실행이 셸 계열을 썼다(`SHELL_USED`). 2026-12-11 부터 만들지 않는다. 셸 사용은 실행 기록에만 남는다([스펙](spec.md) DECISION25). 그 전에 만든 줄은 그대로 보인다 | 그 실행의 주인 | 그 실행 기록 |
| 개인 구독 provider 를 부르지 못했고 다시 쓰기로 고쳐지지 않았다(`SUBSCRIPTION_UNAVAILABLE`). 읽지 않은 것이 있으면 더하지 않는다 | 토큰 주인 그룹의 관리자들 | 관리자 "모델"(`/admin/models`). [Claude 구독 설계](../../admin/claude-subscription/design.md) 의 "실패 분류" |

승인 알림의 본문은 승인 카드와 대화의 알림 줄이 쓰는 도구 제목과 같다. 도구의 원래 이름은 내부 값이라 쓰지 않는다.
제목과 본문은 칸 길이를 넘으면 잘라 저장한다. 선언의 도구 제목에는 길이 상한이 없기 때문이다.

**알림을 만들지 않는 경우가 있다.**

- 대화가 없는 실행이 만든 승인 줄과, 대화가 지워졌거나 찾지 못한 승인 줄. 승인 카드가 뜰 곳이 없어 눌러도 갈 곳이 없다
- 같은 실행이 같은 도구를 같은 인자로 다시 불러 앞선 승인 줄을 돌려받을 때. 새 승인 줄이 생길 때만 만든다

**승인 요청 알림은 줄이 끝나면 읽음이 된다.** 승인 줄이 승인, 거절, 만료, 실행 결과로 `PENDING` 을 벗어나면 줄을 커밋한 뒤 `ConnectorActionListener` 가 새 트랜잭션에서 그 줄의 알림을 읽음으로 바꾼다. 승인 종류(플러그인 호출, 원고 저장, 금융)가 모두 같은 사건을 거치므로 경로마다 따로 부르지 않는다. 이 변경 전에 남은 알림은 원인 칸이 비어 있어, 기다리는 줄이 없는 대화를 가리키는 것을 마이그레이션이 한 번 읽음으로 바꾼다. 배포 때 그 대화에 기다리는 줄이 남아 있던 옛 알림은 원인 칸이 비어 줄이 끝나도 읽음이 되지 않는다. 사용자가 눌러 읽을 때까지 읽지 않음으로 남는다.

**알림과 그 원인은 한 트랜잭션이다.** 승인 줄의 저장과 만료 트랜잭션 안에서 알림을 만든다.
그 트랜잭션이 끝난 뒤에 사용자 단위 SSE 로 알린다. 화면이 사건을 받고 다시 읽을 때 줄이 있어야 한다.
정의 어긋남 점검의 알림만 원인과 한 트랜잭션이 아니다. 점검은 바인딩마다 커밋하고 한 주기의 끝에 알림을 따로 만든다. 알림을 만들지 못해도 다시 맞춘 바인딩은 관리자 목록에 보인다. 점검과 문구는 [플러그인 연결](../../connectors/connector/flow.md) 이 갖는다.

아직 만들지 않은 종류는 [`docs/prd.md`](../../../prd.md) 의 「아직 만들지 않은 것」 이 갖는다.

#### 갈리는 지점(알림)

| 상황 | 처리 |
| --- | --- |
| 화면이 하나도 열려 있지 않다 | 사건은 받는 쪽이 없어 버린다. 줄은 남아 다음에 화면을 열면 읽지 않은 수로 보인다 |
| 같은 사용자에게 두 알림이 동시에 커밋된다 | 사건의 읽지 않은 수는 커밋 뒤에 새로 센 값이다. 두 사건이 보내지는 차례는 정해져 있지 않아 먼저 센 작은 수가 늦게 도착할 수 있다. 어긋나면 다음 사건이나 다시 연결할 때 맞는다 |
| 같은 사용자가 창을 여럿 열었다 | 창마다 구독이 하나이고 모든 창이 같은 사건을 받는다. 한 창에서 읽으면 다른 창의 수도 줄어든다 |
| SSE 가 끊겼다 | 화면이 잠시 뒤 읽지 않은 수를 다시 읽고 SSE 를 다시 연 뒤 수를 한 번 더 읽는다. 먼저 읽어야 늦게 온 읽기 응답이 새 사건의 수를 덮어쓰지 않고, 연결 뒤 다시 읽어야 그 사이에 커밋된 알림을 놓치지 않는다. 연결 뒤의 읽기 중에 사건이 오면 그 늦은 응답은 버린다. 끊긴 동안의 사건은 다시 보내지 않는다 |
| 웹 푸시 서비스가 실패한다 | 404·410 은 그 기기를 지운다. 429·5xx·연결 실패는 정한 횟수만 다시 보낸 뒤 버린다. 알림은 그대로 남아 웹에서 보인다 |
| 알림 저장이 실패한다 | 원인의 저장(승인 줄, 만료)도 되돌린다. 승인 줄은 hook 의 다음 호출에서, 만료는 다음 만료 정리에서 다시 시도된다 |
| 이미 읽은 알림을 다시 읽음으로 표시한다 | 바꾸지 않고 그 줄을 돌려준다. 오류가 아니다 |
| 남의 알림이나 없는 알림을 읽음으로 표시한다 | 같은 404 `NOTIFICATION_NOT_FOUND` 다 |
| 누른 알림의 대화를 지웠다 | 그 대화 화면이 없는 대화를 보이는 방식 그대로다. 알림은 읽음이 된다 |
| 대화 화면에서 승인하거나 거절했다, 승인 기한이 지났다, 실행이 끝났다 | 그 줄이 만든 `APPROVAL_REQUESTED` 알림을 읽음으로 바꾸고 `read` 사건을 보낸다. 알림은 그 알림을 만든 승인 줄의 공개 식별자(`source_public_id`)로 특정하므로, 같은 대화의 다른 기다리는 줄이나 처리하는 동안 새로 생긴 줄의 알림은 읽지 않음으로 남는다. 대화가 지워졌어도 읽음이 된다. 만료 알림(`APPROVAL_EXPIRED`)은 알려 주는 글이라 그대로 둔다 |
| 읽음으로 바꾸다 실패했다 | 줄의 승인, 거절, 만료는 이미 커밋돼 있으므로 로그만 남긴다. 알림은 사용자가 눌러 읽을 때까지 읽지 않음으로 남는다 |
| 승인 요청 알림을 눌렀는데 이미 승인했거나 만료됐다 | 대화의 승인 카드 자리가 지금 상태를 보인다 |
| 로그인이 풀린 기기에서 푸시를 눌렀다 | `/n/<id>` 가 로그인 화면으로 보내고, 로그인하면 같은 주소로 돌아와 읽음과 넘김을 한다. 다른 사용자로 로그인하면 남의 알림이라 404 이고 기본 대화가 열린다 |

### 웹 푸시

알림이 생기면 그 사용자가 등록한 브라우저 기기(휴대폰 홈 화면 앱, PC 브라우저)로도 같은 제목과 본문을 웹 푸시로 보낸다. 요구와 결정은 [웹 푸시 스펙](spec.md), 구조는 [설계](design.md), 선택 이유는 [ADR-20261120 / web-push](../../../adr/ADR-20261120-web-push.md) 가 갖는다.

- 기기는 `app_user.push_devices` 에 있고 경로는 `PushController` 가 갖는다. 등록 주소는 허용한 푸시 서비스의 `https` 주소만 받는다
- 같은 브라우저를 다른 사용자가 등록하면 그 기기는 마지막 사용자에게로 옮겨진다. 관리자가 접근을 끄면 그 사용자의 기기를 모두 지운다
- 서버에 VAPID 키가 없으면 등록을 409 `PUSH_NOT_CONFIGURED` 로 거절한다
- 키와 연락처는 서버 비밀값 `vapid` 에서 읽는다. 관리자가 화면에서 새로 만들거나 지우면 재기동 없이 바뀌고, 그때 모든 사용자의 등록 기기를 비운다. 등록 요청의 `publicKey` 가 지금 공개 키와 다르면 409 `PUSH_KEY_CHANGED` 로 거절한다([서버 비밀값 스펙](../../platform/secret-store/spec.md) 의 REQ6, REQ7)
- 보내기는 알림을 저장한 트랜잭션이 커밋된 뒤 `PushDispatcher` 가 가상 스레드에서 한다. 알림을 만든 일은 기다리지 않고, 되돌아간 트랜잭션은 보내지 않는다. 서버에 키가 없으면 건너뛴다
- 푸시 글은 제목, 본문, 여는 주소 `/n/<알림 공개 식별자>` 다. 보낼 때 주소 정책을 다시 보고, 같은 기기가 다른 사용자에게도 있으면 보내지 않는다
- 사용자는 설정의 「알림」(`/settings/notifications`)에서 기기마다 「이 기기에서 알림 받기」 로 등록한다. 「이 기기」 는 브라우저 구독 주소의 해시가 서버 목록에 있는지로 정하고, 서버에서 지운 기기는 구독이 남아도 다시 등록하지 않는다. 아이폰과 iPad 의 브라우저 탭에서는 홈 화면에 추가하는 안내를 보인다
- 서비스 워커(`web/public/sw.js`)가 받은 글을 그대로 시스템 알림으로 띄운다. 앱을 보고 있어도 띄운다. 누르면 열린 창을 앞으로 가져와 여는 주소로 옮기고, 창이 없으면 새로 연다
- 여는 주소 `/n/<id>` 는 그 알림을 읽음으로 바꾸고 웹 알림을 누른 것과 같은 곳으로 넘긴다. 갈 곳이 없거나 읽지 못하면 기본 대화(`/`)다. 로그인이 풀렸으면 `/signin?next=` 로 보내 로그인 뒤 같은 주소로 돌아온다. 다른 화면의 로그인 이동은 바꾸지 않는다
- 로그아웃 전에 웹이 이 브라우저의 기기를 서버 목록에서 빼고 구독을 끊는다. 2초 안에서만 기다리고 실패해도 로그아웃한다
- 사용자마다 조용한 시간이 하나 있다. 처음 값은 켜짐, 서비스 시간대의 22:00~07:00 이다. 그 시간에는 승인, 질문, 관리자 알림까지 기기로 보내지 않고 목록에만 남기며 나중에도 보내지 않는다. 브리핑, 브리핑이 맡긴 일의 질문, 새 항목, 연결 끊김만 끝난 뒤에 보낸다. 규칙은 [설계](design.md) 의 "조용한 시간" 이 갖는다
- 설정의 "알림" 맨 아래에서 조용한 시간을 켜고 끄고 시작과 끝을 바꾼다. "저장" 을 눌러야 바뀌고 `GET`, `PUT /api/v1/push/settings` 로 읽고 쓴다
  - 기기 목록과 따로 읽는다. 이 브라우저가 푸시를 받지 못해도 다른 기기에 걸리는 조용한 시간은 정할 수 있다
  - 고른 값대로면 알림이 언제 오는지 저장 전에 문장으로 보인다. 켜 둔 아침 브리핑의 시각이 조용한 시간에 들면 브리핑 알림이 오는 시각을 알린다
  - 설정의 "아침 브리핑" 도 저장된 끝 시각으로 브리핑 알림이 오는 시각을 알린다. 꺼 두었거나 읽지 못하면 그 문장을 보이지 않는다
  - 끄면 시각 칸이 잠기고 정한 시각은 남는다. 켠 채 시작과 끝이 같으면 요청하지 않고 단추를 잠근다
  - 저장에 실패하면 고른 시각을 칸에 두고 알린다. 서버는 전에 저장한 시각을 계속 쓴다
- 알림 묶음별 끄기, 기기 이름 고치기와 지우기는 아직 없다(스펙의 PR2)

### API(알림)

로그인한 사용자 자신의 알림만 다룬다. 요청 본문이 받는 사람을 정하지 못한다.
경로와 응답 칸은 `NotificationController` 와 `NotificationDtos` 가, SSE 사건의 종류와 칸은 `NotificationEvent` 가 갖는다.

**사건은 본문을 싣지 않는다.** 다시 읽으라는 신호와 읽지 않은 수만 싣는다.
화면은 사건을 받으면 기본 대화의 맡긴 일 카드와 다른 대화에서 기다리는 것을 다시 읽는다.
