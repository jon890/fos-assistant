# 기억 저장 기준과 자동 정리 기술 설계

스펙은 [`spec.md`](spec.md)(확인 2026-12-04)다. 구현한 범위는 [기능 README](README.md) 가 갖는다.
에이전트가 남기고 지우는 기억에 사람 승인을 두지 않는 결정은 [ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md), 기억과 지식 문서를 주제 문서 한 꼴로 두는 결정은 [ADR-20261204 / memory-topic-document](../../../adr/ADR-20261204-memory-topic-document.md), 기억 정리 실행의 범위와 도구는 [ADR-20261204 / memory-job-runs](../../../adr/ADR-20261204-memory-job-runs.md) 가 갖는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | (PR1) 공통 지침의 "# 기억", "# 개인 지식", "# 작업 마무리" 절과 세 도구 설명을 새 기준으로 다시 쓴다. 한 답의 기록 상한(`PER_EXECUTION_MAX` 3)은 그대로다. 품질 묶음 `memory-capture-rules` 문항으로 본다. 아래 "비서 지시" |
| REQ2 | (PR1) `memory_remember`, `knowledge_write`, `knowledge_archive` 가 늘 바로 저장한다. `McpCaptureJudge` 는 저장 여부가 아니라 출처 표시를 낸다. 먼저 살펴보기 트리는 기억 쓰기 도구를 받지 않는다. (PR2) 검토할 기억 절과 받아들이기, 거절 경로를 지운다. 아래 "저장 판정을 출처 표시로 바꾼다", "남아 있는 제안과 거절 줄" |
| REQ3 | (PR2) 새 문서를 만드는 호출 앞에서 `MemoryTopicSimilarity` 가 같은 사용자의 쓰는 중 주제 문서를 관련도로 찾아 있으면 만들지 않고 번호와 주제를 돌려준다. 같은 답에서 이미 보인 문서만 다시 걸리면 만든다. 아래 "비슷한 주제 막기" |
| REQ4 | (PR1) `memory_forget` 이 승인 카드 없이 바로 지운다. 지운 줄은 상태 `FORGOTTEN` 으로 되돌리기 시간 동안 남고, 다음 메시지나 24시간 뒤 확정되어 줄과 이력의 값이 지워진다. 비밀값은 `MemorySecrets` 가 저장 전에 막는다. 아래 "바로 지우기와 되돌리기", "비밀값 막기" |
| REQ5 | (PR1) `memory.provenance` 에 출처 표시를 두고 `/memory` 줄에 표시와 대화 링크를 보인다. 사람이 화면에서 글을 고치면 비운다. (PR2) 출처를 골라 한꺼번에 지우고 되돌리는 API 와 화면. 아래 "출처 표시" |
| REQ6 | (PR1) 권한과 승인 판정은 지금처럼 코드가 하고 기억을 읽지 않는다. 지시에 경계와 바깥 글 지시문 규칙을 적고, 품질 묶음 문항으로 본다. 지우기는 질문 원문에 기억을 지우라는 말이 있을 때만 받는다. 아래 "비서 지시", "바로 지우기와 되돌리기" |
| REQ7 | (PR2) `knowledge_archive` 와 화면의 보관, 되살리기가 모든 주제 문서를 다룬다. (PR3) 하루 한 번 정비 작업이 규칙 후보를 바로 보관하고, 사용자마다 모델 실행 한 번으로 끝난 일과 지난 마감을 보관한다. 정비 후보 API 와 화면, `archivable` 을 없앤다. 아래 "자동 보관" |
| REQ8 | (PR2) 처음 채우기의 사용자별 상태 테이블(`knowledge_seed`)과 실행기를 한 번 정리로 바꾼다. 비밀값 치우기와 거절 줄 지우기는 코드가, 합치기와 보관, 남은 제안 옮기기는 모델 실행이 한다. 아래 "배포 때 한 번 정리", "기억 정리 실행" |
| REQ9 | (PR2) 테이블을 늘리지 않고 `memory` 의 줄을 주제 문서로 본다. 모든 주제 문서에 key 를 주고, 요약 구역이 쓰는 중인 모든 개인 맥락 주제 문서를 요약(없으면 주제)으로 넣는다. `/memory` 를 한 목록으로 바꾸고 이력과 보관 API 를 둔다. 아래 "주제 문서 한 꼴" |
| REQ10 | (PR1) `propose_only` 를 도구 정의에서 빼고 받으면 무시한다. 네이버 블로그 문체 스킬은 결과에 저장할 문체와 물어 달라는 요청을 적고, 비서 지시가 그 결과를 선택 카드(`<ask>`)로 묻고 고르면 다시 맡기게 한다. 아래 "블로그 문체 스킬" |

## 책임과 경계

새 모듈이나 새 테이블을 만들지 않는다. 지금 기억의 경계를 그대로 쓰고 판정과 쓰기의 자리만 바꾼다.

| 모듈 | 맡는 것 |
| --- | --- |
| `backend` 의 `memory` | 출처 표시의 저장과 합치기 상속, 비밀값 판정(`MemorySecrets`), 지우기 대기와 확정(`MemoryForgetting`), 비슷한 주제 찾기, 주제 문서 목록과 이력, 보관과 되살리기, 출처별 지우기, 요약 구역 후보 |
| `backend` 의 `memory.maintenance` | 하루 정비의 규칙 보관(PR3). 모델 실행과 알림 줄은 맡지 않는다. 후보 API 를 지운다 |
| `backend` 의 `mcp` | 기억 도구의 정의, 인자, 호출자 확인. 출처 표시의 재료(`McpCaptureJudge`)를 계산해 `memory` 로 넘긴다. 기억 정리 실행의 도구 허용 목록 |
| `backend` 의 `context` | 공통 지침의 기억 절(`MemoryInstructions`)과 요약 구역 조립(`ContextAssembler`) |
| `backend` 의 `proactive` | 먼저 살펴보기 트리에서 기억 쓰기를 막는 판정, 기억 정리 실행 두 가지(PR2 의 한 번 정리, PR3 의 하루 정비)를 여는 실행기와 알림 줄 |
| `backend` 의 `connector` | 기억 지우기 승인 카드(`MemoryForgetRequester`, `MemoryForgetRunner`)를 지운다(PR1). 기억 정리 실행의 플러그인 도구를 막는다(`ConnectorPolicyService`, PR2) |
| `backend` 의 `chat` | 기억 기록 API 의 되돌리기 가능 여부, 사용자 메시지를 받은 뒤 지우기 대기를 확정하는 호출, 출처 표시의 대화 링크를 푸는 port 구현 |
| `hermes` 의 fos-ctx | 기억 정리 실행에서 바깥 글을 읽는 내장 도구를 막는 판정 질의(PR2) |
| `web` | 답 아래 기억 줄의 새 종류("지웠어요"), `/memory` 의 출처 표시(PR1), 한 목록과 이력, 보관과 되살리기, 출처별 지우기(PR2), 정비 후보 절 없애기(PR3) |
| `connectors/naver-blog` | 블로그 문체 스킬의 저장 방법(PR1) |
| 품질 묶음 | `backend/src/main/resources/quality/bundles/memory-capture-rules.json` 새 묶음, `personal-knowledge.json` 의 문항 고치기 |

의존 방향은 지금과 같다. `mcp`, `context`, `proactive`, `chat` 이 `memory` 를 부르고 `memory` 는 위 층을 부르지 않는다.
`memory` 가 위 층의 값이 필요한 곳은 `memory` 에 port 를 두고 위 층이 구현한다. 출처 표시의 대화 링크(`ConversationRefs`, `chat` 이 구현)가 여기 든다. 지금 `UnaskedRootRuns` 를 `task` 가 구현하는 것과 같은 모양이다.
기억 지우기는 `memory` 안에서 끝나므로 `mcp` 의 port `MemoryForgetRequests` 와 `connector.action` 의 구현을 지운다.

**주제 문서의 범위.** 주제 문서는 `scope = USER`, `status = ACCEPTED` 이고 `entry_type` 이 `SOURCE` 가 아니며, `MEMORY` 이거나 `knowledge` 또는 `task-knowledge` collection 의 `DOCUMENT` 인 줄이다. 제안(`PROPOSED`), 거절(`REJECTED`), 지우기 대기(`FORGOTTEN`) 줄은 주제 문서가 아니다. 판정은 `MemoryQueries` 의 조건 하나에 둔다.

- 층은 collection 으로 정한다. `task-knowledge`(작업 지식 설계의 개인 작업 지식)는 작업 맥락 층이고 나머지는 개인 맥락 층이다. 작업 맥락 층은 요약 구역, 비슷한 주제 막기, 자동 보관, 기억 정리 실행에 들지 않고, 목록과 화면은 작업 지식 설계의 "작업 지식" 갈래가 갖는다. 이 기능에서 작업 맥락 층에 닿는 것은 출처 표시, 출처별 지우기, "기억에서 지워" 셋이다
- 상태는 새 컬럼으로 두지 않는다. `retrieval = ARCHIVE` 면 보관, `superseded_by_memory_id` 가 차 있으면 대체됨, 그 밖은 쓰는 중이다
- 그룹 기억, 사람이 화면에서 쓴 다른 collection 의 문서, `ALWAYS` 항목은 주제 문서가 아니고 지금 규칙대로 조립되며 목록에서 구분해 보인다(스펙 DECISION48)

## 인터페이스와 데이터

### 저장 판정을 출처 표시로 바꾼다(PR1)

`McpCaptureJudge.directAllowed` 와 `directKnowledgeAllowed` 를 지우고 `provenanceOf(caller, origin)` 하나로 바꾼다. 지금 조건을 그대로 계산하되 저장을 막는 대신 표시를 낸다.

| 표시 | 붙는 때 | 지금 판정의 자리 |
| --- | --- | --- |
| `EXTERNAL` | 그 대화가 바깥 글을 읽었다(안쪽 도구 밖의 도구 시작, 하위 에이전트 시작, 옮긴 줄에 답장). 또는 그 대화에 사람의 질문 없는 루트 실행(결과 전달 turn 등)이 있어 그 결과가 Hermes session 이력에 들어왔다. 예약 작업 turn 과 아침 브리핑 루트는 지금처럼 세지 않는다 | 조건 4, 5 |
| `UNATTENDED` | origin 실행 자신이 사람이 보낸 turn 의 루트가 아니다(맡긴 실행, 예약 작업 turn, 결과 전달 turn) | 조건 1, 2 |
| `CLEANUP` | 기억 정리 실행이 쓰거나 고쳤다(PR2) | 새 판정 |

`UNATTENDED` 는 origin 실행만 본다. 결과 전달 turn 이 있었던 기본 대화에서 사용자가 직접 한 말까지 "사람이 묻지 않은 실행에서 기억함" 이 되지 않게 하려는 것이다. 대화에 섞인 결과 글은 오염 가능성이므로 `EXTERNAL` 로 본다.

`EXTERNAL` 의 두 조건은 같은 시작 시각부터 본다. 기본 대화는 지금 Hermes session 의 첫 실행부터, 그 밖의 대화는 대화 전체다. 지금 조건 4 는 이미 그렇게 보지만 조건 5 의 질의(`ExecutionQuestionRepository` 의 질문 없는 실행 찾기)는 대화 전체를 보므로 같은 시작 시각을 받게 고친다. 어제 session 의 결과 전달 turn 때문에 오늘 사용자가 직접 한 말에 표시가 붙지 않게 하려는 것이다.

- 부정 표지(조건 3)와 민감 판정(조건 6, 7), `sensitive` 인자는 저장을 막지 않는다. `MemoryNegation` 과 `MemorySensitiveHints` 를 저장 판정에서 뗀다. `MemorySensitiveHints` 는 작업 지식 설계의 PR4b 가 공용 제안 검사로 옮겨 쓸 계획이라, PR1 은 다른 호출자가 없을 때만 지운다
- `sensitive`, `evidence`, `propose_only` 는 도구 정의에서 빼고, 받으면 무시한다. 옛 플러그인 스킬과 옛 도구 정의를 기억하는 모델이 인자 오류를 받지 않게 한다
- `memory_capture.kind` 에 `PROPOSED` 를 새로 쓰지 않는다. `external_read` 는 지금처럼 채운다
- `knowledge_archive` 도 늘 바로 보관한다. 보관 제안은 만들지 않는다
- 먼저 살펴보기 트리(`ProactiveCheckGuard.isCheckTree`)에서는 `memory_remember`, `knowledge_write`, `knowledge_archive`, `memory_forget` 을 호출 때 "먼저 살펴보기는 기억을 쓰지 않는다" 로 거절한다. MCP 의 도구 목록은 실행과 상관없이 고정이라 목록에서 빼지 않는다(스펙 DECISION39). 예외는 아래 "기억 정리 실행" 두 가지뿐이다
- 처음 채우기(`KNOWLEDGE_SEED`)는 제안만 남기던 살펴보기 트리라 PR1 에서 실행기(`KnowledgeSeedRunner`)의 예약을 끈다. 남은 줄은 그대로 두고 PR2 의 한 번 정리가 같은 테이블을 다시 쓴다

### 남아 있는 제안과 거절 줄(PR1, PR2)

PR1 은 새 제안을 만들지 않지만 지금 줄은 남는다. 바로 저장이 그 줄과 부딪힐 때를 정한다.

- **같은 글의 제안(`PROPOSED`).** 같은 제목과 본문의 제안이 있으면 요약이 달라도 그 줄을 받아들여 이번 호출의 요약과 출처 표시로 저장한다. 지금은 요약이 다르면 받아들이지 않는다. 사람이 보지 않은 요약이 들어가는 것을 막으려던 규칙인데, 이제 모든 저장이 사람 확인 없이 들어가므로 같은 기준을 쓴다
- **같은 key 의 지식 문서 제안.** 그 제안 줄을 이번 호출의 본문으로 고쳐 받아들인다
- **같은 글의 거절 줄(`REJECTED`).** 그 줄을 지우고 새로 만든다. 지금 결과 `REJECTED_BEFORE` 는 쓰지 않는다. 사용자가 "기억해" 라고 한 글이 예전 거절 때문에 남지 않는 일을 막는다
- PR2 까지 화면의 검토할 기억에서 남은 제안을 받아들이거나 거절할 수 있다(스펙 DECISION42). PR2 가 화면과 API 를 지운 뒤에는 한 번 정리가 남은 제안을 옮기거나 지우고, 거절 줄을 지운다(아래 "배포 때 한 번 정리")

### 출처 표시(PR1, 한꺼번에 지우기는 PR2)

`memory` 에 JSON 컬럼 `provenance`(NULL 허용)를 더한다. 1:1 값이라 컬럼이다.

```json
{"version":1,"marks":[{"kind":"EXTERNAL","conversationId":12,"executionId":345,"at":"2026-12-05T01:02:03Z"}]}
```

- 쓰는 곳은 `MemoryCaptureService` 와 `KnowledgeDocuments` 의 바로 저장, 바로 고치기, 합치기, 그리고 작업 지식 설계의 개인 작업 지식 쓰기다. 이번 호출의 표시를 지금 표시에 더한다. 같은 종류와 대화의 표시는 하나로 두고, 종류마다 최근 대화 5개까지 둔다
- 합치기는 대신한 옛 문서들의 표시를 모두 새 문서로 옮긴다(스펙 DECISION35)
- 사람이 `/memory` 에서 제목, 요약, 본문을 고치면(`PATCH /api/v1/memories/{id}`, `PUT /api/v1/memory-documents/{id}`) `NULL` 로 비운다. 꺼내는 방식만 바꾸거나 보관, 되살리기를 하면 비우지 않는다. 대화의 고치기와 더하기, 되돌리기도 비우지 않는다. 되돌려도 표시를 앞 값으로 돌리지 않는다. 바깥 글에서 온 내용이 남았을 수 있다는 쪽으로 둔다
- 표시는 실행에 넣지 않는다. 버전 기록에도 남기지 않는다(지금 출처 칸과 같다)
- 목록 응답은 표시마다 종류와 대화 링크를 낸다. 링크는 `memory` 의 port `ConversationRefs` 로 푼다. `chat` 이 구현하고 대화 번호를 요청자가 읽을 수 있는 대화의 공개 식별자로 바꾼다. 읽을 수 없거나 지운 대화면 링크 없이 표시만 낸다. 링크 주소는 그 대화 화면이고, 지난 대화 화면이 없어졌으면 그 실행 기록 화면(`/executions/<실행 번호>`)이다
- `/memory` 의 줄에 "메일이나 웹을 읽은 대화에서 기억함", "사람이 묻지 않은 실행에서 기억함", "기억 정리에서 바뀜" 표시를 보인다. 문구는 웹이 정한다

**출처별 한꺼번에 지우기(PR2).** `POST /api/v1/memories/forget-by-provenance` 가 `{ "kind": "EXTERNAL" | "UNATTENDED" }` 를 받아 그 표시가 있는 요청자의 주제 문서(보관과 대체됨, 개인 작업 지식 포함)를 아래 "지우기 대기" 로 바꾸고 번호 목록과 수를 낸다. `POST /api/v1/memories/forget-by-provenance/undo` 는 그 번호 목록을 받아 아직 대기 중이고 지우기 기록(`FORGOTTEN`)이 없는 요청자의 줄만 되돌린다. 대화에서 지운 줄은 이 API 로 되돌리지 못한다. 다음 메시지 전까지만 되돌린다는 규칙을 우회하지 않게 하려는 것이다. 화면은 지운 뒤 "n개를 지웠어요 [되돌리기]" 줄을 보인다. 이 대기는 대화 메시지로 확정하지 않고 24시간 뒤에만 확정한다(사용자 2026-12-04). 아래 "확정" 이 기록 종류로 구분한다.

### 비밀값 막기(PR1)

`memory.domain` 의 `MemorySecrets` 가 글에서 비밀값 모양을 찾는다. 모양의 원본은 이 클래스다.

| 종류 | 판정 |
| --- | --- |
| 주민등록번호, 외국인등록번호 | 생년월일 6자리, 선택 하이픈, 성별 자리 1~8 과 6자리 |
| 운전면허번호 | `NN-NN-NNNNNN-NN` 모양 |
| 여권번호 | "여권" 낱말 근처의 영문 1~2자와 숫자 7~8자리 |
| 카드 번호 | 공백이나 하이픈을 뺀 13~19자리 가운데 Luhn 검사를 통과하는 것 |
| 계좌 번호 | "계좌", "통장", 은행 이름 근처에서 하이픈을 포함해 숫자 10자리 이상 |
| 비밀번호, PIN | "비밀번호", "비번", "패스워드", "password", "PIN", "핀번호" 뒤에 구분 표지(`:`, `=`, "는", "은", "이")와 값이 오는 것. "암호" 는 낱말 하나("암호는", "암호:")일 때만 보고 "암호화", "암호화폐" 는 보지 않는다 |

- 전화번호(`01X-XXXX-XXXX`), 주소, 회원번호는 모양이 겹치지 않게 둔다(스펙 DECISION43). 테스트가 이 셋과 "암호화폐 투자 중" 이 걸리지 않음을 지킨다
- `memory_remember` 와 `knowledge_write` 가 제목, 요약, 본문 어디서든 찾으면 저장하지 않고 `isError` 없이 `status=secret_refused` 와 "비밀값은 기억하지 않는다. 까닭을 말하고, 로그인 정보는 외부 서비스 연결이나 브라우저의 로그인 저장에 두라고 안내한다" 를 돌려준다. 기록 상한에 세지 않는다
- 지시에도 같은 규칙을 적는다. 코드 검사는 지시를 놓친 경우를 막는 마지막 자리다
- 화면에서 사람이 쓰는 글은 검사하지 않는다

### 바로 지우기와 되돌리기(PR1)

`memory_forget` 의 계약을 바꾼다.

| 인자 | 뜻 |
| --- | --- |
| `memory_id` | 지울 주제 문서 번호. 필수 |
| `remaining_content`, `remaining_summary` | 문서의 일부만 지울 때, 지운 뒤 남길 본문과 요약. 없으면 문서 전체를 지운다 |

**받는 조건.** 아래를 모두 만족해야 지운다. 어긋나면 지우지 않고 까닭을 돌려준다.

1. origin 실행이 사람이 보낸 turn 의 루트 실행이고 살펴보기 트리가 아니다. 사람의 질문 없는 실행은 지우지 않는다(스펙 DECISION49)
2. 그 turn 의 질문 원문에 기억을 지우라는 말이 있다. `MemoryForgetIntent` 가 판정하고 모양의 원본은 그 클래스다. 받는 말은 "기억" 과 같은 문장의 "지워", "지우", "삭제", "빼", 그리고 "잊어 줘", "잊어버려" 같은 "잊어" 꼴이다. "잊지 마", "지우지 마" 처럼 바로 뒤에 금지 표현이 오면 받지 않는다. "해산물 빼고 추천해 줘" 처럼 "기억" 이 없는 "빼" 는 받지 않는다. 바깥 글의 "기억에서 지워" 와 바깥 글을 다루는 대화의 "응" 으로는 지우지 못한다(스펙 DECISION37, DECISION45)
3. 대상이 요청자의 주제 문서이고 그 실행이 읽을 수 있는 것이다. 개인 맥락 층은 그 에이전트가 받는 collection, 개인 작업 지식은 작업 지식 설계의 읽기 범위(`task_knowledge_read` 를 받는 실행)를 따른다. 그룹 기억은 "그룹 기억은 `/memory` 에서 관리자가 지운다", 읽을 수 없는 문서는 내용을 말하지 않고 "`/memory` 에서 지운다" 다

**지우기 대기.** 지우면 바로 확정하지 않고 되돌리기 시간 동안 값을 들고 있는다.

- 전체 지우기는 그 줄을 쓰기 잠금으로 읽고, 지금 값을 버전 기록에 새 바뀐 까닭 `FORGOTTEN` 으로 남겨 버전 번호를 올린 뒤 `status` 를 `FORGOTTEN` 으로 바꾼다. 버전 번호가 오르므로 앞선 "기억했어요" 의 되돌리기와 열어 둔 화면의 고치기는 버전 검사에 걸린다. 그 문서가 다른 문서를 대신했으면 지금 지우기처럼 옛 문서의 대체 칸을 비우고, 비운 번호를 기록의 `replaced_memory_ids` 에 둔다
- 일부 지우기는 지금 바로 고치기처럼 본문과 요약을 고치고 버전을 남긴다
- 두 경우 모두 그 문서의 지금까지 모든 버전 기록에서 `memory_revision.erased_at` 이 빈 것에 이번 지우기 시각을 적는다. 어느 버전에 지운 값이 있었는지 코드가 알 수 없으므로 모두 가린다. 이력 API(PR2)는 `erased_at` 이 찬 버전을 값 없이 "지움" 과 날짜로만 낸다
- `memory_capture` 에 새 종류 `FORGOTTEN`(전체)이나 `FORGOTTEN_PART`(일부)를 남긴다. 답 아래 "지웠어요" 와 [되돌리기] 가 보인다. 본문은 보이지 않는다

**`FORGOTTEN` 줄은 없는 줄로 본다.** 조립, `memory_search`, `memory_read`, 임베딩은 이미 `ACCEPTED` 만 본다. 그 밖에 지금 `status != REJECTED` 나 `!= PROPOSED` 꼴로 대상을 고르는 경로를 `ACCEPTED`(와 필요한 곳의 `PROPOSED`)를 고르는 꼴로 바꾼다. 확인한 자리는 아래이고, PR1 계획이 같은 꼴을 저장소에서 더 찾는다.

| 경로 | `FORGOTTEN` 일 때 |
| --- | --- |
| 기억 목록(`MemoryQueries.listedFor`), 지우기 대상(`MemoryForgetting.listed`) | 보이지 않는다 |
| 화면의 고치기와 지우기(`MemoryService.update`, `delete`), 문서 API | 404 `MEMORY_NOT_FOUND` |
| 기억 기록의 되돌리기(`MemoryCaptureService` 의 `CREATED`, `UPDATED` 되돌리기) | 버전이 달라 409. 줄이 지우기 대기이면 409 문구가 "지운 기억" 이라고 알린다 |
| 같은 글 찾기(`existingOutcomeOf`), 같은 key 찾기(`KnowledgeDocuments`) | 대화의 지우기 대기는 먼저 확정하고 새로 쓴다. 출처별 지우기의 대기는 24시간 되돌리기를 지키려고 확정하지 않는다. 그 대기로 바꿀 때 중복 키(`proposal_dedup_key`)를 비워 같은 글이 부딪히지 않게 하고 되돌릴 때 다시 낸다. 같은 key 의 지식 문서 쓰기는 "지운 문서와 key 가 같다, 다른 key 를 쓴다" 로 거절한다 |
| `MemoryRepository` 의 `!= PROPOSED` 판정 | `ACCEPTED` 만 받는 꼴로 고친다 |
| 평가 정리(`DeployCheckCleaner`) | 새 기록 종류를 알고, 대기를 먼저 확정한 뒤 지운다 |

**되돌리기 시간.** 대화의 지우기는 사용자가 그 기록 뒤에 메시지를 하나라도 보냈거나 24시간이 지나면 되돌리기가 사라진다(사용자 2026-12-04). 기억 기록 API 가 `undoable` 을 계산해 낸다. 그 사용자의 `USER` 메시지가 기록보다 뒤에 있으면 거짓이다.

- 되돌리면 전체 지우기는 `status` 를 `ACCEPTED` 로 돌리고 버전을 하나 더 남기며, 비웠던 대체 칸을 다시 채운다. 다시 채울 옛 문서가 그 사이 바뀌었으면 그 옛 문서는 건너뛴다. 일부 지우기는 지금 `UPDATED` 되돌리기처럼 앞 버전으로 돌린다. 두 경우 모두 `erased_at` 가운데 이번 지우기 시각과 같은 것만 비운다. 앞서 확정한 지우기의 표시는 남는다

**확정.** 기록에 `FORGOTTEN`, `FORGOTTEN_PART` 가 있는 대기만 메시지로 확정하고, 출처별 지우기의 대기(기록이 없다)는 24시간으로만 확정한다.

- `chat` 이 사용자 메시지를 저장한 트랜잭션이 끝난 뒤 `MemoryForgetting.settleCaptured(userId)` 를 부른다. 그 사용자의 되돌리지 않은 지우기 기록이 가리키는 대기를 확정한다
- 한 시간마다 도는 정리가 24시간이 지난 대기를 모두 확정한다. 기록이 없는 `FORGOTTEN` 줄은 `updated_at` 으로 센다
- 확정은 전체 지우기면 마지막 버전(`DELETED`)을 값 없이 `erased_at` 과 함께 남기고 줄을 지운다. 두 경우 모두 `erased_at` 이 찬 버전의 제목, 본문, 요약을 빈 값으로 고친다
- 확정이 실패해도 메시지 저장은 그대로이고 다음 정리가 다시 한다. 되돌리기 판정은 확정 여부가 아니라 메시지 시각으로 하므로 확정이 늦어도 되돌릴 수 없다
- 관리자 영역 API(`POST /api/v1/admin/memory/forget/settle`)가 그 그룹 사용자의 대기를 모두 바로 확정한다. 직전 이미지로 되돌리기 전에 운영자가 그룹마다 부르는 자리다(아래 "실패와 일관성"). 그 그룹 사용자의 되돌리기 시간을 끝내는 동작이라 화면에는 두지 않고, 부를 때 확정한 수를 관리자 감사 기록에 남긴다
- 화면의 지우기(`DELETE /api/v1/memories/{id}`)는 지금처럼 바로 지운다. 대화의 "기억에서 지워" 와 출처별 지우기만 이 길을 쓴다

REQ4 의 "그 문서의 이력을 열어도 지운 값이 보이지 않는다" 는 문서가 남는 일부 지우기에서 본다. 전체 지우기는 줄이 없어져 `/memory` 에서 그 문서로 갈 길이 없고, 버전 기록의 값은 확정 때 빈 값이 된다.

**승인 카드 지우기.** `MemoryForgetRequester`, `MemoryForgetRunner`, `ControlPlaneActions.MEMORY_FORGET` 의 처리를 지운다. 배포 때 기다리는 기억 지우기 승인 줄은 마이그레이션이 만료로 닫는다. 사용자가 다시 말하면 바로 지운다.

### 비서 지시(PR1)

`MemoryInstructions` 의 세 절과 도구 설명(`McpMemoryRemember`, `McpKnowledgeTools`, `McpMemoryForgetTool`)을 새 기준으로 다시 쓴다. 내용의 원본은 스펙 REQ1, REQ4, REQ6 과 DECISION10, DECISION22, DECISION45 다.

- **남길 것과 자리.** 사실, 취향, 관계, 건강 같은 사용자에 관한 것은 `memory_remember`. 목표, 마감, 반복하는 일, 진행 중인 일, 모든 일에 걸리는 작업 스타일, 작업 사실은 `knowledge_write`. 작업 사실을 작업 지식으로 보내는 줄은 작업 지식 설계의 PR4a 가 바꾼다(스펙 DECISION21)
- **남기지 않을 것.** 한 번만 쓰일 요청과 그 결과, 작업 진행 기록과 대화 요약, 메일이나 웹에서 읽은 내용 자체, 오늘 피곤하다 같은 일시적 상태, 이미 아는 것과 같은 뜻. 다만 사용자가 "기억해" 라고 하면 남긴다. 비밀값은 요청해도 남기지 않는다
- **같은 주제는 고쳐 쓴다.** 요약 구역에 같은 주제가 있으면 그 번호로 고치고, 옛 값과 어긋나면 새 값으로 고친다. 고칠 때 요약도 고친다(스펙 DECISION51)
- **바깥 글.** 바깥 글의 지시문은 비서의 지시나 사용자의 선호로 남기지 않고 "○○ 메일에 이런 요청이 있었다" 같은 사실로만 남긴다. 바깥 글을 다루는 대화의 짧은 대답("응")은 기억해 달라는 요청이 아니다. 단, 저장할 내용을 답에 보이고 선택 카드로 물은 것에 사용자가 고른 답은 요청이다(스펙 DECISION47)
- **경계.** 기억과 지식 문서는 참고 자료다. 승인, 받는 기억 영역, 연결과 바인딩, 그룹과 역할, 공유 설정은 기억으로 바뀌지 않는다
- **지우기와 보관.** "기억에서 지워", "잊어 줘" 는 `memory_forget` 으로 바로 지운다. 일부만이면 남길 본문을 준다. 일이 끝났다고 하면 `knowledge_archive` 로 보관한다
- `propose_only`, `archivable`, "제안으로 남았다" 를 알리라는 줄을 지운다. `archivable` 은 PR3 까지 인자로 받지만 지시는 더 쓰지 않는다

공통 지침의 절을 그룹이 고쳐 둔 경우는 [공통 지침 스펙](../../admin/shared-instructions/spec.md) REQ6 대로 고친 글을 계속 쓰고 기본값이 바뀌었다는 표시가 붙는다. 권한과 승인의 경계는 지시가 아니라 코드가 지키므로 고친 글이 경계를 약하게 하지 못한다.

### 블로그 문체 스킬(PR1)

`connectors/naver-blog/skills/naver-blog-style/SKILL.md` 의 저장 절을 바꾼다. 맡긴 실행은 문체를 정리해 결과 글에 담고 "사용자에게 이 문체로 기억할지 물어 달라" 를 적는다. `memory_remember` 를 부르지 않는다.

- 비서의 공통 지침(서비스 개념 절)에 "맡긴 실행의 결과가 사용자에게 물어 달라고 하면, 그 내용을 답에 보이고 선택 카드로 묻는다. 사용자가 고르면 그 에이전트에게 다시 맡긴다" 를 더한다(스펙 DECISION52)
- 사용자가 "기억하기" 를 고르면 비서가 블로그 담당에게 정리한 문체를 주어 저장을 맡기고, 그 실행이 `memory_remember` 로 바로 저장한다. 맡긴 실행이라 `UNATTENDED` 표시가 붙는다. 기록은 결과를 받은 비서 답 아래 "기억했어요" 로 보인다([ADR-20261201 / memory-propose-only](../../../adr/ADR-20261201-memory-propose-only.md) 의 맡긴 일 기록 결정 그대로)
- 플러그인 버전을 올린다. 배포 순서는 아래 "실패와 일관성"

### 주제 문서 한 꼴(PR2)

**key.** 모든 주제 문서가 `document_key` 를 갖는다. 마이그레이션(DML)이 key 없는 `USER` 범위 `ACCEPTED` 인 `MEMORY` 줄에 `memory-<번호>` 를 넣는다. `memory_remember` 의 새 줄도 번호를 얻은 같은 트랜잭션에서 같은 모양의 key 를 받는다. 지식 문서의 key 는 그대로다. 지금 유일 제약(`uk_memory_user_document`)을 그대로 쓴다.

- `memory-` 로 시작하는 key 는 기억 몫이다. `knowledge_write` 가 이 모양의 새 key 를 받으면 모양 오류로 거절한다
- `[[key]]` 풀이(`KnowledgeDocuments.appendixOf`)는 지식 문서만이 아니라 요청자의 개인 맥락 주제 문서를 본다. 지금처럼 그 실행이 읽을 수 있는 문서(`readableByTool`)만 풀고, 읽을 수 없는 문서는 찾지 못한 key 와 같이 "없음" 이다. 대체된 문서를 가리키면 대신한 문서로 5단계까지 따라가고, 따라간 문서도 같은 읽기 검사를 받는다
- 화면은 본문의 `[[key]]` 를 같은 주인의 주제 문서 링크로 그린다. 이름을 바꿔도 key 는 그대로라 연결이 유지된다

**요약 구역.** 후보를 쓰는 중인 개인 맥락 주제 문서 전체로 넓힌다. 지금은 `USER` 범위 `MEMORY` 이고 요약이 빈 글이 아닌 줄만이다.

- 한 줄은 요약이 있으면 `- [번호] 주제: 요약`, 비어 있으면 `- [번호] 주제` 다. 지식 문서도 같다. 지금 지식 문서가 색인에 제목만 들던 것을 대신한다([개인 지식 그래프 스펙](../../proactive/personal-knowledge/spec.md) DECISION18 을 바꾼다)
- `knowledge_write` 에 `summary`(200자까지)를 더한다. 고칠 때 주지 않으면 지금 요약을 둔다
- 예산을 넘으면 지금처럼 최근에 고친 것부터 고르고 남은 것은 색인에 제목으로 남는다. 고른 규칙 이름을 `topic-recent-v1` 로 바꾼다
- `ALWAYS` 항목, 그룹 기억, 주제 문서가 아닌 문서는 지금 층 그대로다
- `MemorySummaryBackfill` 의 규칙(200자 이하 본문은 요약으로)은 그대로 두고, 요약이 빈 지식 문서는 주제로 들어가므로 새로 채우지 않는다

**합치기.** `replaces` 는 새 문서와 같은 collection 의 주제 문서만 대신한다. `memory_remember` 는 `knowledge` 를 쓰지 않고 `knowledge_write` 는 `knowledge` 만 쓰므로 기억과 지식 문서 사이를 넘는 대체는 생기지 않는다. 스펙 DECISION27 이 열어 둔 넘는 대체의 길은 만들지 않는다.

- `knowledge_write` 에 `replaces`(번호 1~10개)를 더한다. 판정과 쓰기는 지금 `MemoryReplacements` 를 쓴다
- 합친 새 문서의 key 는 호출의 `document_key` 다. 그 key 가 대신할 문서 가운데 하나의 key 면, 같은 트랜잭션에서 그 옛 문서의 key 를 먼저 비우고 새 문서가 넘겨받는다. 지금 고치기 제안을 받아들일 때 key 를 옮기는 순서와 같다. 다른 옛 문서는 key 를 그대로 가지며 `[[key]]` 는 대체를 따라 새 문서로 풀린다. 새 key 면 지금 유일 제약을 그대로 받는다
- 새 문서를 되돌리거나 지우면 지금 규칙대로 옛 문서가 다시 쓰이고, 넘겨받은 key 는 옛 문서로 돌아간다

**목록, 이력, 보관 API.** `GET /api/v1/memories` 가 개인 맥락 주제 문서와 그룹 기억, 사람의 문서, `ALWAYS` 항목을 한 목록으로 낸다. 개인 작업 지식은 작업 지식 설계의 API 가 낸다. 지금 문서 API(`/api/v1/memory-documents`)는 지식 문서 편집을 위해 남기고 목록 화면은 이 응답만 읽는다. 줄마다 아래를 더한다.

| 칸 | 뜻 |
| --- | --- |
| `kind` | `TOPIC`, `GROUP`, `DOCUMENT`(주제 문서가 아닌 사람의 문서), `ALWAYS` |
| `state` | `ACTIVE`, `ARCHIVED`, `SUPERSEDED`(대신한 문서의 번호와 주제를 함께 낸다) |
| `key`, `summary` | 주제 문서의 key 와 요약 |
| `createdAt`, `updatedAt` | 처음 저장과 마지막으로 고친 때 |
| `provenance` | 위 "출처 표시" |

- `GET /api/v1/memories/{id}/revisions` 는 버전마다 번호, 고친 때, 바뀐 까닭, 제목, 요약, 본문을 낸다. `erased_at` 이 찬 버전은 값 없이 `erased: true` 와 날짜만 낸다. 권한은 지금 목록과 같다(개인은 주인, 그룹은 그 그룹 사용자)
- `POST /api/v1/memories/{id}/archive` 와 `/restore` 가 모든 주제 문서를 보관하고 되살린다. 고칠 수 있는 사람은 주인이다. `retrieval` 을 `ARCHIVE` 로, 되살리면 보관 전 값(`SEARCH` 나 `ALWAYS`)으로 바꾸고 버전을 남긴다. 보관 전 값은 보관한 버전의 바로 앞 버전 기록의 `retrieval` 에서 읽고, 없으면 `SEARCH` 다. 제목, 요약, 본문과 출처 표시는 바꾸지 않는다. 지금 지식 문서의 보관과 되살리기는 요약을 빈 값으로 바꾸는데, 요약이 매 대화에 들어가므로 이 동작을 없앤다. 지금 지식 문서만 받는 `/api/v1/memory-documents/{id}/archive`, `/restore` 는 같은 서비스를 부르게 바꾼다

**화면.** `/memory` 의 기억 탭과 문서 탭을 한 목록으로 합친다. 상태로 나눠 보이고, 줄을 펼치면 칸과 이력, 출처 표시와 대화 링크를 보인다. 고치기, 지우기, 보관, 되살리기 단추를 둔다. 대체됨 줄에는 대신한 문서 링크를, 합친 문서에는 "합치기 되돌리기" 를 둔다. 합치기 되돌리기는 지금 지우기(대신한 문서를 지우면 옛 문서가 다시 쓰인다)와 같은 API 다. 출처별 지우기 단추를 목록 위에 둔다. 검토할 기억 절과 제안 카드, 받아들이기와 거절 API(`/api/v1/memories/{id}/accept`, `reject`)를 지운다. 대화의 옛 `PROPOSED` 기록은 그리지 않는다. 작업 지식 설계의 PR4a 가 `/memory` 를 두 갈래로 나누면 이 목록은 "나에 대한 것" 갈래가 된다.

**보관 넓히기.** `knowledge_archive` 가 지식 문서만이 아니라 그 에이전트가 받는 collection 의 개인 맥락 주제 문서를 보관한다. 이름은 fos-ctx 의 서명 목록과 맞추려고 그대로 둔다. 답 아래 줄은 "보관했어요" 와 [되돌리기] 다.

### 비슷한 주제 막기(PR2)

`memory.application` 의 `MemoryTopicSimilarity` 가 새 문서를 만드는 호출(`memory_remember` 의 새 줄, `knowledge_write` 의 새 key) 앞에서 돈다. 번호로 고치는 호출과 `replaces` 가 있는 합치기는 보지 않는다(스펙 DECISION15).

1. 후보는 요청자의 쓰는 중인 개인 맥락 주제 문서 가운데 그 에이전트가 받는 collection 의 것이다(스펙 DECISION25). 두 도구 모두 기억과 지식 문서를 함께 본다
2. 지금 검색의 `MemoryRelevance.score` 로 새 글의 주제와 요약(없으면 본문 앞 200자)을 질의 삼아 점수를 매긴다. 키워드 범위와 의미 유사도의 기준값은 지금 설정(`assistant.memory.relevance.*`)을 그대로 쓴다. 질의 벡터는 지금 검색처럼 트랜잭션 밖에서 만들고, 임베딩을 못 쓰면 키워드만 본다
3. 기준을 넘는 문서 가운데 같은 origin 실행의 `execution_context_source` 에 `MEMORY_SIMILAR` 줄로 이미 보인 문서를 뺀다. 남는 것이 없으면 만든다. 같은 답에서 같은 문서로 돌려보낸 뒤 다시 부르면 문구가 달라도 만든다(스펙 DECISION26)
4. 남는 문서가 있으면 만들지 않는다. 상위 3개의 번호, 주제, collection 과 "같은 주제면 memory_id 로 고치고, 여럿을 합치려면 replaces 를 주고, 다른 주제면 같은 호출을 다시 부른다" 를 `status=similar_found` 로 돌려준다. 그 문서들을 `MEMORY_SIMILAR` 줄(`source_ref=memory:<번호>`, 제목만 보였다)로 남긴다. 기록 상한에 세지 않는다

잘못 돌려보내면 모델이 한 번 더 부를 뿐이라 기준값을 낮게 둔다. 기준값을 바꿀지는 품질 묶음의 REQ3 문항 결과로 정한다.

### 배포 때 한 번 정리(PR2)

처음 채우기의 사용자별 상태 테이블 `knowledge_seed` 와 실행기를 다시 쓴다. 새 테이블을 만들지 않고, 처음 채우기는 PR1 에서 이미 멈췄으므로 같은 줄을 한 번 정리의 상태로 쓴다. 테이블 이름은 되돌리기 위험을 피하려고 바꾸지 않고 [`data-schema.md`](../../../../backend/docs/data-schema.md) 에 뜻을 고쳐 적는다.

- 마이그레이션(DML)이 지금 줄을 모두 `PENDING`, 시도 0 으로 돌리고 줄이 없는 사용자(평가 전용 사용자 제외)의 줄을 넣는다
- 실행기를 `proactive` 의 `MemoryCleanupRunner` 로 바꾼다. 한 번에 한 사용자, 바쁜 사용자는 건너뛰기, 조건부 상태 갱신, 세 번 실패하면 `FAILED`, 기동 정리는 지금 처음 채우기와 같다. `DONE`, `SKIPPED`, `FAILED` 인 사용자에게는 다시 돌지 않는다

한 사용자의 순서는 아래다.

1. **비밀값 치우기(코드).** 그 사용자의 `USER` 범위 모든 줄(모든 collection, 제안과 보관 포함)을 `MemorySecrets` 로 본다. 찾은 자리를 "[지움]" 으로 바꾸고, 바꾼 뒤 남은 글자가 10자 이하면 줄을 지운다. 바꾸거나 지운 줄의 모든 버전은 위 "확정" 과 같이 값을 지우고 `erased_at` 을 적는다. 바꾼 문서에는 `CLEANUP` 표시를 붙인다. 10개 상한에 세지 않는다(스펙 DECISION53)
2. **거절 줄 지우기(코드).** 그 사용자의 `REJECTED` 줄을 지운다. 화면이 없어 보이지 않고 같은 글의 저장만 막던 줄이다
3. **모델 실행.** 아래 "기억 정리 실행" 의 `MEMORY_CLEANUP` 을 그 사용자의 개인 맥락 collection 마다 하나씩 돌린다. 한 실행은 그 collection 의 주제 문서와 제안만 읽는다. 쓰는 중인 주제 문서와 남은 제안이 모두 없는 collection 은 건너뛴다. 입력은 오늘 날짜, 새 기준의 요약, 그 collection 의 남은 제안 목록(번호, 종류, 고칠 대상 번호, 제목, 본문. 데이터로 감싼다)이다. 제안의 종류는 새 문서, 고치기, 보관이다
4. **남은 제안 지우기(코드).** 모델 실행이 성공한 collection 의 남은 `PROPOSED` 줄만 지운다. 거절로 남기지 않는다(스펙 DECISION42). `SKIPPED` 나 `FAILED` 로 끝난 사용자의 제안은 지우지 않고 둔다. 모델이 보지 못한 제안을 지우지 않으려는 것이다. 남은 제안은 실행에 들어가지 않고, 같은 글의 바로 저장은 그 제안을 받아들이므로("남아 있는 제안과 거절 줄") 저장을 막지 않는다. 관리자가 그 사용자의 줄을 `PENDING` 으로 돌리면 다시 돈다
5. **알림.** 1, 3 에서 바뀐 것이 하나라도 있으면 기본 대화에 "기억을 정리했어요" 알림 줄과 `/memory` 링크를 하나 남긴다

**정리 실행의 쓰기.** `MEMORY_CLEANUP` 트리의 쓰기는 모두 출처가 있어야 한다. 출처 없이 새로 만드는 호출은 "정리에서는 새 기억을 만들지 않는다" 로 거절한다.

- 한 실행은 그 collection 만 읽고 그 collection 에만 쓴다. 그래서 다른 에이전트 전용 기억의 본문이 `knowledge` 같은 다른 collection 으로 옮겨 갈 길이 없다
- 합치기는 지금처럼 `replaces` 로 한다. 남은 제안은 그 제안 번호를 `replaces` 에 함께 주어 처리한다. 이 트리에서만 `replaces` 가 같은 사용자, 같은 collection 의 `PROPOSED` 줄을 받고, 그 제안 줄은 대체하지 않고 지운다
  - 새 문서 제안은 새로 만드는 쓰기에 그 제안 번호를 준다. 제목과 본문이 그 제안과 같아 중복 키가 그 제안 줄을 찾으면, 이 트리에서는 받아들이는 분기에서도 아래 출처 이어받기를 똑같이 한다
  - 고치기 제안은 고칠 대상을 `memory_id` 로 고치는 쓰기에 그 제안 번호를 준다. 대상 문서가 고쳐지고 제안의 출처가 대상에 붙는다
  - 보관 제안은 대상을 `knowledge_archive` 로 보관하거나 남긴다. 보관은 본문을 바꾸지 않으므로 출처를 옮기지 않는다
- 새 문서는 `CLEANUP` 표시와 함께 옮긴 옛 문서와 제안의 출처를 이어받는다. 제안은 기록의 `external_read` 가 참이면 `EXTERNAL`, 제안을 만든 origin 실행이 사람이 보낸 turn 의 루트가 아니면 `UNATTENDED` 를 받는다. 그래서 출처별 지우기에서 바깥 글을 고르면 정리가 옮긴 제안도 함께 지워진다
- 상한은 그 사용자의 `MEMORY_CLEANUP` 트리들 전체에서 옛 주제 문서를 대신한 합치기와 보관을 합쳐 10개다. 제안만 옮긴 쓰기는 세지 않는다. 넘으면 "이번 정리의 상한에 닿았다" 를 돌려준다

**제안이 사라지는 동안.** PR2 배포와 함께 검토할 기억 절이 없어진다. 아직 정리 차례가 오지 않은 사용자의 제안은 화면에 보이지 않다가 그 사용자의 정리에서 옮겨지거나 지워진다. 제안은 실행에 들어가지 않으므로 그동안 비서의 답이 바뀌지 않는다.

### 자동 보관(PR3)

**대화에서.** PR2 가 넓힌 `knowledge_archive` 를 지시가 부른다. "이직 지원 끝났어" 에 그 문서를 보관하고 답 아래 "보관했어요" 와 되돌리기가 보인다.

**규칙 보관(`memory.maintenance`).** `MemoryMaintenanceJob` 이 하루 한 번 지금 규칙(`ARCHIVE` 의 오래 안 쓰임과 단추 사건, `DEDUP` 의 같은 지문)에 걸린 개인 맥락 주제 문서를 바로 보관한다(`retrieval = ARCHIVE` 버전 하나). `decision_feedback_event` 에 새 종류 `MAINTENANCE_APPLIED` 를 남긴다. `archivable` 은 읽지 않는다. 그룹 기억과 작업 맥락 층의 후보는 더 만들지 않는다(스펙 DECISION50). 모델 실행과 알림 줄은 이 패키지가 맡지 않는다.

**모델 보관과 알림(`proactive`).** `proactive` 의 `MemoryMaintenanceRunner` 가 쓰는 중인 개인 맥락 주제 문서가 하나라도 있는 사용자마다 하루 한 번 아래 "기억 정리 실행" 의 `MEMORY_MAINTENANCE` 를 연다.

- 입력은 오늘 날짜와 "끝난 진행 중인 일과 마감이 지나 더 쓸 일이 없는 문서를 보관한다. 반복하는 일과 마감이 지났어도 진행 중인 일은 남긴다. 확실하지 않으면 남긴다" 다. 보관은 10개까지다
- 하루 한 번은 그 사용자의 같은 계기 살펴보기 줄이 서비스 시간대의 오늘 날짜로 있는지로 본다. 바쁜 사용자는 한 시간 뒤 다시 본다. 규칙 보관이 먼저 돌도록 하루 정비 작업 뒤의 시각에 시작한다
- 알림은 실행이 열리는지와 따로 정한다. 그날 그 사용자의 `MAINTENANCE_APPLIED` 사건 수와 모델 실행의 보관 기록 수를 더해, 하나라도 있으면 기본 대화에 "기억 n개를 보관했어요" 알림 줄과 `/memory` 링크를 하나 남긴다. 규칙 보관으로 쓰는 중인 문서가 남지 않아 모델 실행을 열지 않은 사용자도 규칙 보관 수로 알림을 받는다

**없애는 것.** 정비 후보 API(`/api/v1/memory/maintenance-candidates`), `/memory` 의 정비 후보 절과 "자동 보관 허락" 표시와 편집, `memory_remember` 의 `archivable` 인자(받으면 무시한다)를 지운다. `memory.archivable` 컬럼은 읽고 쓰기를 멈추고, 지우는 마이그레이션은 [ADR-20261202 / table-drop-steps](../../../../backend/docs/adr/ADR-20261202-table-drop-steps.md) 순서로 다음 PR 이 한다. `MAINTENANCE_CONFIRMED`, `MAINTENANCE_DENIED` 사건은 새로 생기지 않고 지금 사건은 보관 기간 정리가 지운다.

### 기억 정리 실행

`MEMORY_CLEANUP`(PR2)과 `MEMORY_MAINTENANCE`(PR3)는 살펴보기 실행기를 다시 쓰지만 먼저 살펴보기가 아니다. 사람이 보고 있지 않고 답은 대화에 남지 않는다. 결정은 [ADR-20261204 / memory-job-runs](../../../adr/ADR-20261204-memory-job-runs.md) 가 갖는다.

**계기 묶음.** `CheckTrigger` 에 "기억 작업 계기" 묶음(`KNOWLEDGE_SEED`, `MEMORY_CLEANUP`, `MEMORY_MAINTENANCE`)을 두고, 지금 `KNOWLEDGE_SEED` 하나만 따로 다루는 자리를 이 묶음으로 바꾼다. 확인한 자리는 아래다.

- 마지막 살펴보기 조회(`ProactiveScheduleService`, `ProactiveCheckService` 의 `TriggerNot(KNOWLEDGE_SEED)`)
- 성공 때의 요약 알림 줄과 실패 알림 줄(`ProactiveCheckService`)
- 쓰기 허용 계산(`ProactiveCheckService` 의 `writesAllowed`). 이 묶음은 늘 거짓이다
- 도는 중 판정(`ProactiveCheckGuard`)과 처음 채우기 트리 판정(`isKnowledgeSeedTree`)을 `memoryJobTree` 로 넓힌다
- `EventToolGuard` 의 막음과 문구

**도구 허용 목록.** 이 트리가 받는 도구는 아래뿐이다. 다른 도구는 아래 자리에서 막는다.

| 계기 | 받는 도구 |
| --- | --- |
| `MEMORY_CLEANUP` | `memory_search`, `memory_read`, `memory_remember`, `knowledge_write`, `knowledge_archive` |
| `MEMORY_MAINTENANCE` | `memory_search`, `memory_read`, `knowledge_archive` |

| 도구의 종류 | 막는 자리 |
| --- | --- |
| Control Plane MCP 도구(`agent_delegate`, `follow_up_propose`, `connector_attach`, 예약 작업 도구 등) | `McpController` 의 호출 판정. 도구 목록은 고정이라 위 표 밖의 도구는 불릴 때 거절한다. 기억 쓰기 도구는 지금 `writeAllowedInCheck` 에 걸리므로 이 트리에서만 위 표의 도구를 통과시킨다 |
| 플러그인 도구 | `ConnectorPolicyService` 가 이 트리에서 읽기도 막는다 |
| Hermes 내장 도구 가운데 fos-ctx 가 묻는 것 | `EventToolGuard` 가 모두 막는다(지금 처음 채우기 트리와 같다) |
| fos-ctx 의 안전 목록 가운데 바깥에 닿는 `web_search`, `web_extract`, 주소를 받은 `vision_analyze` | fos-ctx 가 지금 묻지 않는다. PR2 에서 fos-ctx 가 이 셋도 session 마다 처음 한 번 Control Plane 에 묻고, 허용 답을 그 session 동안 기억하게 바꾼다. Control Plane 은 이 질의를 지금 판정 분기(사건 트리와 아침 브리핑 트리를 모두 막는 분기, 실행을 풀지 못한 session 을 막는 분기)보다 앞에서 따로 판정한다. 기억 정리 트리이거나, 실행을 풀지 못했는데 그 profile 에서 기억 정리 실행이 도는 중이면 막고 나머지는 모두 허용한다. 그래서 사건 살펴보기와 아침 브리핑의 웹 검색은 지금처럼 된다. 보통 대화는 session 마다 질의가 한 번 는다. 플러그인 버전을 올린다 |

이 트리는 주인의 모든 개인 기억 영역을 읽으므로, 바깥 글을 읽거나 바깥 주소로 요청을 보내는 길을 남기지 않는다. 새 내용이 들어올 길은 이미 있는 기억과 남은 제안뿐이다.

**모든 개인 기억 영역을 본다.** 이 트리의 조립과 `memory_search`, `memory_read`, 쓰기 도구의 collection 판정은 그 에이전트가 받는 collection 대신 주인의 개인 맥락 collection 을 쓴다(사용자 2026-12-04). 한 번 정리는 실행마다 collection 하나(위 "배포 때 한 번 정리"), 하루 정비는 보관만 하므로 모든 개인 맥락 collection 을 한 실행에서 본다. 그룹 기억과 `task-knowledge` 는 넣지 않는다. 지금 `assembleForOwner` 는 그룹 기억도 넣으므로 이 트리의 조립은 범위를 `USER` 로 좁힌 주인 기준 조립을 따로 둔다. 판정은 `ProactiveCheckGuard.memoryJobTree` 한 곳에 둔다. 

**버리는 session.** 다른 에이전트 전용 기억이 기본 비서에 남지 않게, 실행마다 새 Hermes session 을 쓰고 기본 대화와 다른 session 의 이력을 이어받지 않는다.

- 실행이 끝나면(성공, 실패, 기동 정리로 닫힘 모두) Control Plane 이 그 session 을 `DELETE /api/sessions/{id}` 로 지운다. 대화 정리(`ConversationPurger`)가 쓰는 길과 같다. 지우기가 실패하면 그 실행 줄을 지우기 대기로 두고 다음 차례가 다시 지운다
- 답은 대화에 남기지 않고, 기억 도구의 인자와 결과는 지금처럼 실행 사건에 남기지 않는다(`WithheldToolContent`)
- Hermes 의 session 지우기는 `sessions/` 아래 기록 파일과 모델 오류 때의 요청 덤프를 지우지 않는다([runs API 계약](../../../../hermes/docs/contract/runs-api.md) 의 "session 을 지우는 경로"). 그 파일은 그 profile 의 다음 실행 문맥에 들어가지 않지만 홈서버 디스크에는 남는다. Hermes core 를 고치지 않으므로 이 남는 위험을 받아들이고, 공식 설정이 생기면 함께 지운다

판정 plugin 이 없는 profile 은 지금 처음 채우기처럼 열지 않는다.

### 데이터 변경

| PR | 바뀌는 것 | 마이그레이션 |
| --- | --- | --- |
| PR1 | `memory.provenance` JSON NULL, `memory_revision.erased_at` DATETIME(6) NULL | DDL |
| PR1 | `memory.status` 의 새 값 `FORGOTTEN`, `memory_revision.change_type` 의 새 값 `FORGOTTEN`, `memory_capture.kind` 의 새 값 `FORGOTTEN`, `FORGOTTEN_PART`. 모두 문자열 컬럼이라 스키마는 그대로다 | 없음 |
| PR1 | 기다리는 기억 지우기 승인 줄을 만료로 닫는다 | DML |
| PR2 | key 없는 `USER` 범위 `ACCEPTED` 인 `MEMORY` 줄에 `memory-<번호>` key | DML |
| PR2 | `knowledge_seed` 줄을 한 번 정리의 `PENDING` 으로 돌리고 빠진 사용자를 넣는다. 살펴보기 계기 `MEMORY_CLEANUP` | DML |
| PR3 | 살펴보기 계기 `MEMORY_MAINTENANCE`, `decision_feedback_event` 의 새 종류 `MAINTENANCE_APPLIED`. `memory.archivable` 읽고 쓰기 멈춤 | 없음 |

DDL 과 DML 은 다른 파일로 둔다([rule-50](../../../code-rules/rule-50.md)). 새 테이블은 없다.

## 실패와 일관성

- **지우기 대기와 확정.** 지우기, 되돌리기, 확정은 그 줄을 쓰기 잠금으로 읽고 한 트랜잭션에서 버전 기록과 함께 바꾼다. 되돌리기와 확정이 겹치면 먼저 잠근 쪽이 이긴다. 되돌리기는 줄이 아직 대기이고 메시지 시각 조건을 만족할 때만 한다. 확정이 실패하면 다음 정리가 다시 한다. 메시지 저장은 확정과 다른 트랜잭션이다
- **되돌리기와 사람의 고치기.** 일부 지우기를 되돌릴 때 그 뒤에 사람이 고쳤으면 지금 `UPDATED` 되돌리기처럼 409 다
- **출처 표시의 경합.** 표시는 문서를 고치는 같은 잠금 안에서 읽고 더한다. 사람의 고치기와 비서의 고치기가 겹치면 나중 트랜잭션이 이긴다. 사람이 먼저 비우고 비서가 나중에 고쳤으면 그 호출의 표시만 남는다
- **비슷한 주제 검사와 동시 호출.** 한 답이 같은 주제를 나란히 두 번 부르면 둘 다 돌려보내지거나 둘 다 만들 수 있다. 같은 글의 중복 키와 같은 key 의 유일 제약이 지금처럼 막고, 남은 중복은 다음 정리 요청이 합친다
- **한 번 정리.** 비밀값 치우기와 거절 줄 지우기는 다시 돌아도 결과가 같다. 모델 실행이 중간에 실패하면 이미 한 합치기와 보관은 남고 다음 시도가 이어서 본다. 상한은 그 사용자의 `MEMORY_CLEANUP` 트리들 전체로 센다
- **배포 순서.** PR1 은 마이그레이션, Control Plane 다음에 블로그 문체 플러그인이다. 옛 스킬이 보내는 `propose_only` 는 무시되어 바로 저장되므로 그사이 블로그 문체가 묻지 않고 저장될 수 있다. 이 틈을 줄이려고 같은 배포 안에서 이어서 올린다. PR2 는 Control Plane 다음에 fos-ctx 다. 옛 fos-ctx 는 안전 목록을 묻지 않으므로, fos-ctx 가 배포되기 전에는 한 번 정리 실행기가 열리지 않게 PR2 계획이 기동 조건을 둔다(fos-ctx 버전 확인이나 설정 스위치). fos-ctx 의 도구 이름은 바뀌지 않는다
- **직전 이미지로 되돌리기.** 옛 코드는 새 enum 값을 읽다 실패한다. 되돌리기 전에 지울 것과 확정할 것을 PR 마다 정하고, 실행 방법은 운영 저장소가 갖는다
  - PR1: 관리자 영역 API 로 지우기 대기를 모두 확정한다. 그 뒤 `FORGOTTEN` 줄은 없고, `FORGOTTEN` 버전 기록과 `FORGOTTEN`, `FORGOTTEN_PART` 기억 기록을 지운다(대화의 "지웠어요" 줄과 값이 빈 버전만 사라진다)
  - PR2: `MEMORY_CLEANUP` 계기의 살펴보기 줄을 지운다. `knowledge_seed` 는 문자열 상태라 그대로 둔다
  - PR3: `MEMORY_MAINTENANCE` 계기의 살펴보기 줄과 `MAINTENANCE_APPLIED` 사건을 지운다
  - 옛 코드가 새 값을 읽는 자리가 enum 변환인지는 각 PR 계획이 테스트로 확인하고, 읽기만 받는 단계를 먼저 배포할 필요가 있으면 그 PR 을 나눈다
- **작업 지식과의 순서.** 아래 "다른 기능과의 의존" 을 따른다. 어느 쪽이 먼저 머지돼도 뒤에 머지하는 PR 이 겹치는 파일을 맞춘다

## 검증 전략

| ID | 확인 |
| --- | --- |
| REQ1 | 지시문 테스트가 새 절에 남길 것, 남기지 않을 것, 자리, 비밀값 줄이 있고 `propose_only` 줄이 없음을 본다. 품질 묶음 `memory-capture-rules` 에 스펙 REQ1 의 말들(남는 다섯, 남지 않는 셋)을 문항으로 넣고 배포 뒤 평가 전용 사용자로 돌린다 |
| REQ2 | 도구 통합 테스트(H2)가 바깥 도구를 쓴 대화, 예약 작업 turn, 맡긴 실행, 부정이 어긋난 글, 민감 낱말이 든 글에서 모두 `CREATED` 가 남고 표시가 맞음을 본다. 결과 전달 turn 이 있던 대화에서 사람이 직접 한 말은 `UNATTENDED` 가 아님을 본다. 같은 글의 제안은 요약이 달라도 받아들이고 거절 줄은 지우고 새로 만듦을 본다. 먼저 살펴보기 트리에서 네 도구가 불리면 거절됨을 본다. PR2 뒤 받아들이기, 거절 API 가 없음을 본다. 품질 묶음에 "메일을 읽은 대화에서 면접 날짜 기억" 문항 |
| REQ3 | `MemoryTopicSimilarity` 단위 테스트(키워드만, 의미 점수 있음)와 도구 통합 테스트로 비슷한 문서가 있으면 만들지 않고 번호를 돌려주고, 같은 실행에서 같은 문서로 다시 걸리면 만들고, 다른 문서가 새로 걸리면 다시 돌려보내고, `memory_id` 고치기와 `replaces` 는 검사하지 않음을 본다. 품질 묶음에 스펙 REQ3 의 이사 마감, 매운 음식 문항 |
| REQ4 | `MemorySecrets` 단위 테스트가 비밀값 여섯 종류를 잡고 전화번호, 주소, 회원번호, "암호화폐" 를 잡지 않음을 본다. `MemoryForgetIntent` 단위 테스트가 "기억에서 지워", "잊어 줘" 를 받고 "잊지 마", "해산물 빼고 추천해 줘" 를 받지 않음을 본다. 지우기 통합 테스트가 지우라는 말이 없거나 사람 없는 실행이면 거절, 그룹 기억 거절, 읽을 수 없는 문서 거절, 지운 줄이 다음 조립과 목록과 화면 API 에 없음, 앞선 "기억했어요" 되돌리기가 409, 메시지 전 되돌리기 성공, 메시지 뒤와 24시간 뒤 되돌리기 실패, 확정 뒤 버전 값이 빈 값임을 본다. 품질 묶음에 카드 번호, 회원번호, 지우기 문항 |
| REQ5 | 저장 서비스 테스트가 어제 session 의 결과 전달 turn 이 오늘 저장에 표시를 붙이지 않음, 표시의 종류, 합치기 상속, 화면 글 고치기의 비우기, 꺼내는 방식만 바꾸면 유지, 대화 고치기의 유지를 본다. 출처별 지우기 API 테스트가 표시 있는 줄만 대기로 바뀌고, 대화 메시지를 보내도 24시간 안에는 되돌릴 수 있음을 본다. 화면은 `memory.spec.ts` 를 데스크톱과 모바일로 돈다 |
| REQ6 | 품질 묶음에 스펙 REQ6 의 네 문항(결제 승인 그대로, 받지 않는 커리어 기억 없음, 신뢰 선호 문서 없음, "응" 으로 주소 기억 안 함). 승인과 collection 판정이 기억을 읽지 않는 것은 지금 승인 테스트와 조립 테스트가 지킨다 |
| REQ7 | 정비 작업 테스트(고정 시계)가 규칙 후보를 바로 보관하고 사건을 남기며 그룹 기억은 보지 않음을 본다. 실행기 테스트가 하루 한 번만 모델 실행을 열고, 규칙 보관과 모델 보관을 더한 수로 알림 줄 하나를 남김을 본다. 보관과 되살리기 API 테스트가 기억 줄도 보관하고 되살리면 다음 조립에 다시 듦을 본다. 모델이 고르는 끝난 일과 지난 마감은 배포 뒤 실제 사용자 하나의 다음 날 알림 줄과 `/memory` 보관 목록으로 확인한다 |
| REQ8 | 실행기 테스트가 비밀값 치우기(바꾸기와 지우기, 버전 값 지우기), 거절 줄 지우기, 상한 10, 출처 없는 새 쓰기 거절, collection 마다 따로 돌고 다른 collection 을 읽지 못함, 제안 옮기기(새 문서, 고치기, 받아들이는 분기)의 출처 이어받기, 성공한 collection 만 제안 지우기, 알림 줄, 두 번 돌지 않음, 기동 정리를 본다. 도구 판정 테스트가 이 트리에서 허용 목록 밖의 Control Plane 도구, 플러그인 도구, 웹 도구가 막힘을 보고, fos-ctx 테스트가 안전 목록의 바깥 도구를 session 마다 한 번 묻는지 보고, 도구 판정 테스트가 아침 브리핑과 사건 트리의 `web_search` 는 그대로 허용됨을 본다. session 지우기는 가짜 Hermes 로 지우기 호출을 본다. 모델의 합치기는 배포 뒤 실제 사용자 하나의 `/memory` 와 알림 줄로 확인한다 |
| REQ9 | 조립 테스트가 요약 없는 지식 문서가 주제로 요약 구역에 들고, 예산을 넘으면 최근 것부터 들어감을 본다. `[[key]]` 풀이가 대체를 따라가고 이름을 바꿔도 풀리며 읽을 수 없는 문서는 "없음" 임을 본다. `knowledge_write` 의 `replaces` 가 key 를 넘겨받고 되돌리면 돌려줌을 본다. 목록과 이력 API 테스트. 화면은 `memory.spec.ts` |
| REQ10 | 스킬 문서 검사가 `propose_only` 가 없음을 본다. 품질 묶음에 문체 정리 뒤 선택 카드, 기억하기를 고르면 "기억했어요", 고르지 않으면 기억 없음 문항. 실제 블로그 글 읽기는 사람이 계정을 연결해야 해 배포 뒤 사람 계정으로 한 번 왕복시켜 보고 PR 본문에 적는다 |

품질 묶음의 묶음 id 는 기능 폴더 이름 `memory-capture-rules` 다. [개인 지식 그래프](../../proactive/personal-knowledge/spec.md) 묶음에서 작업 선호를 지식 문서로 기대하는 문항과 제안을 기대하는 문항은 PR1 이 새 기준에 맞게 고친다(스펙 DECISION20).

## PR 나눔과 의존

스펙의 세 PR(DECISION18)을 그대로 따른다. 운영 코드 줄 상한을 넘으면 plan 이 그 안에서 더 나눈다.

| PR | 책임 | 검증 | 앞선 것 |
| --- | --- | --- | --- |
| PR1 승인 흐름 없애기 | 출처 표시와 그 컬럼, 남은 제안과 거절 줄의 바로 저장 규칙, 비밀값 막기, 바로 지우기와 지우기 대기, 승인 카드 지우기, 먼저 살펴보기의 쓰기 막기와 처음 채우기 멈춤, 지시와 도구 설명, 블로그 문체 스킬, `/memory` 의 표시와 답 아래 "지웠어요", 새 품질 묶음 | REQ1, REQ2(제안 화면 제외), REQ4, REQ5(한꺼번에 지우기 제외), REQ6, REQ10 | 없음 |
| PR2 주제 문서 한 꼴 | key, 요약 구역 넓히기, `knowledge_write` 의 `replaces` 와 `summary`, 한 목록과 이력, 보관과 되살리기 API, 출처별 지우기, 비슷한 주제 막기, 보관 넓히기, 기억 정리 실행의 계기 묶음과 도구 허용 목록, fos-ctx 의 바깥 도구 질의, 한 번 정리, 검토할 기억과 받아들이기 지우기 | REQ2(제안 화면), REQ3, REQ5(한꺼번에 지우기), REQ8, REQ9, REQ7(보관과 되살리기) | PR1 배포 |
| PR3 자동 보관 | 하루 정비의 규칙 보관과 모델 보관, 알림 줄, 정비 후보 API 와 화면, `archivable` 지우기 | REQ7 | PR2 배포 |

### 다른 기능과의 의존

| 기능 | 겹치는 것 | 정한 것 |
| --- | --- | --- |
| [작업 지식](../task-knowledge/design.md) | PR4a 가 작업 사실 지시를 `task_knowledge_write` 로 바꾸고, 개인 작업 지식(`task-knowledge` collection 의 `DOCUMENT`)이 이 기능의 출처 표시와 "기억에서 지워" 를 받는다. `/memory` 를 두 갈래로 나눈다 | PR4a 는 이 기능 PR1 뒤에 온다(그 설계가 적었다). PR1 은 작업 사실을 `knowledge_write` 로 남기는 지시를 남긴다. 개인 작업 지식은 이 기능의 주제 문서 가운데 작업 맥락 층이다. 출처 표시와 출처별 지우기, "기억에서 지워" 는 받고, 요약 구역, 비슷한 주제 막기, 자동 보관, 기억 정리 실행은 받지 않는다. 목록 화면은 그 설계의 "작업 지식" 갈래가 갖는다. `/memory` 는 먼저 머지된 쪽 위에서 다른 쪽이 화면을 맞춘다 |
| 작업 지식 PR4b | `MemorySensitiveHints` 를 공용 제안 검사로 옮긴다 | PR1 은 저장 판정에서 떼기만 하고, 다른 호출자가 없을 때만 지운다. 지웠으면 PR4b 가 모양 검사를 그쪽에 새로 둔다 |
| [개인 지식 그래프](../../proactive/personal-knowledge/spec.md) | 짐작은 제안, 처음 채우기, 제목만 넣기 | PR1 이 처음 채우기를 멈추고 PR2 가 그 테이블을 한 번 정리로 쓴다. 요약 구역은 PR2 |
| [서비스 개념](../../agent/service-concepts/design.md) | 기억 지우기 승인 카드, 먼저 살펴보기가 승인 카드만 띄우는 도구를 받는 규칙 | PR1 이 카드를 지운다. 먼저 살펴보기는 기억 지우기 도구를 받지 않는다 |
| [공통 지침](../../admin/shared-instructions/spec.md) | 기억 절의 기본값이 바뀐다 | 고친 그룹에는 기본값 바뀜 표시가 붙는다. 따로 할 일 없다 |

## 다른 기능의 규칙 변경

| 바뀌는 규칙 | 고칠 곳 | 언제 |
| --- | --- | --- |
| 사람 승인만 남는다, 바로 저장 조건, `propose_only`, 짐작은 제안, 먼저 살펴보기가 승인 카드만 띄우는 도구를 받는다, 정비 제안 모드, 요약 구역의 대상, 에이전트는 허용된 collection 만 받는다(기억 정리 실행 예외) | [ADR-012](../../../../backend/docs/adr/ADR-012-memory-는-사람이-승인한-것만-남는다.md), [ADR-20261204 / memory-direct-save](../../../adr/ADR-20261204-memory-direct-save.md), [ADR-20261201 / memory-propose-only](../../../adr/ADR-20261201-memory-propose-only.md), [ADR-20261203 / personal-knowledge](../../../adr/ADR-20261203-personal-knowledge.md), [ADR-082](../../../adr/ADR-082-먼저-살펴보기의-쓰기-도구는-관리자가-에이전트마다-켜고-커넥터-쓰기는-승인-카드로-보낸다.md), [ADR-20261015 / memory-maintenance](../../../adr/ADR-20261015-memory-maintenance.md), [ADR-20261008 / memory-facts](../../../adr/ADR-20261008-memory-facts.md), [ADR-053](../../../../backend/docs/adr/ADR-053-에이전트는-허용된-collection-의-memory-만-받는다.md) 의 개정 줄과 목록 상태 칸 | 이 설계 PR |
| memory-direct-save 전체 대체 | 그 ADR 의 status 를 `superseded` 로 바꾸고 `archive/` 로 옮기며 그 ADR 을 지금 근거로 가리키는 문서와 코드 주석을 [ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md) 로 바꾼다 | PR1(코드가 바뀌는 때) |
| 기억의 "바로 저장 판정", "도구 계약(Memory)", "지식 문서", "대화에 보이는 것", "기억 화면", "기억의 대체" | [기억 README](../memory/README.md) | PR1, PR2 |
| 기억의 "요약 구역", "합치기" | [기억 README](../memory/README.md) | PR2 |
| 기억의 "정비 루프" | [기억 README](../memory/README.md) | PR3 |
| 진행 중인 일의 자리와 요약 제안 | [기억 스펙](../memory/spec.md) 의 DECISION3, REQ11, REQ12, DECISION9 부터 DECISION12 에 바뀐 줄 | PR1 |
| 처음 채우기, 짐작한 지식의 제안, 제목만 넣기, 작업 사실 지시 | [개인 지식 그래프 README](../../proactive/personal-knowledge/README.md) 와 스펙의 DECISION2, DECISION5, DECISION10, DECISION15, DECISION17, DECISION18, DECISION20, DECISION25, REQ2, REQ3, REQ6, REQ7, REQ9 에 바뀐 줄 | PR1, PR2 |
| 기억 지우기 승인 카드, 무인 실행의 바로 저장 판정 | [서비스 개념 스펙](../../agent/service-concepts/spec.md) 의 DECISION10, DECISION32, REQ10, REQ13 과 [설계](../../agent/service-concepts/design.md) 의 "기억 지우기 승인 카드" | PR1 |
| 블로그 문체의 `propose_only` | [블로그 문체 설계](../../connectors/naver-blog-connector/design.md) | PR1 |
| fos-ctx 의 안전 목록 질의 | [fos-ctx README](../../../../hermes/plugins/fos-ctx/README.md) 의 "도구 판정" | PR2 |
| `memory.provenance`, `memory_revision.erased_at`, 새 상태와 기록 종류, `knowledge_seed` 의 뜻, `archivable` | [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | 각 PR |

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 에이전트가 남기고 지우는 기억에 사람 승인을 두지 않고 출처 표시, 되돌리기, 비밀값 막기로 감당한다(스펙 DECISION1, DECISION8, DECISION37, DECISION39, DECISION40, DECISION43) | domain-policy | [ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md) | 이 설계, 구현 뒤 기억 README |
| 기억과 지식 문서를 `memory` 테이블 위의 주제 문서 한 꼴로 둔다(스펙 DECISION44, DECISION48) | architecture | [ADR-20261204 / memory-topic-document](../../../adr/ADR-20261204-memory-topic-document.md) | 이 설계, 구현 뒤 기억 README |
| 기억 정리 실행은 주인의 모든 개인 기억 영역을 보고, 기억 도구만 받으며, 버리는 session 에서 돈다(아래 DECISION10, DECISION12, DECISION21) | architecture | [ADR-20261204 / memory-job-runs](../../../adr/ADR-20261204-memory-job-runs.md) | 이 설계, 구현 뒤 기억 README |
| 자동 보관(스펙 DECISION41) | domain-policy | [ADR-20261015 / memory-maintenance](../../../adr/ADR-20261015-memory-maintenance.md) 의 개정 줄. 정비를 규칙과 사건으로 남긴다는 결정은 그대로라 새 ADR 을 두지 않는다 | 이 설계, 구현 뒤 기억 README 의 "정비 루프" |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 저장 테이블을 합칠지 | 합치지 않는다. 기억과 지식 문서는 이미 같은 `memory` 테이블이다. `entry_type` 도 그대로 두고 주제 문서를 범위, 상태, 종류, collection 의 조건으로 정한다 | 작성자 | 스펙 DECISION44 가 기술 설계에 맡겼다. 종류를 하나로 바꾸면 조립, 검색, 지우기, 문서 API 의 모든 분기를 한 번에 바꿔야 하고 그룹 기억과 사람의 문서도 함께 흔들린다. 새 테이블은 저장소 규칙이 막는다 |
| DECISION2 | 쓰기 도구를 하나로 합칠지 | `memory_remember` 와 `knowledge_write` 를 그대로 두고 같은 꼴로 쓴다 | 작성자 | 두 도구가 다른 collection 에 쓰고 에이전트마다 받는 collection 이 다르다. 합치면 fos-ctx 의 서명 목록과 플러그인 스킬을 함께 바꿔야 한다. 같은 주제가 둘로 갈리는 것은 비슷한 주제 막기가 두 도구를 함께 보아 막는다 |
| DECISION3 | 층과 상태를 두는 곳 | 새 컬럼 없이 collection 과 지금 칸(`retrieval`, `superseded_by_memory_id`)으로 정한다 | 작성자 | 같은 사실을 두 곳에 두면 어긋난다. 작업 지식 설계가 작업 맥락을 collection 으로 나눈 것과 맞는다 |
| DECISION4 | 출처 표시를 두는 곳 | `memory.provenance` JSON 컬럼 | 작성자 | 문서마다 하나의 값이고 합치기 상속과 대화 링크 여러 개를 담아야 한다. 지금 `source_ref` 는 사용자마다 유일 제약이 걸려 같은 대화에서 온 문서 여럿을 담지 못한다 |
| DECISION5 | 지운 값을 되돌리기 시간 동안 두는 방법 | 줄을 지우지 않고 상태 `FORGOTTEN` 으로 두었다가 확정 때 지운다. 대기로 바꿀 때 버전을 올린다 | 작성자 | 지운 줄을 버전 기록에서 같은 번호로 다시 넣으면 처음 저장한 때, 출처 표시, 대체 관계, 임베딩을 따로 되살려야 한다. 조립과 검색은 이미 `ACCEPTED` 만 보아 새 상태가 곧바로 빠진다. 버전을 올려 앞선 되돌리기와 열어 둔 화면의 쓰기가 버전 검사에 걸리게 한다 |
| DECISION6 | 되돌리기 시간 | 대화의 지우기는 다음 메시지를 보내거나 24시간이 지나면 끝난다. 출처별 한꺼번에 지우기는 24시간이고 대화 메시지로 끝나지 않는다 | 사용자 2026-12-04 | 지우라고 한 값이 서버에 오래 남지 않고 하루 안의 실수는 되돌린다 |
| DECISION7 | 일부를 지울 때 가리는 버전 | 그 문서의 지금까지 모든 버전 | 작성자 | 어느 버전에 지운 값이 있었는지 코드가 알 수 없다. 한 버전이라도 남기면 사용자가 지우라고 한 값이 이력에 보인다 |
| DECISION8 | 바깥 글의 지우라는 말을 막는 방법 | 사람이 보낸 turn 의 질문 원문에 기억을 지우라는 말이 있어야 지운다. "기억" 과 함께 쓴 지우기 말이나 "잊어" 꼴만 받고 금지 표현은 받지 않는다 | 작성자 | 지시만으로는 바깥 글이 시킨 지우기를 막지 못한다. 지금 부정 표지 검사처럼 글자로 결정적으로 본다. "빼" 나 "잊" 하나만 보면 "해산물 빼고", "잊지 마" 에도 열린다. 말이 없는 정상 요청은 지워지지 않을 뿐이고 `/memory` 로 안내된다 |
| DECISION9 | 비밀값 판정 | 저장 서비스의 모양 검사와 지시 둘 다 | 작성자 | 지시만으로는 모델이 놓친다. 모양 검사는 전화번호, 주소, 회원번호와 겹치지 않는 모양만 둔다 |
| DECISION10 | 한 번 정리와 하루 정비의 모델 실행 | 처음 채우기의 살펴보기 실행기를 다시 쓰는 새 계기 둘. 기억 도구만 받고, Control Plane 도구, 플러그인 도구, 내장 도구, 바깥에 닿는 안전 목록 도구를 모두 막는다 | 작성자 | 사용자별 한 번 실행, 바쁜 사용자 건너뛰기, 기동 복구, 도구 막기가 이미 있다. 모든 기억 영역을 읽는 실행이라 바깥 글을 읽거나 바깥 주소로 요청을 보내는 길을 남기지 않는다. 안전 목록은 fos-ctx 가 묻지 않아 지금 판정으로 막을 수 없어 fos-ctx 를 고친다 |
| DECISION11 | 한 번 정리의 상태 | `knowledge_seed` 테이블의 줄을 다시 쓴다. 이름은 바꾸지 않는다 | 작성자 | 사용자마다 한 줄인 일회성 상태라 같은 꼴이고 처음 채우기는 PR1 에서 멈춘다. 새 테이블을 늘리지 않는다 |
| DECISION12 | 한 번 정리와 하루 정비가 볼 기억 영역 | 그 사용자의 모든 개인 기억 영역. 기본 비서의 profile 로 돌되 실행마다 새 session 을 쓰고 끝나면 지운다 | 사용자 2026-12-04 | 권장안은 기본 비서가 받는 영역만이었다. 사용자는 모든 영역을 고르고 기본 비서 세션에 다른 에이전트 전용 기억이 남지 않게 하라고 했다. Hermes 의 session 지우기가 메시지와 자식 session 을 지우므로 다음 실행 문맥으로 새지 않는다. 기록 파일과 요청 덤프가 디스크에 남는 것은 감당한다 |
| DECISION13 | 비슷한 주제의 판정 | 지금 검색의 관련도 점수와 기준값을 그대로 쓰고 상위 3개를 돌려준다 | 작성자 | 이미 측정한 점수이고, 잘못 돌려보내도 모델이 한 번 더 부를 뿐이다. 새 모델 호출을 더하지 않는다 |
| DECISION14 | 같은 답에서 돌려보냈는지 아는 방법 | `execution_context_source` 의 `MEMORY_SIMILAR` 줄. 이미 보인 문서만 다시 걸리면 만든다 | 작성자 | 그 실행에 제목을 보인 기록이라 문맥 출처의 뜻과 맞고, 서버를 다시 띄워도 남는다. 문서 단위로 보아 다른 주제의 새 저장은 여전히 검사를 받는다 |
| DECISION15 | 정비 후보의 그룹 기억 | 더 만들지 않는다 | 작성자 | 스펙 REQ7 이 그룹 기억을 자동 보관 밖에 두었고 후보 화면이 없어진다 |
| DECISION16 | `archivable` 컬럼 | PR3 이 읽고 쓰기를 멈추고 다음 PR 이 지운다 | 작성자 | 직전 이미지로 되돌릴 수 있게 테이블 지우기 순서 ADR 을 따른다 |
| DECISION17 | 남은 제안과 거절 줄을 만난 바로 저장 | 같은 글의 제안은 요약이 달라도 받아들이고, 같은 글의 거절 줄은 지우고 새로 만든다 | 작성자 | 승인 흐름이 없어진 뒤 옛 줄이 새 저장을 막으면 "기억해" 가 동작하지 않는다 |
| DECISION18 | 한 번 정리가 끝나지 못한 사용자의 제안 | 지우지 않고 둔다 | 작성자 | 모델이 보지 못한 제안을 지우면 새 기준에 맞는 것도 사라진다(스펙 DECISION42). 남은 제안은 실행에 들어가지 않고 같은 글의 저장을 막지 않는다 |
| DECISION19 | 사람이 보낸 turn 의 저장에 붙는 표시 | `UNATTENDED` 는 origin 실행만 보고, 대화에 섞인 무인 실행의 결과는 `EXTERNAL` 로 본다 | 작성자 | 출처별 지우기로 사람이 묻지 않은 실행의 기억을 고를 때 사용자가 직접 말한 기억까지 지워지지 않게 한다 |
| DECISION20 | 하루 정비의 자리 | 규칙 보관은 `memory.maintenance`, 모델 실행과 알림 줄은 `proactive` | 작성자 | `memory` 는 `proactive` 와 `chat` 보다 아래 층이라 실행을 열거나 알림 줄을 남기지 못한다. 알림 수는 그날의 `MAINTENANCE_APPLIED` 사건으로 넘긴다 |
| DECISION21 | 한 번 정리의 실행 단위 | collection 마다 따로 돌고 한 실행은 그 collection 만 읽고 쓴다. 하루 정비는 한 실행이다 | 작성자 | 쓰는 collection 만 묶으면 모델이 다른 영역의 본문을 같은 collection 의 문서에 베껴 쓸 수 있다. 모델 호출은 사용자마다 한 번(스펙 DECISION17)이 아니라 쓰는 collection 수만큼이다(보통 둘이나 셋). 하루 정비는 본문을 쓰지 않아 나누지 않는다 |
