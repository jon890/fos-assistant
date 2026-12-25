package com.bifos.assistant.mcp.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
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
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeRead;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeWrites;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.mcp.userprofile.application.McpUserProfileTools;
import com.bifos.assistant.mcp.conversation.application.McpConversationTools;
import com.bifos.assistant.mcp.worktree.application.McpWorkTreeTools;
import com.bifos.assistant.orchestration.application.DelegatedAsks;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.info.BuildProperties;
import tools.jackson.databind.json.JsonMapper;

/** 도구 결과의 답에 목록 변경 알림을 끼울 때 SSE 한 줄이 깨지지 않는지 본다. */
class McpEventStreamLineTest {
    /** Python {@code str.splitlines} 가 줄을 끊는 문자다. */
    private static final String PYTHON_LINE_BREAK = "\\r\\n|[\\n\\r\\x0b\\x0c\\x1c-\\x1e\\x85\\u2028\\u2029]";
    private final JsonMapper json = JsonMapper.builder().build();


    @Test
    @DisplayName("도구 결과에 U+0085, U+2028, U+2029 가 있어도 data 한 줄로 나가고, 다시 읽으면 같은 값이다")
    void lineSeparatorsStayInOneDataLine() {
        String text = "가\u0085나\u2028다\u2029라\n마 \\u2028";
        McpToolListSessions sessions = mock(McpToolListSessions.class);
        when(sessions.notifyChange(any(), anyBoolean())).thenReturn(true);
        McpFileSpaceCalls fileSpace = mock(McpFileSpaceCalls.class);
        when(fileSpace.read(any(), any(), any())).thenReturn(Map.of("jsonrpc", "2.0", "id", 1, "result",
            Map.of("content", List.of(Map.of("type", "text", "text", text)), "isError", false)));

        Object answer = controller(sessions, fileSpace).handle(null, "session", new McpPrincipal(1L, "profile", "hash"), json.readTree(
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"file_space_read\",\"arguments\":{\"_fos_ctx\":{\"sig\":\"signed\"}}}}")).getBody();

        List<String> lines = Arrays.stream(((String)answer).split(PYTHON_LINE_BREAK)).filter(line -> !line.isEmpty()).toList();
        assertThat(lines).hasSize(4).allMatch(line -> line.startsWith("event: ") || line.startsWith("data: "));
        assertThat(json.readTree(lines.getLast().substring("data: ".length())).at("/result/content/0/text").asString()).isEqualTo(text);
    }


    private McpController controller(McpToolListSessions sessions, McpFileSpaceCalls fileSpace) {
        return new McpController(mock(McpToolService.class), mock(DelegatedAsks.class), mock(McpTaskKnowledgeRead.class), mock(McpTaskKnowledgeWrites.class),
            mock(McpArtifactCalls.class), fileSpace, callers(), mock(McpMediaObservationTools.class),
            mock(McpContentDraftTools.class), mock(McpContentDraftSnapshots.class), mock(McpApprovalResumeTool.class),
            mock(McpConnectorListTool.class), mock(McpTaskCalls.class), mock(McpFollowUpTools.class), mock(McpMemoryForgetTool.class), mock(McpUserProfileTools.class),
            mock(McpMemoryRemember.class), mock(McpKnowledgeCalls.class), mock(McpBrowserTabCalls.class),
            mock(McpWorkCalls.class), mock(McpReportCalls.class), mock(McpAskCalls.class), mock(McpPaymentCalls.class), mock(McpWorkTreeTools.class), mock(McpConversationTools.class), mock(McpBrowserFileTool.class), mock(ProactiveCheckGuard.class), mock(PurchaseCandidates.class), mock(PurchaseRequests.class), mock(BuildProperties.class), sessions, json);
    }


    private static McpCallerResolver callers() {
        McpCallerResolver callers = mock(McpCallerResolver.class);
        AgentExecution origin = mock(AgentExecution.class);
        when(callers.resolve(any(), any(), any())).thenReturn(new McpCaller(
            new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER), origin, new McpCallContext("root", "root", "call_1")));
        return callers;
    }
}
