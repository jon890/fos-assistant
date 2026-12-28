package com.bifos.assistant.connector.browserlock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.workloop.application.LoginCardReopens;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 카드의 「다 했어요」 뒤를 서버가 이어 가는지 실제 DB 로 본다. 화면은 글을 보내지 않는다. 규칙은 {@code docs/features/chat/mobile-default-chat/design.md} 의
 * 「단추 닫기 API」 다.
 */
@BackendIntegrationTest
class CardDoneByServerTest {

    private static final String PROFILE = "card-done-by-server-test";
    private static final String TITLE = "카드 마침을 서버가 잇는 대화";
    private static final String EMAIL = "card-done-by-server@example.com";
    private static final String PRESS_AGAIN = "작업을 이어 가지 못했어요. 카드에서 다시 눌러 주세요.";

    @Autowired
    HandoffButtons buttons;

    @Autowired
    ConnectorHandoffs handoffs;

    @Autowired
    HandoffLoginContinuation continuation;

    @Autowired
    LoginCardReopens reopens;

    @Autowired
    ConnectorActionRepository actions;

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

    @Autowired
    TrackingBackgroundTasks background;

    @Autowired
    ChatService chat;

    @Autowired
    TurnCancellation turns;

    @Autowired
    NotificationService notifications;

    @Autowired
    PlatformTransactionManager transactionManager;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;
    private AgentExecution asking;


    @BeforeEach
    void setUp() {
        cleanup();
        owner = users.save(AppUser.of(EMAIL, "주인", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE, owner.id());
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), Instant.now().minus(Duration.ofHours(2))));
        asking = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
    }


    @Test
    @DisplayName("답이 도는 중에 「다 했어요」 를 두 번 눌러도 카드는 그 답이 끝날 때 닫히고, 사용자 메시지 없이 카드를 띄운 실행을 이어 한 번만 이어 간다")
    void pressedTwiceWhileAnswerRunsContinuesOnce() throws Exception {
        continuationStarts();
        TurnHandle running = turns.open(owner.id(), conversation.id());
        UUID card = card("HUMAN_BROWSER");

        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(finish(card)).as("새로 고침해 다시 보인 카드를 또 눌렀다").isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(outcomeOf(card)).as("답이 도는 동안 카드는 열려 있다").isNull();
        verify(chat, never()).runContinuation(any(), eq(conversation.id()), any(), anyString(), any(), any());

        turns.close(running);
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        verify(chat, times(1)).runContinuation(any(), eq(conversation.id()), any(), contains("먼저 뜬 카드의 일을 마쳤어요."), eq(asking.id()), any());
        assertThat(lines(MessageRole.USER)).isEmpty();
        assertThat(finish(card)).as("이어 간 뒤에 다시 눌렀다").isEqualTo(HandoffCloseResult.ALREADY_CLOSED);
    }


    @Test
    @DisplayName("로그인 카드 뒤에 글을 쓰고 앱에서 승인만 하면, 그 글과 정하는 기준을 받은 실행이 한 번만 열리고 승인이 두 번 알려져도 더 열리지 않는다")
    void approvalAfterMessageOpensOneRunWithLaterWords() throws Exception {
        continuationStarts();
        UUID id = card("LOGIN");
        ConnectorAction card = actions.findByPublicId(id).orElseThrow();
        messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "그만해", Instant.now().plusSeconds(1)));
        messages.save(ChatMessage.fromAssistant(conversation.id(), "멈췄어요.", asking.id(), Instant.now().plusSeconds(2)));

        assertThat(buttons.closeConfirmed(user(), card).result()).isEqualTo(HandoffCloseResult.RESUMED);
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(buttons.closeConfirmed(user(), card).result()).isEqualTo(HandoffCloseResult.ALREADY_CLOSED);
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(outcomeOf(id)).isEqualTo("DONE");
        verify(chat, times(1)).runContinuation(any(), eq(conversation.id()), any(), contains("스스로 정한다"), eq(asking.id()), any());
        verify(chat, times(1)).runContinuation(any(), eq(conversation.id()), any(), contains("[사용자가 쓴 글]\n1. 그만해"), eq(asking.id()), any());
    }


    @Test
    @DisplayName("로그인 카드 뒤에 쓴 글이 답을 받지 못했으면 승인해도 이어 가는 실행을 열지 않고, 그 글이 마지막 줄로 남아 다시 시도할 수 있다")
    void approvalAfterUnansweredMessageKeepsRetry() throws Exception {
        continuationStarts();
        UUID id = card("LOGIN");
        ConnectorAction card = actions.findByPublicId(id).orElseThrow();
        messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "내일 날씨 알려 줘", Instant.now().plusSeconds(1)));

        buttons.closeConfirmed(user(), card);
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(outcomeOf(id)).isEqualTo("MOVED_ON");
        verify(chat, never()).runContinuation(any(), eq(conversation.id()), any(), anyString(), any(), any());
        assertThat(chat.unanswered(conversation.id())).isTrue();
        assertThat(lines(MessageRole.SYSTEM)).isEmpty();
    }


    @Test
    @DisplayName("미룬 이어 가기를 답이 끝난 뒤 시작하지 못하면 카드가 열린 채 남고 다시 눌러 달라는 알림 줄이 남으며, 다시 누르면 이어 간다")
    void cardStaysWhenDeferredContinuationIsRefused() throws Exception {
        continuationStarts();
        TurnHandle running = turns.open(owner.id(), conversation.id());
        UUID card = card("HUMAN_BROWSER");
        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);

        jdbc.update("UPDATE agent SET enabled = FALSE WHERE id = ?", agent.id());
        try {
            turns.close(running);
            background.awaitIdle(Duration.ofSeconds(20));
        } finally {
            jdbc.update("UPDATE agent SET enabled = TRUE WHERE id = ?", agent.id());
        }
        assertThat(outcomeOf(card)).isNull();
        assertThat(lines(MessageRole.SYSTEM)).containsExactly(PRESS_AGAIN);

        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(outcomeOf(card)).isEqualTo("DONE");
    }


    @ParameterizedTest(name = "{0} 카드")
    @ValueSource(strings = {"HUMAN_BROWSER", "LOGIN"})
    @DisplayName("카드를 닫은 뒤 이어 가는 실행이 생기기 전에 실패하면 로그인 카드도 다시 열리고, 다시 누르면 같은 카드로 이어 간다")
    void cardReopensWhenExecutionNeverStarts(String need) throws Exception {
        doAnswer(call -> {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "not started");
        }).when(chat).runContinuation(any(), eq(conversation.id()), any(), anyString(), any(), any());
        UUID card = card(need);

        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(outcomeOf(card)).as("다시 열렸다").isNull();
        assertThat(jdbc.queryForObject("SELECT handoff_closed_at FROM connector_action WHERE public_id = ?", Timestamp.class, bytes(card))).isNull();
        assertThat(lines(MessageRole.SYSTEM)).containsExactly(PRESS_AGAIN);

        continuationStarts();
        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(outcomeOf(card)).startsWith("DONE");
    }


    @Test
    @DisplayName("이어 가는 실행이 생긴 뒤 실패하면 카드는 다시 뜨지 않고 다시 맡겨 달라는 알림 줄이 남는다")
    void cardStaysClosedWhenStartedExecutionFails() throws Exception {
        doAnswer(call -> {
            started(call.getArgument(5));
            throw new ApiException(ErrorCode.HERMES_RUN_FAILED, "failed");
        }).when(chat).runContinuation(any(), eq(conversation.id()), any(), anyString(), any(), any());
        UUID card = card("HUMAN_BROWSER");

        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(lines(MessageRole.SYSTEM)).containsExactly("작업을 이어 가지 못했어요. 다시 맡겨 주세요.");
    }


    @Test
    @DisplayName("뒤에서 끝난 다시 로그인이 미뤄진 채 카드가 만료돼 다시 열기를 누르면, 여는 중에 멈추지 않고 답이 끝난 뒤 이어 간다")
    void reopenIsNotDroppedAsDuplicate() throws Exception {
        continuationStarts();
        TurnHandle running = turns.open(owner.id(), conversation.id());
        UUID id = card("LOGIN");
        ConnectorAction card = actions.findByPublicId(id).orElseThrow();
        assertThat(continuation.resumeWhenIdle(new LoginContinuationRequest(user(), conversation.id(), asking.id(), "다시 로그인했어요.",
            () -> handoffs.close(card, false, HandoffOutcome.DONE), id, null), () -> {
            })).isTrue();
        assertThat(handoffs.close(card, false, HandoffOutcome.LOGIN_EXPIRED)).isTrue();
        jdbc.update("UPDATE connector_action SET login_dispatch = 'REOPENABLE', login_site = 'naver.com' WHERE public_id = ?", bytes(id));

        reopens.reopen(user(), conversation.id(), id);
        assertThat(dispatchOf(id)).as("답이 도는 동안").isEqualTo("REOPENING");
        turns.close(running);
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(dispatchOf(id)).isEqualTo("REOPENED");
        verify(chat, times(1)).runContinuation(any(), eq(conversation.id()), any(), anyString(), eq(asking.id()), any());
    }


    private String dispatchOf(UUID card) {
        return jdbc.queryForObject("SELECT login_dispatch FROM connector_action WHERE public_id = ?", String.class, bytes(card));
    }


    @Test
    @DisplayName("미루는 사이 다른 창에서 그만둔 카드면, 이어 가지 못해도 다시 누르라는 알림 줄을 남기지 않는다")
    void doesNotAskToPressClosedCard() throws Exception {
        TurnHandle running = turns.open(owner.id(), conversation.id());
        UUID id = card("HUMAN_BROWSER");
        assertThat(finish(id)).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(handoffs.close(actions.findByPublicId(id).orElseThrow(), false, HandoffOutcome.STOPPED)).isTrue();

        jdbc.update("UPDATE agent SET enabled = FALSE WHERE id = ?", agent.id());
        try {
            turns.close(running);
            background.awaitIdle(Duration.ofSeconds(20));
        } finally {
            jdbc.update("UPDATE agent SET enabled = TRUE WHERE id = ?", agent.id());
        }

        assertThat(outcomeOf(id)).isEqualTo("STOPPED");
        assertThat(lines(MessageRole.SYSTEM)).isEmpty();
    }


    @Test
    @DisplayName("서버가 스스로 닫은 로그인 카드를 이어 가지 못해 다시 열면, 카드를 띄울 때 이미 알렸어도 알림을 한 건 더 낸다")
    void notifiesAgainWhenServerClosedCardReopens() {
        ConnectorAction card = actions.findByPublicId(card("LOGIN")).orElseThrow();
        handoffs.announce(card);
        assertThat(notices()).isEqualTo(1);
        assertThat(handoffs.close(card, false, HandoffOutcome.DONE)).isTrue();

        assertThat(handoffs.giveBackAndNotify(card, HandoffOutcome.DONE)).isTrue();

        assertThat(notices()).isEqualTo(2);
        assertThat(handoffs.giveBackAndNotify(card, HandoffOutcome.DONE)).as("이미 열려 있다").isFalse();
        assertThat(notices()).isEqualTo(2);
    }


    @Test
    @DisplayName("다시 연 카드의 알림 저장이 실패해도 카드는 열린 채 남는다")
    void cardStaysOpenWhenReopenNoticeFails() {
        UUID id = card("LOGIN");
        ConnectorAction card = actions.findByPublicId(id).orElseThrow();
        assertThat(handoffs.close(card, false, HandoffOutcome.DONE)).isTrue();
        // 트랜잭션 프록시를 거치면 stub 을 거는 호출이 MANDATORY 에 걸려 그 안의 spy 에 건다
        NotificationService spy = AopTestUtils.getUltimateTargetObject(notifications);
        doThrow(new IllegalStateException("notification not saved")).when(spy)
            .notify(eq(owner.id()), any(), anyString(), any(), any(), eq(id));

        assertThat(handoffs.giveBackAndNotify(card, HandoffOutcome.DONE)).isTrue();

        assertThat(outcomeOf(id)).isNull();
        assertThat(jdbc.queryForObject("SELECT handoff_closed_at FROM connector_action WHERE public_id = ?", Timestamp.class, bytes(id))).isNull();
        assertThat(notices()).isZero();
    }


    @Test
    @DisplayName("부르는 쪽의 트랜잭션 안에서 카드를 다시 열면 그 트랜잭션이 커밋한 뒤에 알림 한 건을 낸다")
    void notifiesAfterCallerCommits() {
        ConnectorAction card = actions.findByPublicId(card("LOGIN")).orElseThrow();
        assertThat(handoffs.close(card, false, HandoffOutcome.DONE)).isTrue();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(handoffs.giveBackAndNotify(card, HandoffOutcome.DONE)).isTrue();
            assertThat(notices()).as("커밋 전").isZero();
        });

        assertThat(notices()).isEqualTo(1);
    }


    private Integer notices() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ?", Integer.class, owner.id());
    }


    private void continuationStarts() {
        doAnswer(call -> {
            started(call.getArgument(5));
            return null;
        }).when(chat).runContinuation(any(), eq(conversation.id()), any(), anyString(), any(), any());
    }


    private void started(Consumer<ChatEvent> relay) {
        AgentExecution next = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        relay.accept(ChatEvent.started(null, next.id(), null));
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", next.id());
    }


    private List<String> lines(MessageRole role) {
        return messages.findByConversationIdOrderByIdAsc(conversation.id()).stream()
            .filter(message -> message.role() == role).map(ChatMessage::content).toList();
    }


    private HandoffCloseResult finish(UUID card) {
        return buttons.close(user(), conversation.id(), card, HandoffCloseOutcome.DONE);
    }


    private CurrentUser user() {
        return new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
    }


    private String outcomeOf(UUID card) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(card));
    }


    /** 승인이 필요 없는 도구가 넘긴 카드다. 실제 줄처럼 상태를 비운다. 채우면 전하지 않은 승인 결과로 읽힌다. */
    private UUID card(String need) {
        UUID publicId = UUID.randomUUID();
        Timestamp at = Timestamp.from(Instant.now());
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at)"
                + " VALUES (?, ?, ?, 'fos-assistant', 'browser_page_act', 'fos_browser_page_act', 'READ', 'ALLOWED', TRUE, NULL, ?, ?, ?,"
                + " ?, ?, ?, ?)",
            bytes(publicId), owner.id(), agent.id(), asking.id(), conversation.id(), UUID.randomUUID().toString(), "0".repeat(64), at, need, at);
        return publicId;
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }


    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM notification WHERE user_id IN (SELECT id FROM app_user WHERE email = ?)", EMAIL);
        jdbc.update("DELETE FROM connector_action WHERE user_id IN (SELECT id FROM app_user WHERE email = ?)", EMAIL);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = ?)", TITLE);
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE);
        jdbc.update("DELETE FROM app_user WHERE email = ?", EMAIL);
    }
}
