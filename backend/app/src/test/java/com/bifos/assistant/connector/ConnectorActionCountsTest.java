package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.application.ConnectorActionRoots;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 평가 시나리오가 아침 브리핑 트리의 쓰기 0건을 판정할 때 쓰는 승인 줄과 거절 수를 실제 DB 로 본다. 모든 값은 합성이다. */
@BackendIntegrationTest
class ConnectorActionCountsTest {
    private static final Instant AT = Instant.parse("2026-12-08T00:00:00Z");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConnectorActionRoots roots;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;


    @BeforeEach
    void setUp() {
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "비서");
        room = fixture.room(owner, agent, AT.minusSeconds(3600));
    }


    @AfterEach
    void tearDown() {
        fixture.cleanup();
    }


    @Test
    @DisplayName("승인 줄은 그 실행들이 띄운 상태 있는 줄만 세고, 읽기 전용 실행의 거절 수는 따로 세며 다른 실행의 줄은 빼고 센다")
    void countsApprovalRowsAndReadOnlyDenials() {
        AgentExecution root = fixture.root(owner, agent, room, AT, AT.plusSeconds(60), ExecutionStatus.SUCCEEDED);
        AgentExecution child = fixture.delegation(root, agent, AT.plusSeconds(5), AT.plusSeconds(30), ExecutionStatus.SUCCEEDED);
        AgentExecution other = fixture.root(owner, agent, room, AT.plusSeconds(100), AT.plusSeconds(160), ExecutionStatus.SUCCEEDED);
        fixture.action(root, "demo-notes", "save", "WRITE", "PENDING", null, null);
        fixture.action(child, "fos-assistant", "create_task", "WRITE", "SUCCEEDED", AT.plusSeconds(10), null);
        fixture.action(other, "demo-notes", "save", "WRITE", "PENDING", null, null);
        fixture.action(root, "demo-notes", "save", "WRITE", null, null, null);
        jdbc.update("UPDATE connector_action SET deny_reason = 'READ_ONLY_RUN', decision = 'DENIED' WHERE origin_execution_id = ? AND status IS NULL",
            root.id());

        List<Long> tree = List.of(root.id(), child.id());

        assertThat(roots.approvalRows(tree)).as("Control Plane 동작의 승인 줄도 센다").isEqualTo(2L);
        assertThat(roots.readOnlyDenials(tree)).isEqualTo(1L);
        assertThat(roots.approvalRows(List.of())).isZero();
    }
}
