package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeLedger;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 측정한 실행이 맡긴 결과를 기다렸다가 사용자별 순번을 받아 묶음에 들어가는 것을 본다(응답 시간 추이 스펙 REQ4, REQ5, DECISION21, DECISION33~35,
 * 설계 「종류, 결과 전달과 묶음」).
 */
@BackendIntegrationTest
class ResponseTimeLedgerTest {

    private static final String PROFILE = "response-ledger";
    private static final Instant T0 = Instant.parse("2026-12-08T05:00:00Z");
    private static final Instant ANSWERED = T0.plusSeconds(10);
    private static final Long CONVERSATION = 8_800L;

    @Autowired
    ResponseTimeLedger ledger;
    @Autowired
    AppUserRepository users;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TestClock clock;
    @Autowired
    TransactionTemplate transactions;
    @Autowired
    ConversationRepository conversations;

    private ResponseTimeRows rows;
    private Long userId;


    @BeforeEach
    void setUp() {
        rows = new ResponseTimeRows(jdbc, PROFILE);
        rows.clear();
        jdbc.update("DELETE FROM app_user WHERE email = ?", "rt-ledger@example.com");
        userId = users.save(AppUser.of("rt-ledger@example.com", "묶음", 1L, UserRole.ADMIN)).id();
        clock.set(ANSWERED.plusSeconds(1));
    }


    @Test
    @DisplayName("맡긴 결과 둘이 따로 전해지면 첫 전달 뒤에는 기다리고, 두 번째 전달 때 그 시각을 끝난 시각으로 순번을 받는다")
    void waitsForSecondDelivery() {
        Long root = root("SUCCEEDED", "HIGH");
        Long first = rows.delegatedChild(userId, root, "SUCCEEDED", T0.plusSeconds(30));
        Long second = rows.delegatedChild(userId, root, "SUCCEEDED", T0.plusSeconds(60));
        rows.delivery(CONVERSATION, "DELEGATION", first, "SUCCEEDED", T0.plusSeconds(40));

        ledger.settle(root);
        assertThat(rows.column(root, "response_kind")).isEqualTo("DELEGATED");
        assertThat(rows.number(root, "response_seq_all")).isNull();

        rows.delivery(CONVERSATION, "DELEGATION", second, "SUCCEEDED", T0.plusSeconds(90));
        ledger.settle(root);

        assertThat(rows.number(root, "response_seq_all")).isEqualTo(1);
        assertThat(rows.instant(root, "response_done_at")).isEqualTo(T0.plusSeconds(90));
        assertThat(rows.column(root, "response_outcome")).isEqualTo("SUCCEEDED");
    }


    @Test
    @DisplayName("루트가 답하기 전에 다른 실행이 받아 간 결과와 루트가 도구로 받은 결과는 답 저장 시각에 끝난다")
    void resultsHandledBeforeAnswerEndAtAnswer() {
        Long root = root("SUCCEEDED", null);
        Long otherTurn = root("SUCCEEDED", null);
        Long early = rows.delegatedChild(userId, root, "SUCCEEDED", T0.plusSeconds(3));
        rows.markDelivered(early, T0.plusSeconds(4), otherTurn);
        Long waited = rows.delegatedChild(userId, root, "SUCCEEDED", T0.plusSeconds(6));
        rows.markDelivered(waited, T0.plusSeconds(7), root);

        ledger.settle(root);

        assertThat(rows.instant(root, "response_done_at")).isEqualTo(ANSWERED);
        assertThat(rows.column(root, "response_outcome")).isEqualTo("SUCCEEDED");
    }


    @Test
    @DisplayName("전달 시도가 도는 중이면 기다린다")
    void runningAttemptWaits() {
        Long root = root("SUCCEEDED", null);
        Long child = rows.delegatedChild(userId, root, "SUCCEEDED", T0.plusSeconds(30));
        rows.markDelivered(child, T0.plusSeconds(31), null);
        rows.delivery(CONVERSATION, "DELEGATION", child, "RUNNING", null);

        ledger.settle(root);

        assertThat(rows.instant(root, "response_done_at")).isNull();
    }


    @Test
    @DisplayName("맡긴 turn 이 실패하면 결과를 기다리지 않고 그 turn 이 끝난 시각에 실패로 들어간다")
    void failedParentDoesNotWait() {
        Long root = root("FAILED", null);
        rows.delegatedChild(userId, root, "RUNNING", T0.plusSeconds(300));

        ledger.settle(root);

        assertThat(rows.column(root, "response_outcome")).isEqualTo("FAILED");
        assertThat(rows.instant(root, "response_done_at")).isEqualTo(ANSWERED);
        assertThat(rows.number(root, "response_seq_all")).isEqualTo(1);
    }


    @Test
    @DisplayName("루트가 끝난 뒤 실행이 생긴 일도 기다리고, 일이 결과 답으로 전해지면 그 시각에 끝난다")
    void workCreatedAfterRootIsAwaited() {
        Long root = root("SUCCEEDED", null);
        Long work = rows.work(userId, CONVERSATION, root);

        ledger.settle(root);
        assertThat(rows.column(root, "response_kind")).isEqualTo("DELEGATED");
        assertThat(rows.instant(root, "response_done_at")).isNull();

        Long execution = rows.workExecution(userId, work, root, T0.plusSeconds(120));
        rows.markDelivered(execution, T0.plusSeconds(121), null);
        rows.delivery(CONVERSATION, "WORK", work, "SUCCEEDED", T0.plusSeconds(150));
        ledger.settle(root);

        assertThat(rows.instant(root, "response_done_at")).isEqualTo(T0.plusSeconds(150));
    }


    @Test
    @DisplayName("맡길 때 기다려 받은 일은 답 저장 시각에 끝난다")
    void workReceivedInAnswerEndsAtAnswer() {
        Long root = root("SUCCEEDED", null);
        Long work = rows.work(userId, CONVERSATION, root);
        Long execution = rows.workExecution(userId, work, root, T0.plusSeconds(8));
        rows.markDelivered(execution, T0.plusSeconds(9), root);

        ledger.settle(root);

        assertThat(rows.instant(root, "response_done_at")).isEqualTo(ANSWERED);
    }


    @Test
    @DisplayName("하위 에이전트 결과가 자동 전달로 전해지면 그 시각에 끝난다")
    void nativeResultDelivered() {
        Long root = root("SUCCEEDED", null);
        Long binding = rows.nativeChild(userId, root);

        ledger.settle(root);
        assertThat(rows.instant(root, "response_done_at")).isNull();

        rows.delivery(CONVERSATION, "NATIVE_DELEGATION", binding, "SUCCEEDED", T0.plusSeconds(70));
        ledger.settle(root);

        assertThat(rows.instant(root, "response_done_at")).isEqualTo(T0.plusSeconds(70));
    }


    @Test
    @DisplayName("루트가 답한 뒤 맡긴 일을 멈추면 그 시각에 중지로 들어가고, 24시간이 지나도 전해지지 않은 결과는 기한 시각에 중지로 들어간다")
    void closedAndExpiredResultsCountAsCancelled() {
        Long stopped = root("SUCCEEDED", null);
        Long child = rows.delegatedChild(userId, stopped, "CANCELLED", T0.plusSeconds(40));
        Long waiting = root("SUCCEEDED", null);
        rows.delegatedChild(userId, waiting, "SUCCEEDED", T0.plusSeconds(30));

        ledger.settle(stopped);
        ledger.settle(waiting);
        assertThat(rows.column(stopped, "response_outcome")).isEqualTo("CANCELLED");
        assertThat(rows.instant(stopped, "response_done_at")).isEqualTo(T0.plusSeconds(40));
        assertThat(rows.instant(waiting, "response_done_at")).isNull();

        clock.set(ANSWERED.plus(Duration.ofHours(25)));
        ledger.settle(waiting);

        assertThat(rows.column(waiting, "response_outcome")).isEqualTo("CANCELLED");
        assertThat(rows.instant(waiting, "response_done_at")).isEqualTo(ANSWERED.plus(Duration.ofHours(24)));
        assertThat(child).isNotNull();
    }


    @Test
    @DisplayName("순번은 사용자와 종류 안에서 확정한 순서로 붙고, 단계 순번은 단계 안에서만 이어지며, 늦게 끝난 실행이 앞 순번을 바꾸지 않는다")
    void sequencesFollowSettleOrder() {
        Long high = root("SUCCEEDED", "HIGH");
        Long low = root("SUCCEEDED", "LOW");
        Long late = root("RUNNING", "HIGH");
        Long secondHigh = root("SUCCEEDED", "HIGH");

        ledger.settle(high);
        ledger.settle(low);
        ledger.settle(late);
        ledger.settle(secondHigh);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', response_answered_at = ? WHERE id = ?",
            Timestamp.from(T0.plusSeconds(500)), late);
        ledger.settle(late);
        ledger.settle(high);

        assertThat(rows.number(high, "response_seq_all")).isEqualTo(1);
        assertThat(rows.number(low, "response_seq_all")).isEqualTo(2);
        assertThat(rows.number(secondHigh, "response_seq_all")).isEqualTo(3);
        assertThat(rows.number(late, "response_seq_all")).isEqualTo(4);
        assertThat(rows.number(high, "response_seq_tier")).isEqualTo(1);
        assertThat(rows.number(low, "response_seq_tier")).isEqualTo(1);
        assertThat(rows.number(secondHigh, "response_seq_tier")).isEqualTo(2);
        assertThat(rows.number(late, "response_seq_tier")).isEqualTo(3);
    }


    @Test
    @DisplayName("평가 문항은 끝난 시각과 결과만 적고 순번을 받지 않는다")
    void evaluationGetsNoSequence() {
        Long eval = rows.root(userId, CONVERSATION, "EVAL", "SUCCEEDED", "HIGH", T0, ANSWERED);

        ledger.settle(eval);

        assertThat(rows.instant(eval, "response_done_at")).isEqualTo(ANSWERED);
        assertThat(rows.number(eval, "response_seq_all")).isNull();
    }


    @Test
    @DisplayName("같은 사용자의 확정은 다른 쪽이 사용자 행을 쥔 동안 기다렸다가 겹치지 않는 순번을 받는다")
    void waitsForUserLock() throws Exception {
        Long first = root("SUCCEEDED", null);
        Long second = root("SUCCEEDED", null);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            users.findByIdForUpdate(userId);
            ledger.settle(first);
            locked.countDown();
            await(release);
        }));
        assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Void> waiter = CompletableFuture.runAsync(() -> ledger.settle(second));
        Thread.sleep(200);
        assertThat(waiter).as("잠금을 쥔 동안에는 끝나지 않는다").isNotDone();
        release.countDown();
        holder.get(5, TimeUnit.SECONDS);
        waiter.get(5, TimeUnit.SECONDS);

        assertThat(rows.number(first, "response_seq_all")).isEqualTo(1);
        assertThat(rows.number(second, "response_seq_all")).isEqualTo(2);
    }


    @Test
    @DisplayName("성공을 먼저 적고 답을 저장하기 전에 집으면 기다리고, 유예가 지나도 답 저장 시각이 없을 때만 실패로 넣는다")
    void successWithoutAnswerWaitsForGrace() {
        Long root = root("SUCCEEDED", null);
        jdbc.update("UPDATE agent_execution SET response_answered_at = NULL WHERE id = ?", root);

        ledger.settle(root);
        assertThat(rows.instant(root, "response_done_at")).isNull();

        jdbc.update("UPDATE agent_execution SET response_answered_at = ? WHERE id = ?", Timestamp.from(ANSWERED), root);
        ledger.settle(root);
        assertThat(rows.column(root, "response_outcome")).isEqualTo("SUCCEEDED");

        Long lost = root("SUCCEEDED", null);
        jdbc.update("UPDATE agent_execution SET response_answered_at = NULL WHERE id = ?", lost);
        clock.set(ANSWERED.plus(Duration.ofMinutes(3)));
        ledger.settle(lost);
        assertThat(rows.column(lost, "response_outcome")).isEqualTo("FAILED");
    }


    @Test
    @DisplayName("맡긴 결과 하나를 멈추면 다른 결과가 아직 기다려도 멈춘 때에 중지로 들어간다")
    void stoppedResultEndsWaitingForOthers() {
        Long root = root("SUCCEEDED", null);
        rows.delegatedChild(userId, root, "CANCELLED", T0.plusSeconds(40));
        rows.delegatedChild(userId, root, "RUNNING", T0.plusSeconds(300));

        ledger.settle(root);

        assertThat(rows.column(root, "response_outcome")).isEqualTo("CANCELLED");
        assertThat(rows.instant(root, "response_done_at")).isEqualTo(T0.plusSeconds(40));
    }


    @Test
    @DisplayName("결과를 기다리던 중 대화를 지우고 정리해 하위 작업 줄이 사라져도 성공이 아니라 지운 시각에 중지로 들어간다")
    void deletedConversationClosesWaitingResults() {
        Long conversationId = conversations.save(Conversation.startedBy(userId, "지울 대화", null, T0)).id();
        Long root = rows.root(userId, conversationId, "CHAT", "SUCCEEDED", null, T0, ANSWERED);
        Long work = rows.work(userId, conversationId, root);

        ledger.settle(root);
        assertThat(rows.instant(root, "response_done_at")).isNull();

        Instant deletedAt = T0.plusSeconds(300);
        jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(deletedAt), conversationId);
        jdbc.update("DELETE FROM delegated_subtask WHERE id = ?", work);
        ledger.settle(root);

        assertThat(rows.column(root, "response_outcome")).isEqualTo("CANCELLED");
        assertThat(rows.instant(root, "response_done_at")).isEqualTo(deletedAt);
    }


    private Long root(String status, String tier) {
        return rows.root(userId, CONVERSATION, "CHAT", status, tier, T0, ANSWERED);
    }


    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
