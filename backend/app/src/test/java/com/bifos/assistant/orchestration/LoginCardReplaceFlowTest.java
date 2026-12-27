package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.connector.action.application.ServiceConnectFixture;
import com.bifos.assistant.connector.action.application.port.YieldedLoginCards;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.workloop.application.LoginCardExpirySweep;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.browser.application.port.EarlierLoginCards;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 로그인 카드를 둔 채 사용자가 새 글을 보냈을 때 앞 카드가 자리를 내주고, 새 카드로 바뀌거나 자리를 되찾는 흐름을 실제 DB 와 차례 줄로 본다
 * (docs/features/browser/browser-lock/design.md 의 「새 부탁이 거두는 로그인 카드」).
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=3", "hermes.run-timeout=3m"})
class LoginCardReplaceFlowTest extends SubtaskTestSupport {

    private static final String SITE = "example.org";
    private static final String MARK = "다시부탁";
    private static final String CONNECT = ControlPlaneActions.SERVICE_CONNECT;
    private static final String LOGIN = ControlPlaneActions.BROWSER_LOGIN;

    @Autowired
    BrowserTurnRequests requests;

    @Autowired
    BrowserTurns turns;

    @Autowired
    BrowserTurnHolders holders;

    @Autowired
    BrowserHumanCharge charge;

    @Autowired
    EarlierLoginCards earlierCards;

    @Autowired
    HandoffLogins logins;

    @Autowired
    HandoffButtons buttons;

    @Autowired
    LoginCardExpirySweep expiry;

    @Autowired
    BrowserKeptTabs keptTabs;

    @Autowired
    BrowserLoginRequests loginRequests;

    @Autowired
    YieldedLoginCards yields;

    @Autowired
    ReloginGate gate;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    ConnectorActionBodies bodies;

    @Autowired
    BeanFactory beans;

    private CompletableFuture<Void> answer;


    @AfterEach
    void finishAnswer() {
        if (answer != null) {
            release(MARK);
            answer.join();
            answer = null;
        }
        jdbc.update("DELETE FROM notification WHERE user_id = ?", dad.id());
    }


    @Test
    @DisplayName("사이트 연결 카드를 둔 채 같은 연결을 다시 부탁하면, 새 화면의 코드를 읽어 새 카드로 바꾸고 앞 카드가 하던 일을 새 카드가 이어받는다")
    void replacesCardWithNewCode() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, CONNECT, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);

        assertThat(requests.refusal(again)).as("사용자가 카드를 닫지 않아도 이어 간다").isEmpty();
        assertThat(outcomeOf(card)).as("새 카드가 뜨기 전에는 앞 카드를 닫지 않는다").isNull();
        assertThat(turns.holder(dad.id())).contains(BrowserTurnKeys.of(again));

        Map<String, Object> connected = ServiceConnectFixture.loginScreen(beans, "LOGIN-TAB", "https://example.org/login", SITE)
            .connect(dad, again.id(), "https://example.org/login", false, true, (tab, site) -> {
                assertThat(readable(again)).as("앞 카드와 같은 탭이어도 새 코드를 읽는다").isTrue();
                return Optional.of("7654321");
            });

        assertThat(connected).containsEntry("status", "login_requested").containsEntry("code", "7654321").doesNotContainKey("reused");
        assertThat(outcomeOf(card)).isEqualTo("SUPERSEDED");
        assertThat(openCards()).as("열린 카드는 새 카드 하나다").containsExactly(connected.get("handoff_id").toString());
        assertThat(readable(again)).as("새 카드가 뜨면 그 탭을 지킨다").isFalse();
        ConnectorAction replacement = actions.findByPublicId(UUID.fromString(connected.get("handoff_id").toString())).orElseThrow();
        replacement.attachOpener(bodies);
        assertThat(ServiceConnectArgs.of(replacement).orElseThrow().then()).as("앞 카드가 하던 일을 이어받는다").isTrue();
    }


    @Test
    @DisplayName("다른 방법을 고른 답이 다른 사이트의 로그인 카드를 띄워도 앞 카드가 닫혀 열린 카드는 하나다")
    void closesCardWhenOtherSiteCardOpens() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(requests.refusal(again)).isEmpty();

        Map<String, Object> connected = ServiceConnectFixture.loginScreen(beans, "LOGIN-TAB", "https://example.net/login", "example.net")
            .connect(dad, again.id(), "https://example.net/login", true, true, (tab, site) -> Optional.empty());

        assertThat(connected).containsEntry("status", "login_requested");
        eventually(() -> "SUPERSEDED".equals(outcomeOf(card)), "앞 카드가 닫힌다");
        assertThat(openCards()).containsExactly(connected.get("handoff_id").toString());
    }


    @Test
    @DisplayName("새 답이 카드 없이 그 사이트의 로그인을 확인하면 앞 카드를 닫고, 다른 사이트의 로그인이면 그대로 둔다")
    void closesCardWhenSignedIn() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(requests.refusal(again)).isEmpty();

        earlierCards.signedIn(again, "example.net");
        assertThat(outcomeOf(card)).isNull();

        earlierCards.signedIn(again, SITE);
        assertThat(outcomeOf(card)).isEqualTo("SUPERSEDED");
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"끝남", "실패", "멈춤"})
    @DisplayName("자리를 받은 답이 새 카드를 띄우지 못한 채 끝나거나 실패하거나 멈추면 앞 카드가 자리를 되찾는다")
    void cardHoldsAgainWhenAnswerEnds(String ending) {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        Timestamp passed = screenPassedAt();
        assertThat(requests.refusal(again)).isEmpty();
        assertThat(charge.read(dad.id()).human()).isFalse();
        assertThat(screenPassedAt()).as("새 일에 넘어간 화면으로 적으면 앞 카드가 자리를 되찾지 못한다").isEqualTo(passed);

        switch (ending) {
            case "실패" -> jdbc.update("UPDATE agent_execution SET status = 'FAILED', finished_at = ? WHERE id = ?", Timestamp.from(Instant.now()), again.id());
            case "멈춤" -> jdbc.update("UPDATE agent_execution SET status = 'CANCELLED', finished_at = ? WHERE id = ?", Timestamp.from(Instant.now()), again.id());
            default -> {
                release(MARK);
                answer.join();
                answer = null;
            }
        }
        turns.refresh(dad.id());

        assertThat(outcomeOf(card)).isNull();
        assertThat(charge.read(dad.id()).human()).isTrue();
        assertThat(cardState(earlier)).isEqualTo(HolderState.HANDED);
        assertThat(readable(again)).as("앞 카드가 탭을 다시 지킨다").isFalse();
        assertThat(keptTabs.protection(dad.id(), "LOGIN-TAB", minutesAgo(30), new BrowserTabScope(again.conversationId(), null)))
            .as("자리를 내준 카드가 하나도 없어도 탭을 지키는 조회가 카드를 찾는다").isEqualTo(BrowserTabProtection.KEPT);
        assertThat(logins.screen(dad, earlier.conversationId(), card).step()).as("되찾은 카드에서 로그인 화면을 연다").isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("자리를 내준 사이 서버가 다시 뜨면 앞 카드가 자리를 되찾는다")
    void cardHoldsAgainAfterRestart() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        assertThat(requests.refusal(askAgain(earlier))).isEmpty();

        ((Map<?, ?>)ReflectionTestUtils.getField(yields, "cards")).clear();
        ((Map<?, ?>)ReflectionTestUtils.getField(turns, "lines")).remove(dad.id());

        assertThat(charge.read(dad.id()).human()).isTrue();
        assertThat(cardState(earlier)).isEqualTo(HolderState.HANDED);
        assertThat(outcomeOf(card)).isNull();
    }


    @Test
    @DisplayName("서버가 다시 떠 차례 줄이 비었어도 새 답이 앞 카드의 자리를 받는다")
    void takesOverSeatWithEmptyLine() {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        ((Map<?, ?>)ReflectionTestUtils.getField(turns, "lines")).remove(dad.id());

        assertThat(requests.refusal(again)).isEmpty();
        assertThat(turns.holder(dad.id())).contains(BrowserTurnKeys.of(again));
    }


    @Test
    @DisplayName("두 요청이 함께 앞 카드를 바꾸려 해도 하나만 자리를 받는다")
    void onlyOneAskerTakesTheSeat() throws Exception {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<Boolean>> asks = Stream.generate(() -> CompletableFuture.supplyAsync(() -> {
            try {
                start.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return earlierCards.yieldTo(again);
        })).limit(4).toList();

        start.countDown();

        assertThat(asks.stream().filter(CompletableFuture::join)).hasSize(1);
    }


    @Test
    @DisplayName("다른 일이 차례를 먼저 쥐었으면 자리를 내주지 않는다")
    void keepsCardWhenOtherWorkHoldsTurn() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        ((Map<?, ?>)ReflectionTestUtils.getField(turns, "lines")).remove(dad.id());
        assertThat(turns.takeOver(dad.id(), "none", "turn:other", null)).isTrue();

        assertThat(earlierCards.yieldTo(again)).isFalse();
        assertThat(yielded(card)).isFalse();
    }


    @Test
    @DisplayName("자리를 내준 사이 사용자가 앞 카드에서 화면을 열면 사용자가 이겨, 새 답은 막히고 카드가 남는다")
    void userWinsWithCard() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(requests.refusal(again)).isEmpty();
        assertThat(logins.view(dad, earlier.conversationId(), card).step()).as("비서가 화면을 쓰는 동안 카드는 확인하는 중이다").isEqualTo(LoginStep.WORKING);

        logins.screen(dad, earlier.conversationId(), card);

        assertThat(yielded(card)).isFalse();
        assertThat(charge.read(dad.id()).human()).isTrue();
        assertThat(requests.refusal(again)).as("손댄 카드라 다시 내주지 않는다").isPresent();
        earlierCards.signedIn(again, SITE);
        assertThat(outcomeOf(card)).isNull();
    }


    @Test
    @DisplayName("자리를 내준 사이 사용자가 원격 화면을 만지면 사용자가 이긴다")
    void userWinsWithScreen() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(requests.refusal(again)).isEmpty();

        charge.humanInput(dad.id());

        assertThat(charge.read(dad.id()).human()).isTrue();
        assertThat(yielded(card)).isFalse();
        assertThat(requests.refusal(again)).isPresent();
    }


    @Test
    @DisplayName("자리를 내준 동안 만료 점검이 앞 카드를 닫지 않고, 상한이 지나면 답이 돌고 있어도 닫을 수 있다")
    void expiryWaitsWithinLimit() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(9));
        AgentExecution again = askAgain(earlier);
        assertThat(requests.refusal(again)).isEmpty();
        // 새 화면을 여는 사이 앞 카드가 10분을 넘긴다
        jdbc.update("UPDATE connector_action SET handoff_at = ?, login_activity_at = ? WHERE public_id = ?", Timestamp.from(minutesAgo(11)),
            Timestamp.from(minutesAgo(11)), bytes(card));
        yields.yieldTo(actions.findByPublicId(card).orElseThrow(), again);

        expiry.scheduledSweep();
        assertThat(outcomeOf(card)).isNull();

        Map<UUID, Object> cards = yieldedCards();
        Object held = cards.get(card);
        cards.put(card, yieldedAt(held, Instant.now().minus(YieldedLoginCards.LIMIT)));
        expiry.scheduledSweep();
        assertThat(outcomeOf(card)).isEqualTo("LOGIN_EXPIRED");
    }


    @Test
    @DisplayName("카드를 바꾸는 동안에도 「그만할래요」 는 받는다")
    void acceptsStopWhileYielded() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        assertThat(requests.refusal(askAgain(earlier))).isEmpty();

        buttons.close(dad, earlier.conversationId(), card, HandoffCloseOutcome.STOP);

        assertThat(outcomeOf(card)).isEqualTo("STOPPED");
    }


    @Test
    @DisplayName("사용자가 카드에 값을 냈거나 원격 화면을 만졌으면 새로 부탁해도 자리를 내주지 않는다")
    void touchedCardStays() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);

        jdbc.update("UPDATE connector_action SET login_activity_at = ? WHERE public_id = ?", Timestamp.from(Instant.now()), bytes(card));
        assertThat(requests.refusal(again)).as("카드에 값을 냈다. 휴대폰 승인을 기다리는 카드도 여기 든다").isPresent();

        jdbc.update("UPDATE connector_action SET login_activity_at = NULL WHERE public_id = ?", bytes(card));
        charge.humanInput(dad.id());
        charge.refresh(dad.id());
        assertThat(requests.refusal(again)).as("원격 화면을 만졌다").isPresent();
    }


    @Test
    @DisplayName("카드 요청이 도는 중이면 자리를 내주지 않는다")
    void keepsCardWhileSubmitting() {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(gate.enterCard(dad.id())).isTrue();
        try {
            assertThat(requests.refusal(again)).isPresent();
        } finally {
            gate.leaveCard(dad.id());
        }
    }


    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"HUMAN_STEP, browser_login", "PAYMENT_AUTH, browser_login", "SIMPLE_AUTH, browser_simple_auth"})
    @DisplayName("결제 인증, 직접 할 단계, 간편인증 카드는 새로 부탁해도 그대로이고, 로그인 카드가 함께 떠 있으면 그것도 그대로다")
    void otherCardsStay(String need, String tool) {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        insertCard(earlier, tool, need, minutesAgo(2));

        assertThat(requests.refusal(askAgain(earlier))).isPresent();
        assertThat(openCards()).hasSize(1);
    }


    @Test
    @DisplayName("다른 대화의 로그인 카드는 자리를 내주지 않는다")
    void keepsCardOfOtherConversation() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        Conversation other = conversations.save(Conversation.startedBy(dad.id(), "다른 대화", earlier.agentId(), Instant.now()));
        jdbc.update("UPDATE connector_action SET conversation_id = ? WHERE public_id = ?", other.id(), bytes(card));

        assertThat(requests.refusal(askAgain(earlier))).isPresent();
        assertThat(outcomeOf(card)).isNull();
    }


    @Test
    @DisplayName("카드보다 먼저 보낸 글로 시작한 답은 그 카드의 자리를 받지 못한다")
    void keepsCardNewerThanMessage() {
        AgentExecution earlier = earlierTurn();
        AgentExecution again = askAgain(earlier);
        insertCard(earlier, LOGIN, "LOGIN", Instant.now().plusSeconds(5));

        assertThat(earlierCards.yieldTo(again)).isFalse();
    }


    @Test
    @DisplayName("예약 작업과 카드를 마쳐 이어 가는 답은 스스로 로그인 카드의 자리를 받지 못한다")
    void keepsCardForRunsWithoutNewRequest() {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, LOGIN, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", again.id());
        assertThat(earlierCards.yieldTo(executions.findById(again.id()).orElseThrow())).as("예약 작업").isFalse();

        jdbc.update("UPDATE agent_execution SET unattended = FALSE WHERE id = ?", again.id());
        String parts = jdbc.queryForObject("SELECT CAST(sent_parts AS CHAR) FROM chat_message WHERE id = ?", String.class, again.questionMessageId());
        assertThat(parts).as("보통 글에는 이어 가는 표시가 없다").satisfiesAnyOf(value -> assertThat(value).isNull(),
            value -> assertThat(value).doesNotContain("continued"));
        AgentExecution continued = mock(AgentExecution.class, delegatesTo(executions.findById(again.id()).orElseThrow()));
        when(continued.questionMessageId()).thenReturn(null);
        assertThat(earlierCards.yieldTo(continued)).as("질문 없이 이어 가는 답").isFalse();
    }


    /** 그 실행이 로그인 카드의 탭을 읽을 수 있는가. 도구가 묻는 두 자리를 함께 본다. */
    private boolean readable(AgentExecution run) {
        return !loginRequests.waiting(dad.id(), "LOGIN-TAB")
            && keptTabs.protection(dad.id(), "LOGIN-TAB", minutesAgo(30), new BrowserTabScope(run.conversationId(), null)) == BrowserTabProtection.FREE;
    }


    private boolean yielded(UUID card) {
        return yields.yielded(actions.findByPublicId(card).orElseThrow());
    }


    @SuppressWarnings("unchecked")
    private Map<UUID, Object> yieldedCards() {
        return (Map<UUID, Object>)ReflectionTestUtils.getField(yields, "cards");
    }


    /** 자리를 내준 시각만 바꾼 같은 기록이다. */
    private static Object yieldedAt(Object held, Instant at) {
        try {
            var constructor = held.getClass().getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            return constructor.newInstance(ReflectionTestUtils.invokeMethod(held, "card"), ReflectionTestUtils.invokeMethod(held, "treeRootId"),
                ReflectionTestUtils.invokeMethod(held, "activityAt"), at);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }


    private Timestamp screenPassedAt() {
        return jdbc.queryForObject("SELECT screen_passed_at FROM user_browser WHERE user_id = ?", Timestamp.class, dad.id());
    }


    private AgentExecution earlierTurn() {
        runningBrowser();
        AgentExecution earlier = originTurn();
        assertThat(requests.refusal(earlier)).isEmpty();
        // 화면이 앞 답에 넘어온 시각을 카드보다 앞으로 둔다. 뒤면 그 카드를 화면이 넘어가기 전의 옛 카드로 본다
        jdbc.update("UPDATE user_browser SET screen_passed_at = ? WHERE user_id = ?", Timestamp.from(minutesAgo(10)), dad.id());
        return earlier;
    }


    /** 같은 대화에 사람의 새 글이 와서 답이 도는 중이다. */
    private AgentExecution askAgain(AgentExecution earlier) {
        turns.refresh(dad.id());
        held(MARK);
        answer = CompletableFuture.runAsync(() -> chat.send(dad, earlier.conversationId(), MARK + " 를 한다", CHIEF));
        List<AgentExecution> found = new ArrayList<>();
        eventually(() -> {
            found.clear();
            executions.findAll().stream().filter(run -> run.subtaskId() == null && run.status().name().equals("RUNNING")).forEach(found::add);
            return !found.isEmpty() && questions.messageIdOf(found.getFirst().id()).isPresent();
        }, "새 글의 답이 돈다");
        // 실행을 읽은 뒤에 질문 번호가 적힐 수 있어 다시 읽는다
        return executions.findById(found.getFirst().id()).orElseThrow();
    }


    private HolderState cardState(AgentExecution earlier) {
        return holders.state(dad.id(), BrowserTurnKeys.of(earlier), charge.read(dad.id()));
    }


    private static Instant minutesAgo(int minutes) {
        return Instant.now().minusSeconds(minutes * 60L + 5);
    }


    private List<String> openCards() {
        return jdbc.query("SELECT public_id FROM connector_action WHERE user_id = ? AND handoff_need = 'LOGIN' AND handoff_closed_at IS NULL",
            (row, index) -> {
                ByteBuffer id = ByteBuffer.wrap(row.getBytes(1));
                return new UUID(id.getLong(), id.getLong()).toString();
            }, dad.id());
    }


    private String outcomeOf(UUID card) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(card));
    }


    private UUID insertCard(AgentExecution origin, String tool, String need, Instant at) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, origin_execution_id, conversation_id, dedupe_key, args_sha256, args_json, created_at, expires_at,"
                + " handoff_need, handoff_tab, handoff_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 'READ', 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, ?, 'LOGIN-TAB', ?)",
            bytes(publicId), dad.id(), origin.agentId(), ControlPlaneActions.CONNECTOR_ID, tool,
            ControlPlaneActions.hermesTool(tool), origin.id(), origin.conversationId(),
            UUID.randomUUID().toString(), "0".repeat(64), new ServiceConnectArgs(SITE, true).json(), Timestamp.from(at),
            Timestamp.from(at.plusSeconds(600)), need, Timestamp.from(at));
        return publicId;
    }
}
