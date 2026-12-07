package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineView;
import com.bifos.assistant.orchestration.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.bifos.assistant.orchestration.application.AgentDelegationService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 하위 작업 줄과 일의 그만두기를 본다(docs/features/agent/multi-task-card/design.md 의 「그만두기」, 스펙 REQ7). 넘기기와 승인 줄은 판정 경로가 남기는
 * 모양으로 넣는다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5"})
class SubtaskStopTest extends SubtaskTestSupport {

    @Autowired
    HandoffButtons buttons;

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    DelegatedTaskCards cards;


    @Test
    @DisplayName("줄 그만두기는 그 줄과 뒤 줄만 그만두고 넘기기와 승인을 정리하며, 다른 줄은 끝까지 돌고 일이 마무리된다")
    void stopsLineAndDependents() {
        AgentExecution origin = originTurn();
        String first = held("앞줄");
        String other = held("옆줄");
        Long workId = create(origin, step(first), step("뒷줄", 0), step(other));
        eventually(() -> row(workId, 0).currentExecutionId() != null && row(workId, 2).currentExecutionId() != null, "앞줄과 옆줄이 돈다");
        DelegatedSubtask running = row(workId, 0);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        UUID pending = insertAction(running.currentExecutionId(), origin.conversationId(), "PENDING", null, null, null);
        UUID waiting = insertAction(running.currentExecutionId(), origin.conversationId(), "WAITING", "LOGIN", Instant.now(), "DONE");
        jdbc.update("UPDATE connector_action SET waiting_since = ?, resume_step = 'product' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(waiting));

        assertThat(scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, running.id())).isEqualTo(SubtaskStopResult.STOPPED);

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.STOPPED, SubtaskStatus.STOPPED, SubtaskStatus.RUNNING);
        // 대역 Hermes 는 문이 열려야 답한다. 중지 표시가 켜졌으므로 끝나면 CANCELLED 로 적힌다
        release(first);
        eventually(() -> executions.findById(running.currentExecutionId()).orElseThrow().status() == ExecutionStatus.CANCELLED,
            "그만둔 줄의 실행이 멈춘다");
        assertThat(action(handoff)).containsEntry("HANDOFF_OUTCOME", "STOPPED");
        assertThat(action(pending)).containsEntry("STATUS", "REJECTED").containsEntry("ERROR_CODE", "task_stopped");
        assertThat(action(waiting).get("STATUS")).isEqualTo("FAILED");
        assertThat(row(workId, 0).workStoppedAt()).isNull();

        release(other);
        eventually(() -> row(workId, 2).status() == SubtaskStatus.SUCCEEDED, "옆줄은 끝까지 돈다");
        eventually(() -> row(workId, 0).workFinishedAt() != null, "모든 줄이 끝나 일이 마무리된다");
    }


    @Test
    @DisplayName("앞줄이 먼저 끝났으면 그 줄은 건너뛰고 뒤 줄만 그만둔다")
    void skipsLineThatAlreadyEnded() {
        AgentExecution origin = originTurn();
        String later = held("뒤에돎");
        Long workId = create(origin, step("먼저끝남"), step(later, 0));
        eventually(() -> row(workId, 1).currentExecutionId() != null, "뒤 줄이 돈다");

        assertThat(scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, row(workId, 0).id())).isEqualTo(SubtaskStopResult.STOPPED);

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.SUCCEEDED, SubtaskStatus.STOPPED);
    }


    @Test
    @DisplayName("일 그만두기는 남은 줄을 모두 그만두고 그만둔 시각과 마무리 시각을 적는다. 다시 부르면 이미 끝났다는 답이다")
    void stopsWholeWork() {
        AgentExecution origin = originTurn();
        String first = held("일첫째");
        Long workId = create(origin, step(first), step("일둘째", 0));
        eventually(() -> row(workId, 0).currentExecutionId() != null, "첫째가 돈다");

        assertThat(scheduler.stopWork(dad.id(), origin.conversationId(), workId)).isEqualTo(SubtaskStopResult.STOPPED);

        assertThat(statuses(workId)).containsOnly(SubtaskStatus.STOPPED);
        assertThat(row(workId, 0).workStoppedAt()).isNotNull();
        assertThat(row(workId, 1).workFinishedAt()).isNotNull();
        assertThat(scheduler.stopWork(dad.id(), origin.conversationId(), workId)).isEqualTo(SubtaskStopResult.ALREADY_ENDED);
    }


    @Test
    @DisplayName("승인한 실행이 도는 줄은 바꾸지 않는다")
    void keepsWhenApprovedRunIsExecuting() {
        AgentExecution origin = originTurn();
        String first = held("승인실행중");
        Long workId = create(origin, step(first));
        DelegatedSubtask running = runningRow(workId);
        insertAction(running.currentExecutionId(), origin.conversationId(), "EXECUTING", null, null, null);

        assertThat(scheduler.stopWork(dad.id(), origin.conversationId(), workId)).isEqualTo(SubtaskStopResult.APPROVED_RUNNING);

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.RUNNING);
        assertThat(row(workId, 0).workStoppedAt()).isNull();
        jdbc.update("UPDATE connector_action SET status = 'SUCCEEDED', executed_at = ?", Timestamp.from(Instant.now()));
    }


    @Test
    @DisplayName("그만두기는 승인과 같은 사용자 행 잠금을 기다려, 그 사이 승인된 결제가 있으면 바꾸지 않고 승인 실행 중이라고 답한다")
    void stopWaitsForApprovalLockAndSeesExecuting() throws Exception {
        AgentExecution origin = originTurn();
        String first = held("잠금경합");
        Long workId = create(origin, step(first));
        DelegatedSubtask running = runningRow(workId);
        UUID approval = insertAction(running.currentExecutionId(), origin.conversationId(), "PENDING", null, null, null);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch approve = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // 승인 경로처럼 사용자 행을 먼저 잠그고 PENDING 을 EXECUTING 으로 바꾼다
            Future<?> approving = pool.submit(() -> transactions.executeWithoutResult(status -> {
                users.findByIdForUpdate(dad.id()).orElseThrow();
                locked.countDown();
                await(approve);
                jdbc.update("UPDATE connector_action SET status = 'EXECUTING', decided_at = ? WHERE public_id = ?",
                    Timestamp.from(Instant.now()), bytes(approval));
            }));
            await(locked);
            Future<SubtaskStopResult> stopping = pool.submit(() -> scheduler.stopWork(dad.id(), origin.conversationId(), workId));
            Thread.sleep(300);
            assertThat(stopping.isDone()).as("그만두기가 사용자 행 잠금을 기다린다").isFalse();
            approve.countDown();
            approving.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS);

            assertThat(stopping.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS)).isEqualTo(SubtaskStopResult.APPROVED_RUNNING);
            assertThat(statuses(workId)).containsExactly(SubtaskStatus.RUNNING);
            assertThat(action(approval)).containsEntry("STATUS", "EXECUTING");
        } finally {
            pool.shutdownNow();
            jdbc.update("UPDATE connector_action SET status = 'SUCCEEDED', executed_at = ?", Timestamp.from(Instant.now()));
        }
    }


    @Test
    @DisplayName("실행 취소로 그만둠이 된 하위 작업도 남은 사람 기다림 승인을 끝낸다")
    void cancelledRunClosesWaitingApproval() {
        AgentExecution origin = originTurn();
        CountDownLatch awaitingResult = new CountDownLatch(1);
        CountDownLatch releaseResult = new CountDownLatch(1);
        stub().beforeAwait(() -> {
            awaitingResult.countDown();
            await(releaseResult);
        });
        Long workId = create(origin, step("취소된실행"));
        UUID waiting;
        try {
            DelegatedSubtask running = runningRow(workId);
            await(awaitingResult);
            Long executionId = running.currentExecutionId();
            String runId = executions.findById(executionId).orElseThrow().hermesRunId();
            waiting = insertAction(executionId, origin.conversationId(), "WAITING", "LOGIN", null, null);
            jdbc.update("UPDATE connector_action SET waiting_since = ?, resume_step = 'product' WHERE public_id = ?",
                Timestamp.from(Instant.now()), bytes(waiting));

            // 맡긴 답의 중지나 agent_stop 처럼 실행만 멈춘다
            Thread.ofVirtual().start(() -> delegations.stopSubtree(executionId));
            eventually(() -> stub().stopped().contains(runId), "Hermes 에 중지 요청이 도착한다");
        } finally {
            releaseResult.countDown();
        }

        eventually(() -> row(workId, 0).status() == SubtaskStatus.STOPPED, "실행 취소로 그만둠이 된다");
        eventually(() -> "FAILED".equals(action(waiting).get("STATUS")), "남은 사람 기다림 승인이 끝난다");
    }


    @Test
    @DisplayName("다른 대화의 일 번호나 다른 일의 줄 번호는 없는 대화와 같은 답이다")
    void otherConversationIsNotFound() {
        AgentExecution origin = originTurn();
        Long workId = create(origin, step("남의일"));
        Long otherWork = create(origin, step("다른일"));
        eventually(() -> statuses(workId).getFirst().terminal() && statuses(otherWork).getFirst().terminal(), "둘 다 끝난다");

        assertThatThrownBy(() -> scheduler.stopWork(dad.id(), origin.conversationId() + 1_000_000, workId))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThatThrownBy(() -> scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, row(otherWork, 0).id()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThatThrownBy(() -> scheduler.stopWork(dad.id() + 1_000_000, origin.conversationId(), workId))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
    }


    @Test
    @DisplayName("하위 작업의 로그인 카드에서 그만할래요를 누르면 RESUMED 이고 그 줄만 그만두며, 뒤 줄은 시작하지도 그만두지도 않고 앞 작업 대기로 남는다")
    void loginHandoffStopKeepsDependentsWaiting() {
        AgentExecution origin = originTurn();
        String first = held("로그인그만");
        Long workId = create(origin, step(first), step("로그인뒤", 0));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(first);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.STOP)).isEqualTo(HandoffCloseResult.RESUMED);

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.STOPPED, SubtaskStatus.WAITING);
        assertThat(action(handoff)).containsEntry("HANDOFF_OUTCOME", "STOPPED");
        // 훑기가 일을 다시 정리해도 뒤 줄은 그만둠으로 바뀌지 않고 시작하지도 않는다
        scheduler.sweepOnce();
        assertThat(statuses(workId)).containsExactly(SubtaskStatus.STOPPED, SubtaskStatus.WAITING);
        assertThat(submitted("로그인뒤")).as("앞 줄이 끝남이 아니라 뒤 줄은 시작하지 않는다").isFalse();
        assertThat(row(workId, 0).workFinishedAt()).isNull();
        assertThat(cards.cards(dad, origin.conversationId()).cards()).singleElement()
            .satisfies(card -> assertThat(card.subtasks()).extracting(SubtaskLineView::state)
                .containsExactly(SubtaskLineState.STOPPED, SubtaskLineState.WAITING_PREVIOUS));
        // 남은 뒤 줄은 사람이 일을 그만두면 끝난다
        assertThat(scheduler.stopWork(dad.id(), origin.conversationId(), workId)).isEqualTo(SubtaskStopResult.STOPPED);
        assertThat(statuses(workId)).containsExactly(SubtaskStatus.STOPPED, SubtaskStatus.STOPPED);
    }


    @Test
    @DisplayName("하위 작업의 로그인이 아닌 넘기기에서 그만할래요를 누르면 RESUMED 이고 그 줄과 뒤 줄을 함께 그만둔다")
    void otherHandoffStopStopsDependents() {
        AgentExecution origin = originTurn();
        String first = held("그만할래요");
        Long workId = create(origin, step(first), step("그뒤", 0));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "CAPTCHA", null, null);
        release(first);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.STOP)).isEqualTo(HandoffCloseResult.RESUMED);

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.STOPPED, SubtaskStatus.STOPPED);
        assertThat(action(handoff)).containsEntry("HANDOFF_OUTCOME", "STOPPED");
    }


    @Test
    @DisplayName("승인한 실행이 도는 하위 작업의 그만할래요는 넘기기와 줄을 바꾸지 않고 승인 실행 중이라고 거절한다")
    void handoffStopKeepsWhenApprovedRunIsExecuting() {
        AgentExecution origin = originTurn();
        String first = held("그만할래요실행중");
        Long workId = create(origin, step(first));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        insertAction(running.currentExecutionId(), origin.conversationId(), "EXECUTING", null, null, null);

        assertThatThrownBy(() -> buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.STOP))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONNECTOR_ACTION_EXECUTING));

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.RUNNING);
        assertThat(action(handoff).get("HANDOFF_OUTCOME")).isNull();
        jdbc.update("UPDATE connector_action SET status = 'SUCCEEDED', executed_at = ? WHERE status = 'EXECUTING'",
            Timestamp.from(Instant.now()));
        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(handoff));
    }


    @Test
    @DisplayName("사람이 맡긴 답을 멈추면 그 답이 만든 일은 기다리던 줄이 시작하지 않고 그만둠이 된다")
    void stoppedAnswerStopsItsWork() {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent_execution SET status = 'CANCELLED' WHERE id = ?", origin.id());
        scheduler.schedule(dad.id());
        Long workId = scheduler.create(dad.id(), origin.conversationId(), origin.id(), null, "create-" + UUID.randomUUID(),
            List.of(step("멈춘답의일")));
        assertThat(submitted("멈춘답의일")).as("멈춘 답의 일은 시작하지 않는다").isFalse();

        scheduler.sweepOnce();

        assertThat(statuses(workId)).containsExactly(SubtaskStatus.STOPPED);
        assertThat(row(workId, 0).workStoppedAt()).isNotNull();
    }


    private DelegatedSubtask runningRow(Long workId) {
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        return row(workId, 0);
    }


    private Map<String, Object> action(UUID publicId) {
        return jdbc.queryForMap("SELECT status, error_code, handoff_outcome FROM connector_action WHERE public_id = ?", bytes(publicId));
    }
}
