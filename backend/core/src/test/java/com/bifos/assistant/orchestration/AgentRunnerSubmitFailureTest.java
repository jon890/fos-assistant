package com.bifos.assistant.orchestration;

import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.orchestration.delegation.application.dto.RunInput;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.testsupport.TestSharedQuotaGate;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.context.application.UserProfileInstructions;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.testsupport.TestAgentProfileChanges;
import com.bifos.assistant.testsupport.TestContextAssemblers;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.deploy.application.DeployIntakeTestSupport;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.testsupport.TestAgentRuntimes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.service.FollowedModelTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.TurnDate;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.orchestration.delegation.application.dto.AgentRun;
import com.bifos.assistant.orchestration.delegation.application.AgentRunner;
import com.bifos.assistant.orchestration.delegation.application.DelegationOutput;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionEventRecorder;
import com.bifos.assistant.usage.execution.application.LiveRunEvents;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.orchestration.delegation.application.ChildRunEvents;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.application.port.ExecutionConnectorCalls;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import java.time.Clock;
import org.mockito.InOrder;
import java.time.Duration;
import java.time.Instant;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Hermes 에 제출한 뒤 실행 줄을 갱신하다 실패하면 그 run 을 멈추고 줄을 FAILED 로 적는 것을 고정한다.
 *
 * <p>실행 줄만 FAILED 로 남기고 run 을 두면 Hermes 에서는 끝까지 돌아 토큰을 쓰고, 그 결과를 받을 곳도 없다.
 */
class AgentRunnerSubmitFailureTest {

    private static final String API_BASE_URL = "http://agent-runtime.test/p/runner";
    private static final String PROFILE = "runner-profile";
    private static final String RUN_ID = "run-submitted";

    private final ContextAssembler contextAssembler = mock(ContextAssembler.class);
    private final HermesRunsClient hermes = mock(HermesRunsClient.class);
    private final ExecutionRecorder executions = mock(ExecutionRecorder.class);
    private final ModelTierService modelTiers = mock(ModelTierService.class);
    private final UserExecutionLimiter limiter = mock(UserExecutionLimiter.class);
    private final LostRunRelease lostRunRelease = mock(LostRunRelease.class);
    private final CurrentUser user = new CurrentUser(1L, "runner@example.com", "가", 1L, UserRole.MEMBER);
    private final Agent agent = Agent.of(
        "runner",
        "실행기",
        PROFILE,
        API_BASE_URL,
        CostMode.API,
        CredentialScope.DEDICATED,
        1L);
    private final AgentExecution started = mock(AgentExecution.class);
    private final AgentExecution failed = mock(AgentExecution.class);
    private AgentRunner runner;


    @BeforeEach
    void setUp() {
        when(contextAssembler.assemble(eq(user), any(), any(), anyBoolean())).thenReturn(new AssembledContext(null, 0));
        // 실제 조립을 쓰되 공통 지침은 줄이 없는 그룹의 기본값이다. mock 이라 생성자가 넣는 의존이 비어 있다
        ReflectionTestUtils.setField(contextAssembler, "sharedInstructions", TestContextAssemblers.sharedDefaults());
        ReflectionTestUtils.setField(contextAssembler, "profileInstructions", UserProfileInstructions.none());
        when(contextAssembler.withResponseInstructions(any(), any(), any(InstructionScope.class))).thenCallRealMethod();
        when(contextAssembler.withResponseInstructions(any(), any(), any(InstructionScope.class), anyBoolean())).thenCallRealMethod();
        when(contextAssembler.withResponseInstructions(any(), any(), any(InstructionScope.class), anyBoolean(), anyBoolean(), any())).thenCallRealMethod();
        when(contextAssembler.withResponseInstructions(any(), any(), any(InstructionScope.class), anyBoolean(), anyBoolean(), any(), anyBoolean()))
            .thenCallRealMethod();
        when(started.id()).thenReturn(3L);
        when(failed.id()).thenReturn(3L);
        when(failed.status()).thenReturn(ExecutionStatus.FAILED);
        when(modelTiers.resolve(any(), any(), any())).thenReturn(new ResolvedModelTier(ModelChoice.defaults(), null));
        when(modelTiers.resolveDelegated(any(), any(), any(), any())).thenReturn(new ResolvedModelTier(ModelChoice.defaults(), null));
        when(modelTiers.resolveAutomatic(any(), any(), any(), any())).thenReturn(new ResolvedModelTier(ModelChoice.defaults(), null));
        when(executions.start(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(started);
        when(executions.fail(any(), anyString())).thenReturn(failed);
        runner = new AgentRunner(
            contextAssembler,
            TestAgentRuntimes.hermes(hermes),
            lostRunRelease,
            executions,
            new ChildRunEvents(
                mock(AgentConnectorBindings.class),
                mock(ExecutionConnectorCalls.class),
                mock(AgentRuntimes.class),
                new BrowserToolSites(),
                executions,
                mock(ExecutionEventRecorder.class),
                mock(ExecutionProgress.class),
                mock(ExecutionEventRepository.class),
                mock(BackgroundTasks.class),
                mock(ApplicationEventPublisher.class),
                mock(ConversationRepository.class),
                mock(TransactionTemplate.class),
                mock(LiveRunEvents.class)),
            new DelegationOutput(LiveProperties.fixed(
                DelegationProperties.class,
                new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 100, Duration.ofSeconds(20), Duration.ZERO))),
            modelTiers,
            mock(DelegatedModelTiers.class),
            Clock.systemUTC(),
            limiter,
            mock(ProactiveCheckRepository.class),
            mock(AgentExecutionRepository.class),
            new TurnDate(Clock.systemUTC(), new ServiceTimeProperties("Asia/Seoul")),
            DeployIntakeTestSupport.receiving(),
            new ModelExecutionStart(TestAgentProfileChanges.lockedOn(agent), null, TestSharedQuotaGate.withQuotaLeft()),
            mock(PersonalRunFailures.class), mock(WorkMembership.class), mock(UnattendedOrigins.class),
            mock(FollowedModelTiers.class));
    }


    @Test
    @DisplayName("제출 뒤 run 번호를 적지 못하면 그 run 을 멈추고 FAILED 로 끝낸다")
    void stopsRunAndEndsFailedWhenRunIdCannotBeRecordedAfterSubmit() {
        when(hermes.submit(any())).thenReturn(RUN_ID);
        doThrow(new IllegalStateException("저장 실패")).when(executions).attachRunId(started, RUN_ID);

        AgentRun run = run();

        verify(hermes).stop(API_BASE_URL, PROFILE, RUN_ID);
        verify(limiter).holdUntilRemoteEnds(user.id(), started.id(), new RuntimeTarget(RuntimeKind.HERMES, API_BASE_URL, PROFILE), RUN_ID, true);
        verify(executions).fail(started, "ORCHESTRATION_STEP_FAILED");
        assertThat(run.execution()).isSameAs(failed);
        assertThat(run.result().succeeded()).isFalse();
        assertThat(run.result().errorCode()).isEqualTo("ORCHESTRATION_STEP_FAILED");
        verify(hermes, never()).awaitCompletion(any(), any(), any());
    }


    @Test
    @DisplayName("위임과 흐름의 실행도 보내기 전에 같은 profile 의 잃었을 수 있는 실행을 먼저 푼다")
    void releasesLostRunsBeforeSubmit() {
        when(hermes.submit(any())).thenReturn(RUN_ID);
        doThrow(new IllegalStateException("저장 실패")).when(executions).attachRunId(started, RUN_ID);

        run();

        InOrder order = inOrder(lostRunRelease, hermes);
        order.verify(lostRunRelease).beforeSubmit(any());
        order.verify(hermes).submit(any());
    }


    @Test
    @DisplayName("run 을 멈추지 못해도 실행은 FAILED 로 끝난다")
    void endsFailedEvenIfRunCannotBeStopped() {
        when(hermes.submit(any())).thenReturn(RUN_ID);
        doThrow(new IllegalStateException("저장 실패")).when(executions).attachRunId(started, RUN_ID);
        doThrow(new IllegalStateException("Hermes 에 닿지 못했다")).when(hermes).stop(API_BASE_URL, PROFILE, RUN_ID);

        AgentRun run = run();

        verify(executions).fail(started, "ORCHESTRATION_STEP_FAILED");
        assertThat(run.result().succeeded()).isFalse();
    }


    @Test
    @DisplayName("제출 자체가 실패하면 멈출 run 이 없다")
    void hasNoRunToStopWhenSubmitItselfFails() {
        when(hermes.submit(any())).thenThrow(new IllegalStateException("제출 실패"));

        AgentRun run = run();

        verify(hermes, never()).stop(any(), any(), any());
        verify(limiter, never()).holdUntilRemoteEnds(any(), any(), any(), any(), anyBoolean());
        verify(executions).fail(started, "ORCHESTRATION_STEP_FAILED");
        assertThat(run.result().succeeded()).isFalse();
    }


    @Test
    @DisplayName("기다리다 시간 초과로 끝나면 중지를 아직 보내지 않은 run 으로 사용자 자리를 쥐고 FAILED 로 끝낸다")
    void holdsUserSlotWithoutStopWhenAwaitTimesOut() {
        when(hermes.submit(any())).thenReturn(RUN_ID);
        when(hermes.awaitCompletion(any(), eq(RUN_ID), eq(RunWait.BACKGROUND)))
            .thenThrow(new ApiException(ErrorCode.HERMES_RUN_TIMEOUT, "the agent run did not finish in time"));

        AgentRun run = run();

        verify(limiter).holdUntilRemoteEnds(user.id(), started.id(), new RuntimeTarget(RuntimeKind.HERMES, API_BASE_URL, PROFILE), RUN_ID, false);
        verify(executions).fail(started, ErrorCode.HERMES_RUN_TIMEOUT.name());
        assertThat(run.result().errorCode()).isEqualTo(ErrorCode.HERMES_RUN_TIMEOUT.name());
    }


    @Test
    @DisplayName("단계 모델이 catalog에 없으면 chief 실행을 FAILED로 남기고 Hermes에 제출하지 않는다")
    void recordsFailedChiefWhenModelTierCannotBeResolved() {
        ApiException unavailable = new ApiException(ErrorCode.VALIDATION_FAILED, "the selected model is unavailable");
        when(modelTiers.resolveDelegated(any(), any(), any(), any())).thenThrow(unavailable);
        when(modelTiers.resolveAutomatic(any(), any(), any(), any())).thenThrow(unavailable);

        AgentRun run = run();

        verify(executions).fail(started, ErrorCode.VALIDATION_FAILED.name());
        verify(hermes, never()).submit(any());
        assertThat(run.execution()).isSameAs(failed);
        assertThat(run.result().errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED.name());
    }


    private AgentRun run() {
        return runner.run(
            user,
            Conversation.startedBy(user.id(), "대화", 2L, Instant.now()),
            agent,
            RunInput.of("일"),
            null,
            null,
            RunSession.fresh(),
            execution -> {
            },
            (execution, runId) -> {
            },
            () -> false,
            null,
            null);
    }
}
