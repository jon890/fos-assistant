# 관리자가 화면에서 보고 고치는 비서의 지시문 기술 설계

스펙: [`spec.md`](spec.md). 결정의 까닭과 버린 대안: [ADR-20261226 / instructions-in-db](../../../adr/ADR-20261226-instructions-in-db.md).

이 문서는 두 부분이다. 앞은 지시문의 원본을 DB 하나로 옮기는 설계이고, 토대와 배포 전 확인, 공통 지침의 모든 절과 작업 지식 뒤에 붙는 브라우저 안내, 먼저 살펴보기와 아침 브리핑, 지켜보기, 맡길 일 제안, 기억 정리, 추천 질문, 맡길 에이전트와 단계가 붙은 부탁, 계획, 질문 형식, 열린 일, 첨부와 사진의 글, 지난 대화와 내 파일, 기억과 개인 지식, 프로필, 예약 작업과 할 일, 맡기기, 작업 보드, 연결 목록, 원고, 산출물, 매체 관찰, 작업 지식 도구의 설명, 맡긴 일의 결과 답과 맡기기 도구의 결과 안내, 하위 작업에 보내는 글, 맡은 에이전트의 질문 규칙만 구현했다. 뒤의 "지금 구조" 는 공통 지침의 절 목록과 조립 순서, 관리자 API, 화면을 적는다. 관리자 화면은 새 API로 DB에 옮긴 지시문을 찾고, 보호 문장을 확인하며 고친다.
DECISION 번호는 아래 "결정" 과 "지금 구조의 결정" 표의 것이고, 스펙의 결정은 "스펙 DECISIONn" 으로 적는다.

저장한 계좌와 브라우저에서 받은 파일을 저장하는 도구의 설명과 요지도 DB로 옮겼다. 지시문은 `ToolInstructions` 가 선언한다.

## 지시문 목록

2026-12-26, main `1af562c3d` 에서 셌다. 글자 수는 상수와 자원 파일의 글자이고 실행 때 채우는 값은 넣지 않았다.

- 지시문은 **246개 자리, 248,020자**다.
- 안전 규칙이 든 자리는 110개다. 그 자체가 안전 규칙인 자리가 37개, 일부 문장이 안전을 다루는 자리가 73개다.

"안전 규칙" 칸의 뜻은 이렇다.

- `예`: 그 글의 일이 승인, 결제, 비밀값, 바깥 글에 숨은 지시를 지키는 것이다.
- `일부 문장`: 다른 일을 시키는 글에 그 낱말을 다루는 문장이 있다. 낱말로 넓게 골랐으므로 지키는 문장이 아닌 것도 들 수 있다. 어느 문장이 보호 문장인지는 옮기는 PR 이 글을 읽고 정한다.

"안에 든 이름" 은 글에 나온 도구, 칸, 상태의 이름이다. 앞의 셋만 적고 나머지는 수로 적었다. `url` 처럼 한 낱말로 된 이름은 보통 영어 낱말과 가려지지 않아 세지 않았다.
"쓰는 실행" 은 그 글이 들어가는 모델 호출이다. "도구 설명과 결과" 는 그 도구를 받은 모든 실행이다.

### 빠진 것이 없다는 근거

저장소 root 에서 아래로 찾았다.

| 찾은 곳 | 명령 | 수 |
| --- | --- | --- |
| Java 운영 코드 | `git ls-files 'backend/*/src/main/java/*.java' \| wc -l` | 3,235개 파일 |
| 주석 밖에 한글이 있는 Java 파일 | `git ls-files 'backend/*/src/main/java/*.java' \| xargs grep -lP '^(?!\s*(\*\|//\|/\*)).*[가-힣]' \| wc -l` | 652개 파일. 줄 끝 주석을 함께 세므로 아래의 632보다 많다 |
| 도구 설명 파일 | `git ls-files 'backend/core/src/main/resources/mcp/tools/*.md' \| wc -l` | 47개 |
| 등록한 도구 | `git grep -h '@McpTool(' -- 'backend/*/src/main/java/*.java' \| wc -l` | 38개 |
| 한글이 든 그 밖의 자원 | `git ls-files 'backend/core/src/main/resources/*' \| grep -vE 'db/migration\|mcp/tools\|mcp/schemas' \| xargs grep -lP '[가-힣]'` | 지시문은 아래 표의 다섯 파일. 나머지는 설정, 낱말 목록, 품질 묶음, 써 볼 만한 일 |
| Hermes plugin | `git ls-files 'hermes/plugins/*.py' \| grep -v tests` 의 문자열을 Python `ast` 로 읽음 | `fos-ctx` 의 11개 파일. `dashboard-profile-api` 는 관리자 오류 글뿐이다 |
| profile 틀과 판단 profile | `git ls-files 'hermes/profile-template/*' 'hermes/judge-profile/*' \| xargs grep -nP '^(?!\s*#).*[가-힣]'` | 0건 |

Java 는 주석을 뺀 문자열과 텍스트 블록을 모두 뽑아 셌다. 한글이 든 문자열은 632개 파일에 4,515개, 235,036자다.
거기서 로그 925개, 던지는 예외 233개, 애너테이션과 정규식 35개를 뺐다. 남은 문자열이 있는 358개 파일을 모두 읽어 지시문 174개와 아닌 것 184개로 나눴고, 다시 확인하며 모델에게 금지나 멈춤을 알리는 셋을 지시문으로 옮겨 **지시문 177개, 아닌 것 181개**다.
영어로만 된 글은 빈칸이 있는 긴 영어 문자열을 따로 찾아 읽었다. 모델에게 가는 것은 도구의 영어 요지뿐이다.

지시문이 아닌 181개 파일은 이렇다.

| 무엇 | 예 | 까닭 |
| --- | --- | --- |
| 화면, 알림, 카드 문구 | `TaskNotices`, `SavedLoginSafety`, `BrowserPageActRunner` | 사람이 읽는다. 승인 카드의 결과처럼 모델이 같은 글을 함께 받는 자리도 화면 문구가 원본이다 |
| 관리자와 개발자의 오류, 고칠 때의 경고 | `ToolArguments`, `ConnectorListings`, `InstructionSections` 의 경고 | 모델이 받지 않는다 |
| 평가 문항과 채점의 대조 문장 | `DeployCheckItems`, `EvaluationFacts`, `AnswerQualityJudge` | 시험 입력이다 |
| 서버 규칙의 낱말과 정규식 | `MemoryTopicSimilarity` | 서버가 읽는다 |
| 칸 설명과 자료의 이름표 | `MemoryKindArguments`, `MidTurnJudgeInput`, `EntrustedWorks` | 규격이거나 모델이 읽을 자료의 이름이다 |
| 가림 표시와 작업 기록의 이름 | `LoginEntry`, `RunWorkLogs` | 시키는 글이 아니다 |

목록에 넣지 않은 모델 입력이 둘 더 있다.

- 화면 단추가 사용자 말로 보내는 글(`web/src/lib/handoff.ts` 의 9개 안팎, 써 볼 만한 일의 예시). 대화에 사용자의 메시지로 보이는 화면 문구라 뺀다.
- 플러그인의 스킬 36개 파일 166,645자와 도구 선언의 설명 약 3만 자(커리어 28개, tossinvest 5개, GitHub, Gmail, Google Calendar 하나씩). 스펙 DECISION28 에 따라 뺀다.

옮기는 동안 새 지시문이 코드에 들어오면 이 목록이 낡는다. "소스에 지시문이 다시 생기지 않게 하기" 의 검사가 이 목록을 이어받는다.

### 목록

Java 파일은 `backend/core/src/main/java/com/bifos/assistant/` 아래의 경로이고, 자원 파일은 `backend/core/src/main/resources/` 아래의 경로다. Hermes plugin 은 `hermes/plugins/fos-ctx/` 아래다.

#### 실행에 넣는 지침과 맥락

Java 파일 73개, 85,535자다.

| 지금 자리 | 글자 수 | 쓰는 실행 | 안에 든 이름 | 안전 규칙 |
| --- | --- | --- | --- | --- |
| `chat/artifact/application/ArtifactService.java` | 4,544 | 대화 답 | `vision_analyze`, `image_url`, `read_file` 외 13 | 아니오 |
| `chat/artifact/application/WorkFolderNotice.java` | 518 | 대화 답 | `file_space_put`, `file_space_search`, `file_space_read` | 아니오 |
| `db/instructions/changes/document-input/1.md`(옮김) | 100 | 대화 답, 맡긴 실행 | 없음 | 아니오 |
| `db/instructions/changes/photo-input/1.md`(옮김) | 1,359 | 대화 답 | `attachment_id`, `attachment_inspect`, `read_file` 외 2 | 아니오 |
| `chat/attachment/application/SentTextAttachments.java` | 189 | 대화 답 | `with_user_message` | 아니오 |
| `chat/attachment/application/dto/SentTextHandover.java` | 74 | 대화 답 | 없음 | 아니오 |
| `chat/contentdraft/domain/ContentDraftBindingChoiceException.java` | 117 | 대화 답 | `bindingId` | 아니오 |
| `chat/reply/application/ReplyInput.java` | 572 | 대화 답 | 없음 | 아니오 |
| `chat/room/application/RoomContext.java` | 267 | 대화 요약 | 없음 | 일부 문장: 바깥 글 |
| `db/instructions/changes/starter-suggestions/1.md`(옮김) | 178 | 추천 질문 | 없음 | 일부 문장: 승인 |
| `chat/turn/application/ChatDeliveryInput.java` | 184 | 대화 답 | 없음 | 일부 문장: 바깥 글 |
| `chat/turn/application/ChatRunEvents.java` | 109 | 대화 답 | 없음 | 아니오 |
| `chat/turn/application/ChatService.java` | 174 | 대화 답 | 없음 | 아니오 |
| `db/instructions/changes/delegation-targets/1.md`(옮김) | 2,697 | 대화 답, 아침 브리핑 | `agent_delegate`, `agent_code`, `agent_delegate_steps` 외 6 | 일부 문장: 승인, 개인 정보, 바깥 글 |
| `chat/turn/application/DelegationTargetsInstructions.java` 의 로그인과 구매 문장 | 340 | 대화 답, 아침 브리핑 | `agent_delegate_steps`, `purchase_scope` | 일부 문장: 결제 |
| `chat/turn/application/DeliveredStarts.java` | 384 | 대화 답 | `follow_up_done`, `follow_up` | 일부 문장: 승인 |
| `chat/turn/application/MentionInputs.java` | 134 | 대화 답 | 없음 | 아니오 |
| `db/instructions/changes/open-works/1.md`(옮김) | 496 | 대화 답 | `agent_stop`, `agent_status`, `agent_delegate_steps` 외 2 | 일부 문장: 승인, 바깥 글 |
| `db/instructions/changes/waiting-asks/1.md`(옮김) | 499 | 대화 답 | `agent_ask_answer`, `agent_status`, `agent_delegate_steps` 외 1 | 일부 문장: 승인, 바깥 글 |
| `chat/turn/application/WaitingAsksInstructions.java` 의 구매 문장(`open-works` 도 쓴다) | 245 | 대화 답 | `purchase_not_granted`, `replaces`, `agent_stop` 외 5 | 일부 문장: 결제 |
| `chat/turn/application/dto/SkillCommand.java` | 83 | 대화 답 | `skill_view` | 아니오 |
| `db/instructions/changes/task-steps/1.md`(옮김) | 357 | 대화 답 | 없음 | 아니오 |
| `chat/turn/application/dto/TurnIntent.java` | 1,887 | 대화 답 | `SILENT` | 일부 문장: 승인, 결제, 비밀값, 바깥 글 |
| `db/instructions/changes/ask-format/1.md`(옮김) | 959 | 대화 답 | `ask` 블록과 속성 이름 | 아니오 |
| `db/instructions/changes/answer-format/1.md`(옮김) | 1,216 | 대화, 예약, 살펴보기 | `follow_up_list`, `GFM` | 일부 문장: 승인, 결제 |
| `db/instructions/changes/approval-card/1.md`, `relogin/1.md`, `relogin/2.md`(간편인증을 직접 누른다), `connection-card/1.md`(옮김) | 3,238 | 대화, 예약, 살펴보기 | `browser_login_needed`, `not_login`, `browser_handoff` 외 9 | 예: 승인, 결제, 비밀값, 바깥 글 |
| `context/application/AssistantNameInstructions.java` | 117 | 대화, 예약, 살펴보기 | 없음 | 예: 바깥 글(이름 속 지시) |
| `db/instructions/changes/calendar/1.md`(옮김) | 1,772 | 대화, 예약, 살펴보기 | `calendar_id`, `memory_remember` | 일부 문장: 승인 |
| `db/instructions/connected-facts.md`(옮김) | 1,481 | 대화, 예약, 살펴보기 | `agent_report`, `connection_not_needed` | 아니오 |
| `context/application/ContextAssembler.java`("도구 호출" 은 `db/instructions/changes/tool-call/1.md`, "최신 정보와 출처" 는 `db/instructions/changes/search/1.md` 로 옮김) | 2,276 | 대화, 예약, 살펴보기 | `tool_call`, `web_search`, `web_extract` 외 2 | 아니오 |
| `db/instructions/changes/memory/1.md`(`3.md` 가 계좌번호를 저장한 계좌로 보내는 부분을 더하고, `4.md` 가 지우라는 말을 `user_said` 로 옮기게 함), `personal-knowledge/1.md`, `linked-records/1.md`, `next-step-habit/1.md`, `work-wrapup/1.md`(옮김) | 9,300 | 대화, 예약, 살펴보기 | `memory_remember`, `memory_id`, `memory_forget` 외 6 | 일부 문장: 승인, 결제, 비밀값 |
| `context/application/MemorySearchSection.java` | 174 | 대화 | `memory_read` | 일부 문장: 바깥 글 |
| `db/instructions/changes/plan-preview/1.md`(옮김) | 1,136 | 대화 답 | `agent_delegate_steps`, `plan_only`, `agent_stop` 외 8 | 일부 문장: 승인 |
| `context/application/PlanPreviewInstructions.java` 의 구매 문장 | 1,338 | 대화 답 | `purchase_scope`, `purchase_sites`, `purchase_reach` 외 4 | 일부 문장: 승인, 결제 |
| `db/instructions/changes/reported-problem/1.md`(옮김) | 988 | 대화, 예약, 살펴보기 | `task_delete`, `task_set_state`, `agent_delegate` | 일부 문장: 승인, 결제 |
| `db/instructions/changes/result-block/1.md`(옮김) | 2,778 | 대화, 예약, 살펴보기 | `product_page_read` | 일부 문장: 결제 |
| `db/instructions/changes/service-concepts/`(옮김) | 4,145 | 대화, 예약, 살펴보기 | `task_create`, `task_delete`, `memory_forget` 외 11 | 일부 문장: 승인 |
| `db/instructions/changes/browser-guide/1.md`(옮김) | 560 | 대화, 예약, 살펴보기 | `task_knowledge_read`, `overlay_unavailable` | 예: 승인, 결제, 비밀값 |
| `db/instructions/changes/task-knowledge/1.md`(옮김) | 1,522 | 대화, 예약, 살펴보기 | `task_knowledge_read`, `task_knowledge_write`, `includes_unverified` 외 1 | 일부 문장: 승인, 결제, 비밀값 |
| `db/instructions/changes/tool-failure/1.md`(옮김) | 1,746 | 대화, 예약, 살펴보기 | 없음 | 예: 승인, 결제, 바깥 글 |
| `context/application/TurnDate.java` | 87 | 대화, 예약, 살펴보기 | `EEEE` | 아니오 |
| `context/application/UserProfileInstructions.java` | 705 | 대화, 예약, 살펴보기 | `memory_remember`, `knowledge_write`, `user_profile_update` 외 1 | 아니오 |
| `db/instructions/changes/verify-before-answer/1.md`(옮김) | 1,077 | 대화, 예약, 살펴보기 | `web_search` | 아니오 |
| `context/domain/ResultHeader.java` | 64 | 대화, 예약, 살펴보기 | 없음 | 아니오 |
| `context/domain/UnattendedInstructions.java` | 1,371 | 사람 없는 실행 | `follow_up_propose`, `follow_up_list`, `work_tree_list` | 예: 승인(사람 없는 실행) |
| `followup/domain/ProposalText.java` | 383 | 도구 설명과 결과 | 없음 | 아니오 |
| `memory/taskknowledge/application/TaskOverlayRules.java` | 191 | 도구 결과 | 없음 | 일부 문장: 비밀값 |
| `proactive/check/application/ProactiveCheckInput.java` | 435 | 먼저 살펴보기 | 없음 | 아니오 |
| `db/instructions/changes/proactive-check/1.md`(옮김) | 5,119 | 먼저 살펴보기 | `fos-check-result` 블록과 칸 이름, `agent_delegate`, `memory_read` | 일부 문장: 승인, 바깥 글, 개인 정보 |
| `proactive/check/briefing/application/BriefingInput.java` | 180 | 아침 브리핑 | 없음 | 아니오 |
| `db/instructions/changes/briefing/`(옮김) | 3,645 | 아침 브리핑 | `agent_delegate`, `agent_status`, `wait_seconds` 외 11 | 일부 문장: 승인, 결제, 비밀값, 바깥 글 |
| `db/instructions/changes/check-safety/1.md`(옮김) | 219 | 먼저 살펴보기, 아침 브리핑 | `clarify` | 일부 문장: 승인, 결제, 비밀값 |
| `db/instructions/changes/knowledge-seed/1.md`(옮김) | 731 | 기억 정리 | `knowledge_write`, `memory_search`, `memory_forget` 외 1 | 일부 문장: 승인, 바깥 글 |
| `db/instructions/changes/memory-organize/1.md`(옮김) | 1,818 | 기억 정리 | `knowledge_archive`, `memory_remember`, `replaces` 외 15 | 일부 문장: 승인, 비밀값, 바깥 글, 개인 정보, 삭제 |
| `db/instructions/changes/profile-seed/1.md`(옮김) | 1,637 | 기억 정리 | `profile-seed` 블록과 칸 이름 | 일부 문장: 바깥 글 |
| `db/instructions/changes/task-suggestions/1.md`(옮김) | 6,819 | 맡길 일 제안 | `memory_search`, `memory_read`, `browser_page_open` 외 21 | 일부 문장: 승인, 결제, 비밀값, 바깥 글 |
| `db/instructions/changes/watch/1.md`(옮김) | 1,757 | 지켜보기 | `browser_login_needed`, `clarify`, `watch-result` 외 6 | 일부 문장: 승인, 결제, 비밀값, 바깥 글 |
| `quality/application/ScenarioMeaningJudge.java` | 569 | 품질 평가의 뜻 판단 | 없음 | 아니오 |
| `quality/application/ScenarioUnattended.java` | 303 | 품질 평가의 뜻 판단 | 없음 | 아니오 |
| `shared/util/ExternalData.java` | 66 | 바깥 글을 싣는 모든 곳 | 없음 | 예: 바깥 글 |
| `shared/util/ToolFailureText.java` | 20 | 바깥 글을 싣는 모든 곳 | 없음 | 아니오 |
| `skill/upload/domain/SkillAgentNotice.java` | 201 | 스킬이 있는 에이전트 | `skill_manage`, `skill_view` | 아니오 |
| `task/application/BriefingResumeRecords.java` | 916 | 예약 작업 | `browser_login_needed`, `follow_up_done`, `follow_up` | 일부 문장: 승인 |
| `task/application/TaskAgentRequests.java` | 1,692 | 예약 작업 | `start_text`, `task_update`, `drop_request_ids` 외 5 | 아니오 |
| `task/application/WatchResume.java` | 671 | 예약 작업 | `agent_delegate_steps`, `purchase_scope`, `PREPARE` 외 1 | 일부 문장: 승인, 결제 |
| `db/instructions/changes/work-board/1.md`(옮김) | 738 | 대화, 예약 | `follow_up_done`, `work_tree_list`, `work_tree_read` 외 4 | 일부 문장: 승인, 바깥 글 |
| `worktree/application/WorkTreeToolReads.java` | 143 | 대화, 도구 결과 | `work_tree_list` | 아니오 |

#### 도구의 설명과 결과

Java 파일 51개, 51,732자다.

| 지금 자리 | 글자 수 | 쓰는 실행 | 안에 든 이름 | 안전 규칙 |
| --- | --- | --- | --- | --- |
| `mcp/application/McpApprovalResumeTool.java` | 475 | 도구 설명과 결과 | `pointsMode`, `cardId` | 예: 승인, 결제, 비밀값 |
| `mcp/tool/ask/application/service/McpAskTool.java` | 2,290 | 도구 설명과 결과 | `ask_user` | 일부 문장: 비밀값 |
| `mcp/application/McpBrowserActPlan.java` | 380 | 도구 설명과 결과 | `browser_handoff` | 예: 승인, 결제 |
| `mcp/application/McpBrowserTabTools.java` | 1,116 | 도구 설명과 결과 | `browser_login_needed`, `browser_page_open`, `browser_page_read` 외 2 | 일부 문장: 결제 |
| `mcp/application/McpSimilarTopics.java` | 303 | 도구 설명과 결과 | `user_profile_update`, `memory_id`, `memory_remember` 외 1 | 아니오 |
| `mcp/application/McpTaskTools.java` | 5,004 | 도구 설명과 결과 | `task_list`, `request_quotes`, `daily_limit` 외 16 | 일부 문장: 승인, 바깥 글 |
| `mcp/application/McpToolCatalog.java` | 8,436 | 도구 설명과 결과 | `memory_search`, `memory_read`, `task_knowledge_read` 외 48 | 예: 승인, 결제, 비밀값 |
| `mcp/application/McpToolService.java` | 903 | 도구 설명과 결과 | `secret_refused`, `memory_search`, `memory_read` 외 3 | 예: 비밀값 |
| `mcp/browser/application/BriefingBrowserScope.java` | 31 | 도구 설명과 결과 | 없음 | 아니오 |
| `mcp/browser/application/BrowserOwnedSites.java` | 99 | 도구 설명과 결과 | `service_connect`, `connector_id` | 아니오 |
| `mcp/browser/application/BrowserPurchaseGrant.java` | 2,062 | 도구 설명과 결과 | `browser_page_act`, `handoff_required`, `handoff_reason` 외 6 | 예: 승인, 결제 |
| `mcp/browser/application/BrowserShownCodes.java` | 136 | 도구 설명과 결과 | 없음 | 아니오 |
| `mcp/browser/application/BrowserToolAccess.java` | 332 | 도구 설명과 결과 | `browser_page_read`, `browser_turn_wait` | 아니오 |
| `mcp/browser/application/BrowserTurnRequests.java` | 695 | 도구 설명과 결과 | `browser_turn_wait` | 아니오 |
| `mcp/browser/application/McpBrowserLoginNeededTool.java` | 3,950 | 도구 설명과 결과 | `browser_turn_wait`, `browser_page_read`, `browser_page_click` 외 14 | 예: 승인, 결제, 비밀값 |
| `mcp/browser/application/McpBrowserRetries.java` | 80 | 도구 설명과 결과 | 없음 | 아니오 |
| `mcp/browser/application/McpBrowserSimpleAuthRequestTool.java` | 3,521 | 도구 설명과 결과 | `browser_handoff`, `browser_page_read`, `previous_requested_at` 외 12 | 예: 승인 |
| `mcp/browser/application/McpBrowserTurnWaitTool.java` | 695 | 도구 설명과 결과 | `gave_up` | 아니오 |
| `mcp/browser/application/McpServiceConnectTool.java` | 2,246 | 도구 설명과 결과 | `browser_page_read`, `browser_login_needed`, `connector_list` 외 7 | 일부 문장: 비밀값 |
| `mcp/payment/application/McpPaymentTools.java` | 3,133 | 도구 설명과 결과 | `human_check`, `browser_simple_auth_request`, `unknown_screen` 외 14 | 예: 승인, 결제, 비밀값 |
| `mcp/presentation/McpController.java` | 223 | 도구 설명과 결과 | `memory_search` | 아니오 |
| `mcp/presentation/McpPaymentCalls.java` | 147 | 도구 설명과 결과 | `payment_handoff`, `browser_handoff` | 아니오 |
| `mcp/presentation/ToolGuardController.java` | 72 | 도구 설명과 결과 | 없음 | 아니오 |
| `mcp/registry/application/dto/RetryFailure.java` | 73 | 도구 설명과 결과 | 없음 | 아니오 |
| `mcp/registry/domain/McpArgumentsRejected.java` | 43 | 도구 설명과 결과 | 없음 | 아니오 |
| `mcp/tool/artifact/application/McpArtifactTool.java` | 415 | 도구 설명과 결과 | `source_url` | 아니오 |
| `mcp/tool/artifact/application/dto/ArtifactWriteArguments.java` | 549 | 도구 설명과 결과 | `source_url` | 아니오 |
| `mcp/tool/connector/application/McpConnectorListTool.java` | 138 | 도구 설명과 결과 | 없음 | 아니오 |
| `mcp/tool/contentdraft/application/McpContentDraftTools.java` | 369 | 도구 설명과 결과 | `bindingId`, `currentRevision`, `snapshotId` | 아니오 |
| `mcp/tool/conversation/application/McpConversationTools.java` | 771 | 도구 설명과 결과 | `conversation_read`, `conversation_search`, `searchedFrom` | 아니오 |
| `mcp/tool/delegate/application/service/McpAskAnswerTool.java` | 416 | 도구 설명과 결과 | `agent_delegate_steps`, `work_id`, `ask_id` | 아니오 |
| `mcp/tool/delegate/application/support/WorkLookupFailure.java` | 117 | 도구 설명과 결과 | `work_id`, `subtask_id`, `execution_id` 외 1 | 아니오 |
| `mcp/tool/delegate/application/support/DelegationCalls.java` | 137 | 도구 설명과 결과, 일을 만드는 맡기기가 거절된 뒤의 다음 행동 안내 | `agent_status`, `agent_stop`, `subtask_id` 외 8 | 일부 문장: 승인 |
| `mcp/tool/delegate/application/support/PlannedWorks.java` | 392 | 도구 설명과 결과, 계획을 만드는 맡기기가 거절된 뒤의 다음 행동 안내 | `work_id`, `execution_id`, `agent_status` 외 5 | 아니오 |
| `db/instructions/changes/delegate-result/1.md`(옮김) | — | 맡기기와 상태 도구의 결과 | `waiting_for`, `questions` | 일부 문장: 사실 |
| `mcp/tool/delegate/application/support/SingleDelegations.java` | — | 이미 보낸 결제와 할 일로 옮긴 결제의 결과 안내, 실행 하나를 맡기기가 거절된 뒤의 다음 행동 안내 | 없음 | 일부 문장: 결제 |
| `mcp/tool/delegate/application/support/WorkStates.java` | — | 결과를 모르는 결제의 재시도 금지와 다음 행동 안내 | `agent_status`, `browser_holder`, `waiting_for` 외 1 | 일부 문장: 결제 |
| `mcp/tool/file/application/McpFileSpacePut.java` | 479 | 도구 설명과 결과 | 없음 | 아니오 |
| `mcp/tool/file/application/McpFileSpaceRead.java` | 695 | 도구 설명과 결과 | `next_offset`, `file_space_search` | 아니오 |
| `mcp/tool/file/application/McpFileSpaceSearch.java` | 325 | 도구 설명과 결과 | `file_space_read` | 아니오 |
| `mcp/tool/followup/application/McpFollowUpTools.java` | 1,712 | 도구 설명과 결과 | `follow_up_propose`, `due_at`, `work_tree_list` 외 2 | 아니오 |
| `mcp/tool/knowledge/application/McpKnowledgeTools.java` | 1,229 | 도구 설명과 결과 | `document_key`, `memory_search`, `memory_id` 외 1 | 아니오 |
| `mcp/tool/mediaobservation/application/McpMediaObservationTools.java` | 31 | 도구 설명과 결과 | `currentRevision` | 아니오 |
| `mcp/tool/memory/application/McpMemoryForgetTool.java` | 900 | 도구 설명과 결과 | `remaining_title`, `remaining_content`, `remaining_summary` 외 1 | 일부 문장: 승인 |
| `mcp/tool/memory/application/McpMemoryReadTool.java` | 85 | 도구 설명과 결과 | `memory_search` | 아니오 |
| `mcp/tool/memory/application/McpMemoryRemember.java` | 1,513 | 도구 설명과 결과 | `user_profile_update`, `knowledge_archive`, `knowledge_write` 외 2 | 아니오 |
| `mcp/tool/report/application/McpReportTool.java` | 69 | 도구 설명과 결과 | `agent_report` | 아니오 |
| `mcp/tool/taskknowledge/application/McpTaskKnowledgeRead.java` | 77 | 도구 설명과 결과 | 없음 | 일부 문장: 바깥 글 |
| `mcp/tool/taskknowledge/application/McpTaskKnowledgeWrites.java` | 2,299 | 도구 설명과 결과 | `task_knowledge_read`, `item_id`, `expected_revision` 외 1 | 아니오 |
| `mcp/tool/userprofile/application/McpUserProfileTools.java` | 526 | 도구 설명과 결과 | `user_profile_read` | 아니오 |
| `mcp/tool/worktree/application/McpWorkTreeTools.java` | 258 | 도구 설명과 결과 | `work_tree_list` | 아니오 |

#### 맡긴 실행과 결과 전달

Java 파일 21개, 9,922자다.

| 지금 자리 | 글자 수 | 쓰는 실행 | 안에 든 이름 | 안전 규칙 |
| --- | --- | --- | --- | --- |
| `orchestration/delegation/application/AgentDelegationService.java` | 539 | 맡긴 실행, 결과 답 | `agent_report`, `connection_not_needed`, `executionId` | 아니오 |
| `db/instructions/changes/child-ask/1.md`(옮김) | — | 맡은 에이전트의 질문 | `ask_user` | 일부 문장: 승인, 바깥 글 |
| `orchestration/delegation/application/DelegationOutput.java` | 53 | 맡긴 실행, 결과 답 | 없음 | 아니오 |
| `orchestration/subtask/application/DelegatedAskResumes.java` | 1,460 | 맡긴 실행, 결과 답 | `ask_user` | 일부 문장: 승인, 결제 |
| `db/instructions/changes/subtask-input/1.md`(옮김) | — | 하위 작업에 보내는 글 | `achieved`, `site_blocked`, `sensitive` | 일부 문장: 승인, 이중 제출, 비밀값, 개인 정보 |
| `orchestration/subtask/application/SubtaskRunner.java` | — | 승인 뒤 재개, 결제와 구매 제한, 로그인 중단 안내 | `agent_report`, `purchase_candidates` | 일부 문장: 승인, 결제 |
| `orchestration/subtask/application/WorkViews.java` | 403 | 맡긴 실행, 결과 답 | `agent_delegate` | 일부 문장: 결제 |
| `orchestration/subtask/application/dto/ReportOutcome.java` | 40 | 맡긴 실행, 결과 답 | 없음 | 아니오 |
| `orchestration/subtask/application/dto/WorkStepOrder.java` | 259 | 맡긴 실행, 결과 답 | `agent_code` | 아니오 |
| `orchestration/subtask/domain/AskContent.java` | 142 | 맡긴 실행, 결과 답 | 없음 | 아니오 |
| `orchestration/subtask/domain/AskSave.java` | 172 | 맡긴 실행, 결과 답 | 없음 | 아니오 |
| `orchestration/subtask/domain/DelegationFailureText.java` | 229 | 맡긴 실행, 결과 답 | 없음 | 아니오 |
| `orchestration/subtask/domain/SubtaskReportRules.java` | 89 | 맡긴 실행, 결과 답 | 없음 | 아니오 |
| `orchestration/subtask/domain/WorkPlan.java` | 154 | 맡긴 실행, 결과 답 | 없음 | 아니오 |
| `orchestration/subtask/domain/type/AskSaveResult.java` | 342 | 맡긴 실행, 결과 답 | 없음 | 일부 문장: 비밀값 |
| `orchestration/trace/application/EventToolGuard.java` | 754 | 맡긴 실행, 결과 답 | `memory_search`, `memory_read` | 아니오 |
| `orchestration/trace/application/NativeDelegationResultSource.java` | 177 | 맡긴 실행, 결과 답 | 없음 | 아니오 |
| `orchestration/work/application/RedelegationLimit.java` | 26 | 맡긴 실행, 결과 답 | 없음 | 아니오 |
| `orchestration/work/application/WorkDelegations.java` | 294 | 맡긴 실행, 결과 답 | `work_id`, `agent_status` | 일부 문장: 승인 |
| `orchestration/work/application/WorkPlanDrafts.java` | 269 | 맡긴 실행, 결과 답 | `work_id`, `agent_status`, `agent_code` 외 1 | 아니오 |
| `orchestration/work/application/WorkPlans.java` | 171 | 맡긴 실행, 결과 답 | `work_id` | 아니오 |
| `db/instructions/changes/work-result/1.md`(옮김) | — | 맡긴 일의 결과를 받는 대화 실행, 맡기기와 상태 도구의 결과 | `task`, `external-data` | 일부 문장: 승인, 바깥 글 |
| `orchestration/work/application/WorkResultSource.java` | — | 구매와 결제 결과 안내, 승인 거절 뒤 재시도 제한 | `purchase_not_granted`, `agent_delegate_steps` | 일부 문장: 승인, 결제 |

#### 플러그인, 승인, 결제, 로그인

Java 파일 32개, 30,105자다.

| 지금 자리 | 글자 수 | 쓰는 실행 | 안에 든 이름 | 안전 규칙 |
| --- | --- | --- | --- | --- |
| `browser/login/application/LoginJudge.java` | 772 | 로그인 화면 판단 | `readable_refs` | 예: 결제, 비밀값, 바깥 글 |
| `connector/action/domain/type/HandoffNeed.java` | 676 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | 없음 | 일부 문장: 결제 |
| `connector/approval/application/ConnectorActionResultSource.java` | 1,298 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `approval_resume` | 일부 문장: 승인, 결제 |
| `connector/approval/application/ConnectorApprovalReply.java` | 263 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | 없음 | 예: 승인 |
| `connector/approval/application/ConnectorApprovalResume.java` | 930 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `approval_resume` | 예: 승인, 결제 |
| `connector/approval/application/ConnectorCheckoutOutcome.java` | 462 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `browser_page_read`, `browser_page_act`, `approval_resume` | 일부 문장: 승인 |
| `connector/approval/application/ConnectorFinancialIntake.java` | 1,259 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | 없음 | 예: 승인 |
| `connector/approval/application/ConnectorFinancialProducer.java` | 300 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | 없음 | 예: 결제 |
| `connector/approval/application/ConnectorPolicyService.java` | 1,054 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `follow_up_propose` | 일부 문장: 승인 |
| `connector/approval/application/PurchaseOrderScreens.java` | 868 | 결제 화면 판단 | `chargeKrw`, `orderTotalKrw`, `productMatches` 외 1 | 예: 승인, 결제, 비밀값, 바깥 글 |
| `connector/approval/application/dto/PaymentHandoffResult.java` | 115 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | 없음 | 일부 문장: 결제 |
| `connector/connection/application/SpecialistAgentCreator.java` | 88 | 새 전문 에이전트의 성격 글 | 없음 | 아니오 |
| `connector/handoff/application/ConnectorSubtaskWaits.java` | 923 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `approval_resume`, `ask_user`, `agent_delegate` | 일부 문장: 승인, 결제, 비밀값 |
| `connector/handoff/application/HandoffButtons.java` | 535 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | 없음 | 아니오 |
| `connector/handoff/application/HandoffRelogins.java` | 53 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | 없음 | 아니오 |
| `connector/handoff/application/HandoffStopReplies.java` | 166 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | 없음 | 아니오 |
| `connector/handoff/application/LoginReopens.java` | 788 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `browser_login_needed`, `purchase_candidates`, `service_connect` | 일부 문장: 승인, 결제 |
| `connector/offer/application/CheckoutDrafts.java` | 1,010 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `prepare_offer`, `approval_resume`, `browser_page_open` 외 1 | 일부 문장: 승인, 결제 |
| `connector/offer/application/ChoiceCards.java` | 1,212 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `purchase_preview_report`, `humanConfirms` | 일부 문장: 결제 |
| `connector/offer/application/ChoiceReports.java` | 892 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `candidateId`, `optionIds`, `lastFour` 외 1 | 일부 문장: 결제, 비밀값 |
| `connector/offer/application/LastChoiceOffers.java` | 2,123 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `orderSubtotalKrw`, `shippingKrw`, `discountKrw` 외 10 | 일부 문장: 결제 |
| `connector/offer/application/ProductOfferIntakeService.java` | 864 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `ask_user`, `approval_resume` | 일부 문장: 승인, 결제 |
| `connector/offer/application/ProductOffers.java` | 293 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `approval_resume`, `agent_delegate` | 일부 문장: 승인, 결제, 비밀값 |
| `connector/offer/application/SubtaskOfferWaits.java` | 578 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `approval_resume`, `agent_delegate`, `prepare_offer` | 일부 문장: 비밀값 |
| `connector/offer/domain/LastChoice.java` | 431 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `expectedTotalKrw`, `noShipping`, `balanceKrw` 외 2 | 일부 문장: 결제 |
| `connector/payment/application/PaymentContinuations.java` | 2,161 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `browser_handoff`, `browser_page_open`, `payment_orders_report` 외 9 | 예: 승인, 결제 |
| `connector/payment/application/PaymentFlows.java` | 1,683 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `agent_report`, `orderedAt`, `lookupId` 외 1 | 예: 승인, 결제 |
| `connector/payment/application/PaymentHandoffService.java` | 1,191 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `browser_handoff`, `differentOrder`, `ORDER_SHEET` | 예: 결제 |
| `connector/payment/application/PaymentOrderJudge.java` | 4,306 | 결제 확인 판단 | `sentAt`, `orderedAt`, `orderedOn` 외 12 | 예: 승인, 결제, 비밀값, 바깥 글 |
| `connector/payment/application/PaymentScreens.java` | 2,272 | 결제 화면 판단 | `productMatches`, `paidKrw`, `optionsMatch` 외 5 | 예: 승인, 결제, 비밀값, 바깥 글 |
| `connector/secret/application/ConnectorRelay.java` | 104 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | 없음 | 아니오 |
| `connector/workloop/application/WorkLoopLoginRequests.java` | 435 | 플러그인 도구와 승인, 넘기기 뒤 이어 가기 | `service_connect` | 아니오 |

#### 도구 설명 파일

`mcp/tools/*.md` 에 있던 설명과 각 도구의 영어 요지는 모두 DB 지시문으로 옮겼다. 쓰는 실행은 모두 그 도구를 받은 실행이다.

| 지금 자리 | 글자 수 | 쓰는 실행 | 안에 든 이름 | 안전 규칙 |
| --- | --- | --- | --- | --- |
| `db/instructions/changes/tool-account-card/1.md`(옮김. `2.md` 가 계좌가 둘 이상이면 먼저 묻는 문장을 보호함) | 273 | 도구 설명 | `action`, `SHOW`, `DELETE`, `account_id` | 일부 문장: 승인, 개인 정보, 삭제, 바깥 글 |
| `db/instructions/changes/tool-account-list/1.md`(옮김) | 160 | 도구 설명 | 없음 | 일부 문장: 개인 정보 |
| `db/instructions/changes/tool-account-save/1.md`(옮김) | 1,333 | 도구 설명 | `asked`, `true`, `false`, `number_tail` | 일부 문장: 승인, 비밀값, 개인 정보, 삭제, 바깥 글 |
| `db/instructions/changes/tool-agent-ask-answer/1.md`(옮김) | 359 | 도구 설명 | `work_id`, `ask_id` | 아니오 |
| `db/instructions/changes/tool-agent-delegate/1.md`(옮김. `2.md` 가 되풀이하지 않을 것을 질문에서 선택지로 좁히고 `3.md` 가 읽기 전에 먼저 맡기라는 문장을 뺌) | 2,051 | 도구 설명 | `agent_code`, `agent_list`, `agent_delegate_steps` 외 9 | 일부 문장: 승인, 결제 |
| `db/instructions/changes/delegation-tier-rules/1.md`(옮김) | 294 | 도구 설명 | `model_tier` | 일부 문장: 결제 |
| `db/instructions/changes/tool-agent-delegate-steps/1.md`(옮김. `2.md` 가 읽기 전에 먼저 맡기라는 문장을 빼고 사 달라는 부탁은 사용자의 말에서만 읽게 함) | 3,626 | 도구 설명 | `agent_delegate`, `agent_code`, `agent_status` 외 29 | 일부 문장: 승인, 결제 |
| `db/instructions/changes/tool-agent-list/1.md`(옮김) | 268 | 도구 설명 | `detached_connectors` 외 4 | 일부 문장: 승인 |
| `db/instructions/changes/tool-agent-report/1.md`(옮김) | 2,049 | 도구 설명 | `ask_user`, `site_blocked`, `site_refused` 외 6 | 일부 문장: 승인, 결제, 비밀값 |
| `db/instructions/changes/tool-agent-status/1.md`(옮김) | 561 | 도구 설명 | `work_id`, `subtask_id`, `execution_id` 외 4 | 아니오 |
| `db/instructions/changes/tool-agent-stop/1.md`(옮김) | 392 | 도구 설명 | `agent_delegate`, `agent_delegate_steps`, `subtask_id` 외 11 | 일부 문장: 승인, 결제 |
| `db/instructions/changes/tool-artifact-write/1.md`(옮김) | 375 | 도구 설명 | 없음 | 아니오 |
| `db/instructions/changes/tool-browser-file-save/1.md`(옮김) | 781 | 도구 설명 | `EARLIER_FILE`, `file`, `NOT_THIS_CONVERSATION`, `link` | 일부 문장: 승인, 개인 정보, 바깥 글 |
| `db/instructions/changes/tool-connector-list/1.md`(옮김) | 936 | 도구 설명 | `service_connect`, `connector_id`, `thisAgent` 외 1 | 아니오 |
| `db/instructions/changes/tool-content-draft-image/1.md`(옮김) | 211 | 도구 설명 | `photo_dir`, `assetId`, `fileName` 외 2 | 아니오 |
| `db/instructions/changes/tool-content-draft-preview/1.md`(옮김) | 212 | 도구 설명 | `assetIds`, `omittedAssetIds`, `bindingId` | 아니오 |
| `db/instructions/changes/tool-content-draft-read/1.md`(옮김) | 49 | 도구 설명 | 없음 | 아니오 |
| `db/instructions/changes/tool-content-draft-save/1.md`(옮김) | 313 | 도구 설명 | `content_draft_preview`, `snapshotId`, `SUCCEEDED` 외 1 | 일부 문장: 승인 |
| `db/instructions/changes/tool-content-draft-write/1.md`(옮김) | 313 | 도구 설명 | `requestId`, `assetId` | 아니오 |
| `db/instructions/changes/tool-conversation-read/1.md`(옮김) | 326 | 도구 설명 | `conversation_search`, `isError` | 일부 문장: 승인, 바깥 글 |
| `db/instructions/changes/tool-conversation-search/1.md`(옮김) | 1,026 | 도구 설명 | `memory_search`, `nextCursor`, `searchedFrom` 외 1 | 일부 문장: 승인, 바깥 글 |
| `db/instructions/changes/tool-file-space-put/1.md`(옮김) | 425 | 도구 설명 | `image_generate` | 아니오 |
| `db/instructions/changes/tool-file-space-read/1.md`(옮김) | 719 | 도구 설명 | `file_space_search`, `next_offset`, `isError` | 일부 문장: 바깥 글 |
| `db/instructions/changes/tool-file-space-search/1.md`(옮김) | 503 | 도구 설명 | `file_space_read`, `savedOn`, `isError` | 아니오 |
| `db/instructions/changes/tool-follow-up-done/1.md`(옮김) | 934 | 도구 설명 | `follow_up_list`, `start_text`, `already_closed` 외 4 | 아니오 |
| `db/instructions/changes/tool-follow-up-list/1.md`(옮김) | 309 | 도구 설명 | `due_at`, `start_text`, `follow_up_propose` | 아니오 |
| `db/instructions/changes/tool-follow-up-propose/1.md`(옮김) | 691 | 도구 설명 | `start_text`, `due_at`, `isError` | 아니오 |
| `db/instructions/changes/tool-knowledge-archive/1.md`(옮김) | 143 | 도구 설명 | `memory_id` | 아니오 |
| `db/instructions/changes/tool-knowledge-write/1.md`(옮김) | 2,101 | 도구 설명 | `memory_remember`, `document_key`, `memory_id` 외 8 | 일부 문장: 승인, 비밀값 |
| `db/instructions/changes/tool-list-media-observations/1.md`(옮김) | 136 | 도구 설명 | 없음 | 아니오 |
| `db/instructions/changes/tool-memory-forget/1.md`(옮김. `2.md` 가 지우라는 말을 `user_said` 로 옮기게 함) | 470 | 도구 설명 | `memory_id`, `memory_search`, `remaining_content` 외 3 | 일부 문장: 승인 |
| `db/instructions/changes/tool-memory-read/1.md`(옮김) | 111 | 도구 설명 | `memory_search` | 아니오 |
| `db/instructions/changes/tool-memory-remember/1.md`(옮김. `2.md` 가 계좌를 `account_save` 로 보내는 문장을 더함) | 1,713 | 도구 설명 | `knowledge_write`, `task_knowledge_write`, `memory_id` 외 8 | 일부 문장: 승인, 비밀값 |
| `db/instructions/changes/tool-memory-search/1.md`(옮김) | 301 | 도구 설명 | 없음 | 아니오 |
| `db/instructions/changes/tool-memory-set-kinds/1.md`(옮김) | 401 | 도구 설명 | `memory_id`, `memory_search` | 일부 문장: 승인 |
| `db/instructions/changes/tool-memory-undo/1.md` | 291 | 도구 설명 | `memory_id`, `memory_remember`, `knowledge_write` 외 5 | 아니오 |
| `db/instructions/changes/tool-record-media-observation/1.md`(옮김) | 175 | 도구 설명 | 없음 | 아니오 |
| `db/instructions/changes/tool-task-knowledge-read/1.md`(옮김) | 288 | 도구 설명 | 없음 | 아니오 |
| `db/instructions/changes/tool-task-knowledge-result/1.md`(옮김) | 391 | 도구 설명 | 없음 | 아니오 |
| `db/instructions/changes/tool-task-knowledge-write/1.md`(옮김) | 1,485 | 도구 설명 | `task_knowledge_read`, `includes_unverified`, `expected_revision` 외 4 | 일부 문장: 결제 |
| `db/instructions/changes/tool-user-profile-read/1.md`(옮김) | 111 | 도구 설명 | 없음 | 아니오 |
| `db/instructions/changes/tool-user-profile-update/1.md`(옮김. `2.md` 가 바꾸라는 말을 `user_said` 로 옮기게 함) | 492 | 도구 설명 | `anniversaries_set`, `anniversaries_remove`, `isError` 외 5 | 일부 문장: 승인 |
| `db/instructions/changes/tool-work-tree-list/1.md`(옮김) | 482 | 도구 설명 | `work_tree_read`, `follow_up_list`, `isError` | 일부 문장: 승인 |
| `db/instructions/changes/tool-work-tree-read/1.md`(옮김) | 345 | 도구 설명 | `work_tree_list`, `work_id`, `subtask_id` 외 3 | 아니오 |

#### 그 밖의 자원 파일과 영어 요지

| 지금 자리 | 글자 수 | 쓰는 실행 | 안에 든 이름 | 안전 규칙 |
| --- | --- | --- | --- | --- |
| `mcp/browser-tools.json` 의 browser_page_read | 2,207 | 도구 설명 | `page_text`, `url_withheld`, `links_truncated` 외 20 | 예: 승인, 결제, 비밀값, 바깥 글 |
| `mcp/browser-tools.json` 의 browser_page_screenshot | 246 | 도구 설명 | 없음 | 예: 비밀값, 바깥 글 |
| `mcp/browser-tools.json` 의 browser_page_open | 656 | 도구 설명 | `browser_page_read`, `url_withheld`, `browser_login_needed` 외 2 | 예: 승인, 결제 |
| `mcp/browser-tools.json` 의 browser_page_click | 1,734 | 도구 설명 | `free_click`, `browser_page_act`, `agent_delegate_steps` 외 8 | 예: 승인, 결제, 비밀값 |
| `mcp/browser-tools.json` 의 browser_page_act | 1,769 | 도구 설명 | `handoff_required`, `handoff_reason`, `browser_page_read` 외 6 | 예: 승인, 결제, 비밀값 |
| `mcp/browser-tools.json` 의 texts 146개 | 12,795 | 화면 도구의 결과 | `page_text`, `human_only`, `browser_page_act` 외 21 | 예: 승인, 결제, 비밀값, 바깥 글 |
| `browser/login-judge.txt` | 16,245 | 로그인 화면 판단 | `keep_ask`, `after_submit`, `other_method` 외 22 | 예: 승인, 결제, 비밀값, 바깥 글 |
| `chat/mid-turn-judge.txt` | 992 | 도는 중에 온 메시지 판단 | `followUp` | 일부 문장: 바깥 글 |
| `mcp/purchase-reach.json` | 381 | 도구 결과 | `agent_report` | 일부 문장: 결제 |
| `mcp/site-terms.json` | 362 | 도구 결과 | 없음 | 아니오 |
| 영어 요지(`@McpTool` 의 `lead` 38개, `McpToolCatalog.ENGLISH_LEADS` 6개) | 2,829 | 도구 설명 | 없음 | 아니오 |

#### Hermes plugin `fos-ctx`

| 지금 자리 | 글자 수 | 쓰는 실행 | 안에 든 이름 | 안전 규칙 |
| --- | --- | --- | --- | --- |
| `approval_guard.py` | 261 | Hermes 안의 도구와 막음 안내 | 없음 | 예: 승인, 비밀값 |
| `argument_names.py` | 146 | Hermes 안의 도구와 막음 안내 | `tool_describe` | 아니오 |
| `attachment_inspect.py` | 775 | Hermes 안의 도구와 막음 안내 | `attachment_id` | 아니오 |
| `connector_policy.py` | 444 | Hermes 안의 도구와 막음 안내 | `remaining_attempts` | 일부 문장: 승인 |
| `generated_image.py` | 186 | Hermes 안의 도구와 막음 안내 | 없음 | 아니오 |
| `handoff.py` | 270 | Hermes 안의 도구와 막음 안내 | 없음 | 예: 비밀값 |
| `hooks.py` | 310 | Hermes 안의 도구와 막음 안내 | 없음 | 예: 바깥 글 |
| `image_source.py` | 1,466 | Hermes 안의 도구와 막음 안내 | `image_generate`, `execute_code`, `web_search` 외 1 | 아니오 |
| `next_step.py` | 30 | Hermes 안의 도구와 막음 안내 | 없음 | 아니오 |
| `product_page.py` | 727 | Hermes 안의 도구와 막음 안내 | 없음 | 아니오 |
| `tool_guard.py` | 102 | Hermes 안의 도구와 막음 안내 | `remaining_attempts` | 아니오 |

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1, REQ8 | 관리자 API 가 선언과 DB 의 글을 합쳐 돌려준다. 화면은 종류로 묶고, 찾기는 받은 목록에서 한다. "관리자 화면과 API" |
| REQ2 | 실행을 시작할 때 판 번호를 확인하고 바뀌었으면 새 한 벌을 읽는다. "한 벌 읽기" |
| REQ3, REQ15 | 저장할 때 필요한 자리와 이름은 거절하고 모르는 이름은 확인받는다. "저장할 때 확인하는 것" |
| REQ4, REQ5 | `memory_revision` 에 모든 버전이 남고, 되돌리기는 그 본문을 새 버전으로 저장한다. "저장할 곳" |
| REQ6 | 소스의 글을 지우고 구조 검사로 다시 생기는 것을 막는다 |
| REQ7 | 지금처럼 화면이 읽은 `revision` 을 보내고 다르면 409 다 |
| REQ9, REQ10 | 지금 절 화면의 편집, 글자 수, 비교, 충돌 안내를 그대로 쓴다. 비교 대상이 기본값에서 이전 버전으로 바뀐다 |
| REQ11, REQ17, REQ18 | 모양 번호와 변경 파일. "코드와 글을 함께 바꾸기" |
| REQ12, REQ13 | 지금의 미리보기와 평가 시작을 그대로 쓴다. 읽는 곳만 한 벌로 바뀐다 |
| REQ14 | 보호 문장 목록과 저장 전 확인. "보호 문장" |
| REQ16, REQ22 | 저장소의 사본과 빈 DB 의 첫 채우기. "새 설치와 테스트, CI" |
| REQ19, REQ20 | 실행의 문맥 출처에 판 번호를 남긴다. "어느 실행이 어느 판으로 돌았는지" |
| REQ21 | 온전한 한 벌만 쓴다. "실패할 때" |

## 구조

### 지시문 하나와 그 선언

지시문은 열쇠(key) 하나에 글 하나다. 나누는 단위는 이렇다.

| 종류 | 지시문 하나 |
| --- | --- |
| 공통 지침 | 지금의 절 하나. `BROWSER_GUIDE` 처럼 코드가 덧붙이던 줄도 따로 지시문 하나다 |
| 실행마다 붙는 글, 살펴보기, 브리핑, 기억 정리 | 지금 상수를 모은 클래스 하나. 상황마다 고르는 짧은 글은 그 안의 문장이다 |
| 판단 모델의 지시 | 판단 하나 |
| 도구 설명 | 도구 하나. 설정에 따라 갈리는 조각(`agent_delegate_*`)은 그 도구 안의 문장이다. 영어 요지도 여기 든다 |
| 여러 도구의 설명이 함께 싣는 글 | 함께 싣는 글마다 하나(`task-write-rules`, `delegation-tier-rules`). 도구의 글에는 `{{write-rules}}`, `{{tier-rules}}` 같은 자리만 두고 등록부가 채운다. 도구 설명이 아니라 영어 요지가 없다 |
| 도구 결과의 안내 | 도구 하나. 여러 도구가 함께 쓰는 안내는 하는 일마다 하나 |
| Hermes plugin 의 안내 | plugin 의 하는 일마다 하나 |

짧은 결과 안내를 문장마다 지시문 하나로 두면 목록이 수백 줄이 되고 같은 도구의 글을 여러 번 열어야 한다. 그래서 한 도구의 문장을 한 글에 모으고 문장마다 이름(`## click.refused`)을 붙인다.

**코드에는 글이 없고 선언만 남는다.** 선언은 글이 아니라 코드가 그 글과 맞물리는 자리다.

| 선언의 칸 | 뜻 |
| --- | --- |
| `key` | 지시문의 이름. 바꾸지 않는다 |
| `contract` | 모양 번호. 아래 칸이 바뀌면 1 올린다 |
| `title`, `kind`, `usedBy` | 화면의 이름, 종류, 쓰는 실행. 공통 지침의 쓰는 실행은 여기 적지 않고 절 목록의 범위에서 만든다 |
| `parts` | 꼭 있어야 하는 문장의 이름 |
| `slots` | 코드가 값을 채우는 자리. 글에는 `{{seconds}}` 처럼 겹중괄호로 적는다. 글 안의 JSON 예시가 홑중괄호를 쓰므로 섞이지 않는다 |
| `names` | 글이 꼭 말해야 하는 도구, 칸, 상태의 이름 |
| `bundles` | 짝인 품질 묶음 |

### 저장할 곳

**새 테이블을 만들지 않고 `memory` 의 `SERVICE` 범위에 collection `instructions` 로 둔다**(DECISION15). 공용 playbook 이 이미 같은 자리를 쓴다.

| 칸 | 값 |
| --- | --- |
| `scope`, `collection`, `entry_type` | `SERVICE`, `instructions`, `DOCUMENT`. 주인과 그룹이 없다 |
| `document_key` | `instruction/<key>@<contract>`. 설치에 하나뿐이다 |
| `content` | 아래 머리와 글. 평문이다. 개인 정보와 비밀값을 넣지 않는다 |
| `revision` | 저장할 때마다 1씩 오른다 |

- 물러난 버전은 `memory_revision` 에 모두 남는다. 이 표는 "바뀌기 직전의 글과, 그것을 바꾼 사람" 을 적는다. 그래서 어떤 버전을 누가 저장했는지는 그 앞 버전 줄에서 읽는다. 첫 버전은 "첫 채우기" 로 보인다.
- 까닭(`reason`)에는 `EDIT`, `RESTORE:<번호>`, `CHANGE:<변경 파일 이름>`, `SEED` 를 적는다.
- `instructions` 는 기억이 아니다. 기억 화면과 검색, 임베딩, 정리, `memory_read` 의 조회에 나오지 않아야 한다. 지금 조회는 주인이나 collection 으로 거르지만, 첫 PR 이 이 collection 을 넣은 DB 로 그 조회들을 하나씩 테스트한다.

글의 앞에는 머리가 있다. 머리는 모델에게 보내지 않는다.

```markdown
---
key: connection-card
contract: 2
from: 1@r12
guards:
  - text: 연결 값을 대화에 적어 달라고 하지 않는다.
    keeps: 비밀값. 이 문장이 없으면 연결 값을 대화로 받게 될 수 있다
accepted-names: [calendar_sync]
---
본문
```

| 머리의 칸 | 뜻 |
| --- | --- |
| `from` | 앞 모양 번호의 어느 버전에서 만들었는지. 첫 채우기면 없다 |
| `from-hash`, `change-hash` | 만들 때 쓴 앞 글과 변경 파일의 해시. 다시 배포할 때 비교한다 |
| `guards` | 보호 문장과 그 문장이 지키는 것 |
| `accepted-guards` | 관리자가 확인하고 뺀 보호 문장. 뒤의 확인은 이 문장이 없는 것을 문제로 보지 않는다. 그 문장이 다시 들어오면 지운다 |
| `accepted-names` | 관리자가 모르는 이름인데도 저장하겠다고 확인한 이름 |
| `lead` | 도구 설명의 영어 요지. 도구 설명에만 있다 |

### 판 번호와 한 벌 읽기

지시문이 여럿이라 실행이 어느 글로 돌았는지 하나씩 적으면 실행마다 수십 줄이 된다. 그래서 전체에 번호를 하나 둔다.

- `instruction/_edition` 문서 하나가 지금 쓰는 모든 `<key>@<contract>` 와 그 `revision` 의 목록을 갖는다. **이 문서의 `revision` 이 판 번호다.** 지시문을 저장하는 트랜잭션이 이 문서를 잠그고 함께 고친다.
- 옛 모양 번호의 글도 목록에 남긴다. 앞 이미지로 되돌리면 그 코드가 자기 번호의 글을 찾는다.
- 지난 판의 글은 `memory_revision` 에 남은 그 판의 목록에서 버전을 찾아 읽는다.

서버는 한 판을 통째로 읽어 `InstructionSet` 이라는 바뀌지 않는 객체로 메모리에 둔다.

1. 실행을 시작할 때 `_edition` 의 `revision` 만 읽는다. 키로 한 줄을 읽는 조회다.
2. 메모리의 판과 같으면 그대로 쓴다. 다르면 그 판의 글을 한 트랜잭션에서 모두 읽고 확인한 뒤 바꿔 끼운다.
3. 그 실행의 지침과 판단 지시는 그때 받은 `InstructionSet` 하나로 끝까지 만든다.
4. 도구 결과의 안내는 그 도구를 부른 때의 `InstructionSet` 을 쓴다.

앞 설계는 캐시를 두지 않았다(DECISION3). 고친 절의 줄만 읽었기 때문이다. 모든 절을 옮긴 지금 실행은 그 줄을 읽지 않는다. 약 25만 자를 실행마다 읽는 것은 낭비라 메모리에 두되, 실행마다 번호를 확인해 저장 다음 실행부터 새 글이 쓰이는 것은 지킨다.

도구 설명은 Hermes 가 연결마다 읽어 둔다. 지금도 도구 정의의 지문이 바뀌면 Control Plane 이 목록이 바뀌었다고 알리고 Hermes 가 다시 읽는다([MCP 계약](../../../../hermes/docs/contract/mcp-connectors.md)). 저장하면 같은 길로 알린다. 다시 읽기까지 걸리는 동안(최대 1분 안팎) 시작한 실행은 앞 설명을 받을 수 있다. 화면의 저장 안내에 이 말을 적는다.

### Hermes plugin 의 글

`fos-ctx` 는 도구를 막거나 바깥 글을 감쌀 때 Control Plane 없이도 글을 붙인다. 글을 코드에서 빼면 이렇게 받는다.

- plugin 은 시작할 때와 판이 바뀌었을 때, 이미 쓰는 내부 API 의 인증으로 자기 지시문만 한 번에 받아 메모리에 둔다. 도구마다 묻는 정책 질의의 답에 판 번호를 넣어 바뀐 것을 안다.
- 글을 아직 받지 못했으면 **막는 일은 그대로 한다.** 모델에게는 글 대신 상태 이름만 준다. 바깥 글에 붙일 안내가 없으면 그 결과를 모델에게 넘기지 않는다.
- plugin 과 Control Plane 이 다른 때에 배포되므로 plugin 은 자기가 쓰는 모양 번호를 함께 묻는다. 서버에 그 번호가 없으면 위와 같이 다룬다. plugin 의 모양 번호도 아래의 확인에 넣는다.
- plugin 이 등록하는 도구의 설명(`attachment_inspect`, `product_page_read`)은 등록할 때 한 번 정해진다. 등록한 뒤 설명을 바꿀 수 있는지는 그 PR 이 Hermes 의 계약으로 먼저 확인한다. 안 되면 plugin 을 다시 시작한 뒤부터 쓰이고, 화면이 그 지시문에 그렇게 적는다.

`browser/service/tools/agent-tools.ts` 의 화면 도구는 이름, 칸, 한도, 자리의 선언만 남기고 설명과 결과 글을 뺀다. 도구 목록은 지금도 Control Plane 이 준다.

## 저장할 때 확인하는 것

확인은 저장 트랜잭션 안에서 하고 아래 순서다. 되돌리기도 같은 확인을 거친다. "어디에도 없는 이름" 만 아직 구현하지 않았다.

| 확인 | 틀리면 |
| --- | --- |
| 본문이 비었다 | 거절 |
| 선언의 `parts` 가 빠졌거나 모르는 문장 이름이 있다 | 거절. 빠진 이름을 보인다 |
| 선언의 `slots` 가 빠졌거나 모르는 `{{자리}}` 가 있다 | 거절. 자리를 보인다 |
| 선언의 `names` 가 빠졌다 | 거절. 이름과 "코드가 이 이름을 쓴다" 를 보인다 |
| 어디에도 없는 이름이 있다 | 확인받는다 |
| 보호 문장이 바뀌거나 빠졌다 | 확인받는다 |

### 이름이 실제로 있는지

글에서 `snake_case` 와 `camelCase`, 대문자 상태 이름을 뽑아 아는 이름의 모음과 대조한다. 모음은 기동할 때 코드에서 만들고 손으로 적지 않는다.

- 등록한 MCP 도구의 이름과 입력 스키마의 칸 이름
- 도구 결과 record 의 칸과 상태 enum 의 이름
- 화면 도구와 Hermes plugin 도구의 이름과 칸. plugin 이 글을 받을 때 함께 알린다
- 허용한 Hermes 내장 도구의 이름
- 설치한 플러그인의 선언에 있는 도구와 칸의 이름

아직 구현하지 않았다. 모르는 이름이면 그 이름과 가장 비슷한 이름을 보인다. 관리자가 확인하면 머리의 `accepted-names` 에 남겨 다음 저장에서 다시 묻지 않는다.

이 확인이 못 하는 것이 있다. `url` 처럼 한 낱말로 된 이름은 보통 영어 낱말과 구별하지 못해, 선언의 `names` 에 든 것만 확인한다. 이름은 있는데 엉뚱한 도구를 말한 글도 찾지 못한다. 그것은 품질 평가가 본다.

### 보호 문장

- 되돌린 버전이 갖던 보호 문장이 본문에 돌아왔는데 지금 목록에 없으면 다시 보호한다.
- 머리의 `guards` 가 보호 문장과 그것이 지키는 것을 함께 갖는다. 옮기는 PR 이 "지시문 목록" 의 안전 규칙 칸을 보고 처음 목록을 정한다.
- 저장할 때 보호 문장이 글자 그대로(빈칸과 줄바꿈의 차이는 무시) 남았는지 본다. 없으면 409 `INSTRUCTION_CONFIRM_REQUIRED` 로 저장하지 않고, 바뀐 문장과 `keeps` 를 돌려준다.
- 화면은 "이 문장이 바뀌거나 빠졌어요" 와 지키던 것을 보인다. 관리자는 셋 가운데 고른다.
  - 고친 문장을 새 보호 문장으로 지정하고 저장한다. 다듬기만 했을 때다. 본문에 없는 문장과 문장의 조각은 지정하지 못한다. 두 보호 문장을 한 문장으로 합치면 지키던 것을 함께 남긴다.
  - 보호 문장 없이 저장한다. 머리의 `accepted-guards` 에 적고, 목록과 지시문 화면에 "보호 문장이 바뀜" 이 남는다. 보호 문장의 목록은 지우지 않아 되돌릴 때 알아볼 수 있다.
  - 돌아가 고친다.
- 확인한 문장은 요청의 `confirmed.guards` 에 `{text, newText}` 로 하나씩 담아 다시 보낸다. `newText` 가 null 이면 보호 문장 없이 저장한다. 서버는 바뀐 문장마다 답이 있는지 대조하고, 하나라도 없으면 다시 409 다. "모두 확인" 같은 값 하나로 넘기지 않는다.

**서버는 새 문장의 뜻이 약한지 판단하지 않는다.** 바뀐 사실과 그 문장이 지키던 것을 알리고 사람이 판단한다(스펙 DECISION26). 보호 문장은 두고 "이 경우는 예외다" 를 덧붙인 글은 이 확인에 걸리지 않는다. 그래서 `예` 로 적은 지시문은 무엇을 고쳐도 "안전 규칙이 든 지시문" 이라는 안내를 늘 보인다.

지시문이 어떻게 바뀌어도 승인, 결제, 권한, 비밀값을 확인하는 서버 코드는 그대로 돈다. 옮기는 PR 은 그 코드를 고치지 않는다.

## 새 설치와 테스트, CI

저장소의 `backend/core/src/main/resources/db/instructions/<key>.md` 에 DB 의 글을 머리까지 그대로 내보내 둔다. **사본이고 원본이 아니다.**

| 때 | 하는 일 |
| --- | --- |
| 새 설치의 첫 기동 | collection `instructions` 에 줄이 **하나도 없을 때만** 사본을 모두 넣고 남은 변경 파일을 적용한다. 한 트랜잭션이라 일부만 들어가지 않는다 |
| 줄이 하나라도 있는 DB | 사본을 읽지 않는다. 빠진 글이 있어도 사본으로 채우지 않고 기동을 멈춘다. 조용히 채우면 관리자가 모르는 글이 쓰인다 |
| DB 를 띄우는 테스트와 CI, 로컬 | 새 설치와 같은 길이다. 테스트만의 글을 따로 두지 않는다 |
| DB 없는 단위 테스트 | 테스트 도우미가 사본과 변경 파일로 `InstructionSet` 을 만든다 |
| 옛 글이 든 로컬 DB | 지시문 줄을 비우고 다시 띄우면 처음부터 채워진다 |

사본이 소스의 원본처럼 쓰이지 않게 하는 규칙이다.

1. 사본을 읽는 운영 코드는 첫 채우기와 배포 전 확인이 함께 쓰는 클래스 하나뿐이다. 구조 검사가 다른 클래스의 참조를 거절한다.
2. 사본은 손으로 고치지 않는다. 관리자가 저장한 글을 내보내기 스크립트가 쓴다. 공용 playbook 의 `scripts/dev/save-playbook.ts` 처럼 `--export` 와 `--check` 를 두고, 쓰기 전에 공개 정보 검사를 한다.
3. 사본만 고친 커밋은 이미 도는 설치에 아무 영향이 없다. 파일 첫머리의 안내와 `backend/core/src/main/resources/db/instructions/README.md` 가 그렇게 적는다. CI 는 DB 를 볼 수 없어 손으로 고친 사본을 가려내지 못한다. 배포 전 확인이 DB 와 사본이 다르면 알린다. 다르다고 배포를 막지는 않는다.
4. 지시문을 고치는 PR 이라는 것은 없다. 사본을 내보내는 PR 과, 코드와 함께 바뀌는 변경 파일이 있을 뿐이다.

공용 playbook 의 사본은 서버가 아예 읽지 않는다([ADR-20261214 / playbook-admin-managed](../../../adr/ADR-20261214-playbook-admin-managed.md)). 지시문은 다르게 한다. playbook 이 없어도 비서는 돌지만 지시문이 없으면 도구가 뜨지 않고 안전 글이 빠진다.

운영에서 고친 글이 공개 저장소에 나간다. 공개 정보 검사에 걸린 글은 내보내지 않고 관리자에게 알린다.

## 코드와 글을 함께 바꾸기

### 모양 번호와 변경 파일

도구 이름을 `browser_page_act` 에서 `browser_act` 로 바꾸는 PR 을 예로 든다.

1. 그 PR 이 이 이름을 말하는 지시문의 선언에서 `contract` 를 1 에서 2 로 올린다. 이름이 지시문 열둘에 있으면 열둘 다 올린다. CI 가 사본에서 옛 이름이 남은 지시문을 찾아 알려 준다.
2. 같은 PR 이 `backend/core/src/main/resources/db/instructions/changes/<key>/2.md` 를 싣는다. 바꿀 문장과 새 문장의 짝이다. 그 문장이 보호 문장이면 `guard` 짝으로 적고 그 문장이 지키는 것(`keeps`)도 적는다. 새 지시문이면 전체 글과 보호 문장을 넣는다(`create`).
3. 새 서버는 요청을 받기 전에 DB 에 `<key>@2` 가 있는지 본다. 없으면 **DB 에 있는 `<key>@1` 의 지금 글**에 바꿀 짝을 적용해 `<key>@2` 를 만든다. 관리자가 고친 다른 문장은 그대로 옮겨진다. 저장할 때와 같은 확인을 거치고, 모두 되거나 아무것도 안 된다.
4. 배포가 끝나면 사본을 내보낸다. 사본의 모양 번호가 2 가 되면 변경 파일을 지운다. 사본이 따라잡았는데 남은 변경 파일은 CI 가 거절한다.

```markdown
---
key: browser-page-read
contract: 2
---
<<< 앞
단추는 browser_page_act 로 누른다.
=== 뒤
단추는 browser_act 로 누른다.
>>>
```

보호 문장을 바꾸는 짝은 `<<< 앞 guard` 로 시작하고 `keeps:` 한 줄을 더한다. 본문과 저장된 보호 문장을 함께 바꾼다. 지금 글에 이미 있는 문장을 새로 보호할 때는 변경 파일의 머리에 `guards` 를 적는다. 이때는 짝이 없어도 된다. PR 의 리뷰를 거쳤으므로 기동할 때 확인된 것으로 다룬다. `guard` 로 적지 않은 보호 문장이 이번 변경 파일 때문에 바뀌거나 모르는 이름이 남으면 CI 와 배포 전 확인이 막는다. 관리자가 앞서 확인하고 뺀 문장은 막지 않는다. 기동하면서 사람의 확인을 기다리는 길은 두지 않는다.

"앞" 문장이 DB 의 글에 꼭 한 번 나와야 한다. 관리자가 그 문장을 고쳐 두었으면 찾지 못하고 멈춘다. 서버가 비슷한 문장을 골라 바꾸지 않는다.

변경 파일은 지시문을 다듬는 길이 아니다. `contract` 를 올리지 않는 변경 파일은 CI 가 거절한다. 문구만 고치는 일은 화면에서 한다.

### 어긋난 시간이 없는 까닭

| 때 | 도는 코드 | 읽는 글 |
| --- | --- | --- |
| 배포 전 | 옛 코드 | `@1` |
| 새 서버가 `@2` 를 만드는 동안 | 옛 서버는 이미 새 요청을 받지 않는다. 남아 있더라도 자기 번호를 읽는다 | `@1` |
| 새 서버가 요청을 받는 때 | 새 코드 | `@2`. 없으면 뜨지 않는다 |
| 앞 이미지로 되돌린 뒤 | 옛 코드 | `@1`. 지우지 않았다 |

되돌린 동안 관리자가 `@1` 을 고치고 다시 새 이미지를 배포하면, 이미 있는 `@2` 에는 그 고침이 없다. `@2` 의 머리는 만들 때 쓴 `@1` 글의 해시를 `from-hash` 에 남긴다. `@1` 의 지금 글이 그 해시와 다르면 이렇게 한다.

| `@2` 에 사람이 저장한 버전 | 하는 일 |
| --- | --- |
| 없고, 변경 파일이 이미지에 있다 | 새 서버가 `@1` 의 지금 글에 변경 파일을 다시 적용해 `@2` 의 새 버전을 만든다. 앞의 `@2` 글은 이력에 남는다 |
| 있거나, 변경 파일을 이미 지웠다 | 두 글을 서버가 합치지 않는다. 배포 전 확인이 멈추고 두 지시문의 열쇠와 되돌릴 쪽을 알린다. 달라진 문장은 알리지 않으므로 관리자가 화면의 이력에서 본다. 관리자가 지금 화면에서 `@1` 을 앞 버전으로 되돌리면 해시가 같아져 배포된다. 그 고침은 배포한 뒤 `@2` 에 저장한다 |

변경 파일의 "앞" 문장을 `@1` 에서 찾지 못해도 배포 전 확인이 멈춘다. 푸는 법은 `@2` 가 있는지에 따라 다르다.

- `@2` 가 아직 없으면 그 문장을 되돌리거나, 변경 파일이 아직 main 에 없으면 고쳐 다시 배포한다. main 에 있는 변경 파일은 CI 가 고치지 못하게 막는다.
- `@2` 가 이미 있으면 변경 파일을 고치지 않는다. `@1` 을 앞 버전으로 되돌려 배포하고, 그 고침은 `@2` 에 저장한다.

**한 번 적용된 변경 파일은 고치지 않는다.** 문장을 더 바꿔야 하면 모양 번호를 하나 더 올린다. `@3` 은 `@2` 의 지금 글에서 만들어지므로 관리자가 `@2` 에 저장한 고침이 남는다. `@3` 을 만들기 전에도 `@2` 의 `from-hash` 와 `@1` 의 지금 글을 먼저 비교하고, 다르면 위의 표를 따른다. `@2` 의 머리에 변경 파일의 해시를 `change-hash` 로 남기고, 해시가 다른 변경 파일이 오면 배포 전 확인이 멈추고 번호를 올리라고 알린다.

반대로 `@2` 를 고친 뒤 되돌리면 옛 코드는 고치기 전의 `@1` 로 돈다. 되돌리는 동안의 화면은 `@1` 을 보인다.

사용자가 지우라고 하지 않는 한 옛 모양 번호의 줄은 지우지 않는다. 지난 실행의 글을 찾는 데 쓴다.

### 없는 글을 언제 아는가

| 언제 | 확인 | 틀리면 |
| --- | --- | --- |
| PR 의 CI | 사본과 변경 파일을 합친 한 벌이 모든 선언을 만족한다. 쓰지 않는 사본이 없다. 모르는 이름이 없다 | 체크 실패 |
| 배포하기 전 | 새 이미지를 "확인만" 하는 방식으로 띄워 DB 를 읽기만 하고 같은 확인을 한다. 변경 파일이 지금 글에 맞는지도 본다. 쓰지 않는다 | 지금 서버를 내리지 않는다. 바꾸지 못한 문장과 지시문의 이름을 알린다 |
| 새 서버의 기동 | 적용한 뒤 같은 확인을 한 번 더 한다. 배포 전 확인과 기동 사이에 관리자가 저장했을 수 있다 | 기동 실패. 배포가 지금 규칙대로 앞 이미지로 되돌린다([무중단 배포](../../platform/zero-downtime-deploy/README.md)) |

로그와 알림에는 지시문의 열쇠와 문장 이름만 남기고 본문은 남기지 않는다.

#### 배포 전 확인 부르기

새 이미지의 컨테이너에 `--check-instructions` 인자를 주면 서버 대신 확인만 하고 끝난다.

| 무엇 | 값 |
| --- | --- |
| 필요한 환경 변수 | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`. 서버와 같은 값이다. 조회 권한만 있는 계정이어도 된다. `memory` 와 `memory_revision` 두 표의 조회 권한이 모두 있어야 한다 |
| 종료 코드 0 | 통과. 이대로 배포하면 지시문 때문에 멈추지 않는다 |
| 종료 코드 1 | 확인을 끝내지 못했다. DB 에 붙지 못했거나 이미지의 파일을 읽지 못했다 |
| 종료 코드 2 | 확인했고 맞지 않는다. 로그의 `instructions check failed` 줄에 지시문의 열쇠와 까닭이 있다 |

부르는 쪽은 0 이 아니면 배포를 멈춘다.

- 이 인자를 아는 이미지에만 부른다. 그보다 앞 이미지는 인자를 버리고 서버를 띄우므로, 앞 이미지로 되돌리는 배포에서는 이 단계를 건너뛴다.
- 부르는 쪽이 제한 시간을 둔다. 그 시간 안에 끝나지 않으면 확인하지 못한 것으로 본다.
- MySQL 은 권한이 없는 칸을 없는 칸처럼 보인다. 두 표의 조회 권한이 빠진 계정으로 부르면 마이그레이션하기 전으로 보고 통과한다. 이미 배포한 적이 있는데 로그가 없는 칸을 알리면 계정의 권한을 본다.

- 기동과 확인이 같은 `InstructionPlan` 을 세운다. 무엇을 쓸지와 거절할 까닭을 이 값이 정하고, 기동만 그대로 쓴다.
- 확인은 읽기 전용 연결로 읽고 지시문을 잠그지 않는다. 그래서 도는 서버의 저장을 막지 않는다.
- 지시문의 확인에 쓰는 빈과 DB 연결만 뜬다. 웹 서버, Flyway, 예약 작업, 바깥 연결의 빈은 없다.
- 지시문을 읽을 표나 칸이 아직 없으면 없는 칸의 이름을 알리고 통과한다. 새 서버가 마이그레이션한 뒤 기동할 때 확인한다.
- 지시문이 한 줄도 없으면 사본으로 채운 한 벌이 온전한지만 본다.
- 사본이 DB 와 다르거나 사본을 읽지 못하면 경고만 남긴다.

확인을 배포 절차의 어디서 부르는지는 `fos-home-infra` 가 갖는다. 이 저장소는 확인하는 실행 방식만 만든다.

### 소스에 지시문이 다시 생기지 않게 하기

- Java 는 지시문을 담던 클래스의 모델 입력을 `InstructionText` 타입으로 받는다. 이 타입은 `InstructionSet` 만 만들 수 있다. 문자열 상수를 그 자리에 넣으면 컴파일되지 않는다. 도구 설명과 도구 결과의 안내, Hermes 로 보내는 지침, 판단 요청의 지시가 이 타입을 받는다.
- 채울 값과 자료의 이름표는 문자열로 넣는다. 값 안의 글을 자리로 다시 읽지 않는다.
- Python plugin 과 `agent-tools.ts` 는 모델에게 돌려주는 자리에 한글 문자열 상수가 있으면 저장소 테스트가 거절한다.
- 옮기는 동안에는 아직 옮기지 않은 자리의 기준 목록을 둔다. 줄기만 하고 늘지 않는다. 마지막 PR 이 지운다.

## 어느 실행이 어느 판으로 돌았는지

실행을 시작할 때 `execution_context_source` 에 한 줄을 더한다. `source` 는 `INSTRUCTION_SET`, `source_ref` 는 `instructions@r<판 번호>` 다. 대화와 맡긴 실행, 예약, 살펴보기, 판단 실행이 모두 남긴다.

- 도는 중에 저장돼 도구 결과의 안내가 새 판에서 나갔으면 그 판의 줄을 하나 더한다. 그래서 실행 하나가 판 둘을 쓴 것도 보인다.
- 도구 설명은 그 연결에 마지막으로 보낸 목록의 판이 다를 수 있다. 다르면 `TOOL_LIST` 로 한 줄을 더한다.
- 실행 기록 화면은 판 번호를 보이고, 누르면 그 판의 지시문을 읽기만 하는 화면으로 연다.
- 지금 있는 실행 기록은 채우지 않는다.

`instructions_hash` 는 그대로 둔다. 기억까지 합친 글이 같은지 보는 다른 값이다.

## 품질 평가와 되돌리기

저장은 바로 다음 실행부터 쓰인다. 초안을 평가한 뒤 반영하는 길은 두지 않는다(스펙 DECISION3).

1. 고치기 전에 짝 묶음을 한 번 돌려 둔 결과가 없으면, 화면이 "지금 글의 결과가 없어요. 먼저 돌릴까요" 를 보인다. 건너뛸 수 있다.
2. 저장한다. 화면에 새 판 번호와 "품질 평가 시작" 이 보인다.
3. 평가의 문항마다 실행 번호가 이미 남는다. 그 실행의 판 번호를 모아 평가가 어느 판으로 돌았는지 보인다. 칸을 더하지 않는다. 문항끼리 판이 다르면 "평가하는 동안 지시문이 바뀜" 을 보인다.
4. 같은 묶음의 앞 결과와 나란히 두고, 두 판 사이에 바뀐 지시문을 함께 보인다.
5. 나빠졌으면 그 자리에서 이전 버전으로 되돌린다. 되돌리기도 저장이라 REQ14, REQ15 의 확인을 거친다. 옛 버전에 지금 없는 도구 이름이 있으면 여기서 알게 된다.

짝 묶음이 없는 지시문은 품질 화면으로 가는 링크만 둔다. 평가는 운영의 지금 글로 돌므로 평가 전용 사용자를 쓴다.

## 실패할 때

| 상황 | 동작 |
| --- | --- |
| 기동 때 DB 를 읽지 못하거나 한 벌이 온전하지 않다 | 기동하지 않는다 |
| 도는 중 DB 를 읽지 못한다 | 새 실행은 시작하지 않는다. 실행 기록도 DB 에 먼저 써야 해서 지금도 그렇다. 이미 도는 실행의 도구 결과는 메모리의 온전한 한 벌을 쓴다 |
| 새 판이 온전하지 않다(누가 DB 를 직접 고쳤다) | 새 판으로 바꿔 끼우지 않는다. 마지막으로 확인한 한 벌을 계속 쓰고 관리자에게 알린다. 관리자 화면은 어느 지시문이 잘못됐는지 보인다 |
| 자리에 넣을 값이 없다 | 그 글을 보내지 않고 그 호출을 실패로 끝낸다. 자리가 빈 글을 모델에게 주지 않는다 |
| 두 관리자가 함께 저장한다 | 지시문의 `revision` 이 다르면 409 다. 서로 다른 지시문이면 `_edition` 의 잠금에서 차례로 저장된다 |
| plugin 이 글을 받지 못했다 | "Hermes plugin 의 글" 대로 막는 일은 하고 바깥 글은 넘기지 않는다 |

**어느 경우에도 일부만 든 한 벌이나 코드의 예비 글로 실행하지 않는다.** 지금은 읽지 못한 절을 기본값으로 조립한다(DECISION4). 그 기본값이 없어지므로 이 결정도 없어진다.

## 관리자 화면과 API

API 칸은 [계약](../../../../contracts/control-plane/admin/instruction.yaml)이 갖는다.

관리자 메뉴 "지시문"의 목록과 한 지시문 화면은 `/api/v1/admin/instructions`를 쓴다. 실행 종류별 전체 미리보기는 기존 공통 지침 경로에 남는다.

목록은 코드의 선언(`InstructionCatalog`)에서 나온다. 지시문을 옮기며 선언을 더하면 목록에 나타나고, 화면에 이름을 따로 적지 않는다.

| 요청 | 하는 일 |
| --- | --- |
| `GET /instructions` | 모든 지시문의 열쇠, 이름, 종류, 쓰는 실행, 글자 수, 마지막 저장, 바뀐 보호 문장의 수, 본문. 판 번호. 찾기를 화면이 하도록 본문까지 준다 |
| `GET /instructions/{key}` | 한 지시문의 본문, 선언, 보호 문장, 이력 |
| `PUT /instructions/{key}` | `{body, revision, confirmed}`. 확인이 필요하면 409 `INSTRUCTION_CONFIRM_REQUIRED` 이고 오류 응답의 `instructionConfirm.guards` 에 문장과 지키던 것이 있다 |
| `POST /instructions/{key}/restore` | `{toRevision, revision, confirmed}` |
| `GET /instructions/editions/{번호}` | 지난 판의 지시문. 읽기만 한다. 아직 없다 |
| `GET /shared-instructions/preview?scope=` | 실행 종류별 전체 공통 지침 미리보기 |

- 기존 공통 지침 API는 미리보기를 제공한다. 미리보기 외의 기존 경로는 후속 PR에서 정리한다.
- 모두 관리자만 부른다. 계약은 코드보다 먼저 고친다.
- 이력은 지금 글과 고른 버전의 차이를 보여 준다.

## 옮기는 PR

한 PR 이 한 묶음의 글을 옮기고 그 상수를 같은 PR 에서 지운다. 글을 두 곳에 두는 기간이 없다. 옮긴 글이 앞과 글자까지 같은지는 바꾸기 전 main 이 만든 글의 SHA-256 과 비교하고, 확인한 뒤 그 테스트를 지운다.

| 순서 | 범위 | 앞에 둔 까닭 | 겹치는 열린 PR |
| --- | --- | --- | --- |
| 1 | 토대. 선언, `memory` 의 collection, 판 번호, 한 벌 읽기, 사본과 첫 채우기, 기동 확인, 변경 파일, 실행 기록의 판. 공통 지침 가운데 안전 문장이 없는 "선택을 바꿀 사실 알리기" 한 절로 끝까지 돌린다. 이 절의 저장은 지금 화면이 새 자리에 쓴다 | 뒤의 모든 PR 이 쓴다. 글 하나로 길 전체를 확인한다 | #2814 는 품질 모듈이라 겹치지 않는다 |
| 2 | 공통 지침의 나머지와 `BROWSER_GUIDE`. 크기가 상한을 넘어 나눈다. 모든 절의 글을 옮기고 `INSTRUCTION.` 줄을 지웠다. 그룹별 글과 코드의 기본값을 다루던 코드도 지웠다. 보호 문장의 확인도 넣었다. 남은 것은 어디에도 없는 이름의 확인 | 모든 실행에 쓰이고 이미 고칠 수 있는 글이라 효과가 크다 | #2525 가 새 절을 더한다. 먼저 머지되면 함께 옮긴다 |
| 3 | 새 관리자 API와 화면. 종류로 고르고 찾아 편집한다. 보호 문장 확인, 이력 비교와 되돌리기까지 구현했다. 지난 판 보기는 남아 있다 | 2의 확인을 사람이 쓰게 한다 | #2748 이 계약 파일을 나눈다. 그 뒤에 올린다 |
| 4 | 품질 평가의 판 번호와 앞뒤 비교 | 뒤의 묶음을 옮긴 뒤 고칠 때 바로 쓴다 | #2814 뒤 |
| 5 | `mcp/tools/*.md` 에 있던 설명과 영어 요지를 모두 옮겼다. 목록은 [도구 설명 파일](#도구-설명-파일)에 있다 | 저장하면 도구 목록 갱신을 알린다 | 화면, 로그인, 결제와 승인 도구에 남은 코드의 글은 9, 10 에서 옮긴다 |
| 6 | 살펴보기, 브리핑, 지켜보기, 맡길 일 제안, 기억 정리, 추천 질문 | 사람이 없는 실행이라 화면 흐름과 섞이지 않는다. 모두 옮겼다. 살펴보기와 브리핑이 함께 싣는 안전 경계 줄은 `check-safety` 다. 제안 칸의 설명(`ProposalText`)은 제안 도구의 설명도 쓰므로 순서 8 까지 코드에 두고 자리로 채운다 | 없음 |
| 7 | 실행마다 붙는 글(맡길 에이전트, 질문 형식, 계획, 열린 일, 첨부와 사진) | 대화의 앞부분이라 6보다 확인할 것이 많다. 모두 옮겼다. 섞여 있던 로그인과 구매 문장은 순서 9, 10 까지 코드에 두고 자리로 채운다. 원문 파일 안내(`SentTextHandover`)는 코드가 저장한 글에서 같은 문장을 찾아 떼므로 옮기지 않았다 | #2658 이 계획과 주문 제안 글을 고친다 |
| 8 | 기억, 파일, 할 일, 맡기기 도구의 결과 안내와 코드에 남은 그 도구들의 설명. 맡긴 일의 결과와 이어 가기(`work-result`, `delegate-result`, `subtask-input`, `child-ask`)를 옮겼다. 섞여 있던 결제, 구매, 승인, 로그인 문장은 순서 9, 10 까지 코드에 두고 자리로 채우거나 코드가 붙인다. 오류 메시지와 상태 값, 화면 문구는 옮기지 않는다. 파일과 예약의 글은 다음 PR 로 나눴다 | 자리가 많고 하나하나 작다 | #2776, #2772, #2761 이 파일 도구를 고친다 |
| 9 | 화면 도구, 로그인 화면 판단, 간편인증 도구 | 로그인 PR 이 끝난 뒤에 옮긴다 | #2817, #2812, #2807, #2804, #2803, #2763, #2743, #2742, #2732, #2699, #2615, #2611 |
| 10 | 결제와 승인의 도구, 판단, 이어 가기 | 틀리면 손해가 가장 크다. 앞의 길이 충분히 확인된 뒤에 옮긴다 | #2800, #2799, #2797, #2795, #2785, #2783, #2774, #2676, #2656, #2654, #2639, #2471, #2297 |
| 11 | `fos-ctx` 의 글. 소스 검사의 기준 목록 지우기 | plugin 을 따로 배포하므로 맨 뒤에 둔다 | #2658 |

8 은 크기가 상한을 넘으면 도구의 주제로 더 나눈다. 6 부터 11 은 서로 기다리지 않는다. 겹치는 PR 이 먼저 끝나는 것부터 옮긴다.

PR 마다 이렇게 한다.

- 옮길 때 운영에서 고친 글이 이미 있으면 그 글을 싣는다. 코디네이터가 관리자 화면에서 지금 글을 받아 공개 정보 검사를 거쳐 넣는다. 그룹마다 고친 글이 다르면 어느 것을 쓸지 사용자에게 묻는다.
- 바깥 글이나 결제, 승인을 다루는 글을 옮기는 PR 은 글이 같아도 독립 verify 대상이다.

## 검증 전략

| 요구 | 경계와 환경 |
| --- | --- |
| REQ1, REQ8, REQ9, REQ10 | 관리자 API 통합 테스트(H2)와 웹 브라우저 테스트. 선언의 수와 목록의 수가 같다. MEMBER 는 403 |
| REQ2 | 실행 통합 테스트. 저장 전후에 시작한 두 실행이 가짜 Hermes 에 다른 글을 보낸다. 도구 설명은 `tools/list` 와 바뀜 알림 |
| REQ3, REQ14, REQ15 | 저장 테스트. "저장할 때 확인하는 것" 표의 줄마다. 확인을 보냈는데 그 사이 글이 바뀐 경우 |
| REQ4, REQ5, REQ7, REQ19 | MySQL 검사. 버전 21개, 되돌리기, 함께 저장하기, 지난 판의 글 다시 만들기 |
| REQ6 | 구조 검사와 저장소 테스트 |
| REQ11, REQ17, REQ18 | 사본의 DB 에 관리자가 다른 문장을 고친 줄을 두고 새 선언으로 띄운다. 바뀜, 못 바꿈, 앞 이미지의 선언으로 다시 띄우기, 되돌린 동안 `@1` 만 고쳤으면 그 고침이 든 `@2` 가 생긴다, `@2` 도 사람이 고쳤으면 멈추고 `@1` 을 되돌리면 뜬다, 보호 문장의 짝이 확인 없이 반영된다, 확인하고 뺀 보호 문장은 다음 변경 파일을 막지 않는다, 적용된 변경 파일을 고치면 멈춘다, `@2` 가 있는데 `@1` 의 "앞" 문장을 고쳤으면 `@3` 을 함께 배포해도 그 고침을 버리지 않고 멈춘다, `2.md` 를 지운 뒤 `@1` 을 고쳤어도 멈춘다, `@3` 에 `@2` 의 고침이 남는다 |
| REQ16 | 빈 MySQL 로 띄운 뒤 목록이 사본과 같다. 한 줄만 있는 DB 는 채우지 않고 멈춘다 |
| REQ20 | 문항 사이에 저장한 평가가 "바뀜" 으로 보인다 |
| REQ21 | 저장소가 실패할 때 새 실행이 Hermes 를 부르지 않는다. plugin 테스트에서 글을 못 받으면 막기는 그대로고 바깥 글은 넘기지 않는다 |
| REQ22 | 사본만 바꾼 이미지를 줄이 있는 DB 로 띄워도 글이 그대로다 |

## 결정

지금 구조에 남은 결정은 아래 "지금 구조의 결정" 표에 있다. "대신함" 칸의 결정은 구현되어 그 표에서 뺐다.

| ID | 결정 | 답 | 누가 | 근거 | 대신함 |
| --- | --- | --- | --- | --- | --- |
| DECISION15 | 지시문을 둘 곳 | `memory` 의 `SERVICE` 범위, collection `instructions`. 새 테이블 없음 | 작성자 | 주인 없는 문서, `revision`, 고치기 전의 글을 남기는 표가 이미 있다. 설정 표는 이력을 한 줄의 JSON 에 담아 모두 남길 수 없다. 전용 테이블은 뜻이 가장 분명하지만 테이블을 늘리지 않는다는 결정(2026-11-01)에 어긋난다 | DECISION1 |
| DECISION16 | 코드에 남는 것 | 글이 없는 선언. 열쇠, 모양 번호, 이름, 순서, 넣는 실행, 자리, 꼭 필요한 이름 | 작성자 | 이것까지 DB 에 두면 코드가 무엇을 필요로 하는지 확인할 기준이 없다 | DECISION2 |
| DECISION17 | 언제 읽나 | 실행마다 판 번호를 확인하고 바뀌었을 때만 한 벌을 통째로 읽는다 | 작성자 | 저장 다음 실행부터 쓰이는 것을 지키면서 매번 약 25만 자를 읽지 않는다. 시간으로 비우는 캐시는 저장한 글이 언제 쓰이는지 말할 수 없다 | DECISION3 |
| DECISION18 | 코드와 글을 맞추는 방법 | 모양 번호마다 줄을 따로 두고, 새 서버가 요청을 받기 전에 변경 파일로 새 번호의 글을 만든다 | 작성자 | Flyway 로 고치면 옛 코드가 새 글을 읽고, 번호가 충돌하고, 관리자가 고친 글에 맞지 않으면 실패한 마이그레이션이 남는다. 배포 뒤 손으로 고치면 어긋난 시간이 생긴다 | DECISION8, DECISION14 |
| DECISION19 | 실행 기록에 남길 것 | 판 번호 하나. 기존 `execution_context_source` 의 줄 | 작성자 | 지시문마다 줄을 두면 실행마다 수십 줄이다. 실행 표에 칸을 더하는 것보다 바뀌는 곳이 적고 판이 둘인 실행도 적을 수 있다 | |
| DECISION20 | 온전하지 않은 한 벌 | 쓰지 않는다. 마지막으로 확인한 한 벌이나 멈춤 | 작성자 | 안전 글이 빠진 실행보다 멈춘 실행이 낫다 | DECISION4 |
| DECISION21 | 값의 자리 | `{{이름}}` | 작성자 | 카드와 계획의 지시문에 JSON 예시가 있어 홑중괄호와 섞인다. 지금 `{이름}` 을 쓰는 글은 옮길 때 바꾼다. 모델이 받는 글은 같다 | |

결정 기록은 [ADR-20261226 / instructions-in-db](../../../adr/ADR-20261226-instructions-in-db.md) 가 갖는다. 표의 모양과 화면의 배치는 이 문서가 갖는다.

## 지금 구조

공통 지침 절의 지금 구조다. 글은 모두 DB 에 있고 저장하는 모양은 위 "저장할 곳" 이 갖는다. 여기서 "설계 DECISIONn" 은 "지금 구조의 결정" 의 번호다. 글의 "스펙 DECISION" 가운데 2, 4, 5, 6, 13, 14, 15, 17 은 2026-12-26 전의 답을 따른 구현이다.

### 지금의 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `context.application` | 절 목록(제목, 넣는 실행, 경고, 짝 묶음)은 `InstructionSections`, 범위에 드는 절을 이어 붙이는 일은 `SharedInstructions`, 관리자 읽기와 저장, 이력, 되돌리기는 `SharedInstructionEditor` 가 갖는다. 글과 이력을 DB 에서 읽고 쓰는 일은 `StoredInstructionSections` 가 `instruction` 모듈에 맡긴다 |
| `context.application.dto` | 절 열쇠 enum `InstructionSectionKey`, 읽기 결과와 버전 record, 기본값 바뀜 처리 enum(`ADOPT`, `KEEP`). 넣는 실행은 지금 `InstructionScope` 를 쓴다 |
| `context.application.ContextAssembler` | `withResponseInstructions` 가 공통 지침 글을 `SharedInstructions` 에 맡긴다. 기억 글을 그 뒤에 붙이는 일은 그대로다. |
| `admin.instruction.presentation` | 관리자 API 와 `requireAdmin`. 응답 모양은 이 패키지의 `SharedInstructionAdminDtos` 가 갖는다(관리자 전용 응답 모양은 admin 의 `*Dtos` 가 갖는다는 [ADR-20261015 / package-layout](../../../../backend/docs/adr/ADR-20261015-package-layout.md) 의 admin 규칙). `context.application` 과 그 `dto` 만 부른다 |
| 실행을 여는 세 곳 | `ChatTurnRunner`, `AgentRunner`, `ProactiveCheckInput` 이 이미 쥔 `CurrentUser` 를 넘긴다. 범위 판정(`TurnIntent.scope`, `AgentRunner.scopeOf`)은 그대로다 |
| `web` | `/admin/instructions` 화면, `web/src/app/api/admin/shared-instructions/**` 서버 라우트([rule-55](../../../code-rules/rule-55.md)), `web/packages/admin/src/lib/shared-instructions-api.ts`, 줄 비교 함수. `QualityEvalStart` 는 처음 고른 묶음을 받는 속성 하나를 더한다. 그 창은 처음 고른 값을 첫 마운트 때만 읽으므로 절 화면은 창을 열 때마다 `key` 로 다시 마운트한다. 묶음 목록(`EvalBundle[]`)은 절 화면이 지금 묶음 API 로 읽는다 |

Hermes 와 주고받는 것은 바뀌지 않는다. 지금처럼 `instructions` 글 하나를 보낸다. 실행 기록의 `context_chars` 와 `instructions_hash` 는 지금 글로 계산되므로 관리자가 글을 고치면 지문이 바뀐다(스펙 DECISION13).

### 지금의 인터페이스와 데이터

#### 절 목록

순서는 지금 이어 붙이는 순서이고 바꾸지 않는다(스펙 DECISION11). 제목은 선언이, 본문은 DB 가 갖고 `# 제목\n\n본문` 으로 넣는다. 본문 안의 빈 줄과 `##` 하위 제목은 그 절에 남는다. 가짜 Hermes 는 그 절을 다음 알려진 절 앞에서 벗긴다. 경계는 제목 다음이 빈 줄인 절만 해당한다. 본문에 같은 제목을 빈 줄 없이 적어도 뒤의 실제 절까지 함께 뺀다. 알려진 제목이 더 없으면 질문과 관련된 기억, 다른 기억 구역과 제목 없는 뒤 글 앞에서 멈춘다. 제목이 늘면 선언과 절을 하나씩 더한다(스펙 DECISION16).

| 열쇠 | 제목 | 선언과 글 | 넣는 실행 | 경고 | 짝 묶음(PR2) |
| --- | --- | --- | --- | --- | --- |
| `ANSWER_FORMAT` | 답변 형식 | `InstructionCatalog.ANSWER_FORMAT`, 글은 DB | 모두 | | `answer-quality` |
| `RESULT_BLOCK` | 정리된 결과 | `InstructionCatalog.RESULT_BLOCK`, 글은 DB | 모두 | 있음 | `warm-companion` |
| `TOOL_CALL` | 도구 호출 | `InstructionCatalog.TOOL_CALL`, 글은 DB | 모두 | 있음 | |
| `TOOL_FAILURE` | 도구가 실패했을 때 | `InstructionCatalog.TOOL_FAILURE`, 글은 DB | 모두 | 있음 | `answer-quality` |
| `APPROVAL_CARD` | 승인 카드 | `InstructionCatalog.APPROVAL_CARD`, 글은 DB | 모두 | 있음 | `service-concepts` |
| `RELOGIN` | 다시 로그인 | `InstructionCatalog.RELOGIN`, 글은 DB | 모두 | 있음 | |
| `CONNECTION_CARD` | 연결 카드 | `InstructionCatalog.CONNECTION_CARD`, 글은 DB | 모두 | 있음 | `in-chat-login` |
| `SERVICE_CONCEPTS` | 이 서비스의 기능 | `InstructionCatalog.SERVICE_CONCEPTS`, 글은 DB | 모두 | | `service-concepts` |
| `SEARCH` | 최신 정보와 출처 | `InstructionCatalog.SEARCH`, 글은 DB | `CONVERSATION` | | `answer-quality` |
| `VERIFY` | 확인을 마치고 답하기 | `InstructionCatalog.VERIFY`, 글은 DB | `CONVERSATION` | | `answer-hard` |
| `REPORTED_PROBLEM` | 문제를 말하면 고치기 | `InstructionCatalog.REPORTED_PROBLEM`, 글은 DB | `CONVERSATION` | | |
| `CONNECTED_FACTS` | 선택을 바꿀 사실 알리기 | `InstructionCatalog.CONNECTED_FACTS`, 글은 DB | `CONVERSATION` | | `connected-facts` |
| `MEMORY` | 기억 | `InstructionCatalog.MEMORY`, 글은 DB | `CONVERSATION`, `SCHEDULED` | | |
| `PERSONAL_KNOWLEDGE` | 개인 지식 | `InstructionCatalog.PERSONAL_KNOWLEDGE`, 글은 DB | `CONVERSATION`, `SCHEDULED` | | |
| `CALENDAR` | 일정 | `InstructionCatalog.CALENDAR`, 글은 DB | `CONVERSATION`, `SCHEDULED` | | |
| `LINKED_RECORDS` | 딸린 기록 맞추기 | `InstructionCatalog.LINKED_RECORDS`, 글은 DB | `CONVERSATION`. 이어서 할 일과 같은 판정을 쓴다 | | `linked-change` |
| `NEXT_STEP_HABIT` | 이어서 할 일 | `InstructionCatalog.NEXT_STEP_HABIT`, 글은 DB | `CONVERSATION`. 실제로는 아래 설명처럼 답을 여는 쪽이 정한다 | | `next-step-habit` |
| `WORK_WRAPUP` | 작업 마무리 | `InstructionCatalog.WORK_WRAPUP`, 글은 DB | `CONVERSATION`, `SCHEDULED` | | |
| `TASK_KNOWLEDGE` | 작업 지식 | `InstructionCatalog.TASK_KNOWLEDGE`, 글은 DB | 모두 | | `task-knowledge`, `browser-playbook` |

경고 글은 스펙 "범위" 표의 "고칠 때 보이는 경고" 를 그대로 쓰고, 절 목록이 갖는다. "넣는 실행" 의 "모두" 는 `InstructionScope` 셋 모두다.
"딸린 기록 맞추기" 와 "이어서 할 일" 절은 범위만으로 정하지 않는다. 대화 답을 여는 쪽이 사람이 시작한 일인지 판정해 넣거나 빼고, 맡긴 하위 실행에는 넣지 않는다. 관리자 미리보기는 대화 실행에서 두 절을 보인다. 판정은 [이어서 할 일 설계](../../proactive/next-step-habit/design.md) 의 "사람이 시작한 일인지 판정하기" 가 갖는다.
가짜 Hermes 가 아는 절 제목과 순서가 이 선언과 같은지는 `test/e2e/unit/fake-hermes-controls.test.ts` 가 본다.

#### 조립

한 범위의 글은 절 목록을 차례로 돌며 그 범위에 드는 절마다 `# 제목\n\n` 과 지금 글을 만들고 `ContextBudgetWriter.SEPARATOR` 로 이어 붙인다.
실행은 지금 판의 한 벌에서 글을 읽는다. 읽는 때는 위 "판 번호와 한 벌 읽기" 가 갖는다.
"작업 지식" 절은 관리자가 고친 본문 뒤에 코드가 줄을 붙인다. 브라우저 공통 요령을 화면 도구 전에 읽으라는 줄과 요령 사이의 순서, 요령이 안전 경계를 바꾸지 않는다는 줄(`InstructionCatalog.BROWSER_GUIDE`, 글은 DB), 그리고 공통 요령을 뺀 공용 playbook 사이트 목록이다. 연결하지 않은 사이트도 드는 목록이라 아침 브리핑에는 넣지 않는다. 지금 화면은 이 줄을 보이지 않아 관리자는 고치거나 지우지 못하고 미리보기에서 본다([브라우저 공통 요령 설계](../../browser/browser-playbook/design.md) 의 "지침 한 줄과 따르는 순서").

#### 관리자 API

모두 `requireAdmin` 을 거치고 설치 전체에 하나인 글을 다룬다. `{절}` 은 위 열쇠다. 경로 변수를 문자열로 받아 직접 바꾸고, 모르는 열쇠는 404 `SHARED_INSTRUCTION_UNKNOWN` 이다. enum 으로 바로 받으면 Spring 이 400 을 낸다.
저장 로그에는 지시문 열쇠, `revision`, 판 번호만 남기고 본문은 남기지 않는다.

| 요청 | 응답 |
| --- | --- |
| `GET /api/v1/admin/shared-instructions` | 모든 절의 읽기 결과. 절마다 `key`, `title`, `scopes`, `warning`, `body`(지금 글), `defaultBody`, `state`, `revision`, `baseDefault`(`DEFAULT_CHANGED` 일 때만), `lastSavedByName`, `lastSavedAt`, `lastReason`. 마지막 저장 칸은 기본값으로 되돌린 버전도 센다(스펙 REQ5). `versions` 칸은 없다 |
| `GET /api/v1/admin/shared-instructions/{절}` | 위 한 절의 칸에 `versions`(새것부터, 버전마다 `revision`, `body`, `savedByName`, `savedAt`, `restoredFrom`, `reason`)를 더한 모양. 쓰기 응답도 같은 모양이다 |
| `PUT /api/v1/admin/shared-instructions/{절}` | 본문 `{body, revision}`. 200 과 한 절. 빈 글 400 `SHARED_INSTRUCTION_BLANK`, 번호가 다르면 409 `SHARED_INSTRUCTION_CONFLICT` |
| `POST /api/v1/admin/shared-instructions/{절}/restore` | 본문 `{toRevision, revision}`. `toRevision` 이 null 이면 기본값으로 되돌린다. 이력에 없는 번호는 404 `SHARED_INSTRUCTION_VERSION_NOT_FOUND` |
| `POST /api/v1/admin/shared-instructions/{절}/default-change` | 본문 `{action, revision}`. `action` 은 `ADOPT` 나 `KEEP`. `ADOPT` 는 첫 버전으로 되돌리고 `KEEP` 은 아무것도 바꾸지 않는다 |
| `GET /api/v1/admin/shared-instructions/preview?scope=` | PR2. `scope` 는 `CONVERSATION`, `SCHEDULED`, `PROACTIVE`. 응답 `{text, chars}` |

글자 수는 Java `String.length()` 다. 실행 기록의 `context_chars` 와 같은 단위이고, 화면의 JavaScript 문자열 길이와도 같다.
`qualityBundles`(짝 묶음 id 목록)는 PR2 가 읽기 결과에 더한다.
`installationWide` 는 글이 설치 전체에 하나라 저장하면 모든 그룹에 적용되는 절인지다. DB 로 옮긴 절이면 참이고, 화면은 이 값으로 적용 범위를 알린다. 화면에 절 목록을 따로 두지 않는다.

#### 화면(PR2)

| 자리 | 그리는 것 |
| --- | --- |
| `/admin/instructions` | 절 목록 표. 이름, 넣는 실행 문구("모든 실행", "대화 실행", "대화와 예약 작업 실행"), 상태 문구("기본값", "고침", "기본값이 바뀜"), 마지막으로 고친 사람과 때, 지금 글자 수. 위에 "전체 미리보기" |
| `/admin/instructions/[key]` | 경고, 편집 영역, 글자 수와 기본값 대비 차이, 해당 실행마다 들어간다는 한 줄 안내, 저장. 기본값이 바뀌었으면 세 글 비교와 두 단추. 이력 목록과 고른 버전의 비교, 되돌리기 단추. 품질 평가 시작 |
| 전체 미리보기 | 실행 종류 셋 가운데 하나를 고르면 preview 응답의 글과 글자 수. 실행마다 바뀌는 지시와 기억은 넣지 않는다는 안내 |

편집 중의 글은 화면 상태에 두고 409 나 다시 읽기로 덮지 않는다([rule-61](../../../code-rules/rule-61.md)).

### 지금의 실패와 일관성

- **동시 저장.** 화면이 읽은 `revision` 과 지금 것을 비교해 다르면 409 다([rule-68](../../../code-rules/rule-68.md)).
- **실행 트리.** 실행마다 조립할 때 읽으므로 대화 실행 도중의 저장은 그 뒤에 시작하는 맡긴 실행에만 들어간다(스펙 DECISION18). 먼저 살펴보기가 지난 실행과 지문을 비교하는 `ProactiveCheckInput.memorySignal` 은 지침을 고친 뒤 한 번 "바뀜" 을 낸다. 지문이 지침과 기억을 함께 덮는 지금 뜻 그대로다.

### 지금 구조의 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION6 | 저장 전 본문 정규화 | 줄바꿈을 `\n` 으로 맞추고 끝의 공백과 빈 줄을 지운다. 앞의 공백과 본문 안은 그대로 둔다 | 작성자 | 절 사이를 빈 줄 하나로 구분하는데 끝 빈 줄이 남으면 절 사이가 달라진다. 기본값 상수도 끝 공백을 지운 글이라, 편집 영역이 끝에 줄바꿈을 붙여도 기본값과 같은 글로 알아본다(스펙 DECISION17) |
| DECISION9 | 전체 미리보기를 만드는 자리 | Control Plane 이 실행 조립과 같은 함수로 만든다 | 작성자 | 화면이 따로 이어 붙이면 절 순서와 구분이 실행과 어긋날 수 있다. 같은 함수면 미리보기가 실제 실행과 같다는 것을 테스트 하나로 지킨다 |
| DECISION10 | 절과 품질 묶음의 짝(스펙 DECISION20) | 위 "절 목록" 표의 짝 묶음 칸. 문항이 그 절을 직접 보는 묶음만 짝으로 둔다 | 작성자 | 묶음 파일의 문항과 태그를 보고 정했다. "연결 카드" 는 `in-chat-login` 의 문항이 `# 연결 카드` 를 지침에서 찾는다. "도구가 실패했을 때" 는 `answer-quality` 의 사진 요청 문항(`photo-request` 판정)이 그 절의 마지막 문장을 본다. "도구 호출", "다시 로그인", "기억" 은 그 절을 보는 문항이 없어 링크만 둔다 |
| DECISION11 | 줄 단위 비교 | web 에 작은 줄 비교 함수(최장 공통 부분열)를 둔다. 의존성을 더하지 않는다 | 작성자 | 글이 수천 자라 단순한 방법으로 충분하다. 지금 web 에 비교 라이브러리가 없다 |
| DECISION12 | 메뉴의 자리 | "비서" 의 마지막 탭. 기억 화면을 만드는 PR 이 그 탭을 공통 지침 앞에 넣는다 | 작성자 | 스펙 REQ8 은 기억 다음이다. 기억 화면은 아직 없다 |
| DECISION13 | 관리자 API 의 패키지 | 새 하위 기능 `admin.instruction` | 작성자 | 관리자 전용 API 는 `admin.<하위 기능>` 에 모은다(code-architecture "패키지 배치 규칙"). 기억 예산 API(`admin.memory`)와 섞으면 기억 화면과 수명이 다른 것이 한 곳에 모인다 |
