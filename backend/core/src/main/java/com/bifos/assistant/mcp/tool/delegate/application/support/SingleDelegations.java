package com.bifos.assistant.mcp.tool.delegate.application.support;

import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegateFailure;
import com.bifos.assistant.mcp.tool.delegate.application.dto.ExecutionState;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult.Failure;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.subtask.domain.DelegationFailureText;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.dto.DelegationWait;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 실행 하나를 맡기고, 실행 번호로 상태를 읽고 멈춘다. 일을 만들지 않는 실행의 맡기기와 {@code execution_id} 를 받는 도구가 쓴다. */
@Component
@RequiredArgsConstructor
public class SingleDelegations {
    private static final String NOT_FOUND = "실행을 찾을 수 없습니다.";
    private static final String PAYMENT_SENT = "결제를 이미 보냈고 결과가 정해지지 않아 멈추지 않았다. 새 구매를 맡기지 않고 이 사실을 사용자에게 먼저 알린다. "
        + "사용자가 그래도 그만두겠다고 하면 일 카드의 그만두기를 누르라고 안내한다.";
    private static final String PAYMENT_DEFERRED = "보낸 결제의 결과를 확인하지 않은 채 할 일로 옮겨 두어 멈추지 않았다. 새 구매를 맡기지 않고 이 사실을 사용자에게 먼저 알린다. "
        + "사용자가 주문 내역을 직접 본 뒤 그 할 일을 닫으라고 안내한다. 일 카드의 그만두기는 안내하지 않는다.";

    private final AgentDelegationService delegations;
    private final DelegationWaiter waiter;
    private final SubtaskScheduler scheduler;
    private final ExecutionDeliveryWriter deliveries;
    private final ExecutionOutputs outputs;
    private final ExecutionProgress progress;
    private final AgentRepository agents;
    private final AgentConnectorBindings bindings;
    private final DelegatedAsks asks;
    private final WorkMembership membership;
    private final Clock clock;
    private final InstructionSets instructions;


    /**
     * 다른 에이전트의 실행을 시작한다. 대화 turn 의 루트가 맡기면 상한까지 결과를 기다려 끝난 결과를 함께 돌려준다(ADR-20261121 / delegate-wait).
     *
     * @param prefix {@code task} 앞에 붙일 원문 안내. 없으면 빈 글이다
     */
    public McpToolResult delegate(McpCaller caller, DelegationKey key, AgentDelegateArguments arguments, String prefix) {
        AgentExecution origin = caller.originExecution();
        DelegationGuidance guidance = arguments.guidance();
        DelegationResult delegated = guidance == null
            ? delegations.delegate(caller.user(), origin, key, arguments.agentCode(), prefix + arguments.task(), arguments.modelTier())
            : delegations.delegate(caller.user(), origin, key, arguments.agentCode(), prefix + arguments.task(), arguments.modelTier(), arguments.task(), guidance);
        if (!delegated.accepted()) {
            return refusal(delegated);
        }
        progress.recordTitle(delegated.executionId(), caller.user().id(), arguments.title());
        DelegationWait waited = arguments.waitsForResult() ? waiter.await(origin, delegated.executionId()) : DelegationWait.NOT_WAITED;
        if (waited.deliverable()) {
            markDeliveredIfFinished(waited.execution(), origin);
            return McpToolResult.json(stateOf(waited.execution()));
        }
        return McpToolResult.json(pending(delegated, waited, origin));
    }


    /**
     * 맡긴 실행 하나의 상태다. 물을 수 없는 실행은 없는 실행과 같은 결과다. 질문을 올린 실행은 중간 결과 글 대신 질문 상태와 안내를 준다.
     *
     * <p>끝난 결과를 돌려주면 호출한 실행이 받은 것으로 적는다. 그 결과를 부모 대화에 다시 전하지 않기 위해서다.
     *
     * @param wait 그 실행이 끝나기를 기다릴 시간. 0 이면 곧바로 답한다. 먼저 살펴보기 트리가 아니면 기다리지 않고 상한은 {@link AgentDelegationService} 가 줄인다
     */
    public McpToolResult status(McpCaller caller, Long executionId, Duration wait) {
        Optional<AgentExecution> found = delegations.status(caller.user(), caller.originExecution(), executionId, wait);
        if (found.isEmpty()) {
            return notFound();
        }
        AgentExecution execution = found.get();
        markDeliveredIfFinished(execution, caller.originExecution());
        ExecutionState state = stateOf(execution);
        Optional<AskState> ask = asks.stateOf(executionId)
            .or(() -> asks.askingUnder(executionId, caller.originExecution().treeRootId()) ? Optional.of(AskState.OPEN) : Optional.empty());
        return McpToolResult.json(ask.map(asked -> ExecutionState.builder().executionId(executionId).status(execution.status())
            .ask(WorkStates.askLabel(asked))
            .questions(asked == AskState.OPEN ? questions(executionId, caller.originExecution()) : null).note(askNote(caller, executionId, asked)).build()).orElse(state));
    }


    /**
     * 맡긴 실행 하나를 멈추고 그 뒤의 상태를 준다. 이미 끝난 실행은 멈추지 않고 끝난 상태를 준다.
     *
     * <p>짧게 기다려도 아직 {@code RUNNING} 이고 이번 호출이 실제로 중지 표시를 켰거나 Hermes 에 중지를 보냈을 때만 {@code stop_requested} 가 참이다. run 번호가 없어 아무것도 보내지
     * 못한 끊긴 실행은 {@code RUNNING} 만 준다. 하위 작업의 지금 실행이면 그 하위 작업을 멈춘다. 결제를 보내고 결과를
     * 기다리면 멈추지 않고 실행의 상태와 까닭을, 승인한 작업이 돌면 멈추지 못한 {@code RUNNING} 을 준다. 실행이 끝났어도 결제는 확인하는 중일 수 있어 함께 본다.
     */
    public McpToolResult stop(McpCaller caller, Long executionId) {
        SubtaskStopResult stopped = delegations.status(caller.user(), caller.originExecution(), executionId)
            .filter(execution -> execution.subtaskId() != null)
            .flatMap(execution -> stopSubtaskOf(caller.user().id(), execution)).orElse(null);
        if (stopped != null && stopped != SubtaskStopResult.ALREADY_ENDED) {
            return delegations.status(caller.user(), caller.originExecution(), executionId).map(execution -> {
                boolean running = execution.status() == ExecutionStatus.RUNNING;
                var state = stateOf(execution).toBuilder().stopRequested(running && stopped == SubtaskStopResult.STOPPED ? true : null);
                // 실패한 실행에 붙는 "다시 맡긴다" 는 보낸 결제의 결과를 기다릴 때 맞지 않는다
                return McpToolResult.json(switch (stopped) {
                    case PAYMENT_SENT -> state.note(PAYMENT_SENT).next(null).build();
                    case PAYMENT_DEFERRED -> state.note(PAYMENT_DEFERRED).next(null).build();
                    default -> state.build();
                });
            }).orElseGet(SingleDelegations::notFound);
        }
        return delegations.stop(caller.user(), caller.originExecution(), executionId).map(stop -> {
            AgentExecution execution = stop.execution();
            markDeliveredIfFinished(execution, caller.originExecution());
            boolean requested = execution.status() == ExecutionStatus.RUNNING && stop.stopRequested();
            return McpToolResult.json(stateOf(execution).toBuilder().stopRequested(requested ? true : null).build());
        }).orElseGet(SingleDelegations::notFound);
    }


    private Optional<SubtaskStopResult> stopSubtaskOf(Long userId, AgentExecution execution) {
        if (execution.status() == ExecutionStatus.RUNNING) {
            return scheduler.stopCurrentExecution(userId, execution.subtaskId(), execution.id());
        }
        return scheduler.keptByEnded(userId, execution.subtaskId(), execution.id());
    }


    private String askNote(McpCaller caller, Long executionId, AskState state) {
        InstructionSet set = instructions.current();
        String part = switch (state) {
            case OPEN -> membership.inWork(caller.executionId()) ? "ask-open-subtask"
                : membership.inPromotedWork(executionId) ? "ask-open-scheduled" : "ask-open-answer";
            case ANSWERED -> "ask-answered";
            case CLOSED -> "ask-closed";
        };
        return "ask-open-answer".equals(part) ? askOpenAnswer(set) : set.part(InstructionCatalog.DELEGATE_RESULT, part);
    }


    private static String askOpenAnswer(InstructionSet set) {
        return set.part(InstructionCatalog.DELEGATE_RESULT, "ask-open-answer", Map.of("next", WorkStates.askedNextNote(set)));
    }


    /** 맡은 실행이 기다리는 질문의 글이다. 읽지 못하면 null 이다. */
    private @Nullable String questions(Long executionId, AgentExecution origin) {
        List<String> open = asks.questionsUnder(executionId, origin.treeRootId());
        return open.isEmpty() ? null : ExternalData.wrap(String.join(" / ", open));
    }


    /** 지금 결과를 전하지 않는 실행의 상태와 다음 행동이다. */
    private ExecutionState pending(DelegationResult delegated, DelegationWait waited, AgentExecution origin) {
        ExecutionStatus status = waited.waited() && waited.execution() != null ? waited.execution().status() : delegated.status();
        var state = ExecutionState.builder().executionId(delegated.executionId()).status(status);
        if (waited.asking()) {
            InstructionSet set = instructions.current();
            state.ask(WorkStates.askLabel(AskState.OPEN)).questions(questions(delegated.executionId(), origin))
                .note(origin.unattended() ? set.part(InstructionCatalog.DELEGATE_RESULT, "ask-open-scheduled") : askOpenAnswer(set));
        } else if (waited.waited() && status == ExecutionStatus.RUNNING) {
            state.note(WorkStates.runningNote(instructions.current()));
        }
        return state.build();
    }


    /**
     * {@code SUCCEEDED} 는 답을, {@code FAILED} 는 오류 코드와 뜻, 멈춘 답 일부와 다음 방법을, {@code CANCELLED} 는 답이 있으면 답을 싣는다. 코드만 주면 모델이 다시 할지 정하지 못한다(multi-task-card
     * 설계 「실패한 하위 작업 다시 하기」).
     */
    private ExecutionState stateOf(AgentExecution execution) {
        ExecutionStatus status = execution.status();
        var state = ExecutionState.builder().executionId(execution.id()).status(status);
        if (status == ExecutionStatus.SUCCEEDED || status == ExecutionStatus.CANCELLED) {
            String output = outputs.open(execution);
            state.output(output != null && external(execution) ? ExternalData.wrap(output) : output);
        }
        if (status == ExecutionStatus.FAILED) {
            String partial = outputs.open(execution);
            state.errorCode(execution.errorCode()).error(DelegationFailureText.of(execution.errorCode()))
                .partialOutput(partial == null || partial.isBlank() ? null : ExternalData.wrap(partial)).next(WorkStates.failedNextNote(instructions.current()));
        }
        return state.build();
    }


    /** 연결이 붙은 에이전트의 실행이거나, 에이전트를 찾지 못한 실행이다(ADR-20261008 / read-data-flow). 답에 외부 서비스의 글이 들 수 있어 감싼다. */
    private boolean external(AgentExecution execution) {
        return execution.agentId() == null || agents.findById(execution.agentId()).map(agent -> bindings.hasBindings(agent.id())).orElse(true);
    }


    /**
     * 끝난 실행이면 결과를 전했다고 적는다. 하위 작업의 실행은 적지 않는다. 그 결과는 일의 결과 답이 전하고, 적으면 결과 답이 열리지 않는다
     * (docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」).
     */
    private void markDeliveredIfFinished(AgentExecution execution, AgentExecution receiver) {
        if (execution.status() != ExecutionStatus.RUNNING && execution.subtaskId() == null) {
            deliveries.markResultReceived(execution.id(), receiver.id(), clock.instant());
        }
    }


    private static McpToolResult notFound() {
        return McpToolResult.failed(new DelegateFailure("NOT_FOUND", NOT_FOUND), ToolFailureText.askUser(NOT_FOUND));
    }


    private static McpToolResult refusal(DelegationResult rejected) {
        Failure failure = rejected.failure();
        String message = switch (failure) {
            case AGENT_UNAVAILABLE -> "맡길 수 없는 에이전트입니다.";
            case AGENT_DISABLED -> "꺼진 에이전트입니다.";
            case DEPTH_EXCEEDED -> "더 깊이 맡길 수 없습니다.";
            case TOO_MANY_CHILDREN -> "이미 맡긴 일이 많습니다. 앞의 일이 끝난 뒤 다시 맡겨 주세요.";
            case BUSY -> "지금은 맡길 수 없습니다. 직접 처리하거나 앞의 작업이 끝난 뒤 다시 맡겨 주세요.";
            case SUBMIT_FAILED -> "실행을 시작하지 못했습니다.";
            case SUBMIT_TIMEOUT -> "제한 시간 안에 실행을 시작하지 못했습니다. 잠깐 바빴을 수 있습니다.";
            case MODEL_TIER_UNAVAILABLE -> rejected.detail();
            case CHECK_TARGET -> "이번 살펴보기에서는 이 에이전트에 맡길 수 없습니다. 판정 plugin 이 없는 에이전트이거나 사건 실행입니다.";
            case CHECK_LIMIT -> "이번 살펴보기에서는 더 맡길 수 없습니다.";
        };
        String next = switch (failure) {
            case AGENT_UNAVAILABLE, AGENT_DISABLED -> "맡기지 않고 직접 처리하거나 다른 에이전트에 맡긴다";
            case DEPTH_EXCEEDED, CHECK_LIMIT -> "맡기지 않고 직접 처리한다";
            case TOO_MANY_CHILDREN -> "맡긴 일이 끝나기를 기다리거나 멈춘 뒤 다시 맡긴다";
            case BUSY -> "직접 처리하거나 앞의 작업이 끝난 뒤 다시 맡긴다";
            case SUBMIT_FAILED -> McpToolService.SERVER_FAILURE_NEXT;
            case SUBMIT_TIMEOUT -> "같은 일을 한 번만 다시 맡긴다. 또 실패하면 직접 처리하거나 잠시 뒤 다시 해 달라고 알린다";
            case MODEL_TIER_UNAVAILABLE -> "고쳐서 다시 부른다";
            case CHECK_TARGET -> "맡기지 않고 필요한 도구를 직접 부른다";
        };
        return McpToolResult.failed(new DelegateFailure(failure.name(), message), ToolFailureText.alternative(message, next));
    }
}
