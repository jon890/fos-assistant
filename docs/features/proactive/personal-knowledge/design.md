# 사용자 개인 지식 그래프 기술 설계

스펙은 [`spec.md`](spec.md)(확인 2026-12-03)다. 구현한 범위는 [기능 README](README.md) 의 "진행 상태" 가 갖는다.
지식 문서를 모델이 쓰는 길과 모든 에이전트가 받는 결정은 [ADR-20261203 / personal-knowledge](../../../adr/ADR-20261203-personal-knowledge.md) 가, 무인 살펴보기의 하루 상한과 조용한 시간, 대화 중 미루기는 [ADR-20261203 / unattended-check-pacing](../../../../backend/docs/adr/ADR-20261203-unattended-check-pacing.md) 가 갖는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | (PR1) 그룹의 collection 목록에 늘 붙는 고정 collection `knowledge` 를 둔다. 지식 문서는 그 collection 의 `DOCUMENT` 줄이다. `/memory` 의 문서 보기가 본문의 `[[key]]` 를 같은 주인의 지식 문서 링크로 그린다. 아래 "`knowledge` collection" 과 "`/memory` 화면" |
| REQ2 | (PR1) 새 MCP 도구 `knowledge_write` 가 `memory_remember` 의 바로 저장 판정을 그대로 써서 문서를 바로 만들거나 고치고 `memory_capture` 기록을 남긴다. 기록은 지금 기억 카드로 답 아래 보이고 되돌린다. 아래 "모델이 지식 문서를 쓰는 길" |
| REQ3 | (PR1) 바로 저장 조건이 아니면 `knowledge_write` 가 제안 줄을 만든다. 고치기는 옛 문서를 대신할 새 문서 제안이고, 받아들이면 `superseded_by_memory_id` 와 문서 key 를 새 문서로 옮긴다. `memory_remember` 는 `knowledge` collection 을 거절한다. 아래 "고치기 제안과 대체" |
| REQ4 | (PR1) `AgentMemoryCollectionService.grantsOf` 가 찾은 에이전트의 허용에 `knowledge` 를 늘 더한다. 조립, 예산, 빠진 항목 표시, `memory_search`, `memory_read` 는 이 허용을 읽으므로 바꾸지 않는다 |
| REQ5 | (PR1) 문서 서비스가 `knowledge` collection 의 `GROUP` 범위 문서를 `VALIDATION_FAILED` 로 거절한다. 모델 도구는 범위를 받지 않고 늘 `USER` 다 |
| REQ6 | (PR1) 보관은 `retrieval = ARCHIVE` 다. 새 도구 `knowledge_archive` 가 바로 저장 조건이면 바로 보관하고 아니면 보관 제안을 만든다. `/memory` 에 보관한 지식 문서 목록과 보관, 되살리기 단추를 둔다. 아래 "보관" |
| REQ7 | (PR1) 배포 마이그레이션이 그때 있는 사용자마다 처음 채우기 줄을 넣고, 백그라운드 작업이 사용자마다 한 번 살펴보기 계기 `KNOWLEDGE_SEED` 로 기본 비서를 돌린다. 아래 "처음 채우기" |
| REQ8 | (PR2) `ProactiveCheckInput` 과 `BriefingInput` 이 같은 조립기 `KnowledgeDigest` 의 "개인 지식" 절을 넣는다. 받아들였고 보관하지 않았고 대체되지 않은 그 사용자의 지식 문서의 번호, key, 제목이다 |
| REQ9 | (PR2) 같은 조립기가 "최근 30일 반응" 절을 넣는다. 그 사용자의 살펴보기 트리가 낸 제안의 제목, 근거 지식 문서, 반응이다. 지금 "최근 제안" 절을 대신한다. 아래 "살펴보기 입력" |
| REQ10 | (PR2) 결과 블록과 `follow_up_propose` 가 근거 지식 문서를 받고, Control Plane 이 그 사용자의 지식 문서인지 확인해 `follow_up.basis_memory_ids` 와 `proactive_check.basis_memory_ids` 에 둔다. 제안 카드와 살펴보기 결과 메시지가 그 이름을 `/memory?memory=<번호>` 링크로 그린다. 아래 "근거 지식 문서" |
| REQ11 | (PR2) `proactive_check.announced_at` 에 알림이나 기본 대화의 알림 줄을 남긴 시각을 적고, 매일 깨우기와 사건 감지가 시작 전에 그날의 수를 센다. 아래 "하루 3번" |
| REQ12 | (PR2) 조용한 시간에 끝난 무인 살펴보기는 알림과 알림 줄을 남기지 않고 `proactive_check.held_for_briefing` 를 참으로 적는다. 다음 브리핑의 입력이 그 줄의 보고를 읽는다. 사건 감지의 밤사이 묶음 알림은 지운다. 아래 "조용한 시간" |
| REQ13 | (PR2) 시작 전에 그 사용자의 점검 종류가 아닌 대화에 도는 turn 이 있으면 지금 바쁨과 같게 다룬다. 매일 깨우기는 `QUEUED`, 사건 감지는 `BUSY` 다. 아래 "대화 중 미루기" |

## 책임과 경계

새 모듈은 만들지 않는다. 의존 방향도 바뀌지 않는다. `mcp` 와 `proactive` 가 `memory` 를 부르고, `task` 가 `proactive` 를 부르는 지금 방향 그대로다.

| 모듈 | 이번에 갖는 것 |
| --- | --- |
| `memory` | `knowledge` collection 의 고정, 지식 문서 쓰기와 보관, 고치기 제안의 받아들이기와 key 옮기기, 문서 API 의 보관과 되살리기, 지식 문서 목록 읽기(PR1). 근거 지식 문서 확인과 이름 읽기(PR2) |
| `agent` | `grantsOf` 가 `knowledge` 를 더한다. 관리자 저장(`replace`)은 `knowledge` 를 붙이거나 떼지 않는다(PR1) |
| `mcp` | `knowledge_write`, `knowledge_archive` 도구. 바로 저장 판정(조건 1\~5)을 `McpMemoryRemember` 에서 꺼내 두 도구가 함께 쓴다. `memory_remember` 의 `knowledge` 거절. `memory_read` 가 지식 문서의 링크 key 를 번호로 풀어 덧붙인다(PR1). `follow_up_propose` 의 근거 지식 문서 인자(PR2) |
| `proactive.check` | 계기 `KNOWLEDGE_SEED` 와 그 지시(PR1). `KnowledgeDigest`, 결과 블록의 근거 지식 문서, 하루 3번 판정, 조용한 시간 보류, 대화 중 판정, 브리핑 입력의 보류 절(PR2) |
| `followup` | 제안 줄의 근거 지식 문서 저장과 응답 칸(PR2). 최근 30일 반응 읽기(PR2) |
| `task` | 매일 깨우기와 사건 감지가 하루 3번과 대화 중을 시작 전에 본다. 사건 감지의 밤사이 묶음 알림(`EventWatchNotices` 의 미루기)을 지운다(PR2) |
| `db.migration` | `knowledge_seed` 테이블과 그때 있는 사용자 줄(PR1). `follow_up`, `proactive_check` 의 새 컬럼(PR2) |
| 웹 | `/memory` 의 지식 문서 링크, 보관과 되살리기, 지식 제안 검토, `?memory=` 로 문서 열기(PR1). 제안 카드와 살펴보기 결과 메시지의 근거 지식 문서 링크(PR2). 새 도구의 사람 말 이름(`tool-label.ts`, `tool-kind.ts`)(PR1) |

`knowledge` 와 일반 기억의 경계는 코드에 두지 않는다(스펙 DECISION17). 지시가 새 작업 선호와 작업 사실을 이 그래프에 먼저 쓰게 하고 예를 들 뿐이다. 이미 있는 기억은 옮기지 않는다.

## 인터페이스와 데이터

### `knowledge` collection(PR1)

- `MemoryCollection` 에 `KNOWLEDGE`(key `knowledge`)를 둔다. `MemoryCollectionService.collectionsOf` 가 그룹 목록 끝에 늘 붙이고, 그룹 설정 줄에 같은 key 가 있으면 한 번만 낸다. 화면 이름은 구현 계획에서 정함.
- `grantsOf` 는 에이전트를 찾았으면 `knowledge` 를 더해 돌려준다. 에이전트를 찾지 못했거나 에이전트가 없는 실행은 지금처럼 아무것도 받지 않는다. 그래서 `memory_read`, `memory_search` 판정은 바뀌지 않는다(REQ4). 조립에서는 기억 저장 기준 PR2a 부터 지식 문서가 기억과 같은 주제 문서로 요약 구역에 주제 한 줄(요약이 없으면 제목만)로 들어간다. 그 규칙은 [기억 README](../../memory/memory/flow.md) 의 "요약 구역" 이 갖는다.
- 관리자 화면의 받는 collection 목록은 `knowledge` 를 늘 켠 채 바꿀 수 없게 보인다. `replace` 는 요청의 `knowledge` 를 무시하고 줄을 만들지 않는다. 기록 테이블에도 남기지 않는다.
- `memory_remember` 는 `collection = knowledge` 를 "지식은 knowledge_write 로 남긴다" 는 결과 글로 거절한다. `knowledge` collection 에 `MEMORY` 줄이 생기지 않게 한다.

### 모델이 지식 문서를 쓰는 길(PR1)

`memory_remember` 를 넓히지 않고 도구를 따로 둔다. 문서 key 와 링크, 보관은 기억 항목에 없는 인자이고, `memory_remember` 의 요약과 합치기 인자는 문서에 맞지 않는다.

| 도구 | 인자 | 하는 일 |
| --- | --- | --- |
| `knowledge_write` | `document_key`, `title`, `content`, 선택 `memory_id`, 선택 `propose_only` | `memory_id` 가 없으면 새 문서, 있으면 그 문서 고치기. 바로 저장 조건이면 바로 쓰고 아니면 제안 |
| `knowledge_archive` | `memory_id`, 선택 `propose_only` | 바로 저장 조건이면 바로 보관하고 아니면 보관 제안 |

- 주인은 origin 실행의 사용자, 범위는 `USER`, collection 은 `knowledge` 다. 인자로 받지 않는다. 그래서 모델이 지식 밖 collection 에 문서를 쓰는 길이 없다(REQ3, 스펙 DECISION19). 그 사실을 MCP 도구 목록 전체에 대한 테스트로 지킨다.
- 바로 저장 판정은 이 설계를 쓸 때 [기억](../../memory/memory/README.md) 에 있던 일곱 조건 그대로였다. 조건 1\~5 를 `McpMemoryRemember` 에서 꺼낸 판정기 하나로 두 도구가 쓰고, 6\~7 은 제목과 본문에 같은 민감 글 판정을 건다. 그 뒤 [기억 저장 기준](../../memory/memory-capture-rules/README.md) 이 조건 없이 바로 저장하게 바꿨고, 지금 규칙은 [기억 흐름](../../memory/memory/flow.md) 의 "에이전트가 기억을 남기는 길" 과 `McpMemoryRemember` 가 갖는다. 끝났다는 말의 보관도 같은 조건이다(스펙 DECISION20).
- 살펴보기 트리에서는 `memory_remember` 와 달리 받는다. 늘 제안으로 내린다(조건 2 가 이미 막는다). 무인 실행이 지식 문서를 바로 바꾸지 않게 하고, REQ9 의 고치기와 보관 제안을 낼 수 있게 하기 위해서다. 사건 실행과 브리핑 트리의 Control Plane MCP 판정(`McpController`, `EventToolGuard`)이 두 도구를 받는지는 구현 계획에서 확인한다.
- `document_key` 형식과 본문 상한은 문서 API(ADR-057)와 같다. 받아들인 같은 key 문서가 있으면 새 문서 대신 "그 문서를 memory_id 로 고친다" 는 결과 글을 준다. 같은 key 의 새 문서 제안이 이미 있으면 "같은 제안이 이미 있다" 다.
- 한 답의 저장 수에는 상한을 두지 않는다([기억 저장 기준 스펙](../../memory/memory-capture-rules/spec.md) DECISION19, 사용자 결정 2026-12-10). 멈추기 전의 처음 채우기(`KNOWLEDGE_SEED`) 실행은 상한을 5 로 두었다. 아래 "처음 채우기"
- 도구 인자와 결과는 `memory_remember` 처럼 실행 사건에 남기지 않는다(`HermesRunEventStream` 의 비우기 목록에 더한다).
- 지시는 기억 절(`ContextAssembler.MEMORY_INSTRUCTIONS`)과 살펴보기 지시(`ProactiveCheckInstructions`)에 개인 지식 단락을 더한다. 목표, 마감, 반복하는 일, 관계, 관심사, 작업 선호(예: 보고서는 표로), 작업 사실(예: 회사 휴가 신청 위치)은 예로만 쓴다(스펙 DECISION3). 새로 알게 된 작업 선호와 작업 사실은 `memory_remember` 보다 `knowledge_write` 로 먼저 남기라고 하고(스펙 DECISION17), 답하기 전에 그 일과 관련된 지식 문서를 `memory_read` 로 읽으라고 한다. 문구는 구현 계획에서 정함.

| 기록 | 언제 | 대화 카드 | 되돌리기 |
| --- | --- | --- | --- |
| `CREATED` | 새 문서를 바로 만듦 | "지식에 남겼어요" | 문서를 지운다(지금과 같다) |
| `UPDATED` | 문서를 바로 고침 | "지식을 고쳤어요" | 앞 revision 으로 돌린다(지금과 같다) |
| `ARCHIVED`(새 값) | 바로 보관 | "지식을 보관했어요" | `retrieval` 을 보관 앞 값으로 돌린다. 그 사이 revision 이 올랐으면 409 `MEMORY_REVISION_CONFLICT` |
| `PROPOSED` | 새 문서, 고치기, 보관 제안 | 제안 카드. 고치기는 "받아들이면 이 문서를 대신해요", 보관은 "받아들이면 보관해요" | 없다 |

카드 문구는 구현 계획에서 정함. 저장과 고침 줄은 본문 없이 제목과 "기억에서 보기" 링크, 되돌리기만 둔다(사용자 결정 2026-12-11, [기억 흐름](../../memory/memory/flow.md) 의 "대화에 보이는 것"). `ARCHIVED` 는 `MemoryCaptureKind` 의 새 값이라 카드와 되돌리기 밖에 이 값을 나누어 읽는 곳(기억 운영 지표, 정리 작업, 웹의 기록 종류)을 구현 계획에서 확인한다. 대화가 기록을 그리는 응답(`MemoryCaptureController`)에 문서 여부와 key 를 더한다.

### 고치기 제안과 대체(PR1)

**고치기와 보관 제안은 옛 문서를 대신할 새 `DOCUMENT` 줄(`PROPOSED`)이다.** 스펙 DECISION25 대로 한 문서 안에 승인 전 다음 버전을 두지 않는다. 일반 기억의 고치기 제안과 같은 길(`memory_capture.replaced_memory_ids`, `base_revision`, `MemoryReplacements`)을 쓴다.

| 제안 | 새 줄 |
| --- | --- |
| 새 문서 | 받은 key, 제목, 본문. `SEARCH` |
| 고치기 | key 는 비움, 받은 제목과 본문. `SEARCH`. 대신할 번호는 그 문서 하나 |
| 보관 | key 는 비움, 옛 문서의 제목과 본문. `ARCHIVE`. 대신할 번호는 그 문서 하나 |

문서 key 의 유일 색인(`uk_memory_user_document`)은 주인, collection, key 로 걸리고 빈 key 는 걸리지 않는다. 그래서 대신할 제안은 key 를 비워 둔다.

받아들일 때 한 트랜잭션에서 아래를 한다. 판정과 쓰기는 `MemoryReplacements` 를 넓힌다. 기억 저장 기준 PR2b 부터 받아들이기 경로가 없어지고 남은 제안은 하루 정리가 옮긴다([기억](../../memory/memory/flow.md) 의 "하루 정리").

1. 옛 문서가 그 사이 바뀌었으면 지금처럼 409 `MEMORY_REVISION_CONFLICT` 다. 지워졌거나 이미 대체됐으면 대신할 것이 없으므로 key 없이 받아들이고, 화면은 key 를 주라고 하지 않는다. 그 경우 key 가 빈 받아들인 문서가 남는다. 이 경우의 처리 문구는 구현 계획에서 정함.
2. 옛 문서의 key 를 비우고 `superseded_by_memory_id` 를 새 문서로 채운다.
3. 새 문서에 옛 key 를 넣고 `ACCEPTED` 로 바꾼다.

**key 를 옮기므로 다른 문서의 `[[key]]` 링크는 고치지 않아도 새 문서를 가리킨다.** 대체된 옛 문서는 key 가 비어 링크 풀이에 걸리지 않는다. 옛 key 는 `memory_revision` 의 그때 값에 남는다.

새 문서를 지우거나 되돌리거나 거절해 옛 문서가 다시 들어가는 지금 규칙("기억의 대체")에 key 되돌리기를 더한다. 같은 트랜잭션에서 새 문서의 key 를 비우고 옛 문서에 돌려준다. 순서가 바뀌면 유일 색인에 걸린다.

받아들이기와 거절은 지금 기억 제안의 경로를 쓴다. 지금 그 경로는 문서를 없는 항목과 같은 응답으로 답하므로, `knowledge` collection 의 문서 제안만 받게 넓힌다. "고쳐서 받아들이기" 를 문서 제안에도 둘지는 구현 계획에서 정함.

### 보관(PR1)

- 보관은 `retrieval` 을 `ARCHIVE` 로, 되살리기는 `SEARCH` 로 바꾸는 revision 하나다. 지금 규칙대로 `ARCHIVE` 는 어느 조립과 검색, `memory_read` 에도 들지 않는다. 보관한 문서의 key 는 그대로라 링크는 보관 표시와 함께 열린다.
- 사람의 길은 문서 API 에 둔다. `POST /api/v1/memory-documents/{id}/archive` 와 `/restore` 가 `expectedRevision` 을 받는다. 경로 이름과 응답은 구현 계획에서 정함. 지금 문서 수정(`PUT`)과 같은 주인 확인과 버전 대조를 쓴다.
- 문서 목록 응답에 보관 여부를 더한다. 보관한 문서는 목록에서 따로 묶는다.
- 대체된 문서(`superseded_by_memory_id` 가 찬 줄)는 문서 목록과 하나 읽기에서 뺀다. 지금 문서 목록은 대체를 보지 않는데, 이제 대체된 문서가 생기기 때문이다. 옛 문서의 버전 이력 화면은 이번에도 없다(ADR-057 의 "다음").

### `/memory` 화면(PR1)

| 화면 | 바뀌는 것 |
| --- | --- |
| 문서 보기(`memory-text.tsx`, `document-editor.tsx`) | 본문의 `[[key]]` 를 링크로 그린다. 같은 주인의 주제 문서에서 key 가 같은 줄을 기억 목록에서 찾아 연다(기억 저장 기준 PR2c 가 문서 탭을 한 목록으로 합쳤다). 없으면 링크 대신 "없는 문서" 표시. 본문은 지금처럼 평문으로만 그린다(ADR-009) |
| 한 목록(`memory-list.tsx`, `memory-item.tsx`) | 주제 문서의 보관과 되살리기 단추, "보관한 것" 묶음 |
| 검토할 기억(`memory-review-section.tsx`) | 지식 문서 제안도 보인다. 고치기와 보관 제안은 대신할 문서의 지금 제목을 함께 보인다. 제안 목록을 어느 API 로 받을지는 구현 계획에서 정함 |
| 주소 `?memory=<번호>`(`use-memory-focus.ts`) | 그 줄을 펼친다. 보관한 문서는 "보관한 것" 에서, 찾지 못하면 "찾을 수 없는 문서" 를 보인다(스펙 DECISION21). PR2 의 근거 링크가 이 주소를 쓴다 |

### `memory_read` 의 링크 풀이(PR1)

지식 문서 본문은 다른 문서를 key 로 가리키지만 모델은 번호로 읽는다. `memory_read` 가 지식 문서를 내 줄 때 본문 뒤에 "가리키는 문서" 줄로 본문의 key 마다 그 에이전트가 읽을 수 있는 문서의 번호와 제목을 붙인다. 찾지 못한 key 는 "없음" 이다. 줄 모양과 상한은 구현 계획에서 정함.

### 처음 채우기(PR1)

**배포 마이그레이션이 대상을 고정하고, 백그라운드 작업이 사용자마다 한 번 돈다.**

- 새 테이블 `knowledge_seed(user_id PK, state, attempts, proactive_check_id, updated_at)` 를 둔다. 사용자와 수명이 다른 일회성 작업 상태라 `app_user` 의 컬럼으로 두지 않는다. 모든 줄이 끝나면 [ADR-20261202 / table-drop-steps](../../../../backend/docs/adr/ADR-20261202-table-drop-steps.md) 순서로 지운다. 사용자를 지우면 FK `ON DELETE CASCADE` 로 지운다.
- 같은 마이그레이션이 그때 있는 사용자 가운데 평가 전용 사용자를 뺀 모두에게 `PENDING` 줄을 넣는다. 배포 뒤 가입한 사용자는 줄이 없어 돌지 않는다(스펙 REQ7). Flyway 이력이 한 번 넣었다는 표시다.
- 작업 `KnowledgeSeedRunner` 가 짧은 주기로 `PENDING` 줄 하나를 골라 그 사용자의 기본 비서로 살펴보기 계기 `KNOWLEDGE_SEED` 를 연다. 한 번에 하나만 돌려 배포 직후 모델 비용과 사용자 자리가 몰리지 않게 한다. 주기는 구현 계획에서 정함.
- 기본 비서가 없거나 허용 목록에서 꺼진 사용자는 돌리지 않고 `SKIPPED` 로 끝낸다. 그 사용자의 대화에 도는 turn 이 있으면 이번 차례를 건너뛴다(REQ13 과 같은 판정).
- `KNOWLEDGE_SEED` 는 지금 살펴보기 시작 경로(`ProactiveCheckService.open`)를 쓰고 그때의 자리를 받는다. 지난 대화 정리 PR1 전에는 점검 대화, 뒤에는 `CHECK_RUN` 자리다. 그래서 이 PR 은 그 설계에 묶이지 않는다. 쓰기 허용은 거짓, 사용자 하루 발화 상한과 하루 3번에 세지 않는다. 답과 보고, 무소식 줄은 남기지 않는다.
- 입력에 그 사용자의 열린 할 일 제목을 Control Plane 이 넣는다(`<external-data>`). 지시는 기억 색인과 그 할 일, 붙은 연결의 읽기 도구를 보고 목표와 마감, 작업 선호와 작업 사실의 지식 문서 초안을 `knowledge_write` 제안으로 5개까지 내라고 한다. 이미 기억에 있는 선호와 사실을 초안에 정리할 수는 있지만 원래 기억은 지우거나 바꾸지 않는다(스펙 DECISION17). 단서가 없으면 아무것도 내지 않는다. Control Plane 이 `KNOWLEDGE_SEED` 실행의 기록 상한을 5 로 두어 다섯 번째 제안 뒤의 `knowledge_write` 를 거절한다. 다른 실행의 상한은 그 뒤 없앴다(기억 저장 기준 스펙 DECISION19). 상한을 실행 종류로 고르는 방법은 구현 계획에서 정함.
- 끝나면 그 트리가 만든 지식 제안 수를 세어 하나 이상이면 기본 대화에 `SYSTEM` 알림 줄 하나("검토할 지식 제안 N개가 있어요" 와 `/memory` 의 검토 절 링크)를 남기고 `DONE` 으로 적는다. 0 이면 줄 없이 `DONE` 이다. 문구와 링크를 그리는 법은 구현 계획에서 정함.
- 실패하거나 멈추면 `attempts` 를 올리고 `PENDING` 으로 둔다. 상한 횟수를 넘으면 `FAILED` 로 끝낸다. 상한은 구현 계획에서 정함. 한 번이라도 제안을 만든 실행은 실패여도 `DONE` 으로 끝내 같은 제안이 두 번 생기지 않게 한다.

### 살펴보기 입력(PR2)

`KnowledgeDigest` 가 두 절을 만들고 `ProactiveCheckInput` 과 `BriefingInput` 이 넣는다. 네 계기가 같은 목록을 받는다(REQ8). 모델이 쓴 글(제목, key)은 지금처럼 `<external-data>` 로 감싼다.

| 절 | 내용 | 읽는 곳 |
| --- | --- | --- |
| 개인 지식 | `- [번호] key: 제목`. 받아들였고 `ARCHIVE` 가 아니고 대체되지 않았고 풀리는 그 사용자의 지식 문서. 본문은 넣지 않는다(스펙 DECISION18) | `memory` 의 지식 문서 목록 읽기 |
| 최근 30일 반응 | 제안마다 제목, 근거 지식 문서 이름, 반응. 반응은 받아들임(`OPEN`, `DONE`, `DROPPED`), 거절(`REJECTED`), 무반응(`PROPOSED` 이고 `expires_at` 이 지남), 기다리는 중(`PROPOSED` 이고 만료 전) | `followup` 의 새 읽기. 그 사용자의 제안 가운데 낸 실행의 트리 루트가 살펴보기의 `root_execution_id` 인 줄, 제안한 시각이 30일 안 |

- 최근 30일 반응은 그 사용자의 모든 계기와 에이전트를 합친다(스펙 DECISION22). 지금 "최근 제안" 절을 대신한다. 같은 제안을 두 절에 넣지 않기 위해서다. 거절 쿨다운과 제안 상한은 입력과 별개로 지난 대화 정리 설계의 열쇠(사용자, 에이전트)대로 둔다.
- 두 절의 줄 수 상한과 넘칠 때 고르는 순서는 구현 계획에서 정함. 지식 절은 REQ8 의 "같은 목록" 을 위해 계기마다 같은 규칙으로 고른다.
- 살펴보기 실행의 Memory 문맥에도 지식 문서가 색인으로 들어가지만 예산에서 빠질 수 있다. 위 절은 예산과 상관없이 들어간다.

### 근거 지식 문서(PR2)

- 결과 블록의 제안과 발견, 그리고 블록의 최상위에 선택 칸 `knowledge`(지식 문서 번호 배열)를 더한다. 블록 버전을 올릴지와 상한은 구현 계획에서 정함. `follow_up_propose` 에도 같은 선택 인자를 더한다.
- Control Plane 이 번호마다 그 실행 사용자의 받아들인 지식 문서인지 본다. 아닌 번호는 버리고 나머지를 저장한다. 블록 전체를 거절하지 않는다.
- 저장은 `follow_up.basis_memory_ids`(제안 하나의 근거)와 `proactive_check.basis_memory_ids`(그 실행이 근거로 든 것의 합)다. 둘 다 번호 목록 컬럼이고 `memory_capture.replaced_memory_ids` 와 같은 변환기를 쓴다. 근거는 제안 하나에 딸린 짧은 목록이고 따로 질의하지 않아 연결 테이블을 두지 않는다. 문서를 지워도 번호는 남고 읽을 때 "찾을 수 없는 문서" 로 보인다.
- 이름은 응답을 만들 때 그 사용자의 key 로 풀어 낸다. 남의 번호나 풀지 못한 문서는 이름 없이 "찾을 수 없는 문서" 다.
- 제안 카드는 근거 지식 문서 이름을 링크로 그린다. 살펴보기 결과 메시지는 그 실행의 `basis_memory_ids` 이름을 줄 종류 하나와 링크 종류 하나(`/memory?memory=<번호>`)로 더해 그린다. 결과 메시지는 [살펴보기 결과 메시지 설계](../check-result-message/design.md) 가 만들고, 그 줄 종류와 링크 종류를 Control Plane 과 화면에 함께 더하는 것은 이 PR2 다. 옛 화면은 모르는 줄 종류를 글만 그려 깨지지 않는다.
- 브리핑의 답 글에는 붙이지 않는다(스펙 DECISION21). 브리핑이 `follow_up_propose` 로 낸 제안 카드에는 붙는다.

### 하루 3번(PR2)

- `proactive_check.announced_at` 을 둔다. 매일 깨우기와 사건 감지 실행이 알림(`EVENT_CHECK_REPORTED` 등)이나 기본 대화의 알림 줄을 남긴 커밋 뒤에 조건부 갱신으로 채운다. 단추와 브리핑, 처음 채우기는 채우지 않는다.
- 셈은 그 사용자의 `SCHEDULED`, `EVENT` 줄 가운데 `announced_at` 이 서비스 시간대의 오늘인 줄의 수다. 상한 3 은 `ProactiveCheckProperties` 의 설정 값이다(스펙 DECISION8 "운영에서 보고 바꾸는 값"). 색인 `(user_id, announced_at)` 을 더한다.
- 매일 깨우기는 발화 전에 3 이면 Hermes 를 부르지 않고 살펴보기 줄을 새 건너뛴 까닭 `NOTICE_LIMIT` 로 적는다. 그날 다시 시도하지 않는다. 사건 감지의 `DAILY_LIMIT`, 예약 작업 실행의 건너뛴 까닭 `DAILY_LIMIT`(사용자 하루 발화 상한, ADR-079)과 이름을 나눈다. 세는 것이 알린 실행이라 발화 수 상한과 다르기 때문이다.
- 사건 감지는 지금 하루 상한 판정(`EventWatchPoller` 의 바인딩 하루 12번과 사용자 하루 발화 상한)에 이 셈을 조건 하나로 더한다. 닿으면 조회하지 않고 바인딩 상태를 지금 값 `EventWatchResult.DAILY_LIMIT` 로 적고 **확인 지점을 옮기지 않는다.** 그날 온 새 메일은 다음 날 첫 확인에서 함께 한 번 살펴본다(스펙 DECISION13, 사용자 2026-12-03). 세 상한 모두 지점을 두는 같은 방식이라 새 값을 두지 않는다. 그래서 에이전트 상세의 "오늘 상한 도달"(`EventWatchService.dailyLimitReached` 가 마지막 결과로 읽는다)이 그대로 보인다.
- 두 무인 실행이 같은 때 2번에서 시작하면 넷째 알림이 생길 수 있다. 알리기 직전에 사용자별 잠금 안에서 다시 세어 3 이면 알림과 알림 줄을 남기지 않는다. 그 실행의 제안은 저장되고 할 일 목록에 보인다. 서버 한 대 전제는 지금과 같다.

### 조용한 시간(PR2)

- 판정은 시작이 아니라 알릴 때의 시각이다. 대화 중 미루기로 07시 전에 끝난 실행도 여기 든다(REQ13). 시간은 `ProactiveQuietHours` 의 값을 쓴다.
- 조용한 시간에 끝나 알릴 것이 있는 매일 깨우기와 사건 감지 실행은 알림과 기본 대화의 알림 줄을 남기지 않고 `proactive_check.held_for_briefing` 을 참으로 적는다. `announced_at` 은 비운다. 보고(`report_json`)와 제안은 지금처럼 저장한다.
- 브리핑 입력에 "밤사이 미뤄 둔 살펴보기" 절을 더한다. 그 사용자의 `held_for_briefing` 줄 가운데 끝난 시각이 그 브리핑이 시작하기 전 가장 가까운 22시부터 브리핑 시작 사이인 줄의 에이전트 이름, 알린 발견 제목, 질문, 근거 지식 문서 이름이다. 말할지는 브리핑 모델이 고른다. 따로 "썼다" 를 적지 않고 시간 창으로만 고르므로, 브리핑이 꺼졌거나 그날 건너뛰면 다음 날 브리핑의 창에 들지 않아 알리지 않는다(스펙 DECISION24).
- 사건 감지의 미루기(`EventWatchState` 의 `deferred` 와 `EventWatchNotices` 의 아침 묶음, 끌 때 묶음 내기)를 지운다. 배포 때 상태에 남은 `deferred` 는 읽지 않고 버린다. 그 밤의 묶음 알림 한 번이 사라진다. 상태 JSON 을 고칠지는 구현 계획에서 정함.
- 연결 실패 알림(`EVENT_WATCH_FAILED`)의 조용한 시간 규칙은 살펴보기 결과가 아니라 바꾸지 않는다. 브리핑 자신의 "미뤘다 보내지 않는다" 도 그대로다.

### 대화 중 미루기(PR2)

- `TurnCancellation` 에 그 사용자의 점검 종류가 아닌 대화(기본 대화와 평가 대화)에 도는 turn 이 있는지 묻는 읽기를 더한다. `CHECK`, `CHECK_RUN` 자리의 turn 은 세지 않는다. 살펴보기가 다른 살펴보기를 막지 않게 하는 것이고, 겹친 시작은 지난 대화 정리 설계가 막는다.
- 매일 깨우기는 지금 자리 없음과 같게 `QUEUED` 로 두고 다음 tick 에 다시 본다. 사건 감지는 `BUSY` 로 적고 지점을 두어 다음 확인에서 다시 받는다. 새 대기열은 만들지 않는다(스펙 REQ13).
- 브리핑과 단추는 보지 않는다. 브리핑은 지금처럼 기본 대화의 잠금으로 기다린다.

## 실패와 일관성

| 상황 | 동작 |
| --- | --- |
| 고치기 제안을 받아들이는 중 같은 key 를 다른 길이 넣음 | key 옮기기와 상태 바꾸기가 한 트랜잭션이다. 유일 색인에 걸리면 트랜잭션을 되돌리고 409 로 답한다. 사람이 다시 누르면 지금 상태로 다시 판정한다 |
| 두 고치기 제안이 같은 문서를 대신하려 함 | 먼저 받아들인 것이 이긴다. 다음 것은 옛 문서가 이미 대체돼 대신할 것이 없다(위 "고치기 제안과 대체" 1). 그 제안 카드에 이 결과를 보일지는 구현 계획에서 정함 |
| 되돌리기와 key 되돌리기 | 같은 트랜잭션에서 새 문서 key 를 먼저 비우고 옛 문서에 넣는다 |
| 처음 채우기 중 서버가 다시 뜸 | `ProactiveCheckRecovery` 가 그 살펴보기를 닫는다. 작업이 다음 차례에 `RUNNING` 인 `knowledge_seed` 줄의 살펴보기가 끝났으면 위 실패 규칙으로 적는다 |
| 처음 채우기가 만든 제안 수를 세지 못함 | 알림 줄 없이 `DONE` 이다. 제안은 `/memory` 에 남는다 |
| 근거 지식 문서 확인 중 문서가 지워짐 | 확인을 지난 번호는 저장된다. 읽을 때 "찾을 수 없는 문서" 다 |
| `announced_at` 갱신 실패 | 로그만 남긴다. 그날 셈이 하나 줄어 상한이 하나 늦게 걸릴 수 있다. 안전망이라 감수한다 |
| PR2 를 지난 대화 정리 PR1 보다 먼저 배포 | 하지 않는다(스펙 "PR 나눔"). 결과 메시지가 없으면 알림 줄 셈과 근거 칸이 붙을 곳이 없다 |
| PR1 과 지난 대화 정리 PR1 의 순서 | 어느 쪽이 먼저여도 된다. 처음 채우기는 그때의 살펴보기 자리를 쓴다 |

## 검증 전략

| 대상 | 경계와 환경 |
| --- | --- |
| REQ1 | `memory` 서비스 통합 테스트(MySQL Testcontainers)로 지식 문서 쓰기와 다른 사용자 격리. 웹 컴포넌트 테스트로 `[[key]]` 링크가 그 문서를 열고 없는 key 는 링크가 아니다 |
| REQ2 | `knowledge_write` MCP 도구 테스트. 바깥 글을 읽지 않은 사람 turn 에서 바로 만들고 기록이 생긴다. 조건 1\~7 의 각 어긋남이 제안이 되는지는 `memory_remember` 의 판정 테스트를 판정기 테스트로 옮겨 두 도구에 함께 건다. 되돌린 문서가 다음 조립에 없다 |
| REQ3 | 도구 테스트로 고치기 제안 전후의 조립 결과(받아들이기 전 옛 문서만, 뒤 새 문서만)와 key 옮기기, 링크 풀이, 새 문서 되돌리기 뒤 key 복귀. MCP 도구 목록에서 `knowledge` 밖 문서를 쓰는 도구가 없고 `memory_remember` 가 `knowledge` 를 거절하는 테스트 |
| REQ4 | `ContextAssembler` 통합 테스트로 `knowledge` 를 붙이지 않은 에이전트의 입력에 그 사용자의 지식 문서가 있고 같은 에이전트의 다른 사용자 문서는 없다. 예산을 넘긴 지식 문서가 빠진 항목으로 세어진다. 관리자 `replace` 가 `knowledge` 를 떼지 못한다 |
| REQ5 | 문서 서비스 테스트로 `GROUP` 지식 문서 거절. 같은 그룹 다른 사용자의 조립과 문서 목록에 없다 |
| REQ6 | 도구 테스트로 바로 보관과 보관 제안, 문서 API 테스트로 보관과 되살리기의 버전 대조. 보관한 문서가 조립과 `memory_read` 에서 빠지고 되살리면 돌아온다 |
| REQ7 | 마이그레이션 테스트로 평가 전용 사용자를 뺀 줄이 생기는지. `KnowledgeSeedRunner` 통합 테스트(fake Hermes)로 제안 5개 상한, 제안이 있을 때만 알림 줄 하나, 다시 돌려도 `DONE` 줄은 돌지 않음, 줄 없는 사용자는 돌지 않음 |
| REQ8 | 네 계기의 입력 조립 단위 테스트로 같은 지식 절이 들어가고 보관과 제안 문서가 없다 |
| REQ9 | `followup` 읽기 통합 테스트로 거절, 받아들임, 만료 무반응, 31일 전 제외, 다른 에이전트의 살펴보기 제안 포함, 사람 대화 제안 제외 |
| REQ10 | 결과 블록 파서 단위 테스트(남의 번호 버림), 제안 응답의 이름과 지운 문서 표시, 웹 컴포넌트 테스트로 제안 카드와 결과 메시지의 링크 주소 |
| REQ11 | 살펴보기 서비스 통합 테스트로 사건 감지 세 번 알린 뒤 넷째가 조회하지 않고 지점을 두어 다음 날 첫 확인이 그 메일을 받는지, 같은 날 단추와 다음 날 브리핑은 도는지, 매일 깨우기의 `NOTICE_LIMIT`. 서비스 시간대 날짜 경계는 고정 시계로 본다 |
| REQ12 | 고정 시계 통합 테스트로 23시 사건 실행이 알림과 알림 줄 없이 `held_for_briefing` 이고 다음 날 브리핑 입력에 있는지, 브리핑을 끈 다음 날에는 그 다음 브리핑 입력에 없는지 |
| REQ13 | 통합 테스트로 기본 대화 turn 이 도는 동안 매일 깨우기가 `QUEUED`, 사건 감지가 `BUSY` 이고 turn 이 끝난 뒤 돈다. `CHECK_RUN` turn 은 막지 않는다 |
| 운영 | 배포 뒤 기능 묶음 `personal-knowledge` 에 "지식을 말하면 바로 남는다", "다른 에이전트가 지식을 안다" 문항을 더해 평가 전용 사용자로 돌린다. 처음 채우기는 묶음으로 볼 수 없어 배포 뒤 실제 사용자 하나의 `/memory` 제안 수와 알림 줄을 확인하고 PR 본문에 적는다 |

## 다른 기능의 규칙 변경

| 바뀌는 규칙 | 고칠 곳 | 언제 |
| --- | --- | --- |
| 문서는 사람만 쓴다(ADR-057), 에이전트 스스로 쓰는 길(ADR-012) | ADR-057, ADR-012 의 개정 줄과 목록 상태 칸 | 이 설계 PR |
| collection 은 관리자가 붙인다 | [ADR-20261008 / agent-memory-grants-admin](../../../adr/ADR-20261008-agent-memory-grants-admin.md), [ADR-053](../../../../backend/docs/adr/ADR-053-에이전트는-허용된-collection-의-memory-만-받는다.md) 의 개정 줄 | 이 설계 PR |
| 사건 감지의 밤사이 묶음 알림, 매일 깨우기의 조용한 시간, 브리핑 입력 | [ADR-20261105 / event-watch](../../../adr/ADR-20261105-event-watch.md), [ADR-085](../../../adr/ADR-085-매일-깨우기는-기존-예약-작업-기능을-다시-쓰고-다섯-항목으로-된-보고를-지금-화면에-보인다.md), [ADR-20261130 / morning-briefing](../../../adr/ADR-20261130-morning-briefing.md) 의 개정 줄 | 이 설계 PR |
| 기억 문서의 동작("에이전트가 기억을 남기는 길", "관리자가 에이전트의 collection 을 바꿀 때", "기억의 대체") | [기억 README](../../memory/memory/README.md) | PR1 |
| `knowledge_seed`, 새 컬럼 | [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | 각 PR |
| 사건 감지, 매일 깨우기, 브리핑의 입력과 알림 | [먼저 살펴보기 README](../proactive/flow.md) 의 "사건 감지", "매일 깨우기", "아침 브리핑", "Control Plane 지시" | PR2 |

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 모델이 지식 문서를 쓰는 길, 대체로 받는 고치기, 모든 에이전트가 받기 | domain-policy | [ADR-20261203 / personal-knowledge](../../../adr/ADR-20261203-personal-knowledge.md) | 이 설계, 구현 뒤 기억 README |
| 무인 살펴보기의 하루 3번, 조용한 시간의 브리핑 보류, 대화 중 미루기 | domain-policy | [ADR-20261203 / unattended-check-pacing](../../../../backend/docs/adr/ADR-20261203-unattended-check-pacing.md) | 이 설계, 구현 뒤 먼저 살펴보기 README |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 모델이 지식 문서를 쓰는 도구 | `memory_remember` 를 넓히지 않고 `knowledge_write`, `knowledge_archive` 를 따로 둔다. 바로 저장 판정은 한 판정기를 함께 쓴다 | 작성자 | 문서 key 와 보관은 기억 항목에 없는 인자이고, collection 인자가 없어 지식 밖 쓰기가 구조로 막힌다 |
| DECISION2 | 고치기 제안을 받아들일 때 key 처리 | 제안 줄은 key 를 비워 두고, 받아들일 때 옛 문서의 key 를 새 문서로 옮긴다. 되돌리면 돌려준다 | 작성자 | 문서 key 의 유일 색인과 스펙 DECISION25(새 문서가 옛 문서를 대신한다)를 함께 지키고 다른 문서의 링크를 고치지 않아도 된다 |
| DECISION3 | 보관 제안의 모양 | 옛 문서를 대신할 `ARCHIVE` 새 문서 제안이다 | 작성자 | 제안, 받아들이기, 버전 대조, 되돌리기를 고치기 제안과 같은 길로 쓴다. 대상 문서를 가리키는 새 제안 상태를 만들지 않는다 |
| DECISION4 | 처음 채우기의 실행 | 배포 마이그레이션이 대상 줄을 넣고, 한 번에 한 사용자씩 살펴보기 계기 `KNOWLEDGE_SEED` 로 기본 비서를 돌린다 | 작성자 | 대상이 배포 시점으로 고정되고, 무인 실행의 읽기 경계와 도구 판정, 기동 복구를 다시 쓴다 |
| DECISION5 | 근거 지식 문서를 두는 곳 | 제안 줄과 살펴보기 줄의 번호 목록 컬럼 | 작성자 | 짧은 목록이고 따로 질의하지 않는다. `memory_capture.replaced_memory_ids` 와 같은 모양이다 |
| DECISION6 | 하루 3번에 걸린 사건 감지의 확인 지점 | 옮기지 않는다. 지금 `DAILY_LIMIT` 결과를 그대로 쓰고 다음 날 첫 확인이 그날 온 메일을 함께 살펴본다 | 사용자 2026-12-03 | 설계 verify 가 짚어 사용자가 정했다. 지금 하루 12번 상한과 같은 방식이라 바인딩 상태와 화면 표시를 새로 만들지 않는다. 스펙 REQ11, DECISION13 을 함께 고쳤다 |
| DECISION7 | 조용한 시간에 미룬 것을 브리핑이 고르는 범위 | 그 브리핑 앞 가장 가까운 22시부터 브리핑 시작까지 끝난 보류 실행. "썼다" 표시를 두지 않는다 | 작성자 | 브리핑을 끄거나 건너뛰면 알리지 않는다는 스펙 DECISION24 가 상태 없이 지켜진다 |
| DECISION8 | 처음 채우기 대상에서 빼는 사용자 | 평가 전용 사용자를 마이그레이션에서, 기본 비서가 없거나 허용 목록에서 꺼진 사용자를 실행 때 뺀다 | 작성자 | 아침 브리핑 일정을 만드는 대상과 같다. 평가 사용자의 기억을 바꾸지 않는다 |
