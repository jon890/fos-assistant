package com.bifos.assistant.mcp.tool.conversation.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.chat.search.application.PastConversationReader;
import com.bifos.assistant.chat.search.application.PastConversationSearch;
import com.bifos.assistant.chat.search.application.dto.PastLineView;
import com.bifos.assistant.chat.search.application.dto.PastSearchQuery;
import com.bifos.assistant.chat.search.application.dto.PastSearchResult;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationFailure;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationReadArguments;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationReadResult;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationSearchArguments;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationSearchResult;
import com.bifos.assistant.mcp.tool.conversation.application.port.UserTaskRuns;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 비서가 요청자의 지난 대화를 찾아 읽는 MCP 도구 둘이다(docs/features/chat/conversation-search/design.md).
 *
 * <p>누구의 대화인지는 서명된 실행의 사용자로만 정한다. 사용자가 시작한 turn 과 사용자가 등록한 예약 작업의 루트에서 부른 호출만 받고 나머지는 모두 거절한다. 옛
 * 답에는 메일이나 웹의 글이 섞여 있을 수 있어 결과를 바깥 글로 감싼다. 두 도구는 출처 판정의 내부 도구가 아니다. 로그에는 검색어, 본문, 메시지 번호를 남기지 않는다.
 */
@Slf4j
@McpToolBean
@RequiredArgsConstructor
public class McpConversationTools {
    public static final Set<McpToolName> NAMES = Set.of(McpToolName.CONVERSATION_SEARCH, McpToolName.CONVERSATION_READ);
    /** 실행 하나가 도구마다 부를 수 있는 횟수다. */
    static final int CALLS_PER_RUN = 10;
    static final String NOT_ALLOWED = "이 도구는 사용자가 시작한 대화와 사용자가 등록한 예약 작업에서만 쓴다. 이 실행에서는 지난 대화를 읽지 못한다.";
    static final String LIMIT = "이번 답에서 지난 대화를 볼 수 있는 횟수를 다 썼다.";
    /** 없는 번호, 남의 번호, 지운 대화의 번호가 모두 이 글이다. */
    static final String NOT_FOUND = "그 번호의 지난 대화를 찾지 못했다. 읽었다고 말하지 않는다.";
    private static final ToolFailureText SEARCH_RESTART = ToolFailureText.alternative(
        "이어 볼 자리가 이 질문이나 기간의 것이 아닙니다.", "cursor 없이 다시 찾는다");
    /**
     * 찾은 결과마다 바깥 글 표시 뒤에 붙이는 늘 같은 안내다. 도구가 많은 비서는 도구 설명의 첫 문장만 보고 부르므로, 결과를 읽을 때 지킬 것은 결과와 함께 준다
     * (docs/features/chat/conversation-search/design.md 의 「모델에 주는 안내」).
     */
    static final String READING_GUIDE = """
            이 결과를 쓰는 법:
            - 서로 다른 곳이나 물건이 여럿 맞는데 물음에 고를 특징(지역, 가격, 쓰임)이 없으면 하나를 먼저 답하지 않는다. 가장 최근이라는 것은 고를 특징이 아니다. 셋까지 날짜와 함께 나란히 보이고 어느 것을 말하는지 묻는다. 같은 일을 뒤에 고친 이야기면 최근 것으로 답하고 달라진 점을 말한다.
            - 찾던 이야기가 없으면 글에 다른 말로 적혔을 수 있으니, 아직 찾지 않은 비슷한 말을 query 에 여럿 함께 넣어 다시 찾는다(병원이면 의원 클리닉 진료).
            - 그래도 없으면 지어내지 않고, searchedFrom 의 날짜부터의 대화를 찾아봤다고 말한 뒤 단서를 하나 묻는다. 이 도구로 찾지 않은 낱말을 찾아봤다고 말하지 않는다.
            - 발췌만 보고 단정하지 않는다. 답이 되는 줄을 conversation_read 로 읽고 답한다.""";

    private final RunRetryBudget retries = new RunRetryBudget();
    private final Map<Long, Map<McpToolName, Integer>> calls = RunRetryBudget.trackedRuns();
    private final PastConversationSearch search;
    private final PastConversationReader reader;
    private final UserTaskRuns userTasks;


    /** @throws McpArgumentsRejected 이어 볼 자리가 이 질문의 것이 아닐 때. 처음부터 다시 찾게 한다 */
    @McpToolMethod(name = McpToolName.CONVERSATION_SEARCH, order = 400, lead = "Search the user's own past conversations by words or dates.",
        rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK})
    public McpToolResult search(McpCaller caller, ConversationSearchArguments arguments) {
        PastSearchQuery query = new PastSearchQuery(arguments.query(), arguments.from(), arguments.to(), arguments.cursor());
        try {
            query.place();
            return guarded(caller, McpToolName.CONVERSATION_SEARCH, () -> found(caller, query));
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.VALIDATION_FAILED) {
                throw ex;
            }
            throw new McpArgumentsRejected(SEARCH_RESTART, "search_restart");
        }
    }


    @McpToolMethod(name = McpToolName.CONVERSATION_READ, order = 410, lead = "Read one past message with the lines around it.",
        rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK})
    public McpToolResult read(McpCaller caller, ConversationReadArguments arguments) {
        return guarded(caller, McpToolName.CONVERSATION_READ, () -> {
            long startedAt = System.nanoTime();
            Optional<List<PastLineView>> lines = reader.read(caller.user().id(), caller.originExecution(), arguments.message());
            log.info("past conversation read executionId={} lines={} elapsedMs={}", caller.executionId(), lines.map(List::size).orElse(0),
                (System.nanoTime() - startedAt) / 1_000_000);
            return lines.map(found -> McpToolResult.external(ConversationReadResult.of(found)))
                .orElseGet(() -> McpToolResult.failed(new ConversationFailure(ConversationFailure.Status.NOT_FOUND, NOT_FOUND),
                    ToolFailureText.alternative("not_found", "conversation_search 로 다시 찾아 받은 번호로 부른다")));
        });
    }


    private McpToolResult found(McpCaller caller, PastSearchQuery query) {
        long startedAt = System.nanoTime();
        PastSearchResult result = search.search(caller.user().id(), caller.originExecution(), query);
        log.info("past conversation search executionId={} scanned={} found={} elapsedMs={}", caller.executionId(), result.scanned(),
            result.items().size(), (System.nanoTime() - startedAt) / 1_000_000);
        return McpToolResult.external(ConversationSearchResult.of(result), READING_GUIDE);
    }


    /** 허용한 실행인지와 횟수를 본 뒤 부른다. 데이터베이스 실패를 빈 결과로 바꾸지 않는다. */
    private McpToolResult guarded(McpCaller caller, McpToolName tool, Supplier<McpToolResult> action) {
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
     * 허용 목록이다. 실행 트리의 루트에서 부른 호출이면서(작업 보드 도구 {@code McpWorkTreeTools} 와 같은 기준) 사용자가 시작한 turn 이거나 사용자가 등록한 예약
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
