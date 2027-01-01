package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.tool.artifact.application.dto.ArtifactWriteArguments;
import com.bifos.assistant.mcp.tool.knowledge.application.LinkedRecordWrites;
import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.mcp.domain.MemorySaveStatus;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.server.presentation.McpSdkServer;
import com.bifos.assistant.mcp.server.presentation.UnreadRequest;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCNotification;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse.JSONRPCError;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
    private static final String SESSION_HEADER = "Mcp-Session-Id";
    private static final MediaType EVENT_STREAM = new MediaType(MediaType.TEXT_EVENT_STREAM, StandardCharsets.UTF_8);
    private static final JSONRPCNotification LIST_CHANGED = new JSONRPCNotification(McpSchema.METHOD_NOTIFICATION_TOOLS_LIST_CHANGED);
    private final RunRetryBudget retries = new RunRetryBudget();
    /** 살펴보기에서 받지 않는 브라우저와 결제 도구다. 다른 도구의 조건은 도구 곁의 선언({@link McpToolRule})이 갖는다. */
    private static final Set<String> CHECK_USER_REQUIRED_TOOLS = Set.of(
        McpPaymentTools.HANDOFF, McpPaymentTools.OLD_HANDOFF, McpPaymentTools.REPORT, McpBrowserTabCalls.SIMPLE_AUTH, McpBrowserTabCalls.CONNECT);

    private final McpToolService tools;
    private final WorkMembership workMembership;
    private final McpCallerResolver callers;
    private final McpApprovalResumeTool approvalResume;
    private final LinkedRecordWrites linkedRecords;
    private final McpBrowserTabCalls browserTabs;
    private final McpPaymentCalls paymentCalls;
    private final McpToolRegistry registry;
    private final ProactiveCheckGuard checkGuard;
    private final PurchaseCandidates candidates;
    private final PurchaseRequests purchases;
    private final McpSdkServer server;
    private final McpToolListSessions sessions;
    private final JsonMapper json;
    private final Map<McpToolName, ToolHandler> handlers = handlers();


    /** 아직 등록부로 옮기지 않은 도구의 이름과 그 처리다. 새 도구를 여기에 더하지 않는다(ADR-20261225 / mcp-tool-registry). */
    private Map<McpToolName, ToolHandler> handlers() {
        Map<McpToolName, ToolHandler> common = Map.ofEntries(
            Map.entry(McpToolName.BROWSER_HANDOFF, (caller, args) -> paymentCalls.handoff(caller, args)),
            Map.entry(McpToolName.PAYMENT_HANDOFF, (caller, args) -> paymentCalls.oldHandoff()),
            Map.entry(McpToolName.PAYMENT_ORDERS_REPORT, (caller, args) -> paymentCalls.report(caller, args)),
            Map.entry(McpToolName.APPROVAL_RESUME, (caller, args) -> validated(args,
                McpDtos.ApprovalResumeArguments::from, value -> value.pointsMode() != null || value.cardId() != null
                    ? this.approvalResume.suggestPurchase(caller, value.offer(), value.pointsMode(), value.cardId())
                    : this.approvalResume.resume(caller, value.stuck(), value.end(), value.offer()))),
            Map.entry(McpToolName.SERVICE_CONNECT, (caller, args) -> browserTabs.connect(caller, args)),
            Map.entry(McpToolName.BROWSER_TURN_WAIT, (caller, args) -> browserTabs.turnWait(caller, args)), Map.entry(McpToolName.BROWSER_LOGIN_NEEDED, (caller, args) -> browserTabs.loginNeeded(caller, args)), Map.entry(McpToolName.BROWSER_SIMPLE_AUTH_REQUEST, (caller, args) -> browserTabs.simpleAuth(caller, args)));
        if (!AgentExecution.LAST_CHOICE_INTAKE) {
            return common;
        }
        var enabled = new HashMap<>(common);
        enabled.put(McpToolName.PURCHASE_CANDIDATES, (caller, args) -> McpToolService.success(candidates.receive(caller.originExecution(), args)));
        enabled.put(McpToolName.PURCHASE_PREVIEW_REPORT, (caller, args) -> McpToolService.success(candidates.report(caller.originExecution(), args)));
        return Map.copyOf(enabled);
    }


    private ToolHandler handlerFor(McpToolName name) {
        if (registry.rulesOf(name).isPresent()) {
            return (caller, args) -> McpToolService.result(registry.call(name, caller, args));
        }
        ToolHandler handler = handlers.get(name);
        return handler == null ? browserTabs.screenHandler(name.wire()) : handler;
    }


    /** 요청자가 정해진 뒤 {@code _fos_ctx} 를 뗀 인자로 도구 하나를 처리한다. 받지 않는 인자는 {@link McpArgumentsRejected} 로 알린다. */
    @FunctionalInterface
    interface ToolHandler {
        Map<String, Object> handle(McpCaller caller, JsonNode arguments);
    }


    @PostMapping("/mcp")
    public ResponseEntity<?> handle(
        @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
        @RequestHeader(value = SESSION_HEADER, required = false) String sessionId,
        @AuthenticationPrincipal McpPrincipal principal,
        @RequestBody(required = false) String body) {
        if (origin != null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        JSONRPCMessage message;
        try {
            message = server.read(body == null ? "" : body);
        } catch (IOException ex) {
            return ResponseEntity.ok(UnreadRequest.PARSE_ERROR);
        } catch (RuntimeException ex) {
            return ResponseEntity.ok(UnreadRequest.INVALID_REQUEST);
        }
        // 알림에는 답이 없다. 목록 변경 알림보다 먼저 받아, 취소 같은 알림이 그 알림을 받은 것으로 적히지 않게 한다.
        if (!(message instanceof JSONRPCRequest request)) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).build();
        }
        JSONRPCResponse answer = answer(principal, request);
        if (McpSchema.METHOD_INITIALIZE.equals(request.method())) {
            return ResponseEntity.ok().header(SESSION_HEADER, sessions.open()).body(answer);
        }
        boolean listing = McpSchema.METHOD_TOOLS_LIST.equals(request.method());
        if ((!listing || answer.error() == null) && sessions.notifyChange(sessionId, listing)) {
            log.info("도구 목록을 다시 읽으라고 알린다 profile={}", principal.profileName());
            return ResponseEntity.ok().contentType(EVENT_STREAM).body(event(LIST_CHANGED) + event(answer));
        }
        return ResponseEntity.ok(answer);
    }


    private JSONRPCResponse answer(McpPrincipal principal, JSONRPCRequest request) {
        return switch (request.method()) {
            case McpSchema.METHOD_TOOLS_LIST -> {
                try {
                    yield server.answer(request, tools.tools(), asked -> call(principal, json.valueToTree(asked)));
                } catch (RuntimeException ex) {
                    log.warn("MCP 도구 목록을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
                    yield JSONRPCResponse.error(request.id(), new JSONRPCError(ErrorCodes.INTERNAL_ERROR, "Internal error"));
                }
            }
            case McpSchema.METHOD_TOOLS_CALL -> called(principal, request);
            default -> server.answer(request, List.of(), asked -> call(principal, json.valueToTree(asked)));
        };
    }


    /**
     * SDK 는 모양이 틀린 호출과 없는 도구에 모델이 고칠 방법이 없는 오류로 답한다. 그 둘은 SDK 에 넘기기 전에 우리 글로 답한다.
     * 정의를 읽지 못하는 동안에도 부를 수 있게 SDK 에는 이름만 있는 정의를 준다.
     */
    private JSONRPCResponse called(McpPrincipal principal, JSONRPCRequest request) {
        JsonNode params = json.valueToTree(request.params());
        JsonNode name = params.path("name");
        if (!name.isString() || !params.path("arguments").isObject()) {
            return JSONRPCResponse.result(request.id(), rejected(params, new McpArgumentsRejected()));
        }
        if (McpToolName.find(name.asString()).map(this::handlerFor).isEmpty()) {
            return JSONRPCResponse.error(request.id(), new JSONRPCError(ErrorCodes.METHOD_NOT_FOUND,
                ToolFailureText.alternative("Method not found", "tools/list 에 있는 도구 이름으로 다시 부른다").text()));
        }
        return server.answer(request, List.of(Map.of("name", name.asString(), "inputSchema", Map.of("type", "object"))),
            asked -> call(principal, json.valueToTree(asked)));
    }


    /**
     * 답 앞에 알림을 끼울 때만 쓰는 SSE 한 건이다. Streamable HTTP 는 요청 하나의 답을 SSE 로 줄 수 있다.
     *
     * <p>JSON 은 U+0085, U+2028, U+2029 를 그대로 두지만 Python 의 {@code splitlines} 는 여기서 줄을 끊는다. {@code data} 한 줄이 나뉘지 않게 이스케이프한다.
     */
    private String event(JSONRPCMessage message) {
        return "event: message\ndata: " + json.writeValueAsString(message)
            .replace("\u0085", "\\u0085").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029") + "\n\n";
    }


    /**
     * 서명으로 origin을 정하고 살펴보기 권한을 검사한 뒤 도구를 부른다.
     * {@code _fos_ctx}는 도구 인자에서 떼며, 도구마다 같은 판정 순서를 유지한다(ADR-032).
     * 살펴보기 결과물은 해당 점검 대화에만 쓰며 사람이 승인해야 할 도구는 거절한다.
     *
     * @param params 이름이 있는 도구이고 {@code arguments} 가 객체인 {@code tools/call} 의 {@code params}
     */
    private Map<String, Object> call(McpPrincipal principal, JsonNode params) {
        McpToolName toolName = McpToolName.find(params.path("name").asString("")).orElseThrow();
        try {
            return dispatch(principal, toolName, params);
        } catch (McpArgumentsRejected ex) {
            return rejected(params, ex);
        } catch (RuntimeException ex) {
            McpCallLog.failed(params, ex);
            return serverFailure(toolName, ex);
        }
    }


    /**
     * 인자 오류는 WARN 한 줄을 남기고 {@code isError} 도구 결과로 답한다. Hermes 는 JSON-RPC 의 {@code error.data} 를 버리고 {@code MCPError: Invalid params} 만
     * 모델에 넘겨, 모델이 고칠 방법을 받지 못한다. 저장 도구면 저장하지 않았다는 두 칸을 더한다.
     */
    private Map<String, Object> rejected(JsonNode params, McpArgumentsRejected ex) {
        McpCallLog.rejected(params, ex.reason());
        return McpToolService.rejectedArguments(ex,
            savesMemory(McpToolName.find(params.path("name").asString("")).orElse(null)) ? MemorySaveStatus.INVALID_ARGUMENTS.fields() : Map.of());
    }


    private Map<String, Object> dispatch(McpPrincipal principal, McpToolName toolName, JsonNode params) {
        JsonNode arguments = params.path("arguments");
        ToolHandler handler = handlerFor(toolName);
        JsonNode fosCtx = arguments.get(McpCallContext.FIELD);
        McpCaller caller;
        try {
            caller = callers.resolve(principal, toolName, fosCtx);
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.MCP_CALL_CONTEXT_INVALID) {
                throw ex;
            }
            return refused(toolName, tools.invalidContext());
        }
        McpCallLog.bind(caller);
        Set<McpToolRule> rules = tools.rulesOf(toolName);
        Optional<ProactiveCheck> check = checkGuard.checkOf(caller.originExecution());
        if (check.isPresent()) {
            ProactiveCheck run = check.get();
            // 종류는 비서나 사용자가 바꿀 때만 바뀐다. 하루 정리는 합치기의 상속만 한다(docs/features/memory/career-doc-types/spec.md 의 DECISION8)
            if (run.organizesMemory() && savesMemory(toolName)
                && (toolName == McpToolName.MEMORY_SET_KINDS || MemoryKindArguments.given(arguments))) {
                return refused(toolName, tools.noKindsInOrganize(toolName == McpToolName.MEMORY_SET_KINDS));
            }
            if (ProactiveCheckGuard.restrictedMemory(run)) {
                return refused(toolName, tools.notAllowedInProfileSeed());
            }
            if (run.organizesMemory()
                && Objects.equals(caller.originExecution().id(), caller.originExecution().treeRootId())
                && rules.contains(McpToolRule.MEMORY_JOB)) {
                caller = caller.organizing(run.organizeCollections());
            }
            if (run.organizesMemory() && (rules.contains(McpToolRule.OPENS_NEW_RUN) || toolName == McpToolName.BROWSER_LOGIN_NEEDED)) {
                return tools.opensNoRunInOrganize();
            }
            boolean askingUser = (run.trigger() == CheckTrigger.TASK_SUGGEST || run.trigger() == CheckTrigger.WATCH)
                && (rules.contains(McpToolRule.ASKS_USER) || toolName == McpToolName.BROWSER_LOGIN_NEEDED);
            boolean briefingRoot = run.trigger() == CheckTrigger.BRIEFING && Objects.equals(caller.originExecution().id(), caller.originExecution().treeRootId());
            boolean closed = rules.contains(McpToolRule.NOT_IN_CHECK) || rules.contains(McpToolRule.BRIEFING_ROOT_IN_CHECK) && !briefingRoot;
            if (askingUser || closed || CHECK_USER_REQUIRED_TOOLS.contains(toolName.wire()) || !artifactAllowedInCheck(toolName, rules, run, caller, arguments)) {
                return refused(toolName, tools.notAllowedInCheck());
            }
        }
        // 원고 임시저장은 바깥 서비스에 쓰므로 무인 실행에서는 도는 중에 사용자의 글이 들어가도 열지 않는다(ADR-20261203 / unattended-tools)
        if (rules.contains(McpToolRule.ATTENDED_ONLY)
            && (callers.withoutPerson(caller) || toolName == McpToolName.CONTENT_DRAFT_SAVE && callers.unattended(caller))) {
            return McpToolService.failure(ToolFailureText.alternative(
                "사람이 없는 예약 실행이나 그 실행에서 맡긴 일에서는 이 작업을 할 수 없다.",
                "실행하지 않았다고 알리고 다음 대화에서 사용자가 직접 부탁하면 처리하겠다고 안내한다."));
        }
        if (rules.contains(McpToolRule.WRITES_MEMORY)
            && workMembership.memoryReadOnly(caller.executionId(), caller.originExecution().treeRootId())) {
            if (!answersPersonStartedWork(caller)) {
                return refused(toolName, tools.memoryWriteInPromotedWork());
            }
            // 그 답에서는 예매와 딸린 기록의 묶음을 새로 쓰고 고치는 것만 연다. 보관과 다른 문서는 열지 않는다
            if (!linkedRecords.only(caller, toolName, arguments)) {
                return refused(toolName, tools.onlyLinkedRecordInResultAnswer());
            }
        }
        if (McpBrowserTabCalls.NAMES.contains(toolName.wire()) && toolName != McpToolName.BROWSER_TURN_WAIT
            && toolName != McpToolName.BROWSER_LOGIN_NEEDED) {
            purchases.beforeRead(caller.originExecution());
        }
        boolean screenRead = toolName == McpToolName.BROWSER_PAGE_READ;
        if (screenRead) {
            browserTabs.beginReadReceipt(caller);
        }
        try {
            Map<String, Object> result = handler.handle(caller, McpCallContext.strip(arguments));
            return McpBrowserTabCalls.SCREEN_ANSWERS.contains(toolName.wire()) ? browserTabs.guarded(caller, toolName.wire(), result) : result;
        } catch (McpArgumentsRejected ex) {
            throw ex;
        } catch (RuntimeException ex) {
            McpCallLog.failed(params, ex);
            if (McpToolService.temporaryFailure(ex) && rules.contains(McpToolRule.RETRYABLE)) {
                return McpToolService.retryServerFailure(retries, caller, toolName.wire());
            }
            return serverFailure(toolName, ex);
        } finally {
            if (screenRead) {
                browserTabs.endReadReceipt();
            }
        }
    }


    /** 결과가 저장 여부와 상태를 갖는 도구인가. 모르는 이름({@code null})은 아니다. */
    private boolean savesMemory(McpToolName toolName) {
        return toolName != null && tools.rulesOf(toolName).contains(McpToolRule.REPORTS_SAVE);
    }


    /** 도구를 부르기 전에 거절한 답이다. 저장 도구면 저장하기 전에 끝났으므로 저장하지 않았다고 적는다. */
    private Map<String, Object> refused(McpToolName toolName, Map<String, Object> result) {
        return savesMemory(toolName) ? McpToolService.saveResult(MemorySaveStatus.NOT_ALLOWED, result) : result;
    }


    /** 저장 도구면 저장됐는지 확인되지 않았다는 두 칸을 더하고, 찾아 확인하게 한다. */
    private Map<String, Object> serverFailure(McpToolName toolName, RuntimeException ex) {
        if (ex instanceof ApiException api && api.code() == ErrorCode.MCP_CALL_CONTEXT_INVALID) {
            return refused(toolName, tools.invalidContext());
        }
        String reason = ex instanceof ApiException api ? api.code().name() : "server_error";
        Map<String, Object> fields = new LinkedHashMap<>(Map.of("reason", reason, "remaining_attempts", 0,
            "message", "도구 요청을 처리하지 못했다. 실행 결과가 확인되지 않아 같은 요청을 반복하지 않는다."));
        if (!savesMemory(toolName)) {
            return McpToolService.jsonFailure(fields, ToolFailureText.askUser(reason));
        }
        fields.put("message", fields.get("message") + " memory_search 로 그 글을 찾아 확인하기 전에는 저장했다고도 못 했다고도 하지 않는다.");
        fields.putAll(MemorySaveStatus.UNCONFIRMED.fields());
        return McpToolService.jsonFailure(fields, ToolFailureText.askUser(reason));
    }


    /** 사람이 시작한 일의 결과를 전하는 답인가(docs/features/proactive/linked-change/design.md 의 「결과 답에서 묶음 쓰기」). */
    private boolean answersPersonStartedWork(McpCaller caller) {
        return !caller.fromUnattendedWork()
            && workMembership.deliversWorkResult(caller.executionId(), caller.originExecution().treeRootId());
    }


    /** 살펴보기의 결과물은 해당 점검 대화에만 쓴다. 다른 사용자나 대화의 파일을 바꾸지 못한다. */
    private boolean artifactAllowedInCheck(McpToolName toolName, Set<McpToolRule> rules, ProactiveCheck check, McpCaller caller, JsonNode arguments) {
        if (rules.contains(McpToolRule.CHECK_CONVERSATION_ONLY)) {
            return check.conversationId() != null
                && check.conversationId().equals(caller.originExecution().conversationId());
        }
        return toolName != McpToolName.ARTIFACT_WRITE || ArtifactWriteArguments.allowedOnCheckConversation(
            check.conversationId(), caller.originExecution().conversationId(), arguments,
            id -> checkGuard.isCheckConversation(check, id));
    }


    private static <T> Map<String, Object> validated(JsonNode arguments, Function<JsonNode, T> parse, Function<T, Map<String, Object>> action) {
        try {
            return action.apply(parse.apply(arguments));
        } catch (ApiException ex) {
            throw new McpArgumentsRejected();
        }
    }
}
