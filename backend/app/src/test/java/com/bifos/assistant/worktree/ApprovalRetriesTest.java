package com.bifos.assistant.worktree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.connector.action.application.ApprovalAcknowledgeSteps;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.worktree.application.ApprovalRetries;
import com.bifos.assistant.worktree.application.WorkTreeService;
import com.bifos.assistant.worktree.application.dto.ApprovalRetryResult;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 실행하지 못한 승인의 「다시 시도」 서버 동작이다(docs/features/admin/eval-screen-actions/design.md 의 「다시 시도」, 검증 전략 REQ6). 글 모양은
 * {@code ApprovalRetryTextTest} 가 보고, 여기서는 대기 줄로 간 글과 답장 연결, 승인 줄 확인, 거절, 함께 되돌리기를 본다.
 */
@BackendIntegrationTest
class ApprovalRetriesTest {
    private static final Instant NOW = Instant.parse("2026-12-04T03:00:00Z");
    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);

    @Autowired
    JdbcTemplate jdbc;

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
    ConnectorActionRepository actions;

    @Autowired
    TestClock clock;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TurnCancellation turns;

    @Autowired
    PendingMessageStore pendingRows;

    @Autowired
    ApprovalRetries retries;

    @Autowired
    ConversationAccess access;

    @Autowired
    ConversationEntry entry;

    @Autowired
    WorkTreeService workTree;

    @Autowired
    ConnectorActionService approvals;

    @Autowired
    PendingMessageService pending;

    @Autowired
    ObjectMapper json;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    ConnectorActionDetails details;

    @Autowired
    ConnectorActionSignals signals;

    @Autowired
    ApprovalAcknowledgeSteps steps;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        stub().reset();
        stub().willReturn(HermesRunResult.of("run", "session", "completed", "다시 해 볼게요", "model", "provider", TokenUsage.empty()));
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = primaries.make(owner, fixture.agent(owner, "비서"));
        room = fixture.room(owner, agent, NOW.minusSeconds(30 * 86400));
    }


    @AfterEach
    void tearDown() {
        stub().releaseSubmits();
        awaitIdle(room.id());
        PendingQueueFixtures.clearAll(jdbc);
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE user_id = ?)", owner.id());
        fixture.cleanup();
    }


    @Test
    @DisplayName("쉬는 기본 대화에서 카드 밖 승인 한 건을 다시 시도하면 화면과 같은 글이 그 승인을 낸 답에 대한 답장으로 가고 승인 줄이 확인되며, 두 번 누르면 409 로 글이 한 번만 간다")
    void retriesIntoRoom() {
        AgentExecution answer = fixture.root(owner, agent, room, NOW.minusSeconds(600), NOW.minusSeconds(590), ExecutionStatus.SUCCEEDED);
        ChatMessage answerMessage = fixture.answer(room, answer, "올릴게요", NOW.minusSeconds(590));
        UUID lost = fixture.action(answer, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(500), null);
        fixture.refuse(lost, ConnectorAction.NOT_EXECUTABLE, null);

        ApprovalRetryResult result = retries.retry(owner, lost, room.publicId());
        awaitIdle(room.id());

        assertThat(result.pendingId()).isNotNull();
        assertThat(result.action().acknowledgedAt()).isNotNull();
        assertThat(actions.findByPublicId(lost).orElseThrow().acknowledgedAt()).isNotNull();
        List<ChatMessage> said = userMessages();
        assertThat(said).extracting(ChatMessage::content).containsExactly("실행하지 못한 \"upload\"(a@example.com)을 다시 해 줘");
        // 대기 줄로 간 글은 가리킨 메시지를 글 조각에 둔다. 화면은 이 값으로 대기 말풍선의 답장 인용 상자를 그린다(설계 DECISION11).
        assertThat(said.getFirst().sentParts().parts()).extracting(SentParts.Part::replyMessageId).containsExactly(answerMessage.id());
        assertThat(said.getFirst().sentParts().parts()).extracting(SentParts.Part::card).as("말풍선을 그대로 그린다").containsOnlyNulls();
        assertThat(said.getFirst().sentParts().parts()).extracting(SentParts.Part::originExecutionId).as("그 승인을 띄운 실행").containsExactly(answer.id());
        assertThat(said.getFirst().typed()).as("모델이 쓴 인자 값이 든 글은 직접 쓴 글로 세지 않는다").isEmpty();
        assertThat(stub().received()).as("다시 시도 글로 연 turn").hasSize(1);

        assertThatThrownBy(() -> retries.retry(owner, lost, room.publicId()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONNECTOR_ACTION_NOT_RETRYABLE));
        assertThat(userMessages()).hasSize(1);
    }


    @ParameterizedTest(name = "원래 실행이 보기만 함 {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("다른 대화의 승인을 기본 대화에서 다시 시도하면 그 승인을 띄운 실행이 사람이 시작한 것이면 쓸 수 있고 예약 작업이면 보기만 한다")
    void retriesOtherConversationApprovalWithItsOriginBoundary(boolean viewOnly) {
        Conversation other = fixture.archive(owner, agent, NOW.minusSeconds(86400));
        AgentExecution answer = fixture.root(owner, agent, other, NOW.minusSeconds(600), NOW.minusSeconds(590), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE agent_execution SET view_only = ? WHERE id = ?", viewOnly, answer.id());
        UUID lost = fixture.action(answer, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(500), null);
        fixture.refuse(lost, ConnectorAction.NOT_EXECUTABLE, null);

        retries.retry(owner, lost, room.publicId());
        awaitIdle(room.id());

        assertThat(userMessages()).hasSize(1);
        assertThat(jdbc.queryForList("SELECT view_only FROM agent_execution WHERE conversation_id = ?", Boolean.class, room.id()))
            .as("다시 시도로 이어진 답").containsExactly(viewOnly);
    }


    @Test
    @DisplayName("정책이 막은 줄은 409 이고, 남의 승인 줄은 404, 남의 대화는 대화 없음으로 거절하며 어느 쪽도 글이 가지 않고 줄도 확인되지 않는다")
    void rejectsWithoutSending() {
        AgentExecution answer = fixture.root(owner, agent, room, NOW.minusSeconds(600), NOW.minusSeconds(590), ExecutionStatus.SUCCEEDED);
        UUID denied = fixture.action(answer, "drive", "delete", "WRITE", "REJECTED", NOW.minusSeconds(500), null);
        fixture.refuse(denied, ConnectorAction.POLICY_DENIED, null);
        CurrentUser other = fixture.user();
        Agent otherAgent = fixture.agent(other, "남의 비서");
        Conversation otherRoom = fixture.room(other, otherAgent, NOW.minusSeconds(86400));
        AgentExecution otherAnswer = fixture.root(other, otherAgent, otherRoom, NOW.minusSeconds(600), NOW.minusSeconds(590), ExecutionStatus.SUCCEEDED);
        UUID othersLost = fixture.action(otherAnswer, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(500), null);
        fixture.refuse(othersLost, ConnectorAction.NOT_EXECUTABLE, null);

        assertThat(codeOf(owner, denied, room.publicId())).isEqualTo(ErrorCode.CONNECTOR_ACTION_NOT_RETRYABLE);
        assertThat(codeOf(owner, othersLost, room.publicId())).isEqualTo(ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        assertThat(codeOf(other, othersLost, room.publicId())).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND);

        assertThat(userMessages()).isEmpty();
        assertThat(actions.findByPublicId(denied).orElseThrow().acknowledgedAt()).isNull();
        assertThat(actions.findByPublicId(othersLost).orElseThrow().acknowledgedAt()).isNull();
    }


    @Test
    @DisplayName("승인 줄 확인이 실패하면 더한 대기 글도 함께 되돌려지고, 커밋 전에는 다음 turn 을 열지 않아 글이 가지 않는다")
    void rollsBackTogether() {
        AgentExecution answer = fixture.root(owner, agent, room, NOW.minusSeconds(600), NOW.minusSeconds(590), ExecutionStatus.SUCCEEDED);
        UUID lost = fixture.action(answer, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(500), null);
        fixture.refuse(lost, ConnectorAction.NOT_EXECUTABLE, null);
        ApprovalAcknowledgeSteps failing = new ApprovalAcknowledgeSteps(actions, details, signals,
            Clock.systemUTC()) {
            @Override
            public ConnectorAction acknowledge(ConnectorAction locked) {
                throw new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, "fails after the pending message is added");
            }
        };
        ApprovalRetries broken = new ApprovalRetries(access, entry, failing, workTree, approvals, messages, pending, json, transactionManager);

        assertThatThrownBy(() -> broken.retry(owner, lost, room.publicId()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONNECTOR_ACTION_NOT_PENDING));
        awaitIdle(room.id());

        assertThat(PendingQueueFixtures.rows(pendingRows, room.id())).isEmpty();
        assertThat(stub().received()).isEmpty();
        assertThat(userMessages()).isEmpty();
        assertThat(actions.findByPublicId(lost).orElseThrow().acknowledgedAt()).isNull();
    }


    @Test
    @DisplayName("모델 바꾸기처럼 같은 사용자의 사용자 행을 잠근 트랜잭션이 있어도 다시 시도는 그 행을 기다리지 않고 끝난다. 대화 줄 다음에 사용자 행을 잠그는 길과 서로 기다리지 않는다")
    void retriesWithoutUserRowLock() throws Exception {
        AgentExecution answer = fixture.root(owner, agent, room, NOW.minusSeconds(600), NOW.minusSeconds(590), ExecutionStatus.SUCCEEDED);
        UUID lost = fixture.action(answer, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(500), null);
        fixture.refuse(lost, ConnectorAction.NOT_EXECUTABLE, null);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> holder = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                users.findByIdForUpdate(owner.id()).orElseThrow();
                held.countDown();
                await(release);
            }));
            await(held);
            try {
                ApprovalRetryResult result = retries.retry(owner, lost, room.publicId());
                assertThat(result.action().acknowledgedAt()).isNotNull();
            } finally {
                release.countDown();
            }
            holder.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        awaitIdle(room.id());
        assertThat(userMessages()).hasSize(1);
    }


    @Test
    @DisplayName("다시 시도가 작업 트리를 읽은 직후 다른 요청의 대화 지우기가 커밋되면 대화 없음으로 거절하고, 지운 대화에 글을 넣지 않으며 승인 줄도 확인하지 않는다")
    void rejectsWhenConversationDeletedMidway() {
        AgentExecution answer = fixture.root(owner, agent, room, NOW.minusSeconds(600), NOW.minusSeconds(590), ExecutionStatus.SUCCEEDED);
        UUID lost = fixture.action(answer, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(500), null);
        fixture.refuse(lost, ConnectorAction.NOT_EXECUTABLE, null);
        TransactionTemplate separate = new TransactionTemplate(transactionManager);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // 작업 트리가 대화를 읽어 이 트랜잭션에 올려 둔 뒤, 대화 줄을 잠그기 전에 다른 요청이 대화를 지우고 커밋한 상황이다
        WorkTreeService deletingAfterRead = new WorkTreeService(null, null, null, null, null, null, null, null, null, null) {
            @Override
            public WorkTreeView of(CurrentUser user) {
                WorkTreeView view = workTree.of(user);
                // 맡긴 일 카드가 있으면 작업 트리는 이 조회로 대화를 읽어 이 트랜잭션의 영속성 컨텍스트에 올려 둔다(ConversationFacts)
                conversations.findByUserIdAndIdIn(owner.id(), List.of(room.id()));
                separate.executeWithoutResult(status -> conversations.deleteIfActive(room.id(), owner.id(), NOW));
                return view;
            }
        };
        ApprovalRetries racing = new ApprovalRetries(access, entry, steps, deletingAfterRead, approvals, messages, pending, json, transactionManager);

        assertThatThrownBy(() -> racing.retry(owner, lost, room.publicId()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThat(PendingQueueFixtures.rows(pendingRows, room.id())).isEmpty();
        assertThat(userMessages()).isEmpty();
        assertThat(actions.findByPublicId(lost).orElseThrow().acknowledgedAt()).isNull();
    }


    @Test
    @DisplayName("같은 트랜잭션에서 대화를 읽어 둔 뒤 다른 요청이 그 대화를 지우고 커밋하면, 다시 시도가 쓰는 대화 줄 잠금은 읽어 둔 객체가 아니라 지운 상태를 보고 대화 없음으로 거절한다")
    void activeLockSeesDeleteAfterRead() {
        TransactionTemplate separate = new TransactionTemplate(transactionManager);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            conversations.findByUserIdAndIdIn(owner.id(), List.of(room.id()));
            separate.executeWithoutResult(inner -> conversations.deleteIfActive(room.id(), owner.id(), NOW));

            assertThatThrownBy(() -> access.requireOwnActiveForUpdate(owner, room.id()))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        });
    }


    private ErrorCode codeOf(CurrentUser user, UUID actionId, UUID conversationId) {
        try {
            retries.retry(user, actionId, conversationId);
        } catch (ApiException ex) {
            return ex.code();
        }
        return fail("다시 시도가 거절되지 않았다");
    }


    private List<ChatMessage> userMessages() {
        return messages.findByConversationIdOrderByIdAsc(room.id()).stream().filter(message -> message.role() == MessageRole.USER).toList();
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    private void awaitIdle(Long conversationId) {
        awaitUntil(() -> !turns.markOf(conversationId).running());
    }


    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS)) {
                fail("다른 트랜잭션이 %s 안에 잠그지 못했다", WAIT_LIMIT);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("기다리는 중에 끊겼다");
        }
    }


    private static void awaitUntil(BooleanSupplier condition) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("대화의 turn 이 %s 안에 끝나지 않았다", WAIT_LIMIT);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                fail("기다리는 중에 끊겼다");
            }
        }
    }
}
