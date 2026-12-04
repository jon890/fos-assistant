package com.bifos.assistant.connector.handoff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.DelegationLines;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardProgress;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardsView;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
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
 * 맡긴 일 카드를 실행 줄과 판정 줄에서 만드는 규칙을 본다(docs/features/chat/mobile-default-chat/design.md 의 「맡긴 일 카드의 상태 모델」).
 * 실행 줄과 판정 줄은 각 경로가 남기는 모양으로 직접 넣는다.
 */
@BackendIntegrationTest
class DelegatedTaskCardsTest {
    private static final String PROFILE = "task-cards-test";
    private static final Instant NOW = Instant.parse("2026-11-29T00:00:00Z");

    @Autowired
    DelegatedTaskCards tasks;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ExecutionProgress progress;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DelegationLines delegationLines;

    @Autowired
    TestClock clock;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;


    @BeforeEach
    void setUp() {
        cleanup();
        clock.set(NOW);
        owner = users.save(AppUser.of("task-cards@example.com", "주인", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedBy(owner.id(), "맡긴 일 대화", agent.id(), NOW));
    }


    @AfterEach
    void tearDown() {
        cleanup();
    }


    @Test
    @DisplayName("30초 안에 끝난 맡김은 카드가 없고, 30초를 넘긴 맡김은 끝난 카드가 남아 결과는 맡긴 답으로 간다")
    void slowDelegationBecomesCard() {
        AgentExecution root = root(NOW.minusSeconds(300), NOW.minusSeconds(200), ExecutionStatus.SUCCEEDED);
        delegation(root, NOW.minusSeconds(300), NOW.minusSeconds(290), ExecutionStatus.SUCCEEDED);
        AgentExecution slow = delegation(root, NOW.minusSeconds(300), NOW.minusSeconds(240), ExecutionStatus.SUCCEEDED);

        TaskCardsView view = tasks.cards(user(), conversation.id());

        assertThat(view.cards()).singleElement().satisfies(card -> {
            assertThat(card.taskId()).isEqualTo(slow.id());
            assertThat(card.answerExecutionId()).isEqualTo(root.id());
            assertThat(card.state()).isEqualTo(TaskCardState.SUCCEEDED);
            assertThat(card.resultExecutionId()).isEqualTo(root.id());
            assertThat(card.delegationIds()).containsExactly(slow.id());
        });
        assertThat(view.recheckAt()).isNull();
    }


    @Test
    @DisplayName("도는 맡김은 30초가 지나야 진행 중 카드가 되고, 그 전에는 카드가 될 시각을 알려 준다")
    void runningDelegationRecheck() {
        AgentExecution root = root(NOW.minusSeconds(10), null, ExecutionStatus.RUNNING);
        AgentExecution running = delegation(root, NOW.minusSeconds(10), null, ExecutionStatus.RUNNING);

        TaskCardsView early = tasks.cards(user(), conversation.id());
        assertThat(early.cards()).isEmpty();
        assertThat(early.recheckAt()).isEqualTo(NOW.plusSeconds(20));

        clock.advance(Duration.ofSeconds(25));
        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement().satisfies(card -> {
            assertThat(card.taskId()).isEqualTo(running.id());
            assertThat(card.state()).isEqualTo(TaskCardState.RUNNING);
        });
    }


    @Test
    @DisplayName("맡은 에이전트의 아래 실행이 낸 넘기기와 승인은 그 맡긴 일 카드 하나 안에 확인 필요로 보인다")
    void handoffInsideDelegationCard() {
        AgentExecution root = root(NOW.minusSeconds(20), NOW.minusSeconds(15), ExecutionStatus.SUCCEEDED);
        AgentExecution shopping = delegation(root, NOW.minusSeconds(20), NOW.minusSeconds(12), ExecutionStatus.SUCCEEDED);
        AgentExecution grandchild = delegation(shopping, NOW.minusSeconds(19), NOW.minusSeconds(13), ExecutionStatus.SUCCEEDED);
        UUID handoff = action(grandchild, null, "LOGIN", null, null);
        UUID approval = action(shopping, "PENDING", null, null, null);

        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement().satisfies(card -> {
            assertThat(card.taskId()).isEqualTo(shopping.id());
            assertThat(card.state()).isEqualTo(TaskCardState.NEEDS_ACTION);
            assertThat(card.handoffIds()).containsExactly(handoff);
            assertThat(card.approvalIds()).containsExactly(approval);
        });
    }


    @Test
    @DisplayName("결과를 모르는 승인은 확인하기 전에는 카드 안에 확인 필요로 보이고, 주인이 확인하면 카드에서 빠져 마지막 실행의 상태로 끝난다")
    void acknowledgedUnknownLeavesCard() {
        // 30초를 넘긴 맡김이라 확인 필요가 풀려도 끝난 카드가 남는다.
        AgentExecution root = root(NOW.minusSeconds(90), NOW.minusSeconds(80), ExecutionStatus.SUCCEEDED);
        AgentExecution shopping = delegation(root, NOW.minusSeconds(90), NOW.minusSeconds(20), ExecutionStatus.SUCCEEDED);
        UUID unknown = action(shopping, "UNKNOWN", null, null, null);

        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement().satisfies(card -> {
            assertThat(card.state()).isEqualTo(TaskCardState.NEEDS_ACTION);
            assertThat(card.approvalIds()).containsExactly(unknown);
        });

        jdbc.update("UPDATE connector_action SET acknowledged_at = ? WHERE origin_execution_id = ?", Timestamp.from(NOW), shopping.id());

        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement().satisfies(card -> {
            assertThat(card.state()).isEqualTo(TaskCardState.SUCCEEDED);
            assertThat(card.approvalIds()).isEmpty();
        });
    }


    @Test
    @DisplayName("비서가 플러그인을 바로 불러 멈추면 그 turn 의 카드가 하나 생기고, 비서 자신의 승인만 있는 turn 은 카드가 없다")
    void rootCardOnlyForHandoff() {
        AgentExecution login = root(NOW.minusSeconds(60), NOW.minusSeconds(55), ExecutionStatus.SUCCEEDED);
        action(login, null, "LOGIN", null, null);
        AgentExecution approving = root(NOW.minusSeconds(50), NOW.minusSeconds(45), ExecutionStatus.SUCCEEDED);
        action(approving, "PENDING", null, null, null);

        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement().satisfies(card -> {
            assertThat(card.taskId()).isEqualTo(login.id());
            assertThat(card.answerExecutionId()).isEqualTo(login.id());
            assertThat(card.state()).isEqualTo(TaskCardState.NEEDS_ACTION);
            // 맡긴 실행이 없는 카드다. 비서의 도구는 답의 작업 과정으로 오고 카드 캐릭터는 생각 중이다.
            assertThat(card.delegationIds()).isEmpty();
        });
    }


    @Test
    @DisplayName("「다 했어요」 로 닫은 뒤 처음 시작한 turn 은 같은 카드에 묶여 진행 중으로 돌아가고, 끝나면 결과는 그 turn 의 답으로 간다")
    void continuedTurnJoinsCard() {
        AgentExecution first = root(NOW.minusSeconds(120), NOW.minusSeconds(110), ExecutionStatus.SUCCEEDED);
        AgentExecution shopping = delegation(first, NOW.minusSeconds(120), NOW.minusSeconds(100), ExecutionStatus.SUCCEEDED);
        action(shopping, null, "LOGIN", NOW.minusSeconds(60), "DONE");
        AgentExecution before = root(NOW.minusSeconds(90), NOW.minusSeconds(85), ExecutionStatus.SUCCEEDED);
        AgentExecution continued = root(NOW.minusSeconds(59), null, ExecutionStatus.RUNNING);
        AgentExecution again = delegation(continued, NOW.minusSeconds(58), null, ExecutionStatus.RUNNING);

        List<TaskCardView> running = tasks.cards(user(), conversation.id()).cards();
        assertThat(running).singleElement().satisfies(card -> {
            assertThat(card.taskId()).isEqualTo(shopping.id());
            assertThat(card.answerExecutionId()).isEqualTo(first.id());
            assertThat(card.state()).isEqualTo(TaskCardState.RUNNING);
            // 화면은 이 번호들의 도구 사건으로 캐릭터를 고른다. 다시 맡긴 실행도 들고, 둘 다 도구 사건이 오는 바로 맡긴 실행이다.
            assertThat(card.delegationIds()).containsExactly(shopping.id(), again.id());
            assertThat(card.delegationIds()).allSatisfy(id -> assertThat(delegationLines.directDelegation(id)).isPresent());
        });
        assertThat(before.id()).isNotEqualTo(running.getFirst().taskId());

        finish(again.id(), NOW.minusSeconds(10));
        finish(continued.id(), NOW.minusSeconds(5));
        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement().satisfies(card -> {
            assertThat(card.state()).isEqualTo(TaskCardState.SUCCEEDED);
            assertThat(card.resultExecutionId()).isEqualTo(continued.id());
        });
    }


    @Test
    @DisplayName("진행 중 카드의 한 줄은 안내가 없으면 마지막 도구 이름, 중간 안내가 적히면 그 글이고, 다시 읽어도 남으며 끝나면 비어 있다")
    void runningCardProgressLine() {
        AgentExecution root = root(NOW.minusSeconds(60), NOW.minusSeconds(55), ExecutionStatus.SUCCEEDED);
        AgentExecution shopping = delegation(root, NOW.minusSeconds(60), null, ExecutionStatus.RUNNING);
        assertThat(onlyCard().progress()).isNull();

        toolStarted(shopping, 1, "web_search");
        toolStarted(shopping, 2, "mcp__naver_shopping__search_products");
        toolStarted(shopping, 3, "web_search");
        assertThat(onlyCard().progress()).isEqualTo(new TaskCardProgress(null, "web_search", null));

        assertThat(progress.record(shopping, "운동화 3개를\n  찾았어요. 가격을 비교할게요")).isTrue();
        assertThat(onlyCard().progress()).isEqualTo(new TaskCardProgress("운동화 3개를 찾았어요. 가격을 비교할게요", null, null));
        assertThat(progress.record(shopping, "가장 싼 곳을 골랐어요")).isTrue();
        assertThat(onlyCard().progress().text()).isEqualTo("가장 싼 곳을 골랐어요");

        finish(shopping.id(), NOW.minusSeconds(1));
        assertThat(progress.record(shopping, "끝난 뒤의 안내")).isFalse();
        TaskCardView done = onlyCard();
        assertThat(done.state()).isEqualTo(TaskCardState.SUCCEEDED);
        assertThat(done.progress()).isNull();
    }


    @Test
    @DisplayName("한 줄은 200자나 700바이트를 넘으면 잘라 말줄임표를 붙이고, 빈 안내는 적지 않는다")
    void progressLineLimit() {
        AgentExecution root = root(NOW.minusSeconds(60), NOW.minusSeconds(55), ExecutionStatus.SUCCEEDED);
        AgentExecution shopping = delegation(root, NOW.minusSeconds(60), null, ExecutionStatus.RUNNING);

        assertThat(progress.record(shopping, "  \n ")).isFalse();
        assertThat(progress.record(shopping, "가".repeat(250))).isTrue();

        String text = onlyCard().progress().text();
        assertThat(text).hasSize(ExecutionProgress.LINE_LIMIT).endsWith("…").startsWith("가".repeat(199));

        // 4바이트 글자가 많으면 암호문이 칸에 들도록 바이트 기준으로 먼저 자른다.
        assertThat(progress.record(shopping, "😀".repeat(200))).isTrue();
        String emoji = onlyCard().progress().text();
        assertThat(emoji).endsWith("…");
        assertThat(emoji.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(700);
    }


    @Test
    @DisplayName("맡길 때 받은 작업 이름은 카드에 보이고, 한 번만 적히며 30자를 넘으면 잘리고, 없으면 카드는 이름 없이 간다")
    void taskTitle() {
        AgentExecution root = root(NOW.minusSeconds(60), NOW.minusSeconds(55), ExecutionStatus.SUCCEEDED);
        AgentExecution shopping = delegation(root, NOW.minusSeconds(60), null, ExecutionStatus.RUNNING);
        assertThat(onlyCard().title()).isNull();

        assertThat(progress.recordTitle(shopping.id(), shopping.userId(), "  \n ")).isFalse();
        assertThat(progress.recordTitle(shopping.id(), shopping.userId(), "두유\n  주문")).isTrue();
        assertThat(onlyCard().title()).isEqualTo("두유 주문");

        // 같은 호출이 다시 와도 앞의 이름을 덮지 않는다.
        assertThat(progress.recordTitle(shopping.id(), shopping.userId(), "다른 이름")).isFalse();
        assertThat(onlyCard().title()).isEqualTo("두유 주문");

        finish(shopping.id(), NOW.minusSeconds(1));
        assertThat(onlyCard().title()).isEqualTo("두유 주문");

        AgentExecution other = delegation(root, NOW.minusSeconds(50), null, ExecutionStatus.RUNNING);
        assertThat(progress.recordTitle(other.id(), other.userId(), "가".repeat(40))).isTrue();
        assertThat(progress.titles(List.of(executions.findById(other.id()).orElseThrow())).get(other.id()))
            .hasSize(ExecutionProgress.TITLE_LIMIT);
    }


    @Test
    @DisplayName("「그만할래요」 로 닫은 카드는 그만둠, 이어 갈 수 없어 닫은 카드는 실패로 접힌다")
    void stoppedAndUnavailable() {
        AgentExecution stoppedRoot = root(NOW.minusSeconds(60), NOW.minusSeconds(55), ExecutionStatus.SUCCEEDED);
        action(stoppedRoot, null, "LOGIN", NOW.minusSeconds(40), "STOPPED");
        AgentExecution goneRoot = root(NOW.minusSeconds(30), NOW.minusSeconds(25), ExecutionStatus.SUCCEEDED);
        action(goneRoot, null, "LOGIN", NOW.minusSeconds(20), "UNAVAILABLE");

        assertThat(tasks.cards(user(), conversation.id()).cards())
            .extracting(TaskCardView::taskId, TaskCardView::state)
            .containsExactly(
                tuple(stoppedRoot.id(), TaskCardState.STOPPED),
                tuple(goneRoot.id(), TaskCardState.FAILED));
    }


    @Test
    @DisplayName("승인한 주문서 채우기가 사람 화면에서 기다리면 그 승인 줄도 카드 안에 들어 따로 세지 않는다")
    void waitingApprovalInsideCard() {
        AgentExecution root = root(NOW.minusSeconds(20), NOW.minusSeconds(15), ExecutionStatus.SUCCEEDED);
        AgentExecution shopping = delegation(root, NOW.minusSeconds(20), NOW.minusSeconds(12), ExecutionStatus.SUCCEEDED);
        UUID waiting = action(shopping, "WAITING", "PAYMENT", null, null);

        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement().satisfies(card -> {
            assertThat(card.state()).isEqualTo(TaskCardState.NEEDS_ACTION);
            assertThat(card.handoffIds()).containsExactly(waiting);
            assertThat(card.approvalIds()).containsExactly(waiting);
        });
    }


    @Test
    @DisplayName("입력창으로 답해 같은 플러그인이 새 넘기기를 내면 그 turn 은 원래 카드에 묶여 카드는 하나이고 확인 필요다")
    void typedReplyWithNewHandoffJoinsCard() {
        AgentExecution first = root(NOW.minusSeconds(120), NOW.minusSeconds(110), ExecutionStatus.SUCCEEDED);
        AgentExecution shopping = delegation(first, NOW.minusSeconds(120), NOW.minusSeconds(100), ExecutionStatus.SUCCEEDED);
        action(shopping, null, "LOGIN", NOW.minusSeconds(50), "SUPERSEDED");
        AgentExecution typed = root(NOW.minusSeconds(60), NOW.minusSeconds(40), ExecutionStatus.SUCCEEDED);
        UUID captcha = action(typed, null, "CAPTCHA", null, null);

        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement().satisfies(card -> {
            assertThat(card.taskId()).isEqualTo(shopping.id());
            assertThat(card.state()).isEqualTo(TaskCardState.NEEDS_ACTION);
            assertThat(card.handoffIds()).containsExactly(captcha);
        });
    }


    @Test
    @DisplayName("입력창으로 답해 같은 플러그인의 다음 호출이 성공하면 그 turn 이 원래 카드에 묶이고 결과는 그 turn 의 답이다")
    void typedReplySucceededJoinsCard() {
        AgentExecution first = root(NOW.minusSeconds(120), NOW.minusSeconds(110), ExecutionStatus.SUCCEEDED);
        AgentExecution shopping = delegation(first, NOW.minusSeconds(120), NOW.minusSeconds(100), ExecutionStatus.SUCCEEDED);
        action(shopping, null, "LOGIN", NOW.minusSeconds(50), "PLUGIN_SUCCEEDED");
        AgentExecution typed = root(NOW.minusSeconds(60), NOW.minusSeconds(40), ExecutionStatus.SUCCEEDED);
        action(typed, null, null, null, null);
        AgentExecution unrelated = root(NOW.minusSeconds(30), NOW.minusSeconds(25), ExecutionStatus.SUCCEEDED);

        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement().satisfies(card -> {
            assertThat(card.taskId()).isEqualTo(shopping.id());
            assertThat(card.state()).isEqualTo(TaskCardState.SUCCEEDED);
            assertThat(card.resultExecutionId()).isEqualTo(typed.id()).isNotEqualTo(unrelated.id());
        });
    }


    private AgentExecution root(Instant startedAt, Instant finishedAt, ExecutionStatus status) {
        return save(null, startedAt, finishedAt, status);
    }


    private AgentExecution delegation(AgentExecution parent, Instant startedAt, Instant finishedAt, ExecutionStatus status) {
        return save(parent, startedAt, finishedAt, status);
    }


    private AgentExecution save(AgentExecution parent, Instant startedAt, Instant finishedAt, ExecutionStatus status) {
        AgentExecution.Builder builder = AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(status);
        if (parent != null) {
            builder.parentExecutionId(parent.id())
                .rootExecutionId(parent.treeRootId())
                .delegationKey("task-" + UUID.randomUUID());
        }
        if (finishedAt == null) {
            builder.startedAt(startedAt);
        } else {
            builder.timing(startedAt, finishedAt);
        }
        return executions.save(builder.build());
    }


    private TaskCardView onlyCard() {
        List<TaskCardView> cards = tasks.cards(user(), conversation.id()).cards();
        assertThat(cards).hasSize(1);
        return cards.getFirst();
    }


    private void toolStarted(AgentExecution execution, int sequence, String toolName) {
        jdbc.update(
            "INSERT INTO execution_event (execution_id, sequence, event_type, tool_name, occurred_at) VALUES (?, ?, 'TOOL_STARTED', ?, ?)",
            execution.id(), sequence, toolName, Timestamp.from(NOW));
    }


    private void finish(Long executionId, Instant at) {
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', finished_at = ? WHERE id = ?", Timestamp.from(at), executionId);
    }


    /** 판정 경로가 남기는 모양의 줄이다. 승인 줄이면 상태가, 넘기기면 단계가 찬다. */
    private UUID action(AgentExecution origin, String status, String need, Instant closedAt, String outcome) {
        UUID publicId = UUID.randomUUID();
        byte[] bytes = ByteBuffer.allocate(16)
            .putLong(publicId.getMostSignificantBits())
            .putLong(publicId.getLeastSignificantBits())
            .array();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need,"
                + " handoff_at, handoff_closed_at, handoff_outcome)"
                + " VALUES (?, ?, ?, 'naver-shopping', 'search_products', 'mcp__naver_shopping__search_products', 'READ',"
                + " 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            bytes, owner.id(), agent.id(), status, origin.id(), conversation.id(), UUID.randomUUID().toString(), "0".repeat(64),
            Timestamp.from(origin.startedAt()), need, need == null ? null : Timestamp.from(origin.startedAt()),
            closedAt == null ? null : Timestamp.from(closedAt), outcome);
        return publicId;
    }


    private CurrentUser user() {
        return new CurrentUser(owner.id(), owner.email(), "주인", 1L, UserRole.MEMBER);
    }


    private void cleanup() {
        jdbc.update("DELETE FROM connector_action WHERE connector_id = 'naver-shopping'");
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", PROFILE);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM conversation WHERE title = '맡긴 일 대화'");
        jdbc.update("DELETE FROM app_user WHERE email = 'task-cards@example.com'");
    }
}
