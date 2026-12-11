package com.bifos.assistant.quality.screenaction.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.quality.domain.type.ActionTiming;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 차례 도중의 「직접 할게요」 가 실제 브라우저 차례 서비스에서 비서 일을 「사람이 가져감」 으로 멈추고 이어 갈 카드를 남기는지 본다. 차례 앞에서 가져오면 새 일은 사람 차지만
 * 만나 카드를 남기지 않으므로, 문항은 비서가 브라우저를 쥔 뒤에 가져와야 한다(docs/features/admin/eval-screen-actions/design.md 의 「동작하는 때와 기다림」).
 */
@BackendIntegrationTest
@OverrideProperties("assistant.browser.enabled=true")
class EvalBrowserTakeoverTest {

    private static final String PROFILE = "eval-takeover-test";
    private static final String TITLE = "평가 가져오기 대화";
    private static final String OTHER_TITLE = "평가 가져오기 다른 대화";
    private static final String EMAIL = "eval-takeover@quality.invalid";
    /**
     * 검사 DB 는 새 컨텍스트가 뜰 때마다 스키마를 다시 만들어 자동 번호가 처음부터 다시 붙는다. 그래서 앞 검사가 남긴 차례 줄과 같은 사용자 번호를 받을 수 있다. 자동 번호가 닿지 않는
     * 큰 번호를 메서드마다 따로 쓴다.
     */
    private static final AtomicLong USER_IDS = new AtomicLong(930_710L);

    @Autowired
    EvalActions actions;

    @Autowired
    BrowserTurnRequests turnRequests;

    @Autowired
    BrowserTurns turns;

    @Autowired
    BrowserHumanHold holds;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    private CurrentUser user;
    private Conversation conversation;
    private final List<MadeThing> made = new ArrayList<>();
    private final EvalActionTrail trail = new EvalActionTrail();


    @BeforeEach
    void setUp() {
        cleanup();
        Instant now = Instant.now();
        long userId = USER_IDS.getAndIncrement();
        jdbc.update("INSERT INTO app_user (id, email, display_name, group_id, role, created_at) VALUES (?, ?, ?, ?, 'MEMBER', CURRENT_TIMESTAMP)",
            userId, EMAIL, "평가 사용자", 1L);
        user = new CurrentUser(userId, EMAIL, "평가 사용자", 1L, UserRole.MEMBER);
        Agent agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedForRoom(userId, TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        Timestamp started = Timestamp.from(now.minus(Duration.ofMinutes(30)));
        jdbc.update("INSERT INTO user_browser (user_id, status, profile_key, last_active_at, started_at, created_at, updated_at, version)"
            + " VALUES (?, 'RUNNING', ?, ?, ?, ?, ?, 0)", userId, "e".repeat(64), started, started, started, started);
        trail.recordsTo(made::add);
    }


    @Test
    @DisplayName("비서 일이 브라우저 차례를 쥔 뒤에 차례 도중 가져오기를 하면, 그 일의 다음 청하기가 TAKEN 으로 멈추고 이어 갈 카드를 남겨 사람 답 멈춤으로 보인다")
    void takeoverDuringTurnLeavesResumableCard() {
        AgentExecution running = McpCallSigner.running(executions, agents, user.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        BooleanSupplier during = actions.during(user, conversation.id(), conversation.publicId(), List.of(takeover()), trail);

        assertThat(during.getAsBoolean()).as("비서가 차례를 쥐기 전에는 가져오지 않는다").isFalse();
        assertThat(turnRequests.request(running).reason()).isEqualTo(BrowserTurnReason.GRANTED);
        assertThat(during.getAsBoolean()).as("차례를 쥔 뒤에 가져온다").isTrue();

        assertThat(actions.duringFailure(0, List.of(takeover()), trail)).isNull();
        assertThat(made).containsExactly(new MadeThing(EvalMadeCleaner.BROWSER_HOLD, conversation.publicId().toString()));
        assertThat(turnRequests.request(running).reason()).isEqualTo(BrowserTurnReason.TAKEN);
        assertThat(openHumanBrowserCards()).isEqualTo(1);
        assertThat(actions.handedOff(user, conversation.id())).isTrue();
    }


    @Test
    @DisplayName("같은 평가 사용자의 다른 대화(함께 도는 배포 뒤 확인 등) 일이 브라우저를 쥐었으면 가져오지 않아 그 일을 멈추지 않고, 문항 대화의 일이 쥔 뒤에야 그 일만 TAKEN 과 카드로 멈춘다")
    void takeoverSkipsOtherConversationsWork() {
        Conversation other = conversations.save(Conversation.startedForRoom(user.id(), OTHER_TITLE, McpCallSigner.agentFor(agents, PROFILE).id(),
            Instant.now().minus(Duration.ofHours(1))));
        AgentExecution otherRun = McpCallSigner.running(executions, agents, user.id(), other.id(), PROFILE, "fos-" + UUID.randomUUID());
        AgentExecution running = McpCallSigner.running(executions, agents, user.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        BooleanSupplier during = actions.during(user, conversation.id(), conversation.publicId(), List.of(takeover()), trail);

        assertThat(turnRequests.request(otherRun).reason()).isEqualTo(BrowserTurnReason.GRANTED);
        assertThat(turnRequests.request(running).granted()).isFalse();
        assertThat(during.getAsBoolean()).as("다른 대화의 일이 쥔 동안에는 가져오지 않는다").isFalse();
        assertThat(turnRequests.request(otherRun).granted()).as("다른 대화의 일은 멈추지 않는다").isTrue();

        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", otherRun.id());
        turns.refresh(user.id());
        assertThat(turnRequests.request(running).reason()).isEqualTo(BrowserTurnReason.GRANTED);
        assertThat(during.getAsBoolean()).as("문항 대화의 일이 쥔 뒤 가져온다").isTrue();

        assertThat(turnRequests.request(running).reason()).isEqualTo(BrowserTurnReason.TAKEN);
        assertThat(openHumanBrowserCards()).isEqualTo(1);
        assertThat(actions.handedOff(user, other.id())).isFalse();
    }


    @Test
    @DisplayName("비서 일이 브라우저를 쥐기 전에 가져오면 새 일은 사람 차지(HUMAN)만 받고 카드를 남기지 않는다. 그래서 차례 앞 가져오기로는 멈춤과 이어 가기를 볼 수 없다")
    void takeoverBeforeTurnLeavesNoCard() {
        EvalAction before = EvalAction.of(EvalActionType.BROWSER_TAKEOVER, ActionTiming.BEFORE);
        assertThat(actions.run(user, conversation.id(), conversation.publicId(), before, trail)).isNull();

        AgentExecution fresh = McpCallSigner.running(executions, agents, user.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());

        assertThat(turnRequests.request(fresh).reason()).isEqualTo(BrowserTurnReason.HUMAN);
        assertThat(openHumanBrowserCards()).isZero();
    }


    @Test
    @DisplayName("차례가 끝날 때까지 비서가 브라우저를 쥐지 않으면 가져오지 않고(사람 차지 없음), 차례 도중 동작 실패로 까닭을 남긴다. 먼저 적은 사람 차지 기록은 비우기가 쥐지 않은 브라우저를 보고 그대로 둔다")
    void reportsWhenAgentNeverHeldBrowser() {
        BooleanSupplier during = actions.during(user, conversation.id(), conversation.publicId(), List.of(takeover()), trail);

        assertThat(during.getAsBoolean()).isFalse();

        assertThat(actions.duringFailure(1, List.of(takeover()), trail))
            .isEqualTo("2번째 차례 도중 동작 browser-takeover: 차례가 끝날 때까지 이 대화의 비서 일이 브라우저를 쥐지 않았어요");
        assertThat(holds.held(user.id())).isFalse();
    }


    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM connector_action WHERE tool_name = 'browser_taken'");
        jdbc.update("DELETE FROM user_browser WHERE user_id IN (SELECT id FROM app_user WHERE email = ?)", EMAIL);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM conversation WHERE title IN (?, ?)", TITLE, OTHER_TITLE);
        jdbc.update("DELETE FROM app_user WHERE email = ?", EMAIL);
    }


    private static EvalAction takeover() {
        return EvalAction.of(EvalActionType.BROWSER_TAKEOVER, ActionTiming.DURING);
    }


    private int openHumanBrowserCards() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE user_id = ? AND handoff_need = 'HUMAN_BROWSER'"
            + " AND handoff_closed_at IS NULL", Integer.class, user.id());
    }
}
