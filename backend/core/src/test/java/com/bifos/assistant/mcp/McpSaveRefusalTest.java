package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpConnectorListTool;
import com.bifos.assistant.mcp.application.McpContentDraftSnapshots;
import com.bifos.assistant.mcp.application.McpContentDraftTools;
import com.bifos.assistant.mcp.application.McpFollowUpTools;
import com.bifos.assistant.mcp.application.McpMediaObservationTools;
import com.bifos.assistant.mcp.application.McpMemoryForgetTool;
import com.bifos.assistant.mcp.application.McpMemoryKindsTool;
import com.bifos.assistant.mcp.application.McpMemoryRemember;
import com.bifos.assistant.mcp.toollist.application.McpToolListSessions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.conversation.application.McpConversationTools;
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
import com.bifos.assistant.mcp.worktree.application.McpWorkTreeTools;
import com.bifos.assistant.orchestration.application.DelegatedAsks;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.mcp.application.McpKnowledgeTools;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import org.springframework.boot.info.BuildProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 저장 도구에 이르지 못했거나 저장하다 실패한 호출도 저장 여부를 말한다(docs/features/memory/career-doc-types/design.md 의 「저장 결과」). */
class McpSaveRefusalTest {
    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private final JsonMapper json = JsonMapper.builder().build();
    private final McpCallerResolver callers = mock(McpCallerResolver.class);
    private final McpToolService tools = mock(McpToolService.class, CALLS_REAL_METHODS);
    private final DelegatedAsks delegatedAsks = mock(DelegatedAsks.class);
    private final McpMemoryRemember remember = mock(McpMemoryRemember.class);
    private final McpKnowledgeTools knowledge = mock(McpKnowledgeTools.class);
    private final McpMemoryKindsTool kinds = mock(McpMemoryKindsTool.class);
    private final ProactiveCheckGuard checks = mock(ProactiveCheckGuard.class);
    private McpController controller;


    @BeforeEach
    void setUp() {
        TestToolCatalogs.answerRules(tools);
        controller = new McpController(tools, delegatedAsks, mock(McpTaskKnowledgeRead.class), mock(McpTaskKnowledgeWrites.class),
            mock(McpArtifactCalls.class), mock(McpFileSpaceCalls.class), callers, mock(McpMediaObservationTools.class),
            mock(McpContentDraftTools.class), mock(McpContentDraftSnapshots.class), mock(McpApprovalResumeTool.class),
            mock(McpConnectorListTool.class), mock(McpTaskCalls.class), mock(McpFollowUpTools.class), mock(McpMemoryForgetTool.class), mock(McpUserProfileTools.class),
            remember, new McpKnowledgeCalls(knowledge), kinds, mock(McpBrowserTabCalls.class),
            mock(McpWorkCalls.class), mock(McpReportCalls.class), mock(McpAskCalls.class), mock(McpPaymentCalls.class), mock(McpWorkTreeTools.class), mock(McpConversationTools.class), checks, mock(PurchaseCandidates.class), mock(PurchaseRequests.class), mock(BuildProperties.class), mock(McpToolListSessions.class), json);
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        McpCaller caller = new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1"));
        when(callers.resolve(any(), any(), any())).thenReturn(caller);
        when(checks.checkOf(any())).thenReturn(Optional.empty());
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write", "memory_set_kinds"})
    @DisplayName("저장하다 서버 오류가 나면 saved 는 unknown, status 는 unconfirmed 이고 기존 칸은 그대로다")
    void serverFailureIsUnconfirmed(String tool) {
        when(remember.remember(any(), any(), any(), any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("private"));
        when(knowledge.write(any(), any(), any(), any(), any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("private"));
        when(kinds.set(any(), any())).thenThrow(new IllegalStateException("private"));

        JsonNode body = json.readTree(text(call(tool)));

        assertThat(body.path("saved").asString()).isEqualTo("unknown");
        assertThat(body.path("status").asString()).isEqualTo("unconfirmed");
        assertThat(body.path("reason").asString()).isEqualTo("server_error");
        assertThat(body.path("remaining_attempts").asInt()).isZero();
        assertThat(body.path("message").asString()).contains("memory_search").doesNotContain("private");
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write", "memory_set_kinds"})
    @DisplayName("요청자 확인 실패, 읽기만 하는 실행, 살펴보기와 하루 정리의 거절은 저장하기 전에 끝나 saved=false 다")
    void refusalsBeforeSaving(String tool) {
        when(delegatedAsks.memoryReadOnly(any(), any())).thenReturn(true);
        assertThat(text(call(tool))).startsWith("saved=false status=not_allowed\n").contains("기억을 읽기만 한다");

        ProactiveCheck seed = mock(ProactiveCheck.class);
        when(seed.trigger()).thenReturn(CheckTrigger.PROFILE_SEED);
        when(checks.checkOf(any())).thenReturn(Optional.of(seed));
        assertThat(text(call(tool))).startsWith("saved=false status=not_allowed\n기억 정리는");

        when(callers.resolve(any(), any(), any())).thenThrow(new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "bad"));
        assertThat(text(call(tool))).startsWith("saved=false status=not_allowed\n");
        assertThat(text(call("knowledge_archive"))).as("저장 도구가 아니면 그대로다").doesNotContain("saved=");
    }


    private static String text(JsonNode answer) {
        return answer.at("/result/content/0/text").asString();
    }


    private JsonNode call(String name) {
        ObjectNode arguments = json.createObjectNode();
        if ("memory_set_kinds".equals(name)) {
            arguments.put("memory_id", 3).putArray("kinds");
        } else {
            arguments.put("title", "제목").put("content", "본문");
        }
        if ("knowledge_write".equals(name)) {
            arguments.put("document_key", "note");
        }
        arguments.putObject(McpCallContext.FIELD).put("sig", "signed");
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", name).set("arguments", arguments);
        return json.valueToTree(controller.handle(null, null, new McpPrincipal(1L, "profile", "hash"), request).getBody());
    }
}
