package com.bifos.assistant.mcp.tool.delegate.application.service;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentStatusArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkList;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkState;
import com.bifos.assistant.mcp.tool.delegate.application.port.WaitingCards;
import com.bifos.assistant.mcp.tool.delegate.application.support.SingleDelegations;
import com.bifos.assistant.mcp.tool.delegate.application.support.WorkLookupFailure;
import com.bifos.assistant.mcp.tool.delegate.application.support.WorkStates;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 맡긴 일의 상태를 읽는 도구 {@code agent_status} 다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 *
 * <p>일 번호로 읽기는 일을 만드는 실행만 한다. 하위 작업 안의 에이전트가 같은 대화의 다른 일을 읽지 못하게 한다.
 */
@Component
@RequiredArgsConstructor
public class McpAgentStatusTool implements McpTool<AgentStatusArguments> {
    /** 끝난 줄의 결과를 보이는 앞부분 길이다. 전체 결과는 결과 답이 받는다. */
    private static final int STATUS_RESULT_CHARS = 500;

    private final SingleDelegations singles;
    private final WorkStates states;
    private final WorkDelegations works;
    private final WorkViews views;
    private final WaitingCards cards;
    private final BrowserTurnRequests browserTurns;
    private final LiveProperties<DelegationProperties> properties;


    @Override
    public McpToolName name() {
        return McpToolName.AGENT_STATUS;
    }


    @Override
    public int order() {
        return 33;
    }


    @Override
    public String lead() {
        return "Check the status of delegated work and its agent executions.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<AgentStatusArguments> arguments() {
        return AgentStatusArguments.class;
    }


    @Override
    public ToolVariant variant() {
        return ToolVariant.builder().fills(ToolVariant.fill("statusWaitMax", properties.current().statusWaitMax().toSeconds())).build();
    }


    /** 실행 하나, 일 하나, 또는 이 대화에서 마무리하지 않은 일 목록의 상태를 준다. */
    @Override
    public McpToolResult call(McpCaller caller, AgentStatusArguments arguments) {
        if (arguments.executionId() != null) {
            return singles.status(caller, arguments.executionId(), arguments.waitFor());
        }
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK) {
            return WorkLookupFailure.notAllowed();
        }
        if (arguments.workId() == null) {
            return McpToolResult.json(openIn(caller.user().id(), origin.conversationId()));
        }
        return views.work(caller.user().id(), origin.conversationId(), arguments.workId(), STATUS_RESULT_CHARS)
            .map(lines -> McpToolResult.json(new WorkState(arguments.workId(), states.subtasks(lines), null, null, holder(caller.user().id(), lines.stream()))))
            .orElseGet(WorkLookupFailure::notFound);
    }


    /** 이 대화에 남은 일과 사용자를 기다리는 카드다. 브라우저 차례를 기다리는 하위 작업이 있으면 지금 쓰는 일도 준다. */
    private WorkList openIn(Long userId, Long conversationId) {
        List<List<WorkLine>> open = views.open(userId, conversationId);
        return new WorkList(open.stream().map(lines -> new WorkState(lines.getFirst().workId(), states.subtasks(lines), null, null, null)).toList(),
            cards.open(userId, conversationId), holder(userId, open.stream().flatMap(List::stream)));
    }


    /** 브라우저 차례를 기다리는 줄이 있으면 지금 브라우저를 쓰는 일이다. */
    private BrowserHolder holder(Long userId, Stream<WorkLine> lines) {
        return lines.filter(line -> line.status() == SubtaskStatus.BROWSER_WAIT).findFirst()
            .flatMap(line -> browserTurns.holder(userId, BrowserTurnKeys.subtask(line.subtaskId()))).orElse(null);
    }
}
