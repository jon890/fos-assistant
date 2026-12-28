# 대화에서 남긴 기억과 개인 지식이 다음 실행에 쓰이기까지

사용자가 대화에서 한 말과 비서가 해 본 일을 기억, 지식 문서, 작업 지식으로 남기고, 사람이 대화와 기억 화면에서 고치거나 지우고, 하루 정리를 거쳐 다음 실행의 지시문에 다시 들어갈 때까지의 여정이다.

대조: 2026-12-08 (main e4b33a142)

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[1 사용자가 대화에서 질문하거나 부탁한다]:::web
  assemble[2 요약 구역, 질문과 관련된 기억, 색인을 골라 실행에 넣는다]:::cp
  run[3 비서가 답하며 필요한 기억 본문을 찾아 읽는다]:::hermes
  past[3-1 그래도 없고 앞 이야기를 가리키면 지난 대화를 찾아 읽는다]:::cp
  site[4 사이트 일이면 공용 절에 내 overlay 를 붙여 읽는다]:::cp
  keep{5 앞으로도 쓸 사실이나 작업 방식이 생겼나}:::hermes
  write[6 기억, 지식 문서, 작업 지식 쓰기 도구를 부른다]:::hermes
  check{7 비밀값, 비슷한 주제를 본다}:::cp
  refuse[저장하지 않고 까닭을 돌려준다]:::cp
  save[8 승인 없이 바로 저장하고 출처 표시를 남긴다. 합치면 옛 문서는 지우기 대기]:::cp
  shown[9 답 아래 기억했어요, 지식에 남겼어요 줄과 되돌리기]:::web
  forget[10 잊어 달라고 하면 지우기 대기, 되돌리기, 확정]:::cp
  page[11 기억 화면에서 보고 고치고 보관하고 링크로 연다]:::web
  organize[12 하루 정리가 합치고 보관하고 알림 줄을 남긴다]:::cp
  maint[정비 루프가 보관과 중복 후보만 남긴다]:::cp
  propose[13 공용 제안을 관리자가 공용 파일에 반영한다]:::web
  watch[먼저 살펴보기 트리는 쓰기 도구를 받지 않는다]:::cp
  seed[처음 채우기. 예약을 멈췄다]:::future

  ask --> assemble --> run
  run <--> past
  run <--> site
  run --> keep
  keep -- 아니오 --> shown
  keep -- 예 --> write --> check
  check -- 막힘 --> refuse --> run
  check -- 비슷한 주제 있음 --> run
  check -- 통과 --> save --> shown
  shown --> forget
  shown --> page
  save --> organize
  page --> maint
  write -.-> propose
  watch -. 막힘 .-> write
  seed -.-> watch
  organize -- 다음 실행 --> assemble
  page -- 다음 실행 --> assemble
  propose -- 다음 실행 --> site

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델이다. 회색 점선은 지금 돌지 않는 자리다.

## 단계

| 단계 | 맡는 층 | 소유한 기능 |
| --- | --- | --- |
| 1 대화에서 질문하기 | 화면 | [기본 대화](../features/chat/single-chat-ui/README.md) |
| 2 기억 고르고 넣기 | Control Plane | [기억 흐름의 범위와 조립](../features/memory/memory/flow.md#범위와-조립), [요약 구역](../features/memory/memory/flow.md#요약-구역), [질문과 관련된 기억 구역](../features/memory/memory/flow.md#질문과-관련된-기억-구역) |
| 3 본문 찾고 읽기 | Hermes, Control Plane | [기억 흐름의 Memory 본문을 읽는 길](../features/memory/memory/flow.md#memory-본문을-읽는-길), [지식 문서](../features/memory/memory/flow.md#지식-문서) |
| 3-1 지난 대화 찾기 | Control Plane, Hermes | [지난 대화 찾기 흐름](../features/chat/conversation-search/flow.md#지금-흐름) |
| 4 작업 지식 읽기 | Control Plane | [작업 지식 흐름의 개인 요령 남기고 다시 쓰기](../features/memory/task-knowledge/flow.md#개인-요령-남기고-다시-쓰기) |
| 5 남길 것 고르기 | Hermes | [기억 저장 기준과 자동 정리](../features/memory/memory-capture-rules/README.md#지금-동작), [개인 지식 그래프 흐름의 지금 동작](../features/proactive/personal-knowledge/flow.md#지금-동작) |
| 6 쓰기 도구 부르기 | Hermes, Control Plane | [기억 흐름의 에이전트가 기억을 남기는 길](../features/memory/memory/flow.md#에이전트가-기억을-남기는-길), [지식 문서](../features/memory/memory/flow.md#지식-문서), [작업 지식 흐름의 개인 요령 남기고 다시 쓰기](../features/memory/task-knowledge/flow.md#개인-요령-남기고-다시-쓰기) |
| 7 저장 전 검사 | Control Plane | [기억 흐름의 출처 표시](../features/memory/memory/flow.md#출처-표시) 뒤 공통 판정 |
| 8 바로 저장과 합치기 | Control Plane | [기억 흐름의 출처 표시](../features/memory/memory/flow.md#출처-표시), [합치기](../features/memory/memory/flow.md#합치기) |
| 9 답 아래 기록 줄 | 화면, Control Plane | [기억 흐름의 대화에 보이는 것](../features/memory/memory/flow.md#대화에-보이는-것), [답마다 참고한 기억](../features/memory/memory/flow.md#답마다-참고한-기억) |
| 10 대화에서 지우기 | Control Plane, 화면 | [기억 흐름의 대화에서 기억 지우기](../features/memory/memory/flow.md#대화에서-기억-지우기) |
| 11 기억 화면 | 화면 | [기억 흐름의 기억 화면](../features/memory/memory/flow.md#기억-화면), [개인 지식 그래프 흐름의 지금 동작](../features/proactive/personal-knowledge/flow.md#지금-동작), [작업 지식 흐름의 정리 후보](../features/memory/task-knowledge/flow.md#정리-후보) |
| 12 하루 정리 | Control Plane, Hermes | [기억 흐름의 하루 정리](../features/memory/memory/flow.md#하루-정리) |
| 정비 루프 | Control Plane, 화면 | [기억 흐름의 정비 루프](../features/memory/memory/flow.md#정비-루프) |
| 13 공용 제안 반영 | Control Plane, 화면 | [작업 지식 흐름의 공용 제안 검토](../features/memory/task-knowledge/flow.md#공용-제안-검토), [공용 파일 편집](../features/memory/task-knowledge/flow.md#공용-파일-편집) |

## 세 가지 남기는 자리

기억은 사람에 관한 사실이고, 지식 문서는 그 사용자의 목표, 마감, 작업 선호, 작업 사실을 적은 문서다. 둘 다 그 사용자의 것이고 요약 한 줄이 다음 실행의 요약 구역에 든다.
작업 지식은 사이트마다의 작업 순서다. 화면 위치와 절차는 공용 playbook 하나에만 두고, 그 사용자가 고른 것은 공용 절에 덧대는 overlay 로 둔다. 요약 구역과 일반 기억 검색에 들지 않고, 사이트 일을 시작할 때 읽기 도구로만 읽는다.
찾은 길은 공용 제안이 된다. 관리자가 반영하기 전에는 찾은 사람만, 반영한 뒤에는 모든 사용자가 다음 실행에서 읽는다.

## 멈춤과 이어 가기

- 비슷한 주제 문서가 있으면 새로 만들지 않고 그 번호를 돌려준다. 비서는 그 문서를 고치거나 합치고, 같은 답에서 다시 부르면 새로 만든다.
- 합치기와 대화의 지우기는 바로 지우지 않고 지우기 대기로 둔다. 합치기는 정한 시간 안이면, 지우기는 같은 대화의 다음 메시지 전이면 답 아래 줄이나 비서의 `memory_undo` 로 되돌린다. 그 뒤 확정한다. 규칙은 [합치기](../features/memory/memory/flow.md#합치기) 와 [대화에서 기억 지우기](../features/memory/memory/flow.md#대화에서-기억-지우기) 가 갖는다.
- 하루 정리는 설정으로 켤 때만 돌고, 바쁘거나 판정 plugin 이 없는 사용자는 건너뛴다. 바뀐 것이 있으면 기본 대화에 알림 줄 하나를 남긴다.
- 정비 루프는 지금 후보와 근거만 남기고 기억을 바꾸지 않는다. 사람이 확인해도 적용은 기억 화면의 고치기로 한다.

## 실패와 건너뛰기

- 비밀값이 든 글, 영역 목록에 없는 collection 의 쓰기는 저장하지 않는다.
- 먼저 살펴보기 트리도 권한 안의 기억과 지식 쓰기 도구를 받는다. 처음 채우기는 지금 예약해 돌리지 않는다. 규칙은 [개인 지식 그래프 흐름의 지금 동작](../features/proactive/personal-knowledge/flow.md#지금-동작) 이 갖는다.
- 주인 key 를 풀지 못한 기억은 실행과 검색에 넣지 않는다. 기억 예산을 넘친 항목은 잘라 넣지 않고 그 항목만 뺀다. 규칙은 [기억 흐름의 멈춤과 실패](../features/memory/memory/flow.md#멈춤과-실패) 가 갖는다.
- 기억을 지워도 이미 실행에 넣은 대화 기록에서는 지워지지 않고, 다음 실행부터 들어가지 않는다.
- 공용 제안에 개인 정보가 있으면 제안과 저장을 막는다. 규칙은 [작업 지식 흐름의 멈춤과 실패](../features/memory/task-knowledge/flow.md#멈춤과-실패) 가 갖는다.
