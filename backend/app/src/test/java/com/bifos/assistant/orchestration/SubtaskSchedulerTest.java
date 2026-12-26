package com.bifos.assistant.orchestration;

import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.FAILED;
import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.RUNNING;
import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.SKIPPED;
import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.STOPPED;
import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.SUCCEEDED;
import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.WAITING;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.TurnSlot;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 사용자마다 하위 작업 4자리 안에서 차례 대기 줄을 시작하고, 넷이 돌아도 대화 한 자리가 남는지 본다(multi-task-card 스펙 REQ3).
 *
 * <p>사용자 한도는 운영 값 5다. 루트당 위임 한도는 2로 낮춰, 같은 루트의 하위 작업 셋이 돌 때 손자가 그 한도에 걸리지 않는지 본다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-concurrent-children=2"})
class SubtaskSchedulerTest extends SubtaskTestSupport {

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    UserExecutionLimiter limiter;

    @Autowired
    JdbcTemplate jdbc;

    private ExecutorService pool;


    @BeforeEach
    void openPool() {
        pool = Executors.newVirtualThreadPerTaskExecutor();
    }


    @AfterEach
    void closePool() {
        gates.values().forEach(latch -> latch.countDown());
        pool.close();
    }


    @Test
    @DisplayName("일 둘에 하위 작업 여섯을 맡기면 넷이 돌고 둘은 기다리며, 하나가 끝나면 먼저 맡긴 대기 줄이 시작하고 그동안 사람 turn 은 받아들여진다")
    void runsFourAndStartsEarliestWaitingWhenOneEnds() {
        AgentExecution origin = originTurn();
        Long first = create(origin, step(held("[A1]")), step(held("[A2]")), step(held("[A3]")), step(held("[A4]")));
        Long second = create(origin, step(held("[B1]")), step(held("[B2]")));

        eventually(() -> submitted("[A1]") && submitted("[A2]") && submitted("[A3]") && submitted("[A4]"), "첫 일의 넷이 제출된다");
        assertThat(statuses(first)).containsOnly(RUNNING);
        assertThat(statuses(second)).containsExactly(WAITING, WAITING);
        assertThat(submitted("[B1]")).isFalse();

        ChatTurn person = chat.send(dad, null, "넷이 도는 동안 묻는다", "subtask-chief");
        assertThat(person.assistantText()).as("넷이 도는 동안의 사람 turn").isEqualTo("다른 답");

        release("[A1]");
        eventually(() -> submitted("[B1]"), "먼저 맡긴 대기 줄이 시작한다");
        assertThat(row(first, 0).status()).isEqualTo(SUCCEEDED);
        assertThat(statuses(second)).containsExactly(RUNNING, WAITING);
    }


    @Test
    @DisplayName("하위 작업 셋과 그 손자 하나가 돌면 넷째는 기다리고 사람 turn 은 받아들여지며, 손자가 끝나야 그 하위 작업이 끝나고 넷째가 시작한다")
    void grandchildTakesSubtaskSlotAndDelaysItsParent() throws Exception {
        AgentExecution origin = originTurn();
        Long work = create(origin, step(held("[C1]")), step(held("[C2]")), step(held("[C3]")));
        eventually(() -> submitted("[C1]") && submitted("[C2]") && submitted("[C3]"), "셋이 제출된다");
        AgentExecution firstRun = executions.findById(row(work, 0).currentExecutionId()).orElseThrow();

        held("[손자]");
        Future<DelegationResult> grandchild = pool.submit(() -> delegate(firstRun, "[손자] 를 한다"));
        eventually(() -> submitted("[손자]"), "손자가 루트당 한도에 걸리지 않고 제출된다");

        Long later = create(origin, step(held("[C4]")));
        assertThat(statuses(later)).as("하위 작업 셋과 손자가 4자리를 채웠다").containsExactly(WAITING);
        ChatTurn person = chat.send(dad, null, "손자가 도는 동안 묻는다", "subtask-chief");
        assertThat(person.assistantText()).isEqualTo("다른 답");

        release("[C1]");
        eventually(() -> executions.findById(firstRun.id()).orElseThrow().status() == ExecutionStatus.SUCCEEDED, "첫 실행이 끝난다");
        assertThat(row(work, 0).status()).as("손자가 도는 동안의 첫 하위 작업").isEqualTo(RUNNING);

        release("[손자]");
        assertThat(grandchild.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS).accepted()).isTrue();
        eventually(() -> row(work, 0).status() == SUCCEEDED, "손자가 끝나면 첫 하위 작업이 끝난다");
        eventually(() -> submitted("[C4]"), "자리가 비어 넷째가 시작한다");
    }


    @Test
    @DisplayName("하위 작업 넷이 돌 때 손자는 BUSY 로 거절되고 사람 turn 은 받아들여진다")
    void grandchildIsBusyWhenFourRun() {
        AgentExecution origin = originTurn();
        Long work = create(origin, step(held("[D1]")), step(held("[D2]")), step(held("[D3]")), step(held("[D4]")));
        eventually(() -> submitted("[D1]") && submitted("[D2]") && submitted("[D3]") && submitted("[D4]"), "넷이 제출된다");
        AgentExecution firstRun = executions.findById(row(work, 0).currentExecutionId()).orElseThrow();

        DelegationResult grandchild = delegate(firstRun, "[손자-거절] 를 한다");

        assertThat(grandchild.failure()).isEqualTo(DelegationResult.Failure.BUSY);
        assertThat(chat.send(dad, null, "넷이 도는 동안 묻는다", "subtask-chief").assistantText()).isEqualTo("다른 답");
    }


    @Test
    @DisplayName("사용자 한도에 닿으면 실패가 아니라 다시 줄 서고, 스스로 다시 시작하지 않다가 훑기에 시작한다")
    void requeuesOnUserBusyAndStartsOnSweep() {
        AgentExecution origin = originTurn();
        List<TurnSlot> slots = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            slots.add(limiter.acquireTurn(dad.id()));
        }
        Long work = create(origin, step("[E1]"));

        eventually(() -> row(work, 0).resumedAt() != null, "다시 줄 선다");
        assertThat(statuses(work)).containsExactly(WAITING);
        slots.forEach(TurnSlot::release);
        assertThat(statuses(work)).as("훑기 전").containsExactly(WAITING);

        scheduler.sweepOnce();
        eventually(() -> row(work, 0).status() == SUCCEEDED, "훑기 뒤 시작해 끝난다");
    }


    @Test
    @DisplayName("Hermes 가 바쁘다고 답하면 실패가 아니라 다시 줄 서고 훑기에 다시 시작한다")
    void requeuesOnHermesBusy() {
        AgentExecution origin = originTurn();
        stub().willFail(new ApiException(ErrorCode.HERMES_BUSY, "busy"));
        Long work = create(origin, step("[F1]"));

        eventually(() -> row(work, 0).resumedAt() != null, "다시 줄 선다");
        assertThat(statuses(work)).containsExactly(WAITING);
        assertThat(executions.findById(row(work, 0).currentExecutionId()).orElseThrow().errorCode()).isEqualTo("HERMES_BUSY");

        stub().reset();
        answerByMarks();
        scheduler.sweepOnce();
        eventually(() -> row(work, 0).status() == SUCCEEDED, "훑기 뒤 다시 시작해 끝난다");
    }


    @Test
    @DisplayName("앞 줄이 실패하면 4자리가 차 있어도 뒤 줄이 바로 SKIPPED 가 되고 일이 마무리된다")
    void skipsDependentsAndFinishesEvenWhenSlotsAreFull() {
        AgentExecution origin = originTurn();
        String failed = held("[G1]");
        failing.add(failed);
        Long work = create(origin, step(failed), step("[G2]", 0));
        create(origin, step(held("[H1]")), step(held("[H2]")), step(held("[H3]")));
        eventually(() -> submitted("[H1]") && submitted("[H2]") && submitted("[H3]"), "다른 일이 나머지 자리를 채운다");

        release(failed);

        eventually(() -> row(work, 0).workFinishedAt() != null, "일이 마무리된다");
        assertThat(statuses(work)).containsExactly(FAILED, SKIPPED);
        assertThat(submitted("[G2]")).isFalse();
    }


    @Test
    @DisplayName("하위 작업의 실행을 멈추면 그 줄과 뒤 줄이 STOPPED 가 되고 일이 마무리된다")
    void stopsDependentsWhenRunIsCancelled() throws Exception {
        AgentExecution origin = originTurn();
        // 제출은 끝내고 결과 기다리기에서 붙잡는다. 그래야 run 번호가 붙어 중지가 Hermes 에 간 것을 볼 수 있다.
        String hold = held("[결과 기다림]");
        stub().beforeAwait(() -> await(gates.get(hold)));
        Long work = create(origin, step("[S1]"), step("[S2]", 0));
        eventually(() -> submitted("[S1]") && row(work, 0).currentExecutionId() != null, "첫 줄이 제출된다");
        Long runId = row(work, 0).currentExecutionId();

        Future<?> stopping = pool.submit(() -> delegations.stopSubtree(runId));
        eventually(() -> !stub().stopped().isEmpty(), "중지가 Hermes 에 간다");
        release(hold);

        eventually(() -> row(work, 0).workFinishedAt() != null, "일이 마무리된다");
        assertThat(statuses(work)).containsExactly(STOPPED, STOPPED);
        stopping.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS);
    }


    @Test
    @DisplayName("대화가 지워졌으면 차례가 와도 시작하지 않고 STOPPED 로 둔다")
    void stopsWhenConversationWasDeleted() {
        AgentExecution origin = originTurn();
        Long holders = create(origin, step(held("[K1]")), step(held("[K2]")), step(held("[K3]")), step(held("[K4]")));
        eventually(() -> submitted("[K4]"), "넷이 자리를 채운다");
        AgentExecution otherOrigin = originTurn();
        Long work = create(otherOrigin, step("[K5]"));
        assertThat(statuses(work)).containsExactly(WAITING);
        jdbc.update("update conversation set deleted_at = current_timestamp where id = ?", otherOrigin.conversationId());

        release("[K1]");

        eventually(() -> row(work, 0).status() == STOPPED, "지운 대화의 줄은 그만둠이 된다");
        assertThat(submitted("[K5]")).isFalse();
        assertThat(row(work, 0).workFinishedAt()).isNotNull();
        assertThat(row(holders, 0).status()).isEqualTo(SUCCEEDED);
    }


    @Test
    @DisplayName("시작하고 실행 줄이 생기지 않은 채 오래된 줄은 훑기가 다시 줄 세워 시작한다")
    void sweepRequeuesStaleRunningWithoutExecution() {
        AgentExecution origin = originTurn();
        List<TurnSlot> slots = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            slots.add(limiter.acquireTurn(dad.id()));
        }
        Long work = create(origin, step("[R1]"));
        eventually(() -> row(work, 0).resumedAt() != null, "사용자 한도로 다시 줄 선다");
        slots.forEach(TurnSlot::release);
        // 시작한 뒤 실행 줄을 만들기 전에 서버가 내려간 줄을 흉내 낸다.
        jdbc.update("update delegated_subtask set status = 'RUNNING', updated_at = ? where id = ?",
            Timestamp.from(Instant.parse("2020-01-01T00:00:00Z")), row(work, 0).id());

        scheduler.sweepOnce();

        eventually(() -> row(work, 0).status() == SUCCEEDED, "훑기가 되살려 끝낸다");
        assertThat(submitted("[R1]")).isTrue();
    }


    @Test
    @DisplayName("실행이 끝났는데 사건을 놓쳐 RUNNING 으로 남은 줄은 기동 직후 훑기가 그 실행의 끝으로 옮기고 일을 마무리한다")
    void sweepSettlesRunningWhoseEndWasMissed() {
        AgentExecution origin = originTurn();
        Long work = create(origin, step("[M1]"));
        eventually(() -> row(work, 0).workFinishedAt() != null, "한 번 끝난다");
        AgentExecution run = executions.findById(row(work, 0).currentExecutionId()).orElseThrow();
        // 서버가 다시 떠 실행 끝 사건을 받지 못한 줄을 흉내 낸다.
        jdbc.update("update delegated_subtask set status = 'RUNNING', result_execution_id = null, ended_at = null,"
            + " work_finished_at = null, updated_at = ? where id = ?", Timestamp.from(run.startedAt()), row(work, 0).id());

        scheduler.sweepOnce();

        assertThat(row(work, 0).status()).isEqualTo(SUCCEEDED);
        assertThat(row(work, 0).resultExecutionId()).isEqualTo(run.id());
        assertThat(row(work, 0).workFinishedAt()).isNotNull();
    }


    private DelegationResult delegate(AgentExecution origin, String task) {
        String session = "fos-" + UUID.randomUUID();
        DelegationKey key = DelegationKey.of(origin.profileName(), session, session, "call_" + UUID.randomUUID());
        return delegations.delegate(dad, origin, key, WORKER, task, null);
    }
}
