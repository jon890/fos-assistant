package com.bifos.assistant.connector.handoff;

import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.bifos.assistant.connector.workloop.presentation.LoginCardReopenController;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.connector.handoff.application.dto.LoginReopen;
import com.bifos.assistant.connector.handoff.application.LoginReopens;
import com.bifos.assistant.connector.workloop.application.LoginCardReopens;
import com.bifos.assistant.connector.workloop.application.LoginCardExpirySweep;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.connector.connection.domain.type.ConnectionActionSummary;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import org.springframework.transaction.support.TransactionTemplate;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.application.dto.LeftTabUrls;
import com.bifos.assistant.browser.login.application.LoginScreens;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.domain.ConnectorActionKey;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.workloop.application.SiteChanges;
import com.bifos.assistant.connector.workloop.infra.SiteChangeRepository;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseRequest;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionCardView;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.connector.handoff.application.dto.HandoffView;
import com.bifos.assistant.connector.handoff.presentation.ConnectorHandoffController;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorFieldGuide;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.orchestration.trace.application.dto.PluginCallEnded;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.testsupport.SwitchableLoginJudgeRuns;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 화면 넘기기 알림의 인증과 판정 줄 대조, 한 번만 적기, 알림, 대화의 카드 목록을 보고, 카드의 단추와 같은 플러그인의 다음
 * 호출로 닫기를 본다(docs/features/chat/mobile-default-chat/design.md).
 *
 * <p>계약은 {@code browser-image/docs/adr/ADR-20261111-connector-handoff.md} 의 「정한 것」 이다. 판정 줄은 판정 경로가 남긴 모양으로 직접 넣는다.
 */
@BackendIntegrationTest
class ConnectorHandoffEndpointTest {
    private static final String PATH = "/internal/hermes/connector-handoff";
    private static final String PROFILE = "connector-handoff-test";
    private static final String TOOL = "mcp__sample_shopping__search_products";
    private static final String CODE = "NAVER_SHOPPING_LOGIN_REQUIRED";
    private static final Instant NOW = Instant.parse("2026-11-10T00:00:00Z");
    /** 비서의 마무리 답이다. 문구는 모델이 정하므로 검사는 저장과 화면 흐름만 본다. */
    private static final String CLOSING = "알겠어요. 다음에 필요하면 언제든 말씀하세요.";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    ConnectorHandoffs handoffs;

    @Autowired
    ConnectorHandoffController controller;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    ConversationEventHub eventHub;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    BrowserHumanHold holds;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    BrowserLeftTabs tabs;

    @Autowired
    LoginScreens loginScreens;

    @Autowired
    SwitchableLoginJudgeRuns judgeRuns;

    @Autowired
    TestClock clock;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    ConnectorConnectionRepository connectionRows;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    StubHermesRunsClient hermes;

    @Autowired
    TurnCancellation turns;

    @Autowired
    ProactiveCheckRepository checks;

    private final HttpClient client = HttpClient.newHttpClient();
    private String token;
    private AppUser owner;
    private Agent agent;
    private Conversation conversation;
    private Conversation other;

    @Autowired
    ConnectorHandoffRepository loginCards;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    SiteChanges siteChanges;

    @Autowired
    SiteChangeRepository choices;

    @Autowired
    ConnectorActionBodies choiceBodies;


    @Test
    @DisplayName("사이트 변경 선택은 한 번만 접수하고 기능을 끈 뒤에도 다른 선택을 보내면 저장한 답을 돌려준다")
    void keepsFirstSiteChoice() {
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), NOW));
        var execution = running("site-choice", null);
        insertAction("choice", "site", false, conversation.id(), "fos-assistant", execution.id());
        var key = ConnectorActionKey.of(PROFILE, "choice", "choice", "site").value();
        jdbc.update("update connector_action set tool_name = 'site_change', expires_at = ? where dedupe_key = ?",
            Timestamp.from(NOW.plus(Duration.ofDays(1))), key);
        UUID id = transactions.execute(tx -> {
            var card = loginCards.findByDedupeKey(key).orElseThrow();
            choiceBodies.sealArgs(card, """
                {"site":"example.org","tabId":"TAB","guide":null,"browserId":1,"startedAt":"2026-12-13T00:00:00Z","targets":[]}
                """);
            var sealed = choiceBodies.sealChoice(card, """
                {"choice":"KEEP","replacementId":null}
                """);
            var now = clock.instant();
            assertThat(choices.answer(card.id(), owner.id(), other.id(), now, sealed.content(), sealed.keyId(), null)).isZero();
            assertThat(choices.answer(card.id(), owner.id(), conversation.id(), card.expiresAt(), sealed.content(), sealed.keyId(), null)).isZero();
            assertThat(choices.answer(card.id(), owner.id(), conversation.id(), now, sealed.content(), sealed.keyId(), null)).isOne();
            assertThat(choices.answer(card.id(), owner.id(), conversation.id(), now, sealed.content(), sealed.keyId(), "PENDING")).isZero();
            return card.publicId();
        });
        var view = siteChanges.answer(user(), conversation.id(), id, "SWITCH");
        assertThat(view.choice()).isEqualTo("KEEP");
        assertThat(view.state()).isEqualTo("ANSWERED");
        assertThat(siteChanges.list(user(), conversation.id())).containsExactly(view);
        assertThatThrownBy(() -> siteChanges.answer(user(), other.id(), id, "KEEP")).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("로그인 성공 기록이 선점하면 만료가 닫지 못하고 재기동 때 아직 열린 카드만 다시 마친다")
    void recordedSuccessWins() {
        insertAction("login-success", "login-card", true, conversation.id());
        var action = loginCards.findByDedupeKey(ConnectorActionKey.of(PROFILE, "login-success", "login-success", "login-card").value()).orElseThrow();
        var card = action.publicId();
        Long userId = owner.id();
        transactions.executeWithoutResult(tx -> {
            assertThat(loginCards.record(action.id(), HandoffNeed.LOGIN, "TAB", NOW)).isOne();
            assertThat(loginCards.confirmLogin(card, userId)).isOne();
            assertThat(loginCards.confirmLogin(card, userId)).isZero();
            assertThat(loginCards.closeLogin(action.id(), userId, NOW, NOW.plusSeconds(600), HandoffOutcome.LOGIN_EXPIRED, null)).isZero();
            assertThat(loginCards.changeLoginDispatch(card, userId, "CONFIRMED", "CLOSING")).isOne();
            assertThat(loginCards.changeLoginDispatch(card, userId, "CONFIRMED", "CLOSING")).isZero();
            assertThat(loginCards.recoverConfirmedLogins()).isOne();
            assertThat(loginCards.close(List.of(action.id()), NOW.plusSeconds(601), HandoffOutcome.DONE)).isOne();
            assertThat(loginCards.recoverConfirmedLogins()).isZero();
        });
    }


    @Test
    @DisplayName("사용자가 로그인 카드를 조작하면 예전 활동 시각으로는 닫을 수 없고 같은 카드도 한 번만 닫힌다")
    void loginActivityWinsOverStaleSweep() {
        insertAction("login-race", "login-card", true, conversation.id());
        var action = loginCards.findByDedupeKey(ConnectorActionKey.of(PROFILE, "login-race", "login-race", "login-card").value()).orElseThrow();
        var touched = NOW.plusSeconds(30);
        var end = touched.plusSeconds(600);
        transactions.executeWithoutResult(tx -> {
            assertThat(loginCards.record(action.id(), HandoffNeed.LOGIN, "TAB", NOW)).isOne();
            assertThat(loginCards.touchLogin(action.id(), owner.id(), NOW, touched)).isOne();
            assertThat(loginCards.closeLogin(action.id(), owner.id(), NOW, end, HandoffOutcome.LOGIN_EXPIRED, null)).isZero();
            assertThat(loginCards.closeLogin(action.id(), owner.id() + 1, touched, end, HandoffOutcome.LOGIN_EXPIRED, null)).isZero();
            assertThat(loginCards.closeLogin(action.id(), owner.id(), touched, end, HandoffOutcome.LOGIN_EXPIRED, null)).isOne();
            assertThat(loginCards.closeLogin(action.id(), owner.id(), touched, end, HandoffOutcome.DONE, null)).isZero();
        });
        assertThat(loginCards.findOpen(conversation.id(), owner.id())).isEmpty();
        assertThat(loginCards.closedLogins(owner.id(), conversation.id(), true, PageRequest.of(0, 50))).singleElement()
            .satisfies(row -> assertThat(row.handoff().outcome()).isEqualTo(HandoffOutcome.LOGIN_EXPIRED));
    }


    @Test
    @DisplayName("닫힌 로그인 카드는 마침, 그만둠, 시간 지남을 사이트 이름과 함께 돌려주고, 카드 없이 이어 간 다시 로그인과 이어 가지 못한 닫기는 넣지 않는다")
    void listsClosedLoginResultsWithSiteName() {
        asOwner();
        closedLogin("done", "{\"site\":\"naver.com\",\"then\":true}", HandoffOutcome.DONE);
        closedLogin("stopped", "{\"site\":\"example.org\",\"then\":true}", HandoffOutcome.STOPPED);
        closedLogin("expired", null, HandoffOutcome.LOGIN_EXPIRED);
        closedLogin("relogged", "{\"site\":\"naver.com\",\"then\":true}", HandoffOutcome.RELOGGED);
        closedLogin("unavailable", "{\"site\":\"naver.com\",\"then\":true}", HandoffOutcome.UNAVAILABLE);

        assertThat(controller.open(conversation.publicId(), true, false))
            .extracting(HandoffView::closedReason).containsExactly("LOGIN_EXPIRED");
        assertThat(controller.open(conversation.publicId(), false, false)).isEmpty();
        assertThat(controller.open(conversation.publicId(), true, true))
            .extracting(HandoffView::closedReason, HandoffView::siteName, HandoffView::tab)
            .containsExactly(
                tuple("LOGIN_EXPIRED", null, null),
                tuple("STOPPED", "example.org", null),
                tuple("DONE", "네이버", null));
        assertThat(handoffs.closedLogins(user(), other.id(), true)).isEmpty();
        assertThat(handoffs.open(user(), conversation.id())).isEmpty();
    }


    @Test
    @DisplayName("로그인 결과가 51개면 가장 오래된 결과를 빼고 최근 50개를 최신순으로 돌려준다")
    void limitsLoginResultsToLatestFifty() {
        asOwner();
        closedLogin("oldest", null, HandoffOutcome.LOGIN_EXPIRED);
        for (int index = 0; index < 49; index++) {
            closedLogin("done-" + index, null, HandoffOutcome.DONE);
        }
        closedLogin("newest", null, HandoffOutcome.STOPPED);

        assertThat(controller.open(conversation.publicId(), false, true))
            .extracting(HandoffView::closedReason)
            .hasSize(50)
            .startsWith("STOPPED")
            .doesNotContain("LOGIN_EXPIRED");
        assertThat(controller.open(conversation.publicId(), true, false))
            .extracting(HandoffView::closedReason).containsExactly("LOGIN_EXPIRED");
    }


    /** 비서가 띄운 로그인 카드를 그 까닭으로 닫은 줄이다. {@code args} 는 카드를 띄울 때 봉인한 사이트다. */
    private void closedLogin(String call, String args, HandoffOutcome outcome) {
        insertAction("closed-login", call, true, conversation.id(), ControlPlaneActions.CONNECTOR_ID);
        String key = ConnectorActionKey.of(PROFILE, "closed-login", "closed-login", call).value();
        String tool = ControlPlaneActions.BROWSER_LOGIN;
        jdbc.update("update connector_action set tool_name = ?, hermes_tool = ? where dedupe_key = ?",
            tool, ControlPlaneActions.hermesTool(tool), key);
        transactions.executeWithoutResult(tx -> {
            var card = loginCards.findByDedupeKey(key).orElseThrow();
            if (args != null) {
                choiceBodies.sealArgs(card, args);
            }
            assertThat(loginCards.record(card.id(), HandoffNeed.LOGIN, "TAB", NOW)).isOne();
            assertThat(loginCards.close(List.of(card.id()), NOW.plusSeconds(60), outcome)).isOne();
        });
    }


    @BeforeEach
    void setUp() {
        cleanup();
        clock.set(NOW);
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(new ConnectorManifest(
            "sample-shopping", "예시 쇼핑", "", List.of(), "check_shopping_login", "sample-shopping", 2,
            List.of(new ConnectorTool("check_shopping_login", "READ", "none", null, null),
                new ConnectorTool("search_products", "READ", "required", null, null))),
            new ConnectorManifest(
                "demo-token", "데모 토큰", "", List.of(new ConnectorField("api_token", "DEMO_API_TOKEN", "API token", "토큰", true, false,
                    null, null, new ConnectorFieldGuide("https://example.com/tokens/new", "읽기 권한만 고른다"))),
                "check_demo", "demo-token", 2, List.of(new ConnectorTool("check_demo", "READ", "none", null, null)))));
        owner = users.save(AppUser.of("handoff-owner@example.com", "주인", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE);
        token = tokens.issue(PROFILE, "owner").rawToken();
        conversation = conversations.save(Conversation.startedBy(owner.id(), "쇼핑 대화", agent.id(), NOW));
        other = conversations.save(Conversation.startedBy(owner.id(), "다른 대화", agent.id(), NOW));
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanup();
    }


    @Test
    @DisplayName("저장한 로그인이 있으면 로그인 넘기기를 다시 로그인해 보고, 하지 못하면 relogged 대신 login_card 로 답한 뒤 카드와 알림을 낸다. 옛 fos-ctx 의 알림은 기다리지 않고 뒤에서 한다")
    void triesReloginBeforeCard() throws Exception {
        savedLogins.save(owner.id(), "naver.com", "nid.naver.com", new LoginCredentials(
            "synthetic-id".getBytes(StandardCharsets.UTF_8), "synthetic-pw".getBytes(StandardCharsets.UTF_8)));
        insertAction("root-30", "call-30", true, conversation.id());
        insertAction("root-31", "call-31", true, other.id());
        ObjectNode waiting = McpCallSigner.handoffBody(token, TOOL, "root-30", "root-30", "call-30", CODE, "login", "TAB1");
        waiting.put("relogin", true);

        HttpResponse<String> answer = post(waiting);

        // 브라우저가 꺼져 있어 다시 로그인하지 못했다. relogin 칸은 서명 밖이라 거절하지 않는다
        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).isEqualTo("{\"login_card\":true}");
        assertThat(handoffs.open(user(), conversation.id())).singleElement()
            .satisfies(card -> assertThat(card.need()).isEqualTo(HandoffNeed.LOGIN));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE kind = 'HANDOFF_REQUESTED'", Long.class)).isEqualTo(1);

        HttpResponse<String> old = post(McpCallSigner.handoffBody(token, TOOL, "root-31", "root-31", "call-31", CODE, "login", "TAB1"));
        // 옛 fos-ctx 는 모르는 칸을 무시하므로 같은 답이어도 된다(rule-66)
        assertThat(old.body()).isEqualTo("{\"login_card\":true}");
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(handoffs.open(user(), other.id())).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE kind = 'HANDOFF_REQUESTED'", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE handoff_outcome IS NOT NULL", Long.class)).isZero();
    }


    @Test
    @DisplayName("카드를 띄운 로그인 넘기기만 login_card 로 답한다. 대화 밖 실행의 로그인, 같은 호출을 다시 알린 것, 로그인 밖 넘기기는 빈 답이다")
    void answersLoginCardOnlyWhenCardShows() throws Exception {
        insertAction("root-40", "call-40", true, null);
        insertAction("root-41", "call-41", true, conversation.id());
        insertAction("root-42", "call-42", true, other.id());

        assertThat(post(McpCallSigner.handoffBody(token, TOOL, "root-40", "root-40", "call-40", CODE, "login", "TAB1")).body())
            .isEqualTo("{}");
        assertThat(post(McpCallSigner.handoffBody(token, TOOL, "root-41", "root-41", "call-41", CODE, "login", "TAB1")).body())
            .isEqualTo("{\"login_card\":true}");
        assertThat(post(McpCallSigner.handoffBody(token, TOOL, "root-41", "root-41", "call-41", CODE, "login", "TAB1")).body())
            .isEqualTo("{}");
        assertThat(post(McpCallSigner.handoffBody(token, TOOL, "root-42", "root-42", "call-42", "DEMO_CAPTCHA", "captcha", "TAB2")).body())
            .isEqualTo("{}");
        assertThat(handoffs.open(user(), conversation.id())).extracting(HandoffView::need).containsExactly(HandoffNeed.LOGIN);
    }


    @Test
    @DisplayName("플러그인이 알린 로그인 카드에는 넘긴 탭에서 읽은 사이트가 적히고, 로그인 밖 넘기기에는 적히지 않는다")
    void notesSiteOfPluginLoginCard() throws Exception {
        doReturn(Optional.of("https://login.example.org/start")).when(tabs).url(any(), anyString(), any());
        insertAction("root-43", "call-43", true, conversation.id());
        insertAction("root-44", "call-44", true, other.id());

        post(McpCallSigner.handoffBody(token, TOOL, "root-43", "root-43", "call-43", CODE, "login", "TAB1"));
        post(McpCallSigner.handoffBody(token, TOOL, "root-44", "root-44", "call-44", "DEMO_CAPTCHA", "captcha", "TAB2"));

        assertThat(jdbc.queryForList("SELECT login_site FROM connector_action WHERE handoff_need = 'LOGIN'", String.class)).containsExactly("example.org");
        assertThat(jdbc.queryForObject("SELECT login_site FROM connector_action WHERE handoff_need = 'CAPTCHA'", String.class)).isNull();
    }


    @Test
    @DisplayName("통과한 같은 호출의 판정 줄에 넘기기를 한 번만 적고 알림 한 건을 남기며, 대화의 카드 목록에 보인다")
    void recordsOnceAndListsCard() throws Exception {
        insertAction("root-1", "call-1", true, conversation.id());

        assertThat(post(McpCallSigner.handoffBody(token, TOOL, "root-1", "root-1", "call-1", CODE, "login", "TAB1"))
            .statusCode()).isEqualTo(200);
        assertThat(post(McpCallSigner.handoffBody(token, TOOL, "root-1", "root-1", "call-1", CODE, "captcha", "TAB2"))
            .statusCode()).isEqualTo(200);

        Map<String, Object> row = jdbc.queryForMap(
            "SELECT handoff_need, handoff_tab, handoff_at, handoff_closed_at FROM connector_action");
        assertThat(row.get("HANDOFF_NEED")).isEqualTo("LOGIN");
        assertThat(row.get("HANDOFF_TAB")).isEqualTo("TAB1");
        assertThat(row.get("HANDOFF_AT")).isNotNull();
        assertThat(row.get("HANDOFF_CLOSED_AT")).isNull();
        UUID actionId = handoffs.open(user(), conversation.id()).getFirst().handoffId();
        // 제목과 본문은 암호문으로 저장되므로 저장소로 읽어 푼 글을 본다(ADR-20261008 / data-encryption).
        assertThat(notifications.findAll()).singleElement().satisfies(notification -> {
            assertThat(notification.kind().name()).isEqualTo("HANDOFF_REQUESTED");
            assertThat(notification.title()).isEqualTo("로그인 화면이 떴어요");
            assertThat(notification.body()).isEqualTo("「예시 쇼핑」");
            assertThat(notification.targetType()).isEqualTo(NotificationTargetType.CONVERSATION);
            assertThat(notification.targetPublicId()).isEqualTo(conversation.publicId());
            assertThat(notification.sourcePublicId()).isEqualTo(actionId);
        });

        List<HandoffView> cards = handoffs.open(user(), conversation.id());
        assertThat(cards).singleElement().satisfies(card -> {
            assertThat(card.need()).isEqualTo(HandoffNeed.LOGIN);
            assertThat(card.originExecutionId()).isEqualTo(1L);
            assertThat(card.tab()).isEqualTo("TAB1");
            assertThat(card.connectorTitle()).isEqualTo("예시 쇼핑");
        });
        assertThat(handoffs.open(user(), other.id())).isEmpty();
    }


    @ParameterizedTest
    @EnumSource(value = CheckTrigger.class, names = {"TASK_SUGGEST", "MEMORY_ORGANIZE", "WATCH"})
    @DisplayName("비서 제안, 하루 정리, 지켜보기 트리의 플러그인 호출은 루트 turn 이든 맡겨진 자식이든 로그인 넘기기를 적지 않아 카드와 알림이 없고 login_card 로 답하지 않는다. 같은 호출이 단추 살펴보기 트리면 적힌다")
    void quietTreeRecordsNoHandoff(CheckTrigger trigger) throws Exception {
        AgentExecution root = running("root-60", null);
        AgentExecution child = running("child-61", root.id());
        ProactiveCheck check = ProactiveCheck.started(owner.id(), agent.id(), conversation.id(), trigger, false, NOW);
        check.attachRoot(root.id(), null);
        checks.save(check);
        insertAction("root-60", "call-60", true, conversation.id(), "sample-shopping", root.id());
        insertAction("root-61", "call-61", true, conversation.id(), "sample-shopping", child.id());

        HttpResponse<String> fromRoot = post(McpCallSigner.handoffBody(token, TOOL, "root-60", "root-60", "call-60", CODE, "login", "TAB1"));
        HttpResponse<String> fromChild = post(McpCallSigner.handoffBody(token, TOOL, "root-61", "root-61", "call-61", CODE, "login", "TAB2"));

        assertThat(fromRoot.statusCode()).isEqualTo(200);
        assertThat(fromRoot.body()).isEqualTo("{}");
        assertThat(fromChild.body()).isEqualTo("{}");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE handoff_need IS NOT NULL", Long.class)).isZero();
        assertThat(notifications.findAll()).isEmpty();
        assertThat(handoffs.open(user(), conversation.id())).isEmpty();

        // 판정이 막는 것인지 본다. 같은 트리를 단추 살펴보기로 바꾸면 같은 꼴의 호출이 지금처럼 카드가 된다
        jdbc.update("UPDATE proactive_check SET trigger_type = 'MANUAL' WHERE id = ?", check.id());
        insertAction("root-62", "call-62", true, conversation.id(), "sample-shopping", child.id());
        assertThat(post(McpCallSigner.handoffBody(token, TOOL, "root-62", "root-62", "call-62", CODE, "login", "TAB3")).body())
            .isEqualTo("{\"login_card\":true}");
        assertThat(handoffs.open(user(), conversation.id())).extracting(HandoffView::need).containsExactly(HandoffNeed.LOGIN);
    }


    @Test
    @DisplayName("봇 탐지와 예상 밖 화면 넘기기도 적고, 알림 제목은 어휘마다 정해 둔 글이다")
    void recordsBotCheckAndUnexpectedPage() throws Exception {
        insertAction("root-10", "call-10", true, conversation.id());
        insertAction("root-11", "call-11", true, other.id());

        assertThat(post(McpCallSigner.handoffBody(
            token, TOOL, "root-10", "root-10", "call-10", "DEMO_BOT_CHECK", "bot_check", "TAB1")).statusCode())
                .isEqualTo(200);
        assertThat(post(McpCallSigner.handoffBody(
            token, TOOL, "root-11", "root-11", "call-11", "DEMO_PAGE_CHANGED", "unexpected_page", "TAB2")).statusCode())
                .isEqualTo(200);

        assertThat(jdbc.queryForList("SELECT handoff_need FROM connector_action ORDER BY id", String.class))
            .containsExactly("BOT_CHECK", "UNEXPECTED_PAGE");
        assertThat(notifications.findAll(Sort.by("id"))).extracting(Notification::title)
            .containsExactly("사람 확인이 떴어요", "화면을 넘겼어요");
        assertThat(handoffs.open(user(), conversation.id())).extracting(HandoffView::need).containsExactly(HandoffNeed.BOT_CHECK);
        assertThat(handoffs.open(user(), other.id())).extracting(HandoffView::need).containsExactly(HandoffNeed.UNEXPECTED_PAGE);
    }


    @Test
    @DisplayName("탭 없는 human_browser 를 적고, 그 대화의 패널에서 넘겨받았으면 알림 없이 카드만 내고 다른 대화면 알린다")
    void recordsTablessHumanBrowserAndSkipsNoticeForWatchedConversation() throws Exception {
        jdbc.update("INSERT INTO user_browser (user_id, status, profile_key, last_active_at, started_at, created_at, updated_at, version)"
            + " VALUES (?, 'RUNNING', ?, ?, ?, ?, ?, 0)", owner.id(), "a".repeat(64), Timestamp.from(NOW), Timestamp.from(NOW),
            Timestamp.from(NOW), Timestamp.from(NOW));
        holds.takeOver(owner.id(), conversation.publicId().toString());
        insertAction("root-20", "call-20", true, conversation.id());
        insertAction("root-21", "call-21", true, other.id());

        assertThat(post(McpCallSigner.handoffBody(
            token, TOOL, "root-20", "root-20", "call-20", "DEMO_BROWSER_IN_USE", "human_browser", null)).statusCode())
                .isEqualTo(200);
        assertThat(post(McpCallSigner.handoffBody(
            token, TOOL, "root-21", "root-21", "call-21", "DEMO_BROWSER_IN_USE", "human_browser", null)).statusCode())
                .isEqualTo(200);

        assertThat(handoffs.open(user(), conversation.id())).singleElement().satisfies(card -> {
            assertThat(card.need()).isEqualTo(HandoffNeed.HUMAN_BROWSER);
            assertThat(card.tab()).isNull();
        });
        assertThat(notifications.findAll()).singleElement()
            .satisfies(notification -> assertThat(notification.targetPublicId()).isEqualTo(other.publicId()));
        holds.giveBack(owner.id());
    }


    @Test
    @DisplayName("탭 없는 connection 을 적어 알림 한 건과 카드를 내고, 연결 카드 API 는 주인에게만 선언과 상태를 주며 연결 값은 주지 않는다. 카드가 뜬 뒤 저장해야 saved 다")
    void recordsTablessConnectionAndServesConnectionCard() throws Exception {
        // 연결 칸이 선택인 플러그인은 칸이 빈 채로 이미 연결돼 있다
        jdbc.update("INSERT INTO connector_connection (user_id, connector_id, status, fields, checked_at, created_at, updated_at,"
            + " undeclared_tools, vault_stored) VALUES (?, 'demo-token', 'READY', '{}', ?, ?, ?, 0, 0)", owner.id(), Timestamp.from(NOW),
            Timestamp.from(NOW), Timestamp.from(NOW));
        insertAction("root-30", "call-30", true, conversation.id(), "demo-token");

        assertThat(post(McpCallSigner.handoffBody(
            token, TOOL, "root-30", "root-30", "call-30", "DEMO_CONNECTION_REQUIRED", "connection", null)).statusCode())
                .isEqualTo(200);

        HandoffView card = handoffs.open(user(), conversation.id()).getFirst();
        assertThat(card.need()).isEqualTo(HandoffNeed.CONNECTION);
        assertThat(card.tab()).isNull();
        assertThat(notifications.findAll()).singleElement()
            .satisfies(notification -> assertThat(notification.title()).isEqualTo("서비스 연결이 필요해요"));

        asOwner();
        ConnectionCardView view = controller.connection(conversation.publicId(), card.handoffId());
        assertThat(view.connectorTitle()).isEqualTo("데모 토큰");
        assertThat(view.status()).isEqualTo("READY");
        assertThat(view.saved()).as("카드가 뜨기 전의 연결").isFalse();
        assertThat(view.available()).isTrue();
        assertThat(view.oauth()).isNull();
        assertThat(view.examples()).as("예시를 선언하지 않은 플러그인").isEmpty();
        assertThat(view.actionSummary()).isEqualTo(ConnectionActionSummary.READ_ONLY);
        assertThat(view.secretCopied()).isFalse();
        assertThat(view.fields()).singleElement().satisfies(field -> {
            assertThat(field.key()).isEqualTo("api_token");
            assertThat(field.secret()).isTrue();
            assertThat(field.options()).isFalse();
            assertThat(field.guideUrl()).isEqualTo("https://example.com/tokens/new");
            assertThat(field.guideText()).isEqualTo("읽기 권한만 고른다");
        });
        // 다른 대화의 주소로는 읽지 못한다
        assertThatThrownBy(() -> controller.connection(other.publicId(), card.handoffId()))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));

        // 「연결 다시 확인」 은 확인 시각만 바꾼다. 칸이 선택이라 값 없이도 통과하므로 저장으로 보지 않는다
        jdbc.update("UPDATE connector_connection SET checked_at = ? WHERE connector_id = 'demo-token'",
            Timestamp.from(clock.instant().plusSeconds(5)));
        assertThat(controller.connection(conversation.publicId(), card.handoffId()).saved()).isFalse();

        // 등록이나 단추 연결의 돌아오기는 값을 저장하며 저장 사건을 낸다. 같은 값이어도 저장으로 본다
        ConnectorConnection stored = connectionRows.findByUserIdAndConnectorId(owner.id(), "demo-token").orElseThrow();
        stored.connected(stored.fields(), clock.instant().plusSeconds(6), false);
        connectionRows.save(stored);
        assertThat(controller.connection(conversation.publicId(), card.handoffId()).saved()).isTrue();
        // 서버가 연결을 마쳤다는 글로 이어 간다
        assertThat(controller.close(conversation.publicId(), card.handoffId(), new HandoffCloseRequest(HandoffCloseOutcome.DONE)).result())
            .isEqualTo(HandoffCloseResult.RESUMED);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(handoffs.open(user(), conversation.id())).isEmpty();
        // 닫힌 카드는 연결 카드 API 로도 없는 대화다
        assertThatThrownBy(() -> controller.connection(conversation.publicId(), card.handoffId()))
            .isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("연결 카드는 같은 플러그인의 다른 도구가 성공해도 닫히지 않고, 같은 도구가 성공해야 닫힌다")
    void connectionCardClosesOnlyOnSameToolSuccess() throws Exception {
        insertAction("root-32", "call-32", true, conversation.id(), "demo-token");
        post(McpCallSigner.handoffBody(token, TOOL, "root-32", "root-32", "call-32", "DEMO_CONNECTION_REQUIRED", "connection", null));
        insertAction("root-32", "call-33", true, conversation.id(), "demo-token");
        jdbc.update("UPDATE connector_action SET hermes_tool = 'mcp__demo__check_demo' WHERE dedupe_key = ?",
            ConnectorActionKey.of(PROFILE, "root-32", "root-32", "call-33").value());

        ended("root-32", "call-33", false);
        assertThat(handoffs.open(user(), conversation.id())).as("연결 칸을 쓰지 않는 다른 도구의 성공").hasSize(1);

        insertAction("root-32", "call-34", true, conversation.id(), "demo-token");
        ended("root-32", "call-34", false);
        assertThat(handoffs.open(user(), conversation.id())).isEmpty();
    }


    @Test
    @DisplayName("연결 카드 API 는 로그인 넘기기와 남의 대화에는 없는 대화와 같은 오류다")
    void connectionCardOnlyForOwnConnectionHandoff() throws Exception {
        UUID login = handoffOf("root-31", "call-31", "TAB1", "sample-shopping");
        AppUser stranger = users.save(AppUser.of("handoff-stranger@example.com", "남", 1L, UserRole.MEMBER));
        asOwner();

        assertThatThrownBy(() -> controller.connection(conversation.publicId(), login))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new CurrentUser(stranger.id(), stranger.email(), "남", 1L, UserRole.MEMBER), null));
        assertThatThrownBy(() -> controller.connection(conversation.publicId(), login)).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("판정 줄이 없거나, 통과하지 않았거나, 등록 이름이 다르거나, 서명이 틀리면 거절하고 아무것도 적지 않는다")
    void rejectsUnmatchedCalls() throws Exception {
        insertAction("root-2", "call-2", false, conversation.id());
        insertAction("root-3", "call-3", true, conversation.id());

        HttpResponse<String> missing = post(McpCallSigner.handoffBody(token, TOOL, "root-9", "root-9", "call-9", CODE, "login", "TAB1"));
        HttpResponse<String> denied = post(McpCallSigner.handoffBody(token, TOOL, "root-2", "root-2", "call-2", CODE, "login", "TAB1"));
        HttpResponse<String> otherTool = post(McpCallSigner.handoffBody(
            token, "mcp__sample_shopping__get_product_detail", "root-3", "root-3", "call-3", CODE, "login", "TAB1"));
        ObjectNode forged = McpCallSigner.handoffBody(token, TOOL, "root-3", "root-3", "call-3", CODE, "login", "TAB1");
        forged.put("tab", "TAB9");
        HttpResponse<String> badSig = post(forged);

        for (HttpResponse<String> response : List.of(missing, denied, otherTool, badSig)) {
            assertThat(response.statusCode()).isGreaterThanOrEqualTo(400);
            assertThat(response.body()).contains("CONNECTOR_POLICY_REJECTED");
        }
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM connector_action WHERE handoff_need IS NOT NULL", Long.class)).isZero();
        assertThat(notifications.count()).isZero();
    }


    @Test
    @DisplayName("profile 토큰이 없으면 거절한다")
    void requiresProfileToken() throws Exception {
        insertAction("root-4", "call-4", true, conversation.id());
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner
                    .handoffBody(token, TOOL, "root-4", "root-4", "call-4", CODE, "login", "TAB1").toString()))
                .build(),
            HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM connector_action WHERE handoff_need IS NOT NULL", Long.class)).isZero();
    }


    @Test
    @DisplayName("대화의 카드 목록은 주인에게만 보이고, 다른 사용자가 부르면 없는 대화와 같은 오류다")
    void listsCardsOnlyToOwner() throws Exception {
        insertAction("root-7", "call-7", true, conversation.id());
        post(McpCallSigner.handoffBody(token, TOOL, "root-7", "root-7", "call-7", CODE, "login", "TAB1"));
        AppUser stranger = users.save(AppUser.of("handoff-stranger@example.com", "남", 1L, UserRole.MEMBER));

        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user(), null));
        assertThat(controller.open(conversation.publicId())).singleElement()
            .satisfies(card -> assertThat(card.tab()).isEqualTo("TAB1"));

        CurrentUser other = new CurrentUser(stranger.id(), stranger.email(), "남", 1L, UserRole.MEMBER);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(other, null));
        assertThatThrownBy(() -> controller.open(conversation.publicId()))
            .isInstanceOfSatisfying(
                ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
    }


    @Test
    @DisplayName("같은 플러그인의 다음 호출이 넘기기 없이 끝나면 그 카드만 닫고 알림을 읽음으로 바꾸며, 실패와 다른 플러그인의 성공은 닫지 않는다")
    void closesOnSamePluginSuccessOnly() throws Exception {
        insertAction("root-5", "call-5", true, conversation.id());
        insertAction("root-6", "call-6", true, other.id());
        post(McpCallSigner.handoffBody(token, TOOL, "root-5", "root-5", "call-5", CODE, "login", "TAB1"));
        post(McpCallSigner.handoffBody(token, TOOL, "root-6", "root-6", "call-6", CODE, "device_check", "TAB2"));
        insertAction("root-5", "call-7", true, conversation.id());
        insertAction("root-5", "call-8", true, conversation.id(), "calendar");

        ended("root-5", "call-7", true);
        ended("root-5", "call-8", false);
        ended("root-5", "call-none", false);
        assertThat(handoffs.open(user(), conversation.id())).as("실패, 다른 플러그인, 판정 줄 없는 도구").hasSize(1);

        ended("root-5", "call-5", false);
        assertThat(handoffs.open(user(), conversation.id())).as("넘기기를 낸 그 호출의 기록").hasSize(1);

        UUID closing = handoffs.open(user(), conversation.id()).getFirst().handoffId();
        insertAction("root-5", "call-9", true, conversation.id());
        ended("root-5", "call-9", false);

        assertThat(handoffs.open(user(), conversation.id())).isEmpty();
        // 카드를 낸 실행을 찾지 못해 그 카드만의 브라우저를 가리킨다
        verify(tabs, timeout(10_000)).close(eq(browser(owner.id(), BrowserTurnKeys.action(closing))), eq("TAB1"), any());
        assertThat(handoffs.open(user(), other.id())).singleElement()
            .satisfies(card -> assertThat(card.need()).isEqualTo(HandoffNeed.DEVICE_CHECK));
        assertThat(jdbc.queryForList("SELECT read_at FROM notification ORDER BY id"))
            .extracting(row -> row.get("READ_AT") != null)
            .containsExactly(true, false);
    }


    @Test
    @DisplayName("승인한 주문서 채우기가 기다리는 줄의 넘기기는 같은 플러그인의 다른 호출이 성공해도 닫지 않는다")
    void keepsWaitingApprovalHandoffOnPluginSuccess() throws Exception {
        insertAction("root-20", "call-20", true, conversation.id());
        post(McpCallSigner.handoffBody(token, TOOL, "root-20", "root-20", "call-20", CODE, "login", "TAB1"));
        jdbc.update("UPDATE connector_action SET status = 'WAITING' WHERE dedupe_key = ?",
            ConnectorActionKey.of(PROFILE, "root-20", "root-20", "call-20").value());
        insertAction("root-20", "call-21", true, conversation.id());

        ended("root-20", "call-21", false);

        assertThat(handoffs.open(user(), conversation.id())).hasSize(1);
    }


    @Test
    @DisplayName("같은 플러그인의 새 넘기기는 앞선 카드를 닫고, 도구 기록이 넘기기 알림보다 먼저 와도 새 카드 하나만 남는다")
    void newHandoffSupersedesEarlierInEitherOrder() throws Exception {
        insertAction("root-12", "call-12", true, conversation.id());
        post(McpCallSigner.handoffBody(token, TOOL, "root-12", "root-12", "call-12", CODE, "login", "TAB1"));
        insertAction("root-12", "call-13", true, conversation.id());
        post(McpCallSigner.handoffBody(token, TOOL, "root-12", "root-12", "call-13", CODE, "captcha", "TAB1"));
        assertThat(handoffs.open(user(), conversation.id())).singleElement()
            .satisfies(card -> assertThat(card.need()).isEqualTo(HandoffNeed.CAPTCHA));

        insertAction("root-12", "call-14", true, conversation.id());
        ended("root-12", "call-14", false);
        post(McpCallSigner.handoffBody(token, TOOL, "root-12", "root-12", "call-14", CODE, "device_check", "TAB1"));

        assertThat(handoffs.open(user(), conversation.id())).singleElement()
            .satisfies(card -> assertThat(card.need()).isEqualTo(HandoffNeed.DEVICE_CHECK));
        // 기록이 먼저 와 앞선 카드를 닫았어도, 뒤이어 같은 탭으로 생긴 새 카드가 그 탭을 지킨다.
        verify(tabs, after(5_000).never()).close(any(), eq("TAB1"), any());
    }


    @Test
    @DisplayName("「다 했어요」 는 그 카드 하나만 닫고 처음 한 번만 서버가 이어 가며, 「그만할래요」 는 그만뒀다고 답한다")
    void buttonClosesOnlyThatCardOnce() throws Exception {
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), NOW));
        connected();
        stuckTabLoggedIn();
        UUID first = handoffOf("root-15", "call-15", "TAB1", "sample-shopping");
        UUID second = handoffOf("root-16", "call-16", "TAB2", "naver-blog");
        asOwner();

        hermes.willReturn(completed("run-continue-15", "로그인을 확인했어요."));
        assertThat(controller.close(conversation.publicId(), first, new HandoffCloseRequest(HandoffCloseOutcome.DONE)).result())
            .isEqualTo(HandoffCloseResult.RESUMED);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(controller.close(conversation.publicId(), first, new HandoffCloseRequest(HandoffCloseOutcome.DONE)).result())
            .as("두 번 누름").isEqualTo(HandoffCloseResult.ALREADY_CLOSED);
        assertThat(hermes.received()).as("이어 가는 turn 은 한 번").hasSize(1);
        assertThat(handoffs.open(user(), conversation.id())).singleElement()
            .satisfies(card -> assertThat(card.handoffId()).isEqualTo(second));

        hermes.willReturn(completed("run-stop-16", CLOSING));
        assertThat(controller.close(conversation.publicId(), second, new HandoffCloseRequest(HandoffCloseOutcome.STOP)).result())
            .isEqualTo(HandoffCloseResult.STOPPED);
        assertThat(handoffs.open(user(), conversation.id())).isEmpty();
        assertThat(jdbc.queryForList("SELECT read_at FROM notification"))
            .extracting(row -> row.get("READ_AT") != null)
            .containsExactly(true, true);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(systemLines()).as("비서가 마무리했으므로 알림 줄을 남기지 않는다").isEmpty();
        verify(tabs, never()).close(any(), anyString(), any());
    }


    @Test
    @DisplayName("카드가 둘일 때 한 카드의 「그만할래요」 는 그 카드만 닫고, 그 사이트 이름과 다른 일은 두라는 안내로 비서의 마무리 답을 한 번 받으며 사용자 메시지와 알림 줄은 남기지 않는다")
    void stopClosesOnlyThatCardAndRepliesOnce() throws Exception {
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), NOW));
        UUID stopped = handoffOf("root-25", "call-25", "TAB1", "sample-shopping");
        UUID kept = handoffOf("root-26", "call-26", "TAB2", "naver-blog");
        asOwner();
        Map<UUID, String> sites = handoffs.open(user(), conversation.id()).stream()
            .collect(Collectors.toMap(HandoffView::handoffId, HandoffView::connectorTitle));
        assertThat(sites.get(stopped)).isNotEqualTo(sites.get(kept));
        hermes.willReturn(completed("run-stop-25", CLOSING));

        assertThat(controller.close(conversation.publicId(), stopped, new HandoffCloseRequest(HandoffCloseOutcome.STOP)).result())
            .isEqualTo(HandoffCloseResult.STOPPED);
        assertThat(controller.close(conversation.publicId(), stopped, new HandoffCloseRequest(HandoffCloseOutcome.STOP)).result())
            .as("같은 그만두기가 다시 와도 답은 한 번이다").isEqualTo(HandoffCloseResult.ALREADY_CLOSED);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));

        assertThat(handoffs.open(user(), conversation.id())).singleElement()
            .satisfies(card -> assertThat(card.handoffId()).isEqualTo(kept));
        assertThat(hermes.received()).singleElement().satisfies(command -> assertThat(command.input())
            .contains("[" + sites.get(stopped) + "] 사용자가 카드에서 이 일을 그만뒀어요.")
            .contains("도구를 부르지 마세요")
            .contains("다른 일은 그대로 두세요.")
            .doesNotContain(sites.get(kept)));
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .as("사용자 메시지와 알림 줄 없이 비서의 마무리 답 하나만 남는다")
            .singleElement()
            .satisfies(message -> {
                assertThat(message.role()).isEqualTo(MessageRole.ASSISTANT);
                assertThat(message.content()).isEqualTo(CLOSING);
            });
        assertThat(jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE dedupe_key = ?", String.class,
            ConnectorActionKey.of(PROFILE, "root-25", "root-25", "call-25").value())).isEqualTo("STOPPED");
    }


    @Test
    @DisplayName("마무리 답을 쓰지 못하면 그 사이트의 일만 그만뒀다는 알림 줄을 대신 남긴다")
    void failedClosingReplyLeavesStoppedNotice() throws Exception {
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), NOW));
        UUID stopped = handoffOf("root-27", "call-27", "TAB1", "sample-shopping");
        asOwner();
        String site = handoffs.open(user(), conversation.id()).getFirst().connectorTitle();
        hermes.willFail(new ApiException(ErrorCode.HERMES_RUN_FAILED, "down"));

        assertThat(controller.close(conversation.publicId(), stopped, new HandoffCloseRequest(HandoffCloseOutcome.STOP)).result())
            .isEqualTo(HandoffCloseResult.STOPPED);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));

        assertThat(systemLines()).contains(site + " 일은 그만뒀어요. 다른 일은 그대로 이어 가요.");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .noneSatisfy(message -> assertThat(message.role()).isEqualTo(MessageRole.USER));
    }


    @Test
    @DisplayName("대화의 마지막 줄이 답 없는 사용자 질문이면 마무리 답이 그 질문의 답으로 읽히지 않게 Hermes 를 부르지 않고 알림 줄만 남긴다")
    void unansweredQuestionLeavesStoppedNotice() throws Exception {
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), NOW));
        messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "카카오에서 예약해 줘", NOW));
        UUID stopped = handoffOf("root-29", "call-29", "TAB1", "sample-shopping");
        asOwner();
        String site = handoffs.open(user(), conversation.id()).getFirst().connectorTitle();

        assertThat(controller.close(conversation.publicId(), stopped, new HandoffCloseRequest(HandoffCloseOutcome.STOP)).result())
            .isEqualTo(HandoffCloseResult.STOPPED);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));

        assertThat(systemLines()).containsExactly(site + " 일은 그만뒀어요. 다른 일은 그대로 이어 가요.");
        assertThat(hermes.received()).isEmpty();
    }


    @Test
    @DisplayName("대화에 도는 turn 이 있어 마무리 답을 열지 못하면 Hermes 를 부르지 않고 알림 줄만 남긴다")
    void busyConversationLeavesStoppedNotice() throws Exception {
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), NOW));
        UUID stopped = handoffOf("root-28", "call-28", "TAB1", "sample-shopping");
        asOwner();
        String site = handoffs.open(user(), conversation.id()).getFirst().connectorTitle();
        TurnHandle running = turns.open(owner.id(), conversation.id());
        try {
            assertThat(controller.close(conversation.publicId(), stopped, new HandoffCloseRequest(HandoffCloseOutcome.STOP)).result())
                .isEqualTo(HandoffCloseResult.STOPPED);
        } finally {
            turns.close(running);
        }

        assertThat(systemLines()).containsExactly(site + " 일은 그만뒀어요. 다른 일은 그대로 이어 가요.");
        assertThat(hermes.received()).isEmpty();
    }


    @Test
    @DisplayName("남긴 탭이 없어졌거나 연결이 끊겼으면 카드를 닫고 이어 가지 않으며 대화에 알림 줄을 남긴다")
    void doneWithoutTabOrConnectionIsUnavailable() throws Exception {
        doReturn(true).when(tabs).gone(any(), anyString(), any());
        UUID noConnection = handoffOf("root-17", "call-17", "TAB1", "sample-shopping");
        asOwner();

        assertThat(controller.close(conversation.publicId(), noConnection, new HandoffCloseRequest(HandoffCloseOutcome.DONE)).result())
            .isEqualTo(HandoffCloseResult.UNAVAILABLE);

        connected();
        UUID noTab = handoffOf("root-18", "call-18", "TAB1", "sample-shopping");
        assertThat(controller.close(conversation.publicId(), noTab, new HandoffCloseRequest(HandoffCloseOutcome.DONE)).result())
            .isEqualTo(HandoffCloseResult.UNAVAILABLE);

        assertThat(handoffs.open(user(), conversation.id())).isEmpty();
        assertThat(systemLines()).containsExactly(
            "연결이 끊겨 이어 갈 수 없어요. 「외부 서비스 연결」을 확인한 뒤 다시 맡겨 주세요.", "화면이 닫혀 이어 갈 수 없어요. 다시 맡겨 주세요.");
    }


    @Test
    @DisplayName("연결만 부탁한 카드라도 서버가 로그인 마침을 확인하지 못하면 연결됐다고 남기지 않고 지금 닫기 규칙을 따르며, 이어 갈 일이 있으면 지금처럼 이어 간다")
    void connectCardWithoutConfirmedLoginFollowsUsualRules() {
        doReturn(true).when(tabs).gone(any(), anyString(), any());
        UUID only = connectCard(false);
        UUID then = connectCard(true);
        asOwner();

        assertThat(controller.close(conversation.publicId(), only, new HandoffCloseRequest(HandoffCloseOutcome.DONE)).result())
            .isEqualTo(HandoffCloseResult.UNAVAILABLE);
        stuckTabLoggedIn();
        // 서버가 같은 대화에서 이어 간다
        assertThat(controller.close(conversation.publicId(), then, new HandoffCloseRequest(HandoffCloseOutcome.DONE)).result())
            .isEqualTo(HandoffCloseResult.RESUMED);

        assertThat(systemLines()).containsExactly("화면이 닫혀 이어 갈 수 없어요. 다시 맡겨 주세요.");
    }


    @Test
    @DisplayName("Control Plane 이 낸 로그인 카드는 플러그인 이름이 같아도 사이트 연결의 사이트나 남긴 탭의 주소로 그 사이트를 가리킨다")
    void controlPlaneLoginCardsNameTheirSites() throws Exception {
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), NOW));
        stuckTabLoggedIn();
        UUID connect = controlPlaneLogin(ControlPlaneActions.SERVICE_CONNECT, new ServiceConnectArgs("timetreeapp.com", true).json(), "TAB9");
        UUID login = controlPlaneLogin(ControlPlaneActions.BROWSER_LOGIN, null, "TAB8");
        doReturn(Optional.of("https://nid.naver.com/nidlogin.login")).when(tabs).url(any(), eq("TAB8"), any());
        asOwner();

        hermes.willReturn(completed("run-continue-login", "연결을 이어서 할게요."));
        HandoffCloseView done = controller.close(conversation.publicId(), connect, new HandoffCloseRequest(HandoffCloseOutcome.DONE));
        assertThat(done.result()).isEqualTo(HandoffCloseResult.RESUMED);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));

        hermes.willReturn(completed("run-stop-login", CLOSING));
        assertThat(controller.close(conversation.publicId(), login, new HandoffCloseRequest(HandoffCloseOutcome.STOP)).result())
            .isEqualTo(HandoffCloseResult.STOPPED);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(hermes.received()).extracting(HermesRunCommand::input).satisfiesExactly(
            input -> assertThat(input).contains("[timetreeapp.com] 로그인을 마쳤어요."),
            input -> assertThat(input).contains("[naver.com] 사용자가 카드에서 이 일을 그만뒀어요."));
    }


    @Test
    @DisplayName("비서 답의 로그인 카드를 기본 대화에서 마치면 사용자 메시지 없이 같은 session 의 이어 가는 turn 이 돌고 그 답이 카드가 있던 답을 잇는다")
    void loginDoneContinuesSameAnswerWithoutUserMessage() throws Exception {
        Conversation room = Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), NOW);
        // 카드를 띄운 turn 이 쓴 session 이다. 이어 가는 turn 이 같은 session 으로 보낸다
        room.assignNewSession("session-before-login");
        conversation = conversations.save(room);
        stuckTabLoggedIn();
        // 카드를 띄운 turn 과 그 답이다. 로그인 카드 줄의 루트 실행이 그 turn 이고, 그 turn 은 사용자 질문에 묶여 있다
        ChatMessage asked = messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "주문 내역 정리해 줘", NOW));
        AgentExecution origin = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .hermesSessionId("session-before-login")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(NOW)
            .build());
        questions.link(origin.id(), asked.id());
        ChatMessage before = messages.save(ChatMessage.fromAssistant(conversation.id(), "네이버에 로그인해 주세요.", origin.id(), NOW));
        UUID login = controlPlaneLogin(ControlPlaneActions.BROWSER_LOGIN, null, "TAB8");
        jdbc.update("UPDATE connector_action SET origin_execution_id = ? WHERE handoff_tab = 'TAB8'", origin.id());
        doReturn(Optional.of("https://nid.naver.com/nidlogin.login")).when(tabs).url(any(), eq("TAB8"), any());
        hermes.willReturn(completed("run-continue", "주문 내역을 정리했어요."));
        asOwner();
        List<ChatEvent> published = new CopyOnWriteArrayList<>();
        Runnable unsubscribe = eventHub.subscribe(conversation.id(), published::add);

        assertThat(controller.close(conversation.publicId(), login, new HandoffCloseRequest(HandoffCloseOutcome.DONE)).result())
            .isEqualTo(HandoffCloseResult.RESUMED);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        unsubscribe.run();

        assertThat(published).filteredOn(event -> ChatEvent.STARTED.equals(event.type())).singleElement()
            .as("흐르는 동안에도 앞 답에 붙여 그리게 이어 간 답의 번호를 함께 보낸다")
            .extracting(ChatEvent::continuesMessageId).isEqualTo(before.id());

        assertThat(hermes.received()).singleElement().satisfies(command -> {
            assertThat(command.input()).contains("[naver.com] 로그인을 마쳤어요.");
            assertThat(command.sessionId()).as("카드를 띄운 turn 과 같은 session").isEqualTo("session-before-login");
        });
        List<ChatMessage> lines = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(lines).filteredOn(message -> message.role() == MessageRole.USER).as("내 메시지가 늘지 않는다")
            .extracting(ChatMessage::id).containsExactly(asked.id());
        assertThat(lines.getLast()).satisfies(answer -> {
            assertThat(answer.role()).isEqualTo(MessageRole.ASSISTANT);
            assertThat(answer.content()).isEqualTo("주문 내역을 정리했어요.");
            assertThat(answer.continuesMessageId()).isEqualTo(before.id());
            // 기억 바로 저장(memory_remember)이 사용자 질문이 있는 turn 으로 보게 카드를 띄운 turn 의 질문을 이어받는다
            assertThat(questions.messageIdOf(answer.executionId())).as("이어 가는 turn 의 질문").contains(asked.id());
        });
        assertThat(handoffs.open(user(), conversation.id())).isEmpty();
    }


    @Autowired
    LoginCardReopens reopens;

    @Autowired
    LoginCardReopenController reopenApi;

    @Autowired
    LoginCardExpirySweep loginSweep;

    @Autowired
    HandoffLogins loginCardApi;


    /** 비서가 답한 뒤 로그인 카드가 시간이 지나 닫힌 대화다. 카드를 띄운 답을 돌려준다. */
    private ChatMessage expiredAssistantLogin() {
        Conversation room = Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), NOW);
        room.assignNewSession("session-before-login");
        conversation = conversations.save(room);
        ChatMessage asked = messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "주문 내역 정리해 줘", NOW));
        AgentExecution origin = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .hermesSessionId("session-before-login")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(NOW)
            .build());
        questions.link(origin.id(), asked.id());
        ChatMessage before = messages.save(ChatMessage.fromAssistant(conversation.id(), "네이버에 로그인해 주세요.", origin.id(), NOW));
        closedLogin("expired", "{\"site\":\"naver.com\",\"then\":true}", HandoffOutcome.LOGIN_EXPIRED);
        jdbc.update("UPDATE connector_action SET origin_execution_id = ?, login_dispatch = 'REOPENABLE' WHERE conversation_id = ?",
            origin.id(), conversation.id());
        asOwner();
        return before;
    }


    private HandoffView expiredCard() {
        return handoffs.closedLogins(user(), conversation.id(), true).getFirst();
    }


    private void assertRefused(Long conversationId, UUID card, ErrorCode code) {
        assertThatThrownBy(() -> reopens.reopen(user(), conversationId, card)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(code));
    }


    @Test
    @DisplayName("비서의 만료된 카드를 두 기기에서 함께 다시 열면 사용자 메시지 없이 카드가 있던 답을 잇는 실행이 하나만 돈다")
    void reopensAssistantLoginOnce() throws Exception {
        ChatMessage before = expiredAssistantLogin();
        HandoffView card = expiredCard();
        assertThat(card.reopen()).isEqualTo(LoginReopen.AVAILABLE);
        assertThat(card.note()).as("단추가 있는 카드에는 대화에서 다시 요청하라는 글을 두지 않는다").isNull();
        hermes.willReturn(completed("run-reopen", "주문 내역을 정리했어요."));
        CurrentUser person = user();
        Long room = conversation.id();
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Void> press = () -> {
                start.await();
                reopens.reopen(person, room, card.handoffId());
                return null;
            };
            var first = pool.submit(press);
            var second = pool.submit(press);
            start.countDown();
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));

        assertThat(hermes.received()).singleElement().satisfies(command -> {
            assertThat(command.input()).contains(LoginReopens.INSTRUCTION);
            assertThat(command.sessionId()).isEqualTo("session-before-login");
        });
        List<ChatMessage> lines = messages.findByConversationIdOrderByIdAsc(room);
        assertThat(lines).filteredOn(message -> message.role() == MessageRole.USER).as("내 메시지가 늘지 않는다").hasSize(1);
        assertThat(lines.getLast().content()).isEqualTo("주문 내역을 정리했어요.");
        assertThat(lines.getLast().continuesMessageId()).isEqualTo(before.id());
        assertThat(expiredCard().reopen()).isEqualTo(LoginReopen.REOPENED);
        reopenApi.reopen(conversation.publicId(), card.handoffId());
        assertThat(hermes.received()).as("이미 연 카드를 다시 눌러도 실행이 늘지 않는다").hasSize(1);
    }


    @Test
    @DisplayName("연결만 부탁한 카드를 다시 열면 비서가 로그인 카드 대신 같은 사이트의 연결 도구를 다시 부르라는 글을 받는다")
    void reopensConnectCard() throws Exception {
        expiredAssistantLogin();
        UUID card = expiredCard().handoffId();
        jdbc.update("UPDATE connector_action SET tool_name = ?, hermes_tool = ? WHERE conversation_id = ?", ControlPlaneActions.SERVICE_CONNECT,
            ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT), conversation.id());
        transactions.executeWithoutResult(tx -> choiceBodies.sealArgs(loginCards.findByPublicId(card).orElseThrow(), "{\"site\":\"naver.com\",\"then\":false}"));
        hermes.willReturn(completed("run-reopen-connect", "연결 카드를 다시 띄웠어요."));

        reopens.reopen(user(), conversation.id(), card);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));

        assertThat(hermes.received()).singleElement().satisfies(command -> assertThat(command.input())
            .contains("service_connect 를 url=naver.com 의 로그인 주소, then=false").doesNotContain(LoginReopens.INSTRUCTION));
    }


    @Test
    @DisplayName("대화가 답하는 중에 다시 열면 여는 중으로 기다리고, 그사이 서버가 다시 뜨면 다시 누를 수 있다")
    void reopeningWaitsForBusyConversationAndRecovers() {
        expiredAssistantLogin();
        UUID card = expiredCard().handoffId();
        TurnHandle running = turns.open(owner.id(), conversation.id());
        try {
            reopens.reopen(user(), conversation.id(), card);
            assertThat(expiredCard().reopen()).isEqualTo(LoginReopen.OPENING);
            reopens.reopen(user(), conversation.id(), card);
            assertThat(expiredCard().reopen()).isEqualTo(LoginReopen.OPENING);

            loginSweep.afterStart();
            assertThat(expiredCard().reopen()).isEqualTo(LoginReopen.AVAILABLE);
        } finally {
            turns.close(running);
        }
        assertThat(hermes.received()).isEmpty();
    }


    @Test
    @DisplayName("답하는 중에 누른 다시 열기는 그 답이 끝난 뒤 이어진다")
    void reopeningContinuesAfterBusyTurn() throws Exception {
        expiredAssistantLogin();
        UUID card = expiredCard().handoffId();
        hermes.willReturn(completed("run-reopen-later", "이어서 마쳤어요."));
        TurnHandle running = turns.open(owner.id(), conversation.id());
        try {
            reopens.reopen(user(), conversation.id(), card);
        } finally {
            turns.close(running);
        }
        nextTurns.tryNext(conversation.id());
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));

        assertThat(expiredCard().reopen()).isEqualTo(LoginReopen.REOPENED);
        assertThat(hermes.received()).singleElement().satisfies(command -> assertThat(command.input()).contains(LoginReopens.INSTRUCTION));
    }


    @Autowired
    NextTurnDispatcher nextTurns;


    @Test
    @DisplayName("다른 대화의 카드, 남의 카드, 시간이 지나 닫히지 않은 카드는 다시 열기에서 없는 대화로 답하고, 막힌 카드는 거절한다")
    void refusesOtherCards() {
        expiredAssistantLogin();
        UUID expired = expiredCard().handoffId();
        assertRefused(other.id(), expired, ErrorCode.CONVERSATION_NOT_FOUND);
        AppUser stranger = users.save(AppUser.of("handoff-stranger@example.com", "남", 1L, UserRole.MEMBER));
        CurrentUser person = new CurrentUser(stranger.id(), stranger.email(), "남", 1L, UserRole.MEMBER);
        assertThatThrownBy(() -> reopens.reopen(person, conversation.id(), expired)).isInstanceOf(ApiException.class);
        for (HandoffOutcome outcome : List.of(HandoffOutcome.DONE, HandoffOutcome.STOPPED, HandoffOutcome.INVALID, HandoffOutcome.SUPERSEDED,
            HandoffOutcome.MOVED_ON, HandoffOutcome.UNAVAILABLE)) {
            jdbc.update("UPDATE connector_action SET handoff_outcome = ? WHERE conversation_id = ?", outcome.name(), conversation.id());
            assertRefused(conversation.id(), expired, ErrorCode.CONVERSATION_NOT_FOUND);
            assertThat(handoffs.closedLogins(user(), conversation.id(), true)).allSatisfy(view -> assertThat(view.reopen()).isNull());
        }
        jdbc.update("UPDATE connector_action SET handoff_outcome = 'LOGIN_EXPIRED', login_dispatch = 'BLOCKED' WHERE conversation_id = ?", conversation.id());
        assertThat(expiredCard().reopen()).isEqualTo(LoginReopen.BLOCKED);
        assertRefused(conversation.id(), expired, ErrorCode.BROWSER_LOGIN_NOT_REOPENABLE);
        assertThat(hermes.received()).isEmpty();
    }


    @Test
    @DisplayName("지운 대화의 카드는 다시 열기에서 없는 대화로 답한다")
    void refusesDeletedConversation() {
        expiredAssistantLogin();
        UUID card = expiredCard().handoffId();
        jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(NOW), conversation.id());
        assertThatThrownBy(() -> reopenApi.reopen(conversation.publicId(), card)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
    }


    @Test
    @DisplayName("카드가 만료된 바로 뒤에 도착한 비밀번호는 받지 않고 저장한 로그인에도 남기지 않는다")
    void dropsPasswordAfterExpiry() {
        expiredAssistantLogin();
        UUID card = expiredCard().handoffId();
        var values = LoginValues.read("{\"username\":\"synthetic-user\",\"password\":\"synthetic-late-password\"}".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> loginCardApi.submit(user(), conversation.id(), card, values)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM browser_saved_login", Long.class)).isZero();
    }


    @Test
    @DisplayName("service_connect 가 적은 플러그인 연결 칸 카드는 인자의 플러그인 번호로 선언과 이름을 준다")
    void serviceConnectPluginCardReadsConnectorFromArgs() {
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), NOW));
        UUID card = controlPlaneLogin(ControlPlaneActions.SERVICE_CONNECT, ServiceConnectArgs.plugin("demo-token", false).json(), null);
        jdbc.update("UPDATE connector_action SET handoff_need = 'CONNECTION' WHERE args_json = ?", ServiceConnectArgs.plugin("demo-token", false).json());
        asOwner();

        ConnectionCardView view = controller.connection(conversation.publicId(), card);

        assertThat(view.connectorId()).isEqualTo("demo-token");
        assertThat(view.connectorTitle()).isEqualTo("데모 토큰");
        assertThat(handoffs.open(user(), conversation.id())).singleElement().satisfies(found -> {
            assertThat(found.connectorId()).isEqualTo("demo-token");
            assertThat(found.connectorTitle()).isEqualTo("데모 토큰");
        });
    }


    /** 대화에서 부탁한 사이트 연결의 로그인 카드 줄이다. 암호화를 쓰지 않는 시험 설치라 인자는 원문 칸에 둔다. */
    private UUID connectCard(boolean then) {
        return controlPlaneLogin(ControlPlaneActions.SERVICE_CONNECT, new ServiceConnectArgs("timetreeapp.com", then).json(), "TAB9");
    }


    @Test
    @DisplayName("넘기기 목록은 비서 글을 guide 로 주고, Control Plane 넘기기만 사이트 연결 인자나 트랜잭션 밖에서 한 번 읽은 탭 주소로 siteName 을 채우고 tab 은 비우며, 플러그인 넘기기는 guide 와 siteName 이 null 이고 tab 은 그대로다. 카드 제목은 그대로다")
    void listsGuideAndSiteName() throws Exception {
        insertAction("root-g", "call-g", true, conversation.id());
        post(McpCallSigner.handoffBody(token, TOOL, "root-g", "root-g", "call-g", CODE, "login", "TAB1"));
        UUID connect = controlPlaneLogin(ControlPlaneActions.SERVICE_CONNECT, new ServiceConnectArgs("timetreeapp.com", true).json(), "TAB9");
        UUID login = controlPlaneLogin(ControlPlaneActions.BROWSER_LOGIN, null, "TAB8");
        UUID elsewhere = controlPlaneLogin(ControlPlaneActions.BROWSER_LOGIN, null, "TAB7");
        // 암호화가 꺼진 읽기 줄은 비서 글을 평문으로 둔다(키 번호 없음)
        jdbc.update("UPDATE connector_action SET handoff_guide = ? WHERE handoff_tab = 'TAB8'", "휴대폰으로 온 인증 번호를 넣어 주세요");
        AtomicBoolean inTransaction = new AtomicBoolean();
        doAnswer(call -> {
            inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return Optional.of(new LeftTabUrls(NOW.minusSeconds(60), Map.of("TAB8", "https://nid.naver.com/nidlogin.login", "TAB7", "http://192.168.0.10/login")));
        }).when(tabs).urls(any());
        asOwner();
        // 플러그인 카드를 낼 때 사이트를 적으려고 탭 주소를 읽은 것은 세지 않는다
        clearInvocations(tabs);

        List<HandoffView> views = controller.open(conversation.publicId());

        assertThat(views).filteredOn(view -> "TAB1".equals(view.tab())).singleElement().satisfies(plugin -> {
            assertThat(plugin.guide()).isNull();
            assertThat(plugin.siteName()).isNull();
            assertThat(plugin.connectorTitle()).isEqualTo("예시 쇼핑");
        });
        assertThat(views).filteredOn(view -> view.handoffId().equals(connect)).singleElement()
            .satisfies(view -> assertThat(view.siteName()).isEqualTo(LoginSites.name("timetreeapp.com")));
        assertThat(views).filteredOn(view -> view.handoffId().equals(login)).singleElement().satisfies(view -> {
            assertThat(view.guide()).isEqualTo("휴대폰으로 온 인증 번호를 넣어 주세요");
            assertThat(view.siteName()).isEqualTo(LoginSites.name("naver.com"));
            assertThat(view.connectorTitle()).as("카드 제목은 비서 글로 바뀌지 않는다").isEqualTo(ControlPlaneActions.TITLE);
        });
        assertThat(views).filteredOn(view -> view.handoffId().equals(elsewhere)).singleElement()
            .satisfies(view -> assertThat(view.siteName()).as("IP 주소라 사이트를 정하지 못한다").isNull());
        assertThat(views).filteredOn(view -> List.of(connect, login, elsewhere).contains(view.handoffId())).hasSize(3)
            .as("Control Plane 이 낸 넘기기는 탭 번호 없이 응답한다").extracting(HandoffView::tab).containsOnlyNulls();
        verify(tabs, times(1)).urls(any());
        assertThat(inTransaction).as("탭 주소는 읽기 트랜잭션 밖에서 읽는다").isFalse();

        // 브라우저가 꺼져 있으면 이름 없이 목록을 그대로 준다
        doReturn(Optional.empty()).when(tabs).urls(any());
        assertThat(controller.open(conversation.publicId())).filteredOn(view -> view.handoffId().equals(login)).singleElement()
            .satisfies(view -> assertThat(view.siteName()).isNull());
    }


    /** Control Plane 이 낸 로그인 카드 줄이다. 사이트 연결이면 인자에 사이트가 있고, 에이전트의 브라우저 로그인이면 인자가 없다. */
    private UUID controlPlaneLogin(String toolName, String args, String tab) {
        clock.advance(Duration.ofSeconds(1));
        UUID publicId = UUID.randomUUID();
        byte[] bytes = ByteBuffer.allocate(16).putLong(publicId.getMostSignificantBits()).putLong(publicId.getLeastSignificantBits()).array();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk,"
                + " decision, passed, origin_execution_id, conversation_id, dedupe_key, args_json, args_sha256, created_at,"
                + " handoff_need, handoff_tab, handoff_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 'READ', 'ALLOWED', true, 1, ?, ?, ?, ?, ?, 'LOGIN', ?, ?)",
            bytes, owner.id(), agent.id(), ControlPlaneActions.CONNECTOR_ID, toolName,
            ControlPlaneActions.hermesTool(toolName), conversation.id(), Sha256.hex(publicId.toString()), args,
            Sha256.hex(args == null ? tab : args), Timestamp.from(clock.instant()), tab, Timestamp.from(clock.instant()));
        return publicId;
    }


    @Test
    @DisplayName("다른 대화의 넘기기를 이 대화 주소로 닫으면 없는 대화와 같은 오류이고 카드는 그대로다")
    void rejectsHandoffOfOtherConversation() throws Exception {
        insertAction("root-19", "call-19", true, other.id());
        post(McpCallSigner.handoffBody(token, TOOL, "root-19", "root-19", "call-19", CODE, "login", "TAB1"));
        UUID foreign = handoffs.open(user(), other.id()).getFirst().handoffId();
        asOwner();

        assertThatThrownBy(() -> controller.close(conversation.publicId(), foreign, new HandoffCloseRequest(HandoffCloseOutcome.DONE)))
            .isInstanceOfSatisfying(
                ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThat(handoffs.open(user(), other.id())).hasSize(1);
    }


    /** 판정 줄을 넣고 넘기기를 알린 뒤 그 카드의 번호를 돌려준다. */
    private UUID handoffOf(String root, String call, String tab, String connectorId) throws Exception {
        insertAction(root, call, true, conversation.id(), connectorId);
        post(McpCallSigner.handoffBody(token, TOOL, root, root, call, CODE, "login", tab));
        return jdbc.queryForObject("SELECT public_id FROM connector_action WHERE dedupe_key = ?",
            (rs, row) -> {
                ByteBuffer bytes = ByteBuffer.wrap(rs.getBytes(1));
                return new UUID(bytes.getLong(), bytes.getLong());
            },
            ConnectorActionKey.of(PROFILE, root, root, call).value());
    }


    /** fos-ctx 의 도구 기록이 알린 호출의 끝이다. 최상위 run 이라 루트와 session 이 같다. */
    private void ended(String root, String call, boolean failed) {
        events.publishEvent(new PluginCallEnded(PROFILE, root, root, call, failed, failed ? "tool_error" : null, false));
    }


    /** 비서가 보던 탭이 열려 있고 로그인을 마친 화면이다. 마침 단추가 그 화면을 새로 판단해 끝으로 본다. */
    private void stuckTabLoggedIn() {
        doReturn(false).when(tabs).gone(any(), anyString(), any());
        doReturn(Optional.of(new LoginScreenDigest("https://example.com/my", "내 정보", 1, List.of(new LoginScreenDigest.Text(0, "로그아웃")), List.of(), List.of())))
            .when(loginScreens).digest(any(), anyString());
        judgeRuns.answer("{\"login\": false, \"done\": true}");
    }


    private void connected() {
        jdbc.update("INSERT INTO connector_connection (user_id, connector_id, status, fields, created_at, updated_at, undeclared_tools,"
            + " vault_stored) VALUES (?, 'sample-shopping', 'READY', '{}', ?, ?, 0, 0)", owner.id(), Timestamp.from(NOW),
            Timestamp.from(NOW));
    }


    private void asOwner() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user(), null));
    }


    private static HermesRunResult completed(String runId, String output) {
        return HermesRunResult.of(runId, "session", "completed", output, "model", "provider", TokenUsage.empty());
    }


    private List<String> systemLines() {
        return messages.findByConversationIdOrderByIdAsc(conversation.id()).stream()
            .filter(message -> message.role() == MessageRole.SYSTEM)
            .map(ChatMessage::content)
            .toList();
    }


    private HttpResponse<String> post(ObjectNode body) throws Exception {
        return InternalResponseContract.check(client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build(),
            HttpResponse.BodyHandlers.ofString()));
    }


    /** 판정 경로가 남기는 모양의 허용 줄이다. 최상위 run 이라 루트와 session 이 같다. 줄마다 시계를 1초 옮겨 판정 시각이 앞선 넘기기보다 늦다. */
    private void insertAction(String root, String call, boolean passed, Long conversationId) {
        insertAction(root, call, passed, conversationId, "sample-shopping");
    }


    private void insertAction(String root, String call, boolean passed, Long conversationId, String connectorId) {
        insertAction(root, call, passed, conversationId, connectorId, 1L);
    }


    private void insertAction(String root, String call, boolean passed, Long conversationId, String connectorId, Long originExecutionId) {
        clock.advance(Duration.ofSeconds(1));
        UUID publicId = UUID.randomUUID();
        byte[] bytes = ByteBuffer.allocate(16)
            .putLong(publicId.getMostSignificantBits())
            .putLong(publicId.getLeastSignificantBits())
            .array();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk,"
                + " decision, passed, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at)"
                + " VALUES (?, ?, ?, ?, 'search_products', ?, 'READ', ?, ?, ?, ?, ?, ?, ?)",
            bytes,
            owner.id(),
            agent.id(),
            connectorId,
            TOOL,
            passed ? "ALLOWED" : "DENIED",
            passed,
            originExecutionId,
            conversationId,
            ConnectorActionKey.of(PROFILE, root, root, call).value(),
            "0".repeat(64),
            Timestamp.from(clock.instant()));
    }


    /** 이 profile 의 도는 실행 줄이다. {@code rootExecutionId} 가 있으면 그 트리에 맡겨진 자식이다. */
    private AgentExecution running(String session, Long rootExecutionId) {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .conversationId(conversation.id())
            .profileName(PROFILE)
            .hermesSessionId(session)
            .rootExecutionId(rootExecutionId)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(NOW)
            .build());
    }


    private CurrentUser user() {
        return new CurrentUser(owner.id(), owner.email(), "주인", 1L, UserRole.MEMBER);
    }


    private void cleanup() {
        jdbc.update("DELETE FROM connector_action");
        jdbc.update("DELETE FROM proactive_check WHERE user_id IN (SELECT id FROM app_user WHERE email = 'handoff-owner@example.com')");
        jdbc.update("DELETE FROM connector_connection WHERE connector_id IN ('sample-shopping', 'demo-token')");
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title IN ('쇼핑 대화', '다른 대화'))");
        jdbc.update("DELETE FROM user_browser");
        jdbc.update("DELETE FROM browser_saved_login");
        notifications.deleteAll();
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM conversation WHERE title IN ('쇼핑 대화', '다른 대화')");
        jdbc.update("DELETE FROM app_user WHERE email IN ('handoff-owner@example.com', 'handoff-stranger@example.com')");
    }
}
