# 관리자가 화면에서 보고 고치는 공통 지침 기술 설계

스펙: [`spec.md`](spec.md). 스펙의 PR 나눔(스펙 DECISION8)대로 PR1 은 REQ1 부터 REQ7, PR2 는 REQ8 부터 REQ13 이다.

이 문서의 DECISION 번호는 아래 "결정" 표의 것이고, 스펙의 결정은 "스펙 DECISIONn" 으로 적는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | `GET /api/v1/admin/shared-instructions` 가 `requireAdmin` 으로 관리자의 그룹만 읽는다. 아래 "절 목록" 의 절마다 지금 글, 기본값, 상태, 넣는 실행, 경고를 돌려준다. 줄이 없는 절은 기본값과 같은 글에 상태 `DEFAULT` 다 |
| REQ2 | `ContextAssembler.withResponseInstructions` 가 요청자의 그룹을 받아 `SharedInstructions` 에서 그 그룹의 절 글을 읽는다. 실행을 조립할 때마다 읽으므로 저장 다음 실행부터 새 글이 들어가고, 이미 조립한 실행은 그대로다 |
| REQ3 | 저장할 때 본문을 정규화(설계 DECISION6)한 뒤 비었으면 400 `SHARED_INSTRUCTION_BLANK` 다. 길이는 보지 않는다. 지금 기본값과 같거나 지금 글과 같으면 설계 DECISION7 대로 다룬다 |
| REQ4 | 절마다의 줄이 최근 20 버전을 새것부터 담는다. 21번째를 더할 때 가장 오래된 버전을 뺀다. 버전마다 저장한 사용자 번호와 시각을 두고, 읽을 때 그룹의 표시 이름으로 바꾼다 |
| REQ5 | `POST .../{절}/restore` 가 고른 버전의 본문이나 기본값 표시를 새 버전으로 더하고 `baseDefault` 를 지금 기본값으로 옮긴다. 기본값으로 되돌린 버전은 본문이 없어 그 절은 기본값을 따른다. 세부는 아래 "쓰기 규칙" |
| REQ6 | 줄에 마지막 저장 때의 기본값 글(`baseDefault`)을 둔다. 읽을 때 지금 기본값과 다르면 상태 `DEFAULT_CHANGED` 다. `POST .../{절}/default-change` 의 `ADOPT` 는 기본값으로 되돌리기, `KEEP` 은 `baseDefault` 만 지금 기본값으로 옮긴다. 배포로 고친 글이 새 기본값과 같아진 절은 기동 때 기본값 상태로 바꾼다(아래 "기본값을 따라잡은 절") |
| REQ7 | 저장과 되돌리기, 기본값 바뀜 처리는 화면이 읽은 `revision` 을 함께 보낸다. 줄을 잠그고 읽어 지금 `revision` 과 다르면 409 `SHARED_INSTRUCTION_CONFLICT` 다(설계 DECISION5) |
| REQ8 | 관리자 메뉴 "비서 설정" 의 마지막에 "공통 지침"(`/admin/instructions`)을 더한다. 목록은 REQ1 의 읽기 결과로 그린다. MEMBER 는 지금 관리자 영역의 문(`web/src/app/admin/layout.tsx`)이 막는다 |
| REQ9 | 절 화면이 지금 글자 수와 기본값 대비 차이를 화면에서 센다. 경고는 읽기 결과의 `warning` 을 편집 영역 위에 그린다 |
| REQ10 | `GET .../{절}` 이 버전 목록을 함께 준다. 줄 단위 비교는 화면의 작은 비교 함수(설계 DECISION11)가 한다. 409 를 받으면 쓰던 글을 상태에 둔 채 절을 다시 읽어 지금 글과 비교한다 |
| REQ11 | 읽기 결과의 `baseDefault`, 지금 기본값, 지금 글로 세 글을 비교해 보이고 두 단추가 REQ6 의 `ADOPT`, `KEEP` 을 부른다 |
| REQ12 | `GET /api/v1/admin/shared-instructions/preview?scope=` 가 실행과 같은 조립 함수로 만든 글과 글자 수를 준다(설계 DECISION9) |
| REQ13 | 읽기 결과의 `qualityBundles`(설계 DECISION10)를 미리 고른 채 품질 화면의 "지금 돌리기" 창(`QualityEvalStart`)을 열고 지금 평가 API 를 그대로 부른다. 시작 응답(202 새로 시작, 200 이미 도는 중, 409)을 안내 한 줄로 바꾸는 `quality-evals.tsx` 의 `startOutcome` 을 `web/src/lib` 로 꺼내 두 화면이 함께 쓴다. 절 화면의 안내는 결과가 품질 화면에 보인다고 알리고 그 화면 링크를 붙인다. 짝 묶음이 없는 절은 `/admin/quality` 링크만 둔다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `context.application` | 절 목록(제목, 넣는 실행, 경고, 기본값, 짝 묶음)과 기본값 상수, 그룹의 절 글을 정해 이어 붙이는 일은 새 빈 `SharedInstructions` 가, 관리자 읽기와 저장, 이력, 상태 판정, 기동 맞추기는 새 빈 `SharedInstructionEditor` 가 갖는다. 절 목록(`InstructionSections`)과 줄 JSON 변환(`InstructionRows`)은 이 기능의 package-private 도우미다. 조립 빈은 `GroupSettingStore` 하나만 받아 테스트가 줄이 없는 조립을 쉽게 만든다 |
| `context.application.dto` | 절 열쇠 enum `InstructionSectionKey`, 읽기 결과와 버전 record, 기본값 바뀜 처리 enum(`ADOPT`, `KEEP`). 넣는 실행은 지금 `InstructionScope` 를 쓴다 |
| `context.application.ContextAssembler` | `withResponseInstructions` 가 요청자(`CurrentUser`)를 더 받고 공통 지침 글을 `SharedInstructions` 에 맡긴다. 기억 글을 그 뒤에 붙이는 일은 그대로다. 지금 `private` 인 `TOOL_CALL_INSTRUCTIONS` 는 절 목록이 읽도록 package-private 으로 바꾼다. 그룹이 없는 사용자(`groupId` 가 null)는 모든 절을 기본값으로 조립한다(선례 `MemoryContextSettings.budgetFor`) |
| `user.application.GroupSettingStore` | 한 그룹의 같은 접두어 줄을 한 번에 읽는 메서드 하나를 더한다. 값의 모양은 모른다 |
| `admin.instruction.presentation` | 관리자 API 와 `requireAdmin`. 응답 모양은 이 패키지의 `SharedInstructionAdminDtos` 가 갖는다(관리자 전용 응답 모양은 admin 의 `*Dtos` 가 갖는다는 [ADR-20261015 / package-layout](../../../../backend/docs/adr/ADR-20261015-package-layout.md) 의 admin 규칙). `context.application` 과 그 `dto` 만 부른다 |
| `SharedInstructionEditor` 의 기동 맞추기 | 배포 뒤 기동 때 한 번, 고친 글이 새 기본값과 같아진 절을 기본값 상태로 바꾼다. 아래 "기본값을 따라잡은 절" |
| 실행을 여는 세 곳 | `ChatTurnRunner`, `AgentRunner`, `ProactiveCheckInput` 이 이미 쥔 `CurrentUser` 를 넘긴다. 범위 판정(`TurnIntent.scope`, `AgentRunner.scopeOf`)은 그대로다 |
| `web` | `/admin/instructions` 화면, `web/src/app/api/admin/shared-instructions/**` 서버 라우트([rule-55](../../../code-rules/rule-55.md)), `web/packages/admin/src/lib/shared-instructions-api.ts`, 줄 비교 함수. `QualityEvalStart` 는 처음 고른 묶음을 받는 속성 하나를 더한다. 그 창은 처음 고른 값을 첫 마운트 때만 읽으므로 절 화면은 창을 열 때마다 `key` 로 다시 마운트한다. 묶음 목록(`EvalBundle[]`)은 절 화면이 지금 묶음 API 로 읽는다 |

Hermes 와 주고받는 것은 바뀌지 않는다. 지금처럼 `instructions` 글 하나를 보낸다. 실행 기록의 `context_chars` 와 `instructions_hash` 는 그룹의 글로 계산되므로 고친 그룹은 지문이 바뀐다(스펙 DECISION13).

## 인터페이스와 데이터

### 절 목록

순서는 지금 이어 붙이는 순서이고 바꾸지 않는다(스펙 DECISION11). 기본값은 지금 상수를 그대로 쓴다. 상수의 글은 `# 제목\n\n본문` 이고 첫 빈 줄에서 제목과 본문을 나눈다. 본문 안의 빈 줄과 `##` 하위 제목은 그 절에 남는다. 가짜 Hermes 는 그 절을 다음 알려진 절 앞에서 벗긴다. 경계는 제목 다음이 빈 줄인 절만 해당한다. 본문에 같은 제목을 빈 줄 없이 적어도 뒤의 실제 절까지 함께 뺀다. 알려진 제목이 더 없으면 그룹이 함께 아는 것, 질문과 관련된 기억, 다른 기억 구역과 제목 없는 뒤 글 앞에서 멈춘다. 승인 카드 상수와 기억 상수에는 제목이 여럿 있어 `ApprovalCardInstructions` 와 `MemoryInstructions` 를 제목마다 상수로 나눈다(스펙 DECISION16). 기본값에 제목이 늘면 같은 방식으로 절을 더한다.

| 열쇠 | 제목 | 기본값 상수 | 넣는 실행 | 경고 | 짝 묶음(PR2) |
| --- | --- | --- | --- | --- | --- |
| `ANSWER_FORMAT` | 답변 형식 | `AnswerFormatInstructions.RESPONSE_INSTRUCTIONS` | 모두 | | `answer-quality` |
| `RESULT_BLOCK` | 정리된 결과 | `ResultBlockInstructions.SECTION` | 모두 | 있음 | `warm-companion` |
| `TOOL_CALL` | 도구 호출 | `ContextAssembler.TOOL_CALL_INSTRUCTIONS` | 모두 | 있음 | |
| `TOOL_FAILURE` | 도구가 실패했을 때 | `ToolFailureInstructions.SECTION` | 모두 | 있음 | `answer-quality` |
| `APPROVAL_CARD` | 승인 카드 | `ApprovalCardInstructions` 의 첫 상수 | 모두 | 있음 | `service-concepts` |
| `RELOGIN` | 다시 로그인 | 둘째 상수 | 모두 | 있음 | |
| `CONNECTION_CARD` | 연결 카드 | 셋째 상수 | 모두 | 있음 | `in-chat-login` |
| `SERVICE_CONCEPTS` | 이 서비스의 기능 | `ServiceConceptsInstructions.SECTION` | 모두 | | `service-concepts` |
| `SEARCH` | 최신 정보와 출처 | `ContextAssembler.SEARCH_INSTRUCTIONS` | `CONVERSATION` | | `answer-quality` |
| `VERIFY` | 확인을 마치고 답하기 | `VerifyBeforeAnswerInstructions.SECTION` | `CONVERSATION` | | `answer-hard` |
| `REPORTED_PROBLEM` | 문제를 말하면 고치기 | `ReportedProblemInstructions.SECTION` | `CONVERSATION` | | |
| `CONNECTED_FACTS` | 선택을 바꿀 사실 알리기 | `ConnectedFactsInstructions.SECTION` | `CONVERSATION` | | `connected-facts` |
| `MEMORY` | 기억 | `MemoryInstructions.SECTION` | `CONVERSATION`, `SCHEDULED` | | |
| `PERSONAL_KNOWLEDGE` | 개인 지식 | `MemoryInstructions.PERSONAL_KNOWLEDGE` | `CONVERSATION`, `SCHEDULED` | | |
| `CALENDAR` | 일정 | `CalendarInstructions.SECTION` | `CONVERSATION`, `SCHEDULED` | | |
| `LINKED_RECORDS` | 딸린 기록 맞추기 | `MemoryInstructions.LINKED_RECORDS` | `CONVERSATION`. 이어서 할 일과 같은 판정을 쓴다 | | `linked-change` |
| `NEXT_STEP_HABIT` | 이어서 할 일 | `MemoryInstructions.NEXT_STEP_HABIT` | `CONVERSATION`. 실제로는 아래 설명처럼 답을 여는 쪽이 정한다 | | `next-step-habit` |
| `WORK_WRAPUP` | 작업 마무리 | `MemoryInstructions.WORK_WRAPUP` | `CONVERSATION`, `SCHEDULED` | | |
| `TASK_KNOWLEDGE` | 작업 지식 | `TaskKnowledgeInstructions.SECTION` | 모두 | | `task-knowledge`, `browser-playbook` |

경고 글은 스펙 "범위" 표의 "고칠 때 보이는 경고" 를 그대로 쓰고, 절 목록이 갖는다. "넣는 실행" 의 "모두" 는 `InstructionScope` 셋 모두다.
"딸린 기록 맞추기" 와 "이어서 할 일" 절은 범위만으로 정하지 않는다. 대화 답을 여는 쪽이 사람이 시작한 일인지 판정해 넣거나 빼고, 맡긴 하위 실행에는 넣지 않는다. 관리자 미리보기는 대화 실행에서 두 절을 보인다. 판정은 [이어서 할 일 설계](../../proactive/next-step-habit/design.md) 의 "사람이 시작한 일인지 판정하기" 가 갖는다.
상수는 지금 파일에 그대로 둔다. `test/repo/service-concepts.test.ts` 와 `test/e2e/unit/fake-hermes-controls.test.ts` 가 그 파일의 텍스트 블록을 읽기 때문이다. 승인 카드 상수를 나누면 뒤 테스트의 (파일, 상수) 목록에 둘을 더한다.

### 조립

한 범위의 글은 절 목록을 차례로 돌며 그 범위에 드는 절마다 `# 제목\n\n` 과 지금 글을 만들고 `ContextBudgetWriter.SEPARATOR` 로 이어 붙인다.
줄이 없는 그룹의 결과는 지금 코드의 결과와 글자까지 같다. 그래서 PR1 을 배포해도 고친 그룹이 없으면 `instructions_hash` 와 프롬프트 캐시가 바뀌지 않는다.
실행마다 그룹의 `INSTRUCTION.` 줄을 한 번의 조회로 읽는다. 캐시는 두지 않는다. 줄은 고친 절에만 있다.
"작업 지식" 절은 그룹이 고친 본문 뒤에 코드가 줄을 붙인다. 브라우저 공통 요령을 화면 도구 전에 읽으라는 줄과 요령 사이의 순서, 요령이 안전 경계를 바꾸지 않는다는 줄(`SharedInstructions.BROWSER_GUIDE`), 그리고 공통 요령을 뺀 공용 playbook 사이트 목록이다. 관리자는 이 줄을 고치거나 지우지 못하고 미리보기에서 본다([브라우저 공통 요령 설계](../../browser/browser-playbook/design.md) 의 "지침 한 줄과 따르는 순서").
JSON 은 지금 글(`body`)과 `baseDefault` 를 `versions` 앞에 두고, 실행은 스트리밍 파서로 `versions` 앞에서 읽기를 멈춘다. 그래서 실행마다 해석하는 글은 고친 절의 지금 글뿐이다.

실행마다 DB 에서 읽는 양은 이렇다. 설계 때(2026-12-04, 11절) 기본값은 UTF-8 로 합쳐 약 22KB 였다. 절이 늘어도 크기의 자릿수는 같다.

| 경우 | 실행마다 받는 줄 크기 | 해석하는 글 |
| --- | --- | --- |
| 고친 절이 없음 | 0 | 0 |
| 한두 절을 몇 번 고침(가족 규모의 보통) | 수십 KB | 고친 절의 지금 글, 수 KB |
| 모든 절을 기본값 길이로 20번씩 고침 | 약 500KB | 약 22KB |
| 모든 절을 세 배 길이로 20번씩 고침 | 약 1.5MB | 약 66KB |

마지막 두 줄은 일어나기 어려운 상한이다. 실행 하나가 모델 호출에 수 초를 쓰는 데 비해 작다. 측정해 느리면 지금 글과 이력을 두 줄로 나눈다. 이 변경은 줄의 모양만 바꾸고 API 와 화면은 그대로다.

### 저장

고친 절은 `group_setting` 의 `INSTRUCTION.<열쇠>` 줄에 둔다. 절 하나가 줄 하나다. 설정 종류는 `INSTRUCTION.` 에 위 열쇠를 붙인 것이고, 가장 긴 것도 `setting_key` 의 32자 안이다. 처음 저장할 때 줄이 생기고, 기본값으로 되돌려도 이력이 남아야 하므로 줄을 지우지 않는다.

```json
{
  "version": 1,
  "revision": 7,
  "body": "지금 글. 기본값을 따르면 null",
  "baseDefault": "마지막 저장 때의 기본값 본문. 지금 기본값을 따르면 null",
  "versions": [
    {"revision": 7, "body": "본문. 기본값으로 되돌린 버전이면 null", "savedBy": 12, "savedAt": "2026-12-04T01:02:03.456789Z", "restoredFrom": 3}
  ]
}
```

| 칸 | 뜻 |
| --- | --- |
| `body` | 지금 글. `versions` 첫 항목의 본문과 같다. 실행이 이 칸까지만 읽도록 맨 앞에 둔다 |
| `revision` | 그 절의 쓰기 번호. 저장과 되돌리기마다 1씩 오른다. 이력에서 빠진 버전의 번호도 다시 쓰지 않는다. 줄이 없으면 0 이다 |
| `versions` | 새것부터 최대 20개. 첫 항목의 `body` 가 있으면 고친 절, null 이면 기본값을 따른다 |
| `restoredFrom` | 이력의 버전으로 되돌린 버전이면 그 `revision`. 저장과 기본값으로 되돌리기는 null |
| `reason` | 사람이 아닌 쓰기의 까닭. 지금은 `DEFAULT_CAUGHT_UP` 하나이고 사람의 쓰기는 null 이다. 화면이 "배포로 기본값과 같아짐" 을 보이도록 응답에도 넣는다 |
| `savedBy` | 저장한 사용자 번호. 외래 키가 없어 사용자를 지워도 남는다. 이름을 찾지 못하면 화면이 "지운 사용자" 로 보인다(스펙 DECISION14). `reason` 이 있는 버전은 null 이다 |

**상태는 저장하지 않고 읽을 때 정한다.** `body` 가 null 이거나 줄이 없으면 `DEFAULT`, `baseDefault` 가 지금 기본값과 같으면 `MODIFIED`, 다르면 `DEFAULT_CHANGED` 다.

#### 기본값을 따라잡은 절

배포로 바뀐 기본값이 어느 그룹의 고친 글과 글자까지 같아지면 그 절은 기본값 상태가 된다(스펙 DECISION17). 개발자가 관리자의 글을 그대로 기본값으로 가져간 경우다.
읽을 때만 기본값으로 보이면 다음 배포에서 기본값이 또 바뀔 때 옛 글이 다시 고친 글로 돌아오므로, 줄에 남긴다. 기동 때 한 번 모든 `INSTRUCTION.` 줄을 보고, `body` 가 지금 기본값과 같은 절에 기본값 표시 버전을 더한다. 그 버전의 `savedBy` 는 null 이고 `reason` 은 `DEFAULT_CAUGHT_UP` 이다. 화면은 "배포로 기본값과 같아짐" 으로 보인다.
쓰기는 관리자 쓰기와 같은 잠금과 `revision` 을 쓴다. 그 사이 화면을 연 관리자의 저장은 409 를 받고 다시 읽는다. 실패하면 경고 로그만 남기고 기동은 멈추지 않는다. 그 절은 다음 기동까지 지금 글(기본값과 같은 글)로 돈다.
`setting_value` 는 지금 `TEXT`(65,535바이트)라 20 버전이 들어가지 않는다. 2026-12-04 의 "답변 형식" 기본값이 UTF-8 로 약 6KB 이고 스펙 REQ3 의 세 배 글이면 버전 하나가 약 18KB 다. PR1 의 마이그레이션이 `MEDIUMTEXT` 로 넓힌다. `MODIFY COLUMN` 은 다시 적지 않은 속성을 지우므로 `NOT NULL` 과 지금 COMMENT(`V20261031171503__group_setting_finish.sql`)를 그대로 다시 적는다. 다른 설정 종류는 값이 바뀌지 않는다. 이 마이그레이션은 기준 스냅샷으로 합쳐 지워 git 이력에만 있다([ADR-20261216 / migration-baseline](../../../../backend/docs/adr/ADR-20261216-migration-baseline.md)).

#### 쓰기 규칙

모든 쓰기는 정규화한 본문(설계 DECISION6)과 지금 기본값으로 아래 표를 따른다. 버전을 더하는 쓰기는 `revision` 을 올리고 `baseDefault` 를 지금 기본값으로 둔다. 기본값 표시 버전을 더하면 `baseDefault` 는 null 이다.

| 요청 | 지금 상태 | 결과 |
| --- | --- | --- |
| 저장, 본문이 지금 글과 같음 | 고친 절 | 쓰지 않고 200 |
| 저장, 본문이 지금 기본값과 같음 | `DEFAULT` | 쓰지 않고 200 |
| 저장, 본문이 지금 기본값과 같음 | 고친 절 | 기본값 표시 버전을 더한다 |
| 저장, 그 밖 | 모두 | 본문 버전을 더한다 |
| 이력 버전으로 되돌리기, 그 버전의 본문이 지금 기본값과 다름 | 모두 | 그 본문 버전을 더한다. 지금 글과 같아도 더한다(스펙 REQ5) |
| 이력 버전으로 되돌리기, 그 버전이 기본값 표시 버전이거나 본문이 지금 기본값과 같음 | 모두 | 기본값 표시 버전을 더한다. 이미 기본값을 따르는 절이어도 더한다(스펙 REQ5) |
| 기본값으로 되돌리기, `ADOPT` | `DEFAULT` | 쓰지 않고 200 |
| 기본값으로 되돌리기, `ADOPT` | 고친 절 | 기본값 표시 버전을 더한다 |
| `KEEP` | `DEFAULT_CHANGED` | `baseDefault` 만 지금 기본값으로 옮긴다. 버전과 `revision` 은 그대로다 |
| `KEEP` | 그 밖 | 쓰지 않고 200 |

이력 버전으로 되돌리기는 늘 새 버전 하나를 남기고 그 버전에 `restoredFrom` 을 적는다. 화면에서 이력의 한 줄을 골라 누른 일이라 이력에 남아야 한다.
`ADOPT` 는 상태와 관계없이 `revision` 이 맞으면 기본값으로 되돌린다. 다른 관리자가 먼저 `KEEP` 을 눌러 상태가 `MODIFIED` 가 됐어도 `ADOPT` 를 누른 관리자의 뜻대로 기본값이 된다. `KEEP` 이 `revision` 을 올리지 않으므로 이 순서는 충돌로 잡히지 않는다.

### 관리자 API

모두 `requireAdmin` 뒤 관리자의 그룹만 다룬다. `{절}` 은 위 열쇠다. 경로 변수를 문자열로 받아 직접 바꾸고, 모르는 열쇠는 404 `SHARED_INSTRUCTION_UNKNOWN` 이다. enum 으로 바로 받으면 Spring 이 400 을 낸다.
저장 로그에는 그룹, 절, `revision` 만 남기고 본문은 남기지 않는다.

| 요청 | 응답 |
| --- | --- |
| `GET /api/v1/admin/shared-instructions` | 모든 절의 읽기 결과. 절마다 `key`, `title`, `scopes`, `warning`, `body`(지금 글), `defaultBody`, `state`, `revision`, `baseDefault`(`DEFAULT_CHANGED` 일 때만), `lastSavedByName`, `lastSavedAt`, `lastReason`. 마지막 저장 칸은 기본값으로 되돌린 버전도 센다(스펙 REQ5). `versions` 칸은 없다 |
| `GET /api/v1/admin/shared-instructions/{절}` | 위 한 절의 칸에 `versions`(새것부터, 버전마다 `revision`, `body`, `savedByName`, `savedAt`, `restoredFrom`, `reason`)를 더한 모양. 쓰기 응답도 같은 모양이다 |
| `PUT /api/v1/admin/shared-instructions/{절}` | 본문 `{body, revision}`. 200 과 한 절. 빈 글 400 `SHARED_INSTRUCTION_BLANK`, 번호가 다르면 409 `SHARED_INSTRUCTION_CONFLICT` |
| `POST /api/v1/admin/shared-instructions/{절}/restore` | 본문 `{toRevision, revision}`. `toRevision` 이 null 이면 기본값으로 되돌린다. 이력에 없는 번호는 404 `SHARED_INSTRUCTION_VERSION_NOT_FOUND` |
| `POST /api/v1/admin/shared-instructions/{절}/default-change` | 본문 `{action, revision}`. `action` 은 `ADOPT` 나 `KEEP`. 결과는 위 "쓰기 규칙" |
| `GET /api/v1/admin/shared-instructions/preview?scope=` | PR2. `scope` 는 `CONVERSATION`, `SCHEDULED`, `PROACTIVE`. 응답 `{text, chars}` |

`KEEP` 은 버전을 더하지 않으므로 `revision` 도 오르지 않는다. 글이 바뀌지 않는 처리라 다른 관리자의 저장을 막을 까닭이 없다.
쓰기는 화면이 본 기본값을 확인하지 않는다. 화면을 연 사이에 기본값을 바꾼 배포가 들어오면, 저장과 `KEEP` 은 관리자가 보지 못한 새 기본값을 기준으로 삼는다. 다음 읽기에서 그 절은 기준이 옮겨진 상태로 보이고, 배포 직후 몇 분에만 생기는 일이라 받아들인다.
글자 수는 Java `String.length()` 다. 실행 기록의 `context_chars` 와 같은 단위이고, 화면의 JavaScript 문자열 길이와도 같다.
`qualityBundles`(짝 묶음 id 목록)는 PR2 가 읽기 결과에 더한다.

### 화면(PR2)

| 자리 | 그리는 것 |
| --- | --- |
| `/admin/instructions` | 절 목록 표. 이름, 넣는 실행 문구("모든 실행", "대화 실행", "대화와 예약 작업 실행"), 상태 문구("기본값", "고침", "기본값이 바뀜"), 마지막으로 고친 사람과 때, 지금 글자 수. 위에 "전체 미리보기" |
| `/admin/instructions/[key]` | 경고, 편집 영역, 글자 수와 기본값 대비 차이, 해당 실행마다 들어간다는 한 줄 안내, 저장. 기본값이 바뀌었으면 세 글 비교와 두 단추. 이력 목록과 고른 버전의 비교, 되돌리기 단추. 품질 평가 시작 |
| 전체 미리보기 | 실행 종류 셋 가운데 하나를 고르면 preview 응답의 글과 글자 수. 실행마다 바뀌는 지시와 기억은 넣지 않는다는 안내 |

편집 중의 글은 화면 상태에 두고 409 나 다시 읽기로 덮지 않는다([rule-61](../../../code-rules/rule-61.md)).

## 실패와 일관성

- **동시 저장.** 쓰기는 한 트랜잭션에서 `GroupSettingStore.readForUpdate` 로 줄을 잠그고 `revision` 을 비교한 뒤 쓴다([rule-68](../../../code-rules/rule-68.md)). 줄이 없는 절에 첫 저장 둘이 함께 오면 잠글 줄이 없어 한쪽이 실패한다. MySQL 에서는 빈 자리 잠금 때문에 중복 key 보다 deadlock 이 먼저 나기 쉽다. 줄이 없다고 읽었으면 `GroupSettingStore.insert` 로 넣기만 한다. 줄을 다시 읽고 넣을지 고칠지 고르는 `write` 는 빈 자리를 잠그지 않는 H2 에서 그 사이 다른 첫 저장이 넣은 줄을 고쳐 덮는다. 쓰기 트랜잭션 바깥에서는 `PessimisticLockingFailureException` 과, 줄이 없던 절에 넣다 난 `DataIntegrityViolationException` 만 409 로 바꾼다(선례 `FollowUpAgentRequests`). 줄이 있던 절의 무결성 오류는 다른 결함이라 그대로 올린다. 값을 조용히 잃지 않는다.
- **읽지 못한 줄.** 모르는 `version` 이나 깨진 JSON 이면 실행은 그 절만 기본값으로 조립하고 경고 로그를 남긴다. 관리자 API 는 그 그룹의 목록 읽기(미리보기 포함)와 그 절의 한 절 읽기와 쓰기를 500 `SHARED_INSTRUCTION_UNREADABLE` 로 올리고 쓰지 않는다. 다른 절의 한 절 읽기와 쓰기는 막지 않는다. 줄 하나만 깨져도 목록 전체가 오류이므로 화면(PR2)이 그 오류를 안내한다. 되돌린 배포의 옛 코드가 새 모양의 줄을 덮어 이력을 잃지 않게 하려는 것이다. 실행을 멈추지 않는 까닭은 설계 DECISION4 다.
- **줄 크기.** 길이 상한이 없으므로(스펙 DECISION6) 이론상 한 절의 20 버전이 `MEDIUMTEXT`(16MB)를 넘을 수 있다. 그때는 DB 가 쓰기를 거절해 저장이 500 으로 실패하고 지금 글은 그대로다. 가족 규모에서는 일어나지 않을 크기라 따로 막지 않는다.
- **실행 트리.** 실행마다 조립할 때 읽으므로 대화 실행 도중의 저장은 그 뒤에 시작하는 맡긴 실행에만 들어간다(스펙 DECISION18). 먼저 살펴보기가 지난 실행과 지문을 비교하는 `ProactiveCheckInput.memorySignal` 은 지침을 고친 뒤 한 번 "바뀜" 을 낸다. 지문이 지침과 기억을 함께 덮는 지금 뜻 그대로다.
- **기본값 상수를 지우거나 이름을 바꾸는 개발 PR.** 열쇠가 절 목록에서 빠지면 그 열쇠의 줄은 읽히지 않고 남는다. 그런 PR 은 남은 줄을 옮기거나 지우는 마이그레이션을 함께 낸다. 이 규칙은 `data-schema.md` 의 `group_setting` 절에 적는다.
- **배포 순서.** PR1 의 마이그레이션은 컬럼을 넓히기만 해 옛 코드와 함께 돈다. PR2 는 PR1 이 배포된 뒤에 머지한다. 되돌릴 때 옛 코드는 `INSTRUCTION.` 줄을 모르므로 고친 지침 없이 기본값으로 돈다.

## 검증 전략

| 요구 | 경계와 환경 |
| --- | --- |
| REQ1 | 관리자 API 통합 테스트(H2). 고친 적 없는 그룹이 모든 절 `DEFAULT` 이고 글이 기본값과 같다. `MEMBER` 는 403, 다른 그룹의 관리자는 자기 그룹의 결과만 받는다 |
| REQ2 | 조립 단위 테스트에서 줄이 없는 그룹의 세 범위 결과가 바꾸기 전 결과와 글자까지 같다. 기대값은 새 코드로 다시 만들지 않고, 바꾸기 전 main 의 세 범위 결과의 SHA-256 을 테스트에 고정한다. 새 조립에서 다시 만들면 승인 카드 나누기나 구분자 실수를 잡지 못한다. 이 테스트는 PR1 의 동등성 확인에만 쓴다. 기본값을 고치는 다른 PR 마다 깨지므로, PR1 이 통과를 확인해 PR 본문에 남긴 뒤 같은 PR 의 마지막 커밋에서 지운다. 남는 테스트는 절 순서와 제목, 범위별 절 수를 본다. 한 그룹에 "이 서비스의 기능" 을 저장한 뒤 실행 통합 테스트에서 가짜 Hermes 가 받은 `instructions` 의 같은 절에 더한 문장이 있고 다른 그룹 실행에는 없다 |
| REQ3, REQ4, REQ5, REQ6, REQ7 | `SharedInstructions` 통합 테스트(H2). 공백 거절, 세 배 길이 저장, "쓰기 규칙" 표의 줄마다, 21번 저장 뒤 20개, 기본값 상수를 바꾼 것처럼 `baseDefault` 를 다르게 둔 줄의 `DEFAULT_CHANGED` 와 `ADOPT`, `KEEP`, 다른 관리자의 `KEEP` 뒤 `ADOPT`, 이미 기본값인 절의 이력 되돌리기도 새 버전을 남기는지, 기본값을 따라잡은 절의 기동 맞추기, 같은 번호로 두 번 저장한 409. 첫 저장 경합의 409 는 MySQL 검사로 본다 |
| 컬럼 넓히기 | MySQL 검사(`node scripts/checks/check-mysql-migration.ts`)의 스키마 대조와 64KB 를 넘는 줄 쓰기 |
| 테스트 범위 | `withResponseInstructions` 의 인자가 바뀌고 `ContextAssembler` 생성자에 `SharedInstructions` 가 더해져 아래 테스트가 깨진다. PR1 이 함께 고친다. 그룹 없이 기본값으로 조립하는 운영 메서드는 남기지 않는다. 운영 호출이 그룹을 빠뜨리는 실수를 컴파일이 잡게 하려는 것이다. 테스트는 줄이 없는 저장소를 쓰는 `SharedInstructions` 를 만드는 도우미를 `TestContextAssemblers` 에 둔다 |
| 깨지는 테스트 | 호출하는 테스트: `ContextAssemblerTest`, `VerifyBeforeAnswerInstructionsTest`, `ResultBlockInstructionsTest`, `ServiceConceptsInstructionsTest`, `ToolFailureInstructionsTest`, `MemoryJudgeEvalTest`, `FinancialOrderOpeningTest`, `AgentRunnerSubmitFailureTest`, `AgentRunnerConnectorContextTest`(뒤 둘은 mock 의 `thenCallRealMethod` 라 새 의존이 null). 생성자를 직접 부르는 테스트: `TestContextAssemblers`, `ContextAssemblerHybridTest`, `MemoryEmbeddingEvalTest` |
| REQ8 부터 REQ11 | web 브라우저 테스트(Control Plane 응답을 흉내 낸 것). 메뉴 줄, 절마다 한 줄, 경고가 있는 절과 없는 절, `+100자`, 409 뒤 쓰던 글이 남는지, 이력 비교의 더한 줄과 뺀 줄, 세 글 비교와 두 단추 |
| REQ12 | preview API 통합 테스트가 세 범위의 절 수(11, 9, 8)와 고친 절의 글을 본다. 실행 조립과 같은 함수인지는 같은 그룹의 실행 `instructions` 앞부분과 비교해 본다 |
| REQ13 | 짝 묶음 id 가 모두 `quality/bundles/` 에 있는지 본 테스트와 브라우저 테스트의 미리 고른 묶음. 평가 기록 한 줄이 생기는지는 배포 뒤 코디네이터가 화면에서 한 번 확인한다 |
| 줄 비교 함수 | `pnpm test:node` 단위 테스트 |

기본값 글은 바뀌지 않으므로 PR1 은 품질 묶음 문항을 더하지 않는다. 배포 뒤에는 고친 그룹이 없어 지문이 그대로인지 실행 기록으로 본다.

## 다른 기능의 규칙 변경

각 절의 내용 규칙은 그 기능 스펙이 그대로 갖는다(스펙 DECISION15). 아래는 "글의 원본" 을 "기본값의 원본" 으로 고치고 그룹이 덮어 쓸 수 있다는 한 줄을 더하는 곳이다. PR1 이 함께 고친다.

| 파일 | 고칠 것 |
| --- | --- |
| `backend/docs/data-schema.md` 의 `group_setting` | `INSTRUCTION.<열쇠>` 의 모양과 뜻, `MEDIUMTEXT`, 읽지 못한 줄과 열쇠를 지울 때의 규칙 |
| `backend/docs/data-schema.md` 의 "테이블을 추가하는 기준" | JSON 컬럼 예외 목록에 한 줄: 공통 지침의 절별 최근 20 버전 이력은 1:N 이지만 `group_setting` 의 절별 줄 JSON 에 둔다(이 설계 DECISION1) |
| `docs/features/chat/answer-quality/flow.md` 의 "지침" | 절 글의 원본이 기본값이고 그룹이 고칠 수 있다는 것 |
| `docs/features/memory/memory/flow.md` 의 "공통 실행 지침" | 같은 내용 |
| `docs/features/agent/service-concepts/README.md` | `ServiceConceptsInstructions` 가 기본값이라는 것 |
| `docs/features/agent/tool-fallback/README.md` | `ToolFailureInstructions` 가 기본값의 원본이라는 것 |
| `docs/features/chat/warm-companion/README.md` | 결과 블록 안내 글의 원본이 기본값이라는 것 |
| `test/e2e/fake-hermes/scenario-fixtures.ts` 의 머리 주석 | 승인 카드 상수가 셋으로 나뉜 것 |
| `backend/docs/code-architecture.md` 의 `context` 줄 | 그룹의 공통 지침 저장을 맡는다는 것 |
| PR2: `docs/features/admin/admin-area/spec.md` 의 REQ1 메뉴 줄과 `docs/features/platform/users/flow.md` 의 메뉴 표 | "비서 설정" 에 "공통 지침" 줄. `admin-shell.tsx` 의 주석이 그 REQ1 을 순서의 원본으로 가리킨다 |
| 이 기능의 `README.md` | PR1 이 상태 줄과 저장, 실행 반영, 관리자 API 의 지금 동작을, PR2 가 화면을 적는다 |

## PR 나눔

| PR | 범위 | 선행 조건 | 검증 | 크기 어림(운영 코드) |
| --- | --- | --- | --- | --- |
| PR1 | `SharedInstructions` 와 절 목록, 승인 카드 상수 나누기, 조립 경로와 세 호출 자리, `GroupSettingStore` 의 접두어 읽기, `setting_value` 넓히기 마이그레이션과 엔티티의 `columnDefinition`, `admin.instruction` 의 읽기, 저장, 이력, 되돌리기, 기본값 바뀜 처리 API, 위 "다른 기능의 규칙 변경" 의 문서 | 없음 | 위 표의 REQ1 부터 REQ7 과 컬럼 넓히기 | 약 600줄 |
| PR2 | preview API 와 `qualityBundles`, web 서버 라우트와 API 함수, 메뉴 줄, 목록과 절 화면, 이력 비교, 기본값 바뀜 비교, 전체 미리보기, `QualityEvalStart` 의 처음 고른 묶음 | PR1 배포 | 위 표의 REQ8 부터 REQ13 | 약 1,100줄 |

PR2 의 어림이 상한(`scripts/pr/pr-size.mjs`)에 가깝다. plan 의 어림이 상한을 넘으면 스펙 DECISION8 의 PR 나눔을 바꾸는 일이라 코디네이터에게 묻는다. 그때의 기본 안은 목록과 절 편집(REQ8, REQ9, REQ10)과 기본값 바뀜, 미리보기, 평가(REQ11, REQ12, REQ13)로 나누는 것이다.

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 고친 절과 이력을 둘 곳 | `group_setting` 에 절마다 한 줄(`INSTRUCTION.<열쇠>`). 지금 상태와 최근 20 버전을 JSON 하나에 둔다. `setting_value` 를 `MEDIUMTEXT` 로 넓힌다. 새 테이블은 만들지 않는다 | 작성자 | 그룹 설정 성격의 데이터는 새 키로 둔다는 기존 규칙(data-schema "`group_setting`")과 테이블을 늘리지 않는다는 사용자 결정(2026-11-01)을 따른다. 버전이 20개로 묶여 있어 줄이 끝없이 늘지 않는다. 절마다 줄을 나눠 잠금이 절 단위가 되고(스펙 REQ7) 한 절의 쓰기가 다른 절의 JSON 을 다시 쓰지 않는다. 버전 표를 따로 두는 안은 1:N 이력이라 테이블 기준에는 맞지만 표가 하나 늘고, 줄 하나에 이력을 JSON 으로 두는 선례(`browser_saved_login.history`)가 있어 버렸다 |
| DECISION2 | 기본값과 절 정보의 원본 | 기본값은 지금 상수 파일에 그대로 둔다. 제목, 넣는 실행, 경고, 짝 묶음은 `context.application` 의 절 목록 한 곳에 둔다 | 작성자 | 저장소 테스트와 가짜 Hermes 검사가 상수 파일을 직접 읽는다. 상수를 옮기면 그 검사와, 같은 상수를 고치는 다른 PR(스펙 DECISION5)이 함께 흔들린다 |
| DECISION3 | 그룹의 글을 읽는 때 | 실행을 조립할 때마다 DB 에서 읽는다. 캐시를 두지 않는다 | 작성자 | 저장 즉시 다음 실행부터 쓰여야 하고(스펙 DECISION3) 서버가 한 대라도 캐시를 비우는 경로가 하나 더 생긴다. 조회는 고친 절의 줄만 돌려준다 |
| DECISION4 | 읽지 못한 줄을 만났을 때 | 실행은 그 절을 기본값으로 조립하고 경고 로그를 남긴다. 관리자 API 는 오류로 올리고 쓰지 않는다 | 작성자 | 보호 문장(외부 데이터, 연결 값)은 기본값에 있어 기본값 쪽이 안전하다. 실행을 멈추면 그룹의 모든 대화가 멈춘다. 관리자 쓰기를 막는 것은 모델 설정이 모르는 버전을 오류로 올리는 까닭과 같다 |
| DECISION5 | 동시 저장을 막는 방법 | 절의 `revision` 을 화면이 보내고, 줄을 잠그고 읽어 비교한다. 첫 저장 경합의 중복 key 와 deadlock 도 409 로 바꾼다 | 작성자 | 오래된 값으로 덮지 않는다는 [rule-68](../../../code-rules/rule-68.md) 이다. 엔티티 버전 칸은 `group_setting` 의 다른 설정 종류까지 바꿔야 해 버렸다 |
| DECISION6 | 저장 전 본문 정규화 | 줄바꿈을 `\n` 으로 맞추고 끝의 공백과 빈 줄을 지운다. 앞의 공백과 본문 안은 그대로 둔다 | 작성자 | 절 사이를 빈 줄 하나로 구분하는데 끝 빈 줄이 남으면 절 사이가 달라진다. 기본값 상수도 끝 공백을 지운 글이라, 편집 영역이 끝에 줄바꿈을 붙여도 기본값과 같은 글로 알아본다(스펙 DECISION17) |
| DECISION7 | 바뀐 것이 없는 쓰기 | 위 "쓰기 규칙" 표. 저장과 `ADOPT` 가운데 지금 글이나 지금 기본값과 같은 결과가 되는 쓰기는 버전을 더하지 않는다. 이력 버전으로 되돌리기는 스펙 REQ5 대로 늘 버전을 더한다. 고친 절에 기본값과 같은 글을 저장하면 기본값 표시 버전을 더한다. `ADOPT` 는 상태와 관계없이 기본값으로 되돌린다 | 작성자 | 스펙 REQ3 은 고친 절로 남기지 않는 것만 정했다. 바뀐 것이 없는데 버전을 쌓으면 20개 이력이 의미 없는 줄로 밀려난다. `ADOPT` 를 상태로 거르면 다른 관리자의 `KEEP` 뒤에 성공 응답과 함께 뜻이 사라진다 |
| DECISION8 | 기본값 바뀜의 기준을 남기는 방법 | 마지막 저장 때 기본값 본문 전체를 `baseDefault` 에 둔다 | 작성자 | 화면이 그때의 기본값과 지금 기본값을 비교해 보여야 한다(스펙 REQ11). 지문만 두면 그 글을 다시 만들 수 없다 |
| DECISION9 | 전체 미리보기를 만드는 자리 | Control Plane 이 실행 조립과 같은 함수로 만든다 | 작성자 | 화면이 따로 이어 붙이면 절 순서와 구분이 실행과 어긋날 수 있다. 같은 함수면 미리보기가 실제 실행과 같다는 것을 테스트 하나로 지킨다 |
| DECISION10 | 절과 품질 묶음의 짝(스펙 DECISION20) | 위 "절 목록" 표의 짝 묶음 칸. 문항이 그 절을 직접 보는 묶음만 짝으로 둔다 | 작성자 | 묶음 파일의 문항과 태그를 보고 정했다. "연결 카드" 는 `in-chat-login` 의 문항이 `# 연결 카드` 를 지침에서 찾는다. "도구가 실패했을 때" 는 `answer-quality` 의 사진 요청 문항(`photo-request` 판정)이 그 절의 마지막 문장을 본다. "도구 호출", "다시 로그인", "기억" 은 그 절을 보는 문항이 없어 링크만 둔다 |
| DECISION11 | 줄 단위 비교 | web 에 작은 줄 비교 함수(최장 공통 부분열)를 둔다. 의존성을 더하지 않는다 | 작성자 | 글이 수천 자라 단순한 방법으로 충분하다. 지금 web 에 비교 라이브러리가 없다 |
| DECISION12 | 메뉴 줄의 자리 | "비서 설정" 의 지금 마지막(도구) 뒤. 기억 줄을 만드는 PR 이 그 줄을 공통 지침 앞에 넣는다 | 작성자 | 스펙 REQ8 은 기억 다음이다. 기억 줄은 아직 없고 `admin-shell.tsx` 의 주석이 그 줄을 마지막에 더한다고 적었으므로 그 주석을 "공통 지침 앞" 으로 고친다 |
| DECISION13 | 관리자 API 의 패키지 | 새 하위 기능 `admin.instruction` | 작성자 | 관리자 전용 API 는 `admin.<하위 기능>` 에 모은다(code-architecture "패키지 배치 규칙"). 기억 예산 API(`admin.memory`)와 섞으면 기억 화면과 수명이 다른 것이 한 곳에 모인다 |
| DECISION14 | 배포로 고친 글이 새 기본값과 같아진 절 | 기동 때 한 번 그 절에 기본값 표시 버전을 더해 기본값 상태로 바꾼다 | 작성자(위임) | 2026-12-04 코디네이터가 verify 에서 스펙 쪽으로 맞추라고 정했다. 스펙 DECISION17 이 실제로 다른 글만 고친 절로 남긴다고 정했다. 읽을 때만 기본값으로 보이면 다음 배포에서 옛 글이 다시 고친 글로 돌아온다. 실행 경로에서 쓰지 않으려고 기동 때 맞춘다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| DECISION1 | data-model | 필요 없음. `group_setting` 에 새 키를 두는 것은 [ADR-20261101 / model-setting](../../../adr/ADR-20261101-model-setting.md) 의 규칙 안이다. 줄의 모양과 컬럼을 넓힌 까닭은 PR1 이 `backend/docs/data-schema.md` 의 `group_setting` 절에 적는다 | `backend/docs/data-schema.md` |
| DECISION4, DECISION5 | architecture | 필요 없음. 기존 규칙([rule-68](../../../code-rules/rule-68.md), 모델 설정의 모르는 버전 처리)을 이 기능에 적용한 것이다 | 위 "실패와 일관성" |
| 나머지 | architecture | 필요 없음. 이 기능 안의 배치다 | 이 문서 |
