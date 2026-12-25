package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.plan.application.McpAskReplyTool;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.mcp.browser.application.McpBrowserLoginNeededTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserSimpleAuthRequestTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
import com.bifos.assistant.mcp.payment.application.McpPaymentIdentityTool;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import com.bifos.assistant.mcp.payment.application.McpPurchaseDialogTool;
import com.bifos.assistant.mcp.plan.application.McpPlanTools;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.mcp.filespace.application.McpFileSpaceRead;
import com.bifos.assistant.mcp.filespace.application.McpFileSpaceSearch;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeRead;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeWrites;
import com.bifos.assistant.mcp.userprofile.application.McpUserProfileTools;
import com.bifos.assistant.mcp.conversation.application.McpConversationTools;
import com.bifos.assistant.mcp.worktree.application.McpWorkTreeTools;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 호출 시점의 설정과 각 도구 서비스의 정의를 기존 순서로 모은다. 실행 handler는 갖지 않는다. */
@Service
@RequiredArgsConstructor
public class McpToolCatalog {
    /** 후보 도구의 개수 한도다. 서버 검증(`ChoiceReports`)과 화면(`web/src/lib/last-choice.ts`)이 같은 값을 쓴다. */
    private static final int CANDIDATES_MAX = 20;
    private static final int OPTIONS_MAX = 100;
    private static final int CARDS_MAX = 20;
    private static final int REWARDS_MAX = 60;
    private static final int COMBINATIONS_MAX = 60;
    /**
     * 도구 설명 첫 문장에 붙이는 영어 요지다. Hermes 의 도구 검색은 영어 낱말만 색인하고 매 실행 목록에는 설명의 첫 문장만 들어가서,
     * 무엇을 하는지와 언제 부르는지를 영어 한 문장으로 한국어 설명 앞에 둔다. 서비스 이름과 사이트 이름은 넣지 않는다.
     * 화면 도구의 요지는 생성 리소스에서 읽는다. 다른 도구를 더하면 여기에 더한다. {@code McpToolCatalogTest} 가 모든 도구의 첫 문장을 검사한다.
     */
    static final Map<String, String> ENGLISH_LEADS = Map.ofEntries(
        Map.entry("memory_read", "Read the full body of a saved memory item by its id."),
        Map.entry("memory_search", "Search saved memories and knowledge documents by title and body text."),
        Map.entry("memory_remember", "Remember a lasting fact or preference about the user as a memory."),
        Map.entry("memory_forget", "Forget (delete) a memory the user explicitly asked to remove."),
        Map.entry("knowledge_write", "Write, update, or merge a personal document of the user in a chosen memory area."),
        Map.entry("knowledge_archive", "Archive a knowledge document or memory so it can be restored later."),
        Map.entry("user_profile_read", "Read the user profile fields such as name, tone, place, and birthdays."),
        Map.entry("user_profile_update", "Update user profile fields when the user states a change about themselves."),
        Map.entry("task_knowledge_read", "Read site or topic task knowledge before starting work on a website."),
        Map.entry("task_knowledge_write", "Write a personal task tip or propose a change to shared task knowledge."),
        Map.entry("task_knowledge_result", "Record the result of task knowledge you followed (refs and outcome)."),
        Map.entry("artifact_write", "Write an HTML, CSS, or image file as a conversation artifact."),
        Map.entry("file_space_put", "Put an artifact or workspace file into the user file space (my files)."),
        Map.entry("file_space_search", "Search the user file space (my files) by words, kind, or date."),
        Map.entry("file_space_read", "Read the text of one file in the user file space (my files) by its link."),
        Map.entry("agent_list", "List agents the user can delegate work to, with their connectors and skills."),
        Map.entry("agent_delegate", "Delegate one task per unrelated result to another agent."),
        Map.entry("agent_delegate_steps", "Delegate one user task split into steps to other agents at once."),
        Map.entry("agent_status", "Check the status of delegated work and its agent executions."),
        Map.entry("agent_stop", "Stop delegated agent work, a subtask, or a single execution."),
        Map.entry("agent_report", "Report whether delegated work achieved its goal, the summary and changed fields."),
        Map.entry("ask_user", "Ask the user with a question card while doing delegated work."),
        Map.entry("agent_ask_answer", "Pass the user chat answer to a question a delegated agent is waiting on."),
        Map.entry("work_tree_list", "List or search work items on the user work tree board."),
        Map.entry("work_tree_read", "Read one work tree item with its steps, results, and linked notes."),
        Map.entry("conversation_search", "Search the user's own past conversations by words or dates."),
        Map.entry("conversation_read", "Read one past message with the lines around it."),
        Map.entry("follow_up_propose", "Record a requested follow-up or propose an inferred follow-up."),
        Map.entry("follow_up_list", "List the follow-ups currently tracked for the user."),
        Map.entry("follow_up_done", "Mark a tracked follow-up as done."),
        Map.entry("task_list", "List the scheduled tasks of the user."),
        Map.entry("task_read", "Read one scheduled task of the user with its full instruction."),
        Map.entry("task_create", "Create a scheduled task that runs once or on a cron schedule."),
        Map.entry("task_update", "Update the title, instruction, schedule, or notify setting of a scheduled task."),
        Map.entry("task_set_state", "Pause or resume a scheduled task by setting its state."),
        Map.entry("task_delete", "Delete a scheduled task the user asked to remove."),
        Map.entry("list_media_observations", "List the photo observations recorded in this conversation."),
        Map.entry("record_media_observation", "Record what you observed in an attached photo."),
        Map.entry("content_draft_write", "Write or revise the content draft of this conversation."),
        Map.entry("content_draft_read", "Read the content draft of this conversation, optionally at a revision."),
        Map.entry("content_draft_image", "Turn an image made in this conversation into a draft photo."),
        Map.entry("content_draft_preview", "Compile a draft revision into a fixed preview for saving to a connected service."),
        Map.entry("content_draft_save", "Start saving a draft preview to the connected service as a draft."),
        Map.entry("connector_list", "List plugins and their connection status when the user wants to connect one."),
        Map.entry("service_connect", "Start connecting a service by showing a connect or login card."),
        Map.entry("browser_login_needed", "Report a login screen so the server can log in or ask the user."),
        Map.entry("browser_payment_identity", "Fill the buyer's phone and birth date in an approved payment window."),
        Map.entry("browser_dialog_answer", "Answer the browser dialog blocking an order (message, accept, confirms_payment)."),
        Map.entry("browser_simple_auth_request", "Request a simple auth card for an identity check screen in the browser."),
        Map.entry("browser_turn_wait", "Wait for the browser turn when a browser tool was blocked by another task."),
        Map.entry("approval_resume", "Resume an approved task that stopped, using the same approval."),
        Map.entry(PurchaseCandidates.OFFER, "Open the last choice card where the user picks and approves a purchase."),
        Map.entry(PurchaseCandidates.REPORT, "Report purchase preview conditions before the user commits."),
        Map.entry(McpPaymentTools.HANDOFF, McpPaymentTools.HANDOFF_LEAD),
        Map.entry(McpPaymentTools.REPORT, McpPaymentTools.REPORT_LEAD));

    private final LiveProperties<DelegationProperties> delegationProperties;
    private final McpMemoryRemember memoryRemember;
    private final McpMediaObservationTools mediaObservations;
    private final McpContentDraftTools contentDrafts;
    private final McpContentDraftSnapshots contentSnapshots;
    private final McpApprovalResumeTool approvalResume;
    private final McpFileSpaceTools fileSpace;
    private final McpConnectorListTool connectorList;
    private final McpTaskTools taskTools;
    private final McpFollowUpTools followUpTools;
    private final McpMemoryForgetTool memoryForget;
    private final McpKnowledgeTools knowledgeTools;
    private final McpServiceConnectTool serviceConnect;
    private final McpBrowserTurnWaitTool browserTurnWait;
    private final McpBrowserLoginNeededTool browserLoginNeeded;
    private final McpBrowserSimpleAuthRequestTool browserSimpleAuth;
    private final McpTaskKnowledgeRead taskKnowledge;
    private final McpTaskKnowledgeWrites taskKnowledgeWrites;
    private final McpUserProfileTools userProfileTools;
    private final McpWorkTreeTools workTree;
    private final McpConversationTools pastConversations;
    private final McpBrowserTabDefinitions browserDefinitions;


    public List<Map<String, Object>> tools() {
        DelegationProperties delegation = delegationProperties.current();
        return Stream.of(List.<Map<String, Object>>of(
            Map.of(
                "name",
                "memory_read",
                "description",
                "지금 묻는 사람의 Memory 항목 본문을 번호로 읽는다. 번호는 지시문의 요약 구역이나 색인, memory_search 결과에 있다.",
                "inputSchema",
                Map.of(
                    "type",
                    "object",
                    "properties",
                    Map.of("id", Map.of("type", "integer")),
                    "required",
                    List.of("id"))),
            Map.of(
                "name",
                "artifact_write",
                "description",
                "대화의 결과물에 쓸 파일을 저장한다. conversation_id는 비우면 지금 대화에 쓴다. 다른 대화에 쓰려면 그 대화 UUID를 넣는다. path에는 폴더 안 상대 경로를 준다. content로 html 또는 css 본문을 쓰거나 source_url로 png, jpg, jpeg, gif, webp 이미지를 가져온다. 두 방식은 하나만 쓰며 파일 하나는 5MB를 넘을 수 없다. 실행 공간의 파일은 content에 본문을 넣는다. source_url에 file 주소는 넣지 않는다. 같은 path는 새 내용으로 바뀐다. HTML에는 title에 짧은 한국어 제목, description에 한 줄 설명을 붙인다. 사용자의 파일 공간(내 파일)에 그 제목으로 보인다.",
                "inputSchema",
                Map.of(
                    "type", "object",
                    "additionalProperties", false,
                    "properties",
                    Map.of(
                        "conversation_id", Map.of("type", "string"),
                        "path", Map.of("type", "string"),
                        "content", Map.of("type", "string"),
                        "source_url", Map.of("type", "string"),
                        "title", Map.of("type", "string"),
                        "description", Map.of("type", "string")),
                    "required", List.of("path"),
                    "oneOf",
                    List.of(
                        Map.of(
                            "required",
                            List.of("content"),
                            "not",
                            Map.of("required", List.of("source_url"))),
                        Map.of(
                            "required",
                            List.of("source_url"),
                            "not",
                            Map.of("required", List.of("content")))))),
            Map.of(
                "name",
                "agent_list",
                "description",
                "지금 묻는 사람이 일을 맡길 수 있는 에이전트의 code, 이름, 한 줄 소개(description), 붙은 서비스(connectors), 스킬(skills)을 읽는다. 소개와 서비스, 스킬을 보고 맡길 에이전트를 고른다. 시킨 일의 서비스 도구가 내 도구에 없으면 다른 도구로 대신 하기 전에 이것을 불러 그 서비스가 붙은 에이전트가 있는지 본다. detached_connectors 는 사용자가 그 에이전트에서 직접 떼어 지금 쓸 수 없는 서비스다. 비어 있는 칸은 빠진다.",
                "inputSchema",
                Map.of("type", "object", "additionalProperties", false, "properties", Map.of()))),
            McpWorkTools.definitions(delegation),
            AgentExecution.LAST_CHOICE_INTAKE ? List.of(McpPaymentIdentityTool.definition(), McpPurchaseDialogTool.definition()) : List.<Map<String, Object>>of(),
            AgentExecution.LAST_CHOICE_INTAKE ? purchaseTools() : List.<Map<String, Object>>of(),
            List.of(McpReportTool.definition(), McpAskTool.definition(), McpAskReplyTool.definition()),
            List.of(McpPaymentTools.handoffDefinition(AgentExecution.LAST_CHOICE_INTAKE), McpPaymentTools.reportDefinition(AgentExecution.LAST_CHOICE_INTAKE)),
            List.<Map<String, Object>>of(
                Map.of(
                    "name",
                    "follow_up_propose",
                    "description",
                    "사용자가 나중에 해야 하거나 끝나기를 기다리는 일을 할 일로 남긴다. 사용자가 이번 메시지에서 적어 달라고 직접 시켰거나"
                        + "(「할 일로 적어 둬」, 「챙겨 줘」) 예약 작업의 지시문이 적어 두라고 시킨 할 일이면 requested 를 true 로 준다. 그러면 바로 챙기는 "
                        + "할 일이 된다. 시키지 않았는데 스스로 판단한 후속 작업은 requested 없이 부른다. 그러면 제안으로 남고 사용자가 받아들여야 챙긴다. "
                        + "결과 글이 바로 챙기는지 제안인지 알려 주므로 그대로 알리고 답에 /now 링크를 붙인다. 대화에서 분명히 나온 일만 남기고, "
                        + "같은 대화에서 거절한 것은 다시 제안하지 않는다. due_at 은 2026-10-05 나 2026-10-05T18:00 형식이다. 직접 부탁한 할 일의 마감 날짜는 현재 날짜를 기준으로 계산한다. "
                        + "isError 면 남기지 못한 것이다. 남겼다고 말하지 않는다.",
                    "inputSchema",
                    Map.of(
                        "type",
                        "object",
                        "additionalProperties",
                        false,
                        "properties",
                        Map.of(
                            "title",
                            Map.of(
                                "type",
                                "string",
                                "minLength",
                                1,
                                "maxLength",
                                FollowUpService.TITLE_MAX),
                            "due_at",
                            Map.of("type", "string"),
                            "waiting",
                            Map.of("type", "boolean"),
                            "requested",
                            Map.of("type", "boolean")),
                        "required",
                        List.of("title"))),
                mediaObservations.listDefinition(),
                mediaObservations.recordDefinition(),
                contentDrafts.writeDefinition(),
                contentDrafts.readDefinition(),
                contentDrafts.imageDefinition(),
                contentSnapshots.previewDefinition(),
                contentSnapshots.saveDefinition(),
                approvalResume.definition(),
                fileSpace.definition(),
                McpFileSpaceSearch.definition(),
                McpFileSpaceRead.definition(),
                connectorList.definition(),
                memoryRemember.definition(),
                Map.of(
                    "name", "memory_search",
                    "description",
                    "색인에 없는 기억도 현재 실행의 권한으로 제목과 본문에서 찾아 관련도 순으로 낸다. 결과의 id로 memory_read를 불러 본문을 읽는다. nextCursor가 있으면 cursor에 넣어 다음 페이지를 읽는다.",
                    "inputSchema",
                    Map.of(
                        "type",
                        "object",
                        "additionalProperties",
                        false,
                        "properties",
                        Map.of(
                            "query", Map.of("type", "string", "minLength", 1, "maxLength", 200),
                            "limit",
                            Map.of(
                                "type", "integer", "minimum", 1, "maximum", 50,
                                "default", 10),
                            "cursor", Map.of("type", "string", "minLength", 1, "maxLength", 200)),
                        "required",
                        List.of("query")))),
            taskTools.definitions(), followUpTools.definitions(), workTree.definitions(), pastConversations.definitions(),
            List.of(memoryForget.definition(), userProfileTools.readDefinition(), userProfileTools.updateDefinition(), serviceConnect.definition(), browserTurnWait.definition(), browserLoginNeeded.definition()), browserDefinitions.all(),
            browserSimpleAuth.definitions(),
            knowledgeTools.definitions(), List.of(taskKnowledge.definition()), taskKnowledgeWrites.definitions())
            .flatMap(List::stream)
            .map(tool -> submissionContract(tool, AgentExecution.LAST_CHOICE_INTAKE))
            .map(tool -> prependEnglishLead(tool, delegation.planPreview()))
            .map(McpToolCatalog::allowRuntimeContext).toList();
    }


    /**
     * 요지가 있으면 설명 앞에 붙인 새 정의를, 없으면 받은 정의를 그대로 돌려준다. 빠진 도구는 테스트가 잡는다. 계획 카드가 켜져 있으면
     * {@code agent_delegate_steps} 의 요지는 단계가 일 카드에 보이고 바로 시작한다는 문장으로 바꾼다. 매 실행 목록에는 이
     * 문장만 들어간다(docs/features/agent/plan-preview/design.md 의 「비서의 지시」).
     */
    private Map<String, Object> prependEnglishLead(Map<String, Object> tool, boolean planPreview) {
        String name = String.valueOf(tool.get("name"));
        String lead = planPreview && McpWorkTools.DELEGATE_STEPS.equals(name) ? McpPlanTools.STEPS_LEAD : browserDefinitions.leads().getOrDefault(name, ENGLISH_LEADS.get(name));
        if (lead == null || !(tool.get("description") instanceof String description)) {
            return tool;
        }
        var definition = new LinkedHashMap<>(tool);
        definition.put("description", lead + " " + description);
        return definition;
    }


    /** 무엇에 동의하는지는 비서가 화면을 읽고 판단한다. 기준은 docs/features/connectors/purchase-flow/spec.md 의 「판매처 소식 받기 쿠폰」 이 갖는다. */
    private static final String CONSENT_GUIDE = "consent 는 판매처 소식 받기 쿠폰을 받을 때만 쓴다. 이 조회에서 사람이 고른 상품의 판매처가 광고 알림을 받겠다는 동의만으로 쿠폰을 주면, 주문서를 읽기 전에 사용자를 대신해 동의하고 받는다. 따로 묻지 않는다. 소식 받기, 알림 받기, 찜처럼 이름은 판매처마다 다르다. 고르지 않은 판매처에서는 동의하지 않는다. "
        + "누르기 전에 단추와 둘레의 안내를 끝까지 읽고 무엇에 동의하는지 확인한다. 회원 가입, 유료 멤버십, 카드 발급, 개인정보 제3자 제공, 앱 설치가 하나라도 묶여 있거나 무엇에 동의하는지 알 수 없으면 누르지 않고 쿠폰 없이 진행한다. "
        + "순서를 지킨다. (1) 누르기 직전에 offerId, revision, lookupId 와 consent={coupon: 화면에 적힌 쿠폰 이름 그대로, state: TRYING} 만 보낸다. ready 같은 조건 칸을 함께 보내면 누르기 전에 조회가 끝나므로 넣지 않는다. "
        + "(2) 새로 적었으니 한 번 누르라는 답을 받았을 때만, 고른 판매처의 그 단추를 한 번 누른다. 앞에서 시도한 기록이라는 답이나 기록하지 못했다는 답을 받으면 누르지 않는다. 이미 소식을 받는 중인 화면이면 누르지 않고 state=ALREADY 로 갱신한다. "
        + "(3) 누른 뒤 화면을 다시 읽고 consent={consentId, state} 만 보낸다. 쿠폰을 받았으면 RECEIVED, 동의는 됐지만 쿠폰을 받지 못했으면 NOT_RECEIVED 다. 처리 중이거나 확실하지 않으면 갱신하지 않고 다시 누르지도 않는다. "
        + "(4) 주문서에서 할인을 읽고 consent 없이 조건을 보고한다. 쿠폰을 받지 못한 것은 ready=false 의 까닭이 아니다. "
        + "입력의 consents 는 앞에서 시도한 동의다. 지금 고른 판매처의 것이 아니어도 그 판매처 화면이나 주문서의 할인에서 결과를 확인해 그 consentId 로 갱신만 한다. 단추가 그대로 있거나 동의가 안 된 것처럼 보여도 그 쿠폰은 다시 시도하지도 누르지도 않는다. 확인되지 않으면 그대로 두고 쿠폰 없이 진행한다. "
        + "마지막 답에 동의한 판매처와 쿠폰을 받았는지 알린다. ";
    private static final String REWARD_GUIDE = "주문서에서 읽은 적립은 rewards 에 카드와 포인트 조합마다 한 줄로 넣는다. 미리 골라 둘 조합의 적립은 꼭 읽어 본다. "
        + "그 카드로 결제할 때의 줄은 card 를 넣고 어느 카드로나 받는 적립까지 더한 전체 금액을 적는다. 어느 카드로 결제해도 받는 적립만 읽었으면 card 를 비운다. "
        + "pointsKrw 는 그때 쓴 포인트, expectedRewardKrw 는 받을 수 있다고 확인한 적립, conditionalRewardKrw 와 rewardConditions 는 조건이 남은 적립과 그 조건이다. 읽지 않은 조합은 짐작해 넣지 않는다. ";
    private static final String COMBINATION_GUIDE = "구매를 맡긴 일이면 combinations 에 카드와 포인트 조합마다 읽은 할인과 주문 합계를 한 줄로 넣는다. 사람은 여기 있는 조합만 고를 수 있다. "
        + "최상위 discountKrw 와 orderTotalKrw 는 카드 할인과 포인트를 쓰지 않은 주문서의 값이고, 줄의 discountKrw 와 orderTotalKrw 는 그 조합에서 읽은 전체 할인과 포인트를 빼기 전 합계다. "
        + "카드 할인과 포인트 사용이 겹치지 않는 주문이 많다. 두 할인이 함께 되는지 화면에서 확인하고, 함께 쓸 수 없으면 금액 없이 unavailableReason 에 까닭 한 줄을 적는다. "
        + "pointsKrw 는 그때 쓰는 포인트이고, 비우면 1원 이상 쓰는 모든 금액이다. 포인트를 쓰지 않을 때의 줄은 pointsKrw 0 으로 따로 넣는다. card 를 비운 줄은 어느 카드로 결제해도 같은 값이고, 포인트로 전액을 내는 줄에도 card 를 비운다. 나머지는 결제수단과 무관하다고 확인했을 때만 비운다. "
        + "preferred 로 미리 골라 둘 조합과, 입력의 card 와 pointsKrw 로 사람이 물은 조합은 꼭 읽는다. 그 카드로 포인트를 쓰지 않을 때도 읽는다. 읽지 않은 조합은 짐작해 넣지 않는다. 결제수단을 바꿔 읽더라도 포인트를 실제로 쓰거나 주문하지 않는다. "
        + "할인으로 자동 적립되는 금액과 새로 받을 적립은 rewards 에만 적고 discountKrw 나 pointsKrw 에 섞지 않는다. ";
    /** 기본값 표는 docs/features/connectors/purchase-flow/spec.md 의 「카드와 포인트의 기본값」 이 갖는다. 서버는 목록과 한도만 확인한다. */
    private static final String PREFERRED_GUIDE = "구매를 맡긴 일이면 마지막 카드에 미리 골라 둘 카드와 포인트를 preferred 로 보낸다. 보고 전에 이번 요청을 다시 보고 받은 기억과 memory_search, memory_read 로 결제 카드 순서와 포인트 선호를 찾는다. 기억에서 찾지 못하면 없다고 정하기 전에 task_knowledge_read 로 그 사이트 주문서 절의 overlay 까지 읽는다. "
        + "이번 요청에서 말한 카드와 포인트는 기억보다 먼저다. 우선 카드가 cards 에 있으면 card 에 넣는다. 없으면 기억한 다음 순서의 카드를 넣고, 우선 카드가 없어 바꿨다고 reason 에 적는다. "
        + "기억이 서로 다르면 사용자가 더 최근에 직접 정한 것이 분명할 때만 그것을 따른다. "
        + "카드에 관한 말이나 기억이 있는데 분명하지 않거나, 기억한 카드가 하나도 없거나, 같은 이름의 카드를 구별할 수 없으면 card 를 비우고 leaveCardEmpty=true 로 보낸다. 사이트가 미리 골라 둔 카드를 대신 넣지 않는다. "
        + "카드에 관한 말과 기억이 모두 없으면 card 와 leaveCardEmpty 를 모두 비운다. "
        + "쓸 수 있는 포인트는 balanceKrw, usableKrw, orderTotalKrw 가운데 가장 작은 값이다. 포인트를 쓴다고만 했으면 그 값을 모두 pointsKrw 에 넣고, 쓸 금액이나 남길 금액을 정했으면 그에 맞추되 그 값을 넘기지 않는다. "
        + "포인트 선호가 없거나 잔액을 읽지 못했으면 0 이다. reason 은 고른 까닭 한 줄이다. 카드나 포인트를 대화로 다시 묻지 않는다. preferred 는 구매 승인이 아니다. 찾은 선호를 카드 번호와 함께 새로 기억하지 않는다.";


    private static List<Map<String, Object>> purchaseTools() {
        var text = Map.of("type", "string");
        var number = Map.of("type", "integer");
        var flag = Map.of("type", "boolean");
        var option = Map.of("type", "object", "additionalProperties", false, "required", List.of("id", "group", "label", "soldOut"),
            "properties", Map.of("id", text, "group", text, "label", text, "soldOut", flag, "imageUrl", text, "extraKrw", number));
        var candidate = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("id", "title", "store", "url", "priceKrw", "available", "options"),
            "properties", Map.ofEntries(Map.entry("id", text), Map.entry("title", text), Map.entry("store", text), Map.entry("url", text),
                Map.entry("priceKrw", number), Map.entry("available", flag), Map.entry("imageUrl", text), Map.entry("compareUrl", text),
                Map.entry("shippingKrw", number), Map.entry("noShipping", flag), Map.entry("arrival", text), Map.entry("lastPriceKrw", number), Map.entry("lastPaidAt", text),
                Map.entry("options", Map.of("type", "array", "maxItems", OPTIONS_MAX, "items", option))));
        var card = Map.of("type", "object", "additionalProperties", false, "required", List.of("issuer"),
            "properties", Map.of("issuer", Map.of("type", "string", "pattern", "^[가-힣A-Za-z .&-]{1,40}$"), "lastFour", Map.of("type", "string", "pattern", "^[0-9]{4}$")));
        var recommendation = Map.of("type", "object", "additionalProperties", false, "required", List.of("candidateId", "optionIds", "reason"),
            "properties", Map.of("candidateId", text, "optionIds", Map.of("type", "array", "maxItems", OPTIONS_MAX, "items", text),
                "reason", Map.of("type", "string", "minLength", 1, "maxLength", 200)));
        var comparison = Map.of("type", "object", "additionalProperties", false, "required", List.of("title"), "properties", Map.ofEntries(
            Map.entry("title", text), Map.entry("store", text), Map.entry("configuration", text), Map.entry("unitCount", number), Map.entry("unitLabel", text),
            Map.entry("expectedTotalKrw", number), Map.entry("expectedRewardKrw", number), Map.entry("conditionalRewardKrw", number),
            Map.entry("rewardConditions", text), Map.entry("excludedReason", text), Map.entry("candidateId", text),
            Map.entry("optionIds", Map.of("type", "array", "maxItems", OPTIONS_MAX, "items", text)), Map.entry("discountKrw", number), Map.entry("consentCouponKrw", number)));
        var line = Map.of("type", "string", "maxLength", 200);
        var reward = Map.of("type", "object", "additionalProperties", false, "required", List.of("pointsKrw"), "properties", Map.of("card", card,
            "pointsKrw", number, "expectedRewardKrw", number, "conditionalRewardKrw", number, "rewardConditions", line));
        var combination = Map.of("type", "object", "additionalProperties", false, "properties", Map.of("card", card,
            "pointsKrw", number, "discountKrw", number, "orderTotalKrw", number, "unavailableReason", line));
        var preferred = Map.of("type", "object", "additionalProperties", false, "properties",
            Map.of("card", card, "pointsKrw", number, "reason", line, "leaveCardEmpty", flag));
        var consent = Map.of("type", "object", "additionalProperties", false, "required", List.of("state"), "properties", Map.of("consentId", text, "coupon", line,
            "state", Map.of("type", "string", "enum", List.of("TRYING", "RECEIVED", "NOT_RECEIVED", "ALREADY"))));
        return List.of(
            Map.of("name", PurchaseCandidates.OFFER, "description", "마지막 선택 카드를 띄워 사람이 구매 후보와 옵션을 직접 고르고 결제를 승인하게 한다. 이 도구는 주문하지 않는다. "
                + "맡은 구매와 예매의 승인은 이 카드로만 받는다. ask_user 나 대화의 답은 결제 승인이 아니다. purchase_preview_report 에 넣을 offerId 와 lookupId 는 이 카드에서 사람이 고른 뒤 온다. "
                + "구매 범위가 LOOKUP(조회와 비교)이면 부르지 않고 비교 결과만 알린다. "
                + "후보가 하나이거나 직접 링크여도, 고르기를 맡겼어도 부른다. 비서가 후보를 확정하지 않는다. "
                + "예매는 작품과 장소, 회차를 후보로, 좌석과 관람권 종류를 옵션으로, 인원을 quantity 로 넣는다. 사용자가 회차와 좌석을 이미 정했으면 그 후보 하나와 그 옵션만 넣고, priceKrw 는 한 사람 값이다. "
                + "후보마다 상품 사진, 판매처, 상품 값, 배송비, 비교 링크와 아는 지난 구매가를 넣는다. 상품 url 과 compareUrl 에는 화면이나 도구에서 읽었거나 사용자가 준 주소만 넣고 지어내지 않는다. 사용자가 준 상품 링크는 화면이 주소를 주지 않아도(url_withheld) 받은 그대로 넣는다. 두 주소 가운데 비워도 되는 것은 compareUrl 뿐이다. 상품 url 을 읽지도 받지도 못한 상품은 candidates 에서 빼고 comparisons 에만 넣어 excludedReason 에 주소를 읽지 못했다고 적는다. 주소가 있는 상품이 하나도 없으면 이 도구를 부르지 않고 비교 결과와 까닭을 글로 알린다. 바로 살 수 없는 판매처는 available=false 로 넣는다. "
                + "영화 예매나 모바일 이용권처럼 배송이 없는 상품이면 noShipping=true 로 넣고 shippingKrw 를 비운다. 무료배송이면 shippingKrw 에 0 을 넣는다. 배송이 있는데 배송비를 읽지 못했거나 배송이 있는지 모르면 두 칸을 모두 비운다. "
                + "priceKrw 와 extraKrw 는 한 개나 한 명의 금액이다. 카드가 수량을 곱하므로 quantity 를 곱하지 않는다. 화면에 여러 명의 합계만 보이면 한 명 값으로 나눠 넣는다. 예: 2명 60,000원이면 priceKrw 는 30000, quantity 는 2, expectedTotalKrw 는 60000 이다. "
                + "옵션은 묶음(group)마다 값 하나씩 옵션별 사진(imageUrl)과 추가 금액(extraKrw), 품절을 넣는다. 추가 금액이 없음을 확인했으면 extraKrw 에 0 을 명시한다. "
                + "추가 금액을 읽지 못한 옵션은 사람이 고를 수 없다. 묶음마다 고를 수 있는 값이 없으면 그 후보는 available=false 로 넣는다. 다른 색상의 사진을 대신 쓰지 않는다. "
                + "비교한 후보 중 구매할 만한 다른 후보도 함께 넣는다. 추천은 recommendation 에 후보 id, 고른 옵션 id 목록, 확인한 근거 한 줄(reason)을 넣는다. 반복 구매는 실제 이전 주문을 찾고 다른 포장 단위와 묶음을 상품 상세에서 비교하라. 검색 결과에 더 저렴할 수 있는 묶음이나 적립 혜택이 있으면 상품 상세와 실제 조건을 읽기 전에는 후보 등록을 서두르지 않는다. "
                + "상품 이름이나 옵션 이름에는 추천 표시나 이유를 붙이지 않는다. 추천은 선택이나 구매 승인이 아니다. "
                + "comparisons 에 실제 비교한 각 상품과 구성을 한 줄씩 보낸다. 제외한 후보도 넣고 제외 이유를 적는다. title, store, configuration, 요청 수량을 모두 샀을 때의 전체 낱개 수(unitCount), 단위(unitLabel), 요청 수량의 상품 값에 배송비를 더하고 받은 것이 확인된 할인을 뺀 결제 예상액(expectedTotalKrw)을 적는다. "
                + "결제 예상액에 반영한 할인은 discountKrw 에 적는다. 후보에 넣은 상품이면 candidateId 에 그 후보 id 를, optionIds 에 비교한 구성의 옵션 id 를 넣어 고르는 자리 옆에 보이게 한다. 후보에 넣지 않은 상품은 두 칸을 비운다. "
                + "현재 사용자 조건과 결제수단에서 받을 수 있다고 확인한 적립 예상액은 expectedRewardKrw, 사용자에게 적용될지 확인 못 한 조건부 추가 적립(확인한 적립과 중복되지 않는 값)은 conditionalRewardKrw, 적용 조건은 rewardConditions 에 적는다. 적립은 실제 결제 예상액에서 차감하지 않는다. "
                + "구매 후보 보고 전에 공용 구매 지침과 해당 사이트의 상품 상세·판매처 비교·후보 선택 요령을 읽는다. 공개 정보만으로 사용자별 적립이나 필수 옵션을 확인하지 못했으면 사이트가 허용하는 로그인 상세에서 실제 금액과 적용 조건을 확인한다. "
                + "읽지 못한 값은 비워 두고 0 으로 채우지 않는다. 실제 무료 쿠폰은 직접 받고 조건을 확인한다. "
                + "판매처의 광고 알림(소식 받기, 알림 받기, 찜)에 동의해야 주는 쿠폰은 사람이 고르기 전에는 받지 않는다. 그 동의만 필요한 쿠폰이면 금액을 consentCouponKrw 에 적고 discountKrw 와 expectedTotalKrw 에는 넣지 않는다. 추천 근거로 쓰면 고른 뒤 받을 예정이라고 밝힌다. "
                + "회원 가입, 유료 멤버십, 카드 발급, 개인정보 제3자 제공, 앱 설치가 필요한 쿠폰은 받지 않고 rewardConditions 에 조건으로만 적는다. agent_report 의 비교 글에도 후보별 결제 예상액, 낱개 가격, 확인한 적립, 실 체감가와 미확인 조건을 짧게 적는다. "
                + "budgetKrw 에는 사용자가 이번 구매에 쓰겠다고 말한 상한만 넣고 말하지 않았으면 비운다. 이 값을 넘으면 서버가 고르기와 결제를 막으므로 다른 서비스에서 읽은 금액은 넣지 않는다. "
                + "요청 수량은 quantity 로 넘긴다. 부른 뒤에는 사람이 고를 때까지 주문서를 열거나 구매하지 않는다.",
                "inputSchema", Map.of("type", "object", "required", List.of("candidates", "comparisons"), "additionalProperties", false,
                    "properties", Map.of("candidates", Map.of("type", "array", "maxItems", CANDIDATES_MAX, "items", candidate),
                        "quantity", number, "budgetKrw", number, "recommendation", recommendation,
                        "comparisons", Map.of("type", "array", "minItems", 1, "maxItems", CANDIDATES_MAX, "items", comparison)))),
            Map.of("name", PurchaseCandidates.REPORT, "description", "결제 없이 읽은 조건을 보고한다. 등록 카드는 발급사(issuer)와 끝 네 자리(lastFour)만 보낸다. 토스페이 같은 간편결제는 issuer 에 이름만 적고 lastFour 를 뺀다. issuer 에는 상품 이름이 아니라 발급사 이름을 적고 글자, 공백, `.`, `&`, `-` 만 40자까지 쓴다. rewards, combinations, preferred 의 카드도 cards 와 똑같이 적는다. "
                + "받은 offerId, revision, lookupId 를 그대로 넣고 그 구성의 배송비, 할인, 기본 배송지 이름, 포인트 잔액과 사용 가능액, 등록 카드를 읽는다. "
                + "실제 주문 수량은 quantity, 확인한 옵션은 받은 options 이름에 대응시킨 목록으로 options 에 보고한다. 선택과 일치할 때만 ready=true 로 보고한다. 옵션 없는 상품이면 빈 배열이다. "
                + "주문서 화면을 실제로 열어 이 조건을 읽었으면 orderSheet=true, 상품 화면이나 장바구니, 결제수단 관리 화면에서만 읽었으면 false 다. "
                + "할인 전 실제 상품 합계(orderSubtotalKrw), 배송비(shippingKrw), 그 합계에 적용되는 할인(discountKrw), 포인트 차감 전 실제 주문 합계(orderTotalKrw)를 각각 읽는다. "
                + "이미 할인된 후보 가격에서 주문서 할인을 다시 빼지 않는다. 네 값을 모두 읽고 합계가 맞아야 ready=true 로 보고한다. "
                + "noShipping=true 로 보고한 후보면 shippingKrw 에 0 을 넣고 destination 을 비운다. 주문서에 배송비가 붙어 있으면 그 금액을 그대로 넣는다. "
                + "결제 수단이 결제하기를 누른 뒤에만 보여 미리 읽을 수 없으면 paymentMethodsLater=true 로 보낸다. 카드에 결제 화면에서 고르는 선택지가 생긴다. "
                + "이때 이번 요청이나 기억에서 사용자가 정한 결제 수단이 있으면 화면에서 보지 못했어도 cards 와 preferred 에 넣는다. 결제 수단을 모른다는 이유만으로 ready=false 로 보고하지 않는다. "
                + "조건을 미리 읽는 화면 조작은 purchase 없이 부른다. 마지막 선택 승인 뒤 지금 화면에 purchase_available 이 참일 때만 purchase 를 쓴다. "
                + "주문서를 미리 열면 주문이 확정될 수 있는 사이트는 상품 화면과 결제수단 관리 화면에서 읽는다. 읽지 못한 금액은 비우고 ready=false 와 failureReason(읽지 못한 까닭)을 보고한다. "
                + "잔액만 모르면 balanceKrw 를 비운다. 필요한 값을 모두 읽었을 때만 ready=true 로 둔다. 포인트를 실제로 쓰거나 주문하지 않는다. "
                + "조건을 보고할 때는 pointsSupported, cardsSupported, cards, ready, orderSheet 를 꼭 넣는다. "
                + CONSENT_GUIDE + REWARD_GUIDE + COMBINATION_GUIDE + PREFERRED_GUIDE,
                "inputSchema", Map.of("type", "object", "required", List.of("offerId", "revision", "lookupId"),
                    "properties", Map.ofEntries(Map.entry("offerId", text), Map.entry("revision", number),
                        Map.entry("lookupId", text), Map.entry("shippingKrw", number),
                        Map.entry("discountKrw", number), Map.entry("orderSubtotalKrw", number), Map.entry("orderTotalKrw", number), Map.entry("destination", text),
                        Map.entry("quantity", number), Map.entry("options", Map.of("type", "array", "maxItems", OPTIONS_MAX, "items", Map.of("type", "string", "maxLength", 401))),
                        Map.entry("pointsSupported", flag), Map.entry("balanceKrw", number),
                        Map.entry("usableKrw", number), Map.entry("cardsSupported", flag), Map.entry("paymentMethodsLater", flag),
                        Map.entry("cards", Map.of("type", "array", "maxItems", CARDS_MAX, "items", card)),
                        Map.entry("rewards", Map.of("type", "array", "maxItems", REWARDS_MAX, "items", reward)),
                        Map.entry("combinations", Map.of("type", "array", "maxItems", COMBINATIONS_MAX, "items", combination)), Map.entry("preferred", preferred), Map.entry("consent", consent),
                        Map.entry("ready", flag), Map.entry("orderSheet", flag), Map.entry("failureReason", Map.of("type", "string", "maxLength", 200))),
                    "additionalProperties", false)));
    }


    static Map<String, Object> submissionContract(Map<String, Object> tool, boolean enabled) {
        if (!enabled || !McpBrowserTabTools.ACT.equals(tool.get("name"))) {
            return tool;
        }
        var text = Map.of("type", "string", "maxLength", 200);
        var number = Map.of("type", "integer", "minimum", 0);
        var order = Map.ofEntries(Map.entry("offerId", text), Map.entry("revision", number), Map.entry("product", text),
            Map.entry("store", text), Map.entry("options", Map.of("type", "array", "items", text)),
            Map.entry("matchedOptions", Map.of("type", "array", "maxItems", OPTIONS_MAX, "items", Map.of("type", "string", "maxLength", 401))), Map.entry("quantity", number),
            Map.entry("card", text), Map.entry("destination", text), Map.entry("pointsKrw", number), Map.entry("orderTotalKrw", number),
            Map.entry("chargeKrw", number), Map.entry("humanConfirms", Map.of("type", "boolean")));
        var schema = new LinkedHashMap<String, Object>();
        ((Map<?, ?>)tool.get("inputSchema")).forEach((key, value) -> schema.put(key.toString(), value));
        var properties = new LinkedHashMap<String, Object>();
        ((Map<?, ?>)schema.get("properties")).forEach((key, value) -> properties.put(key.toString(), value));
        properties.put("submission", Map.of("type", "object", "additionalProperties", false, "properties", order,
            "required", List.of("offerId", "revision", "product", "store", "options", "matchedOptions", "quantity", "pointsKrw", "orderTotalKrw", "chargeKrw")));
        properties.put(McpBrowserTabTools.CONFIRMS_PAYMENT, Map.of("type", "boolean", "description", "purchase=true 거나 결제를 보낸 뒤 결과를 기다리는 동안의 누르기에 늘 적는다. " + McpBrowserTabTools.CONFIRMS_RULE));
        schema.put("properties", properties);
        var next = new LinkedHashMap<>(tool);
        next.put("inputSchema", schema);
        next.put("description", tool.get("description") + " "
            + "purchase=true 면 confirms_payment 를 늘 적는다. 맡긴 구매의 제출은 purchase=true, confirms_payment=true와 클릭 하나, 방금 읽은 submission으로만 한다. "
            + "제출한 뒤 뜬 창이 결제 실패나 지연, 재시도를 알리면 단추 이름이 확인이어도 누르지 않고 주문 내역을 확인한다. "
            + "마지막 선택과 주문서를 비교하고 명백히 다른 상품이나 옵션이면 제출하지 말고 사람에게 다시 묻는다. 상품명은 product, 카드 표시는 card다. "
            + "quantity는 실제 주문 수량, options는 화면에서 확인한 표기, matchedOptions는 확인한 실제 옵션을 받은 options 이름에 대응시킨 목록으로 보낸다. "
            + "화면에서 인증 없는 즉시 결제로 판단할 때만 humanConfirms=false로 보낸다. 인증에서 확정하면 true, 모르면 생략한다. 인증 화면을 직접 조작하지 않는다.");
        return next;
    }


    private static Map<String, Object> allowRuntimeContext(Map<String, Object> tool) {
        if (!(tool.get("inputSchema") instanceof Map<?, ?> schema)
            || !Boolean.FALSE.equals(schema.get("additionalProperties"))) {
            return tool;
        }
        // fos-ctx가 붙이는 서명 인자를 Hermes가 도구 호출 전에 거절하지 않게 한다.
        var inputSchema = new LinkedHashMap<>(schema);
        inputSchema.remove("additionalProperties");
        var definition = new LinkedHashMap<>(tool);
        definition.put("inputSchema", inputSchema);
        return definition;
    }
}
