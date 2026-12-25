package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.tool.browserfile.application.McpBrowserFileTool;
import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpConnectorListTool;
import com.bifos.assistant.mcp.application.McpContentDraftSnapshots;
import com.bifos.assistant.mcp.application.McpContentDraftTools;
import com.bifos.assistant.mcp.application.McpFollowUpTools;
import com.bifos.assistant.mcp.application.McpMediaObservationTools;
import com.bifos.assistant.mcp.application.McpMemoryForgetTool;
import com.bifos.assistant.mcp.application.McpMemoryRemember;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.presentation.McpArtifactCalls;
import com.bifos.assistant.mcp.presentation.McpAskCalls;
import com.bifos.assistant.mcp.presentation.McpBrowserTabCalls;
import com.bifos.assistant.mcp.presentation.McpController;
import com.bifos.assistant.mcp.presentation.McpFileSpaceCalls;
import com.bifos.assistant.mcp.presentation.McpKnowledgeCalls;
import com.bifos.assistant.mcp.presentation.McpPaymentCalls;
import com.bifos.assistant.mcp.presentation.McpReportCalls;
import com.bifos.assistant.mcp.presentation.McpTaskCalls;
import com.bifos.assistant.mcp.presentation.McpWorkCalls;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeRead;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeWrites;
import com.bifos.assistant.mcp.userprofile.application.McpUserProfileTools;
import com.bifos.assistant.mcp.conversation.application.McpConversationTools;
import com.bifos.assistant.mcp.worktree.application.McpWorkTreeTools;
import com.bifos.assistant.orchestration.application.DelegatedAsks;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import org.springframework.boot.info.BuildProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 먼저 살펴보기 트리가 작업 보드 조회 도구를 받는다(docs/features/agent/work-tree/design.md 의 「조회 도구(PR1)」, CHECK_TREE_TOOLS). */
class McpWorkTreeCheckTreeTest {
    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private final JsonMapper json = JsonMapper.builder().build();
    private final McpCallerResolver callers = mock(McpCallerResolver.class);
    private final McpToolService tools = mock(McpToolService.class);
    private final ProactiveCheckGuard checks = mock(ProactiveCheckGuard.class);
    private final McpWorkTreeTools workTree = mock(McpWorkTreeTools.class);
    private final McpConversationTools pastConversations = mock(McpConversationTools.class);
    private final ProactiveCheck check = mock(ProactiveCheck.class);
    private McpController controller;


    @BeforeEach
    void setUp() {
        TestToolCatalogs.answerRules(tools);
        controller = new McpController(tools, mock(DelegatedAsks.class), mock(McpTaskKnowledgeRead.class), mock(McpTaskKnowledgeWrites.class),
            mock(McpArtifactCalls.class), mock(McpFileSpaceCalls.class), callers, mock(McpMediaObservationTools.class),
            mock(McpContentDraftTools.class), mock(McpContentDraftSnapshots.class), mock(McpApprovalResumeTool.class),
            mock(McpConnectorListTool.class), mock(McpTaskCalls.class), mock(McpFollowUpTools.class), mock(McpMemoryForgetTool.class), mock(McpUserProfileTools.class),
            mock(McpMemoryRemember.class), mock(McpKnowledgeCalls.class), mock(McpBrowserTabCalls.class),
            mock(McpWorkCalls.class), mock(McpReportCalls.class), mock(McpAskCalls.class), mock(McpPaymentCalls.class), workTree, pastConversations, mock(McpBrowserFileTool.class), checks, mock(PurchaseCandidates.class), mock(PurchaseRequests.class), mock(BuildProperties.class), mock(McpToolListSessions.class), json);
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        McpCaller caller = new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1"));
        when(callers.resolve(any(), any(), any())).thenReturn(caller);
        when(check.trigger()).thenReturn(CheckTrigger.MANUAL);
        when(checks.checkOf(any())).thenReturn(Optional.of(check));
        when(tools.notAllowedInCheck()).thenReturn(Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", "막힘"))));
        when(workTree.list(any(), any())).thenReturn(Map.of("isError", false, "content", List.of(Map.of("type", "text", "text", "목록"))));
        when(workTree.read(any(), any())).thenReturn(Map.of("isError", false, "content", List.of(Map.of("type", "text", "text", "읽음"))));
    }


    @Test
    @DisplayName("쓰기 도구를 허용하지 않은 살펴보기 트리에서도 work_tree_list 와 work_tree_read 는 막히지 않고 도구로 넘어간다")
    void checkTreeAcceptsWorkTreeTools() {
        JsonNode listed = call(McpWorkTreeTools.LIST, json.createObjectNode());
        JsonNode read = call(McpWorkTreeTools.READ, json.createObjectNode().put("key", "task:1"));

        assertThat(listed.path("result").path("content").path(0).path("text").stringValue()).isEqualTo("목록");
        assertThat(read.path("result").path("content").path(0).path("text").stringValue()).isEqualTo("읽음");
        verify(tools, never()).notAllowedInCheck();
    }


    @Test
    @DisplayName("사람 없는 살펴보기와 하루 정리의 트리에서는 지난 대화 도구가 도구에 닿지 않고 거절된다")
    void checkTreeRefusesPastConversationTools() {
        for (CheckTrigger trigger : CheckTrigger.values()) {
            when(check.trigger()).thenReturn(trigger);
            when(tools.notAllowedInOrganize()).thenReturn(Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", "막힘"))));

            JsonNode searched = call(McpConversationTools.SEARCH, json.createObjectNode().put("query", "식당"));
            JsonNode read = call(McpConversationTools.READ, json.createObjectNode().put("message", 1));

            assertThat(searched.path("result").path("content").path(0).path("text").stringValue()).as(trigger.name()).isEqualTo("막힘");
            assertThat(read.path("result").path("content").path(0).path("text").stringValue()).as(trigger.name()).isEqualTo("막힘");
        }
        verifyNoInteractions(pastConversations);
    }


    private JsonNode call(String name, ObjectNode arguments) {
        arguments.putObject(McpCallContext.FIELD).put("sig", "signed");
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", name).set("arguments", arguments);
        return json.valueToTree(controller.handle(null, null, new McpPrincipal(1L, "profile", "hash"), request).getBody());
    }
}
