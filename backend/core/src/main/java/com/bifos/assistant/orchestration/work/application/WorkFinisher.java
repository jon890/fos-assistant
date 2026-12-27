package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkFinished;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 마무리한 일의 결과 답을 연다(docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」). 결과 답이 없는 일(그만뒀거나, 끝남도 실패도 없다)은
 * 하위 작업 실행 줄에 전했다고만 적고, 나머지는 그 대화를 깨워 {@link WorkResultSource} 가 낸 결과로 자동 turn 을 연다.
 *
 * <p>마무리는 사용자 잠금 안의 트랜잭션에서 일어나므로 커밋 뒤에 가상 스레드에서 한다. 사건을 놓쳐도 1분 훑기가 같은 판정을 다시 한다. 훑기는
 * {@link WorkResultSource#HORIZON} 안에 마무리한 일만 본다.
 *
 * <p>맡긴 답이 도구 호출 안에서 기다리는 일({@link #hold})은 마무리해도 결과 답을 열지 않는다. 그 기다림이 결과를 받아 가거나, 받지 못하고 끝나면
 * {@link #release} 가 이 판정을 다시 한다. 붙잡은 일은 프로세스 메모리에 두므로 서버 한 대 전제다(설계 「맡기는 도구」).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WorkFinisher {

    private final DelegatedSubtaskRepository subtasks;
    private final WorkResultSource works;
    private final NextTurnDispatcher nextTurns;
    private final BackgroundTasks backgroundTasks;
    private final Clock clock;
    private final AtomicBoolean sweeping = new AtomicBoolean();
    /** 맡긴 답이 기다리는 일 번호와 기다리는 곳의 수다. 같은 일을 두 답이 기다리면 둘 다 놓아야 풀린다. */
    private final Map<Long, Integer> held = new ConcurrentHashMap<>();


    /** 맡긴 답이 이 일을 기다리기 시작한다. 그동안 마무리해도 결과 답을 열지 않는다. */
    void hold(Long workId) {
        held.merge(workId, 1, Integer::sum);
    }


    /**
     * 기다림을 놓는다. 기다림이 결과를 받아 가지 않았으면 마무리한 일의 결과 답을 이어서 판정한다. 아직 마무리하지 않은 일은 나중의 마무리 사건이 판정한다.
     *
     * @param delivered 기다림이 결과를 받아 갔다
     */
    void release(Long workId, boolean delivered) {
        held.computeIfPresent(workId, (id, count) -> count > 1 ? count - 1 : null);
        if (!delivered) {
            finish(workId);
        }
    }


    /** 일을 마무리한 트랜잭션이 커밋되면 받는다. 트랜잭션 밖에서 났으면 바로 받는다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onWorkFinished(WorkFinished finished) {
        try {
            backgroundTasks.start("work-finished-" + finished.workId(), () -> finish(finished.workId()));
        } catch (RuntimeException | Error ex) {
            log.warn("마무리한 일의 결과 답을 여는 스레드를 띄우지 못했다 workId={}", finished.workId(), ex);
        }
    }


    /** 주기마다 마무리했는데 전하지 않은 실행 줄이 남은 일을 다시 본다. 앞 주기가 아직 돌면 건너뛴다. */
    @Scheduled(
        fixedDelayString = "${assistant.delegation.subtask-sweep-delay:60s}",
        initialDelayString = "${assistant.delegation.subtask-sweep-delay:60s}")
    public void sweep() {
        if (!sweeping.compareAndSet(false, true)) {
            return;
        }
        try {
            backgroundTasks.start("work-finished-sweep", () -> {
                try {
                    sweepOnce();
                } finally {
                    sweeping.set(false);
                }
            });
        } catch (RuntimeException | Error ex) {
            sweeping.set(false);
            log.warn("마무리한 일 훑기 스레드를 띄우지 못했다", ex);
        }
    }


    /** 한 번 훑는다. 한 일이 실패해도 다른 일은 본다. 검사가 직접 부른다. */
    public void sweepOnce() {
        for (DelegatedSubtask first : subtasks.findFinishedWithUndeliveredRuns(clock.instant().minus(WorkResultSource.HORIZON))) {
            finish(first.workId());
        }
    }


    /** 결과 답이 없는 일이면 전했다고만 적고, 아니면 그 대화를 깨운다. 예외는 로그만 남긴다. */
    void finish(Long workId) {
        if (held.containsKey(workId)) {
            return;
        }
        try {
            List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
            if (rows.isEmpty() || rows.getFirst().workFinishedAt() == null || "LOGIN_EXPIRED".equals(rows.getFirst().workFinishReason())) {
                return;
            }
            if (!WorkResultSource.answers(rows)) {
                works.closeWithoutAnswer(workId);
                return;
            }
            nextTurns.tryNext(rows.getFirst().conversationId());
        } catch (RuntimeException ex) {
            log.warn("마무리한 일의 결과 답을 열지 못했다 workId={}", workId, ex);
        }
    }
}
