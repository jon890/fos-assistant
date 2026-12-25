package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.application.McpMemoryKindsTool;
import com.bifos.assistant.memory.application.dto.MemoryKindsCursor;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.mcp.plan.application.McpAskReplyTool;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.orchestration.application.DelegatedAsks;
import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.error;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;
import static com.bifos.assistant.mcp.presentation.McpRpc.text;

import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.agent.domain.AgentToolPolicy;
import com.bifos.assistant.mcp.domain.MemorySaveStatus;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.McpConnectorListTool;
import com.bifos.assistant.mcp.application.McpContentDraftSnapshots;
import com.bifos.assistant.mcp.application.McpContentDraftTools;
import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpFollowUpTools;
import com.bifos.assistant.mcp.application.McpKnowledgeTools;
import com.bifos.assistant.mcp.application.McpMemoryForgetTool;
import com.bifos.assistant.mcp.application.McpMemoryRemember;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpMediaObservationTools;
import com.bifos.assistant.mcp.application.McpTaskTools;
import com.bifos.assistant.mcp.application.McpReportTool;
import com.bifos.assistant.mcp.application.McpAskTool;
import com.bifos.assistant.mcp.application.McpWorkTools;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeRead;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeWrites;
import com.bifos.assistant.mcp.userprofile.application.McpUserProfileTools;
import com.bifos.assistant.mcp.conversation.application.McpConversationTools;
import com.bifos.assistant.mcp.worktree.application.McpWorkTreeTools;
import com.bifos.assistant.mcp.presentation.McpDtos.FollowUpProposeArguments;
import com.bifos.assistant.mcp.presentation.McpDtos.MediaObservationListArguments;
import com.bifos.assistant.mcp.presentation.McpDtos.MediaObservationRecordArguments;
import com.bifos.assistant.mcp.presentation.McpDtos.MemoryReadArguments;
import com.bifos.assistant.mcp.presentation.McpDtos.MemoryRememberArguments;
import com.bifos.assistant.mcp.presentation.McpDtos.MemorySearchArguments;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.HashMap;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@RestController
@RequiredArgsConstructor
public class McpController {
    static final String SESSION_HEADER = "Mcp-Session-Id";
    private static final MediaType EVENT_STREAM = new MediaType(MediaType.TEXT_EVENT_STREAM, StandardCharsets.UTF_8);
    private static final Map<String, Object> LIST_CHANGED = Map.of("jsonrpc", "2.0", "method", "notifications/tools/list_changed");
    private final RunRetryBudget retries = new RunRetryBudget();
    private static final ToolFailureText SEARCH_RESTART = ToolFailureText.alternative(
        "검색 순위가 앞 페이지와 달라졌습니다.", "cursor 없이 다시 검색한다");
    private static final ToolFailureText CONVERSATION_RESTART = ToolFailureText.alternative(
        "이어 볼 자리가 이 질문이나 기간의 것이 아닙니다.", "cursor 없이 다시 찾는다");
    private static final String MEMORY_READ = "memory_read";
    private static final String MEMORY_SEARCH = "memory_search";
    private static final String ARTIFACT_WRITE = "artifact_write";
    private static final String AGENT_LIST = "agent_list";
    private static final String AGENT_STATUS = McpWorkTools.STATUS;
    private static final String AGENT_DELEGATE = McpWorkTools.DELEGATE;
    private static final String AGENT_STOP = McpWorkTools.STOP;
    private static final String FOLLOW_UP_PROPOSE = "follow_up_propose";
    private static final Set<String> FOLLOW_UP_PROPOSE_FIELDS = Set.of("title", "due_at", "waiting", "requested");
    private static final String MEMORY_REMEMBER = "memory_remember";
    private static final Set<String> FORGET_FIELDS = Set.of("memory_id", "remaining_title", "remaining_content", "remaining_summary");
    /** 결과를 확인하지 못했을 때 같은 인자로 다시 부를 수 있는 도구만 둔다. */
    private static final Set<String> RETRYABLE_TOOLS = Set.of(
        MEMORY_READ, MEMORY_SEARCH, AGENT_LIST, AGENT_STATUS, AGENT_STOP, McpTaskKnowledgeRead.NAME,
        McpFileSpaceCalls.READ, McpFileSpaceCalls.SEARCH, McpFollowUpTools.LIST, McpConnectorListTool.NAME,
        McpWorkTreeTools.LIST, McpWorkTreeTools.READ, McpConversationTools.SEARCH, McpConversationTools.READ, McpUserProfileTools.READ, McpTaskTools.LIST, McpTaskTools.READ, McpTaskTools.SET_STATE,
        McpContentDraftTools.READ, McpContentDraftSnapshots.SAVE, McpMediaObservationTools.LIST, McpMediaObservationTools.RECORD);

    /** 기억을 쓰는 도구. 사람에게 넘긴 실행을 다시 이을 때는 기억을 읽기만 한다. */
    private static final Set<String> MEMORY_WRITE_TOOLS = Set.of(
        MEMORY_REMEMBER, McpTaskKnowledgeWrites.WRITE, McpTaskKnowledgeWrites.RESULT, McpKnowledgeTools.WRITE, McpKnowledgeTools.ARCHIVE, McpMemoryForgetTool.NAME, McpUserProfileTools.UPDATE,
        McpMemoryKindsTool.NAME);
    /** 권한 밖 기억을 정리하는 실행의 기억 도구다. */
    private static final Set<String> MEMORY_JOB_TOOLS = Set.of(
        MEMORY_SEARCH, MEMORY_READ, MEMORY_REMEMBER, McpKnowledgeTools.WRITE, McpKnowledgeTools.ARCHIVE);
    /** 살펴보기에서 승인이나 사용자의 직접 질문이 필요한 동작을 시작하지 않는다. */
    private static final Set<String> CHECK_USER_REQUIRED_TOOLS = Set.of(
        McpApprovalResumeTool.NAME, McpPaymentTools.HANDOFF, McpPaymentTools.OLD_HANDOFF, McpPaymentTools.REPORT,
        McpContentDraftSnapshots.SAVE, McpTaskTools.DELETE, McpMemoryForgetTool.NAME, McpBrowserTabCalls.SIMPLE_AUTH, McpBrowserTabCalls.CONNECT);

    /** 하루 정리 트리가 부르면 읽기 경계 밖의 새 루트 실행으로 이어지는 도구다. 로그인 뒤 이어 가는 turn 과 예약 작업의 실행이 그것이다. */
    private static final Set<String> ORGANIZE_NEW_RUN_TOOLS = Set.of(
        McpBrowserTabCalls.LOGIN_NEEDED, McpTaskTools.CREATE, McpTaskTools.UPDATE, McpTaskTools.SET_STATE);

    private static final Set<String> ATTENDED_ONLY = Set.of(McpTaskTools.DELETE, McpContentDraftSnapshots.SAVE);

    private final McpToolService tools;
    private final DelegatedAsks delegatedAsks;
    private final McpTaskKnowledgeRead taskKnowledge;
    private final McpTaskKnowledgeWrites taskKnowledgeWrites;
    private final McpArtifactCalls artifactCalls;
    private final McpFileSpaceCalls fileSpaceCalls;
    private final McpCallerResolver callers;
    private final McpMediaObservationTools mediaObservations;
    private final McpContentDraftTools contentDrafts;
    private final McpContentDraftSnapshots contentSnapshots;
    private final McpApprovalResumeTool approvalResume;
    private final McpConnectorListTool connectorList;
    private final McpTaskCalls taskCalls;
    private final McpFollowUpTools followUpTools;
    private final McpMemoryForgetTool memoryForget;
    private final McpUserProfileTools userProfiles;
    private final McpMemoryRemember memoryRemember;
    private final McpKnowledgeCalls knowledgeCalls;
    private final McpMemoryKindsTool memoryKinds;
    private final McpBrowserTabCalls browserTabs;
    private final McpWorkCalls workCalls;
    private final McpReportCalls reportCalls;
    private final McpAskCalls askCalls;
    private final McpPaymentCalls paymentCalls;
    private final McpWorkTreeTools workTree;
    private final McpConversationTools pastConversations;
    private final ProactiveCheckGuard checkGuard;
    private final PurchaseCandidates candidates;
    private final PurchaseRequests purchases;
    private final BuildProperties buildProperties;
    private final McpToolListSessions sessions;
    private final JsonMapper json;
    private final Map<String, ToolHandler> handlers = handlers();


    /** 받아들이는 도구 이름과 그 처리. 이름 검사와 분기가 이 한 곳에서 정해진다. */
    private Map<String, ToolHandler> handlers() {
        Map<String, ToolHandler> common = Map.ofEntries(
            Map.entry(MEMORY_READ, this::readMemory),
            Map.entry(MEMORY_SEARCH, this::searchMemory),
            Map.entry(McpTaskKnowledgeRead.NAME, (caller, id, args) -> McpTaskKnowledgeRead.accepts(args)
                ? response(id, taskKnowledge.read(caller, args)) : invalidParams(id, INVALID_ARGUMENTS)),
            Map.entry(McpTaskKnowledgeWrites.WRITE, (caller, id, args) -> McpTaskKnowledgeWrites.acceptsWrite(args)
                ? response(id, taskKnowledgeWrites.write(caller, args)) : invalidParams(id, INVALID_ARGUMENTS)),
            Map.entry(McpTaskKnowledgeWrites.RESULT, (caller, id, args) -> McpTaskKnowledgeWrites.acceptsResult(args)
                ? response(id, taskKnowledgeWrites.record(caller, args)) : invalidParams(id, INVALID_ARGUMENTS)),
            Map.entry(ARTIFACT_WRITE, (caller, id, args) -> artifactCalls.writeArtifact(caller, id, args)),
            Map.entry(McpFileSpaceCalls.PUT, (caller, id, args) -> fileSpaceCalls.put(caller, id, args)),
            Map.entry(McpFileSpaceCalls.SEARCH, (caller, id, args) -> fileSpaceCalls.search(caller, id, args)),
            Map.entry(McpFileSpaceCalls.READ, (caller, id, args) -> fileSpaceCalls.read(caller, id, args)),
            Map.entry(AGENT_LIST, this::listAgents),
            Map.entry(McpConnectorListTool.NAME, this::listConnectors),
            Map.entry(AGENT_STATUS, (caller, id, args) -> workCalls.status(caller, id, args)),
            Map.entry(AGENT_DELEGATE, (caller, id, args) -> workCalls.delegate(caller, id, args)),
            Map.entry(McpWorkTools.DELEGATE_STEPS, (caller, id, args) -> workCalls.delegateSteps(caller, id, args)),
            Map.entry(McpReportTool.NAME, (caller, id, args) -> reportCalls.report(caller, id, args)),
            Map.entry(McpAskTool.NAME, (caller, id, args) -> askCalls.ask(caller, id, args)),
            Map.entry(McpAskReplyTool.NAME, (caller, id, args) -> askCalls.answer(caller, id, args)),
            Map.entry(McpPaymentTools.HANDOFF, (caller, id, args) -> paymentCalls.handoff(caller, id, args)),
            Map.entry(McpPaymentTools.OLD_HANDOFF, (caller, id, args) -> paymentCalls.oldHandoff(id)),
            Map.entry(McpPaymentTools.REPORT, (caller, id, args) -> paymentCalls.report(caller, id, args)),
            Map.entry(AGENT_STOP, (caller, id, args) -> workCalls.stop(caller, id, args)),
            Map.entry(FOLLOW_UP_PROPOSE, this::proposeFollowUp),
            Map.entry(MEMORY_REMEMBER, this::remember),
            Map.entry(McpMemoryKindsTool.NAME, (caller, id, args) -> McpMemoryKindsTool.accepts(args)
                ? response(id, memoryKinds.set(caller, args)) : invalidParams(id, INVALID_ARGUMENTS)),
            Map.entry(McpMediaObservationTools.LIST, (caller, id, args) -> validated(id, args,
                MediaObservationListArguments::from, value -> this.mediaObservations.list(caller, value.afterAssetId(), value.limit()))),
            Map.entry(McpMediaObservationTools.RECORD, (caller, id, args) -> validated(id, args,
                MediaObservationRecordArguments::from, value -> this.mediaObservations.record(caller, value.assetId(), value.expectedRevision(), value.requestId(), value.observation()))),
            Map.entry(McpContentDraftTools.WRITE, (caller, id, args) -> validated(id, args,
                McpDtos.ContentDraftWriteArguments::from, value -> this.contentDrafts.write(caller, value.requestId(), value.draftId(), value.expectedRevision(), value.draft()))),
            Map.entry(McpContentDraftTools.READ, (caller, id, args) -> validated(id, args,
                McpDtos.ContentDraftReadArguments::from, value -> this.contentDrafts.read(caller, value.draftId(), value.revision()))),
            Map.entry(McpContentDraftTools.IMAGE, (caller, id, args) -> validated(id, args,
                McpDtos.ContentDraftImageArguments::from, value -> this.contentDrafts.image(caller, value.title()))),
            Map.entry(McpContentDraftSnapshots.PREVIEW, (caller, id, args) -> validated(id, args, McpDtos.ContentDraftPreviewArguments::from,
                value -> this.contentSnapshots.preview(caller, value.draftId(), value.revision(), value.bindingId()))),
            Map.entry(McpContentDraftSnapshots.SAVE, (caller, id, args) -> validated(id, args,
                McpDtos.ContentDraftSaveArguments::from, value -> this.contentSnapshots.save(caller, value.snapshotId()))),
            Map.entry(McpApprovalResumeTool.NAME, (caller, id, args) -> validated(id, args,
                McpDtos.ApprovalResumeArguments::from, value -> value.pointsMode() != null || value.cardId() != null
                    ? this.approvalResume.suggestPurchase(caller, value.offer(), value.pointsMode(), value.cardId())
                    : this.approvalResume.resume(caller, value.stuck(), value.end(), value.offer()))),
            Map.entry(McpTaskTools.LIST, (caller, id, args) -> taskCalls.list(caller, id, args)),
            Map.entry(McpTaskTools.READ, (caller, id, args) -> taskCalls.read(caller, id, args)),
            Map.entry(McpTaskTools.CREATE, (caller, id, args) -> taskCalls.create(caller, id, args)),
            Map.entry(McpTaskTools.UPDATE, (caller, id, args) -> taskCalls.update(caller, id, args)),
            Map.entry(McpTaskTools.SET_STATE, (caller, id, args) -> taskCalls.setState(caller, id, args)),
            Map.entry(McpTaskTools.DELETE, (caller, id, args) -> taskCalls.delete(caller, id, args)),
            Map.entry(McpFollowUpTools.LIST, this::listFollowUps),
            Map.entry(McpWorkTreeTools.LIST, (caller, id, args) -> McpWorkTreeTools.acceptsList(args) ? response(id, workTree.list(caller, args)) : invalidParams(id, INVALID_ARGUMENTS)),
            Map.entry(McpWorkTreeTools.READ, (caller, id, args) -> McpWorkTreeTools.acceptsRead(args) ? response(id, workTree.read(caller, args)) : invalidParams(id, INVALID_ARGUMENTS)),
            Map.entry(McpConversationTools.SEARCH, this::searchConversations),
            Map.entry(McpConversationTools.READ, (caller, id, args) -> McpConversationTools.acceptsRead(args) ? response(id, pastConversations.read(caller, args)) : invalidParams(id, INVALID_ARGUMENTS)),
            Map.entry(McpFollowUpTools.DONE, this::finishFollowUp),
            Map.entry(McpMemoryForgetTool.NAME, this::forgetMemory),
            Map.entry(McpUserProfileTools.READ, (caller, id, args) -> args.isEmpty() ? response(id, userProfiles.read(caller)) : invalidParams(id, INVALID_ARGUMENTS)),
            Map.entry(McpUserProfileTools.UPDATE, (caller, id, args) -> McpUserProfileTools.accepts(args) ? response(id, userProfiles.update(caller, args)) : invalidParams(id, INVALID_ARGUMENTS)),
            Map.entry(McpKnowledgeTools.WRITE, (caller, id, args) -> knowledgeCalls.write(caller, id, args)), Map.entry(McpKnowledgeTools.ARCHIVE, (caller, id, args) -> knowledgeCalls.archive(caller, id, args)),
            Map.entry(McpBrowserTabCalls.CONNECT, (caller, id, args) -> browserTabs.connect(caller, id, args)),
            Map.entry(McpBrowserTabCalls.TURN_WAIT, (caller, id, args) -> browserTabs.turnWait(caller, id, args)), Map.entry(McpBrowserTabCalls.LOGIN_NEEDED, (caller, id, args) -> browserTabs.loginNeeded(caller, id, args)), Map.entry(McpBrowserTabCalls.SIMPLE_AUTH, (caller, id, args) -> browserTabs.simpleAuth(caller, id, args)));
        if (!AgentExecution.LAST_CHOICE_INTAKE) {
            return common;
        }
        var enabled = new HashMap<>(common);
        enabled.put(PurchaseCandidates.OFFER, (caller, id, args) -> response(id, McpToolService.success(candidates.receive(caller.originExecution(), args))));
        enabled.put(PurchaseCandidates.REPORT, (caller, id, args) -> response(id, McpToolService.success(candidates.report(caller.originExecution(), args))));
        return Map.copyOf(enabled);
    }


    private ToolHandler handlerFor(String name) {
        ToolHandler handler = handlers.get(name);
        return handler == null ? browserTabs.screenHandler(name) : handler;
    }


    /** 요청자가 정해진 뒤 {@code _fos_ctx} 를 뗀 인자로 도구 하나를 처리한다. */
    @FunctionalInterface
    interface ToolHandler {
        Map<String, Object> handle(McpCaller caller, JsonNode id, JsonNode arguments);
    }


    @PostMapping("/mcp")
    public ResponseEntity<?> handle(
        @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
        @RequestHeader(value = SESSION_HEADER, required = false) String sessionId,
        @AuthenticationPrincipal McpPrincipal principal,
        @RequestBody JsonNode request) {
        if (origin != null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        JsonNode id = request.get("id");
        String method = request.path("method").asString();
        // 알림에는 답이 없다. 도구 처리와 목록 변경 알림보다 먼저 받아, 뒤의 실패가 취소 같은 알림을 막지 않게 한다.
        if (method.startsWith("notifications/")) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).build();
        }
        if ("initialize".equals(method)) {
            return ResponseEntity.ok().header(SESSION_HEADER, sessions.open()).body(initialized(id));
        }
        Map<String, Object> body = switch (method) {
            case "tools/list" -> response(id, Map.of("tools", tools.tools()));
            case "tools/call" -> call(principal, id, request.path("params"));
            default -> error(id, -32601, ToolFailureText.askUser("Method not found"));
        };
        // id 가 없는 JSON-RPC 알림의 답은 클라이언트가 읽지 않는다. 여기에 알리면 알린 것으로만 적히고 Hermes 는 받지 못한다.
        if (request.hasNonNull("id") && sessions.notifyChange(sessionId, "tools/list".equals(method))) {
            log.info("도구 목록을 다시 읽으라고 알린다 profile={}", principal.profileName());
            return ResponseEntity.ok().contentType(EVENT_STREAM).body(event(LIST_CHANGED) + event(body));
        }
        return ResponseEntity.ok(body);
    }


    private Map<String, Object> initialized(JsonNode id) {
        return response(
            id,
            Map.of(
                "protocolVersion",
                "2025-03-26",
                "capabilities",
                Map.of("tools", Map.of("listChanged", true)),
                "serverInfo",
                Map.of("name", AgentToolPolicy.CONTROL_PLANE_MCP, "version", buildProperties.getVersion())));
    }


    /**
     * 답 앞에 알림을 끼울 때만 쓰는 SSE 한 건이다. Streamable HTTP 는 요청 하나의 답을 SSE 로 줄 수 있다.
     *
     * <p>JSON 은 U+0085, U+2028, U+2029 를 그대로 두지만 Python 의 {@code splitlines} 는 여기서 줄을 끊는다. {@code data} 한 줄이 나뉘지 않게 이스케이프한다.
     */
    private String event(Map<String, Object> message) {
        return "event: message\ndata: " + json.writeValueAsString(message)
            .replace("\u0085", "\\u0085").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029") + "\n\n";
    }


    /**
     * 이름과 인자 모양을 확인한 뒤 서명으로 origin을 정하고 살펴보기 권한을 검사한다.
     * {@code _fos_ctx}는 도구 인자에서 떼며, 도구마다 같은 판정 순서를 유지한다(ADR-032).
     * 살펴보기 결과물은 해당 점검 대화에만 쓰며 사람이 승인해야 할 도구는 거절한다.
     * 인자 오류는 WARN 한 줄을 남기고 {@code isError} 도구 결과로 답한다({@link McpCallLog}, {@link McpRpc#asToolResult}).
     */
    private Map<String, Object> call(McpPrincipal principal, JsonNode id, JsonNode params) {
        Map<String, Object> body;
        try {
            body = dispatch(principal, id, params);
        } catch (RuntimeException ex) {
            McpCallLog.failed(params, ex);
            return serverFailure(id, params.path("name").asString(""), ex);
        }
        McpCallLog.rejected(params, body);
        return McpRpc.asToolResult(body, savesMemory(params.path("name").asString("")) ? MemorySaveStatus.INVALID_ARGUMENTS.fields() : Map.of());
    }


    /** 도구 하나를 처리한 답이다. 인자 오류는 아직 JSON-RPC {@code -32602} 모양이고 {@link #call} 이 도구 결과로 바꾼다. */
    private Map<String, Object> dispatch(McpPrincipal principal, JsonNode id, JsonNode params) {
        JsonNode name = params.get("name");
        JsonNode arguments = params.get("arguments");
        if (name == null || !name.isTextual() || arguments == null || !arguments.isObject()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        String toolName = name.asString();
        ToolHandler handler = handlerFor(toolName);
        if (handler == null) {
            return error(id, -32601, ToolFailureText.alternative("Method not found", "tools/list 에 있는 도구 이름으로 다시 부른다"));
        }
        JsonNode fosCtx = arguments.get(McpCallContext.FIELD);
        McpCaller caller;
        try {
            caller = callers.resolve(principal, toolName, fosCtx);
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.MCP_CALL_CONTEXT_INVALID) {
                throw ex;
            }
            return refused(id, toolName, tools.invalidContext());
        }
        McpCallLog.bind(caller);
        Optional<ProactiveCheck> check = checkGuard.checkOf(caller.originExecution());
        if (check.isPresent()) {
            ProactiveCheck run = check.get();
            if (ProactiveCheckGuard.restrictedMemory(run)
                && (!run.organizesMemory() || !MEMORY_JOB_TOOLS.contains(toolName)
                    || !Objects.equals(caller.originExecution().id(), caller.originExecution().treeRootId()))) {
                return refused(id, toolName, tools.notAllowedInOrganize());
            }
            if (run.organizesMemory()
                && Objects.equals(caller.originExecution().id(), caller.originExecution().treeRootId())
                && MEMORY_JOB_TOOLS.contains(toolName)) {
                caller = caller.organizing(run.organizeCollections());
            }
            // 종류는 비서나 사용자가 바꿀 때만 바뀐다. 하루 정리는 합치기의 상속만 한다(docs/features/memory/career-doc-types/spec.md 의 DECISION8)
            if (run.organizesMemory() && savesMemory(toolName)
                && (McpMemoryKindsTool.NAME.equals(toolName) || McpMemoryKindsTool.given(arguments))) {
                return refused(id, toolName, tools.notAllowedInOrganize());
            }
            if (run.organizesMemory() && ORGANIZE_NEW_RUN_TOOLS.contains(toolName)) {
                return response(id, tools.opensNoRunInOrganize());
            }
            boolean askingUser = (run.trigger() == CheckTrigger.TASK_SUGGEST || run.trigger() == CheckTrigger.WATCH)
                && (McpAskTool.NAME.equals(toolName) || McpBrowserTabCalls.LOGIN_NEEDED.equals(toolName));
            if (askingUser || CHECK_USER_REQUIRED_TOOLS.contains(toolName) || McpConversationTools.NAMES.contains(toolName) || !artifactAllowedInCheck(toolName, run, caller, arguments)) {
                return refused(id, toolName, tools.notAllowedInCheck());
            }
        }
        if (ATTENDED_ONLY.contains(toolName) && callers.unattended(caller)) {
            return response(id, McpToolService.failure(ToolFailureText.alternative(
                "사람이 없는 예약 실행이나 그 실행에서 맡긴 일에서는 이 작업을 할 수 없다.",
                "실행하지 않았다고 알리고 다음 대화에서 사용자가 직접 부탁하면 처리하겠다고 안내한다.")));
        }
        if (MEMORY_WRITE_TOOLS.contains(toolName)
            && delegatedAsks.memoryReadOnly(caller.executionId(), caller.originExecution().treeRootId())) {
            if (!answersPersonStartedWork(caller)) {
                return refused(id, toolName, tools.memoryWriteInPromotedWork());
            }
            // 그 답에서는 예매와 딸린 기록의 묶음을 새로 쓰고 고치는 것만 연다. 보관과 다른 문서는 열지 않는다
            if (!McpKnowledgeTools.WRITE.equals(toolName) || !knowledgeCalls.writesLinkedRecordOnly(caller, arguments)) {
                return refused(id, toolName, tools.onlyLinkedRecordInResultAnswer());
            }
        }
        if (McpBrowserTabCalls.NAMES.contains(toolName) && !McpBrowserTabCalls.TURN_WAIT.equals(toolName)
            && !McpBrowserTabCalls.LOGIN_NEEDED.equals(toolName)) {
            purchases.beforeRead(caller.originExecution());
        }
        try {
            return handler.handle(caller, id, McpCallContext.strip(arguments));
        } catch (RuntimeException ex) {
            McpCallLog.failed(params, ex);
            if (McpToolService.temporaryFailure(ex) && RETRYABLE_TOOLS.contains(toolName)) {
                return response(id, McpToolService.retryServerFailure(retries, caller, toolName));
            }
            return serverFailure(id, toolName, ex);
        }
    }


    /** 결과가 저장 여부와 상태를 갖는 도구인가. 새 저장 도구는 여기에 더한다(docs/features/memory/career-doc-types/design.md 의 「저장 결과」). */
    private static boolean savesMemory(String toolName) {
        return MEMORY_REMEMBER.equals(toolName) || McpKnowledgeTools.WRITE.equals(toolName) || McpMemoryKindsTool.NAME.equals(toolName);
    }


    /** 도구를 부르기 전에 거절한 답이다. 저장 도구면 저장하기 전에 끝났으므로 저장하지 않았다고 적는다. */
    private static Map<String, Object> refused(JsonNode id, String toolName, Map<String, Object> result) {
        return response(id, savesMemory(toolName) ? McpToolService.saveResult(MemorySaveStatus.NOT_ALLOWED, result) : result);
    }


    /** 저장 도구면 저장됐는지 확인되지 않았다는 두 칸을 더하고, 찾아 확인하게 한다. */
    private Map<String, Object> serverFailure(JsonNode id, String toolName, RuntimeException ex) {
        if (ex instanceof ApiException api && api.code() == ErrorCode.MCP_CALL_CONTEXT_INVALID) {
            return refused(id, toolName, tools.invalidContext());
        }
        String reason = ex instanceof ApiException api ? api.code().name() : "server_error";
        Map<String, Object> fields = new LinkedHashMap<>(Map.of("reason", reason, "remaining_attempts", 0,
            "message", "도구 요청을 처리하지 못했다. 실행 결과가 확인되지 않아 같은 요청을 반복하지 않는다."));
        if (!savesMemory(toolName)) {
            return response(id, McpToolService.jsonFailure(fields, ToolFailureText.askUser(reason)));
        }
        fields.put("message", fields.get("message") + " memory_search 로 그 글을 찾아 확인하기 전에는 저장했다고도 못 했다고도 하지 않는다.");
        fields.putAll(MemorySaveStatus.UNCONFIRMED.fields());
        return response(id, McpToolService.jsonFailure(fields, ToolFailureText.askUser(reason)));
    }


    /** 사람이 시작한 일의 결과를 전하는 답인가(docs/features/proactive/linked-change/design.md 의 「결과 답에서 묶음 쓰기」). */
    private boolean answersPersonStartedWork(McpCaller caller) {
        return !caller.fromUnattendedWork()
            && delegatedAsks.deliversWorkResult(caller.executionId(), caller.originExecution().treeRootId());
    }


    /** 살펴보기의 결과물은 해당 점검 대화에만 쓴다. 다른 사용자나 대화의 파일을 바꾸지 못한다. */
    private boolean artifactAllowedInCheck(String toolName, ProactiveCheck check, McpCaller caller, JsonNode arguments) {
        if (McpFileSpaceCalls.PUT.equals(toolName)) {
            return check.conversationId() != null
                && check.conversationId().equals(caller.originExecution().conversationId());
        }
        return !ARTIFACT_WRITE.equals(toolName) || McpArtifactCalls.allowedOnCheckConversation(
            check.conversationId(), caller.originExecution().conversationId(), arguments,
            id -> checkGuard.isCheckConversation(check, id));
    }


    /** 역직렬화가 끝나기 전 실패도 원문과 cause를 공통 오류 로그로 보내지 않는다. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> malformed() {
        return ResponseEntity.ok(McpRpc.parseError());
    }


    private <T> Map<String, Object> validated(JsonNode id, JsonNode arguments,
        Function<JsonNode, T> parse, Function<T, Map<String, Object>> action) {
        try {
            return response(id, action.apply(parse.apply(arguments)));
        } catch (ApiException ex) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
    }


    private Map<String, Object> readMemory(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode memoryId = arguments.get("id");
        if (memoryId == null || !memoryId.isIntegralNumber() || !memoryId.canConvertToLong()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.readMemory(caller, new MemoryReadArguments(memoryId.longValue()).id()));
    }


    /** 검색 범위는 origin 실행에서만 정한다. {@code query} 와 {@code kinds} 는 정확히 하나만 받고 그 둘의 null 은 주지 않은 것으로 본다. 모르는 키는 인자 오류다. */
    private Map<String, Object> searchMemory(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode limit = arguments.get("limit");
        JsonNode cursor = arguments.get("cursor");
        boolean byKinds = McpMemoryKindsTool.given(arguments);
        if (!Set.of("query", McpMemoryKindsTool.FIELD, "limit", "cursor").containsAll(arguments.propertyNames())
            || byKinds == arguments.hasNonNull("query")
            || !(byKinds ? McpMemoryKindsTool.valid(arguments, 1) : text(arguments, "query"))
            || (limit != null
                && (!limit.isIntegralNumber()
                    || !limit.canConvertToInt()
                    || limit.intValue() < 1
                    || limit.intValue() > 50))
            || (cursor != null && !cursor.isString())) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        if (byKinds) {
            MemoryKinds kinds = McpMemoryKindsTool.kindsOf(arguments);
            Optional<MemoryKindsCursor> position = cursor == null
                ? Optional.of(MemoryKindsCursor.first(kinds)) : MemoryKindsCursor.parse(cursor.asString(), kinds);
            return position
                .map(value -> response(id, tools.findMemoryByKinds(caller, kinds, limit == null ? 10 : limit.intValue(), value)))
                .orElseGet(() -> invalidParams(id, SEARCH_RESTART, "search_restart"));
        }
        Optional<MemorySearchArguments> parsed = MemorySearchArguments.from(arguments);
        if (parsed.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        MemorySearchArguments value = parsed.get();
        try {
            return response(id, tools.searchMemory(caller, value.query(), value.limit(), value.cursor()));
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.VALIDATION_FAILED) {
                throw ex;
            }
            return invalidParams(id, SEARCH_RESTART, "search_restart");
        }
    }


    /** 누구의 대화인지는 origin 실행에서만 정한다. 앞 질문의 이어 볼 자리면 처음부터 다시 찾게 한다. */
    private Map<String, Object> searchConversations(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (!McpConversationTools.acceptsSearch(arguments)) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        try {
            return response(id, pastConversations.search(caller, arguments));
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.VALIDATION_FAILED) {
                throw ex;
            }
            return invalidParams(id, CONVERSATION_RESTART, "search_restart");
        }
    }


    /** 인자가 없는 도구다. {@code _fos_ctx} 를 뗀 뒤 키가 하나라도 남으면 인자 오류다. */
    private Map<String, Object> listAgents(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (!arguments.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.listAgents(caller));
    }


    /** {@code agent_list} 와 같이 인자가 없는 도구다. 키가 하나라도 남으면 인자 오류다. */
    private Map<String, Object> listConnectors(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (!arguments.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, connectorList.list(caller));
    }


    /**
     * 인자는 {@code title}, {@code due_at}, {@code waiting}, {@code requested} 만 받는다. 다른 키가 오면 인자 오류다.
     *
     * <p>사용자와 대화를 인자로 받지 않는다(ADR-032). 모델은 쓰지 않는 선택 인자에 {@code null} 을 자주 보내므로 선택 인자의
     * {@code null} 은 없는 것으로 본다. 필수인 {@code title} 의 {@code null} 은 빠진 것이다.
     */
    private Map<String, Object> proposeFollowUp(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (!FOLLOW_UP_PROPOSE_FIELDS.containsAll(arguments.propertyNames())
            || !text(arguments, "title")
            || !nullOr(arguments, "due_at", JsonNode::isString)
            || !nullOr(arguments, "waiting", JsonNode::isBoolean)
            || !nullOr(arguments, "requested", JsonNode::isBoolean)) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        FollowUpProposeArguments value = FollowUpProposeArguments.from(arguments);
        return response(
            id,
            tools.proposeFollowUp(
                caller, value.title(), value.dueAt(), Boolean.TRUE.equals(value.waiting()), Boolean.TRUE.equals(value.requested())));
    }


    /** 인자가 없는 도구다. */
    private Map<String, Object> listFollowUps(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (!arguments.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, followUpTools.list(caller));
    }


    /** 인자는 비지 않은 글 {@code follow_up} 하나다. */
    private Map<String, Object> finishFollowUp(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (arguments.size() != 1 || !text(arguments, "follow_up") || arguments.get("follow_up").asString().isBlank()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, followUpTools.done(caller, arguments.get("follow_up").asString()));
    }


    /** 인자는 정수 {@code memory_id} 와 선택 글 {@code remaining_title}, {@code remaining_content}, {@code remaining_summary} 다. */
    private Map<String, Object> forgetMemory(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode memoryId = arguments.get("memory_id");
        if (!FORGET_FIELDS.containsAll(arguments.propertyNames())
            || memoryId == null || !memoryId.isIntegralNumber() || !memoryId.canConvertToLong()
            || !nullOr(arguments, "remaining_title", JsonNode::isString)
            || !nullOr(arguments, "remaining_content", JsonNode::isString)
            || !nullOr(arguments, "remaining_summary", JsonNode::isString)) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, memoryForget.forget(caller, memoryId.longValue(), textOrNull(arguments, "remaining_title"),
            textOrNull(arguments, "remaining_content"), textOrNull(arguments, "remaining_summary")));
    }


    /** 사용자는 실행에서 정한다. 옛 인자는 모양만 보고 버린다. */
    private Map<String, Object> remember(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (!MemoryRememberArguments.FIELDS.containsAll(arguments.propertyNames())
            || !text(arguments, "title")
            || !text(arguments, "content")
            || !nullOr(arguments, "evidence", JsonNode::isString)
            || !nullOr(arguments, "collection", JsonNode::isString)
            || !nullOr(arguments, "summary", JsonNode::isString)
            || !nullOr(arguments, "sensitive", JsonNode::isBoolean)
            || !nullOr(arguments, "archivable", JsonNode::isBoolean)
            || !nullOr(arguments, "propose_only", JsonNode::isBoolean)
            || !nullOr(arguments, "memory_id", node -> node.isIntegralNumber() && node.canConvertToLong())
            || !McpMemoryKindsTool.valid(arguments, 1)
            || !MemoryRememberArguments.validReplaces(arguments, caller.organizing())) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        MemoryRememberArguments value = MemoryRememberArguments.from(arguments);
        return response(
            id,
            memoryRemember.remember(
                caller,
                value.title(),
                value.content(),
                value.summary(),
                value.memoryId(),
                value.collection(),
                value.replaces(),
                value.kinds()));
    }


    /** 키가 없거나 {@code null} 이거나, 그 값이 {@code type} 을 만족한다. */
    private static boolean nullOr(JsonNode arguments, String name, Predicate<JsonNode> type) {
        JsonNode value = arguments.get(name);
        return value == null || value.isNull() || type.test(value);
    }


    private static String textOrNull(JsonNode arguments, String name) {
        JsonNode value = arguments.get(name);
        return value == null || value.isNull() ? null : value.asString();
    }
}
