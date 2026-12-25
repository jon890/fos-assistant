package com.bifos.assistant.mcp.presentation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpAskTool;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpToolCatalog;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.McpWorkTools;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.application.port.WaitingAskReplies;
import com.bifos.assistant.mcp.plan.application.McpAskReplyTool;
import com.bifos.assistant.mcp.plan.application.McpPlanTools;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.mcp.purchase.application.dto.PurchaseReachNotice;
import com.bifos.assistant.mcp.tool.knowledge.application.LinkedRecordWrites;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.work.application.WorkPlanStarts;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.mockito.MockingDetails;
import org.springframework.boot.info.BuildProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 맡기기 도구를 {@code tools/call} 로 부르는 자리다. 도구가 쓰는 서비스는 가짜이고 도구와 컨트롤러는 실제다. */
class DelegateToolCalls {
    static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 도구가 넘긴 값까지 견줄 서비스 메서드다. */
    private static final Set<String> HANDED = Set.of("delegate", "createSingle", "create", "save", "automatic", "reply", "stopInConversation",
        "stopWork", "stop", "recordTitle", "markResultReceived", "handOver", "awaitWork", "claim", "status", "work");

    final CurrentUser user = new CurrentUser(7L, "user@example.com", "사용자", 1L, UserRole.MEMBER);
    final AgentExecution origin = mock(AgentExecution.class);
    final AgentDelegationService delegations = mock(AgentDelegationService.class);
    final SentTextAttachments sentTexts = mock(SentTextAttachments.class);
    final DelegationWaiter waiter = mock(DelegationWaiter.class);
    final AgentCapabilitiesReader capabilities = mock(AgentCapabilitiesReader.class);
    final ExecutionDeliveryWriter deliveries = mock(ExecutionDeliveryWriter.class);
    final ExecutionOutputs outputs = mock(ExecutionOutputs.class);
    final AgentRepository agents = mock(AgentRepository.class);
    final AgentConnectorBindings bindings = mock(AgentConnectorBindings.class);
    final ExecutionProgress progress = mock(ExecutionProgress.class);
    final WorkDelegations works = mock(WorkDelegations.class);
    final WorkViews views = mock(WorkViews.class);
    final SubtaskScheduler scheduler = mock(SubtaskScheduler.class);
    final DelegatedAsks asks = mock(DelegatedAsks.class);
    final WorkMembership membership = mock(WorkMembership.class);
    final SubtaskWaits waits = mock(SubtaskWaits.class);
    final PurchaseReachNotices notices = mock(PurchaseReachNotices.class);
    final WorkPlanDrafts drafts = mock(WorkPlanDrafts.class);
    final WorkPlanStarts starts = mock(WorkPlanStarts.class);
    final WaitingAskReplies replies = mock(WaitingAskReplies.class);
    boolean planPreview = true;


    DelegateToolCalls() {
        when(origin.id()).thenReturn(42L);
        when(origin.treeRootId()).thenReturn(42L);
        when(origin.conversationId()).thenReturn(9L);
        when(origin.questionMessageId()).thenReturn(77L);
        when(origin.profileName()).thenReturn("assistant");
        when(works.kindOf(origin)).thenReturn(WorkOrigin.WORK);
        when(notices.claim(any(), any())).thenReturn(PurchaseReachNotice.NONE);
        when(notices.keepIfAccepted(any(), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(notices.keepUnlessFailed(any(), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
    }


    /** 이번에 알릴 구매 사이트가 있게 한다. */
    void tellsReach() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sites", List.of(new LinkedHashMap<>(Map.of("site", "example.com")), site("example.org", "주문서")));
        body.put("instruction", "안내 지시");
        when(notices.claim(any(), any())).thenReturn(new PurchaseReachNotice(42L, List.of("example.com", "example.org"), body));
    }


    private static Map<String, Object> site(String site, String reached) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("site", site);
        item.put("reached", reached);
        return item;
    }


    static McpToolCatalog catalog(boolean planPreview, Duration wait) {
        return TestToolCatalogs.catalog(LiveProperties.fixed(DelegationProperties.class, settings(planPreview, wait)));
    }


    private static DelegationProperties settings(boolean planPreview, Duration wait) {
        return new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), wait, Duration.ofSeconds(3), 4, 1000, planPreview);
    }


    /** 도구 하나를 부른 결과와, 서비스에 넘긴 값이다. */
    ObjectNode call(String tool, String arguments) {
        var properties = LiveProperties.fixed(DelegationProperties.class, settings(planPreview, Duration.ofSeconds(120)));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var service = new McpToolService(delegations, sentTexts, waiter, capabilities, deliveries, outputs, agents, bindings,
            catalog(planPreview, Duration.ofSeconds(120)), clock, progress);
        var work = new McpWorkTools(service, works, views, waiter, scheduler, sentTexts, properties, clock, asks, membership, waits, notices);
        var plan = new McpPlanTools(drafts, starts, works, scheduler, notices);
        var callers = mock(McpCallerResolver.class);
        var checks = mock(ProactiveCheckGuard.class);
        var context = new McpCallContext("fos-root", "fos-root", "call_1");
        when(callers.resolve(any(), any(), any())).thenReturn(new McpCaller(user, origin, context, false));
        when(checks.checkOf(any())).thenReturn(Optional.empty());
        var controller = new McpController(service, membership, callers, mock(McpApprovalResumeTool.class), mock(McpTaskCalls.class),
            mock(LinkedRecordWrites.class), mock(McpBrowserTabCalls.class), new McpWorkCalls(work, new McpPlanCalls(plan, properties)),
            new McpAskCalls(mock(McpAskTool.class), new McpAskReplyTool(works, replies)), mock(McpPaymentCalls.class), TestToolCatalogs.registry(), checks,
            mock(PurchaseCandidates.class), mock(PurchaseRequests.class), mock(BuildProperties.class), mock(McpToolListSessions.class), JSON);

        ObjectNode given = (ObjectNode)JSON.readTree(arguments);
        given.putObject(McpCallContext.FIELD).put("sig", "signed");
        ObjectNode request = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", given);
        JsonNode result = JSON.valueToTree(controller.handle(null, null, new McpPrincipal(1L, "assistant", "hash"), request).getBody());

        ObjectNode seen = JSON.createObjectNode();
        seen.put("isError", result.at("/result/isError").booleanValue());
        seen.put("text", result.at("/result/content/0/text").stringValue());
        var handed = seen.putArray("handed");
        Stream.of(delegations, sentTexts, progress, deliveries, works, views, waiter, notices, drafts, starts, scheduler, replies).map(mocked -> mockingDetails(mocked))
            .flatMap(details -> details.getInvocations().stream()).filter(call -> HANDED.contains(call.getMethod().getName()))
            .forEach(call -> handed.add(call.getMethod().getName() + Stream.of(call.getArguments()).map(this::shown).toList()));
        return seen;
    }


    private String shown(Object value) {
        MockingDetails details = value == null ? null : mockingDetails(value);
        return value == user ? "user" : value == origin ? "origin" : details != null && details.isMock() ? "mock" : String.valueOf(value);
    }
}
