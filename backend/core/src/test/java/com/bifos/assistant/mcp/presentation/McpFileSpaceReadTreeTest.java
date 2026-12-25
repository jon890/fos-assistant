package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.mcp.tool.file.application.McpFileSpacePut;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceRead;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import ch.qos.logback.classic.Level;
import com.bifos.assistant.testsupport.LogCapture;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ApiException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.McpApprovalResumeTool;
import com.bifos.assistant.mcp.application.McpCallerResolver;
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
import com.bifos.assistant.mcp.tool.taskknowledge.application.McpTaskKnowledgeRead;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeWrites;
import com.bifos.assistant.mcp.userprofile.application.McpUserProfileTools;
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
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import org.springframework.boot.info.BuildProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code file_space_read} 를 받는 트리를 확인한다(file-space-read 설계의 「쓸 수 있는 실행」, 스펙 DECISION17). 먼저 살펴보기 트리는 쓰기 도구를
 * 허용하지 않아도 읽기 도구로 넘기고, 비서 제안과 일반 기억 정리도 받고, 권한 밖 기억을 읽는 실행만 격리한다.
 */
class McpFileSpaceReadTreeTest {
    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private final JsonMapper json = JsonMapper.builder().build();
    private final McpCallerResolver callers = mock(McpCallerResolver.class);
    private final McpToolService tools = mock(McpToolService.class);
    private final ProactiveCheckGuard checks = mock(ProactiveCheckGuard.class);
    private final McpFileSpaceRead fileSpace = mock(McpFileSpaceRead.class);
    private final McpFileSpacePut fileSpacePut = mock(McpFileSpacePut.class);
    private final ProactiveCheck check = mock(ProactiveCheck.class);
    private final AgentExecution origin = mock(AgentExecution.class);
    private final McpArtifactCalls artifacts = mock(McpArtifactCalls.class);
    private final McpPaymentCalls payments = mock(McpPaymentCalls.class);
    private final McpMemoryRemember remember = mock(McpMemoryRemember.class);
    private McpController controller;


    @BeforeEach
    void setUp() {
        TestToolCatalogs.answerRules(tools);
        controller = new McpController(tools, mock(DelegatedAsks.class), mock(McpTaskKnowledgeRead.class), mock(McpTaskKnowledgeWrites.class),
            artifacts, callers, mock(McpMediaObservationTools.class),
            mock(McpContentDraftTools.class), mock(McpContentDraftSnapshots.class), mock(McpApprovalResumeTool.class),
            mock(McpTaskCalls.class), mock(McpFollowUpTools.class), mock(McpMemoryForgetTool.class), mock(McpUserProfileTools.class),
            remember, mock(McpKnowledgeCalls.class), mock(McpBrowserTabCalls.class),
            mock(McpWorkCalls.class), mock(McpAskCalls.class), payments, TestToolCatalogs.registry(fileSpace, fileSpacePut), checks, mock(PurchaseCandidates.class), mock(PurchaseRequests.class), mock(BuildProperties.class), mock(McpToolListSessions.class), json);
        when(origin.id()).thenReturn(31L);
        when(callers.resolve(any(), any(), any())).thenReturn(new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1")));
        when(checks.checkOf(any())).thenReturn(Optional.of(check));
        when(tools.notAllowedInCheck()).thenReturn(result("살펴보기 막힘"));
        when(tools.notAllowedInOrganize()).thenReturn(result("정리 막힘"));
        when(fileSpace.read(any(), any())).thenReturn(new McpToolResult("읽음", false));
    }


    @Test
    @DisplayName("쓰기를 허용하지 않은 먼저 살펴보기 트리에서도 file_space_read 는 도구로 넘어간다")
    void checkTreeReads() {
        when(check.trigger()).thenReturn(CheckTrigger.MANUAL);

        assertThat(text(call())).isEqualTo("읽음");
        verify(tools, never()).notAllowedInCheck();
    }


    @Test
    @DisplayName("비서 제안 트리도 file_space_read 를 받는다")
    void suggestTreeReads() {
        when(check.trigger()).thenReturn(CheckTrigger.TASK_SUGGEST);

        assertThat(text(call())).isEqualTo("읽음");
        verify(fileSpace).read(any(), any());
    }


    @Test
    @DisplayName("권한 밖 기억을 읽는 정리 및 프로필 처음 나누기 트리는 file_space_read 를 거절한다")
    void organizeTreesRefuse() {
        when(check.trigger()).thenReturn(CheckTrigger.MEMORY_ORGANIZE);
        when(check.organizesMemory()).thenReturn(true);
        assertThat(text(call())).isEqualTo("정리 막힘");
        when(check.trigger()).thenReturn(CheckTrigger.PROFILE_SEED);
        when(check.organizesMemory()).thenReturn(false);
        assertThat(text(call())).isEqualTo("정리 막힘");
        verify(fileSpace, never()).read(any(), any());
    }


    @Test
    @DisplayName("기본 비서가 읽을 수 있는 영역만 정리하는 실행은 file_space_read 를 받는다")
    void ordinaryOrganizeTreeReads() {
        when(check.trigger()).thenReturn(CheckTrigger.MEMORY_ORGANIZE);
        when(check.organizesMemory()).thenReturn(true);
        when(check.organizesAllAreas()).thenReturn(true);

        assertThat(text(call())).isEqualTo("읽음");
        verify(fileSpace).read(any(), any());
    }


    @Test
    @DisplayName("전체 영역 정리의 루트만 정리 범위를 받고 맡긴 실행은 자신의 기억 권한을 쓴다")
    void ordinaryOrganizeRootOnlyReceivesOrganizeScope() {
        when(check.trigger()).thenReturn(CheckTrigger.MEMORY_ORGANIZE);
        when(check.organizesMemory()).thenReturn(true);
        when(check.organizesAllAreas()).thenReturn(true);
        when(check.organizeCollections()).thenReturn(Set.of("core", "knowledge"));
        when(origin.treeRootId()).thenReturn(31L);
        when(tools.readMemory(any(), any())).thenReturn(result("기억"));

        call("memory_read", json.createObjectNode().put("id", 1));
        when(origin.treeRootId()).thenReturn(30L);
        call("memory_read", json.createObjectNode().put("id", 1));

        ArgumentCaptor<McpCaller> captured = ArgumentCaptor.forClass(McpCaller.class);
        verify(tools, times(2)).readMemory(captured.capture(), any());
        assertThat(captured.getAllValues().getFirst().organizeCollections()).containsExactlyInAnyOrder("core", "knowledge");
        assertThat(captured.getAllValues().getLast().organizing()).isFalse();
    }


    @Test
    @DisplayName("살펴보기의 file_space_put 은 그 점검 대화의 실행만 받고, 대화가 없거나 다른 대화면 거절한다")
    void putsOnlyFromCheckConversation() {
        when(check.trigger()).thenReturn(CheckTrigger.MANUAL);
        when(fileSpacePut.put(any(), any())).thenReturn(new McpToolResult("넣음", false));
        ObjectNode arguments = json.createObjectNode().put("path", "/workspace/a.csv");
        when(check.conversationId()).thenReturn(null);
        when(origin.conversationId()).thenReturn(null);

        assertThat(text(call(McpFileSpacePut.PUT, arguments.deepCopy()))).isEqualTo("살펴보기 막힘");
        when(check.conversationId()).thenReturn(5L);
        when(origin.conversationId()).thenReturn(6L);
        assertThat(text(call(McpFileSpacePut.PUT, arguments.deepCopy()))).isEqualTo("살펴보기 막힘");
        verify(fileSpacePut, never()).put(any(), any());
        when(origin.conversationId()).thenReturn(5L);
        assertThat(text(call(McpFileSpacePut.PUT, arguments.deepCopy()))).isEqualTo("넣음");
    }


    private static Map<String, Object> result(String text) {
        return Map.of("isError", false, "content", List.of(Map.of("type", "text", "text", text)));
    }


    private static String text(JsonNode response) {
        return response.path("result").path("content").path(0).path("text").stringValue();
    }


    private JsonNode call() {
        ObjectNode arguments = json.createObjectNode().put("link", "/files?item=1");
        return call(McpFileSpaceRead.NAME, arguments);
    }


    private JsonNode call(String tool, ObjectNode arguments) {
        arguments.putObject(McpCallContext.FIELD).put("sig", "signed");
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        return json.valueToTree(controller.handle(null, null, new McpPrincipal(1L, "profile", "hash"), request).getBody());
    }


    @Test
    @DisplayName("읽기 중 예상 밖 예외는 원문을 숨기고 한 번만 다시 읽게 한다")
    void retriesReadOnce() {
        when(check.trigger()).thenReturn(CheckTrigger.MANUAL);
        var cause = new IllegalArgumentException("inner-secret", new IllegalStateException("root-secret"));
        when(fileSpace.read(any(), any())).thenThrow(new RuntimeException("private-data", cause));

        try (var logs = LogCapture.of(McpCallLog.class)) {
            assertThat(text(call())).contains("server_error", "remaining_attempts", "retry_after_seconds").doesNotContain("private-data");
            assertThat(logs.messages(Level.ERROR)).singleElement().asString()
                .contains("file_space_read", "kind=RuntimeException", "causes=IllegalArgumentException>IllegalStateException", "McpController.dispatch")
                .doesNotContain("private-data", "inner-secret", "root-secret");
        }
        assertThat(text(call())).contains("retry_exhausted").doesNotContain("private-data");
    }


    @Test
    @DisplayName("권한 오류에는 같은 요청의 재시도와 예외 원문을 주지 않는다")
    void doesNotRetryDeniedRead() {
        when(check.trigger()).thenReturn(CheckTrigger.MANUAL);
        when(fileSpace.read(any(), any())).thenThrow(new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "private-data"));

        when(tools.invalidContext()).thenCallRealMethod();
        assertThat(text(call())).contains("호출 맥락을 확인할 수 없습니다").doesNotContain("private-data", "다음 방법");
        verify(tools).invalidContext();
    }


    @Test
    @DisplayName("기억 쓰기와 결제 화면 넘기기, 결과물 저장 중 예외가 나면 재시도 횟수는 0이다")
    void neverRepeatsUncertainWrites() {
        when(checks.checkOf(any())).thenReturn(Optional.empty());
        when(artifacts.writeArtifact(any(), any(), any())).thenThrow(new IllegalStateException("private-data"));
        when(payments.handoff(any(), any(), any())).thenThrow(new IllegalStateException("private-data"));
        when(remember.remember(any(), any(), any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("private-data"));

        for (var response : List.of(call("artifact_write", json.createObjectNode()),
            call("browser_handoff", json.createObjectNode().put("type", "payment")),
            call("memory_remember", json.createObjectNode().put("title", "제목").put("content", "내용")))) {
            assertThat(text(response)).contains("server_error", "\"remaining_attempts\":0", "message").doesNotContain("private-data", "다음 방법");
        }
    }
}
