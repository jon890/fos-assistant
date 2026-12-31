package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.SamplePriceCatalog;
import com.bifos.assistant.testsupport.TestAgentRuntimes;
import com.bifos.assistant.usage.execution.application.ExecutionCostSettlement;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.usage.execution.application.WaitingCostCloser;
import com.bifos.assistant.usage.execution.application.dto.ExecutionContextSnapshot;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ModelCallExtras;
import com.bifos.assistant.usage.execution.domain.ModelTraceFacts;
import com.bifos.assistant.usage.execution.domain.type.CostBasis;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.pricing.domain.ExecutionCost;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 끝난 실행의 금액이 모델 호출마다의 가격으로 정산되고, 종료 뒤에 온 왕복이 금액을 고치는지 본다(ADR-20261224 / cost-settlement).
 *
 * <p>가격은 표본의 {@code example-model} 이다. 100만 토큰에 입력 5, 캐시 읽기 0.5, 출력 30 USD 이고 입력이 272,000 을 넘으면 비싸진다.
 * 테스트 클래스에 트랜잭션을 두지 않는다. 종료와 왕복의 행 잠금이 실제로 돌아야 한다.
 */
@BackendIntegrationTest
@SamplePriceCatalog
class ExecutionCostSettlementTest {

    private static final long USER_ID = 7L;
    private static final String PROVIDER = "openai-codex";
    private static final String MODEL = "example-model";
    private static final String ROOT = "settlement-root";
    private static final String TURN = "a".repeat(64);
    private static final String NEXT_TURN = "b".repeat(64);

    /** 1000 × 5 + 100 × 30 = 8,000. */
    private static final TokenUsage FIRST = new TokenUsage(1_000L, 0L, 100L, null);
    private static final long FIRST_MICROS = 8_000L;
    /** 200 × 5 + 1800 × 0.5 + 50 × 30 = 3,400. */
    private static final TokenUsage SECOND = new TokenUsage(2_000L, 1_800L, 50L, null);
    private static final long SECOND_MICROS = 3_400L;
    /** 두 호출의 합이다. Hermes 의 전체 사용량에는 캐시 양이 없다. 3000 × 5 + 150 × 30 = 19,500. */
    private static final TokenUsage TOTAL = new TokenUsage(3_000L, null, 150L, 3_150L);
    private static final long TOTAL_MICROS = 19_500L;

    @Autowired
    ExecutionRecorder recorder;

    @Autowired
    ModelTraceWriter traces;

    @Autowired
    WaitingCostCloser waiting;

    @Autowired
    ExecutionCostSettlement settlement;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    private Conversation conversation;


    @BeforeEach
    void setUp() {
        conversation = conversations.save(Conversation.startedBy(USER_ID, "정산", null, Instant.now()));
    }


    @ParameterizedTest(name = "{0}에서 종료 뒤 호출 도착 여부가 {1}이면 실행 제공자의 단가로 정산한다")
    @CsvSource({"failed,false", "failed,true", "cancelled,false", "cancelled,true"})
    @DisplayName("전체 사용량 없이 실패하거나 취소해도 미확인 실행의 제공자를 보존해 개별 호출을 정산한다")
    void pricesCallsByRunEvidence(String status, boolean late) {
        AgentExecution run = start();
        if (!late) {
            call(run, TURN, 1, FIRST);
        }
        SessionRuntime runtime = new SessionRuntime(MODEL, null).supplement(new SessionRuntime(null, "anthropic"));
        RunResult result = TestAgentRuntimes.result(new HermesRunResult(
            "run-1", ROOT, status, "답", MODEL, PROVIDER, null, null, runtime));
        if (status.equals("failed")) {
            recorder.fail(run, agent(), result, choice(), "HERMES_TIMEOUT");
        } else {
            recorder.cancel(run, agent(), result, choice());
        }
        if (late) {
            assertSettled(run, CostBasis.NO_USAGE, null, null, null, null);
            call(run, TURN, 1, FIRST);
        }
        // 요청 제공자는 8,000, 실행 제공자는 1,000 × 15 + 100 × 75 = 22,500이다.
        assertSettled(run, CostBasis.PARTIAL_CALLS, 22_500L, 1_000L, 0L, 100L);
        assertThat(stored(run).provider()).isEqualTo("anthropic");
        assertThat(stored(run).model()).isEqualTo(MODEL);
        assertThat(stored(run).modelConfirmed()).isFalse();
    }


    @Test
    @DisplayName("왕복이 완전하면 호출마다 캐시 할인을 적용한 합이 금액이고, 같은 기록이 다시 와도 두 번 세지 않는다")
    void settlesByCallsWhenTraceIsComplete() {
        AgentExecution run = start();
        bothCalls(run);
        AgentExecution finished = complete(run, TOTAL);

        assertSettled(run, CostBasis.COMPLETE_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
        assertThat(finished.estimatedCostMicros()).as("돌려준 실행에도 같은 금액이 있다").isEqualTo(FIRST_MICROS + SECOND_MICROS);
        assertThat(finished.costBasis()).isEqualTo(CostBasis.COMPLETE_CALLS);

        assertThat(call(run, TURN, 1, FIRST)).isFalse();
        assertThat(end(run, TURN, 2)).isFalse();
        assertSettled(run, CostBasis.COMPLETE_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
    }


    @Test
    @DisplayName("가격 구간은 호출마다의 입력으로 고른다")
    void choosesPriceTierPerCall() {
        AgentExecution run = start();
        TokenUsage half = new TokenUsage(200_000L, 0L, 0L, null);
        call(run, TURN, 1, half);
        call(run, TURN, 2, half);
        end(run, TURN, 2);
        complete(run, new TokenUsage(400_000L, null, 0L, 400_000L));

        // 200000 × 5 씩 두 번이다. 합친 입력으로 구간을 고르면 두 배가 된다
        assertSettled(run, CostBasis.COMPLETE_CALLS, 2_000_000L, 400_000L, 0L, 0L);
    }


    @Test
    @DisplayName("답이 끝난 직후 왕복이 아직 다 오지 않았으면 캐시 할인 전 금액을 적지 않고, 다 오면 최종 금액이 된다")
    void neverShowsAmountBeforeCacheDiscountWhileCallsAreOnTheWay() {
        AgentExecution run = start();
        call(run, TURN, 1, FIRST);
        AgentExecution finished = complete(run, TOTAL);
        assertSettled(run, CostBasis.AWAITING_CALLS, FIRST_MICROS, 3_000L, null, 150L);
        assertThat(finished.estimatedCostMicros()).as("돌려준 실행에도 부풀린 금액이 없다").isEqualTo(FIRST_MICROS);

        call(run, TURN, 2, SECOND);
        assertSettled(run, CostBasis.COMPLETE_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
        end(run, TURN, 2);
        assertSettled(run, CostBasis.COMPLETE_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
    }


    @Test
    @DisplayName("왕복이 하나도 오지 않은 채 끝나면 금액을 비워 두고, 올 때마다 받은 만큼만 더한다")
    void addsOnlyReceivedCallsWhileWaiting() {
        AgentExecution run = start();
        complete(run, TOTAL);
        assertSettled(run, CostBasis.AWAITING_CALLS, null, 3_000L, null, 150L);

        call(run, TURN, 2, SECOND);
        end(run, TURN, 2);
        assertSettled(run, CostBasis.AWAITING_CALLS, SECOND_MICROS, 3_000L, null, 150L);

        call(run, TURN, 1, FIRST);
        assertSettled(run, CostBasis.COMPLETE_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
    }


    @Test
    @DisplayName("왕복이 끝내 오지 않은 실행은 성공, 실패, 중지 모두 기다린 뒤 전체 사용량으로 확정하고, 그 뒤에 와도 고친다")
    void closesWithTotalWhenCallsNeverArrive() {
        AgentExecution done = start();
        complete(done, TOTAL);
        AgentExecution failed = start();
        recorder.fail(failed, agent(), result("failed", TOTAL), choice(), "HERMES_FAILED");
        AgentExecution stopped = start();
        recorder.cancel(stopped, agent(), result("cancelled", TOTAL), choice());
        List<AgentExecution> runs = List.of(done, failed, stopped);

        waiting.run(stored(done).finishedAt().plusSeconds(30));
        runs.forEach(run -> assertSettled(run, CostBasis.AWAITING_CALLS, null, 3_000L, null, 150L));

        waiting.run(stored(stopped).finishedAt().plusSeconds(61));
        runs.forEach(run -> assertSettled(run, CostBasis.TOTAL_USAGE, TOTAL_MICROS, 3_000L, null, 150L));
        assertThat(runs).extracting(run -> stored(run).status())
            .containsExactly(ExecutionStatus.SUCCEEDED, ExecutionStatus.FAILED, ExecutionStatus.CANCELLED);

        // 확정한 뒤에 온 일부 왕복이 확정한 금액을 다시 확정 전으로 돌리지 않는다
        call(done, TURN, 1, FIRST);
        assertSettled(done, CostBasis.TOTAL_USAGE, TOTAL_MICROS, 3_000L, null, 150L);
        call(done, TURN, 2, SECOND);
        assertSettled(done, CostBasis.COMPLETE_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
    }


    @Test
    @DisplayName("왕복 하나를 끝내 잃은 실행은 받은 왕복을 캐시 가격으로 세고 모자란 토큰만 정가로 세며, 확정한 뒤에 온 왕복도 바로 반영한다")
    void chargesOnlyLostCallAtListPrice() {
        TokenUsage total = new TokenUsage(5_000L, null, 200L, 5_200L);
        AgentExecution run = start();
        call(run, TURN, 2, SECOND);
        complete(run, total);
        assertSettled(run, CostBasis.AWAITING_CALLS, SECOND_MICROS, 5_000L, null, 200L);

        waiting.run(stored(run).finishedAt().plusSeconds(61));
        // 모자란 입력 3000, 출력 150 만 정가다. 전체를 정가로 세면 31,000 이다
        assertSettled(run, CostBasis.TOTAL_USAGE, SECOND_MICROS + 19_500L, 5_000L, null, 200L);

        // 근거와 토큰이 그대로여도 새 왕복의 캐시 할인이 금액에 들어간다
        call(run, TURN, 3, SECOND);
        assertSettled(run, CostBasis.TOTAL_USAGE, 2 * SECOND_MICROS + 8_000L, 5_000L, null, 200L);
        call(run, TURN, 1, FIRST);
        assertSettled(run, CostBasis.COMPLETE_CALLS, 2 * SECOND_MICROS + FIRST_MICROS, 5_000L, 3_600L, 200L);
    }


    @Test
    @DisplayName("서버가 오래 내려가 있던 동안 확정하지 못한 실행도 다시 뜨면 확정한다")
    void closesRunsLeftWaitingBeforeRestart() {
        AgentExecution run = start();
        complete(run, TOTAL);
        jdbc.update("UPDATE agent_execution SET finished_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minus(Duration.ofDays(30))), run.id());

        new WaitingCostCloser(executions, settlement, transactions, Clock.systemUTC()).run(Instant.now());

        assertSettled(run, CostBasis.TOTAL_USAGE, TOTAL_MICROS, 3_000L, null, 150L);
    }


    @Test
    @DisplayName("session 이 없어 왕복이 붙지 않거나 캐시 양을 이미 아는 실행은 기다리지 않고 바로 확정한다")
    void settlesAtOnceWhenNoCallCanImproveIt() {
        AgentExecution detached = startWithoutSession();
        complete(detached, TOTAL);
        assertSettled(detached, CostBasis.TOTAL_USAGE, TOTAL_MICROS, 3_000L, null, 150L);

        AgentExecution known = start();
        complete(known, new TokenUsage(3_000L, 1_800L, 150L, 3_150L));
        assertSettled(known, CostBasis.TOTAL_USAGE, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
    }


    @Test
    @DisplayName("턴이 둘인 실행에서 한 턴의 기록이 모두 빠지면 남은 턴이 완전해도 기다린 뒤 전체 사용량으로 센다")
    void keepsTotalWhenWholeTurnIsMissing() {
        AgentExecution run = start();
        call(run, TURN, 1, FIRST);
        end(run, TURN, 1);
        complete(run, TOTAL);
        assertSettled(run, CostBasis.AWAITING_CALLS, FIRST_MICROS, 3_000L, null, 150L);

        waiting.run(stored(run).finishedAt().plusSeconds(61));
        assertSettled(run, CostBasis.TOTAL_USAGE, TOTAL_MICROS, 3_000L, null, 150L);
    }


    @Test
    @DisplayName("다시 물은 run 이 사용량 없이 실패해 첫 턴만으로 확정한 금액도, 다시 물은 턴의 호출이 늦게 오면 받은 호출 전부로 다시 센다")
    void recountsClosedAmountWhenUnseenCallArrives() {
        AgentExecution run = start();
        call(run, TURN, 1, FIRST);
        end(run, TURN, 1);
        // 전체 사용량에는 첫 run 의 것만 남는다
        recorder.fail(run, agent(), result("failed", new TokenUsage(1_000L, null, 100L, 1_100L)), choice(), "HERMES_TIMEOUT");
        assertSettled(run, CostBasis.COMPLETE_CALLS, FIRST_MICROS, 1_000L, 0L, 100L);

        assertThat(call(run, NEXT_TURN, 1, SECOND)).isTrue();
        assertSettled(run, CostBasis.COMPLETE_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
        assertThat(call(run, NEXT_TURN, 1, SECOND)).as("같은 호출이 두 번 왔다").isFalse();
        assertSettled(run, CostBasis.COMPLETE_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
    }


    @Test
    @DisplayName("다시 물은 run 이 끊겨 둘째 턴의 종료 표식이 없어도, 종료 전에 받은 둘째 턴의 호출을 더하고 뒤에 온 호출도 더한다")
    void countsUnfinishedSecondTurnReceivedBeforeFailure() {
        AgentExecution run = start();
        call(run, TURN, 1, FIRST);
        end(run, TURN, 1);
        call(run, NEXT_TURN, 1, SECOND);
        // 전체 사용량에는 첫 run 의 것만 남는다
        recorder.fail(run, agent(), result("failed", new TokenUsage(1_000L, null, 100L, 1_100L)), choice(), "HERMES_TIMEOUT");
        assertSettled(run, CostBasis.PARTIAL_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);

        call(run, NEXT_TURN, 2, FIRST);
        assertSettled(run, CostBasis.PARTIAL_CALLS, 2 * FIRST_MICROS + SECOND_MICROS, 4_000L, 1_800L, 250L);
    }


    @Test
    @DisplayName("모델을 두 번 부른 뒤 중지한 실행은 받은 호출의 합으로 금액과 토큰을 채우고, 뒤에 온 호출을 더한다")
    void countsReceivedCallsOfCancelledRun() {
        AgentExecution run = start();
        bothCalls(run);
        recorder.cancel(run, agent(), result("cancelled", null), choice());
        // 전체 사용량이 없으면 완전해 보여도 닫지 않는다
        assertSettled(run, CostBasis.PARTIAL_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);

        call(run, NEXT_TURN, 1, FIRST);
        assertSettled(run, CostBasis.PARTIAL_CALLS, 2 * FIRST_MICROS + SECOND_MICROS, 4_000L, 1_800L, 250L);
    }


    @Test
    @DisplayName("답과 함께 적는 완료와 중지도 같은 정산을 거치고, 함께 적는 일은 정산한 금액을 본다")
    void settlesWhenFinishedTogetherWithAnswer() {
        AgentExecution done = start();
        bothCalls(done);
        Long seen = recorder.completeWith(
            done, agent(), result("completed", TOTAL), choice(), AgentExecution::estimatedCostMicros);
        assertThat(seen).isEqualTo(FIRST_MICROS + SECOND_MICROS);
        assertSettled(done, CostBasis.COMPLETE_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);

        AgentExecution stopped = start();
        call(stopped, TURN, 1, FIRST);
        recorder.cancelWith(stopped, agent(), null, choice(), AgentExecution::id);
        assertSettled(stopped, CostBasis.PARTIAL_CALLS, FIRST_MICROS, 1_000L, 0L, 100L);
        assertThat(stored(stopped).status()).isEqualTo(ExecutionStatus.CANCELLED);
    }


    @Test
    @DisplayName("왕복이 모두 종료 뒤에 도착한 중지 실행도 금액이 채워진다")
    void fillsAmountOfCancelledRunFromLateCalls() {
        AgentExecution run = start();
        recorder.cancel(run, agent(), result("cancelled", null), choice());
        assertSettled(run, CostBasis.NO_USAGE, null, null, null, null);

        bothCalls(run);
        assertSettled(run, CostBasis.PARTIAL_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
        assertThat(stored(run).status()).isEqualTo(ExecutionStatus.CANCELLED);
    }


    @Test
    @DisplayName("결과를 받지 못하고 실패한 실행도 실행 줄의 모델로 받은 호출을 센다")
    void countsCallsOfFailedRunWithoutResult() {
        AgentExecution run = start();
        call(run, TURN, 1, FIRST);
        recorder.fail(run, "HERMES_TIMEOUT");
        assertSettled(run, CostBasis.PARTIAL_CALLS, FIRST_MICROS, 1_000L, 0L, 100L);

        call(run, TURN, 2, SECOND);
        assertSettled(run, CostBasis.PARTIAL_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
        assertThat(stored(run).status()).isEqualTo(ExecutionStatus.FAILED);
    }


    @Test
    @DisplayName("늦은 왕복이 금액을 고친 뒤에 먼저 읽어 둔 실행을 저장해도 고친 금액이 남는다")
    void staleEntitySaveDoesNotOverwriteSettlement() {
        AgentExecution run = start();
        AgentExecution stale = complete(run, TOTAL);
        bothCalls(run);

        assertThat(stale.estimatedCostMicros()).as("읽어 둔 값은 옛 금액이다").isNull();
        executions.save(stale);

        assertSettled(run, CostBasis.COMPLETE_CALLS, FIRST_MICROS + SECOND_MICROS, 3_000L, 1_800L, 150L);
    }


    @Test
    @DisplayName("일부 왕복으로 센 실행을 결과 없이 한 번 더 끝내도 그 합을 전체 사용량으로 여기지 않는다")
    void partialSumIsNeverTreatedAsTotal() {
        AgentExecution run = start();
        call(run, TURN, 1, FIRST);
        end(run, TURN, 1);
        AgentExecution failed = recorder.fail(run, "HERMES_TIMEOUT");
        recorder.cancel(failed);

        assertSettled(run, CostBasis.PARTIAL_CALLS, FIRST_MICROS, 1_000L, 0L, 100L);
    }


    @Test
    @DisplayName("하위 에이전트 session 의 왕복은 종료 앞뒤 어느 때 와도 부모 금액에 들어가지 않는다")
    void ignoresChildSessionCalls() {
        AgentExecution run = start();
        traces.receive(run.id(), facts("child-session", TURN, 1, SECOND), true);
        recorder.cancel(run, agent(), result("cancelled", null), choice());
        traces.receive(run.id(), facts("child-session", TURN, 2, SECOND), true);
        assertSettled(run, CostBasis.NO_USAGE, null, null, null, null);

        call(run, NEXT_TURN, 1, FIRST);
        assertSettled(run, CostBasis.PARTIAL_CALLS, FIRST_MICROS, 1_000L, 0L, 100L);
    }


    @Test
    @DisplayName("도는 실행의 왕복은 끝날 때까지 세지 않고, 정산 근거 없이 끝난 옛 실행은 왕복이 와도 그대로 둔다")
    void leavesRunningAndOldRowsAlone() {
        AgentExecution run = start();
        call(run, TURN, 1, FIRST);
        assertSettled(run, null, null, null, null, null);

        Instant now = Instant.now();
        AgentExecution old = executions.save(AgentExecution.builder().userId(USER_ID).conversationId(conversation.id())
            .profileName("dad").provider(PROVIDER).model(MODEL).costMode(CostMode.API).status(ExecutionStatus.SUCCEEDED)
            .tokens(3_000L, null, 150L, 3_150L).cost(new ExecutionCost(1L, 1L, "USD", "옛 가격표"))
            .timing(now.minusSeconds(5), now).build());
        bothCalls(old);
        recorder.cancel(old);

        assertSettled(old, null, 1L, 3_000L, null, 150L);
        assertThat(stored(old).pricingVersion()).isEqualTo("옛 가격표");
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("종료가 먼저 줄을 잠그면 왕복은 기다렸다가 종료를 보고 금액을 채운다")
    void lateCallWaitsForFinishAndSettles() throws Exception {
        AgentExecution run = start();

        inOrder(
            () -> recorder.cancel(run, agent(), result("cancelled", null), choice()),
            () -> call(run, TURN, 1, FIRST));

        assertSettled(run, CostBasis.PARTIAL_CALLS, FIRST_MICROS, 1_000L, 0L, 100L);
        assertThat(stored(run).status()).isEqualTo(ExecutionStatus.CANCELLED);
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("왕복이 먼저 줄을 잠그면 종료는 기다렸다가 그 왕복을 보고 금액을 센다")
    void finishWaitsForCallAndCountsIt() throws Exception {
        AgentExecution run = start();

        inOrder(
            () -> call(run, TURN, 1, FIRST),
            () -> recorder.cancel(run, agent(), result("cancelled", null), choice()));

        assertSettled(run, CostBasis.PARTIAL_CALLS, FIRST_MICROS, 1_000L, 0L, 100L);
        assertThat(stored(run).status()).isEqualTo(ExecutionStatus.CANCELLED);
    }


    /** 첫 일이 줄을 잠근 채 커밋하지 않은 동안 둘째 일을 시작해, 둘째가 기다리는 것을 확인하고 풀어 준다. */
    private void inOrder(Runnable first, Runnable second) throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holding = pool.submit(() -> transactions.executeWithoutResult(status -> {
                first.run();
                locked.countDown();
                awaitRelease(release);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).as("첫 일이 줄을 잠갔다").isTrue();
            Future<?> waiting = pool.submit(second);
            assertThatThrownBy(() -> waiting.get(500, TimeUnit.MILLISECONDS))
                .as("둘째 일은 잠금을 기다린다")
                .isInstanceOf(TimeoutException.class);
            release.countDown();
            holding.get(10, TimeUnit.SECONDS);
            waiting.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }


    private static void awaitRelease(CountDownLatch release) {
        try {
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    private void assertSettled(AgentExecution run, CostBasis basis, Long micros, Long input, Long cached, Long output) {
        assertThat(stored(run)).satisfies(row -> {
            assertThat(row.costBasis()).isEqualTo(basis);
            assertThat(row.estimatedCostMicros()).isEqualTo(micros);
            assertThat(row.actualCostMicros()).isEqualTo(micros);
            assertThat(row.inputTokens()).isEqualTo(input);
            assertThat(row.cachedInputTokens()).isEqualTo(cached);
            assertThat(row.outputTokens()).isEqualTo(output);
            assertThat(row.totalTokens()).isEqualTo(input == null ? null : Long.valueOf(input + output));
            assertThat(row.pricingVersion() == null).isEqualTo(micros == null);
        });
    }


    private AgentExecution stored(AgentExecution run) {
        return executions.findById(run.id()).orElseThrow();
    }


    private AgentExecution start() {
        CurrentUser user = new CurrentUser(USER_ID, "dad@example.com", "dad", 1L, UserRole.ADMIN);
        AgentExecution run = recorder.start(user, conversation.executionConversation(), agent(), null, null,
            new ExecutionContextSnapshot(0L, null, null, 0), choice(), null, ROOT);
        return run;
    }


    /** 대화방 요약이나 추천 질문처럼 session 이 없어 왕복이 붙지 않는 실행이다. */
    private AgentExecution startWithoutSession() {
        CurrentUser user = new CurrentUser(USER_ID, "dad@example.com", "dad", 1L, UserRole.ADMIN);
        AgentExecution run = recorder.start(user, null, agent(), null, null,
            new ExecutionContextSnapshot(0L, null, null, 0), choice(), null, null);
        return run;
    }


    private AgentExecution complete(AgentExecution run, TokenUsage usage) {
        return recorder.complete(run, agent(), result("completed", usage), choice());
    }


    private void bothCalls(AgentExecution run) {
        call(run, TURN, 1, FIRST);
        call(run, TURN, 2, SECOND);
        end(run, TURN, 2);
    }


    private boolean call(AgentExecution run, String turn, int sequence, TokenUsage usage) {
        return traces.receive(run.id(), facts(ROOT, turn, sequence, usage), false);
    }


    private boolean end(AgentExecution run, String turn, int expected) {
        return traces.receive(
            run.id(), new ModelTraceFacts(ROOT, turn, null, true, null, expected, null, null, null, null, ModelCallExtras.UNKNOWN, Instant.now()), false);
    }


    private static ModelTraceFacts facts(String session, String turn, int sequence, TokenUsage usage) {
        String request = turn.substring(0, 63) + sequence;
        return new ModelTraceFacts(session, turn, request, false, sequence, null, 1_000L,
            usage.inputTokens(), usage.outputTokens(), usage.cachedInputTokens(), ModelCallExtras.UNKNOWN, Instant.now());
    }


    private static RunResult result(String status, TokenUsage usage) {
        return TestAgentRuntimes.result(new HermesRunResult(
            "run-1", ROOT, status, "답", MODEL, PROVIDER, null, usage, new SessionRuntime(MODEL, PROVIDER)));
    }


    private static ModelChoice choice() {
        return new ModelChoice(PROVIDER, MODEL, null);
    }


    private static Agent agent() {
        return Agent.of(
            "dad", "Dad", "dad", "http://127.0.0.1:1/p/dad",
            CostMode.API, CredentialScope.SHARED_HOUSEHOLD, USER_ID);
    }
}
