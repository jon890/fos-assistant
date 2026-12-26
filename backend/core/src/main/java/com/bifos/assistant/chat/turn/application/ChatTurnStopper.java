package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.turn.domain.TurnRunRef;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.turn.application.dto.PendingTurn;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.MidTurnJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** turn 을 중지하고, 중지로 끝난 turn 을 잠금을 풀기 전에 적는다. */
@Component
@Slf4j
@RequiredArgsConstructor
class ChatTurnStopper {
    private final AgentService agents;
    private final AgentExecutionRepository executionRepository;
    private final TurnCancellation turns;
    private final PendingMessageStore pendingMessages;
    private final ChatTurnLifecycle chatTurnLifecycle;


    /**
     * 중지로 끝난 turn 의 취소 기록을 남기고 중지로 끝났다고 적은 뒤 그 turn 을 돌려준다.
     *
     * <p>취소 기록이 실패해도 중지로 끝났다고 적는다. 둘 다 turn 잠금을 풀기 전이다.
     */
    ChatTurn stoppedTurn(
        TurnHandle handle, PendingTurn pending, RunResult result, ModelChoice choice, Instant startedAt) {
        try {
            return chatTurnLifecycle.recorded(chatTurnLifecycle.cancel(pending, result, choice), startedAt);
        } finally {
            markStopped(handle, pending.conversation().id());
        }
    }


    /**
     * 이 turn 이 중지로 끝났다고 적는다. 대기하던 글은 잠금을 푼 뒤 닫기 리스너가 다음 차례로 한 번 보낸다(mid-turn-message 스펙 DECISION28).
     *
     * <p>「그만해」 글로만 멈췄으면 그 전부터 기다리던 다른 글을 자동으로 보내지 않게 줄을 멈춘다(같은 스펙 DECISION5). 잠금을 푼 뒤 멈추면 그 사이
     * 다른 스레드가 그 글로 turn 을 연다. 멈추다 실패해도 중지한 turn 이 오류로 끝나거나 원래 예외가 가려지지 않게 경고 로그만 남긴다.
     */
    private void markStopped(TurnHandle handle, Long conversationId) {
        turns.markStopped(handle);
        if (!turns.holdsPendingOnStop(handle)) {
            return;
        }
        try {
            pendingMessages.hold(conversationId, true);
        } catch (RuntimeException ex) {
            log.warn("중지한 turn 의 대기 줄을 멈춰 두지 못했다 conversationId={}", conversationId, ex);
        }
    }


    /**
     * 중지가 확정된 turn 이 예외로 끝날 때 실행 줄을 취소로 남기고 중지로 끝났다고 적는다.
     *
     * <p>사용자가 중지를 확정한 실행은 {@code RUNNING} 으로 남지 않는다. 예외가 실행 줄을 이미 {@code FAILED} 로 적은
     * 뒤라면 그대로 둔다. 취소 기록의 실패는 올리지 않아 원래 예외가 그대로 올라간다.
     */
    void cancelIfStopConfirmed(TurnHandle handle, PendingTurn pending, ModelChoice choice) {
        if (!turns.isStopConfirmed(handle)) {
            return;
        }
        try {
            if (pending.execution().status() == ExecutionStatus.RUNNING) {
                chatTurnLifecycle.cancel(pending, null, choice);
            }
        } catch (RuntimeException ex) {
            log.warn(
                "중지한 turn 의 취소를 기록하지 못했다 executionId={}",
                pending.execution().id(),
                ex);
        } finally {
            markStopped(handle, pending.conversation().id());
        }
    }


    /** 중지 단추와 카드의 「그만두기」 처럼 사용자가 눌러서 멈춘다. 멈춘 뒤 대기하던 글을 보낸다. */
    void stopByButton(CurrentUser user, Long executionId) {
        TurnHandle handle = requireRunning(user, executionId);
        turns.cancelByButton(handle);
        stop(handle, executionId, null);
    }


    /**
     * 답 중에 보낸 「그만해」 글로 멈춘다.
     *
     * @param waitForSubmission 제출 전에 받은 글이라 제출 중인 실행의 중지 결과까지 기다린다
     */
    void stopByMessage(CurrentUser user, Long executionId, boolean waitForSubmission) {
        TurnHandle handle = requireRunning(user, executionId);
        // 단추가 먼저 눌려 보통 글로 둔 후속 요청의 중지는 「멈추는 중」 글이 없어 줄을 멈추지 않는다
        boolean holdPending = pendingMessages.read(handle.getConversationId()).stopping();
        CompletableFuture<Boolean> submission = turns.cancelByMessage(handle, holdPending);
        stop(handle, executionId, waitForSubmission ? submission : null);
    }


    private TurnHandle requireRunning(CurrentUser user, Long executionId) {
        TurnHandle handle = turns.find(executionId).orElseGet(() -> {
            AgentExecution execution = executionRepository
                .findById(executionId)
                .orElseThrow(() -> new ApiException(ErrorCode.EXECUTION_NOT_FOUND, "execution not found"));
            if (!execution.userId().equals(user.id())) {
                throw new ApiException(ErrorCode.EXECUTION_NOT_FOUND, "execution not found");
            }
            throw new ApiException(ErrorCode.EXECUTION_NOT_RUNNING, "execution is not running");
        });
        if (!handle.userId().equals(user.id())) {
            throw new ApiException(ErrorCode.EXECUTION_NOT_FOUND, "execution not found");
        }
        return handle;
    }


    /** 취소 표시를 세운 중지 요청 하나를 보내고 끝낸다. */
    private void stop(TurnHandle handle, Long executionId, CompletableFuture<Boolean> submission) {
        // 예기치 못한 예외도 실패다. 오류로 답하고 표시를 남기면 도는 turn 이 멈추지도 이어지지도 않는다.
        boolean failed = true;
        try {
            failed = !sendStops(handle, executionId, submission);
            if (!failed) {
                turns.confirmStop(handle);
            }
        } catch (ApiException ex) {
            // 이미 끝난 turn 에는 되돌릴 실행이 없다.
            failed = ex.code() != ErrorCode.EXECUTION_NOT_RUNNING;
            throw ex;
        } finally {
            turns.endStop(handle, failed);
        }
        if (failed) {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "could not stop every Hermes run");
        }
    }


    /** 도는 run 마다 중지를 보내고 모두 멈췄는지 돌려준다. {@code submission} 이 있으면 그 결과를, 없으면 정해진 시간만 제출을 기다린다. */
    private boolean sendStops(TurnHandle handle, Long executionId, CompletableFuture<Boolean> submission) {
        boolean hadRuns = turns.hasRuns(handle);
        for (TurnRunRef run : turns.pendingStops(handle)) {
            turns.stopRun(run);
        }
        // 브리핑 자식은 종료 리스너가 질문 저장과 같은 사용자 잠금에서 중지한다.
        if (!(handle.getIntent() instanceof TurnIntent.ProactiveCheck proactive && proactive.check().delegates())) {
            stopTurnChildren(executionId);
        }
        // 제출 전 글의 판단은 요청 밖에서 돈다. 제출 응답이 늦다고 취소를 풀면 나중에 등록된 실행이 끝까지 돈다.
        boolean firstStopSent = hadRuns || (submission != null ? submission.join() : turns.awaitFirstStop(handle));
        if (!firstStopSent && turns.isFinished(handle)) {
            throw new ApiException(ErrorCode.EXECUTION_NOT_RUNNING, "execution is not running");
        }
        // 시도마다의 성패가 아니라 끝난 뒤의 상태로 정한다.
        // 제출과 이 요청이 같은 run 에 함께 보내 한쪽만 받아들여져도 그 run 은 멈췄다.
        // 시도 결과로 정하면 먼저 실패한 쪽 때문에 멈춘 run 을 두고 HERMES_UNAVAILABLE 로 답한다.
        // 멈춘 run 은 끝나면 목록에서 빠지므로 목록이 비었다고 실패로 보지 않는다.
        boolean stopped = firstStopSent || turns.hasStoppedRuns(handle);
        return stopped && turns.pendingStops(handle).isEmpty();
    }


    private void stopTurnChildren(Long executionId) {
        for (AgentExecution child : executionRepository.findByRootExecutionId(executionId)) {
            if (child.status() != ExecutionStatus.RUNNING || child.hermesRunId() == null || child.subtaskId() != null) {
                continue;
            }
            // 답 중 글 판단은 짧고, 끝나면 「답이 끝났다」 쪽으로 반영되므로 멈추지 않는다(mid-turn-message 설계 「판단 호출」).
            // 중지 대상에 넣으면 그 응답을 기다리는 동안 제출 직전의 취소 확인이 거짓이 되어 멈춘 질문이 제출된다.
            // 에이전트 없는 자식은 이전 버전이 만든 판단 줄이다.
            if (MidTurnJudgeExecutions.isJudge(child) || child.agentId() == null) {
                continue;
            }
            Optional<Agent> childAgent = agents.findById(child.agentId());
            if (childAgent.isEmpty()) {
                // 루트 turn 의 중지는 이미 켰다. 에이전트 행이 없는 자식 하나 때문에 오류로 끝내지 않는다.
                log.warn("에이전트 행이 없어 자식 run 을 함께 멈추지 못했다 executionId={} agentId={}", child.id(), child.agentId());
                continue;
            }
            turns.trackRun(executionId, childAgent.get().runtimeTargetOf(child.runtime(), child.profileName()), child.hermesRunId());
        }
    }
}
