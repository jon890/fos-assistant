package com.bifos.assistant.connector.browserlock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.BrowserQueueView;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.connector.action.application.ControlPlaneApprovals;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.ApplicationContext;

/**
 * 승인한 실행이 브라우저 차례 줄에 서는 흐름을 실제 빈으로 본다(docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」). 화면 조작 카드는
 * 브라우저가 없어 실행기가 스위치 판정으로 실패하므로, 줄에 섰다가 차례가 오면 그 길이 돌았는지를 승인 줄의 상태로 본다.
 */
@BackendIntegrationTest
class BrowserApprovalQueueFlowTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    /** 승인한 실행을 차례 줄에 세우는 호출이다. 설계의 표와 같아야 한다 */
    private static final Pattern ENTER = Pattern.compile("\\b(approveInTurn|inTurn|approvals\\.enter)\\(");
    private static final Set<String> CALL_SITES = Set.of(
        "connector/approval/application/ConnectorActionService.java",
        "connector/contentdraft/application/service/ContentDraftSaveStart.java",
        "connector/action/application/ControlPlaneApprovals.java",
        "connector/offer/application/ProductOffers.java",
        "connector/handoff/application/CheckoutRelogins.java",
        "connector/approval/application/PurchasePaymentExecutions.java");

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    ConnectorActionService actionService;

    @Autowired
    ControlPlaneApprovals approvals;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    BrowserTurns browserTurns;

    @Autowired
    TurnCancellation turns;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    @Autowired
    ApplicationContext context;

    private CurrentUser dad;
    private Agent chief;
    private Conversation conversation;
    private AgentExecution root;


    @BeforeEach
    void setUp() {
        ((StubHermesRunsClient)hermes).reset();
        ((StubHermesRunsClient)hermes).willReturn(HermesRunResult.of("auto", "session", "completed", "이어서 할게요", "model", "provider", TokenUsage.empty()));
        when(connector.readCatalog()).thenThrow(new IllegalStateException());
        AppUser user = users.save(AppUser.of("browser-queue-" + UUID.randomUUID() + "@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        String code = "browser-queue-" + UUID.randomUUID();
        chief = agents.save(Agent.of(code, "비서", code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, user.id()));
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "대화", chief.id(), Instant.now()));
        root = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .conversationId(conversation.id())
            .agentId(chief.id())
            .profileName(chief.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build());
    }


    @AfterEach
    void tearDown() {
        awaitIdle();
        jdbc.update("DELETE FROM connector_action");
    }


    @Test
    @DisplayName("다른 일이 브라우저를 쓰는 중에 화면 조작 카드를 승인하면 줄 그대로 QUEUED 이고, 앞 일이 끝나면 차례가 와서 한 번 돈다")
    void pageActCardQueuesUntilTurn() {
        UUID actionId = pageActCard();
        browserTurns.request(dad.id(), "turn:" + (root.id() + 100_000), null, false);

        ConnectorActionView queued = actionService.approve(dad, actionId, null, false);

        assertThat(queued.status()).isEqualTo(ActionStatus.PENDING);
        assertThat(queued.browserQueue()).isEqualTo(BrowserQueueView.queued(1));
        assertThat(browserTurns.ahead(dad.id(), BrowserTurnKeys.action(actionId))).contains(1);
        assertThat(actionService.listForConversation(dad, conversation.id())).filteredOn(view -> view.actionId().equals(actionId))
            .extracting(ConnectorActionView::browserQueue).containsExactly(BrowserQueueView.queued(1));

        // 앞 일은 실행 줄이 없어 끝난 것으로 본다. 다시 보면 차례가 승인에 온다
        browserTurns.refresh(dad.id());

        assertThat(awaitStatus(actionId)).isNotEqualTo(ActionStatus.PENDING);
        // 실행이 끝나면 쥔 차례를 놓는다. 상태를 적은 뒤에 놓으므로 기다린다
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (browserTurns.holder(dad.id()).isPresent() && System.nanoTime() < deadline) {
            sleep();
        }
        assertThat(browserTurns.holder(dad.id())).isEmpty();
    }


    @Test
    @DisplayName("첫 인계에서 서버 시작 전에 만든 카드에만 재시작을 안내한다")
    void firstPassDistinguishesCardsFromBeforeRestart() {
        Instant startup = Instant.ofEpochMilli(context.getStartupDate());
        Timestamp started = Timestamp.from(startup.minusSeconds(10));
        jdbc.update("""
            insert into user_browser (user_id, status, profile_key, version, started_at, created_at, updated_at)
            values (?, 'RUNNING', ?, 0, ?, ?, ?)
            """, dad.id(), "a".repeat(64), started, started, started);
        clock.set(startup.plusSeconds(5));
        browserTurns.request(dad.id(), "turn:" + root.id(), conversation.id(), false);
        assertThat(browserTurns.resumeNote(new BrowserKey(dad.id(), "turn:0"), startup.minusSeconds(1))).get().asString().contains("서버가 다시 시작");
        assertThat(browserTurns.resumeNote(new BrowserKey(dad.id(), "turn:0"), startup.plusSeconds(1))).get().asString().contains("다른 작업");
    }


    @Test
    @DisplayName("화면 조작 카드를 만든 뒤 다른 작업이 화면을 쓰면 승인을 screen_passed 로 끝낸다")
    void approvalExpiresWhenScreenPasses() {
        Instant now = Instant.parse("2026-12-01T04:00:00Z");
        clock.set(now);
        UUID actionId = pageActCard();
        Timestamp passed = Timestamp.from(now.plusSeconds(1));
        jdbc.update("""
            insert into user_browser (user_id, status, profile_key, version, started_at, screen_passed_at, created_at, updated_at)
            values (?, 'RUNNING', ?, 0, ?, ?, ?, ?)
            """, dad.id(), "a".repeat(64), Timestamp.from(now.minusSeconds(1)), passed, passed, passed);
        clock.set(now.plusSeconds(2));
        var result = actionService.approve(dad, actionId, null, false);
        assertThat(result.status()).isEqualTo(ActionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo("screen_passed");
    }


    @Test
    @DisplayName("아무도 브라우저를 쓰지 않으면 화면 조작 카드는 줄에 서지 않고 바로 돌며 응답에 browserQueue 가 없다")
    void pageActCardRunsNowWhenFree() {
        UUID actionId = pageActCard();

        ConnectorActionView done = actionService.approve(dad, actionId, null, false);

        assertThat(done.status()).isNotEqualTo(ActionStatus.PENDING);
        assertThat(done.browserQueue()).isNull();
    }


    @Test
    @DisplayName("승인한 실행을 차례 줄에 세우는 호출 자리는 설계의 표와 같다")
    void callSitesMatchDesignTable() throws IOException {
        Set<String> found = new TreeSet<>();
        for (String module : List.of("shared/src/main/java", "user/src/main/java", "core/src/main/java", "quality/src/main/java", "admin/src/main/java",
            "app/src/main/java")) {
            Path root = Path.of(module, "com", "bifos", "assistant");
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(each -> each.toString().endsWith(".java")).toList()) {
                    String relative = root.relativize(file).toString().replace('\\', '/');
                    if (relative.startsWith("browser/lock/") || relative.equals("connector/action/application/ConnectorApprovalBrowser.java")) {
                        continue;
                    }
                    if (ENTER.matcher(Files.readString(file)).find()) {
                        found.add(relative);
                    }
                }
            }
        }

        assertThat(found).containsExactlyInAnyOrderElementsOf(CALL_SITES);
    }


    private UUID pageActCard() {
        Map<String, String> args = new LinkedHashMap<>();
        args.put("page", "프로필 · www.example.com");
        args.put("steps", "1. 「저장」 누르기");
        args.put("tab_id", "T1");
        args.put("screen", "S1");
        args.put("plan", "[{\"ref\":\"e1\",\"action\":\"click\"}]");
        return approvals.request(dad, root.id(), ControlPlaneActions.BROWSER_PAGE_ACT, "card-" + UUID.randomUUID(), args).actionId();
    }


    private ActionStatus awaitStatus(UUID actionId) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (true) {
            ActionStatus status = actions.findByPublicId(actionId).orElseThrow().status();
            if (status != ActionStatus.PENDING && status != ActionStatus.EXECUTING) {
                return status;
            }
            if (System.nanoTime() > deadline) {
                fail("승인이 %s 안에 돌지 않았다", WAIT_LIMIT);
            }
            sleep();
        }
    }


    private void awaitIdle() {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (turns.markOf(conversation.id()).running()) {
            if (System.nanoTime() > deadline) {
                fail("turn 이 %s 안에 끝나지 않았다", WAIT_LIMIT);
            }
            sleep();
        }
    }


    private static void sleep() {
        try {
            Thread.sleep(10);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("기다리는 중에 끊겼다");
        }
    }
}
