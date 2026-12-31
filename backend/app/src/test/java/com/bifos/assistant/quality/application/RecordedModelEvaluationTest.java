package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestAgentRuntimes;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.dto.ExecutionContextSnapshot;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

@BackendIntegrationTest
class RecordedModelEvaluationTest {

    @Autowired
    ExecutionRecorder recorder;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    DeployCheckObserver observer;

    @Autowired
    EvalUsageReader reader;


    @ParameterizedTest(name = "조회 모델 {0}, 종료 모델 {1}이면 고정 평가 제외 사유는 {2}")
    @CsvSource({"M,N,RUN_FAILED", "N,M,MODEL_MISMATCH", "M,M,"})
    @DisplayName("실행을 저장한 뒤 고정 평가가 조회와 종료의 충돌을 통과시키지 않는다")
    void checksPersistedEvidence(String queried, String terminal, String reason) {
        CurrentUser user = new CurrentUser(7L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
        Agent agent = Agent.of("dad", "Dad", "dad", "http://127.0.0.1:1/p/dad", CostMode.API, CredentialScope.SHARED_HOUSEHOLD, 7L);
        Conversation conversation = conversations.save(Conversation.startedBy(7L, "고정 평가", null, Instant.now()));
        ModelChoice choice = new ModelChoice("A", "M", null);
        AgentExecution run = recorder.start(user, conversation.executionConversation(), agent, null, null,
            new ExecutionContextSnapshot(0L, null, null, 0), choice, null, "root");
        SessionRuntime evidence = new SessionRuntime(queried, "A").supplement(new SessionRuntime(terminal, "A"));
        recorder.complete(run, agent, TestAgentRuntimes.result(new HermesRunResult(
            "run", "root", "completed", "답", "M", "A", null, new TokenUsage(1L, null, 1L, 2L), evidence)), choice);

        List<AgentExecution> rows = observer.roots(conversation.id());
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().modelConfirmed()).isEqualTo(reason == null);
        var usage = reader.read(List.of(), conversation.id(), List.of(), true);
        assertThat(EvalUsageReader.unjudgedReason(EvalItemStatus.PASSED, null, rows, new PinnedModel("A", "M", null), usage, id -> false))
            .isEqualTo(reason);
    }
}
