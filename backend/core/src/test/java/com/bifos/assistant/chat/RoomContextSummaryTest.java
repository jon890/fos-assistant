package com.bifos.assistant.chat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.ConversationSessions;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.room.application.RoomContext;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.ConversationSessionExecutions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 날짜가 바뀐 기본 대화의 요약을 개인 구독 범주로 돌릴 때의 실패 처리를 확인한다. */
class RoomContextSummaryTest {

    private static final CurrentUser USER = new CurrentUser(1L, "member@example.com", "사용자", 10L, UserRole.MEMBER);

    private static final Instant NOW = Instant.parse("2026-01-02T03:00:00Z");


    @Test
    @DisplayName("개인 구독 범주의 요약이 실패하면 실패 처리를 부르고, 30분 안의 다음 메시지는 요약을 다시 시도하지 않는다")
    void failedPersonalSummaryIsNotRetriedRightAway() {
        ConversationSessionExecutions executionRows = mock(ConversationSessionExecutions.class);
        ExecutionRecorder executions = mock(ExecutionRecorder.class);
        ModelExecutionStart starts = mock(ModelExecutionStart.class);
        ModelTierService tiers = mock(ModelTierService.class);
        PersonalRunFailures failures = mock(PersonalRunFailures.class);
        AgentRuntimes runtimes = mock(AgentRuntimes.class);
        AgentRuntime runtime = mock(AgentRuntime.class);
        Clock clock = mock(Clock.class);
        ServiceTimeProperties serviceTime = mock(ServiceTimeProperties.class);
        Agent agent = mock(Agent.class);
        Conversation conversation = mock(Conversation.class);
        RunResult failed = mock(RunResult.class);
        when(serviceTime.zone()).thenReturn(ZoneId.of("Asia/Seoul"));
        when(clock.instant()).thenReturn(NOW);
        when(conversation.id()).thenReturn(7L);
        when(conversation.purpose()).thenReturn(ConversationPurpose.ROOM);
        when(conversation.hermesRootSessionId()).thenReturn("root");
        when(conversation.hermesSessionId()).thenReturn("session");
        when(executionRows.findFirstRootStartedAt(7L, "root")).thenReturn(NOW.minus(Duration.ofDays(1)));
        when(agent.runtimeTarget()).thenReturn(mock(RuntimeTarget.class));
        when(executions.startDetached(any(), any(), any(), any())).thenReturn(mock(AgentExecution.class));
        when(tiers.resolveAutomatic(any(), any(), any(), any())).thenReturn(new ResolvedModelTier(
            ModelChoice.of("personal-provider", "personal-model", "medium"), ModelTier.MEDIUM, "personal-sub"));
        when(starts.start(eq(USER), eq(agent), any(), any())).thenAnswer(call -> {
            Function<Agent, ResolvedModelTier> resolve = call.getArgument(2);
            BiFunction<Agent, ResolvedModelTier, AgentExecution> begin = call.getArgument(3);
            ResolvedModelTier resolved = resolve.apply(agent);
            return new StartedModelExecution<>(resolved, begin.apply(agent, resolved));
        });
        when(runtimes.of(any())).thenReturn(runtime);
        when(runtime.submit(any())).thenReturn("run");
        when(runtime.awaitCompletion(any(), eq("run"))).thenReturn(failed);
        RoomContext room = new RoomContext(executionRows, executions, mock(ChatMessageRepository.class), mock(ConversationSessions.class), tiers,
            starts, failures, runtimes, mock(LostRunRelease.class), mock(UserExecutionLimiter.class), clock, serviceTime,
            mock(DeployIntake.class));

        room.rollIfNewDay(USER, agent, conversation, notice -> {
        });
        room.rollIfNewDay(USER, agent, conversation, notice -> {
        });

        verify(runtime, times(1)).submit(any());
        verify(failures, times(1)).handle(any(), any(), eq(failed));

        when(clock.instant()).thenReturn(NOW.plus(Duration.ofMinutes(31)));
        room.rollIfNewDay(USER, agent, conversation, notice -> {
        });

        verify(runtime, times(2)).submit(any());
    }
}
