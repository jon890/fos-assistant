package com.bifos.assistant.mcp.tool.conversation.application.service;

import com.bifos.assistant.mcp.tool.conversation.application.support.PastConversationCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.chat.search.application.PastConversationReader;
import com.bifos.assistant.chat.search.application.dto.PastLineView;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationFailure;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationReadArguments;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationReadResult;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import org.springframework.stereotype.Component;

/** 지난 대화의 메시지 하나를 앞뒤 줄과 함께 읽는 도구다. 부를 수 있는 실행은 {@link PastConversationCalls} 가 정한다. 로그에는 본문과 메시지 번호를 남기지 않는다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpConversationReadTool implements McpTool<ConversationReadArguments> {
    /** 없는 번호, 남의 번호, 지운 대화의 번호가 모두 이 글이다. */
    static final String NOT_FOUND = "그 번호의 지난 대화를 찾지 못했다. 읽었다고 말하지 않는다.";

    private final PastConversationReader reader;
    private final PastConversationCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.CONVERSATION_READ;
    }


    @Override
    public int order() {
        return 410;
    }


    @Override
    public String lead() {
        return "Read one past message with the lines around it.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK);
    }


    @Override
    public Class<ConversationReadArguments> arguments() {
        return ConversationReadArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, ConversationReadArguments arguments) {
        return calls.guarded(caller, McpToolName.CONVERSATION_READ, () -> {
            long startedAt = System.nanoTime();
            Optional<List<PastLineView>> lines = reader.read(caller.user().id(), caller.originExecution(), arguments.message());
            log.info("past conversation read executionId={} lines={} elapsedMs={}", caller.executionId(), lines.map(List::size).orElse(0),
                (System.nanoTime() - startedAt) / 1_000_000);
            return lines.map(found -> McpToolResult.external(ConversationReadResult.of(found)))
                .orElseGet(() -> McpToolResult.failed(new ConversationFailure(ConversationFailure.Status.NOT_FOUND, NOT_FOUND),
                    ToolFailureText.alternative("not_found", "conversation_search 로 다시 찾아 받은 번호로 부른다")));
        });
    }
}
