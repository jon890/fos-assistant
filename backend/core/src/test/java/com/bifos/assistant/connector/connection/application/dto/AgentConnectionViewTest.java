package com.bifos.assistant.connector.connection.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 바인딩의 상태를 에이전트 화면의 한 줄로 옮기는 규칙이다. */
class AgentConnectionViewTest {
    private static final Instant NOW = Instant.parse("2026-12-25T00:00:00Z");
    private static final Duration DELAY = Duration.ofSeconds(150);


    @Test
    @DisplayName("첫 설치가 실패한 줄은 서버가 다시 할 예정이면 준비하는 중이고 아니면 멈춤이며 연결 화면의 줄과 같다")
    void retryingTurnsFailedFirstInstallIntoPreparing() {
        ConnectorConnection connection = ConnectorConnection.pending(7L, "demo-notes", NOW);
        ConnectorBinding binding = failedFirstInstall(connection);

        AgentConnectionView stopped = AgentConnectionView.from(connection, binding, null, false, NOW);
        AgentConnectionView retrying = AgentConnectionView.from(connection, binding, null, true, NOW);

        assertThat(stopped).returns(true, AgentConnectionView::installStalled).returns(true, AgentConnectionView::applyFailed)
            .returns(false, AgentConnectionView::preparing);
        assertThat(retrying).returns(false, AgentConnectionView::installStalled).returns(false, AgentConnectionView::applyFailed)
            .returns(true, AgentConnectionView::preparing);
        assertSameState(stopped, BoundAgentSummary.from(binding, false, NOW, DELAY, DELAY));
        assertSameState(retrying, BoundAgentSummary.from(binding, true, NOW, DELAY, DELAY));
    }


    private static void assertSameState(AgentConnectionView view, BoundAgentSummary summary) {
        assertThat(summary).returns(view.status(), BoundAgentSummary::status)
            .returns(view.restartRequired(), BoundAgentSummary::restartRequired)
            .returns(view.applyFailed(), BoundAgentSummary::applyFailed)
            .returns(view.installStalled(), BoundAgentSummary::installStalled)
            .returns(view.preparing(), BoundAgentSummary::preparing);
    }


    private static ConnectorBinding failedFirstInstall(ConnectorConnection connection) {
        Agent agent = Agent.of("a-1", "검사", "alice", "http://localhost", CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE, 7L);
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "demo", NOW);
        UUID attempt = UUID.randomUUID();
        binding.beginInstall(attempt, NOW);
        assertThat(binding.consumeInstall(attempt)).isTrue();
        binding.markApplyFailed(NOW);
        return binding;
    }
}
