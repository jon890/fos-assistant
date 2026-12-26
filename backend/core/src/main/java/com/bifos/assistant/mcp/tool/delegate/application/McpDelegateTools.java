package com.bifos.assistant.mcp.tool.delegate.application;

import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.VariableTools;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateStepsArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegateFailure;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegatedWork;
import com.bifos.assistant.mcp.tool.delegate.application.dto.PlanRequest;
import com.bifos.assistant.mcp.tool.delegate.application.dto.StepsRequest;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkState;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;

/**
 * 일을 맡기는 도구 둘({@code agent_delegate}, {@code agent_delegate_steps})이다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 *
 * <p>사람의 turn 과 결과 답 자동 turn 의 루트가 맡기면 일을 만들고 일 단위로 기다린다. 그 밖(하위 작업 안의 손자, 먼저 살펴보기, 사람이 없는 실행)은
 * {@link SingleDelegations} 로 실행 하나를 맡긴다(설계 DECISION14).
 *
 * <p>설명은 결과를 기다리는 상한과 계획 카드 설정에 따라 달라진다. 계획 카드를 켜면 {@code agent_delegate_steps} 가 {@code preview} 로 계획도 받는다.
 */
@McpToolBean
@RequiredArgsConstructor
public class McpDelegateTools implements VariableTools {
    public static final String DELEGATE = "agent_delegate";
    public static final String DELEGATE_STEPS = "agent_delegate_steps";
    /** 계획 카드를 켰을 때 {@code agent_delegate_steps} 의 영어 요지다. 매 실행 목록에는 이 문장만 들어간다. */
    private static final String STEPS_PLAN_LEAD = "Delegate a task split into steps, shown on a work card and started right away.";

    /** 두 도구가 함께 쓰는, 모델 단계를 고르는 기준이다. */
    private static final String TIER = "agent_delegate_choice";

    private final SingleDelegations singles;
    private final PlannedWorks plans;
    private final WorkStates states;
    private final WorkDelegations works;
    private final DelegationWaiter waiter;
    private final SentTextAttachments sentTexts;
    private final PurchaseReachNotices reachNotices;
    private final LiveProperties<DelegationProperties> properties;


    /** 하나를 맡긴다. 일을 만드는 실행이면 하위 작업 하나인 일이고, 아니면 실행 하나다. */
    @McpTool(name = DELEGATE, order = 31, lead = "Delegate one task per unrelated result to another agent.")
    public McpToolResult delegate(McpCaller caller, AgentDelegateArguments arguments) {
        SentTextHandover sent = arguments.handsUserMessage() ? handOver(caller, arguments.agentCode()) : null;
        if (sent != null && !sent.accepted()) {
            return handoverFailure(sent);
        }
        DelegationKey key = keyOf(caller);
        if (works.kindOf(caller.originExecution()) != WorkOrigin.WORK) {
            return singles.delegate(caller, key, arguments, sent == null ? "" : sent.prefix());
        }
        WorkCreated created = works.createSingle(caller.user(), caller.originExecution(), workKey(key), arguments.agentCode(), arguments.task(), arguments.title(),
            arguments.modelTier(), sent == null ? Map.of() : Map.of(arguments.agentCode(), sent.prefix()));
        return created.accepted() ? delegated(caller, created, arguments.waitsForResult()) : refusal(created);
    }


    /** 일 하나를 하위 작업으로 나눠 맡기거나, {@code work_id} 의 일에 더하거나 고친다. 일을 만드는 실행만 받는다. */
    @McpTool(name = DELEGATE_STEPS, order = 32, lead = "Delegate one user task split into steps to other agents at once.")
    public McpToolResult delegateSteps(McpCaller caller, AgentDelegateStepsArguments arguments) {
        if (arguments.plan()) {
            if (!properties.current().planPreview()) {
                throw new McpArgumentsRejected();
            }
            return plans.save(caller, PlanRequest.of(arguments), workKey(keyOf(caller)));
        }
        return delegateSteps(caller, StepsRequest.of(arguments));
    }


    @Override
    public ToolVariant variantOf(String tool) {
        DelegationProperties current = properties.current();
        long waitSeconds = current.delegateWaitMax().toSeconds();
        boolean waits = waitSeconds > 0;
        boolean plan = current.planPreview();
        var variant = ToolVariant.builder().fills(ToolVariant.fill("waitSeconds", waitSeconds));
        if (DELEGATE.equals(tool)) {
            return variant.instructions(files(waits ? "agent_delegate_wait_lead" : "agent_delegate_nowait_lead", DELEGATE, TIER,
                waits ? "agent_delegate_wait_end" : "agent_delegate_nowait_end", plan ? "agent_delegate_plan" : "")).build();
        }
        return variant.instructions(files(DELEGATE_STEPS, TIER, waits ? "agent_delegate_steps_wait" : "agent_delegate_steps_nowait", plan ? "agent_delegate_steps_plan" : ""))
            .lead(plan ? STEPS_PLAN_LEAD : null).schema(plan ? AgentDelegateStepsArguments.SCHEMA_WITH_PLAN : null).build();
    }


    private static List<String> files(String... names) {
        return Stream.of(names).filter(name -> !name.isEmpty()).toList();
    }


    private McpToolResult delegated(McpCaller caller, WorkCreated created, boolean wait) {
        Long subtaskId = created.subtaskIds().getFirst();
        WorkWait waited = wait ? waiter.awaitWork(caller.originExecution(), created.workId()) : null;
        List<WorkLine> lines = waited != null && waited.waited() ? waited.lines() : states.attached(caller, created.workId());
        WorkLine line = lines.stream().filter(it -> it.subtaskId().equals(subtaskId)).findFirst().orElse(lines.getFirst());
        boolean failed = line.status() == SubtaskStatus.FAILED;
        return McpToolResult.json(DelegatedWork.builder().workId(created.workId()).subtaskId(subtaskId).executionId(line.executionId()).status(line.status())
            .error(failed ? line.result() : null).output(failed ? null : line.result()).waitingFor(states.waitingFor(lines).orElse(null))
            .note(states.note(created.workId(), waited, lines).orElse(null)).build());
    }


    private McpToolResult delegateSteps(McpCaller caller, StepsRequest request) {
        AgentExecution origin = caller.originExecution();
        boolean makesWork = works.kindOf(origin) == WorkOrigin.WORK;
        // 바꾼 줄은 구매 권한을 잃어 구매 카드가 뜨지 않는다. 비서가 카드가 뜬다고 알리기 전에 거절한다
        if (makesWork && request.steps().stream().anyMatch(step -> step.replaces() != null && step.purchaseScope() != null)) {
            return refusal(WorkCreated.refused(WorkCreated.Refusal.PURCHASE_NOT_REPLACEABLE,
                "하던 하위 작업은 replaces 로 구매 일로 바꿀 수 없다. 바꾸면 구매 카드가 뜨지 않는다. 이번에는 아무것도 바꾸지 않았다"));
        }
        Map<String, String> handovers = new HashMap<>();
        if (request.withUserMessage() && makesWork) {
            for (String agentCode : request.steps().stream().map(WorkStep::agentCode).distinct().toList()) {
                SentTextHandover handover = handOver(caller, agentCode);
                if (!handover.accepted()) {
                    return handoverFailure(handover);
                }
                handovers.put(agentCode, handover.prefix());
            }
        }
        List<String> sites = makesWork
            ? request.steps().stream().filter(step -> step.purchaseScope() == PurchaseScope.BUY).flatMap(step -> step.purchaseSites().stream()).toList() : List.of();
        // 기다리는 동안 하위 작업이 같은 사이트의 후보를 올릴 수 있어, 하위 작업을 만들기 전에 알릴 사이트를 정한다
        var notice = reachNotices.claim(origin, sites);
        WorkCreated created = reachNotices.keepIfAccepted(notice,
            () -> works.create(caller.user(), origin, workKey(keyOf(caller)), request.steps(), request.workId(), request.title(), handovers));
        if (!created.accepted()) {
            return refusal(created);
        }
        return reachNotices.keepUnlessFailed(notice, () -> {
            WorkWait waited = waiter.awaitWork(origin, created.workId());
            return McpToolResult.json(new WorkState(created.workId(), states.subtasks(waited.lines()), notice.body(),
                states.note(created.workId(), waited, waited.lines()).orElse(null)));
        });
    }


    private SentTextHandover handOver(McpCaller caller, String agentCode) {
        AgentExecution origin = caller.originExecution();
        return sentTexts.handOver(caller.user().id(), origin.conversationId(), origin.treeRootId(), agentCode, McpToolService.SERVER_FAILURE_NEXT);
    }


    private static McpToolResult handoverFailure(SentTextHandover sent) {
        return McpToolResult.failed(new DelegateFailure(sent.code(), sent.message()), ToolFailureText.alternative(sent.message(), sent.next()));
    }


    /** 같은 호출을 알아보는 키다. 실행의 profile 과 서명한 {@code _fos_ctx} 의 세 값으로 만든다(ADR-032 「{@code delegation_key}」). */
    private static DelegationKey keyOf(McpCaller caller) {
        return DelegationKey.of(caller.originExecution().profileName(), caller.context().rootSessionId(), caller.context().sessionId(), caller.context().toolCallId());
    }


    private static String workKey(DelegationKey key) {
        return "tool:" + key.value();
    }


    private static McpToolResult refusal(WorkCreated created) {
        String next = switch (created.refusal()) {
            case AGENT_UNAVAILABLE, AGENT_DISABLED -> "맡기지 않고 직접 처리하거나 다른 에이전트에 맡긴다";
            case NOT_FOUND -> "agent_status 를 인자 없이 불러 번호를 다시 읽는다";
            case APPROVED_RUNNING -> "승인한 작업이 끝난 뒤 다시 부른다";
            case PURCHASE_NOT_REPLACEABLE -> "agent_stop 의 subtask_id 로 그 하위 작업을 멈추고, work_id 와 replaces 없이 purchase_scope 를 적어 새 일로 맡긴다";
            case REDELEGATION_LIMIT -> "더 맡기지 않고 직접 할 수 있는 만큼 한 뒤 못 한 것과 까닭을 사용자에게 말한다";
            default -> "고쳐서 다시 부른다";
        };
        return McpToolResult.failed(new DelegateFailure(created.refusal().name(), created.detail()), ToolFailureText.alternative(created.detail(), next));
    }
}
