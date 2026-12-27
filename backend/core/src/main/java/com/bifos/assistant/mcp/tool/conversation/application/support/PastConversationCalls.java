package com.bifos.assistant.mcp.tool.conversation.application.support;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationFailure;
import com.bifos.assistant.mcp.tool.conversation.application.port.UserTaskRuns;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 지난 대화를 찾고 읽는 두 도구가 함께 쓰는 권한 확인과 횟수, 답이다(docs/features/chat/conversation-search/design.md).
 *
 * <p>누구의 대화인지는 서명된 실행의 사용자로만 정한다. 사용자가 시작한 turn 과 사용자가 등록한 예약 작업의 루트에서 부른 호출만 받고 나머지는 모두 거절한다. 옛
 * 답에는 메일이나 웹의 글이 섞여 있을 수 있어 결과를 바깥 글로 감싼다. 두 도구는 출처 판정의 내부 도구가 아니다. 로그에는 검색어, 본문, 메시지 번호를 남기지 않는다.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class PastConversationCalls {
    /** 실행 하나가 도구마다 부를 수 있는 횟수다. */
    static final int CALLS_PER_RUN = 10;
    static final String NOT_ALLOWED = "이 도구는 사용자가 시작한 대화와 사용자가 등록한 예약 작업에서만 쓴다. 이 실행에서는 지난 대화를 읽지 못한다.";
    static final String LIMIT = "이번 답에서 지난 대화를 볼 수 있는 횟수를 다 썼다.";

    private final RunRetryBudget retries = new RunRetryBudget();
    private final Map<Long, Map<McpToolName, Integer>> calls = RunRetryBudget.trackedRuns();
    private final UserTaskRuns userTasks;


    /** 허용한 실행인지와 횟수를 본 뒤 부른다. 데이터베이스 실패를 빈 결과로 바꾸지 않는다. */
    public McpToolResult guarded(McpCaller caller, McpToolName tool, Supplier<McpToolResult> action) {
        if (!allowed(caller)) {
            return McpToolResult.failed(new ConversationFailure(ConversationFailure.Status.NOT_ALLOWED, NOT_ALLOWED),
                ToolFailureText.alternative(NOT_ALLOWED, "지난 대화의 내용이 필요하면 무엇이 필요한지 결과 글에 적는다"));
        }
        if (!take(caller.executionId(), tool)) {
            return McpToolResult.failed(new ConversationFailure(ConversationFailure.Status.LIMIT, LIMIT),
                ToolFailureText.alternative("limit", "지금까지 찾은 것으로 답하거나, 어느 때쯤인지나 다른 단서를 사용자에게 하나 묻는다"));
        }
        try {
            return action.get();
        } catch (RuntimeException ex) {
            log.warn("past conversation tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            if (RetryFailure.temporary(ex)) {
                return RetryFailure.server(retries, caller, tool);
            }
            throw ex;
        }
    }


    private boolean take(Long executionId, McpToolName tool) {
        synchronized (calls) {
            return calls.computeIfAbsent(executionId, id -> new HashMap<>()).merge(tool, 1, Integer::sum) <= CALLS_PER_RUN;
        }
    }


    /**
     * 허용 목록이다. 실행 트리의 루트에서 부른 호출이면서(작업 보드 도구의 {@code WorkTreeCalls} 와 같은 기준) 사용자가 시작한 turn 이거나 사용자가 등록한 예약
     * 작업이어야 한다. 사용자가 시작한 turn 에만 질문이 이어져 있다. 새 실행 종류는 여기 더하기 전까지 거절된다.
     */
    private boolean allowed(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        return root(caller) && (origin.questionMessageId() != null || userTasks.startedByUserTask(origin.id()));
    }


    private static boolean root(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        return origin.parentExecutionId() == null && origin.delegationKey() == null
            && Objects.equals(caller.context().sessionId(), caller.context().rootSessionId());
    }
}
