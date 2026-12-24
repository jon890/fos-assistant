package com.bifos.assistant.connector.browserlock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeRemoteScreen;
import com.bifos.assistant.browser.application.RecordingScreenSink;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput.Kind;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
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
 * 사람이 넘겨받은 카드를 화면의 「다 했어요」 나 카드 단추로 마쳤을 때 그 카드의 일만 이어 가는지 실제 DB 로 본다. 규칙은
 * {@code docs/features/browser/browser-per-subtask/design.md} 가 갖는다.
 */
@BackendIntegrationTest
class HandoffFinishFlowTest {

    private static final String PROFILE = "handoff-finish-test";
    private static final String TITLE = "카드 마침 대화";

    @Autowired
    HandoffButtons buttons;

    @Autowired
    BrowserOwnership owners;

    @Autowired
    LiveProperties<BrowserProperties> properties;

    @Autowired
    TestClock clock;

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
    JdbcTemplate jdbc;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;
    private AgentExecution origin;
    private Instant now;
    private Long browserId;


    @BeforeEach
    void setUp() {
        cleanup();
        now = Instant.now();
        owner = users.save(AppUser.of("handoff-finish@example.com", "주인", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE);
        // 사람이 이어 쓸 수 있는 기본 대화다. 서버가 넣은 글은 대기 메시지로 간다
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(2))));
        origin = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(now.minus(Duration.ofMinutes(20)), now.minus(Duration.ofMinutes(10)))
            .build());
        Timestamp started = Timestamp.from(now.minus(Duration.ofHours(1)));
        jdbc.update("INSERT INTO user_browser (user_id, status, profile_key, last_active_at, started_at, created_at, updated_at, version,"
            + " seat_no, work_key, assigned_at) VALUES (?, 'RUNNING', ?, ?, ?, ?, ?, 0, 1, ?, ?)", owner.id(), "c".repeat(64), started, started, started,
            started, BrowserTurnKeys.of(origin), started);
        browserId = jdbc.queryForObject("SELECT id FROM user_browser WHERE user_id = ?", Long.class, owner.id());
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"다 했어요", "그만두기", "10분 만료"})
    @DisplayName("로그인 카드의 사람 차지가 끝나도 미처리 클릭으로 열린 확인 창에만 답할 수 있다")
    void answersLoginDialogAfterCard(String end) {
        clock.set(now);
        UUID login = card("LOGIN", now.minusSeconds(30));
        FakeRemoteScreen remote = new FakeRemoteScreen();
        remote.autoAck = false;
        try (var screens = new BrowserScreens(remote, new VirtualThreadBackgroundTasks(), new BrowserUsage(),
            new BrowserAgentTabs(), owners, properties)) {
            screens.open(browserId, BrowserTurnKeys.browser(origin), login, new Target("test", URI.create("http://browser.test")), new RecordingScreenSink());
            assertThat(owners.owner(BrowserTurnKeys.browser(origin))).isEqualTo(BrowserOwner.HUMAN);
            var click = new BrowserScreenInput(Kind.MOUSE, "up", 1, 1, 0, null, null, null, 0, 0);
            screens.input(owner.id(), login, click);
            remote.emit(Map.of("type", "dialog", "generation", 1, "open", true, "kind", "alert", "message", "확인"));
            if ("10분 만료".equals(end)) {
                clock.advance(Duration.ofMinutes(10));
            } else {
                buttons.close(user(), conversation.id(), login, "다 했어요".equals(end) ? HandoffCloseOutcome.DONE : HandoffCloseOutcome.STOP);
                assertThat(outcomeOf(login)).isNotNull();
            }
            assertThat(owners.refreshed(BrowserTurnKeys.browser(origin))).isNotEqualTo(BrowserOwner.HUMAN);
            screens.input(owner.id(), login, click);
            screens.input(owner.id(), login, new BrowserScreenInput(Kind.DIALOG, "accept", 0, 0, 0, null, null, null, 0, 0));
            assertThat(remote.inputs("mouse")).hasSize(1);
            assertThat(remote.inputs("dialog")).hasSize(1);
            remote.ack(2, "done");
            remote.ack(1, "done");
            screens.awaitInputs(BrowserTurnKeys.browser(origin));
        }
    }


    @Test
    @DisplayName("화면의 다 했어요는 보이는 카드 하나만 닫고 그 일을 이어 가며, 다른 대화의 카드는 그대로 남는다")
    void finishClosesOnlyThatCard() {
        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        UUID other = card("HUMAN_STEP", now.minus(Duration.ofMinutes(3)), origin, elsewhere);
        UUID shown = card("HUMAN_STEP", now.minus(Duration.ofMinutes(2)));

        HandoffCloseView view = buttons.finish(user(), shown);

        assertThat(view.result()).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(outcomeOf(shown)).isEqualTo("DONE");
        assertThat(outcomeOf(other)).isNull();
    }


    @Test
    @DisplayName("카드 뒤에 같은 대화에 사람이 새 글을 보냈으면 화면의 다 했어요는 옛 답을 이어 가지 않고 넘어간 것으로 닫는다")
    void finishAfterNewMessageIsMovedOn() {
        UUID card = card("HUMAN_STEP", now.minus(Duration.ofMinutes(4)));
        messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "다른 걸 부탁할게요", now.minus(Duration.ofMinutes(2))));

        HandoffCloseView view = buttons.finish(user(), card);

        assertThat(view.result()).isEqualTo(HandoffCloseResult.ALREADY_CLOSED);
        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
    }


    @Test
    @DisplayName("화면의 다 했어요는 화면에서 열 수 없는 점검 자리 대화의 카드도 대화 번호 없이 마친다")
    void finishClosesCardOfUnopenableConversation() {
        Conversation check = conversations.save(Conversation.startedForCheckRun(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        UUID card = card("HUMAN_STEP", now.minus(Duration.ofMinutes(2)), origin, check);

        buttons.finish(user(), card);

        assertThat(outcomeOf(card)).isEqualTo("DONE");
    }


    @Test
    @DisplayName("화면의 다 했어요는 남의 카드와 이미 닫힌 카드를 없는 카드와 같은 응답으로 거절한다")
    void finishRefusesOthersAndClosedCards() {
        UUID card = card("HUMAN_STEP", now.minus(Duration.ofMinutes(2)));
        CurrentUser stranger = new CurrentUser(owner.id() + 100_000, "stranger@example.com", "남", 1L, UserRole.MEMBER);

        assertThatThrownBy(() -> buttons.finish(stranger, card))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThat(outcomeOf(card)).isNull();

        buttons.finish(user(), card);
        assertThatThrownBy(() -> buttons.finish(user(), card))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThatThrownBy(() -> buttons.finish(user(), UUID.randomUUID()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
    }


    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM notification WHERE user_id IN (SELECT id FROM app_user WHERE email = 'handoff-finish@example.com')");
        jdbc.update("DELETE FROM connector_action WHERE user_id IN (SELECT id FROM app_user WHERE email = 'handoff-finish@example.com')");
        jdbc.update("DELETE FROM user_browser WHERE user_id IN (SELECT id FROM app_user WHERE email = 'handoff-finish@example.com')");
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = ?)", TITLE);
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE);
        jdbc.update("DELETE FROM app_user WHERE email = 'handoff-finish@example.com'");
    }


    private UUID card(String need, Instant at) {
        return card(need, at, origin, conversation);
    }


    private UUID card(String need, Instant at, AgentExecution run, Conversation where) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at)"
                + " VALUES (?, ?, ?, 'fos-assistant', 'browser_page_act', 'fos_browser_page_act', 'READ', 'ALLOWED', TRUE, 'SUCCEEDED', ?, ?, ?,"
                + " ?, ?, ?, ?)",
            bytes(publicId), owner.id(), agent.id(), run.id(), where.id(), UUID.randomUUID().toString(), "0".repeat(64),
            Timestamp.from(at), need, Timestamp.from(at));
        return publicId;
    }


    private String outcomeOf(UUID card) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(card));
    }


    private CurrentUser user() {
        return new CurrentUser(owner.id(), owner.email(), "주인", 1L, UserRole.MEMBER);
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
