package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.turn.domain.TurnRunRef;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.chat.turn.application.dto.TurnClosed;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.dto.TurnMark;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.TurnSlot;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import jakarta.annotation.PreDestroy;
import java.io.Closeable;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 이 프로세스에서 도는 대화 turn 과 Hermes 실행 중지 상태를 함께 관리한다. */
@Component
@Slf4j
public class TurnCancellation {
    private final ConcurrentHashMap<Long, TurnHandle> byConversation = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, TurnHandle> byExecution = new ConcurrentHashMap<>();
    private final AgentRuntimes runtimes;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final Duration streamGrace;
    private final List<Consumer<TurnClosed>> closeListeners = new CopyOnWriteArrayList<>();
    private final UserExecutionLimiter limiter;
    private final BackgroundTasks backgroundTasks;


    public TurnCancellation(
        AgentRuntimes runtimes,
        @Value("${assistant.chat.stop-stream-grace:10s}") Duration streamGrace,
        UserExecutionLimiter limiter,
        BackgroundTasks backgroundTasks) {
        this.runtimes = runtimes;
        this.streamGrace = streamGrace;
        this.limiter = limiter;
        this.backgroundTasks = backgroundTasks;
    }


    /**
     * 대화 잠금을 잡고 사용자 자리를 얻는다(ADR-069). 대화가 바쁘면 화면이 메시지를 대기열에 넣으므로 자리보다 대화 잠금을 먼저 확인한다.
     * 자리를 얻은 뒤 잠금을 잡는다. 잠금을 잡았다 되돌리면 닫기 리스너가 불리지 않아 그 사이 대기한 메시지가 다음 계기까지 미뤄진다.
     * 자리를 얻지 못하면 대화 잠금을 다시 보고, 그 사이 같은 대화가 열렸으면 `CONVERSATION_BUSY` 로 바꿔 던진다.
     *
     * @throws ApiException {@code CONVERSATION_BUSY}. 그 대화에 도는 turn 이 있다. {@code USER_BUSY}. 그 사용자가 동시 실행
     * 한도를 모두 쓰고 있다. 둘 다 잠금과 자리를 남기지 않는다
     */
    public TurnHandle open(Long userId, Long conversationId) {
        return open(userId, conversationId, false);
    }


    /** 사용자 대화 자리를 남겨 두는 매일 깨우기 전용 진입점이다. */
    public TurnHandle openBackground(Long userId, Long conversationId) {
        return open(userId, conversationId, true);
    }


    /** 그 사용자의 turn 이 도는 대화 번호다. {@link #runIfIdle} 의 짧은 잠금은 사용자를 적지 않아 들지 않는다. */
    public List<Long> conversationsOf(Long userId) {
        return byConversation.values().stream()
            .filter(handle -> userId.equals(handle.userId))
            .map(handle -> handle.conversationId)
            .toList();
    }


    /** 대화 잠금과 사용자 자리를 얻지 않고 백그라운드 turn 을 열 수 있는지 본다. */
    public boolean canOpenBackground(Long userId, Long conversationId) {
        return (conversationId == null || !byConversation.containsKey(conversationId)) && limiter.hasBackgroundTurnRoom(userId);
    }


    private TurnHandle open(Long userId, Long conversationId, boolean background) {
        if (byConversation.containsKey(conversationId)) {
            throw conversationBusy();
        }
        TurnSlot slot;
        try {
            if (background) {
                slot = limiter.acquireBackgroundTurn(userId, conversationId);
            } else {
                slot = limiter.acquireTurn(userId);
            }
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.USER_BUSY && byConversation.containsKey(conversationId)) {
                throw conversationBusy();
            }
            throw ex;
        }
        return lock(userId, conversationId, slot);
    }


    /**
     * {@link #open} 과 같되 사용자 한도를 보지 않고 자리를 얻는다.
     *
     * <p>기동 정리 전용이다. 이미 Hermes 에서 도는 turn 이라 거절할 수 없다.
     */
    public TurnHandle openRecovered(Long userId, Long conversationId) {
        if (byConversation.containsKey(conversationId)) {
            throw conversationBusy();
        }
        return lock(userId, conversationId, limiter.acquireRecoveredTurn(userId));
    }


    /** 자리 없이 대화 잠금만 잡는다. 예약 스킬 맡기기는 실행 줄이 한도를 세므로(ADR-069) 자리가 남았는지만 본다. 예외는 open 과 같다. */
    public TurnHandle openLockOnly(Long userId, Long conversationId) {
        if (!byConversation.containsKey(conversationId) && !limiter.hasTurnRoom(userId)) {
            throw new ApiException(ErrorCode.USER_BUSY, "this user has reached the concurrent execution limit");
        }
        return lock(userId, conversationId, null);
    }


    /** 얻은 자리를 쥔 채 대화 잠금을 잡는다. 그 사이 다른 turn 이 잡았으면 자리를 돌려주고 거절한다. */
    private TurnHandle lock(Long userId, Long conversationId, TurnSlot slot) {
        TurnHandle handle = new TurnHandle(userId, conversationId);
        handle.slot = slot;
        if (byConversation.putIfAbsent(conversationId, handle) != null) {
            if (slot != null) {
                slot.release();
            }
            throw conversationBusy();
        }
        return handle;
    }


    private static ApiException conversationBusy() {
        return new ApiException(ErrorCode.CONVERSATION_BUSY, "this conversation already has a running turn");
    }


    /**
     * 그 대화에 도는 turn 이 없으면 잠금을 잡고 작업을 돌린 뒤 푼다. turn 의 모델 실행은 열지 않는다.
     *
     * <p>잠금을 푸는 자리에서 닫기 리스너가 불리므로, 그 사이 쌓인 대기 메시지와 결과가 이어서 간다. 도는 turn 이 있어
     * 잡지 못하면 작업을 돌리지 않고 거짓을 돌려준다. 그 turn 이 닫힐 때 호출한 쪽이 다시 시도해야 한다.
     *
     * <p>작업이 도는 동안 그 대화는 도는 turn 이 있는 것으로 보인다. {@link #markOf} 는 실행 번호가 없는 표시를 돌려주고
     * {@link #open} 은 {@code CONVERSATION_BUSY} 를 던진다. 부르는 쪽은 트랜잭션 하나처럼 짧은 작업만 넘기고, Hermes 호출처럼
     * 오래 걸리는 작업은 넘기지 않는다. 그 사이 거절된 보내기는 화면이 대기 메시지로 다시 넣고, 잠금을 풀 때 닫기 리스너가
     * 이어서 보낸다.
     *
     * @return 잠금을 잡아 작업을 돌렸다
     */
    public boolean runIfIdle(Long conversationId, Runnable work) {
        TurnHandle handle = new TurnHandle(null, conversationId);
        if (byConversation.putIfAbsent(conversationId, handle) != null) {
            return false;
        }
        try {
            work.run();
        } finally {
            close(handle);
        }
        return true;
    }


    public synchronized void rekey(TurnHandle handle, Long executionId) {
        Long old = handle.executionId;
        if (old != null) {
            byExecution.remove(old, handle);
        }
        handle.executionId = executionId;
        handle.runs.clear();
        byExecution.put(executionId, handle);
    }


    /**
     * 대화 번호로 도는 turn 표시를 읽는다. 표시를 바꾸지 않는다.
     *
     * <p>{@link #runIfIdle} 이 잡은 잠금도 도는 turn 으로 읽힌다. 그때 실행 번호는 null 이다.
     */
    public TurnMark markOf(Long conversationId) {
        TurnHandle handle = byConversation.get(conversationId);
        return handle == null ? TurnMark.NONE : new TurnMark(true, handle.executionId);
    }


    public Optional<TurnHandle> find(Long executionId) {
        return Optional.ofNullable(byExecution.get(executionId));
    }


    /** 대화 번호로 도는 turn 의 표시를 꺼낸다. steer 가 끼울 루트 run 과 turn 종류를 읽는다(ADR-20261116 / run-steer). */
    public Optional<TurnHandle> findByConversation(Long conversationId) {
        return Optional.ofNullable(byConversation.get(conversationId));
    }


    /** 이 turn 의 루트 run 을 적는다. 중지 대상으로도 적는다. */
    public boolean trackRootRun(Long executionId, RuntimeTarget target, String runId) {
        TurnHandle handle = byExecution.get(executionId);
        if (handle != null) {
            handle.rootRun = new TurnRunRef(target, runId);
        }
        return trackRun(executionId, target, runId);
    }


    /** 이 turn 의 종류를 적는다. */
    public void markIntent(TurnHandle handle, TurnIntent intent) {
        handle.intent = intent;
    }


    /** Hermes 안 하위 에이전트가 시작했다. */
    public void subagentStarted(TurnHandle handle) {
        handle.openSubagents.incrementAndGet();
    }


    /** Hermes 안 하위 에이전트가 끝났다. 짝 없는 완료 사건에도 0 아래로 내려가지 않는다. */
    public void subagentCompleted(TurnHandle handle) {
        handle.openSubagents.getAndUpdate(n -> n > 0 ? n - 1 : 0);
    }


    /**
     * turn 이 닫힐 때 그 대화 번호로 부를 것을 더한다.
     *
     * <p>맵에서 뺀 뒤에 부르므로, 받는 쪽은 그 대화에 새 turn 을 열 수 있다. 닫은 스레드에서 차례로 부른다.
     */
    public void addCloseListener(Consumer<TurnClosed> listener) {
        closeListeners.add(listener);
    }


    public void close(TurnHandle handle) {
        // 잠금을 풀기 전이라, 이 값을 기다리던 쪽이 미뤄 둔 일은 닫기 리스너가 이어서 연다
        handle.closedStopped.complete(handle.stopped.get());
        boolean removed = byConversation.remove(handle.conversationId, handle);
        if (handle.executionId != null) {
            byExecution.remove(handle.executionId, handle);
        }
        // 닫기 리스너가 다음 turn 을 열 때 자리가 돌아와 있어야 한다. 자리는 처음 한 번만 돌아간다.
        TurnSlot slot = handle.slot;
        if (slot != null) {
            slot.release();
        }
        // 실행 번호가 붙기 전에 중지한 turn 은 새 run 없이 끝날 수 있다. 이 경우 중지 요청은
        // 성공으로 끝난 것이며, 이미 끝난 turn 과 구분해야 한다.
        handle.rootReady.complete(null);
        handle.firstStop.complete(handle.cancelled.get() && !handle.finished.get());
        if (removed) {
            notifyClosed(new TurnClosed(handle.conversationId, handle.closedStopped.join()));
        }
    }


    /** 리스너의 예외가 turn 을 닫는 쪽으로 번지지 않게 경고 로그만 남긴다. */
    private void notifyClosed(TurnClosed closed) {
        for (Consumer<TurnClosed> listener : closeListeners) {
            try {
                listener.accept(closed);
            } catch (RuntimeException ex) {
                log.warn("turn 을 닫은 뒤의 후속 처리가 실패했다 conversationId={}", closed.conversationId(), ex);
            }
        }
    }


    public boolean isCancelled(Long executionId) {
        TurnHandle handle = byExecution.get(executionId);
        return handle != null && handle.cancelled.get();
    }


    /** Hermes 가 중지 요청을 받아들여 실제 취소로 전환된 turn 인지 본다. */
    public boolean isStopConfirmed(Long executionId) {
        TurnHandle handle = byExecution.get(executionId);
        return handle != null && handle.cancelled.get() && handle.stopConfirmed.get();
    }


    /** 이 turn 이 중지로 끝났다고 적는다. 닫기 리스너가 {@link TurnClosed#stopped()} 로 읽는다. */
    public void markStopped(TurnHandle handle) {
        handle.stopped.set(true);
    }


    /** 취소 표시를 세우고 중지 요청 하나를 시작한다. 요청이 끝나면 {@link #endStop} 을 한 번 부른다. */
    public boolean cancel(TurnHandle handle) {
        synchronized (handle) {
            handle.activeStops++;
            boolean first = handle.cancelled.compareAndSet(false, true);
            // 단추와 글 어느 쪽으로 멈춰도 판단이 끝나기 전에 제출 대기를 풀어 취소를 확인한다.
            handle.stopRequested.complete(null);
            return first;
        }
    }


    /** {@link #cancel} 과 같고 사용자가 단추를 눌렀다고 적는다. 겹친 다른 중지가 취소 표시를 되돌리는 것과 섞이지 않게 한 잠금에서 적는다. */
    void cancelByButton(TurnHandle handle) {
        synchronized (handle) {
            handle.stoppedByButton = true;
            cancel(handle);
        }
    }


    /**
     * 「그만해」 글의 중지 요청을 시작한다. {@link #cancelUntilSubmission} 과 같고 기다리던 다른 글을 멈춰 둘지 함께 적는다.
     *
     * <p>요청할 때 적는다. 일부 실행만 멈추면 요청은 실패로 끝나 그 글의 표시가 「끼우는 중」 으로 바뀌므로, turn 이 끝날 때 표시를 보면 알 수 없다.
     */
    CompletableFuture<Boolean> cancelByMessage(TurnHandle handle, boolean holdPending) {
        synchronized (handle) {
            handle.holdPendingOnStop |= holdPending;
            return cancelUntilSubmission(handle);
        }
    }


    /** 「그만해」 글로만 멈춰 기다리던 다른 글을 멈춰 둬야 한다. 되돌리지 않은 단추가 있으면 단추를 따른다. */
    boolean holdsPendingOnStop(TurnHandle handle) {
        synchronized (handle) {
            return handle.holdPendingOnStop && !handle.stoppedByButton;
        }
    }


    /** 제출과 중지 요청이 엇갈려도 같은 중지 결과를 기다린다. 대기는 잠금 밖에서 한다. */
    CompletableFuture<Boolean> cancelUntilSubmission(TurnHandle handle) {
        synchronized (handle) {
            cancel(handle);
            return handle.firstStop;
        }
    }


    /** 정상 완료 저장을 끝낸 turn 은 뒤늦은 중지 요청을 성공으로 답하지 않는다. */
    public void markFinished(TurnHandle handle) {
        handle.finished.set(true);
    }


    public boolean isFinished(TurnHandle handle) {
        return handle.finished.get();
    }


    /**
     * {@link #cancel} 로 시작한 중지 요청 하나를 끝낸다. {@code restore} 면 turn 을 원래 실행 상태로 되돌린다.
     *
     * <p>취소 표시는 겹친 중지 요청이 함께 쓴다. 마지막 요청이 끝날 때 하나라도 되돌리려 했으면 되돌린다. 중지가 확정됐거나 이미 멈춘 run 이
     * 있으면 되돌리지 않는다.
     */
    void endStop(TurnHandle handle, boolean restore) {
        synchronized (handle) {
            handle.activeStops--;
            handle.restoreRequested |= restore;
            if (handle.activeStops > 0) {
                return;
            }
            boolean restoring = handle.restoreRequested;
            handle.restoreRequested = false;
            if (!restoring || handle.stopConfirmed.get() || hasStoppedRuns(handle)) {
                return;
            }
            handle.cancelled.set(false);
            // 「그만해」 표시는 남긴다. 중지 응답만 잃었거나 하위 실행만 못 멈췄으면 답은 그대로 취소로 끝난다. 단추와 겹쳤으면 단추를 따른다.
            handle.holdPendingOnStop &= !handle.stoppedByButton;
            handle.stoppedByButton = false;
            handle.firstStop = new CompletableFuture<>();
        }
    }


    /** Hermes 중지 요청이 모두 받아들여진 뒤에만 실행 경로가 취소로 분기한다. */
    public void confirmStop(TurnHandle handle) {
        synchronized (handle) {
            if (!handle.stopConfirmed.compareAndSet(false, true)) {
                return;
            }
            // run 을 등록하며 보낸 중지는 activeStops 에 들지 않아, Hermes 의 응답을 기다리는 사이 표시가 되돌려질 수 있다.
            handle.cancelled.set(true);
        }
        scheduler.schedule(
            () -> {
                handle.streamGraceExpired.complete(null);
                startCloseStream(handle);
            },
            streamGrace.toMillis(),
            TimeUnit.MILLISECONDS);
    }


    /** 중지 요청은 시작됐지만 Hermes 가 아직 받아들이지 않았는지 본다. */
    public boolean isStopConfirmed(TurnHandle handle) {
        return handle.stopConfirmed.get();
    }


    /** 실행 번호가 아직 없어 Hermes 에 보낼 대상 없이 끝날 취소인지 본다. */
    public boolean shouldStopBeforeSubmit(Long executionId) {
        TurnHandle handle = byExecution.get(executionId);
        return handle != null && handle.cancelled.get() && handle.runs.isEmpty();
    }


    public boolean trackRun(Long executionId, RuntimeTarget target, String runId) {
        TurnHandle handle = byExecution.get(executionId);
        if (handle == null) {
            return true;
        }
        TurnRunRef run;
        synchronized (handle.runs) {
            run = handle.runs.stream()
                .filter(it -> it.getRunId().equals(runId))
                .findFirst()
                .orElse(null);
            if (run == null) {
                run = new TurnRunRef(target, runId);
                handle.runs.add(run);
            }
        }
        if (!handle.cancelled.get()) {
            return true;
        }
        boolean sent = stopRun(run);
        if (sent) {
            confirmStop(handle);
        }
        handle.firstStop.complete(sent);
        return sent;
    }


    /** 완료된 실행은 이후 자식을 멈출 때 다시 중지하지 않는다. */
    public void untrackRun(Long executionId, String runId) {
        TurnHandle handle = byExecution.get(executionId);
        if (handle == null || runId == null) {
            return;
        }
        handle.runs.removeIf(run -> run.getRunId().equals(runId));
    }


    public List<TurnRunRef> pendingStops(TurnHandle handle) {
        return handle.runs.stream().filter(run -> !run.getStopSent().get()).toList();
    }


    /** 같은 run 에 중지를 두 번 보내지 않고, 실패한 run 은 다음 요청에서 다시 보낸다. */
    public boolean stopRun(TurnRunRef run) {
        synchronized (run) {
            if (run.getStopSent().get()) {
                return true;
            }
            try {
                runtimes.of(run.getTarget()).stop(run.getTarget(), run.getRunId());
                run.getStopSent().set(true);
                return true;
            } catch (RuntimeException ex) {
                log.warn("Hermes 실행을 멈추지 못했다 runId={}", run.getRunId(), ex);
                return false;
            }
        }
    }


    public boolean hasRuns(TurnHandle handle) {
        return !handle.runs.isEmpty();
    }


    /** 일부 run 에 중지가 이미 전달됐으면 이전 실행 상태로 안전하게 되돌릴 수 없다. */
    public boolean hasStoppedRuns(TurnHandle handle) {
        return handle.runs.stream().anyMatch(run -> run.getStopSent().get());
    }


    /** 중지가 제출보다 먼저 왔으면 첫 실행의 중지 결과를 기다린다. */
    public boolean awaitFirstStop(TurnHandle handle) {
        try {
            return handle.firstStop.get(streamGrace.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException ex) {
            return false;
        }
    }


    public void attachStream(TurnHandle handle, Closeable stream) {
        handle.stream = stream;
        if (handle.streamGraceExpired.isDone()) {
            startCloseStream(handle);
        }
    }


    private void startCloseStream(TurnHandle handle) {
        backgroundTasks.start("turn-stream-close-" + handle.conversationId, () -> closeStream(handle));
    }


    public void detachStream(TurnHandle handle) {
        handle.stream = null;
    }


    public void awaitStreamOrGrace(TurnHandle handle, CompletableFuture<Void> streamDone) {
        CompletableFuture.anyOf(streamDone, handle.streamGraceExpired).join();
    }


    /**
     * 스트림이 닫히거나 중지 유예가 끝나기를 기다리되 {@code maxWait} 를 넘기면 스트림을 닫고 돌아온다.
     *
     * <p>한 번에 받는 경로가 쓴다. 그 경로는 스트림이 없어도 결과 조회가 {@code hermes.run-timeout} 에서 끊으므로, 스트림을 기다리는
     * 동안에도 같은 한도를 둔다.
     */
    public void awaitStreamOrGrace(TurnHandle handle, CompletableFuture<Void> streamDone, Duration maxWait) {
        try {
            CompletableFuture.anyOf(streamDone, handle.streamGraceExpired).get(maxWait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException ex) {
            closeStream(handle);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException ex) {
            throw new IllegalStateException(ex.getCause());
        }
    }


    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }


    private void closeStream(TurnHandle handle) {
        Closeable stream = handle.stream;
        if (stream == null) {
            return;
        }
        try {
            stream.close();
        } catch (Exception ex) {
            log.warn("중지한 turn 의 스트림을 닫지 못했다", ex);
        }
    }
}
