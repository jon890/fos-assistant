package com.bifos.assistant.chat.conversation.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.EvaluationConversation;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.MadeThing;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.Uncleaned;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.modelchoice.application.EvaluationModelPins;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 평가 대화의 자리가 평가 전용 사용자의 대화에만 적히고, 함께 쓰는 주인이 서로의 줄을 덮지 않는지 본다. */
@BackendIntegrationTest
class EvaluationSessionsTest {

    private static final Instant NOW = Instant.parse("2026-12-01T01:02:03.123456Z");
    private static final ModelChoice PINNED = ModelChoice.of("example-provider", "pinned-model", "low");

    @Autowired
    EvaluationSessions sessions;

    @Autowired
    EvaluationModelPins pins;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AppUserRepository users;

    @Autowired
    TransactionTemplate transactions;

    private Long evaluation;


    @BeforeEach
    void setUp() {
        evaluation = user();
        transactions.executeWithoutResult(status -> users.markEvaluation(evaluation, NOW));
    }


    @Test
    @DisplayName("주인과 시작한 때, 고정한 모델과 만든 것을 적은 그대로 다시 읽고, 다 비우면 줄과 모델 고정이 함께 없어지며 지울 때가 남는다")
    void keepsLineUntilCleaned() {
        Long conversation = conversation(evaluation);
        UUID owner = UUID.randomUUID();

        sessions.hold(conversation, owner, NOW, PINNED);
        sessions.made(conversation, owner, new MadeThing("memory", "21"));
        sessions.made(conversation, owner, new MadeThing("memory", "21"));

        assertThat(sessions.find(conversation)).contains(new EvaluationSession(null, List.of(new Uncleaned(owner, NOW, PINNED, List.of(new MadeThing("memory", "21"))))));
        assertThat(pins.find(conversation)).contains(PINNED);

        sessions.cleaned(conversation, owner, NOW.plusSeconds(60));

        assertThat(sessions.find(conversation)).contains(new EvaluationSession(NOW.plusSeconds(60), List.of()));
        assertThat(pins.find(conversation)).isEmpty();
    }


    @Test
    @DisplayName("실제 사용자의 대화와 지운 평가 대화에는 적지 못하고, 실제 사용자의 대화는 찾는 목록에도 나오지 않는다")
    void refusesOtherConversations() {
        Long person = user();
        Long real = conversation(person);
        Long gone = conversation(evaluation);
        transactions.executeWithoutResult(status -> conversations.deleteIfActive(gone, evaluation, NOW));
        UUID owner = UUID.randomUUID();

        for (Long refused : List.of(real, gone)) {
            assertThatThrownBy(() -> sessions.hold(refused, owner, NOW, null)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> sessions.deleteAfter(refused, NOW)).isInstanceOf(IllegalStateException.class);
            assertThat(sessions.find(refused)).isEmpty();
        }
        assertThat(sessions.of(person)).isEmpty();
        assertThat(sessions.of(evaluation)).isEmpty();
        assertThat(conversations.findIdsWithoutEvaluationSession(person, ConversationPurpose.CHAT)).isEmpty();
    }


    @Test
    @DisplayName("기본 대화방을 두 주인이 쓰면 자기 줄만 없애고, 지울 때는 적지 않는다")
    void sharesRoomBetweenOwners() {
        Long room = conversations.save(Conversation.startedForRoom(evaluation, "대화", 1L, NOW)).id();
        UUID check = UUID.randomUUID();
        UUID scenario = UUID.randomUUID();
        sessions.hold(room, check, NOW, PINNED);
        sessions.hold(room, scenario, NOW.plusSeconds(1), null);

        sessions.deleteAfter(room, NOW);
        sessions.cleaned(room, check, NOW);

        assertThat(sessions.of(evaluation)).containsExactly(new EvaluationConversation(room, ConversationPurpose.ROOM,
            new EvaluationSession(null, List.of(new Uncleaned(scenario, NOW.plusSeconds(1), null, List.of())))));
        assertThat(pins.find(room)).isEmpty();
    }


    @Test
    @DisplayName("앞 주인의 고정이 남은 기본 대화방에 새 주인이 고정하면 새 모델로 돌고, 새 주인을 비우면 앞 고정으로 돌아간다")
    void latestPinWins() {
        Long room = conversations.save(Conversation.startedForRoom(evaluation, "대화", 1L, NOW)).id();
        UUID earlier = UUID.randomUUID();
        UUID later = UUID.randomUUID();
        ModelChoice next = ModelChoice.of("example-provider", "next-model", "high");
        sessions.hold(room, earlier, NOW, PINNED);

        sessions.hold(room, later, NOW.plusSeconds(1), next);
        assertThat(pins.find(room)).contains(next);

        sessions.cleaned(room, later, NOW);
        assertThat(pins.find(room)).contains(PINNED);
    }


    @Test
    @DisplayName("비우지 못한 앞 주인의 고정을 풀면 비울 것은 남고, 모델을 정하지 않은 새 주인은 앞 모델로 돌지 않는다")
    void unpinKeepsWhatIsLeft() {
        Long room = conversations.save(Conversation.startedForRoom(evaluation, "대화", 1L, NOW)).id();
        UUID earlier = UUID.randomUUID();
        MadeThing task = new MadeThing("deploy-check-task", UUID.randomUUID().toString());
        sessions.hold(room, earlier, NOW, PINNED);
        sessions.made(room, earlier, task);

        sessions.unpin(room, earlier);
        sessions.hold(room, UUID.randomUUID(), NOW.plusSeconds(1), null);

        assertThat(pins.find(room)).isEmpty();
        assertThat(sessions.find(room).orElseThrow().of(earlier)).contains(new Uncleaned(earlier, NOW, null, List.of(task)));
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("두 주인이 겹쳐 적으면 뒤 트랜잭션이 기다리고, 먼저 대화를 읽어 두었어도 앞서 커밋된 줄을 읽어 둘 다 남긴다")
    void overlappingOwnersKeepBothLines() throws Exception {
        Long room = conversations.save(Conversation.startedForRoom(evaluation, "대화", 1L, NOW)).id();
        Uncleaned check = new Uncleaned(UUID.randomUUID(), NOW, PINNED, List.of());
        Uncleaned scenario = new Uncleaned(UUID.randomUUID(), NOW.plusSeconds(1), null, List.of());
        CountDownLatch loaded = new CountDownLatch(1);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<?> first = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            await(loaded);
            sessions.hold(room, check.owner(), check.since(), check.model());
            held.countDown();
            await(release);
        }), Thread::startVirtualThread);
        CompletableFuture<?> second = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            // 영속성 문맥과 MySQL 스냅샷이 옛 값을 쥔 상태를 만든다
            conversations.findById(room).orElseThrow();
            loaded.countDown();
            await(held);
            sessions.hold(room, scenario.owner(), scenario.since(), scenario.model());
        }), Thread::startVirtualThread);
        try {
            await(held);
            Thread.sleep(300);
            assertThat(second).as("앞 트랜잭션이 줄을 쥔 동안 끝나지 않는다").isNotDone();
        } finally {
            release.countDown();
        }
        first.get(10, TimeUnit.SECONDS);
        second.get(10, TimeUnit.SECONDS);

        EvaluationSession both = new EvaluationSession(null, List.of(check, scenario));
        assertThat(sessions.find(room)).contains(both);
        assertThat(sessions.of(evaluation)).containsExactly(new EvaluationConversation(room, ConversationPurpose.ROOM, both));
    }


    @Test
    @DisplayName("지울 때는 처음 적은 것을 지키고, 먼저 읽어 둔 대화 엔티티를 저장해도 자리를 덮지 않는다")
    void survivesStaleEntitySave() {
        Long conversation = conversation(evaluation);
        Conversation stale = conversations.findById(conversation).orElseThrow();
        UUID owner = UUID.randomUUID();
        sessions.hold(conversation, owner, NOW, null);
        sessions.deleteAfter(conversation, NOW.plusSeconds(1));
        sessions.deleteAfter(conversation, NOW.plusSeconds(2));

        stale.assignNewSession("stale-" + owner);
        conversations.saveAndFlush(stale);

        assertThat(sessions.find(conversation)).contains(
            new EvaluationSession(NOW.plusSeconds(1), List.of(new Uncleaned(owner, NOW, null, List.of()))));
    }


    @Test
    @DisplayName("대화를 연 뒤 자리를 적지 못하면 대화도 남기지 않는다")
    void opensConversationAndSessionTogether() {
        Long person = user();
        long before = conversations.count();

        assertThatThrownBy(() -> sessions.open(() -> conversations.save(Conversation.startedBy(person, "평가", 1L, NOW)), UUID.randomUUID(), null))
            .isInstanceOf(IllegalStateException.class);

        assertThat(conversations.count()).isEqualTo(before);
    }


    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    private Long user() {
        return users.save(AppUser.of("session-" + UUID.randomUUID() + "@example.com", "검사 사용자", 1L, UserRole.MEMBER)).id();
    }


    private Long conversation(Long owner) {
        return conversations.save(Conversation.startedBy(owner, "평가", 1L, NOW)).id();
    }
}
