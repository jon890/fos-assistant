package com.bifos.assistant.orchestration.delegation.application;

import com.bifos.assistant.chat.modelchoice.application.service.FollowedModelTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.orchestration.delegation.application.dto.PickedModel;
import com.bifos.assistant.orchestration.delegation.application.dto.RunInput;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.orchestration.delegation.application.dto.AgentRun;
import com.bifos.assistant.orchestration.delegation.application.port.PromotedWorkMemory;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.chat.modelchoice.domain.ModelResolutionFailure;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.TurnDate;
import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.orchestration.delegation.domain.ChildResult;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.dto.ExecutionContextSnapshot;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 에이전트 하나를 한 번 돌리고 실행 한 줄을 남긴다.
 *
 * <p>하위 에이전트 실행을 같은 경로로 기록한다. 부모와 루트를 정하는 것은
 * 부르는 쪽이고, 이 클래스는 받은 번호를 그대로 적는다. 요청자를 확인하고 에이전트를 고르는 것도
 * 부르는 쪽이 한다. 경계를 지키는 규칙은 {@link ChildExecutionRunner} 가 갖는다.
 *
 * <p>모델과 effort 는 대화의 단계 또는 직접 선택과 사용자·그룹 기본값을 해석한 값을 쓴다. 자식 에이전트가 달라도 같은 대화의 실행은 모두 같은 선택을
 * 따른다. 채운 칸이 없으면 그 에이전트 profile 의 실제 기본 모델을 적어 보낸다.
 *
 * <p>Memory 는 실행마다 {@link ContextAssembler} 로 다시 조립한다. 부모에게 넣은 문자열을 복사하면
 * 그 사이에 바뀐 기억이 반영되지 않는다.
 *
 * <p>실패를 예외로 올리지 않는다. 실행 줄을 FAILED 로 갱신하고 {@link ChildResult} 로 돌려준다.
 * 부르는 쪽이 다른 실행을 중간에 끊지 않고 결과를 처리할 수 있게 한다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AgentRunner {

    /** 실행이 어떤 이유로 끝났는지 알 수 없을 때 실행 줄에 적는 값이다. */
    private static final String UNKNOWN_ERROR = "ORCHESTRATION_STEP_FAILED";
    /** 질문과 관련된 기억 글 뒤에서 맡은 작업 글이 시작하는 곳을 알리는 표지다. 기억 글의 머리 글이 이 표지를 가리킨다. */
    static final String TASK_LABEL = "[맡은 작업]\n";

    private final ContextAssembler contextAssembler;
    private final AgentRuntimes runtimes;
    private final LostRunRelease lostRunRelease;
    private final ExecutionRecorder executions;
    private final ChildRunEvents childRunEvents;
    private final DelegationOutput delegationOutput;
    private final ModelTierService modelTiers;
    private final DelegatedModelTiers delegatedTiers;
    private final Clock clock;
    private final UserExecutionLimiter limiter;
    private final ProactiveCheckRepository proactiveChecks;
    private final AgentExecutionRepository executionRepository;
    private final TurnDate turnDate;
    private final DeployIntake intake;
    private final ModelExecutionStart modelExecutionStart;
    private final PersonalRunFailures personalFailures;
    private final PromotedWorkMemory promotedWorks;
    private final UnattendedOrigins origins;
    private final FollowedModelTiers followedTiers;


    /**
     * 실행 하나를 끝까지 돌리며 실행 줄에 {@code delegation_key} 를 처음부터 적는다.
     *
     * <p>키가 있으면 다른 에이전트에게 맡긴 실행이다. 성공하면 답을 {@link DelegationProperties#outputMaxChars()}
     * 까지 잘라 SUCCEEDED 와 같은 저장에서 {@code output_text} 에 적는다. 멈췄으면 그때까지 받은 답을 같은 방식으로
     * CANCELLED 와 함께 적고, 받은 답이 없으면 비워 둔다. 부르는 쪽은 이 결과를 기다리지 않고
     * {@code agent_status} 가 그 줄을 읽는다. 같은 키의 줄이 이미 있으면 실행 줄 저장이 예외로 올라온다.
     *
     * @param instructionAddition 이 실행의 지침 끝에 덧붙일 글을 이 실행의 지시문 한 벌로 만든다. 덧붙일 글이 없으면 null이다
     * @param delegationKey 실행 줄에 함께 적을 위임 키. 위임이 아니면 null이다
     */
    public AgentRun run(
        CurrentUser user,
        Conversation conversation,
        Agent agent,
        RunInput input,
        Long parentExecutionId,
        Long rootExecutionId,
        RunSession session,
        Consumer<AgentExecution> onStarted,
        BiConsumer<AgentExecution, String> onSubmitted,
        BooleanSupplier cancelled,
        Function<InstructionSet, String> instructionAddition,
        DelegationKey delegationKey) {
        return run(user, conversation, agent, input, parentExecutionId, rootExecutionId, session, onStarted, onSubmitted, cancelled,
            instructionAddition, delegationKey, null, false, false, null, new RunOrigin(parentExecutionId == null, false, false), StartKind.PART_OF_RUN);
    }


    /**
     * {@code tier} 가 있으면 대화의 모델 선택 대신 그 단계로 돈다. 대화의 선택은 바꾸지 않는다. 예약 작업이 「/에이전트 · 스킬」 로 맡긴
     * 실행이 작업의 모델 단계를 쓰게 한다(single-chat-ui 설계 DECISION27).
     *
     * @param known 부르는 쪽이 아는 출처. 부모가 있으면 부모의 값과 함께 보고 하나라도 참이면 참이다
     * @param kind 부르는 쪽이 아는 시작 종류. 평가이거나 자기 구독 부모가 맡긴 일이면 여기서 바꾼다
     */
    public AgentRun run(
        CurrentUser user,
        Conversation conversation,
        Agent agent,
        RunInput input,
        Long parentExecutionId,
        Long rootExecutionId,
        RunSession session,
        Consumer<AgentExecution> onStarted,
        BiConsumer<AgentExecution, String> onSubmitted,
        BooleanSupplier cancelled,
        Function<InstructionSet, String> instructionAddition,
        DelegationKey delegationKey,
        ModelTier tier,
        boolean unattended,
        boolean memoryReadOnly,
        Long resumedGrandchildOf,
        RunOrigin known,
        StartKind kind) {
        Instant requestReceivedAt = clock.instant();
        RunSession runSession = conversation == null ? session : session.inQualityRunOf(conversation.hermesRootSessionId());
        Optional<ProactiveCheck> check = rootExecutionId == null ? Optional.empty() : proactiveChecks.findByRootExecutionId(rootExecutionId);
        boolean proactiveTree = check.isPresent();
        // 살펴보기 트리 아래의 실행은 질문 없이 조립한다. 살펴보기에 질문 기반 선별을 잇는 것은 단계 4 다(ADR-20261015 / memory-hybrid-selection)
        boolean fromUnattendedWork = known.fromUnattendedWork() || parentExecutionId != null && origins.fromUnattendedWork(parentExecutionId);
        AssembledContext context = contextAssembler.assemble(user, agent.id(), proactiveTree ? null : input.task(), fromUnattendedWork);
        boolean promotedTree = parentExecutionId != null && promotedWorks.memoryReadOnly(parentExecutionId, rootExecutionId);
        InstructionScope scope = scopeOf(rootExecutionId, proactiveTree || memoryReadOnly || promotedTree);
        // 브리핑이 맡긴 실행도 브리핑처럼 연결하지 않은 사이트가 든 목록을 받지 않는다
        context = check.map(ProactiveCheck::trigger).filter(CheckTrigger.BRIEFING::equals).isPresent()
            ? contextAssembler.withResponseInstructions(context, user, scope, false, false, null, false)
            : contextAssembler.withResponseInstructions(context, user, scope);
        // 바깥 서비스를 보기만 하는 실행이 맡긴 일도 보기만 한다. 사용자가 단추로 연 살펴보기는 그 실행 줄의 값이 거짓이라 받지 않는다
        boolean viewOnly = unattended || known.viewOnly() || origins.viewOnly(parentExecutionId);
        context = context.withInstructions(UnattendedInstructions.appendTo(context.instructions(), viewOnly));
        ExecutionContextSnapshot snapshot = new ExecutionContextSnapshot(
            context.chars(),
            null,
            context.instructionsHash(),
            context.omittedItems(),
            context.sourceRefs(),
            fromUnattendedWork,
            viewOnly);
        StartedModelExecution<ChildStart> started;
        try {
            started = modelExecutionStart.start(user, agent, startKind(kind, known, parentExecutionId), input.quota(),
                current -> followedModel(user, conversation, current, parentExecutionId, input, tier, unattended)
                    .orElseGet(() -> resolveModel(user, conversation, current, parentExecutionId, input.picked(), tier, unattended)),
                (current, resolved, quota) -> new ChildStart(current, startExecution(
                    user, conversation, current, parentExecutionId, rootExecutionId,
                    snapshot.withQuotaScope(quota),
                    resolved.choice(), runSession.correlationSessionId(), delegationKey, resolved.tier(), requestReceivedAt, resumedGrandchildOf)));
        } catch (ModelResolutionFailure failure) {
            AgentExecution execution = startExecution(user, conversation, agent, parentExecutionId, rootExecutionId,
                snapshot.withQuotaScope(known.evaluation() ? QuotaScope.EVALUATION : null),
                ModelChoice.defaults(), runSession.correlationSessionId(), delegationKey, null, requestReceivedAt, resumedGrandchildOf);
            onStarted.accept(execution);
            return fail(childRunEvents.unobserved(execution), execution, failure.failure());
        }
        ModelChoice choice = started.model().choice();
        AgentExecution execution = started.execution().execution();
        Agent target = started.execution().agent();
        onStarted.accept(execution);
        if (cancelled.getAsBoolean()) {
            AgentExecution cancelledExecution = childRunEvents.end(
                childRunEvents.unobserved(execution), () -> executions.cancel(execution), ExecutionEventType.RUN_CANCELLED, null);
            return new AgentRun(cancelledExecution, ChildResult.failed(cancelledExecution.id(), "CANCELLED"), null);
        }
        RunCommand command = new RunCommand(
            target.runtimeTarget(),
            // 질문마다 바뀌는 관련 기억은 지침이 아니라 작업 글 앞에 붙인다. 대화의 turn 과 같은 자리이고 작업 글 앞에 표지를 둔다
            context.turnMemory() == null ? input.text() : context.inputWithTurnMemory(TASK_LABEL + input.text()),
            turnInstructions(context.instructions(), instructionAddition == null ? null : instructionAddition.apply(context.instructionSet())),
            runSession.runtimeSessionId(),
            choice.provider(),
            choice.model(),
            choice.reasoningEffort());

        String runId = null;
        // 제출 표시 저장이 실패해도 실행 줄을 FAILED 로 닫도록 기록은 관측 없이 먼저 만든다
        ChildRunRecording recording = childRunEvents.unobserved(execution);
        try {
            // 마지막 그물이다. 끊길 일이 없다고 답한 뒤의 제출은 세 갈래에서 빠진 자리다(무중단 배포 설계).
            intake.checkSubmit("agent-runner");
            executions.markSubmitted(execution);
            recording = childRunEvents.start(execution);
            lostRunRelease.beforeSubmit(command);
            runId = runtimes.of(command.target()).submit(command);
            executions.attachRunId(execution, runId);
            onSubmitted.accept(execution, runId);
            childRunEvents.append(recording, ExecutionEventType.RUN_STARTED, null);
            // 도구 사건을 그 실행 줄에 남기고 대화 화면에 알린다. 끝은 아래 결과 조회가 정한다(스펙 assistant-hub REQ3)
            childRunEvents.relay(recording, target, runId, conversation);
        } catch (RuntimeException ex) {
            if (runId != null) {
                // 제출은 됐다. 실행 줄을 FAILED 로 적은 뒤에도 Hermes 에서 돌지 않게 멈춘다.
                stopSubmitted(target, execution, runId);
                // Hermes 에서 끝났는지 모르는 run 은 끝날 때까지 사용자 자리를 쥔다(ADR-069).
                limiter.holdUntilRemoteEnds(
                    user.id(), execution.id(), target.runtimeTarget(), runId, true);
            }
            return fail(recording, execution, ex);
        }

        RunResult result;
        try {
            // 맡긴 실행은 사람이 그 자리에서 기다리지 않으므로 긴 한도로 기다린다. 대화 turn 의 기다림은 delegate-wait-max 가 따로 끊는다
            result = runtimes.of(command.target()).awaitCompletion(command, runId, RunWait.BACKGROUND);
        } catch (RuntimeException ex) {
            // Hermes 에서 끝났는지 모르는 run 은 끝날 때까지 사용자 자리를 쥔다(ADR-069).
            limiter.holdUntilRemoteEnds(
                user.id(), execution.id(), target.runtimeTarget(), runId, false);
            if (cancelled.getAsBoolean()) {
                AgentExecution cancelledExecution = childRunEvents.end(
                    recording, () -> executions.cancel(execution), ExecutionEventType.RUN_CANCELLED, null);
                return new AgentRun(cancelledExecution, ChildResult.failed(cancelledExecution.id(), "CANCELLED"), null);
            }
            return fail(recording, execution, ex);
        }

        if (cancelled.getAsBoolean() || result.outcome() == RunOutcome.CANCELLED) {
            AgentExecution cancelledExecution = childRunEvents.end(
                recording,
                () -> delegationKey == null
                    ? executions.cancel(execution, target, result, choice)
                    : executions.cancel(execution, target, result, choice, delegationOutput.partial(result.output())),
                ExecutionEventType.RUN_CANCELLED,
                null);
            return new AgentRun(
                cancelledExecution, ChildResult.failed(cancelledExecution.id(), "CANCELLED"), result.sessionId());
        }

        if (!result.succeeded()) {
            // 고른 모델의 provider 가 막힌 것은 보통 실패와 다른 코드로 남긴다. 다른 모델로 넘기지 않는다.
            String code = result.providerBlocked()
                ? ErrorCode.PROVIDER_BLOCKED.name()
                : result.statusLabel() == null ? "UNKNOWN" : result.statusLabel().toUpperCase();
            AgentExecution failed = childRunEvents.end(
                recording,
                () -> delegationKey == null
                    ? executions.fail(execution, target, result, choice, code)
                    : executions.fail(execution, target, result, choice, code, delegationOutput.partial(result.output())),
                ExecutionEventType.RUN_FAILED,
                code);
            // 맡긴 실행은 대화에 알림 줄을 남기지 않는다. 토큰 상태와 관리자 알림만 같게 다룬다(Claude 구독 설계 「실패 분류」)
            personalFailures.handle(started, target.id(), execution.id(), result);
            return new AgentRun(failed, ChildResult.failed(failed.id(), code), null);
        }

        String output = delegationOutput.withPurchaseResult(execution.id(), result.output());
        AgentExecution completed = childRunEvents.end(
            recording,
            () -> delegationKey == null
                ? executions.complete(execution, target, result, choice)
                : executions.complete(execution, target, result, choice, delegationOutput.clip(output)),
            ExecutionEventType.RUN_COMPLETED,
            null);
        return new AgentRun(completed, ChildResult.succeeded(completed.id(), output), result.sessionId());
    }


    private record ChildStart(Agent agent, AgentExecution execution) {
    }


    private AgentRun fail(ChildRunRecording recording, AgentExecution execution, RuntimeException ex) {
        String code = ex instanceof ApiException api ? api.code().name() : UNKNOWN_ERROR;
        AgentExecution failed = childRunEvents.end(
            recording, () -> executions.fail(execution, code), ExecutionEventType.RUN_FAILED, code);
        log.warn("하위 에이전트 실행이 실패했다 executionId={} errorCode={}", failed.id(), code, ex);
        return new AgentRun(failed, ChildResult.failed(failed.id(), code), null);
    }


    /** 제출한 뒤 실패로 끝내는 run 에 중지를 한 번 보낸다. 보내지 못해도 실패로 끝내는 것은 그대로라 로그만 남긴다. */
    private void stopSubmitted(Agent agent, AgentExecution execution, String runId) {
        try {
            runtimes.of(agent.runtimeTarget()).stop(agent.runtimeTarget(), runId);
        } catch (RuntimeException ex) {
            log.warn("실패로 끝내는 실행의 Hermes run 을 멈추지 못했다 executionId={} runId={}", execution.id(), runId, ex);
        }
    }


    /** 자기 구독으로 도는 부모가 맡긴 일은 공용으로 갈 차례에 한도를 보므로 공용 부모가 맡긴 일과 나눈다. */
    private StartKind startKind(StartKind kind, RunOrigin known, Long parentExecutionId) {
        if (known.evaluation()) {
            return StartKind.EVALUATION;
        }
        if (kind != StartKind.PART_OF_RUN || parentExecutionId == null) {
            return kind;
        }
        QuotaScope parent = executionRepository.findById(parentExecutionId).map(AgentExecution::quotaScope).orElse(null);
        return parent == QuotaScope.PERSONAL ? StartKind.DELEGATED_FROM_PERSONAL : kind;
    }


    /** 받을 때 정한 계정이나 이어 하는 앞 실행의 계정에서 돌 값이다. 단계는 {@link #resolveModel} 과 같은 차례로 정한다. 둘 다 아니면 비어 있다. */
    private Optional<ResolvedModelTier> followedModel(
        CurrentUser user, Conversation conversation, Agent agent, Long parentExecutionId, RunInput input, ModelTier tier, boolean unattended) {
        if (input.accepted() == null && input.followed() == null) {
            return Optional.empty();
        }
        // 부모가 있는 일은 계획의 단계다. 스킬은 맡을 에이전트가 쓸 수 있는 계정만 받았다
        AcceptedAccount accepted = input.accepted() == null || parentExecutionId == null
            ? input.accepted() : followedTiers.accountOfStep(user, agent, input.accepted());
        if (input.picked() != null) {
            if (accepted != null) {
                return Optional.of(followedTiers.resolveAccepted(user, conversation, agent, accepted, input.picked().tier(), true));
            }
            return followedTiers.resolvePicked(user, conversation, agent, input.followed(), input.picked().tier());
        }
        ModelTier current;
        if (unattended || tier != null) {
            current = modelTiers.automaticChoice(user, conversation, agent, tier).tier();
        } else if (parentExecutionId == null) {
            current = modelTiers.selectedChoice(user, conversation).tier();
        } else {
            current = executionRepository.findById(parentExecutionId).map(parent -> DelegatedModelTiers.tierOf(parent.modelTier())).orElse(null);
        }
        return accepted != null
            ? Optional.of(followedTiers.resolveAccepted(user, conversation, agent, accepted, current, false))
            : followedTiers.resolve(user, conversation, agent, input.followed(), current);
    }


    /**
     * 맡긴 실행의 범주와 단계를 정한다(Claude 구독 스펙 REQ18). 맡기며 고른 단계가 있으면 부모의 범주에서 그 단계로 돈다. 예약 작업이 연 실행은
     * 사용자 기본 범주다. 고르지 않았고 부모가 있으면 부모 실행의 범주와 단계를 따른다. 부모가 없는 사람의 맡김은 대화의 범주를 따른다. 맡은
     * 에이전트에서 그 범주를 쓸 수 없으면 공용 범주다.
     */
    private ResolvedModelTier resolveModel(
        CurrentUser user, Conversation conversation, Agent agent, Long parentExecutionId, PickedModel picked, ModelTier tier, boolean unattended) {
        if (picked != null) {
            Long from = parentExecutionId != null ? parentExecutionId : picked.categoryFrom();
            return delegatedTiers.resolve(user, conversation, agent, from, picked.tier());
        }
        if (unattended || tier != null) {
            return modelTiers.resolveAutomatic(user, conversation, agent, tier);
        }
        if (parentExecutionId == null) {
            return modelTiers.resolveDelegated(user, conversation, agent, null);
        }
        AgentExecution parent = executionRepository.findById(parentExecutionId).orElse(null);
        ModelTier followed = parent == null ? null : DelegatedModelTiers.tierOf(parent.modelTier());
        String category = delegatedTiers.categoryOf(parent);
        return category == null
            ? modelTiers.resolveShared(user, conversation, agent, followed)
            : modelTiers.resolveDelegated(user, conversation, agent, new CategoryChoice(category, followed));
    }


    /**
     * 이 실행에 넣을 공통 답변 지침의 범위다. 살펴보기 트리는 {@code PROACTIVE}, 루트가 예약 작업인 트리는 {@code SCHEDULED}, 나머지는
     * {@code CONVERSATION} 이다. 루트가 없거나 루트 줄을 찾지 못하면 대화로 본다.
     */
    private InstructionScope scopeOf(Long rootExecutionId, boolean proactiveTree) {
        if (proactiveTree) {
            return InstructionScope.PROACTIVE;
        }
        boolean unattended = rootExecutionId != null && executionRepository.countUnattendedIn(List.of(rootExecutionId)) > 0;
        return unattended ? InstructionScope.SCHEDULED : InstructionScope.CONVERSATION;
    }


    private AgentExecution startExecution(
        CurrentUser user, Conversation conversation, Agent agent, Long parentExecutionId, Long rootExecutionId,
        ExecutionContextSnapshot snapshot, ModelChoice choice, String session, DelegationKey key, ModelTier tier,
        Instant receivedAt, Long resumedGrandchildOf) {
        var target = conversation == null ? null : conversation.executionConversation();
        if (resumedGrandchildOf != null) {
            return executions.resumeUnparentedGrandchild(user, target, agent, snapshot, choice, session, key, tier,
                receivedAt, resumedGrandchildOf);
        }
        return executions.start(user, target, agent, parentExecutionId, rootExecutionId, snapshot, choice, null, session,
            key, tier, receivedAt);
    }


    /** turn 전용 지시다. 지문을 뜬 뒤에 붙인다. 끝에 오늘 날짜 줄을 더한다. */
    private String turnInstructions(String instructions, String addition) {
        return turnDate.appendTo(appendInstruction(instructions, addition));
    }


    private static String appendInstruction(String instructions, String addition) {
        if (addition == null || addition.isBlank()) {
            return instructions;
        }
        return instructions == null || instructions.isBlank() ? addition : instructions + "\n\n" + addition;
    }
}
