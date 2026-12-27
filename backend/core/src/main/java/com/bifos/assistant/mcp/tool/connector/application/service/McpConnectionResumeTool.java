package com.bifos.assistant.mcp.tool.connector.application.service;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectionResumeArguments;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectionResumeReply;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectionResumeStatus;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectionResumes;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 연결 준비를 기다리는 동안 온 글이 앞서 부탁한 일을 이어 달라는 뜻일 때 비서가 부르는 도구다
 * (docs/features/connectors/chat-service-connection/design.md 의 「준비를 기다렸다가 이어 가기」).
 *
 * <p>이어 달라는 뜻인지는 비서가 정하고, 서버는 그 답으로 기다림을 다시 걸지만 고른다.
 */
@Component
@RequiredArgsConstructor
public class McpConnectionResumeTool implements McpTool<ConnectionResumeArguments> {
    private final ConnectionResumes resumes;


    @Override
    public McpToolName name() {
        return McpToolName.CONNECTION_RESUME;
    }


    @Override
    public int order() {
        return 272;
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY);
    }


    @Override
    public Class<ConnectionResumeArguments> arguments() {
        return ConnectionResumeArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, ConnectionResumeArguments given) {
        ConnectionResumeStatus status = resumes.decide(caller.executionId(), given.connectorId(), given.resume());
        return switch (status) {
            case WILL_RESUME -> done(status, "이 답이 끝난 뒤 준비가 끝나면 서버가 그 일을 한 번 이어 간다. 이번 답에서는 그 일을 시작하지 않고, 준비되면 이어서 하겠다고만 알린다. 다시 말해 달라고 하지 않는다.");
            case WILL_RESUME_AFTER_CHECK -> done(status, "연결 확인이 실패해 기다리기만 해서는 쓸 수 없다. 사용자가 외부 서비스 연결에서 다시 확인해 쓸 수 있게 되면 서버가 그 일을 한 번 이어 간다. "
                + "이번 답에서는 그 일을 시작하지 않고, 다시 확인해 달라고 알리며 그러면 이어서 하겠다고 한다.");
            case WILL_NOT_RESUME -> done(status, "준비가 끝나도 그 일을 이어 가지 않는다.");
            case PREPARATION_FAILED -> failed(status, ToolFailureText.askUser("그 서비스는 준비를 마치지 못했거나 연결이 끊겨 기다려도 쓸 수 없다. 외부 서비스 연결에서 다시 확인해야 한다."));
            case NOT_WAITING -> failed(status, ToolFailureText.alternative("이번 답이 준비 중이라고 안내받은 서비스가 아니다. 저절로 이어 가지 않는다.",
                "알림에 쓸 수 있다고 적힌 서비스면 이번 답에서 바로 하고, 아니면 connector_list 로 상태를 본다"));
        };
    }


    private static McpToolResult done(ConnectionResumeStatus status, String guide) {
        return McpToolResult.json(new ConnectionResumeReply(status, guide));
    }


    private static McpToolResult failed(ConnectionResumeStatus status, ToolFailureText failure) {
        return McpToolResult.failed(new ConnectionResumeReply(status, failure.text().lines().findFirst().orElseThrow()), failure);
    }
}
