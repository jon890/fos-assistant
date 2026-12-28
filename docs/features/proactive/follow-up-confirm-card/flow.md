# 할 일 끝내기 확인 카드 흐름

사용자가 할 일을 끝내 달라고 한 때부터, 끝내기 도구가 실행을 나누고 바깥 글을 읽은 대화에서는 사용자가 직접 끝났다고 한 말을 확인해 바로 끝내거나 답 아래 확인 카드를 만들어, 사람이 카드에서 누른 결과가 할 일과 작업 보드에 보일 때까지의 흐름이다.

대조: 2026-12-26 (main b4377679f)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조와 결과 글은 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 그 할 일 끝내 줘 를 보낸다]:::web
  tool[모델이 follow_up_done 을 할 일마다 부른다. 직접 끝났다고 하거나 끝내 달라고 한 말이 있으면 user_said 에 옮긴다]:::hermes
  split{실행 나누기}:::cp
  said{user_said 가 이번 메시지의 직접 쓴 글에 있나}:::cp
  direct[바로 끝낸다. 결과 done]:::cp
  none[바꾸지 않는다. 결과 not_directed]:::cp
  find{할 일 찾기}:::cp
  mine{비서가 시작한 일인가}:::cp
  other[id_required, not_found, not_accepted. 카드 없음]:::cp
  card{카드 사건 남기기}:::cp
  shown[결과 confirm. 끝내지 않았다는 글]:::cp
  exists[결과 confirm_exists 나 too_many]:::cp
  answer[답 아래 이 할 일은 다 하셨나요 카드]:::web
  done[다 했어요. 할 일 끝냄 API 가 할 일을 끝낸다]:::web
  keep[아직이에요. 그대로 둠 사건만 남긴다]:::web
  check[끝났지 에 work_tree_list 의 완료 열을 읽고 답한다]:::hermes

  ask --> tool --> split
  split -- 바깥 글을 읽지 않은 사람 메시지, 예약 작업, 비서가 시작한 일의 결과 --> direct
  split -- 맡긴 실행, 살펴보기, 점검 대화, 대화 없는 실행 --> none
  split -- 바깥 글을 읽은 대화의 사람 메시지 --> said
  said -- 있음 --> direct
  said -- 없거나 인자를 뺌 --> find
  find -- 하나 --> mine
  mine -- 예 --> direct
  mine -- 아니오 --> card
  find -- 번호 아님, 없음, 받아들이지 않은 제안 --> other
  card -- 새로 만듦 --> shown --> answer
  card -- 누르지 않은 카드가 있음, 상한 --> exists
  answer --> done --> check
  answer --> keep

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
```

## 단계

1. 실행 나누기는 `FollowUpRights` 가 한다. 바깥 글을 읽었는지는 기본 대화면 지금과 바로 앞 Hermes session, 그 밖의 대화는 대화 전체를 본다. 바깥 글을 읽은 대화의 사람 메시지면 모델이 옮긴 말(`user_said`)이 이번 메시지에서 사용자가 직접 쓴 글에 그대로 있는지 보고, 있으면 바로 끝낸다. 끝났다는 뜻인지와 어느 할 일인지는 모델이 판단한다. 모델이 자세한 설명을 읽지 않고 불러도 이 인자를 알도록 도구 설명의 첫 문장이 `user_said` 와, 붙여 넣은 말이 아닌 사용자 자신의 말만 옮긴다는 것을 알린다. 기준과 표는 [설계](design.md) 의 "실행 나누기" 가 갖는다.
   `started` 를 준 호출은 끝내기가 아니라 열린 제안을 내리는 것이라 이 흐름을 타지 않는다. 카드도 만들지 않는다([대화에서 시작한 제안](../attention/flow.md#대화에서-시작한-제안)).
2. 비서가 시작한 일은 카드 없이 끝낸다. 사용자가 "지금 하기" 나 "지금 바로 진행하기" 를 눌렀거나 같은 대화에서 부탁해 시작한 표시가 있는지 `FollowUpAgentRequests.startedByAssistant` 가 본다. 찾기는 `FollowUpAgentRequests.locate` 가 한다. 번호로만 찾고, 번호가 아니면 챙기는 할 일과 받아들이지 않은 제안의 목록을 상태와 함께 돌려줘 모델이 고르게 한다. 그 번호가 받아들이지 않은 제안이면 끝내지 않는다.
3. 카드 사건은 `FollowUpConfirmCards.show` 가 사용자 줄을 잠근 트랜잭션 안에서 판단 피드백 사건 한 줄로 남긴다. 할 일 상태는 바꾸지 않는다. 같은 대화의 누르지 않은 카드는 다시 만들지 않고, 한 답의 카드 수는 할 일 바로 만들기 상한과 같다.
4. 카드 결과(`confirm`, `confirm_exists`)는 오류가 아니다. 결과 글이 끝냈다고 말하지 않고 카드를 눌러 달라는 안내와, 끝났는지 물으면 `work_tree_list` 를 완료 열과 제목으로 부르라는 안내를 준다.
5. 화면은 답이 끝날 때와 할 일이 바뀐 사건에서 카드 목록을 다시 읽는다. "다 했어요" 는 할 일 화면과 같은 끝냄 API 를, "아직이에요" 는 그대로 둠 API 를 부른다. 카드 상태는 할 일의 지금 상태를 따른다.

## 멈춤과 실패

- 카드 사건 저장이 실패하면 도구는 `unavailable` 을 내고 할 일은 바뀌지 않는다.
- 찾은 뒤 잠금 전에 할 일이 끝났거나 지워졌으면 카드를 만들지 않고 `not_found` 다.
- 배포 뒤 확인은 이 기능의 품질 묶음(`follow-up-confirm-card`)과 사람 계정 한 번 왕복이다.
