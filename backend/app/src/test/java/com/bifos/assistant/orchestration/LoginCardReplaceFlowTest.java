package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.lock.application.BrowserHandovers;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HeldLogin;
import com.bifos.assistant.browser.lock.application.dto.HeldLogin.State;
import com.bifos.assistant.browser.lock.application.dto.LoginCardWish;
import com.bifos.assistant.browser.lock.application.port.HeldLoginCards;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.connector.action.application.ServiceConnectFixture;
import com.bifos.assistant.connector.action.application.YieldedLoginCards;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.workloop.application.LoginCardExpirySweep;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.error.ApiException;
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
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 로그인 카드를 둔 채 사람이 새 글을 보냈을 때 그 카드를 새 카드로 바꾸는 흐름을 실제 DB 와 차례 줄로 본다(docs/features/browser/browser-lock/design.md 의
 * "열린 로그인 카드의 교체").
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=3", "hermes.run-timeout=3m"})
class LoginCardReplaceFlowTest extends SubtaskTestSupport {

    private static final String SITE = "example.org";
    private static final String MARK = "다시부탁";

    @Autowired
    BrowserTurnRequests requests;

    @Autowired
    BrowserTurns turns;

    @Autowired
    BrowserTurnHolders holders;

    @Autowired
    BrowserHumanCharge charge;

    @Autowired
    BrowserHandovers handovers;

    @Autowired
    HeldLoginCards heldLogins;

    @Autowired
    McpBrowserTurnWaitTool turnWait;

    @Autowired
    HandoffLogins logins;

    @Autowired
    HandoffButtons buttons;

    @Autowired
    BrowserLogins browserLogins;

    @Autowired
    LoginCardExpirySweep expiry;

    @Autowired
    BrowserKeptTabs keptTabs;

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
    @DisplayName("로그인 카드를 둔 채 같은 로그인을 다시 부탁하면 앞 카드가 새 카드로 바뀌고 새 코드를 받으며, 하던 일은 새 카드가 이어받는다")
    void replacesCardWithNewCode() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(requests.refusal(again)).as("앞 카드가 브라우저를 붙잡아 막힌다").isPresent();

        assertThat(text(turnWait.await(caller(again), LoginCardWish.REPLACE))).contains("\"status\":\"granted\"", "첫 줄");
        assertThat(outcomeOf(card)).as("새 카드가 뜨기 전에는 앞 카드를 닫지 않는다").isNull();
        assertThat(turns.holder(dad.id())).contains(BrowserTurnKeys.of(again));

        // 실제 브라우저처럼 앞 카드와 같은 탭에서 새 로그인 화면을 연다. 코드를 읽을 때 앞 카드가 그 탭을 막으면 새 코드를 놓친다
        yieldFrom(card, again, 100);
        assertThat(readable(again)).as("넘겨받은 답은 앞 화면 뒤에 연 문서만 읽는다").hasValue(100);
        Map<String, Object> connected = ServiceConnectFixture.loginScreen(beans, "LOGIN-TAB", "https://example.org/login", SITE)
            .connect(dad, again.id(), "https://example.org/login", false, true, (tab, site) -> {
                assertThat(readable(again)).as("코드를 읽을 때까지 새 화면을 읽을 수 있다").hasValue(100);
                assertThat(readable(earlier)).as("같은 대화라도 다른 실행은 읽지 못한다").isEmpty();
                assertThat(keptTabs.readableAfter(BrowserKeys.browser(dad.id()), tab, minutesAgo(30))).as("어느 일인지 모르면 읽지 못한다").isEmpty();
                assertThat(keptTabs.kept(dad.id(), tab, minutesAgo(30))).as("탭 닫기는 그 탭을 닫지 않는다").isTrue();
                return Optional.of("7654321");
            });
        assertThat(readable(again)).as("새 카드가 뜨면 다시 지킨다").isEmpty();

        assertThat(connected).containsEntry("status", "login_requested").containsEntry("code", "7654321").doesNotContainKey("reused");
        assertThat(outcomeOf(card)).isEqualTo("SUPERSEDED");
        assertThat(openCards()).as("열린 카드는 새 카드 하나다").containsExactly(connected.get("handoff_id").toString());
        ConnectorAction replacement = actions.findByPublicId(UUID.fromString(connected.get("handoff_id").toString())).orElseThrow();
        replacement.attachOpener(bodies);
        assertThat(ServiceConnectArgs.of(replacement).orElseThrow().then()).as("앞 카드가 하던 일을 이어받는다").isTrue();
    }


    @Test
    @DisplayName("로그인 카드를 둔 채 다른 일을 부탁하면 기다리지 않고 카드 때문에 못 쓴다는 까닭을 바로 받고, 카드는 그대로다")
    void tellsReasonWithoutWaiting() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution other = askAgain(earlier);
        Instant started = Instant.now();

        String told = text(turnWait.await(caller(other), LoginCardWish.ASK));

        assertThat(told).contains("\"status\":\"login_card_open\"", SITE, "\"opened_minutes_ago\":3", "\"replaceable\":true", "되풀이해 부르지 않는다");
        assertThat(Instant.now()).as("차례를 기다리지 않는다").isBefore(started.plusSeconds(10));
        assertThat(outcomeOf(card)).isNull();
        assertThat(cardState(earlier)).isEqualTo(HolderState.HANDED);
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PAYMENT", "CAPTCHA", "SIMPLE_AUTH"})
    @DisplayName("결제나 캡차, 간편인증 카드가 붙잡았으면 바꾸지 않고 지금처럼 기다린다")
    void keepsOtherCards(String need) {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, need, minutesAgo(3));

        assertThat(find(askAgain(earlier))).isEmpty();
        assertThat(outcomeOf(card)).isNull();
        assertThat(cardState(earlier)).isEqualTo(HolderState.HANDED);
    }


    @Test
    @DisplayName("로그인 카드와 결제 카드가 함께 열려 있으면 바꾸지 않는다")
    void keepsLoginBesidePayment() {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, "LOGIN", minutesAgo(3));
        insertCard(earlier, "PAYMENT", minutesAgo(2));

        assertThat(find(askAgain(earlier))).isEmpty();
    }


    @Test
    @DisplayName("사람이 「직접 할게요」 로 가져간 화면이면 바꾸지 않는다")
    void keepsTakenScreen() {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        handovers.takeOver(dad.id(), null);

        assertThat(find(again)).isEmpty();
    }


    @Test
    @DisplayName("다른 대화의 로그인 카드는 바꾸지 않는다")
    void keepsCardOfOtherConversation() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        Conversation other = conversations.save(Conversation.startedBy(dad.id(), "다른 대화", earlier.agentId(), Instant.now()));
        jdbc.update("UPDATE connector_action SET conversation_id = ? WHERE public_id = ?", other.id(), bytes(card));

        assertThat(find(askAgain(earlier))).isEmpty();
        assertThat(outcomeOf(card)).isNull();
        assertThat(cardState(earlier)).isEqualTo(HolderState.HANDED);
    }


    @Test
    @DisplayName("카드보다 먼저 온 글로 시작한 답은 그 카드를 바꾸지 못한다")
    void keepsCardNewerThanMessage() {
        AgentExecution earlier = earlierTurn();
        AgentExecution again = askAgain(earlier);
        insertCard(earlier, "LOGIN", Instant.now().plusSeconds(5));

        assertThat(find(again)).isEmpty();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"unattended = TRUE", "parent_execution_id = id", "delegation_key = 'delegated'"})
    @DisplayName("예약 작업이나 맡긴 실행은 로그인 카드를 바꾸지 못한다")
    void keepsCardForRunsWithoutPerson(String column) {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        jdbc.update("UPDATE agent_execution SET " + column + " WHERE id = ?", again.id());

        assertThat(find(again)).isEmpty();
    }


    @Test
    @DisplayName("사람의 새 글 없이 앞 답을 이어 가는 실행은 로그인 카드를 바꾸지 못한다")
    void keepsCardForContinuedRun() {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        questions.continueFrom(again.id(), earlier.id());

        assertThat(find(again)).isEmpty();
    }


    @Test
    @DisplayName("카드에서 값을 내는 중이면 바꾸지 않고 확인하는 중이라고 답한다")
    void keepsCardWhileSubmitting() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(gate.enterCard(dad.id())).isTrue();
        try {
            assertThat(state(again)).isEqualTo(State.CHECKING);
        } finally {
            gate.leaveCard(dad.id());
        }
        assertThat(cardState(earlier)).isEqualTo(HolderState.HANDED);
        assertThat(outcomeOf(card)).isNull();
    }


    @Test
    @DisplayName("원격 화면을 조작하는 중이면 바꾸지 않는다")
    void keepsCardWhileHandsOn() {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        charge.read(dad.id());
        charge.humanInput(dad.id());

        assertThat(state(again)).isEqualTo(State.HANDS_ON);
        assertThat(cardState(earlier)).isEqualTo(HolderState.HANDED);
    }


    @Test
    @DisplayName("로그인은 끝났고 저장할 값을 카드에 다시 넣어 달라고 기다리면, 곧 끝난다고 하지 않고 카드에서 마쳐 달라고 답한다")
    void keepsCardAwaitingReentry() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        logins.screen(dad, earlier.conversationId(), card);
        AgentExecution again = askAgain(earlier);
        Object progress = ((Map<?, ?>)ReflectionTestUtils.getField(browserLogins, "entries")).get(card);
        ReflectionTestUtils.setField(progress, "step", LoginStep.DONE);
        assertThat(state(again)).as("값을 다시 받지 않으면 서버가 곧 끝낸다").isEqualTo(State.CHECKING);

        ReflectionTestUtils.setField(progress, "reenter", true);
        assertThat(state(again)).isEqualTo(State.HANDS_ON);
        assertThat(outcomeOf(card)).isNull();
    }


    @Test
    @DisplayName("바꾸기 직전에 로그인이 확인됐으면 바꾸지 않는다")
    void keepsConfirmedLogin() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        jdbc.update("UPDATE connector_action SET login_dispatch = 'CONFIRMED' WHERE public_id = ?", (Object)bytes(card));

        assertThat(state(again)).isEqualTo(State.CHECKING);
        assertThat(cardState(earlier)).isEqualTo(HolderState.HANDED);
    }


    @Test
    @DisplayName("사이트가 막은 로그인 카드는 새로 열 수 없다고 알린다")
    void tellsBlockedCardIsFixed() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        jdbc.update("UPDATE connector_action SET login_dispatch = 'BLOCKED' WHERE public_id = ?", (Object)bytes(card));

        assertThat(state(again)).isEqualTo(State.FIXED);
        assertThat(text(turnWait.await(caller(again), LoginCardWish.REPLACE))).contains("\"replaceable\":false");
    }


    @Test
    @DisplayName("카드를 바꾸는 사이에 「다 했어요」 를 누르면 받지 않아, 같은 로그인이 두 번 이어지지 않는다")
    void refusesDoneWhileReplacing() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(state(again)).isEqualTo(State.REPLACED);

        assertThatThrownBy(() -> logins.done(dad, earlier.conversationId(), card)).isInstanceOf(ApiException.class);
        assertThat(outcomeOf(card)).isNull();
        assertThat(jdbc.queryForObject("SELECT login_dispatch FROM connector_action WHERE public_id = ?", String.class, bytes(card))).isNull();
    }


    @Test
    @DisplayName("자리를 받은 답이 새 카드를 띄우지 못하고 끝나면 앞 카드가 다시 브라우저를 붙잡는다")
    void cardHoldsAgainWhenTurnEnds() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(state(again)).isEqualTo(State.REPLACED);
        assertThat(charge.read(dad.id()).human()).isFalse();
        yieldFrom(card, again, 100);
        assertThat(readable(again)).hasValue(100);

        release(MARK);
        answer.join();
        answer = null;
        eventually(() -> !executions.findById(again.id()).orElseThrow().status().name().equals("RUNNING"), "새 답이 끝난다");

        assertThat(outcomeOf(card)).isNull();
        assertThat(charge.read(dad.id()).human()).isTrue();
        assertThat(readable(again)).as("앞 카드가 탭을 다시 지킨다").isEmpty();
        // 닫힌 표시가 남았으면 새 기록을 만들지 못하고 "닫힌 카드" 로 거절된다
        assertThat(logins.screen(dad, earlier.conversationId(), card).step()).as("다시 붙잡은 카드에서 로그인 화면을 연다").isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("맡긴 일의 로그인 카드를 바꾸는 동안 마침은 거절하고, 새 카드에서 연결만 마쳐도 맡긴 일이 이어진다")
    void subtaskContinuesFromReplacement() {
        runningBrowser();
        AgentExecution origin = originTurn();
        String mark = held("맡긴로그인");
        Long workId = create(origin, step(mark));
        eventually(() -> row(workId, 0).currentExecutionId() != null && row(workId, 0).status() == SubtaskStatus.RUNNING, "하위 작업이 돈다");
        AgentExecution run = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
        assertThat(requests.refusal(run)).isEmpty();
        jdbc.update("UPDATE user_browser SET screen_passed_at = ? WHERE user_id = ?", Timestamp.from(minutesAgo(10)), dad.id());
        UUID card = insertCard(run, "LOGIN", minutesAgo(3));
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인 카드를 띄운 하위 작업이 멈춘다");
        AgentExecution again = askAgain(origin);
        assertThat(find(again)).hasValueSatisfying(held -> {
            assertThat(held.state()).isEqualTo(State.REPLACED);
            assertThat(held.delegated()).isTrue();
        });

        assertThatThrownBy(() -> buttons.close(dad, origin.conversationId(), card, HandoffCloseOutcome.DONE)).isInstanceOf(ApiException.class);
        assertThat(outcomeOf(card)).isNull();
        assertThat(row(workId, 0).status()).as("로그인 없이 다시 돌지 않는다").isEqualTo(SubtaskStatus.PAUSED);

        // 새 화면을 여는 사이 앞 카드가 10분을 넘기고 만료 점검이 돈다
        jdbc.update("UPDATE connector_action SET handoff_at = ?, login_activity_at = ? WHERE public_id = ?", Timestamp.from(minutesAgo(11)),
            Timestamp.from(minutesAgo(11)), bytes(card));
        expiry.scheduledSweep();
        assertThat(outcomeOf(card)).as("바뀌는 중인 카드는 만료로 닫지 않는다").isNull();

        Map<String, Object> connected = ServiceConnectFixture.loginScreen(beans, "NEW-TAB", "https://example.org/login", SITE)
            .connect(dad, again.id(), "https://example.org/login", false, true, (tab, site) -> Optional.empty());
        UUID next = UUID.fromString(connected.get("handoff_id").toString());
        assertThat(outcomeOf(card)).isEqualTo("SUPERSEDED");
        assertThat(row(workId, 0).status()).as("새 카드를 기다린다").isEqualTo(SubtaskStatus.PAUSED);
        release(MARK);
        answer.join();
        answer = null;
        loggedIn(next);
        buttons.close(dad, origin.conversationId(), next, HandoffCloseOutcome.DONE);

        eventually(() -> {
            turns.refresh(dad.id());
            return row(workId, 0).status() == SubtaskStatus.SUCCEEDED;
        }, "새 카드의 로그인 뒤 맡긴 일이 이어져 끝난다");
    }


    @Test
    @DisplayName("새 로그인 화면을 연 사이에도 같은 대화의 예약 작업은 브라우저 차례에서 막혀 그 화면을 읽지 못한다")
    void otherRunCannotReadReplacedScreen() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(text(turnWait.await(caller(again), LoginCardWish.REPLACE))).contains("\"status\":\"granted\"");
        yieldFrom(card, again, 100);
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", earlier.id());

        AgentExecution scheduled = executions.findById(earlier.id()).orElseThrow();
        assertThat(requests.refusal(scheduled)).isPresent();
        assertThat(readable(again)).hasValue(100);
        assertThat(readable(scheduled)).as("차례와 별개로 탭 보호도 막는다").isEmpty();
    }


    @Test
    @DisplayName("앞 화면의 시각을 읽지 못한 탭은 풀지 않고, 앞 화면에서 사람이 연 창도 함께 지킨다")
    void guardsUnknownDocumentAndPopups() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        assertThat(state(again)).isEqualTo(State.REPLACED);
        assertThat(readable(again)).as("테스트에는 읽을 브라우저가 없다").isEmpty();

        yields.yieldTo(actions.findByPublicId(card).orElseThrow(), again.treeRootId(), BrowserTurnKeys.browser(again), Map.of("LOGIN-TAB", 100.0, "POPUP", 0.0));
        BrowserTabScope scope = new BrowserTabScope(again.conversationId(), null);
        assertThat(keptTabs.keptTabs(dad.id(), minutesAgo(30), scope)).contains("LOGIN-TAB", "POPUP");
        assertThat(keptTabs.protection(dad.id(), "POPUP", minutesAgo(30), scope)).isEqualTo(BrowserTabProtection.KEPT);
        assertThat(keptTabs.readableAfter(BrowserTurnKeys.browser(again), "POPUP", minutesAgo(30))).isEmpty();
    }


    @Test
    @DisplayName("서버가 다시 떠 차례 줄이 비었어도 새 답이 앞 카드의 자리를 물려받고, 앞 화면을 지키던 기준 시각은 그대로다")
    void takesOverSeatWithEmptyLine() {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        ((Map<?, ?>)ReflectionTestUtils.getField(turns, "lines")).remove(dad.id());
        Timestamp passed = screenPassedAt();

        assertThat(text(turnWait.await(caller(again), LoginCardWish.REPLACE))).contains("\"status\":\"granted\"");
        assertThat(requests.refusal(again)).isEmpty();
        assertThat(turns.holder(dad.id())).contains(BrowserTurnKeys.of(again));
        assertThat(screenPassedAt()).as("새 일에 넘어간 화면으로 적으면 앞 카드가 탭을 지키지 못한다").isEqualTo(passed);
    }


    @Test
    @DisplayName("다른 일이 차례를 먼저 쥐었으면 카드를 바꾸지 않고 그대로 둔다")
    void keepsCardWhenOtherWorkHoldsTurn() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        ((Map<?, ?>)ReflectionTestUtils.getField(turns, "lines")).remove(dad.id());
        assertThat(turns.takeOver(dad.id(), "none", "turn:other", null)).isTrue();

        assertThat(find(again)).isEmpty();
        assertThat(yields.yielded(actions.findByPublicId(card).orElseThrow())).isFalse();
        assertThat(outcomeOf(card)).isNull();
    }


    @Test
    @DisplayName("아이디와 비밀번호를 낸 뒤 휴대폰 승인을 기다리는 카드는 바꾸지 않고, 값을 내지 않고 앱 코드만 보인 카드는 바꾼다")
    void keepsCardAwaitingApproval() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        logins.screen(dad, earlier.conversationId(), card);
        AgentExecution again = askAgain(earlier);
        Object progress = ((Map<?, ?>)ReflectionTestUtils.getField(browserLogins, "entries")).get(card);
        ReflectionTestUtils.setField(progress, "step", LoginStep.HUMAN);
        ReflectionTestUtils.setField(progress, "tab", new LoginTab("LOGIN-TAB", SITE, () -> {
        }));
        ReflectionTestUtils.setField(progress, "submits", 1);
        assertThat(state(again)).isEqualTo(State.HANDS_ON);
        assertThat(cardState(earlier)).isEqualTo(HolderState.HANDED);

        ReflectionTestUtils.setField(progress, "submits", 0);
        assertThat(state(again)).isEqualTo(State.REPLACED);
        assertThat(outcomeOf(card)).isNull();
    }


    @Test
    @DisplayName("카드를 바꾸는 동안에도 「그만할래요」 는 받는다")
    void acceptsStopWhileReplacing() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        assertThat(state(askAgain(earlier))).isEqualTo(State.REPLACED);

        buttons.close(dad, earlier.conversationId(), card, HandoffCloseOutcome.STOP);

        assertThat(outcomeOf(card)).isEqualTo("STOPPED");
    }


    @Test
    @DisplayName("승인하기 전에 「했어」 라고 말한 뒤 로그인이 끝나면, 다시 말하지 않아도 카드를 띄운 일을 이어 간다")
    void continuesWorkAwaitingLogin() {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);

        assertThat(text(turnWait.await(caller(again), LoginCardWish.KEEP))).contains("\"status\":\"login_kept\"");
        assertThat(outcomeOf(card)).as("카드는 그대로다").isNull();
        assertThat(cardState(earlier)).isEqualTo(HolderState.HANDED);
        endAnswer();
        loggedIn(card);
        logins.closeFinished(card, dad.id());

        eventually(() -> "DONE".equals(outcomeOf(card)), "하던 일을 이어 가며 카드를 닫는다");
    }


    @ParameterizedTest(name = "먼저 기다린다고 했는가: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("카드를 둔 채 다른 일을 시켰으면, 앞서 로그인을 기다린다고 했더라도 로그인이 끝난 뒤 옛 일을 이어 가지 않는다")
    void doesNotContinueAfterOtherWork(boolean awaited) {
        AgentExecution earlier = earlierTurn();
        UUID card = insertCard(earlier, "LOGIN", minutesAgo(3));
        AgentExecution again = askAgain(earlier);
        turnWait.await(caller(again), awaited ? LoginCardWish.KEEP : LoginCardWish.ASK);
        endAnswer();
        if (awaited) {
            chat.send(dad, earlier.conversationId(), "다른 일을 한다", CHIEF);
        }
        loggedIn(card);
        logins.closeFinished(card, dad.id());

        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
    }


    @Test
    @DisplayName("결제 카드는 로그인을 기다린다는 표시를 받지 않는다")
    void doesNotAwaitPaymentCard() {
        AgentExecution earlier = earlierTurn();
        insertCard(earlier, "PAYMENT", minutesAgo(3));

        assertThat(heldLogins.find(dad.id(), askAgain(earlier).id(), LoginCardWish.KEEP)).isEmpty();
    }


    private void endAnswer() {
        release(MARK);
        answer.join();
        answer = null;
    }


    /** 그 실행이 로그인 카드의 탭에서 이 시각 뒤에 연 문서만 읽는다. 빈 값이면 읽지 못한다. */
    private OptionalDouble readable(AgentExecution run) {
        return keptTabs.readableAfter(BrowserTurnKeys.browser(run), "LOGIN-TAB", minutesAgo(30));
    }


    /** 넘길 때 앞 카드의 탭에 그 시각에 열린 문서가 있었던 것으로 둔다. 테스트에는 읽을 브라우저가 없다. */
    private void yieldFrom(UUID card, AgentExecution run, double document) {
        yields.yieldTo(actions.findByPublicId(card).orElseThrow(), run.treeRootId(), BrowserTurnKeys.browser(run), Map.of("LOGIN-TAB", document));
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
        return found.getFirst();
    }


    private Optional<HeldLogin> find(AgentExecution caller) {
        return heldLogins.find(dad.id(), caller.id(), LoginCardWish.REPLACE);
    }


    private State state(AgentExecution caller) {
        return find(caller).map(HeldLogin::state).orElseThrow();
    }


    private HolderState cardState(AgentExecution earlier) {
        return holders.state(dad.id(), BrowserTurnKeys.of(earlier), charge.read(dad.id()));
    }


    private McpCaller caller(AgentExecution run) {
        return new McpCaller(dad, run, new McpCallContext("root-" + run.id(), "session-" + run.id(), "call_1"));
    }


    @SuppressWarnings("unchecked")
    private static String text(Map<String, Object> result) {
        return ((List<Map<String, Object>>)result.get("content")).getFirst().get("text").toString();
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


    private UUID insertCard(AgentExecution origin, String need, Instant at) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, origin_execution_id, conversation_id, dedupe_key, args_sha256, args_json, created_at, expires_at,"
                + " handoff_need, handoff_tab, handoff_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 'READ', 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, ?, 'LOGIN-TAB', ?)",
            bytes(publicId), dad.id(), origin.agentId(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT,
            ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT), origin.id(), origin.conversationId(),
            UUID.randomUUID().toString(), "0".repeat(64), new ServiceConnectArgs(SITE, true).json(), Timestamp.from(at),
            Timestamp.from(at.plusSeconds(600)), need, Timestamp.from(at));
        return publicId;
    }
}
