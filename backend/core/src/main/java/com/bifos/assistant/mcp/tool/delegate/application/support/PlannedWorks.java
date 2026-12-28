package com.bifos.assistant.mcp.tool.delegate.application.support;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegateFailure;
import com.bifos.assistant.mcp.tool.delegate.application.dto.PlanRequest;
import com.bifos.assistant.mcp.tool.delegate.application.dto.PlannedWork;
import com.bifos.assistant.mcp.tool.delegate.application.dto.StoppedWork;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.work.application.WorkPlanStarts;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 계획 카드의 도구 쪽이다. 계획을 만들거나 고치고, 일이나 계획을 그만둔다(docs/features/agent/plan-preview/design.md 의 「계획 만들기」, 「접기」). 설정
 * {@code assistant.delegation.plan-preview} 가 켜졌을 때만 도구가 부른다(설계 DECISION8).
 */
@Component
@RequiredArgsConstructor
public class PlannedWorks {
    private static final String NOT_FOUND = "일을 찾을 수 없습니다.";
    private static final String NOT_ALLOWED = "work_id 는 대화 답에서 맡긴 일에만 쓴다.";
    private static final String QUEUED_NOTE = "계획을 보이고 실행 대기열에 넣었다. 계획을 짧게 안내하고 답을 마친다.";
    private static final String PLAN_ONLY_NOTE = "요청대로 실행하지 않고 계획만 보였다. 계획을 짧게 안내하고 답을 마친다.";
    private static final String PLANNED_NOTE = "계획 카드를 보였다. 카드의 조건 질문에 답하면 바로 시작한다고 짧게 안내하고 답을 마친다.";

    private final WorkPlanDrafts drafts;
    private final WorkPlanStarts starts;
    private final WorkDelegations works;
    private final SubtaskScheduler scheduler;
    private final PurchaseReachNotices reachNotices;
    private final WorkStates states;


    /**
     * 계획을 만들거나 고치고, 시작할 수 있으면 시작한다. 기다리지 않고 일 번호와 단계 번호, 할 일을 돌려준다.
     *
     * @param createKey 같은 호출을 알아보는 키
     */
    public McpToolResult save(McpCaller caller, PlanRequest request, String createKey) {
        AgentExecution origin = caller.originExecution();
        List<String> sites = works.kindOf(origin) == WorkOrigin.WORK
            ? request.draft().steps().stream().filter(step -> step.purchaseScope() == PurchaseScope.BUY).flatMap(step -> step.purchaseSites().stream()).toList() : List.of();
        var notice = reachNotices.claim(origin, sites);
        WorkCreated created = reachNotices.keepIfAccepted(notice, () -> drafts.save(caller.user(), origin, createKey, request.draft()));
        if (!created.accepted()) {
            return refusal(created);
        }
        return reachNotices.keepUnlessFailed(notice, () -> {
            boolean queued = !request.planOnly() && starts.automatic(caller.user(), origin.conversationId(), created.workId(), createKey + ":0");
            String note = queued ? QUEUED_NOTE : request.planOnly() ? PLAN_ONLY_NOTE : PLANNED_NOTE;
            var missing = states.purchaseNote(origin, created.workId(), request.draft().steps().stream().map(PlanStep::purchaseScope));
            return McpToolResult.json(new PlannedWork(created.workId(), queued ? PlannedWork.Status.WAITING : PlannedWork.Status.PLANNED,
                created.subtaskIds().stream().map(PlannedWork.Subtask::new).toList(), missing.map(text -> text + " " + note).orElse(note), notice.body()));
        });
    }


    /** 그 일 전체를 그만둔다. 시작하지 않은 계획이면 계획을 접는다. 일을 만드는 실행만 부른다. */
    public McpToolResult stop(McpCaller caller, Long workId) {
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK) {
            return McpToolResult.failed(new DelegateFailure("NOT_ALLOWED", NOT_ALLOWED), ToolFailureText.alternative(NOT_ALLOWED, "execution_id 로 멈춘다"));
        }
        try {
            return McpToolResult.json(new StoppedWork(null, workId, scheduler.stopWorkByAssistant(caller.user().id(), origin.conversationId(), workId)));
        } catch (ApiException ex) {
            return McpToolResult.failed(new DelegateFailure("NOT_FOUND", NOT_FOUND),
                ToolFailureText.alternative(NOT_FOUND, "agent_status 를 인자 없이 불러 번호를 다시 읽는다"));
        }
    }


    private static McpToolResult refusal(WorkCreated created) {
        String next = switch (created.refusal()) {
            case AGENT_UNAVAILABLE, AGENT_DISABLED -> "agent_code 를 고치거나 비워 다시 부른다";
            case ORIGINAL_UNAVAILABLE, PLAN_CLOSED -> "표시된 까닭과 고칠 방법을 따른다";
            case PURCHASE_NOT_REPLACEABLE -> "agent_stop 의 work_id 로 이 계획을 접고, 결과가 STOPPED 일 때만 work_id 없이 purchase_scope 를 적어 새 계획으로 맡긴다";
            case NOT_FOUND -> "agent_status 를 인자 없이 불러 번호를 다시 읽는다";
            case REDELEGATION_LIMIT -> "더 맡기지 않고 직접 할 수 있는 만큼 한 뒤 못 한 것과 까닭을 사용자에게 말한다";
            case NOT_ALLOWED -> "agent_delegate 로 하나씩 맡긴다";
            default -> "고쳐서 다시 부른다";
        };
        return McpToolResult.failed(new DelegateFailure(created.refusal().name(), created.detail()), ToolFailureText.alternative(created.detail(), next));
    }
}
