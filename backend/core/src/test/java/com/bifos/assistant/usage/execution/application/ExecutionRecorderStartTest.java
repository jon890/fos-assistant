package com.bifos.assistant.usage.execution.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.application.dto.ExecutionContextSnapshot;
import com.bifos.assistant.usage.execution.application.port.SubtaskSlots;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.ExecutionConversation;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.domain.type.ReasoningEffortSource;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionObservationRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 실행을 시작할 때 어느 한도로 세고 어떤 칸을 적는지 본다. */
class ExecutionRecorderStartTest {

    private static final Instant NOW = Instant.parse("2026-12-26T00:00:00Z");
    private static final Instant RECEIVED = NOW.minusSeconds(3);
    private static final long USER = 7L;
    private static final long PARENT = 20L;
    private static final long ROOT = 10L;
    private static final long SUBTASK = 5L;
    private static final long SAVED = 99L;
    private static final CurrentUser MEMBER = new CurrentUser(USER, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final ExecutionConversation CONVERSATION = new ExecutionConversation(3L);
    private static final DelegationKey KEY = new DelegationKey("a".repeat(64));
    private static final ModelChoice CHOICE = ModelChoice.of("p1", "m1", "high");
    private static final ExecutionContextSnapshot CONTEXT = new ExecutionContextSnapshot(12L, "print", "hash", 2, List.of(), true, false, QuotaScope.SHARED, null);

    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final UserExecutionLimiter limiter = mock(UserExecutionLimiter.class);
    private final ExecutionContextSourceWriter contextSources = mock(ExecutionContextSourceWriter.class);
    private final SubtaskExecutionRepository subtasks = mock(SubtaskExecutionRepository.class);
    private final SubtaskSlots slots = mock(SubtaskSlots.class);
    private final Agent agent = mock(Agent.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ExecutionRecorder recorder = new ExecutionRecorder(
        clock, executions,
        new ExecutionStarter(
            clock, executions, limiter, contextSources, subtasks, slots, new TransactionTemplate(mock(PlatformTransactionManager.class))),
        mock(ExecutionCompletionRecorder.class), mock(ExecutionObservationRepository.class));


    @BeforeEach
    void setUp() {
        when(agent.id()).thenReturn(4L);
        when(agent.costMode()).thenReturn(CostMode.SUBSCRIPTION);
        when(agent.runtimeTarget()).thenReturn(new RuntimeTarget(RuntimeKind.HERMES, "location", "unit"));
        when(limiter.underUserLock(eq(USER), any())).thenAnswer(call -> call.<Supplier<Object>>getArgument(1).get());
        when(limiter.admit(eq(USER), any(), any(), any())).thenAnswer(call -> call.<Supplier<Object>>getArgument(3).get());
        when(executions.save(any())).thenAnswer(call -> {
            ReflectionTestUtils.setField(call.<Object>getArgument(0), "id", SAVED);
            return call.getArgument(0);
        });
        when(subtasks.findSubtaskId(anyLong())).thenReturn(null);
    }


    @Test
    @DisplayName("대화만 있으면 사용자 잠금을 따로 잡지 않고 대화 turn 의 루트로 센다")
    void conversationIsTurnRoot() {
        recorder.start(MEMBER, CONVERSATION, agent, null, null, CONTEXT);
        assertThat(admission()).isEqualTo(ExecutionAdmission.TURN_ROOT);
        verify(limiter, never()).underUserLock(any(), any());
    }


    @Test
    @DisplayName("대화 없이 도는 실행은 백그라운드로 세고 사람이 시작하지 않은 일로 적는다")
    void detachedIsBackground() {
        AgentExecution started = recorder.startDetached(MEMBER, agent, CHOICE, ModelTier.INSTANT, QuotaScope.PERSONAL);

        assertThat(admission()).isEqualTo(ExecutionAdmission.BACKGROUND);
        assertThat(started.conversationId()).isNull();
        assertThat(started.contextChars()).isZero();
        assertThat(started.startedFromUnattendedWork(id -> Optional.empty())).isTrue();
        assertThat(started.quotaScope()).isEqualTo(QuotaScope.PERSONAL);
        assertThat(started.modelTier()).isEqualTo("INSTANT");
    }


    @Test
    @DisplayName("부른 쪽이 한도 자리와 session 을 정한 대화 없는 실행은 그 값을 그대로 쓴다")
    void detachedKeepsGivenAdmission() {
        AgentExecution started = recorder.startDetached(
            MEMBER, agent, CHOICE, null, "session", ExecutionAdmission.CHILD, null);

        assertThat(admission()).isEqualTo(ExecutionAdmission.CHILD);
        assertThat(started.hermesSessionId()).isEqualTo("session");
    }


    @Test
    @DisplayName("부모 없이 위임 키가 있는 대화 실행은 자식처럼 센다")
    void delegatedWithoutParentIsChild() {
        AgentExecution started = recorder.start(MEMBER, CONVERSATION, agent, null, null, CONTEXT, CHOICE, null, null, KEY);

        assertThat(admission()).isEqualTo(ExecutionAdmission.CHILD);
        assertThat(started.delegationKey()).isEqualTo(KEY.value());
    }


    @Test
    @DisplayName("카드 뒤에 이어 가는 답은 카드를 띄운 답의 브라우저를 쓰고, 이어 간 답을 다시 이어도 처음 답의 브라우저를 쓴다")
    void continuationKeepsFirstBrowserWork() {
        stored(ROOT, AgentExecution.builder().build());
        AgentExecution first = recorder.start(MEMBER, CONVERSATION, agent, null, null, CONTEXT.continuingBrowserOf(ROOT));
        assertThat(AgentExecution.browserWork(first)).isEqualTo("turn:" + ROOT);
        when(executions.findById(SAVED)).thenReturn(Optional.of(first));

        AgentExecution second = recorder.start(MEMBER, CONVERSATION, agent, null, null, CONTEXT.continuingBrowserOf(SAVED));

        assertThat(AgentExecution.browserWork(second)).isEqualTo("turn:" + ROOT);
    }


    @Test
    @DisplayName("이어 가는 답이 맡긴 실행은 같은 브라우저를 쓰고, 새 답이 맡긴 실행은 자기 답의 브라우저를 쓴다")
    void childFollowsParentBrowserWork() {
        stored(PARENT, AgentExecution.builder().browserWorkKey("turn:3").build());
        assertThat(AgentExecution.browserWork(recorder.start(MEMBER, CONVERSATION, agent, PARENT, PARENT, CONTEXT))).isEqualTo("turn:3");

        stored(PARENT, AgentExecution.builder().build());
        AgentExecution child = recorder.start(MEMBER, CONVERSATION, agent, PARENT, PARENT, CONTEXT);
        assertThat(AgentExecution.browserWork(child)).isEqualTo("turn:" + PARENT);
        assertThat(child.browserWorkKey()).as("이어받지 않은 일은 적지 않는다").isNull();
    }


    @Test
    @DisplayName("하위 작업의 실행을 잇는 대화의 답은 하위 작업의 브라우저 열쇠를 쓰지 않는다")
    void continuationOfSubtaskUsesOwnWork() {
        AgentExecution inSubtask = AgentExecution.builder().build();
        ReflectionTestUtils.setField(inSubtask, "subtaskId", SUBTASK);
        stored(ROOT, inSubtask);

        AgentExecution continued = recorder.start(MEMBER, CONVERSATION, agent, null, null, CONTEXT.continuingBrowserOf(ROOT));

        assertThat(AgentExecution.browserWork(inSubtask)).isEqualTo("subtask:" + SUBTASK);
        assertThat(AgentExecution.browserWork(continued)).isEqualTo("turn:" + SAVED);
    }


    @Test
    @DisplayName("부모가 있고 하위 작업에 딸리지 않았으면 자식으로 센다")
    void parentMakesChild() {
        recorder.start(MEMBER, CONVERSATION, agent, PARENT, ROOT, CONTEXT);
        assertThat(admission()).isEqualTo(ExecutionAdmission.CHILD);
    }


    @Test
    @DisplayName("루트 실행이 매일 깨우기의 대화에 속하면 자식을 백그라운드 자식으로 센다")
    void childOfBackgroundConversation() {
        AgentExecution root = AgentExecution.builder().conversationId(8L).build();
        when(executions.findById(ROOT)).thenReturn(Optional.of(root));
        when(limiter.isBackgroundConversation(8L)).thenReturn(true);

        recorder.start(MEMBER, CONVERSATION, agent, PARENT, ROOT, CONTEXT);

        assertThat(admission()).isEqualTo(ExecutionAdmission.BACKGROUND_CHILD);
    }


    @Test
    @DisplayName("부모가 하위 작업에 딸렸으면 사용자 잠금 안에서 하위 작업 자리를 보고 같은 하위 작업을 새 줄에 적는다")
    void childInheritsSubtask() {
        when(subtasks.findSubtaskId(PARENT)).thenReturn(SUBTASK);
        when(slots.full(USER, SUBTASK)).thenReturn(true);

        recorder.start(MEMBER, CONVERSATION, agent, PARENT, ROOT, CONTEXT);

        assertThat(admission()).isEqualTo(ExecutionAdmission.SUBTASK_DESCENDANT);
        ArgumentCaptor<BooleanSupplier> full = ArgumentCaptor.captor();
        verify(limiter).admit(eq(USER), any(), full.capture(), any());
        assertThat(full.getValue().getAsBoolean()).isTrue();
        InOrder order = inOrder(limiter, subtasks, executions, contextSources);
        order.verify(limiter).underUserLock(eq(USER), any());
        order.verify(subtasks).findSubtaskId(PARENT);
        order.verify(executions).save(any());
        order.verify(subtasks).assign(SAVED, SUBTASK);
        order.verify(contextSources).write(SAVED, List.of());
    }


    @Test
    @DisplayName("부모 없이 이어 가는 손자는 받은 하위 작업에 딸리고 하위 작업 안의 위임으로 센다")
    void resumedGrandchild() {
        AgentExecution started = recorder.resumeUnparentedGrandchild(
            MEMBER, CONVERSATION, agent, CONTEXT, CHOICE, "session", KEY, ModelTier.INSTANT, RECEIVED, SUBTASK);

        assertThat(admission()).isEqualTo(ExecutionAdmission.SUBTASK_DESCENDANT);
        assertThat(started.parentExecutionId()).isNull();
        assertThat(started.requestReceivedAt()).isEqualTo(RECEIVED);
        verify(subtasks).assign(SAVED, SUBTASK);
    }


    @Test
    @DisplayName("로그인 판단은 원래 실행의 트리에 들지만 하위 작업에는 딸리지 않고, 원래 실행이 평가면 평가로 적는다")
    void judgmentStaysOutsideSubtask() {
        AgentExecution origin = AgentExecution.builder()
            .rootExecutionId(ROOT).fromUnattendedWork(false).quotaScope(QuotaScope.EVALUATION).build();
        ReflectionTestUtils.setField(origin, "id", PARENT);
        when(executions.findById(PARENT)).thenReturn(Optional.of(origin));

        AgentExecution started = recorder.startJudgment(
            MEMBER, agent, CHOICE, ModelTier.INSTANT, "session", ExecutionAdmission.BACKGROUND, origin, QuotaScope.SHARED);

        assertThat(admission()).isEqualTo(ExecutionAdmission.BACKGROUND);
        assertThat(started.parentExecutionId()).isEqualTo(PARENT);
        assertThat(started.rootExecutionId()).isEqualTo(ROOT);
        assertThat(started.conversationId()).isNull();
        assertThat(started.startedFromUnattendedWork(id -> Optional.empty())).isFalse();
        assertThat(started.quotaScope()).isEqualTo(QuotaScope.EVALUATION);
        verify(limiter).underUserLock(eq(USER), any());
        verify(subtasks, never()).findSubtaskId(any());
        verify(subtasks, never()).assign(any(), any());
    }


    @Test
    @DisplayName("시작한 실행 줄에 받은 값과 에이전트의 실행 단위를 모두 적는다")
    void writesEveryStartColumn() {
        AgentExecution started = recorder.start(
            MEMBER, CONVERSATION, agent, PARENT, ROOT, CONTEXT, CHOICE, 30L, "session", KEY, ModelTier.INSTANT, RECEIVED);

        AgentExecution expected = AgentExecution.builder()
            .userId(USER).conversationId(3L).agentId(4L).profileName("unit").runtime(RuntimeKind.HERMES)
            .costMode(CostMode.SUBSCRIPTION).startedAt(NOW).hermesSessionId("session").delegationKey(KEY.value())
            .parentExecutionId(PARENT).rootExecutionId(ROOT).retryOfExecutionId(30L).provider("p1").model("m1")
            .reasoningEffort("high").reasoningEffortSource(ReasoningEffortSource.REQUESTED).modelTier("INSTANT")
            .requestReceivedAt(RECEIVED).contextChars(12L).contextOmittedItems(2).runtimeFingerprint("print")
            .instructionsHash("hash").fromUnattendedWork(true).viewOnly(false).quotaScope(QuotaScope.SHARED)
            .status(ExecutionStatus.RUNNING).build();
        ReflectionTestUtils.setField(expected, "id", SAVED);
        assertThat(started).usingRecursiveComparison().isEqualTo(expected);
    }


    @Test
    @DisplayName("고른 모델이 없으면 모델 칸을 비우고 effort 의 출처를 모름으로 적는다")
    void withoutRequestedModel() {
        AgentExecution started = recorder.start(MEMBER, CONVERSATION, agent, null, null, CONTEXT);

        assertThat(started.provider()).isNull();
        assertThat(started.model()).isNull();
        assertThat(started.reasoningEffortSource()).isEqualTo(ReasoningEffortSource.UNKNOWN);
        assertThat(started.modelTier()).isNull();
    }


    @Test
    @DisplayName("사용자 한도에 닿으면 실행 줄과 문맥 출처를 만들지 않고 거절을 그대로 올린다")
    void rejectedStartLeavesNothing() {
        RuntimeException busy = new IllegalStateException("자리가 없다");
        when(limiter.admit(eq(USER), any(), any(), any())).thenThrow(busy);

        assertThatThrownBy(() -> recorder.start(MEMBER, CONVERSATION, agent, null, null, CONTEXT)).isSameAs(busy);

        verify(executions, never()).save(any());
        verify(contextSources, never()).write(any(), any());
    }


    private ExecutionAdmission admission() {
        ArgumentCaptor<ExecutionAdmission> admission = ArgumentCaptor.captor();
        verify(limiter).admit(eq(USER), admission.capture(), any(), any());
        return admission.getValue();
    }


    private void stored(long id, AgentExecution execution) {
        ReflectionTestUtils.setField(execution, "id", id);
        when(executions.findById(id)).thenReturn(Optional.of(execution));
    }
}
