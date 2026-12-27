package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.client.HermesSessionFilesClient;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunLookup;
import com.bifos.assistant.runtime.application.dto.SubagentSessionLookup;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.SubagentSessionUsage;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestHermesProperties;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** 판단 실행의 Hermes session 과 기록 파일을 둘 다 지웠을 때만 지운 때를 적고, 남은 줄은 점검이 다시 지우는지 본다(in-chat-login 설계 「실패와 일관성」). */
class LoginJudgePurgeTest {

    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");
    private static final RuntimeTarget HERMES = new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "dad");

    private final LoginJudgeExecutions judges = mock(LoginJudgeExecutions.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final AgentService agents = mock(AgentService.class);
    private final HermesSessionBindingRepository bindings = mock(HermesSessionBindingRepository.class);
    private final AgentRuntimes runtimes = mock(AgentRuntimes.class);
    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private final HermesSessionFilesClient files = mock(HermesSessionFilesClient.class);
    private final HermesProperties hermes = TestHermesProperties.of("/keys", "https://hermes-dashboard.example.com", "token", "http://hermes",
        Duration.ofMillis(10), Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1));
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final LoginJudgePurge purge = new LoginJudgePurge(judges, executions, agents, bindings, runtimes, files, hermes, Clock.fixed(NOW, ZoneOffset.UTC), transactions);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final Agent agent = mock(Agent.class);


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(execution.id()).thenReturn(90L);
        when(execution.agentId()).thenReturn(3L);
        when(execution.hermesSessionId()).thenReturn("login-judge-x");
        when(execution.runtime()).thenReturn(RuntimeKind.HERMES);
        when(execution.profileName()).thenReturn("dad");
        when(agent.runtimeTargetOf(RuntimeKind.HERMES, "dad")).thenReturn(HERMES);
        when(agent.runtimeTarget()).thenReturn(new RuntimeTarget(RuntimeKind.ACP, "acp", "changed"));
        when(runtimes.of(HERMES)).thenReturn(runtime);
        when(runtime.lookupSubagentSession(eq(HERMES), anyString())).thenReturn(SubagentSessionLookup.unavailable());
        doAnswer(call -> {
            ((Consumer<TransactionStatus>)call.getArgument(0)).accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
    }


    @Test
    @DisplayName("에이전트의 런타임이 바뀌어도 실행이 돈 곳에서 session 과 기록 파일을 모두 지우면 지운 때를 적는다")
    void marksAfterBothDeletes() {
        when(files.delete("dad", "login-judge-x")).thenReturn(true);

        assertThat(purge.purge(execution, agent)).isTrue();

        verify(runtime).deleteSession(HERMES, "login-judge-x");
        verify(judges).markPurged(90L);
    }


    @Test
    @DisplayName("기록 파일을 지우지 못했거나 session 지우기가 실패하면 적지 않아 점검이 다시 지운다")
    void leavesRowWhenAnyDeleteFails() {
        when(files.delete("dad", "login-judge-x")).thenReturn(false);
        assertThat(purge.purge(execution, agent)).isFalse();

        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down")).when(runtime).deleteSession(HERMES, "login-judge-x");
        assertThat(purge.purge(execution, agent)).isFalse();

        verify(judges, never()).markPurged(90L);
    }


    @Test
    @DisplayName("바로 지우기는 지운 때를 적지 않아 점검이 한 번 더 지운다")
    void purgeNowLeavesTheRowForTheSweep() {
        when(files.delete("dad", "login-judge-x")).thenReturn(true);

        purge.purgeNow(execution, agent);

        verify(runtime).deleteSession(HERMES, "login-judge-x");
        verify(judges, never()).markPurged(90L);
    }


    @Test
    @DisplayName("판단이 만든 하위 session 과 손자 session 도 부모 판단과 함께 즉시 정리하고 점검에서 다시 정리한다")
    void purgesAllRegisteredChildSessions() {
        HermesSessionBinding child = mock(HermesSessionBinding.class);
        HermesSessionBinding grandchild = mock(HermesSessionBinding.class);
        when(child.sessionId()).thenReturn("child");
        when(grandchild.sessionId()).thenReturn("grandchild");
        when(child.stoppedAt()).thenReturn(NOW.minusSeconds(90));
        when(grandchild.stoppedAt()).thenReturn(NOW.minusSeconds(60));
        when(bindings.findByOriginExecutionIdAndProfileName(90L, "dad")).thenReturn(List.of(child, grandchild));
        when(files.delete(eq("dad"), anyString())).thenReturn(true);

        purge.purgeNow(execution, agent);
        assertThat(purge.purge(execution, agent)).isTrue();

        verify(runtime, times(2)).deleteSession(HERMES, "child");
        verify(runtime, times(2)).deleteSession(HERMES, "grandchild");
        verify(files, times(2)).delete("dad", "child");
        verify(files, times(2)).delete("dad", "grandchild");
        verify(judges).markPurged(90L);
    }


    @Test
    @DisplayName("판단이 끝나도 실행 중인 자식이나 막 끝난 손자가 있으면 기록을 지우지 않고 마지막 자식 종료 1분 뒤에 정리한다")
    void waitsUntilEveryChildSettles() {
        HermesSessionBinding child = mock(HermesSessionBinding.class);
        HermesSessionBinding grandchild = mock(HermesSessionBinding.class);
        when(child.sessionId()).thenReturn("child");
        when(grandchild.sessionId()).thenReturn("grandchild");
        when(bindings.findByOriginExecutionIdAndProfileName(90L, "dad")).thenReturn(List.of(child, grandchild));
        when(child.stoppedAt()).thenReturn(NOW.minusSeconds(120));
        when(files.delete(eq("dad"), anyString())).thenReturn(true);

        purge.purgeNow(execution, agent);
        assertThat(purge.purge(execution, agent)).isFalse();

        when(grandchild.stoppedAt()).thenReturn(NOW.minusSeconds(59));
        assertThat(purge.purge(execution, agent)).isFalse();
        verify(runtime, never()).deleteSession(eq(HERMES), anyString());
        verify(files, never()).delete(eq("dad"), anyString());
        verify(judges, never()).markPurged(90L);

        when(grandchild.stoppedAt()).thenReturn(NOW.minusSeconds(60));
        assertThat(purge.purge(execution, agent)).isTrue();
        verify(runtime).deleteSession(HERMES, "login-judge-x");
        verify(runtime).deleteSession(HERMES, "child");
        verify(runtime).deleteSession(HERMES, "grandchild");
        verify(judges).markPurged(90L);
    }


    @Test
    @DisplayName("자식의 끝 소식을 잃으면 Hermes의 종료된 session을 확인해 시각만 적고 다시 1분을 기다린다")
    void recoversMissingChildStopNotice() {
        HermesSessionBinding child = mock(HermesSessionBinding.class);
        when(child.id()).thenReturn(91L);
        when(child.sessionId()).thenReturn("child");
        when(bindings.findByOriginExecutionIdAndProfileName(90L, "dad")).thenReturn(List.of(child));
        when(runtime.lookupSubagentSession(HERMES, "child")).thenReturn(
            SubagentSessionLookup.found(new SubagentSessionUsage("child", "subagent", "login-judge-x", "model", 1.0, null, 1L, 1L, 0L, 0L)),
            SubagentSessionLookup.found(new SubagentSessionUsage("child", "subagent", "login-judge-x", "model", 1.0, 2.0, 1L, 1L, 0L, 0L)));

        assertThat(purge.purge(execution, agent)).isFalse();
        verify(bindings, never()).recordStopOnly(eq(91L), any());

        assertThat(purge.purge(execution, agent)).isFalse();
        verify(bindings).recordStopOnly(91L, NOW);
        verify(runtime, never()).deleteSession(eq(HERMES), anyString());
        verify(judges, never()).markPurged(90L);
    }


    @Test
    @DisplayName("자식 조회가 일시 실패하면 기다리고 없다고 확정되면 종료 시각을 적어 1분 뒤 정리한다")
    void missingChildIsSettledAfterNotFound() {
        HermesSessionBinding child = mock(HermesSessionBinding.class);
        when(child.id()).thenReturn(91L);
        when(child.sessionId()).thenReturn("child");
        when(bindings.findByOriginExecutionIdAndProfileName(90L, "dad")).thenReturn(List.of(child));
        when(runtime.lookupSubagentSession(HERMES, "child")).thenReturn(SubagentSessionLookup.unavailable(), SubagentSessionLookup.notFound());
        when(files.delete(eq("dad"), anyString())).thenReturn(true);

        assertThat(purge.purge(execution, agent)).isFalse();
        verify(bindings, never()).recordStopOnly(eq(91L), any());

        assertThat(purge.purge(execution, agent)).isFalse();
        verify(bindings).recordStopOnly(91L, NOW);
        when(child.stoppedAt()).thenReturn(NOW.minusSeconds(59));
        assertThat(purge.purge(execution, agent)).isFalse();
        verify(runtime, never()).deleteSession(eq(HERMES), anyString());
        verify(judges, never()).markPurged(90L);

        when(child.stoppedAt()).thenReturn(NOW.minusSeconds(60));
        assertThat(purge.purge(execution, agent)).isTrue();
        verify(runtime).deleteSession(HERMES, "login-judge-x");
        verify(files).delete("dad", "child");
        verify(judges).markPurged(90L);
    }


    @Test
    @DisplayName("판단 종료 1시간이 지나면 자식 종료를 확인하지 못해도 먼저 지우고 다음 점검에서 한 번 더 지운 뒤 완료한다")
    void cleanupDoesNotWaitForeverForMissingChildStatus() {
        HermesSessionBinding child = mock(HermesSessionBinding.class);
        when(child.id()).thenReturn(91L);
        when(child.sessionId()).thenReturn("child");
        when(bindings.findByOriginExecutionIdAndProfileName(90L, "dad")).thenReturn(List.of(child));
        when(execution.finishedAt()).thenReturn(NOW.minus(LoginJudgePurge.MAX_CHILD_WAIT).plusSeconds(1));
        when(files.delete(eq("dad"), anyString())).thenReturn(true);

        assertThat(purge.purge(execution, agent)).isFalse();
        verify(runtime, never()).deleteSession(eq(HERMES), anyString());
        verify(judges, never()).markPurged(90L);

        when(execution.finishedAt()).thenReturn(NOW.minus(LoginJudgePurge.MAX_CHILD_WAIT));
        assertThat(purge.purge(execution, agent)).isFalse();
        verify(runtime).deleteSession(HERMES, "login-judge-x");
        verify(runtime).deleteSession(HERMES, "child");
        verify(files).delete("dad", "child");
        verify(bindings).recordStopOnly(91L, NOW);
        verify(judges, never()).markPurged(90L);

        when(child.stoppedAt()).thenReturn(NOW.minusSeconds(60));
        assertThat(purge.purge(execution, agent)).isTrue();
        verify(runtime, times(2)).deleteSession(HERMES, "login-judge-x");
        verify(runtime, times(2)).deleteSession(HERMES, "child");
        verify(files, times(2)).delete("dad", "child");
        verify(judges).markPurged(90L);
    }


    @Test
    @DisplayName("멈추라고 보낸 run 이 아직 돌면 지우지 않고 다음 점검으로 미룬다")
    void skipsWhileTheRunIsStillRunning() {
        when(execution.hermesRunId()).thenReturn("run-1");
        when(runtime.lookupRun(HERMES, "run-1")).thenReturn(RunLookup.running());

        assertThat(purge.purge(execution, agent)).isFalse();

        verify(runtime, never()).deleteSession(HERMES, "login-judge-x");
        verify(judges, never()).markPurged(90L);
    }


    @Test
    @DisplayName("점검은 1분 전에 끝난 판단 실행만 찾아 지운다")
    void sweepPurgesRowsEndedBeforeTheSettleTime() {
        when(judges.unpurged(eq(NOW.minus(LoginJudgePurge.SETTLE)), anyInt())).thenReturn(List.of(90L));
        when(executions.findById(90L)).thenReturn(Optional.of(execution));
        when(agents.findById(3L)).thenReturn(Optional.of(agent));
        when(files.delete("dad", "login-judge-x")).thenReturn(true);

        purge.sweep();

        verify(judges).markPurged(90L);
    }


    @Test
    @DisplayName("에이전트 없는 답 중 글 판단 줄은 그 줄의 판정 profile 에서 session 과 기록 파일을 지운다")
    void sweepPurgesAgentlessMidTurnJudgeRows() {
        AgentExecution judged = mock(AgentExecution.class);
        RuntimeTarget judgeTarget = new RuntimeTarget(RuntimeKind.HERMES, "http://hermes/p/fos-mid-turn-judge", "fos-mid-turn-judge");
        AgentRuntime judgeRuntime = mock(AgentRuntime.class);
        when(judged.id()).thenReturn(91L);
        when(judged.agentId()).thenReturn(null);
        when(judged.hermesSessionId()).thenReturn("mid-turn-judge-x");
        when(judged.runtime()).thenReturn(RuntimeKind.HERMES);
        when(judged.profileName()).thenReturn("fos-mid-turn-judge");
        when(runtimes.of(judgeTarget)).thenReturn(judgeRuntime);
        when(judges.unpurged(eq(NOW.minus(LoginJudgePurge.SETTLE)), anyInt())).thenReturn(List.of(91L));
        when(executions.findById(91L)).thenReturn(Optional.of(judged));
        when(files.delete("fos-mid-turn-judge", "mid-turn-judge-x")).thenReturn(true);

        purge.sweep();

        verify(judgeRuntime).deleteSession(judgeTarget, "mid-turn-judge-x");
        verify(judges).markPurged(91L);
        verify(agents, never()).findById(null);
    }
}
