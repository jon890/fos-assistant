package com.bifos.assistant.connector.browserlock;

import com.bifos.assistant.browser.domain.BrowserKey;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import java.util.Map;
import java.net.URI;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput.Kind;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.RecordingScreenSink;
import com.bifos.assistant.browser.application.FakeRemoteScreen;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 카드를 마치면 멈춘 일이 이어 가는지 실제 DB 로 본다. 규칙은 {@code docs/features/browser/browser-per-subtask/flow.md} 의 「한 브라우저 안의 조작」 와 스펙
 * REQ7, DECISION31, DECISION32 다. 서버가 넣은 글은 대기 줄에 있거나, 이미 다음 turn 이 열려 사람 메시지로 저장됐다.
 */
@BackendIntegrationTest
class BrowserHandoffFinishFlowTest {

    private static final String PROFILE = "give-back-test";
    private static final String TITLE = "카드 마침 대화";
    private static final String CONTINUED = HandoffNeed.HUMAN_BROWSER.done();

    @Autowired
    TestClock clock;

    @Autowired
    LiveProperties<BrowserProperties> properties;

    @Autowired
    HandoffButtons buttons;

    @Autowired
    BrowserOwnership owners;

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
    PendingMessageStore pending;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    BrowserTurnRequests turnRequests;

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
        owner = users.save(AppUser.of("give-back@example.com", "주인", 1L, UserRole.MEMBER));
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


    @Test
    @DisplayName("먼저 뜬 카드에 막힌 일의 카드에서 「다 했어요」 를 누르면 카드를 닫고, 사용자 메시지 없이 서버가 그 일을 이어 간다")
    void blockedCardDoneContinuesByServer() {
        UUID card = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(4)));

        HandoffCloseResult result = buttons.close(user(), conversation.id(), card, HandoffCloseOutcome.DONE);

        assertThat(result).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(outcomeOf(card)).isEqualTo("DONE");
        Instant until = Instant.now().plusSeconds(5);
        while (resumedAfter(origin).isEmpty() && Instant.now().isBefore(until)) {
            Thread.onSpinWait();
        }
        assertThat(resumedAfter(origin)).isNotEmpty();
        assertThat(sent()).isEmpty();
    }


    @Test
    @DisplayName("사람이 글을 쓸 수 없는 예약 작업 대화의 멈춘 답은 카드를 마치면 대기 메시지를 넣지 않고 이어 가는 turn 으로 정해 둔 글을 넣는다")
    void readOnlyConversationContinuesByTurn() {
        Conversation readOnly = conversations.save(Conversation.startedBy(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution stopped = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(readOnly.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(now.minus(Duration.ofMinutes(20)), now.minus(Duration.ofMinutes(10)))
            .build());
        UUID card = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(4)), stopped, readOnly);

        HandoffCloseResult result = buttons.close(user(), readOnly.id(), card, HandoffCloseOutcome.DONE);

        assertThat(result).as("화면이 글을 보내지 않게 서버가 이어 간다고 답한다").isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(PendingQueueFixtures.rows(pending, readOnly.id())).isEmpty();
        Instant until = Instant.now().plusSeconds(5);
        while (executions.findAll().stream().noneMatch(run -> readOnly.id().equals(run.conversationId()) && !run.id().equals(stopped.id()))
            && Instant.now().isBefore(until)) {
            Thread.onSpinWait();
        }
        assertThat(executions.findAll()).as("이어 가는 turn 이 그 대화에 열린다")
            .anyMatch(run -> readOnly.id().equals(run.conversationId()) && !run.id().equals(stopped.id()));
    }


    @Test
    @DisplayName("사람이 글을 쓸 수 없는 대화의 비서가 꺼져 이어 가지 못하면 카드를 닫지 않고 거절해, 다시 켠 뒤 같은 카드로 이어 간다")
    void readOnlyCardStaysWhenContinuationIsRefused() {
        Conversation readOnly = conversations.save(Conversation.startedBy(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        UUID card = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(4)), origin, readOnly);
        jdbc.update("UPDATE agent SET enabled = FALSE WHERE id = ?", agent.id());
        try {
            assertThatThrownBy(() -> buttons.close(user(), readOnly.id(), card, HandoffCloseOutcome.DONE))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.AGENT_DISABLED));
            assertThat(outcomeOf(card)).as("카드가 남아 다시 누를 수 있다").isNull();
        } finally {
            jdbc.update("UPDATE agent SET enabled = TRUE WHERE id = ?", agent.id());
        }

        assertThat(buttons.close(user(), readOnly.id(), card, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(outcomeOf(card)).isEqualTo("DONE");
    }


    @Test
    @DisplayName("카드를 마치면 그 카드 하나만 닫고 다른 대화의 결제 카드는 그대로 남는다")
    void finishClosesOnlyThatCard() {
        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        UUID other = card("PAYMENT", now.minus(Duration.ofMinutes(3)), origin, elsewhere);
        UUID shown = card("PAYMENT", now.minus(Duration.ofMinutes(2)));

        HandoffCloseView view = buttons.view(user(), conversation.id(), shown, HandoffCloseOutcome.DONE);

        assertThat(view.result()).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(outcomeOf(shown)).isEqualTo("DONE");
        assertThat(outcomeOf(other)).isNull();
    }


    @Test
    @DisplayName("카드로 멈춘 답을 마치면 이어 가는 답이 그 브라우저를 물려받고, 다른 대화의 일은 그동안에도 자기 브라우저를 받는다")
    void resumingAnswerInheritsBrowser() {
        AgentExecution stopped = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        BrowserKey browserKey = BrowserTurnKeys.browser(stopped);
        jdbc.update("UPDATE user_browser SET work_key = ? WHERE id = ?", browserKey.work(), browserId);
        assertThat(turnRequests.request(stopped).granted()).isTrue();

        UUID card = card("HUMAN_STEP", Instant.now(), stopped, conversation);
        owners.refreshed(browserKey);
        assertThat(turnRequests.request(stopped).reason()).isEqualTo(BrowserTurnReason.HANDED);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", stopped.id());
        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution other = McpCallSigner.running(executions, agents, owner.id(), elsewhere.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(other).granted()).as("다른 대화의 일은 이 카드를 기다리지 않는다").isTrue();

        assertThat(buttons.close(user(), conversation.id(), card, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        Instant until = Instant.now().plusSeconds(5);
        while (resumedAfter(stopped).isEmpty() && Instant.now().isBefore(until)) {
            Thread.onSpinWait();
        }
        assertThat(resumedAfter(stopped)).isNotEmpty().allSatisfy(run -> assertThat(BrowserTurnKeys.browser(run)).isEqualTo(browserKey));
    }


    private List<AgentExecution> resumedAfter(AgentExecution stopped) {
        return executions.findAll().stream().filter(run -> conversation.id().equals(run.conversationId()) && run.id() > stopped.id()).toList();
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


    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM notification WHERE user_id IN (SELECT id FROM app_user WHERE email = 'give-back@example.com')");
        jdbc.update("DELETE FROM connector_action WHERE tool_name = 'browser_page_act' AND user_id IN (SELECT id FROM app_user WHERE email = 'give-back@example.com')");
        jdbc.update("DELETE FROM user_browser WHERE user_id IN (SELECT id FROM app_user WHERE email = 'give-back@example.com')");
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = ?)", TITLE);
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE);
        jdbc.update("DELETE FROM app_user WHERE email = 'give-back@example.com'");
    }


    /** 서버가 이 대화에 넣은 글이다. 대기 줄의 글이 다음 turn 으로 나가 사람 메시지로 저장되기를 잠시 기다린 뒤, 남은 대기 글과 사람 메시지를 모은다. */
    private List<String> sent() {
        Instant until = Instant.now().plusSeconds(5);
        while (!PendingQueueFixtures.rows(pending, conversation.id()).isEmpty() && Instant.now().isBefore(until)) {
            Thread.onSpinWait();
        }
        List<String> texts = new ArrayList<>();
        PendingQueueFixtures.rows(pending, conversation.id()).forEach(row -> texts.add(row.content()));
        messages.findByConversationIdOrderByIdAsc(conversation.id()).stream()
            .filter(message -> message.role() == MessageRole.USER)
            .map(ChatMessage::content)
            .forEach(texts::add);
        return texts.stream().flatMap(text -> Stream.ofNullable(text)).toList();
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
