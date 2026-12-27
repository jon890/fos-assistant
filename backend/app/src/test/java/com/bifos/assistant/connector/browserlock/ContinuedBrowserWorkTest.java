package com.bifos.assistant.connector.browserlock;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 카드 뒤에 이어 가는 답은 새 실행 트리로 돌면서 앞 일의 브라우저 열쇠를 쓴다. 차례 줄이 그 트리까지 한 일로 보는지 실제 DB 로 본다
 * (docs/features/browser/browser-per-subtask/design.md 의 「호출과 소유권」).
 */
@BackendIntegrationTest
class ContinuedBrowserWorkTest {

    private static final String PROFILE = "continued-work-test";
    private static final String TITLE = "이어 가는 일 대화";
    private static final String EMAIL = "continued-work@example.com";

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    BrowserTurnRequests turnRequests;

    @Autowired
    BrowserTurns browserTurns;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;
    private Instant now;


    @BeforeEach
    void setUp() {
        cleanup();
        now = Instant.now();
        owner = users.save(AppUser.of(EMAIL, "주인", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(2))));
        Timestamp started = Timestamp.from(now.minus(Duration.ofHours(1)));
        jdbc.update("INSERT INTO user_browser (user_id, status, profile_key, last_active_at, started_at, created_at, updated_at, version)"
            + " VALUES (?, 'RUNNING', ?, ?, ?, ?, ?, 0)", owner.id(), "d".repeat(64), started, started, started, started);
    }


    @Test
    @DisplayName("앞 답이 끝나고 이어 가는 답이 도는 동안 다른 대화의 일은 기다리고, 이어 간 답이 띄운 카드까지 닫히면 바로 브라우저를 받는다")
    void continuedTreeCountsAsSameWork() {
        AgentExecution asking = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(asking).granted()).isTrue();
        AgentExecution continued = continuing(asking);
        finish(asking);
        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution other = McpCallSigner.running(executions, agents, owner.id(), elsewhere.id(), PROFILE, "fos-" + UUID.randomUUID());

        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("이어 가는 답이 돈다").isFalse();
        assertThat(turnRequests.request(continued).granted()).as("이어 가는 답은 줄을 서지 않는다").isTrue();

        UUID card = card(continued);
        finish(continued);
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("이어 간 답의 카드가 열려 있다").isFalse();

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'STOPPED' WHERE public_id = ?", Timestamp.from(now), bytes(card));
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("남은 카드가 없다").isTrue();
    }


    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM connector_action WHERE user_id IN (SELECT id FROM app_user WHERE email = ?)", EMAIL);
        jdbc.update("DELETE FROM user_browser WHERE user_id IN (SELECT id FROM app_user WHERE email = ?)", EMAIL);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE);
        jdbc.update("DELETE FROM app_user WHERE email = ?", EMAIL);
    }


    private AgentExecution continuing(AgentExecution origin) {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(now)
            .browserWorkKey(AgentExecution.browserWork(origin))
            .build());
    }


    private void finish(AgentExecution run) {
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", run.id());
    }


    private UUID card(AgentExecution run) {
        UUID publicId = UUID.randomUUID();
        Timestamp at = Timestamp.from(Instant.now());
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at)"
                + " VALUES (?, ?, ?, 'fos-assistant', 'browser_page_act', 'fos_browser_page_act', 'READ', 'ALLOWED', TRUE, 'SUCCEEDED', ?, ?, ?,"
                + " ?, ?, 'CAPTCHA', ?)",
            bytes(publicId), owner.id(), agent.id(), run.id(), conversation.id(), UUID.randomUUID().toString(), "0".repeat(64), at, at);
        return publicId;
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
