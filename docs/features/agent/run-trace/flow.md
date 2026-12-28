# 실행 추적의 흐름

Control Plane 의 도구 호출 판정이 막은 호출이 그 실행의 작업 과정에 줄로 남을 때까지와, 모델 호출이 관리자 실행 상세에 보일 때까지의 흐름이다.

대조: 2026-12-07 (main baca18d7a). "모델 호출" 절은 2026-12-26 (main ef558dfbd)

기능의 핵심과 문서 자리는 [README](README.md) 가, 합의한 변경은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  calls[모델이 붙은 플러그인 서버의 도구를 부른다]:::hermes
  judge{Control Plane 의 도구 호출 판정이 막는가}:::cp
  run[도구가 돌고 Hermes 가 시작과 완료 사건을 낸다]:::hermes
  card{승인 카드를 띄웠거나 같은 카드가 떠 있는가}:::cp
  none[줄을 넣지 않는다. 카드가 보인다]:::web
  find{그 호출의 실행 스트림을 읽고 있는가}:::cp
  hold[2분 동안 맡아 두었다가 스트림을 열 때 넘긴다]:::cp
  push[BlockedToolLines 가 시작과 실패한 끝 사건을 LiveRunEvents 에 넘긴다]:::cp
  trace[fos-ctx 가 보낸 도구 기록은 걸린 시간만 채운다]:::hermes
  line[작업 과정에 하지 못했어요 줄이 보인다]:::web
  drop[줄을 넣지 않는다]:::cp

  calls --> judge
  judge -- 아니오 --> run
  judge -- 예 --> card
  card -- 예 --> none
  card -- 아니오 --> find
  find -- 예 --> push --> line
  find -- 아직 열지 않았다 --> hold
  hold -- 2분 안에 스트림을 열었다 --> push
  hold -- 2분 안에 열지 않았거나 실행을 찾지 못했다 --> drop
  push --> trace

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

## 단계

| 단계 | 층 | 자세히 |
| --- | --- | --- |
| 판정이 막음으로 답한다 | Control Plane | [막힌 도구 호출](#막힌-도구-호출) |
| 그 실행의 스트림에 시작과 실패한 끝 사건을 넣는다 | Control Plane | [막힌 도구 호출](#막힌-도구-호출) |
| 작업 과정 블록이 하지 못한 줄을 그린다 | 화면 | [실행 기록과 한도의 작업 과정 블록](../execution/flow.md#작업-과정-블록) |

## 막힌 도구 호출

Hermes 는 plugin 이 막은 도구 호출에 시작과 완료 사건을 내지 않는다([붙은 플러그인 서버의 도구 사건](../../../../hermes/docs/contract/runs-api.md#붙은-플러그인-서버의-도구-사건) 표). 그래서 Control Plane 의 도구 호출 판정이 막은 호출은 작업 과정에 줄이 없었고, 비서만 준비하지 못했다고 답했다.

이제 Control Plane 이 그 실행의 작업 과정에 줄을 직접 넣는다.

- 판정이 막음으로 답하면(`BlockedToolLines`) 그 호출의 실행을 찾아, 사건 스트림을 읽고 있는 곳(`LiveRunEvents`)에 시작과 실패한 끝 두 사건을 넘긴다. 대화 turn(`ChatRunEvents`)과 맡긴 실행(`ChildRunEvents`)이 스트림을 여는 동안 받는 곳을 맡겨 둔다.
- 받는 곳은 런타임 사건과 같은 곳이라 사건 번호와 저장, 화면 중계가 그대로다. 사건 번호를 실행마다 메모리에서 세는 쪽이 저장하므로 번호가 겹치지 않는다.
- 끝 줄은 실패로 적고 오류 종류를 `policy_blocked` 로, 까닭 요약을 오류 요약으로 바로 적는다. 도구 기록 장부는 거치지 않는다. Hermes 는 막힌 호출에도 `post_tool_call`(`status` 가 `blocked`)을 불러 fos-ctx 가 도구 기록을 보내지만, 그 기록은 막힌 줄의 오류 두 칸을 덮지 않고 비어 있는 걸린 시간만 채운다. 대화 스트림은 그 끝 사건의 `code` 를 `blocked` 로, 실행 트리 응답은 `blocked` 를 참으로 보내고 화면은 "하지 못했어요" 로 그린다.
- 승인 카드를 띄운 답과 같은 주문의 카드가 이미 떠 있다는 답은 줄을 넣지 않는다. 카드가 보이기 때문이다.
- 관리자용 오류 요약은 모델에게 밝히는 것과 같은 범위다. 연결 상태 거절과 준비 도구가 선언한 거절 코드만 적고, 보안 검사는 "Control Plane 이 막았다" 로만 적는다.
- 실행을 제출한 뒤 스트림을 열기 전에 막힌 호출은 2분 동안 맡아 두었다가 스트림을 열 때 넘긴다. 그 안에 스트림을 열지 않는 실행(이미 끝났거나 다른 인스턴스가 읽는 실행)과 실행을 찾지 못한 호출에는 넣지 않는다.
- 같은 호출의 판정이 다시 와도 줄은 한 번이다. 호출 번호를 다시 쓰는 런타임에서는 호출한 session, 도구, 인자 해시가 다르면 다른 호출로 본다.
- fos-ctx 가 혼자 막는 호출(위험한 명령, 쓰기 막기)은 Control Plane 을 거치지 않아 지금도 줄이 없다.

## 모델 호출

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  calls[모델이 응답을 마친다]:::hermes
  send[fos-ctx 가 시간과 토큰만 대기열에 넣어 보낸다]:::hermes
  lost[보내지 못한 기록은 버린다. 실행은 그대로 끝난다]:::hermes
  store[그 호출을 한 실행에 모델 호출 줄로 적는다]:::cp
  open[실행 트리를 읽는다]:::web
  admin{관리자인가}:::cp
  none[모델 호출 칸을 비워 보낸다]:::cp
  gap{순번이 비었거나 종료 표식보다 적은가}:::cp
  mark[노드에 빠진 기록이 있다고 보인다]:::web
  rows[도구 줄 사이에 시각 순서로 끼우고 노드 요약을 보인다]:::web

  calls --> send
  send -- 실패했다 --> lost
  send -- 받았다 --> store
  store --> open --> admin
  admin -- 아니오 --> none
  admin -- 예 --> gap
  gap -- 예 --> mark --> rows
  gap -- 아니오 --> rows

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
```

- 내장 하위 에이전트의 호출은 그것을 만든 실행의 노드에 끼우고 도우미의 이름을 붙인다. 다른 에이전트에게 맡긴 실행의 호출은 그 자식 노드에만 있다.
- 노드 요약은 호출 수, 모델 시간의 합, 도구 시간의 합, 가장 느린 호출이다. 합은 겹친 시간을 빼지 않는다. 시간을 모르는 것은 합에서 빼고 몇 개인지 적는다.
- 기록이 없는 노드는 요약 자리에 기록이 없다는 한 줄만 보인다.
- 대화의 작업 과정과 「자세히 보기」 패널은 관리자가 열어도 모델 호출을 그리지 않는다.
- 실패한 호출과 보조 호출은 아직 기록하지 않는다([설계의 남은 일](design.md#남은-일)).
