package com.bifos.assistant.mcp.tool.conversation.application.service;

import com.bifos.assistant.mcp.tool.conversation.application.support.PastConversationCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.chat.search.application.PastConversationSearch;
import com.bifos.assistant.chat.search.application.dto.PastSearchQuery;
import com.bifos.assistant.chat.search.application.dto.PastSearchResult;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationSearchArguments;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationSearchResult;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import org.springframework.stereotype.Component;

/** 요청자의 지난 대화를 찾는 도구다. 부를 수 있는 실행은 {@link PastConversationCalls} 가 정한다. 로그에는 검색어를 남기지 않는다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpConversationSearchTool implements McpTool<ConversationSearchArguments> {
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

    private final PastConversationSearch search;
    private final PastConversationCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.CONVERSATION_SEARCH;
    }


    @Override
    public int order() {
        return 400;
    }


    @Override
    public String lead() {
        return "Search the user's own past conversations by words or dates.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK);
    }


    @Override
    public Class<ConversationSearchArguments> arguments() {
        return ConversationSearchArguments.class;
    }


    /** @throws McpArgumentsRejected 이어 볼 자리가 이 질문의 것이 아닐 때. 처음부터 다시 찾게 한다 */
    @Override
    public McpToolResult call(McpCaller caller, ConversationSearchArguments arguments) {
        PastSearchQuery query = new PastSearchQuery(arguments.query(), arguments.from(), arguments.to(), arguments.cursor());
        try {
            query.place();
            return calls.guarded(caller, McpToolName.CONVERSATION_SEARCH, () -> found(caller, query));
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.VALIDATION_FAILED) {
                throw ex;
            }
            throw new McpArgumentsRejected(SEARCH_RESTART, "search_restart");
        }
    }


    private McpToolResult found(McpCaller caller, PastSearchQuery query) {
        long startedAt = System.nanoTime();
        PastSearchResult result = search.search(caller.user().id(), caller.originExecution(), query);
        log.info("past conversation search executionId={} scanned={} found={} elapsedMs={}", caller.executionId(), result.scanned(),
            result.items().size(), (System.nanoTime() - startedAt) / 1_000_000);
        return McpToolResult.external(ConversationSearchResult.of(result), READING_GUIDE);
    }
}
