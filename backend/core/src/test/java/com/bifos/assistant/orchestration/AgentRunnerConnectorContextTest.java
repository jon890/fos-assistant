package com.bifos.assistant.orchestration;

import com.bifos.assistant.chat.modelchoice.application.service.FollowedModelTiers;
import com.bifos.assistant.chat.FakeModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.chat.modelchoice.application.EvaluationModelPins;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.orchestration.delegation.application.dto.PickedModel;
import com.bifos.assistant.orchestration.delegation.application.dto.RunInput;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.testsupport.TestSharedQuotaGate;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.context.application.UserProfileInstructions;
import java.util.Map;
import java.util.Optional;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.testsupport.TestAgentProfileChanges;
import com.bifos.assistant.testsupport.TestContextAssemblers;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryAvailability;
import com.bifos.assistant.deploy.application.DeployIntakeTestSupport;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.testsupport.TestAgentRuntimes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.TurnDate;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.delegation.application.dto.AgentRun;
import com.bifos.assistant.orchestration.delegation.application.AgentRunner;
import com.bifos.assistant.orchestration.delegation.application.DelegationOutput;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.application.dto.ExecutionContextSnapshot;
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
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import java.time.Clock;
import java.util.List;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 위임 실행의 문맥과 모델, 실행 시각·답 기록 계약을 확인한다.
 */
class AgentRunnerConnectorContextTest {

    private static final String RUN_ID = "run-connector";
    private static final String MEMORY = "## 기억\n국수는 맵지 않게 먹는다";
    private static final String ADDITION = "이번 실행에만 주는 지시";
    private static final String ANSWER = "일정 두 건을 찾았다";

    private final ContextAssembler contextAssembler = mock(ContextAssembler.class);
    private final HermesRunsClient hermes = mock(HermesRunsClient.class);
    private final ExecutionRecorder executions = mock(ExecutionRecorder.class);
    private final ModelTierService modelTiers = mock(ModelTierService.class);
    private final ModelCategoryAvailability categories = mock(ModelCategoryAvailability.class);
    private final FakeModelSettingStore settings = new FakeModelSettingStore();
    private final ProactiveCheckRepository proactiveChecks = mock(ProactiveCheckRepository.class);
    private final AgentExecutionRepository executionRepository = mock(AgentExecutionRepository.class);
    private static final String DATE_LINE = "오늘은 2026년 10월 1일 목요일이다(한국 시간). " + TurnDate.NO_SEARCH;
    /** 한국 시간 아침 8시다. UTC 로는 전날이라 날짜 줄이 한국 날짜를 쓰는지 드러난다. */
    private static final Instant REQUEST_RECEIVED_AT = Instant.parse("2026-09-30T23:00:00Z");
    private final CurrentUser user = new CurrentUser(1L, "runner@example.com", "가", 1L, UserRole.MEMBER);
    private final UnattendedOrigins origins = mock(UnattendedOrigins.class);
    private final AgentExecution started = mock(AgentExecution.class);
    private final AgentExecution completed = mock(AgentExecution.class);
    private AgentRunner runner;


    @BeforeEach
    void setUp() {
        when(contextAssembler.assemble(eq(user), any(), any(), anyBoolean())).thenReturn(new AssembledContext(MEMORY, MEMORY.length()));
        // 실제 조립을 쓰되 공통 지침은 줄이 없는 그룹의 기본값이다. mock 이라 생성자가 넣는 의존이 비어 있다
        ReflectionTestUtils.setField(contextAssembler, "sharedInstructions", TestContextAssemblers.sharedDefaults());
        ReflectionTestUtils.setField(contextAssembler, "profileInstructions", UserProfileInstructions.none());
        when(contextAssembler.withResponseInstructions(any(), any(), any(InstructionScope.class))).thenCallRealMethod();
        when(contextAssembler.withResponseInstructions(any(), any(), any(InstructionScope.class), anyBoolean())).thenCallRealMethod();
        when(contextAssembler.withResponseInstructions(any(), any(), any(InstructionScope.class), anyBoolean(), anyBoolean(), any())).thenCallRealMethod();
        when(contextAssembler.withResponseInstructions(any(), any(), any(InstructionScope.class), anyBoolean(), anyBoolean(), any(), anyBoolean()))
            .thenCallRealMethod();
        when(started.id()).thenReturn(3L);
        when(completed.id()).thenReturn(3L);
        when(modelTiers.resolve(any(), any(), any())).thenReturn(new ResolvedModelTier(ModelChoice.defaults(), null));
        when(modelTiers.resolveDelegated(any(), any(), any(), any())).thenReturn(new ResolvedModelTier(ModelChoice.defaults(), null));
        when(modelTiers.resolveAutomatic(any(), any(), any(), any())).thenReturn(new ResolvedModelTier(ModelChoice.defaults(), null));
        when(modelTiers.resolveShared(any(), any(), any(), any())).thenReturn(new ResolvedModelTier(ModelChoice.defaults(), null));
        when(executions.start(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(started);
        when(executions.complete(any(), any(), any(), any())).thenReturn(completed);
        when(executions.complete(any(), any(), any(), any(), any())).thenReturn(completed);
        when(hermes.submit(any())).thenReturn(RUN_ID);
        when(hermes.awaitCompletion(any(), eq(RUN_ID), eq(RunWait.BACKGROUND)))
            .thenReturn(HermesRunResult.of(
                RUN_ID, "sess-1", "completed", ANSWER, "example-model", null, TokenUsage.empty()));
        runner = new AgentRunner(
            contextAssembler,
            TestAgentRuntimes.hermes(hermes),
            mock(LostRunRelease.class),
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
            new DelegatedModelTiers(settings, modelTiers, categories, mock(EvaluationModelPins.class), executionRepository, mock(ConversationRepository.class)),
            Clock.fixed(REQUEST_RECEIVED_AT, ZoneOffset.UTC),
            mock(UserExecutionLimiter.class),
            proactiveChecks,
            executionRepository,
            new TurnDate(Clock.fixed(REQUEST_RECEIVED_AT, ZoneOffset.UTC), new ServiceTimeProperties("Asia/Seoul")),
            DeployIntakeTestSupport.receiving(),
            starts,
            mock(PersonalRunFailures.class), mock(WorkMembership.class), origins,
            mock(FollowedModelTiers.class));
    }


    @Test
    @DisplayName("위임 실행은 해석한 단계 값을 보내고 요청·제출 시각을 기록한다")
    void sendsResolvedTierAndRecordsRequestAndSubmission() {
        ModelChoice choice = ModelChoice.of("openai-codex", "example-deep", "high");
        when(modelTiers.resolveDelegated(any(), any(), any(), any())).thenReturn(new ResolvedModelTier(choice, ModelTier.HIGH));
        when(modelTiers.resolveAutomatic(any(), any(), any(), any())).thenReturn(new ResolvedModelTier(choice, ModelTier.HIGH));
        when(modelTiers.resolveShared(any(), any(), any(), any())).thenReturn(new ResolvedModelTier(choice, ModelTier.HIGH));

        run(agent(), null, null);

        HermesRunCommand command = submitted();
        assertThat(command.provider()).isEqualTo(choice.provider());
        assertThat(command.model()).isEqualTo(choice.model());
        assertThat(command.reasoningEffort()).isEqualTo(choice.reasoningEffort());
        verify(executions)
            .start(
                same(user),
                any(),
                any(),
                any(),
                any(),
                any(),
                same(choice),
                any(),
                any(),
                any(),
                eq(ModelTier.HIGH),
                eq(REQUEST_RECEIVED_AT));
        verify(executions).markSubmitted(started);
        verify(executions, never()).markFirstDelta(any());
        var submissionOrder = inOrder(executions, hermes);
        submissionOrder.verify(executions).markSubmitted(started);
        submissionOrder.verify(hermes).submit(any());
    }


    @Test
    @DisplayName("일반 에이전트의 실행은 작업 글을 질문으로 넘겨 Memory 를 조립해 덧붙인 지시 앞에 보낸다")
    void sendsAssembledMemoryForOrdinaryAgent() {
        run(agent(), ADDITION, null);

        verify(contextAssembler).assemble(eq(user), any(), eq("일"), anyBoolean());
        String instructions = submitted().instructions();
        String turnOnly = "\n\n" + ADDITION + "\n\n" + DATE_LINE;
        assertThat(instructions).contains("GFM", MEMORY, "# 최신 정보와 출처").endsWith(turnOnly);
        assertThat(recordedSnapshot().contextChars()).isEqualTo(instructions.length() - turnOnly.length());
    }


    @Test
    @DisplayName("작업 글과 관련된 기억은 지침이 아니라 [맡은 작업] 표지를 둔 작업 글 앞에 붙여 보내고 글자 수에 센다")
    void sendsTurnMemoryBeforeTaskNotInInstructions() {
        String turnMemory = "[질문과 관련된 기억]\n아래는 관련 기억이다.\n\n- [7] 일정: 화요일은 바쁘다";
        when(contextAssembler.assemble(eq(user), any(), any(), anyBoolean()))
            .thenReturn(new AssembledContext(MEMORY, MEMORY.length(), List.of(), null, turnMemory));

        run(agent(), ADDITION, null);

        assertThat(submitted().input()).isEqualTo(turnMemory + "\n\n[맡은 작업]\n일");
        assertThat(submitted().instructions()).contains(MEMORY).doesNotContain("화요일은 바쁘다");
        assertThat(recordedSnapshot().contextChars()).isGreaterThanOrEqualTo(MEMORY.length() + turnMemory.length());
    }


    @Test
    @DisplayName("브리핑이 맡긴 자식은 공용 playbook 의 사이트 목록을 받지 않고, 다른 살펴보기가 맡긴 자식은 받는다")
    void leavesPlaybookListOutOfBriefingChild() {
        when(proactiveChecks.findByRootExecutionId(10L)).thenReturn(Optional.of(check(CheckTrigger.SCHEDULED)), Optional.of(check(CheckTrigger.BRIEFING)));

        runTreeChild();
        verify(contextAssembler).withResponseInstructions(any(), any(), any(InstructionScope.class), anyBoolean(), anyBoolean(), any(), eq(true));
        runTreeChild();

        verify(contextAssembler).withResponseInstructions(any(), any(), any(InstructionScope.class), anyBoolean(), anyBoolean(), any(), eq(false));
    }


    @Test
    @DisplayName("아침 8시에 살펴보기가 맡긴 자식은 질문 없이 Memory 를 읽고 지시가 한국 날짜로 끝나며, 기억을 남기는 지침과 이어서 할 일 절은 받지 않는다")
    void excludesRememberInstructionsFromProactiveChild() {
        when(proactiveChecks.findByRootExecutionId(10L)).thenReturn(Optional.of(check(CheckTrigger.SCHEDULED)));
        when(origins.viewOnly(10L)).thenReturn(true);

        runner.run(
            user,
            Conversation.startedBy(user.id(), "대화", 2L, Instant.now()),
            agent(),
            RunInput.of("일"),
            10L,
            10L,
            RunSession.fresh(),
            execution -> {
            },
            (execution, runId) -> {
            },
            () -> false,
            null,
            null);

        assertThat(submitted().instructions())
            .contains("GFM", MEMORY, UnattendedInstructions.SECTION)
            .doesNotContain("memory_remember", "# 딸린 기록 맞추기\n", "# 이어서 할 일\n", "# 최신 정보와 출처")
            .endsWith("\n\n" + DATE_LINE);
        verify(contextAssembler).assemble(eq(user), any(), isNull(), anyBoolean());
        verify(contextAssembler).withResponseInstructions(any(), any(), eq(InstructionScope.PROACTIVE));
    }


    @Test
    @DisplayName("사용자가 단추로 연 살펴보기가 맡긴 하위 실행은 보기만 하는 기준을 받지 않는다")
    void leavesChildOfManualCheckUnchanged() {
        when(proactiveChecks.findByRootExecutionId(10L)).thenReturn(Optional.of(check(CheckTrigger.MANUAL)));
        when(executionRepository.countUnattendedIn(List.of(10L))).thenReturn(1L);

        runChildOf(10L, false);

        assertThat(submitted().instructions()).doesNotContain(UnattendedInstructions.SECTION);
        assertThat(recordedSnapshot().viewOnly()).as("실행 줄에 적을 값").isFalse();
    }


    @Test
    @DisplayName("예약 작업이 스킬 명령으로 바로 맡긴 실행은 루트가 없어도 보기만 하는 기준을 받는다")
    void tellsScheduledSkillRunToOnlyView() {
        runChildOf(null, true);

        assertThat(submitted().instructions()).contains(UnattendedInstructions.SECTION);
    }


    @Test
    @DisplayName("보기만 하는 실행이 맡긴 하위 실행은 트리에 무인 표시가 없어도 같은 기준을 받고 실행 줄에 적는다")
    void childInheritsViewOnlyFromParent() {
        when(origins.viewOnly(10L)).thenReturn(true);

        runChildOf(10L, false);

        assertThat(submitted().instructions()).contains(UnattendedInstructions.SECTION);
        assertThat(recordedSnapshot().viewOnly()).as("실행 줄에 적을 값").isTrue();
    }


    @Test
    @DisplayName("공용 부모가 맡긴 일은 도는 실행의 일부로, 자기 구독 부모가 맡긴 일은 한도를 볼 일로 시작한다")
    void separatesChildOfPersonalParent() {
        for (var expected : Map.of(QuotaScope.SHARED, StartKind.PART_OF_RUN, QuotaScope.PERSONAL, StartKind.DELEGATED_FROM_PERSONAL).entrySet()) {
            AgentExecution parent = mock(AgentExecution.class);
            when(parent.quotaScope()).thenReturn(expected.getKey());
            when(executionRepository.findById(10L)).thenReturn(Optional.of(parent));
            clearInvocations(starts);

            runChildOf(10L, false);

            verify(starts).start(any(), any(), eq(expected.getValue()), isNull(), any(), any());
        }
    }


    private static ProactiveCheck check(CheckTrigger trigger) {
        return ProactiveCheck.started(1L, 2L, 3L, trigger, true, Instant.now());
    }


    private void runChildOf(Long rootId, boolean unattended) {
        runner.run(
            user,
            Conversation.startedBy(user.id(), "대화", 2L, Instant.now()),
            agent(),
            RunInput.of("일"),
            rootId,
            rootId,
            RunSession.fresh(),
            execution -> {
            },
            (execution, runId) -> {
            },
            () -> false,
            null,
            null,
            null,
            unattended,
            false,
            null,
            new RunOrigin(unattended, unattended, false),
            StartKind.PART_OF_RUN);
    }


    @Test
    @DisplayName("아침 8시에 예약 작업이 맡긴 자식은 기억 지침을 받고 지시가 한국 날짜로 끝나며, 이어서 할 일 절과 최신 정보와 출처 절은 받지 않는다")
    void excludesSearchInstructionsFromScheduledChild() {
        when(executionRepository.countUnattendedIn(List.of(10L))).thenReturn(1L);
        when(origins.viewOnly(10L)).thenReturn(true);

        runner.run(
            user,
            Conversation.startedBy(user.id(), "대화", 2L, Instant.now()),
            agent(),
            RunInput.of("일"),
            10L,
            10L,
            RunSession.fresh(),
            execution -> {
            },
            (execution, runId) -> {
            },
            () -> false,
            null,
            null);

        assertThat(submitted().instructions())
            .contains("GFM", "memory_remember", UnattendedInstructions.SECTION)
            .doesNotContain("# 딸린 기록 맞추기\n", "# 이어서 할 일\n", "# 최신 정보와 출처")
            .endsWith("\n\n" + DATE_LINE);
        verify(contextAssembler).withResponseInstructions(any(), any(), eq(InstructionScope.SCHEDULED));
    }


    @Test
    @DisplayName("대화 트리의 자식은 덧붙인 지시가 없어도 최신 정보와 출처 절과 날짜 줄을 받고, 이어서 할 일 절은 받지 않는다")
    void addsSearchInstructionsAndDateToConversationChild() {
        runner.run(
            user,
            Conversation.startedBy(user.id(), "대화", 2L, Instant.now()),
            agent(),
            RunInput.of("일"),
            10L,
            10L,
            RunSession.fresh(),
            execution -> {
            },
            (execution, runId) -> {
            },
            () -> false,
            null,
            null);

        assertThat(submitted().instructions()).contains("# 최신 정보와 출처", "memory_remember").doesNotContain("# 딸린 기록 맞추기\n", "# 이어서 할 일\n", UnattendedInstructions.SECTION).endsWith("\n\n" + DATE_LINE);
        verify(contextAssembler).withResponseInstructions(any(), any(), eq(InstructionScope.CONVERSATION));
    }


    @Test
    @DisplayName("위임 실행이 성공하면 조립한 Memory와 답을 실행 기록에 남긴다")
    void recordsAnswerAsOutputTextForDelegatedRun() {
        // 실행 시작이 잠금 안에서 다시 읽은 에이전트로 실행을 기록한다.
        Agent agent = LOCKED_AGENT;
        DelegationKey key = DelegationKey.of("parent-profile", "fos-root", "fos-root", "call_1");

        AgentRun run = run(agent, null, key);

        verify(contextAssembler).assemble(eq(user), any(), any(), anyBoolean());
        assertThat(submitted().instructions()).contains("GFM", MEMORY);
        verify(executions).complete(same(started), same(agent), any(), any(), eq(ANSWER));
        assertThat(run.execution()).isSameAs(completed);
        assertThat(run.result().succeeded()).as("위임 실행의 성공 여부").isTrue();
        assertThat(run.result().output()).as("위임 실행의 답").isEqualTo(ANSWER);
    }


    private HermesRunCommand submitted() {
        ArgumentCaptor<HermesRunCommand> command = ArgumentCaptor.forClass(HermesRunCommand.class);
        verify(hermes).submit(command.capture());
        return command.getValue();
    }


    private ExecutionContextSnapshot recordedSnapshot() {
        ArgumentCaptor<ExecutionContextSnapshot> snapshot = ArgumentCaptor.forClass(ExecutionContextSnapshot.class);
        verify(executions)
            .start(any(), any(), any(), any(), any(), snapshot.capture(), any(), any(), any(), any(), any(), any());
        return snapshot.getValue();
    }


    @Test
    @DisplayName("예약 작업이 연 맡김은 단계가 있든 없든 사용자 기본 범주를 보는 자동 해석을 쓴다")
    void unattendedRunsResolveAutomatic() {
        runWith(null, ModelTier.HIGH, false);
        runWith(null, null, true);

        verify(modelTiers).resolveAutomatic(any(), any(), any(), eq(ModelTier.HIGH));
        verify(modelTiers).resolveAutomatic(any(), any(), any(), isNull());
        verify(modelTiers, never()).resolveDelegated(any(), any(), any(), any());
    }


    @Test
    @DisplayName("부모가 개인 구독 provider 로 돌았으면 그 범주와 단계를 자식 해석에 넘긴다")
    void parentPersonalCategoryIsInherited() {
        AgentExecution parent = mock(AgentExecution.class);
        when(parent.provider()).thenReturn("personal-provider");
        when(parent.modelTier()).thenReturn("PRO");
        when(executionRepository.findById(7L)).thenReturn(Optional.of(parent));
        when(categories.categoryOfProvider("personal-provider")).thenReturn(Optional.of("personal-sub"));

        runWith(7L, null, false);

        verify(modelTiers).resolveDelegated(any(), any(), any(), eq(new CategoryChoice("personal-sub", ModelTier.PRO)));
    }


    @Test
    @DisplayName("단계 없이 profile 의 기본 모델로 돈 부모가 맡긴 실행은 provider 가 개인 구독이어도 공용 범주로 풀어 부모와 같은 모델로 돈다")
    void parentWithoutTierKeepsSharedCategory() {
        AgentExecution parent = mock(AgentExecution.class);
        when(parent.provider()).thenReturn("personal-provider");
        when(parent.model()).thenReturn("personal-mid");
        when(executionRepository.findById(9L)).thenReturn(Optional.of(parent));
        when(categories.categoryOfProvider("personal-provider")).thenReturn(Optional.of("personal-sub"));
        when(modelTiers.resolveDelegated(any(), any(), any(), any()))
            .thenReturn(new ResolvedModelTier(ModelChoice.of("personal-provider", "personal-fast", null), ModelTier.INSTANT));
        when(modelTiers.resolveShared(any(), any(), any(), any()))
            .thenReturn(new ResolvedModelTier(ModelChoice.of("personal-provider", "personal-mid", null), null));

        runWith(9L, null, false);

        assertThat(submitted().provider()).isEqualTo(parent.provider());
        assertThat(submitted().model()).isEqualTo(parent.model());
        verify(modelTiers).resolveShared(any(), any(), any(), isNull());
        verify(modelTiers, never()).resolveDelegated(any(), any(), any(), any());
    }


    @Test
    @DisplayName("부모가 공용 provider 로 돌았으면 공용 범주로 해석하고 부모 없는 사람의 맡김은 대화의 범주를 따른다")
    void sharedParentAndUnparentedRuns() {
        AgentExecution parent = mock(AgentExecution.class);
        when(parent.provider()).thenReturn("openai-codex");
        when(parent.modelTier()).thenReturn("HIGH");
        when(executionRepository.findById(8L)).thenReturn(Optional.of(parent));
        when(categories.categoryOfProvider("openai-codex")).thenReturn(Optional.empty());

        runWith(8L, null, false);
        runWith(null, null, false);

        verify(modelTiers).resolveShared(any(), any(), any(), eq(ModelTier.HIGH));
        verify(modelTiers).resolveDelegated(any(), any(), any(), isNull());
    }


    @Test
    @DisplayName("맡기며 고른 단계는 부모의 공용 범주에서 풀고, 예약 작업의 단계가 있어도 고른 단계가 먼저다")
    void pickedTierResolvesInParentCategory() {
        AgentExecution parent = mock(AgentExecution.class);
        when(parent.provider()).thenReturn("openai-codex");
        when(parent.modelTier()).thenReturn("HIGH");
        when(executionRepository.findById(8L)).thenReturn(Optional.of(parent));
        when(categories.categoryOfProvider("openai-codex")).thenReturn(Optional.empty());
        settings.tiers(new ModelSetting.Stop(ModelTier.INSTANT, "openai-codex", "example-fast", null));

        runWith(8L, RunInput.of("일").on(PickedModel.of(ModelTier.INSTANT)), null, false);
        runWith(8L, RunInput.of("일").on(PickedModel.of(ModelTier.INSTANT)), ModelTier.HIGH, true);

        verify(modelTiers, times(2)).resolveShared(any(), any(), any(), eq(ModelTier.INSTANT));
        verify(modelTiers, never()).resolveAutomatic(any(), any(), any(), any());
    }


    private void runWith(Long parentExecutionId, ModelTier tier, boolean unattended) {
        runWith(parentExecutionId, RunInput.of("일"), tier, unattended);
    }


    private void runWith(Long parentExecutionId, RunInput input, ModelTier tier, boolean unattended) {
        runner.run(
            user,
            Conversation.startedBy(user.id(), "대화", 2L, Instant.now()),
            agent(),
            input,
            parentExecutionId,
            parentExecutionId,
            RunSession.fresh(),
            execution -> {
            },
            (execution, runId) -> {
            },
            () -> false,
            null,
            null,
            tier,
            unattended,
            false,
            null,
            new RunOrigin(false, false, false),
            StartKind.PART_OF_RUN);
    }


    /** 실행 시작이 잠금 안에서 다시 읽는 에이전트다. */
    private static final Agent LOCKED_AGENT = agent();
    private final ModelExecutionStart starts = spy(new ModelExecutionStart(TestAgentProfileChanges.lockedOn(LOCKED_AGENT), null, TestSharedQuotaGate.withQuotaLeft()));


    private static Agent agent() {
        return Agent.of(
            "runner",
            "실행기",
            "runner-profile",
            "http://agent-runtime.test/p/runner",
            CostMode.API,
            CredentialScope.DEDICATED,
            1L);
    }


    private void runTreeChild() {
        runner.run(user, Conversation.startedBy(user.id(), "대화", 2L, Instant.now()), agent(), RunInput.of("일"), 10L, 10L, RunSession.fresh(),
            execution -> {
            },
            (execution, runId) -> {
            },
            () -> false,
            null,
            null);
    }


    private AgentRun run(Agent agent, String instructionAddition, DelegationKey delegationKey) {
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
            instructionAddition == null ? null : set -> instructionAddition,
            delegationKey);
    }
}
