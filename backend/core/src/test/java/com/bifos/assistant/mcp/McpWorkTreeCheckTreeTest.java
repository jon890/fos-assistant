package com.bifos.assistant.mcp;

import com.bifos.assistant.mcp.tool.conversation.application.McpConversationReadTool;
import com.bifos.assistant.mcp.tool.conversation.application.McpConversationSearchTool;
import com.bifos.assistant.mcp.tool.worktree.application.McpWorkTreeReadTool;
import com.bifos.assistant.mcp.tool.worktree.application.McpWorkTreeListTool;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.tool.knowledge.application.LinkedRecordWrites;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.presentation.McpAskCalls;
import com.bifos.assistant.mcp.presentation.McpBrowserTabCalls;
import com.bifos.assistant.mcp.presentation.McpController;
import com.bifos.assistant.mcp.presentation.McpPaymentCalls;
import com.bifos.assistant.mcp.presentation.McpTaskCalls;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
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
    private final McpWorkTreeListTool workTreeList = mock(McpWorkTreeListTool.class);
    private final McpWorkTreeReadTool workTreeRead = mock(McpWorkTreeReadTool.class);
    private final McpConversationSearchTool conversationSearch = mock(McpConversationSearchTool.class);
    private final McpConversationReadTool conversationRead = mock(McpConversationReadTool.class);
    private final ProactiveCheck check = mock(ProactiveCheck.class);
    private McpController controller;


    @BeforeEach
    void setUp() {
        TestToolCatalogs.answerRules(tools);
        controller = new McpController(tools, mock(WorkMembership.class),
            callers,
            mock(McpApprovalResumeTool.class),
            mock(McpTaskCalls.class),
            mock(LinkedRecordWrites.class), mock(McpBrowserTabCalls.class),
            mock(McpAskCalls.class), mock(McpPaymentCalls.class), TestToolCatalogs.registry(conversationSearch, conversationRead, workTreeList, workTreeRead), checks, mock(PurchaseCandidates.class), mock(PurchaseRequests.class), mock(BuildProperties.class), mock(McpToolListSessions.class), json);
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        McpCaller caller = new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1"));
        when(callers.resolve(any(), any(), any())).thenReturn(caller);
        when(check.trigger()).thenReturn(CheckTrigger.MANUAL);
        when(checks.checkOf(any())).thenReturn(Optional.of(check));
        when(tools.notAllowedInCheck()).thenReturn(Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", "막힘"))));
        when(workTreeList.call(any(), any())).thenReturn(new McpToolResult("목록", false));
        when(workTreeRead.call(any(), any())).thenReturn(new McpToolResult("읽음", false));
    }


    @Test
    @DisplayName("쓰기 도구를 허용하지 않은 살펴보기 트리에서도 work_tree_list 와 work_tree_read 는 막히지 않고 도구로 넘어간다")
    void checkTreeAcceptsWorkTreeTools() {
        JsonNode listed = call(McpToolName.WORK_TREE_LIST.wire(), json.createObjectNode());
        JsonNode read = call(McpToolName.WORK_TREE_READ.wire(), json.createObjectNode().put("key", "task:1"));

        assertThat(listed.path("result").path("content").path(0).path("text").stringValue()).isEqualTo("목록");
        assertThat(read.path("result").path("content").path(0).path("text").stringValue()).isEqualTo("읽음");
        verify(tools, never()).notAllowedInCheck();
    }


    @Test
    @DisplayName("사람 없는 살펴보기와 하루 정리의 트리에서는 지난 대화 도구가 도구에 닿지 않고 거절된다")
    void checkTreeRefusesPastConversationTools() {
        for (CheckTrigger trigger : CheckTrigger.values()) {
            when(check.trigger()).thenReturn(trigger);
            when(tools.notAllowedInProfileSeed()).thenReturn(Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", "막힘"))));

            JsonNode searched = call(McpToolName.CONVERSATION_SEARCH.wire(), json.createObjectNode().put("query", "식당"));
            JsonNode read = call(McpToolName.CONVERSATION_READ.wire(), json.createObjectNode().put("message", 1));

            assertThat(searched.path("result").path("content").path(0).path("text").stringValue()).as(trigger.name()).isEqualTo("막힘");
            assertThat(read.path("result").path("content").path(0).path("text").stringValue()).as(trigger.name()).isEqualTo("막힘");
        }
        verifyNoInteractions(conversationSearch, conversationRead);
    }


    private JsonNode call(String name, ObjectNode arguments) {
        arguments.putObject(McpCallContext.FIELD).put("sig", "signed");
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", name).set("arguments", arguments);
        return json.valueToTree(controller.handle(null, null, new McpPrincipal(1L, "profile", "hash"), request).getBody());
    }
}
