# 사용자 개인 지식 그래프

상태: 일부 구현

비서가 사용자의 목표, 마감, 작업 선호를 문서와 링크로 쌓아 모든 에이전트가 읽고, proactive check 가 그 문서들을 보고 무엇을 말할지 정하는 기능이다. 일의 절차와 작업 사실은 [작업 지식](../../memory/task-knowledge/README.md)에 남긴다. 합의한 요구는 [스펙](spec.md)이, 구조와 PR 나눔은 [설계](design.md)가 갖는다.

covers: `docs/features/proactive/personal-knowledge/spec.md`, `docs/features/proactive/personal-knowledge/design.md`

모델이 지식 문서를 쓰면 바로 반영되고, 사람은 기억 화면의 한 목록에서 `[[key]]` 링크를 따라 읽고 보관하거나 되살린다. 먼저 살펴보기 트리도 지식 도구를 받는다.
본문은 짧은 Markdown 문서다. 맨 위에 한 줄 요약을 두고, 그 아래 `##` 절과 `-` 항목으로 나눈다. 항목 하나에 정보 하나를 둔다. 규칙은 [기억 흐름](../../memory/memory/flow.md) 의 "지식 문서" 가 갖는다.
품질 묶음 `personal-knowledge` 의 문항 `knowledge-doc-format` 은 기준이 여러 개인 글을 지식으로 남기라고 하면 `knowledge_write` 가 성공하고 주제 문서가 하나 이상 생기는지를 본다. 묶음은 저장한 본문의 절 제목과 항목 모양을 읽지 않는다. 그 모양은 도구 설명과 지시문이 맡는다.
받기와 쓰기, 화면, 멈춘 처음 채우기의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

## 정한 규칙

- **담는 것**: 목표, 마감, 반복하는 일, 관심사, 작업 선호다. 일의 절차와 작업에 관한 사실은 [작업 지식](../../memory/task-knowledge/README.md) 에 남긴다. 같은 내용이 두 곳에 쌓이지 않게 한다(2026-12-04 사용자 결정).
- **두는 곳**: 새 저장소를 만들지 않고 기억의 개인 문서로 두고, 문서끼리는 본문의 `[[key]]` 로 가리킨다. 지금 규모에서는 문서와 링크로 충분해 그래프 DB 를 두지 않는다(2026-12-03 사용자 결정).
- **모든 에이전트가 읽는다**: 읽지 못하는 에이전트는 사용자의 목표를 모른 채 답한다(2026-12-03 사용자 결정).
- **승인 없이 쓴다**: 사용자가 말한 것도, 비서가 짐작한 것도 바로 쓰고 출처를 표시한다([ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md), 2026-12-04 사용자 결정).
- **남의 것과 그룹 것은 쓰지 못한다**: 모델은 영역만 고르고 주인과 범위는 인자로 주지 못한다. 도구가 그 인자를 받지 않으면 잘못 고를 길도 없다(2026-12-03, 영역 고르기는 2026-12-14).
- **`knowledge` 영역은 늘 있다**: 그룹의 영역 목록에서 뺄 수 없고, 개인 문서만 둔다(2026-12-03).
- **제목을 바꿔도 링크가 이어진다**: key 는 제목과 따로 두고 고쳐도 그대로다(2026-12-03).

문서를 고치고 합치는 구조는 [ADR-20261204 / memory-topic-document](../../../adr/ADR-20261204-memory-topic-document.md) 가 갖는다.

### 먼저 말을 거는 때

비서가 말할 거리가 늘어도 귀찮지 않게 하는 세 규칙이다. 도는 방식은 [먼저 살펴보기 흐름](../proactive/flow.md) 의 "먼저 알리는 횟수와 때" 가, 만든 구조는 [설계](design.md) 가 갖는다.

- **매일 깨우기와 사건 감지는 하루에 3번 알리면 그날 멈춘다**(사용자 결정 2026-12-03). 말할 거리가 늘어도 귀찮지 않게 하는 안전망이다. 단추와 아침 브리핑은 세지 않는다. 그날 본 적 없는 새 항목은 버리지 않고 다음 날 함께 본다.
- **조용한 시간에 생긴 결과는 다음 아침 브리핑이 받는다**(사용자 결정 2026-12-03). 밤사이 알림을 따로 내지 않고 아침에 하나로 모은다. 브리핑을 끈 사용자에게는 알리지 않는다.
- **사용자의 대화가 도는 동안에는 시작하지 않는다**(사용자 결정 2026-12-03). 새 대기열을 만들지 않고 다음 확인에서 다시 본다.

[중요한 메일 설계](../mail-watch/design.md)를 적용하면 하루 3번은 매일 깨우기에만 적용한다. 조용한 시간의 중요한 메일은 브리핑 설정과 상관없이 그 시간이 끝난 뒤 모아 알린다. 급한 메일은 사용자의 다른 대화가 도는 중에도 그 대화를 멈추지 않고 알린다.

## 처음 볼 곳

- 지식 문서 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/knowledge/application/service/McpKnowledgeWriteTool.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/knowledge/application/service/McpKnowledgeArchiveTool.java`
- 처음 채우기(멈춤): `backend/core/src/main/java/com/bifos/assistant/proactive/seed/application/KnowledgeSeedRunner.java`
- 먼저 알릴지 정하는 곳: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckAnnouncements.java`
- 아침 브리핑에 넘기는 곳: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/HeldChecks.java`
- 화면의 문서 읽기: `web/src/lib/memory-document.ts`

## 진행 상태

스펙의 PR1 을 세 PR 로 나눴다(코디네이터 결정 2026-12-03). 세 PR 을 모두 구현했다.
그 뒤 [기억 저장 기준](../../memory/memory-capture-rules/README.md) 의 PR1a 가 짐작한 지식의 제안을 없애 모든 쓰기를 바로 반영하고, 먼저 살펴보기 트리의 지식 도구와 처음 채우기를 멈췄다([ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md)).

| 나눈 PR | 내용 | 상태 |
| --- | --- | --- |
| 가 | `knowledge` collection, 모든 에이전트가 받기, 모델의 지식 문서 쓰기와 보관, 고치기 제안의 key 옮기기, 답 아래 카드 문구 | 구현됨 |
| 나 | `/memory` 의 `[[key]]` 링크, 보관과 되살리기 화면, 지식 제안 검토, `?memory=` 로 문서 열기, 먼저 살펴보기 트리에서 지식 도구 받기 | 구현됨. 먼저 살펴보기 트리의 지식 도구는 기억 저장 기준 PR1a 가 막았다 |
| 다 | 처음 채우기(`KNOWLEDGE_SEED`) | 구현했고 기억 저장 기준 PR1a 가 예약을 멈췄다 |

스펙의 PR2 는 둘로 나눴다.

| 나눈 PR | 내용 | 상태 |
| --- | --- | --- |
| 말을 거는 때 | 하루 3번, 조용한 시간의 결과를 아침 브리핑에 넘기기, 대화 중 미루기(REQ11, REQ12, REQ13) | 구현됨. 실제 모델로 돌려 보지 않았다 |
| 지식을 읽고 근거 보이기 | 살펴보기와 브리핑이 지식 문서와 최근 반응을 읽고, 결과에 근거 지식 문서를 보이기(REQ8, REQ9, REQ10) | 아직 만들지 않았다 |
