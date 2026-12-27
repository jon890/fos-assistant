package com.bifos.assistant.mcp.tool.artifact.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.testsupport.LogCapture;
import ch.qos.logback.classic.Level;
import com.bifos.assistant.chat.artifact.application.ArtifactWriteService;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteRequest;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactWriteResult;
import com.bifos.assistant.chat.artifact.domain.ArtifactSourceRejectedException;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.artifact.application.dto.ArtifactWriteArguments;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 결과물 쓰기의 거절과 실패가 고칠 방법을 알리고 주소와 예외 원문을 남기지 않는지 본다. */
class McpArtifactToolTest {
    private static final UUID CONVERSATION = UUID.fromString("0f0e0d0c-0b0a-4908-8706-050403020100");
    private static final String SOURCE = "https://private.example/secret.png?token=secret";
    private final CurrentUser user = new CurrentUser(7L, "user@example.com", "사용자", 1L, UserRole.MEMBER);
    private final ArtifactWriteService artifacts = mock(ArtifactWriteService.class);
    private final AgentExecution origin = mock(AgentExecution.class);
    private final McpArtifactTool tool = new McpArtifactTool(artifacts, mock(ConversationAccess.class));
    private McpCaller caller;


    @BeforeEach
    void setUp() {
        when(origin.id()).thenReturn(42L);
        when(origin.conversationId()).thenReturn(null);
        when(origin.agentId()).thenReturn(7L);
        caller = new McpCaller(user, origin, new McpCallContext("fos-root", "fos-root", "call_1"));
    }


    @Test
    @DisplayName("모르는 칸은 버리고 고른 대화에 부른 에이전트의 파일로 쓰며 경로와 크기만 돌려준다")
    void writesAndIgnoresUnknownField() {
        when(artifacts.write(any(), any(), any())).thenReturn(new ArtifactWriteResult("a.png", 3));

        McpToolResult result = tool.call(caller, arguments(image().put("base64", "x")));

        assertThat(result).isEqualTo(new McpToolResult("{\"path\":\"a.png\",\"byteSize\":3}", false));
        verify(artifacts).write(eq(user), eq(7L), eq(new ArtifactWriteRequest(CONVERSATION, "a.png", null, SOURCE, null, null)));
    }


    @Test
    @DisplayName("틀린 칸이 여럿이면 본문 방식, 대화, 주소의 차례로 하나만 알린다")
    void reportsFirstProblemInOrder() {
        ObjectNode wrong = json().put("path", "a.html").put("source_url", "http://private.example/a").put("content", "x");
        assertReason(wrong.deepCopy().put("conversation_id", "1"), "both_body");
        wrong.remove("content");
        assertReason(wrong.deepCopy().put("conversation_id", "1"), "bad_conversation");
        assertReason(wrong.deepCopy(), "missing_conversation");
        assertReason(wrong.deepCopy().put("conversation_id", CONVERSATION.toString()), "unreadable_source");
        assertReason(wrong.deepCopy().put("conversation_id", CONVERSATION.toString()).put("source_url", SOURCE), "not_image");
    }


    @Test
    @DisplayName("주소가 거절되면 고칠 방법을 알리고, 결과와 로그에 그 주소를 남기지 않는다")
    void explainsHowToCorrectSourceUrlWithoutExposingIt() {
        for (String reason : List.of("scheme", "allowed_host")) {
            doThrow(new ArtifactSourceRejectedException(reason)).when(artifacts).write(any(), any(), any());
            try (var logs = LogCapture.of(McpArtifactTool.class)) {
                McpToolResult result = tool.call(caller, arguments(image()));

                assertThat(result.error()).isTrue();
                assertThat(result.text()).contains("source_url", "글자 그대로")
                    .contains(reason.equals("allowed_host") ? "호스트가 허용되지 않았습니다" : "주소 형식이 올바르지 않습니다")
                    .doesNotContain("private.example", "secret.png", "token=secret");
                assertThat(logs.messages(Level.WARN)).containsExactly(
                    "artifact source rejected userId=7 executionId=42 errorCode=VALIDATION_FAILED reason=" + reason);
            }
        }
        doThrow(new ApiException(ErrorCode.VALIDATION_FAILED, "artifact source URL is invalid")).when(artifacts).write(any(), any(), any());
        assertReason(image(), "bad_url");
    }


    @Test
    @DisplayName("저장이 실패하면 정해 둔 오류 문구와 코드만 로그에 남고 모르는 문구는 남지 않는다")
    void logsOnlyFixedFailureText() {
        when(artifacts.write(any(), any(), any()))
            .thenThrow(new ApiException(ErrorCode.INTERNAL_ERROR, "artifact source download timed out", new IllegalStateException("private=value")))
            .thenThrow(new ApiException(ErrorCode.INTERNAL_ERROR, "private=value"))
            .thenThrow(new IllegalStateException("private=value"));

        try (var logs = LogCapture.of(McpArtifactTool.class)) {
            for (int i = 0; i < 3; i++) {
                assertThat(tool.call(caller, arguments(image())).error()).isTrue();
            }
            String common = "artifact write failed userId=7 executionId=42 exceptionClass=";
            assertThat(logs.messages(Level.WARN)).containsExactly(
                common + "ApiException errorCode=INTERNAL_ERROR reason=artifact source download timed out",
                common + "ApiException errorCode=INTERNAL_ERROR reason=artifact write failed",
                common + "IllegalStateException errorCode=INTERNAL_ERROR reason=unexpected artifact write failure");
        }
    }


    private void assertReason(ObjectNode body, String reason) {
        assertThatThrownBy(() -> tool.call(caller, arguments(body))).as(body.toString())
            .isInstanceOfSatisfying(McpArgumentsRejected.class, rejected -> assertThat(rejected.reason()).isEqualTo(reason));
    }


    private static ArtifactWriteArguments arguments(ObjectNode body) {
        return new ArtifactWriteArguments(body);
    }


    private static ObjectNode image() {
        return json().put("conversation_id", CONVERSATION.toString()).put("path", "a.png").put("source_url", SOURCE);
    }


    private static ObjectNode json() {
        return JsonMapper.shared().createObjectNode();
    }
}
