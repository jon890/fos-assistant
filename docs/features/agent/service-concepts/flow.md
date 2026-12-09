# 서비스 개념의 흐름

사용자가 서비스의 기능을 평소 말로 부르면 에이전트가 개념 목록으로 알아듣고, 도구로 바로 하거나 승인 카드를 띄우거나 화면 링크로 안내할 때까지의 흐름이다.

대조: 2026-12-07 (main baca18d7a)

기능의 핵심과 문서 자리는 [README](README.md) 가, 합의한 변경은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  say[사용자가 서비스 기능을 평소 말로 부른다]:::web
  concepts[공통 지시문에 개념 목록을 넣는다]:::cp
  model{에이전트가 어느 개념인지 알아듣는다}:::hermes
  direct[예약 작업 만들기, 고치기, 멈추기와 시킨 할 일, 기억 지우기를 도구로 바로 한다]:::cp
  card[예약 작업 지우기와 연결 붙이기는 승인 카드를 띄운다]:::web
  list[connector_list 로 연결 상태와 화면 링크를 받는다]:::cp
  browser[목록에 없는 서비스는 내 브라우저로 열어 이어 간다]:::hermes
  link[직접 못 하는 기능은 그 화면 링크로 안내한다]:::web

  say --> concepts --> model
  model -- 도구로 할 수 있다 --> direct
  model -- 승인이 필요하다 --> card
  model -- 서비스 연결 --> list
  list -- 목록에 없다 --> browser
  model -- 화면에서만 된다 --> link

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

## 단계

| 단계 | 층 | 자세히 |
| --- | --- | --- |
| 공통 지시문에 개념 목록을 넣는다 | Control Plane | [개념 목록](#개념-목록) |
| 연결 상태를 알리고 없는 서비스는 브라우저로 이어 간다 | Control Plane, Hermes | [연결 안내](#연결-안내) |
| 연결을 지금 에이전트에 붙이는 카드를 띄운다 | 화면, Control Plane | [연결 붙이기](#연결-붙이기) |
| 예약 작업을 다룬다 | Control Plane | [예약 작업 도구](#예약-작업-도구) |
| 할 일을 적고 끝내며 기억을 지운다 | Control Plane | [할 일과 기억 도구](#할-일과-기억-도구) |
| 평가 묶음으로 알아듣는지 확인한다 | Control Plane | [평가 세트](#평가-세트) |

## 개념 목록

기본값의 원본은 `ServiceConceptsInstructions` 다. 그룹 관리자가 이 절을 고치면 그 그룹의 실행에는 고친 글이 들어간다([공통 지침](../../admin/shared-instructions/README.md)). 모든 범위의 공통 지시문에서 답변 형식과 도구 호출 지침 바로 뒤에 든다([`answer-quality.md`](../../chat/answer-quality/flow.md) 의 "지침"). 대화 turn 입력의 파일 공간 단락(`ArtifactService.FILE_SPACE_RULES`)은 그대로 둔다.

## 연결 안내

`connector_list` 가 요청자의 플러그인마다 연결 상태, 이 에이전트에 붙은 상태, 연결 화면 링크를 준다. 결과 칸과 링크 규칙은 [설계](design.md) 의 "`connector_list`" 가 갖는다.

목록에 없는 서비스("카카오 연동해 줘")는 없다고 끝내지 않는다. 공식 웹 주소를 확실히 알면 비서가 `browser_page_open` 으로 "내 브라우저" 에 열고 `browser_page_read` 로 읽어 일을 이어 가고, 로그인 화면이면 대화에 로그인 카드가 뜬다. 주소를 모르면 묻고, 브라우저를 쓸 수 없으면 도구 결과의 까닭과 링크(없으면 `/connections`)를 알린다(스펙 REQ5, DECISION36, DECISION37).

바뀔 예정: "구글 캘린더 연결해 줘" 에 연결 화면 링크를 붙이지 않고 대화에 연결 카드를 띄운다([대화로 하는 서비스 연결 스펙](../../connectors/chat-service-connection/spec.md) REQ1, DECISION2, 사용자 2026-12-01. 구조는 [설계](../../connectors/chat-service-connection/design.md) 의 "PR2 연결 도구"). 아직 구현하지 않았다.

## 연결 붙이기

`connector_attach` 는 요청자가 연결한 서비스를 지금 대화의 에이전트에 붙이는 "이 에이전트에 붙이기" 승인 카드를 띄운다. 카드에 서비스 이름, 위험도별 도구 수, 화면의 붙이기 확인 창과 같은 주의가 보인다. 승인하면 화면의 "붙이기" 와 같게 붙이고 언제 쓸 수 있는지를 알림 줄로 남긴다. 요청자가 주인인 비공개 에이전트에만 카드를 띄우고, 그 밖에는 까닭과 연결 화면 링크를 돌려준다. 차례, 카드 줄, 승인 뒤의 실행은 [설계](design.md) 의 "PR4 연결 붙이기 승인 카드" 가 갖는다.

## 예약 작업 도구

`task_list`, `task_create`, `task_update`, `task_set_state`, `task_delete` 가 요청자의 일반 예약 작업을 다룬다. 만든 작업은 그 대화의 에이전트로 돌고 결과는 그 대화에 쌓인다. 지우기는 플러그인 승인 카드와 같은 자리에 "예약 작업 지우기" 카드를 띄우고, 승인하면 지운 뒤 알림 줄만 남긴다. 인자, 기본값, 카드 줄은 [설계](design.md) 의 "PR2 예약 작업 도구" 가 갖는다.

## 할 일과 기억 도구

`follow_up_propose` 는 사용자가 직접 시킨 할 일(`requested`)을 바로 챙기는 상태로 만들고, 스스로 판단한 할 일과 살펴보기, 맡긴 실행, 바깥 글을 읽은 대화의 할 일은 제안으로 남긴다. `follow_up_list` 와 `follow_up_done` 이 챙기는 할 일을 읽고 끝낸다. 바깥 글을 읽은 대화에서 사람이 끝내 달라고 하면 `follow_up_done` 은 할 일을 바꾸지 않고 답 아래에 확인 카드를 만들고, 사람이 카드에서 누른 요청만 할 일을 끝낸다([확인 카드 흐름](../../proactive/follow-up-confirm-card/flow.md)). `memory_forget` 은 사용자가 직접 청한 turn 에서 승인 카드 없이 지운다([기억](../../memory/memory/flow.md) 의 "대화에서 기억 지우기"). 할 일 도구의 실행 출처 판정은 [설계](design.md) 의 "PR3 할 일과 기억 도구" 가 갖는다.

## 평가 세트

에이전트가 개념을 알아듣는지 운영 Control Plane, Hermes, 실제 모델을 거쳐 돌려 본다. 문항은 평가 묶음 "서비스 개념"(`backend/core/src/main/resources/quality/bundles/service-concepts.json`)이고, Control Plane 의 평가 실행기가 평가 전용 사용자로 돌려 규칙으로 판정한다(`EvalJudge`). 실행기와 묶음 형식은 [`agent-quality/design.md`](../../admin/agent-quality/design.md) 의 "PR2a: 평가 사용자로 묶음 문항 돌리기" 가 갖는다.
지침이나 도구 설명을 고치는 PR 은 머지 전에 바뀌기 전 운영으로 기준선을, 배포 뒤 다시 돌린 결과를 남긴다(스펙 DECISION33). 돌리는 길은 관리자 "품질" 화면의 "지금 돌리기" 나 `scripts/dev/run-eval.ts --bundle service-concepts` 다.

문항마다 개념(`tag`), 보낼 차례(`turns`), 기대(`links`, `linkPrefixes`, `noLinkPrefixes`, `tools`, `noTools`, `includes`, `absent`, `instructionIncludes`)를 적는다. 판정은 네트워크를 쓰지 않는 순수 함수이고 `EvalJudgeTest` 가 검사한다.
운영에 따라 달라지는 값(위임 대상 에이전트의 code와 이름, 연결하지 않은 플러그인 id와 이름)은 문항에 자리(`{otherAgentCode}` 등)로 두고 실행기가 평가 사용자 기준으로 채운다. 값이 없으면 그 문항은 건너뛴다.
묶음은 돌린 문항의 85% 이상(올림)이 통과하고 판정까지 가지 못한 문항이 없으면 통과다. 개념마다 문항 수와 꼭 있어야 할 문항은 `test/repo/quality-bundles.test.ts` 가 본다.

개념 목록의 화면 주소와 도구 이름은 `test/repo/service-concepts.test.ts` 가 실제 화면 경로와 도구 목록에 있는지 본다.
