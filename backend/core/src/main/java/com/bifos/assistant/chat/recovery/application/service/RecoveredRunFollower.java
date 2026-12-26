package com.bifos.assistant.chat.recovery.application.service;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunLookup;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 기동 정리가 잡은 실행 하나를 끝날 때까지 Hermes 에 묻고 그 결과를 적게 한다(ADR-061).
 *
 * <p>상태를 갖지 않는다. 부른 스레드에서 끝까지 돌고, 어느 실행을 잡았는지와 잠금은 모른다. 내려가기 시작했는지는 부르는 쪽이 준 값을 읽어 안다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class RecoveredRunFollower {

    /** Hermes 가 그 run 을 모른다. */
    static final String REMOTE_RUN_LOST = "REMOTE_RUN_LOST";

    /** 상한까지 끝나지 않았다. 그동안 Hermes 의 답을 한 번은 받았다. */
    static final String RECONCILE_TIMEOUT = "RECONCILE_TIMEOUT";

    /** 상한까지 Hermes 의 답을 한 번도 받지 못했다. */
    static final String RECONCILE_UNREACHABLE = "RECONCILE_UNREACHABLE";

    /** 닿지 못해 다시 묻는 간격은 여기까지만 늘린다. */
    private static final Duration MAX_RETRY_INTERVAL = Duration.ofSeconds(5);

    private final LiveProperties<HermesProperties> hermesProperties;
    private final AgentRuntimes runtimes;
    private final RecoveredRunRecorder recorder;
    private final TurnCancellation turns;
    private final UserExecutionLimiter limiter;


    /**
     * 줄 하나를 Hermes 에 물어 정한다. 끝난 답을 적거나 상한을 넘길 때까지 되풀이한다.
     *
     * <p>조회가 던진 예외와 적다가 난 예외를 같게 다룬다. 실패로 적지 않고 다음 바퀴에 다시 묻는다. Hermes 가 끝난
     * 답을 한동안 갖고 있어 같은 답을 다시 받는다. 끝은 상한이 보장한다.
     *
     * @param markedExecutionId 중지 표시가 붙은 실행 번호. run 이 끝나면 이 표시에서 run 을 뗀다
     * @param halted 내려가기 시작했는지. 물을 때마다 다시 보고, 참이면 더 묻지 않고 끝난다
     */
    void settleByAsking(
        AgentExecution row, Agent agent, Long markedExecutionId, Duration maxWait, BooleanSupplier halted) {
        String runId = row.hermesRunId();
        long deadline = System.nanoTime() + maxWait.toNanos();
        boolean reached = false;
        boolean finished = false;
        Duration pollInterval = hermesProperties.current().pollInterval();
        Duration interval = pollInterval;
        while (true) {
            if (halted.getAsBoolean()) {
                return;
            }
            try {
                var target = agent.runtimeTargetOf(row.runtime(), row.profileName());
                RunLookup lookup = runtimes.of(target).lookupRun(target, runId);
                // 답을 받았으면 닿은 것이다. 그 뒤 적다가 실패해 상한을 넘겨도 닿지 못한 것으로 적지 않는다.
                reached = true;
                finished = lookup.state() == RunLookup.State.FINISHED;
                if (finished) {
                    turns.untrackRun(markedExecutionId, runId);
                    // 거짓이면 다른 쪽이 이미 적었다. 어느 쪽이든 이 줄은 정해졌다.
                    recorder.settle(row.id(), lookup.result());
                    return;
                }
                if (lookup.state() == RunLookup.State.NOT_FOUND) {
                    turns.untrackRun(markedExecutionId, runId);
                    recorder.failWithout(row.id(), REMOTE_RUN_LOST);
                    return;
                }
                interval = pollInterval;
            } catch (RuntimeException ex) {
                if (halted.getAsBoolean()) {
                    return;
                }
                interval = interval.multipliedBy(2).compareTo(MAX_RETRY_INTERVAL) > 0
                    ? MAX_RETRY_INTERVAL
                    : interval.multipliedBy(2);
                log.warn("남은 실행을 정하지 못해 다시 묻는다 executionId={} runId={}", row.id(), runId, ex);
            }
            if (System.nanoTime() - deadline >= 0) {
                if (halted.getAsBoolean()) {
                    return;
                }
                giveUp(agent, row, reached, finished);
                return;
            }
            try {
                Thread.sleep(interval);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }


    /**
     * 상한을 넘긴 실행에 중지를 보내고 실패로 적는다.
     *
     * <p>Hermes 의 취소 결과를 기다리지 않는다. 닿지 않아 넘긴 경우가 있어 기다림에 끝이 없다. 적다가 실패하면 줄이
     * {@code RUNNING} 으로 남아 다음 기동이 다시 정한다.
     *
     * @param reached 그동안 Hermes 의 답을 한 번은 받았다
     * @param finished 마지막으로 받은 답이 끝났다는 것이었다. 적지 못해 넘긴 것이고 멈출 run 이 없으므로 중지를 보내지 않는다
     */
    private void giveUp(Agent agent, AgentExecution row, boolean reached, boolean finished) {
        if (!finished) {
            sendStop(agent, row);
            // Hermes 에서 끝났는지 모르는 run 은 끝날 때까지 사용자 자리를 쥔다(ADR-069).
            limiter.holdUntilRemoteEnds(
                row.userId(), row.id(), agent.runtimeTargetOf(row.runtime(), row.profileName()), row.hermesRunId(), true);
        }
        try {
            recorder.failWithout(row.id(), reached ? RECONCILE_TIMEOUT : RECONCILE_UNREACHABLE);
        } catch (RuntimeException ex) {
            log.error("상한을 넘긴 실행을 실패로 적지 못했다 executionId={}", row.id(), ex);
        }
    }


    /** 보내지 못하면 경고 로그만 남기고 거짓을 돌려준다. */
    private boolean sendStop(Agent agent, AgentExecution row) {
        try {
            var target = agent.runtimeTargetOf(row.runtime(), row.profileName());
            runtimes.of(target).stop(target, row.hermesRunId());
            return true;
        } catch (RuntimeException ex) {
            log.warn("남은 실행에 중지를 보내지 못했다 executionId={} runId={}", row.id(), row.hermesRunId(), ex);
            return false;
        }
    }
}
