package com.bifos.assistant.hermes.infra.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.application.dto.HermesRunEventType;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.testsupport.ApplicationSettings;
import com.bifos.assistant.usage.execution.application.ExecutionCompletionRecorder;
import com.bifos.assistant.usage.execution.application.ExecutionCostSettlement;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.worklog.application.WorkLogResults;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class HermesModelEvidenceTest {

    @ParameterizedTest(name = "조회 {0}/{1}, 종료 {2}/{3}, 세션 {4}/{5}이면 기록과 정산은 {6}/{7}, 확인은 {8}")
    @CsvSource({
        "M,, ,B, M,, M,B,false",
        ",B, N,, ,, N,B,false",
        "M,' ', ,B, M,B, M,B,true",
        "N,, M,A, M,A, N,A,false",
        "M,A, N,B, M,A, M,A,false",
        "M,A, M,A, ,, M,A,true",
        ",B, M,A, M,A, M,B,false",
        "M,, M,B, ,, M,B,true",
        "M,, ,B, M,A, M,B,false",
        ",, ,, M,B, M,B,true",
        ",, ,, ,, M,A,false"
    })
    @DisplayName("실행 조회와 종료 사건의 부분값은 정산에 보존하고 모순은 세션으로도 확정하지 않는다")
    void recordsAndPrices(String model, String provider, String endModel, String endProvider, String sessionModel, String sessionProvider,
        String expectedModel, String expectedProvider, boolean confirmed) {
        var terminals = new HermesRunTerminals();
        var runs = new HermesSessionRuns(ApplicationSettings.of(HermesProperties.class), terminals, null);
        terminals.record("profile", "run", new HermesRunTerminal(HermesRunEventType.RUN_COMPLETED, null, null, false, endModel, endProvider));
        var ending = runs.complete("unused", "profile", "run", new HermesRunEnding("completed", null, null, false, model, provider));
        var session = new SessionRuntime(sessionModel, sessionProvider);
        check(ending.runtime(), session, RunOutcome.SUCCEEDED, new TokenUsage(1L, null, 1L, 2L), expectedModel, expectedProvider, confirmed);
    }


    @ParameterizedTest(name = "{0}에서 토큰 사용 여부가 {1}이면 요청값 보충과 정산을 구분한다")
    @CsvSource({"FAILED,false", "CANCELLED,false", "FAILED,true", "CANCELLED,true"})
    @DisplayName("실패와 취소에서 실행 제공자를 보존하고 전체 사용량이 없으면 앞 세션으로 확정하지 않는다")
    void preservesEvidenceOnFailureOrCancellation(RunOutcome outcome, boolean used) {
        check(new SessionRuntime("M", "B", false), new SessionRuntime("M", "B"), outcome,
            used ? new TokenUsage(1L, null, null, 1L) : TokenUsage.empty(), "M", "B", used);
    }


    private void check(SessionRuntime evidence, SessionRuntime session, RunOutcome outcome, TokenUsage tokens, String model, String provider, boolean confirmed) {
        var agent = mock(Agent.class);
        var runtimes = mock(AgentRuntimes.class);
        var runtime = mock(AgentRuntime.class);
        var target = new RuntimeTarget(RuntimeKind.HERMES, null, "profile");
        when(agent.runtimeTargetOf(RuntimeKind.HERMES, "profile")).thenReturn(target);
        when(runtimes.of(target)).thenReturn(runtime);
        when(runtime.readSessionRuntime(target, "session")).thenReturn(session);
        var rows = mock(AgentExecutionRepository.class);
        var costs = mock(ExecutionCostSettlement.class);
        var recorder = new ExecutionCompletionRecorder(Clock.systemUTC(), rows, costs, runtimes, mock(ExecutionOutputs.class), mock(WorkLogResults.class),
            new TransactionTemplate(mock(PlatformTransactionManager.class)));
        var execution = AgentExecution.builder().startedAt(Instant.now()).profileName("profile").build();
        when(rows.lockById(execution.id())).thenReturn(Optional.of(execution));
        when(rows.save(execution)).thenReturn(execution);
        var requested = ModelChoice.of("A", "M", null);
        var result = new RunResult("run", "session", outcome, outcome.name(), null, "M", "A", null, tokens, evidence, null, true, false);
        switch (outcome) {
            case SUCCEEDED -> recorder.complete(execution, agent, result, requested);
            case CANCELLED -> recorder.cancel(execution, agent, result, requested);
            case FAILED -> recorder.fail(execution, agent, result, requested, "failed");
        }
        verify(costs).close(execution, provider, model, tokens);
        verify(rows).save(execution);
        assertThat(execution.provider()).isEqualTo(provider);
        assertThat(execution.model()).isEqualTo(model);
        assertThat(execution.modelConfirmed()).isEqualTo(confirmed);
    }
}
