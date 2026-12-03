package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.CheckConversations;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.SmallExecutionLimit;
import com.bifos.assistant.usage.execution.application.TurnSlot;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 점검 자리를 만드는 동작과 겹친 시작 판정을 실제 저장소로 본다.
 *
 * <p>사용자 자리가 없을 때를 보려고 동시 실행 한도를 2 로 두고 자리를 모두 쥔다. 자리를 쥐지 않은 검사는 한도에 걸리지 않는다. 검사들이 H2 를 함께 쓰므로 사용자
 * 번호는 다른 검사와 겹치지 않는 값을 쓰고, 만든 줄은 끝날 때 지운다.
 */
@BackendIntegrationTest
@SmallExecutionLimit
class CheckConversationsTest {


    @Autowired
    CheckConversations checkConversations;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentRepository agents;

    @Autowired
    UserExecutionLimiter limiter;

    @Autowired
    TransactionTemplate transactions;

    private final CurrentUser user = new CurrentUser(931_001L, "check@example.com", "점검", 1L, UserRole.MEMBER);
    private final List<Long> createdAgents = new ArrayList<>();
    private Agent agent;


    @BeforeEach
    void setUp() {
        agent = agents.save(Agent.of(
            "check-" + UUID.randomUUID(),
            "커리어",
            "check-profile-" + UUID.randomUUID(),
            "http://agent-runtime.test/p/check",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id()));
        createdAgents.add(agent.id());
    }


    @AfterEach
    void tearDown() {
        transactions.executeWithoutResult(status -> conversations.deleteAll(checkConversationsOf(true)));
        agents.deleteAllById(createdAgents);
    }


    /** 그 사용자의 자리를 한도만큼 모두 쥔다. */
    private List<TurnSlot> holdAllSlots() {
        return List.of(limiter.acquireTurn(user.id()), limiter.acquireTurn(user.id()));
    }


    /** 그 사용자와 에이전트의 점검 자리. 지운 것까지 넣을지 고른다. */
    private List<Conversation> checkConversationsOf(boolean withDeleted) {
        return conversations.findAll().stream()
            .filter(c -> user.id().equals(c.userId()) && agent.id().equals(c.agentId()))
            .filter(c -> c.purpose() == ConversationPurpose.CHECK_RUN)
            .filter(c -> withDeleted || c.deletedAt() == null)
            .toList();
    }


    @Test
    @DisplayName("부를 때마다 새 점검 자리를 만들고 잠금 안의 일에 넘긴다")
    void createsNewSpotEveryTime() {
        Conversation first = checkConversations.openSpot(user, agent, () -> false, spot -> spot);
        Conversation second = checkConversations.openSpot(user, agent, () -> false, spot -> spot);

        assertThat(first.purpose()).isEqualTo(ConversationPurpose.CHECK_RUN);
        assertThat(first.title()).isEqualTo("먼저 살펴보기 · 커리어");
        assertThat(first.userId()).isEqualTo(user.id());
        assertThat(first.agentId()).isEqualTo(agent.id());
        assertThat(second.id()).as("이어 쓰지 않는다").isNotEqualTo(first.id());
        assertThat(checkConversationsOf(false)).hasSize(2);
    }


    @Test
    @DisplayName("같은 에이전트의 살펴보기가 돌면 자리를 만들지 않고 CONVERSATION_BUSY 다")
    void rejectsWhenCheckRunning() {
        assertThatThrownBy(() -> checkConversations.openSpot(user, agent, () -> true, spot -> spot))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.CONVERSATION_BUSY);
        assertThat(checkConversationsOf(true)).isEmpty();
    }


    @Test
    @DisplayName("두 스레드가 동시에 시작해도 잠금 안에서 남긴 기록을 다음 쪽이 보고 하나만 시작한다")
    void concurrentStartsLetOnlyOneThrough() throws Exception {
        AtomicBoolean running = new AtomicBoolean(false);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Long>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return checkConversations.openSpot(user, agent, running::get, spot -> {
                        running.set(true);
                        return spot.id();
                    });
                }));
            }
            start.countDown();
            List<String> outcomes = new ArrayList<>();
            for (Future<Long> result : results) {
                try {
                    result.get(10, TimeUnit.SECONDS);
                    outcomes.add("started");
                } catch (ExecutionException ex) {
                    outcomes.add(((ApiException)ex.getCause()).code().name());
                }
            }

            assertThat(outcomes).containsExactlyInAnyOrder("started", "CONVERSATION_BUSY");
            assertThat(checkConversationsOf(false)).as("만든 점검 자리").hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }


    @Test
    @DisplayName("사용자 자리가 없으면 점검 자리를 만들지 않고 USER_BUSY 다")
    void rejectsWithoutCreatingWhenUserHasNoRoom() {
        List<TurnSlot> held = holdAllSlots();
        try {
            assertThatThrownBy(() -> checkConversations.openSpot(user, agent, () -> false, spot -> spot))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.USER_BUSY);
            assertThat(checkConversationsOf(true)).as("만든 점검 자리").isEmpty();
        } finally {
            held.forEach(TurnSlot::release);
        }
    }


    @Test
    @DisplayName("방금 만든 점검 자리를 지우면 줄이 남지 않는다")
    void deleteCreatedRemovesConversation() {
        Long createdId = checkConversations.openSpot(user, agent, () -> false, Conversation::id);

        checkConversations.deleteCreated(createdId);

        assertThat(conversations.findById(createdId)).isEmpty();
    }
}
