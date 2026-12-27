package com.bifos.assistant.mcp.tool.worktree.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeDetail;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeFailure;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeFound;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeLinkText;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeListArguments;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeReadArguments;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeReply;
import com.bifos.assistant.mcp.tool.worktree.application.port.WorkTreeReads;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 비서가 요청자의 작업 보드를 읽는 MCP 도구 둘이다(docs/features/agent/work-tree/design.md 의 「조회 도구(PR1)」, 스펙 REQ4).
 *
 * <p>실행 트리의 루트(대화 turn, 예약 작업 turn, 먼저 살펴보기)에서 부른 호출만 받는다. 링크 읽기가 기본 대화의 답 본문과 결과물을 여는 읽기 경로라, 바깥 글을 읽는
 * 맡은 에이전트가 사용자의 다른 기록을 읽는 길을 만들지 않으려는 것이다(ADR-20261207 / work-tree). 결과는 제목, 결과 한 줄, 링크 글에 외부 서비스의 글이 섞일 수
 * 있어 바깥 글로 감싼다. 두 도구는 출처 판정의 내부 도구가 아니다.
 */
@Slf4j
@McpToolBean
@RequiredArgsConstructor
public class McpWorkTreeTools {
    public static final Set<McpToolName> NAMES = Set.of(McpToolName.WORK_TREE_LIST, McpToolName.WORK_TREE_READ);
    static final String UNAVAILABLE = "작업 보드를 지금 읽지 못했다. 읽었다고 말하지 않고, 아는 만큼만 답하거나 잠시 뒤 다시 묻게 한다.";
    static final String NOT_ROOT = "이 도구는 사용자와 대화하는 비서의 실행에서만 쓴다. 맡은 일을 하는 실행에서는 읽지 못한다.";

    private final RunRetryBudget retries = new RunRetryBudget();
    private final WorkTreeReads reads;


    @McpToolMethod(name = McpToolName.WORK_TREE_LIST, order = 380, lead = "List or search work items on the user work tree board.", rules = McpToolRule.RETRYABLE)
    public McpToolResult list(McpCaller caller, WorkTreeListArguments arguments) {
        return guarded(caller, McpToolName.WORK_TREE_LIST, () -> reads.list(caller.user(), arguments));
    }


    @McpToolMethod(name = McpToolName.WORK_TREE_READ, order = 390, lead = "Read one work tree item with its steps, results, and linked notes.", rules = McpToolRule.RETRYABLE)
    public McpToolResult read(McpCaller caller, WorkTreeReadArguments arguments) {
        return guarded(caller, McpToolName.WORK_TREE_READ, () -> reads.read(caller.user(), arguments));
    }


    /** 루트 실행인지 본 뒤 읽고, 결과를 바깥 글로 감싼다. 예외가 나도 turn 을 막지 않는다. */
    private McpToolResult guarded(McpCaller caller, McpToolName tool, Supplier<WorkTreeReply> action) {
        if (!root(caller)) {
            return failed(new WorkTreeFailure(WorkTreeFailure.Status.NOT_ALLOWED, NOT_ROOT));
        }
        try {
            return switch (action.get()) {
                case WorkTreeFound found -> McpToolResult.external(found);
                case WorkTreeDetail detail -> McpToolResult.external(detail);
                case WorkTreeLinkText text -> McpToolResult.external(text);
                case WorkTreeFailure failure -> failed(failure);
            };
        } catch (RuntimeException ex) {
            log.warn("work tree tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return RetryFailure.temporary(ex) ? RetryFailure.server(retries, caller, tool)
                : failed(new WorkTreeFailure(WorkTreeFailure.Status.UNAVAILABLE, UNAVAILABLE));
        }
    }


    /**
     * 실행 트리의 루트에서 부른 호출인가. 맡긴 실행(부모가 있는 실행, 부모 없이 맡긴 번호만 가진 실행)과 Hermes 하위 에이전트(루트 session 과 다른 session)는
     * 루트가 아니다. 부모 없이 맡긴 번호만 가진 실행은 {@code /에이전트 · 스킬} 로 맡긴 일이다(ReconcileWait 와 같은 기준).
     */
    static boolean root(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        return origin.parentExecutionId() == null && origin.delegationKey() == null
            && Objects.equals(caller.context().sessionId(), caller.context().rootSessionId());
    }


    /** 실패마다 모델이 해 볼 다음 방법을 붙인다(docs/features/agent/tool-fallback/design.md 의 「바꾸는 실패 글」). */
    private static McpToolResult failed(WorkTreeFailure failure) {
        String status = failure.status().wire();
        return McpToolResult.failed(failure, switch (failure.status()) {
            case NOT_ALLOWED -> ToolFailureText.alternative(NOT_ROOT, "필요한 내용을 결과 글에 적어 부모 에이전트가 읽게 한다");
            case INVALID -> ToolFailureText.alternative(status, "from, to 를 오늘까지 31일 안으로 고쳐 다시 부른다");
            case NOT_FOUND -> ToolFailureText.alternative(status, "work_tree_list 로 key 와 day 를 확인해 다시 부른다");
            case UNAVAILABLE -> ToolFailureText.alternative(status, "다른 방법이 없으니 할 일 화면에서 보라고 안내하고 잠시 뒤 다시 해 달라고 알린다");
        });
    }
}
