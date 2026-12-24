package com.bifos.assistant.connector.browserlock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.browserlock.application.BrowserHandoffFinisher;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.domain.type.UserRole;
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
 * 카드를 마치면 멈춘 일이 이어 가는지 실제 DB 로 본다. 규칙은 {@code docs/features/browser/browser-lock/flow.md} 의 「카드를 마친 뒤 이어 가기」 와 스펙
 * REQ7, DECISION31, DECISION32 다. 서버가 넣은 글은 대기 줄에 있거나, 이미 다음 turn 이 열려 사람 메시지로 저장됐다.
 */
@BackendIntegrationTest
class BrowserHandoffFinishFlowTest {

    private static final String PROFILE = "give-back-test";
    private static final String TITLE = "카드 마침 대화";
    private static final String CONTINUED = HandoffNeed.HUMAN_BROWSER.done();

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
    BrowserHandoffFinisher finisher;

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
        jdbc.update("INSERT INTO user_browser (user_id, status, profile_key, last_active_at, started_at, created_at, updated_at, version)"
            + " VALUES (?, 'RUNNING', ?, ?, ?, ?, ?, 0)", owner.id(), "c".repeat(64), started, started, started, started);
        browserId = jdbc.queryForObject("SELECT id FROM user_browser WHERE user_id = ?", Long.class, owner.id());
    }


    @Test
    @DisplayName("먼저 뜬 카드에 막힌 일의 카드에서 「다 했어요」 를 누르면 카드를 닫고, 이어 가는 글은 그 대화의 화면이 보내므로 서버는 넣지 않는다")
    void blockedCardDoneContinuesFromScreen() {
        UUID card = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(4)));

        HandoffCloseResult result = buttons.close(user(), conversation.id(), card, HandoffCloseOutcome.DONE);

        assertThat(result).isEqualTo(HandoffCloseResult.CONTINUE);
        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(sent()).noneMatch(text -> text.contains(CONTINUED));
    }


    @Test
    @DisplayName("읽기 전용 대화의 멈춘 답은 카드를 마치면 대기 메시지를 넣지 않고 이어 가는 turn 으로 정해 둔 글을 넣는다")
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

        finisher.finish(user(), card);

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
    @DisplayName("서버의 카드 마침은 그 카드 하나만 닫고 그 카드의 글을 서버가 넣으며, 다른 대화의 결제 카드는 그대로 남는다")
    void finishClosesOnlyThatCard() {
        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        UUID other = card("PAYMENT", now.minus(Duration.ofMinutes(3)), origin, elsewhere);
        UUID shown = card("PAYMENT", now.minus(Duration.ofMinutes(2)));

        HandoffCloseView view = finisher.finish(user(), shown);

        assertThat(view.result()).isEqualTo(HandoffCloseResult.CONTINUE);
        assertThat(outcomeOf(shown)).isEqualTo("DONE");
        assertThat(outcomeOf(other)).isNull();
        assertThat(sent()).filteredOn(text -> text.contains("결제를 마쳤어요")).hasSize(1);
    }


    @Test
    @DisplayName("서버의 카드 마침은 화면에서 열 수 없는 점검 자리 대화의 카드도 대화 번호 없이 마친다")
    void finishClosesCardOfUnopenableConversation() {
        Conversation check = conversations.save(Conversation.startedForCheckRun(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        UUID card = card("PAYMENT", now.minus(Duration.ofMinutes(2)), origin, check);

        finisher.finish(user(), card);

        assertThat(outcomeOf(card)).isEqualTo("DONE");
    }


    @Test
    @DisplayName("서버의 카드 마침은 남의 카드와 이미 닫힌 카드를 없는 카드와 같은 응답으로 거절한다")
    void finishRefusesOthersAndClosedCards() {
        UUID card = card("PAYMENT", now.minus(Duration.ofMinutes(2)));
        CurrentUser stranger = new CurrentUser(owner.id() + 100_000, "stranger@example.com", "남", 1L, UserRole.MEMBER);

        assertThatThrownBy(() -> finisher.finish(stranger, card))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThat(outcomeOf(card)).isNull();

        finisher.finish(user(), card);
        assertThatThrownBy(() -> finisher.finish(user(), card))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThatThrownBy(() -> finisher.finish(user(), UUID.randomUUID()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
    }


    @Test
    @DisplayName("카드로 멈춘 답을 마치면 같은 대화의 이어 가는 답이 도구의 차례 청하기로 맡아 둔 차례를 받고, 다른 대화의 일은 기다린다")
    void resumingAnswerTakesReservedTurn() {
        AgentExecution stopped = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(stopped).granted()).isTrue();

        UUID card = card("HUMAN_STEP", Instant.now(), stopped, conversation);
        owners.refreshed(owner.id());
        assertThat(turnRequests.request(stopped).reason()).isEqualTo(BrowserTurnReason.HANDED);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", stopped.id());
        finisher.finish(user(), card);

        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution other = McpCallSigner.running(executions, agents, owner.id(), elsewhere.id(), PROFILE, "fos-" + UUID.randomUUID());
        AgentExecution resumed = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        BrowserTurnAnswer waiting = turnRequests.request(other);
        assertThat(waiting.granted()).as("다른 대화의 일은 맡아 둔 차례 뒤에서 기다린다").isFalse();
        assertThat(waiting.reason()).isEqualTo(BrowserTurnReason.OTHER);
        assertThat(turnRequests.request(resumed).granted()).as("같은 대화의 이어 가는 답이 맡아 둔 차례를 받는다").isTrue();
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
