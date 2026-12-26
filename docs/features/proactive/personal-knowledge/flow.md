# 사용자 개인 지식 그래프 흐름

모든 에이전트가 지식 문서를 받고, 모델이 작업 방식과 선호를 지식 문서로 남기고, 사람이 기억 화면에서 읽고 보관할 때까지의 흐름이다.

대조: 2026-12-07 (main b4065e16b)

기능의 핵심과 진행 상태는 [README](README.md) 가, 요구는 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  all[찾은 에이전트는 knowledge collection 을 늘 받는다]:::cp
  learn[모델이 앞으로도 쓸 작업 방식이나 선호를 알게 된다]:::hermes
  write[knowledge_write, knowledge_archive 로 지식 문서를 쓴다]:::hermes
  save[출처와 상관없이 바로 반영하고 출처 표시를 남긴다]:::cp
  tell[남겼는지 같은 답에 알린다]:::hermes
  page[기억 화면의 한 목록에서 링크로 열고 보관하거나 되살린다]:::web
  review[남은 옛 지식 제안을 받아들이거나 거절한다]:::web
  takeover[받아들인 새 문서가 옛 문서의 key 를 넘겨받는다]:::cp
  check[먼저 살펴보기 트리도 지식 도구를 받는다]:::cp
  seed[처음 채우기. 예약을 멈췄다]:::future

  all --> learn --> write --> save --> tell
  save --> page
  review --> takeover --> page
  check -. 막힘 .-> write
  seed -.-> check

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다. 회색 점선은 지금 돌지 않는 자리다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 받기와 쓰기 | Control Plane, Hermes | [지금 동작](#지금-동작), [기억 흐름의 에이전트가 기억을 남기는 길](../../memory/memory/flow.md#에이전트가-기억을-남기는-길) |
| 보고 고치기 | 화면 | [지금 동작](#지금-동작) |
| 처음 채우기(멈춤) | Control Plane | [지금 동작](#지금-동작) |

## 멈춤과 실패

- 그룹 범위 항목과 일반 기억 항목은 `knowledge` collection 에 만들지 않는다(`VALIDATION_FAILED`).

## 지금 동작

- 그룹의 collection 목록 끝에 `knowledge`("개인 지식")가 늘 붙고, 찾은 에이전트는 관리자 설정과 상관없이 받는다. 관리자 저장은 이 collection 을 붙이거나 떼지 않는다. 관리자 화면에는 항상 받는 영역으로 보인다.
- 지식 문서는 `knowledge` collection 의 `USER` 범위 `DOCUMENT` 다. 그룹 범위 항목과 일반 기억 항목은 이 collection 에 만들지 않는다(`VALIDATION_FAILED`).
- 모델은 `knowledge_write` 와 `knowledge_archive` 로 지식 문서를 쓴다. 판정과 결과 글은 [기억](../../memory/memory/flow.md) 의 "에이전트가 기억을 남기는 길" 이 갖는다.
- 여러 턴에 걸친 작업은 사용자가 끝났다고 말했거나 요청한 일을 모두 마쳤을 때 요약한다. 앞으로도 쓸 작업 방식이나 선호를 알게 되면 `knowledge_write` 로 남긴다. 저장에 성공했으면 남긴 내용과 다음에 적용할 상황을 한 문장으로 알린다. 저장에 실패했으면 그 까닭을 알린다. 남길 지식이 없으면 다음에 비슷한 일을 할 때 도울 수 있는 일 하나를 권한다. 작업 중간에는 마무리 인사를 붙이지 않는다.
- 모델의 쓰기와 고치기, 보관은 출처와 상관없이 바로 반영되고 출처 표시를 남긴다. 이 기능 전에 남은 고치기와 보관 제안을 받아들이면 새 문서가 옛 문서의 key 를 넘겨받아 대신한다. 규칙은 기억 README 의 "기억의 대체" 가 갖는다.
- 먼저 살펴보기 트리도 지식 도구를 받고, 다른 실행과 같은 판정으로 바로 저장한다(2026-12-20 사용자 결정).
- `/memory` 의 검토할 기억에서 남은 지식 문서 제안을 받아들이거나 거절한다. 고치기와 보관 제안에는 대신할 문서의 제목이 보인다.
- 기억 화면에서 `[[key]]` 링크를 누르면 같은 사용자의 주제 문서(기억과 지식 문서)가 열린다. `/memory?memory=<번호>` 주소로도 문서를 열 수 있다.
- 지식 문서는 기억 화면의 한 목록에서 보관하거나 되살린다. 보관한 문서는 "보관한 것" 에 모아 보이고 링크로도 열 수 있다.
- 처음 채우기는 기억 저장 기준 PR1a 부터 예약해 돌리지 않는다. 실행기와 `knowledge_seed` 테이블은 테이블 지우기 순서대로 뒤 PR 이 지운다. 아래는 멈추기 전의 동작이다.
- 배포 때 있던 사용자(평가 전용 사용자 제외)마다 한 번, `KnowledgeSeedRunner` 가 기본 비서로 살펴보기 계기 `KNOWLEDGE_SEED` 를 연다. 1분마다 도는 줄을 정리하고, 도는 줄이 없으면 기다리는 사용자 하나를 연다. 그 사용자가 자리를 쥐고 있으면(대화 turn, 예약 실행 등) 다음 사용자를 본다. 배포 중이면 미룬다.
  - 다른 살펴보기처럼 새 점검 자리에서 읽기 경계로 돈다. 입력은 시각과 받아들인 열린 할 일 제목(`<external-data>`)이고, 당시 지시는 목표, 마감, 작업 선호, 작업 사실의 초안을 `knowledge_write` 제안으로 5개까지 내라고 했다. 이 트리의 기록 상한은 5 였다. 셸, 파일, 브라우저 조작은 도구 판정(`EventToolGuard`)이 막는다.
  - 답, 보고, 무소식 줄, 실패와 멈춤 알림 줄을 남기지 않는다. 사용자 하루 발화 상한에 세지 않는다. 원래 기억은 바꾸지 않는다.
  - 살펴보기 줄이 닫히고 루트 실행도 끝나면 그 트리의 지식 제안을 센다. 성공했거나 제안이 하나라도 있으면 `DONE` 이고, 제안이 있으면 기본 대화에 "검토할 지식 제안 N개가 있어요" 알림 줄 하나를 남긴다. 줄 끝의 `/memory` 링크는 웹이 "검토할 기억 열기" 단추로 그린다. 웹 푸시는 없다.
  - 기본 비서가 없거나 꺼졌으면 `SKIPPED` 다. 그 profile 에 판정 plugin 이 없으면 열지 않고 기다리며, 한 시간마다 한 번 시도로 세어 세 번째에 `SKIPPED` 로 끝낸다. 그 밖의 실패는 다시 시도하고 세 번째 실패에 `FAILED` 다. 상태 칸은 [`KnowledgeSeed`](../../../../backend/core/src/main/java/com/bifos/assistant/proactive/seed/domain/entity/KnowledgeSeed.java) 가 갖는다.
  - 처음 채우기가 낸 제안은 답 아래 카드가 없어 `/memory` 의 검토할 기억에서만 보인다.
- 기능 묶음은 `backend/quality/src/main/resources/quality/bundles/personal-knowledge.json` 이다. `knowledge-wrapup-completed` 는 끝낸 일의 요약과 실제로 남긴 작업 방식을, `knowledge-one-off-format` 은 이번에만 쓰는 형식을 저장하지 않고 저장했다고도 말하지 않는지를, `knowledge-wrapup-not-saved` 는 보관한 문서라 저장하지 못한 것을 저장했다고 말하지 않는지를 본다. 처음 채우기는 사용자마다 한 번 도는 배포 작업이라 묶음 문항으로 확인할 수 없다. 배포 뒤 실제 사용자 하나의 제안 수와 알림 줄로 확인한다.
