package com.bifos.assistant.mcp.tool.suggestion.application.service;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.suggestion.application.dto.TaskSuggestionCheckArguments;
import com.bifos.assistant.mcp.tool.suggestion.application.dto.TaskSuggestionCheckReply;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.suggest.application.TaskSuggestReceiver;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 비서 제안 실행의 비서가 마지막 답을 쓰기 전에 카드 초안을 보내 받지 못할 칸과 까닭을 듣는 도구다
 * (docs/features/agent/task-catalog/design.md 의 「받지 못한 제안의 까닭 알리기」).
 *
 * <p>카드를 저장하지 않는다. 카드를 받는 길은 마지막 답의 블록 하나다(ADR-20261208 / task-suggestions). 되풀이해 부르는 횟수는 살펴보기의 도구 호출 상한이 막는다.
 */
@Component
@RequiredArgsConstructor
public class McpTaskSuggestionCheckTool implements McpTool<TaskSuggestionCheckArguments> {
    private static final ToolFailureText NOT_SUGGESTING = ToolFailureText.alternative("맡길 일 제안을 고르는 실행이 아니라 검사할 수 없다.",
        "이 도구를 다시 부르지 않고 하던 일을 한다");

    private final ProactiveCheckGuard checkGuard;
    private final TaskSuggestReceiver receiver;


    @Override
    public McpToolName name() {
        return McpToolName.TASK_SUGGESTION_CHECK;
    }


    @Override
    public int order() {
        return 395;
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<TaskSuggestionCheckArguments> arguments() {
        return TaskSuggestionCheckArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, TaskSuggestionCheckArguments given) {
        return checkGuard.checkOf(caller.originExecution())
            .flatMap(check -> receiver.review(check, given.cards().toString()))
            .map(review -> McpToolResult.json(TaskSuggestionCheckReply.of(review.problems())))
            .orElseGet(() -> McpToolResult.failed(NOT_SUGGESTING));
    }
}
