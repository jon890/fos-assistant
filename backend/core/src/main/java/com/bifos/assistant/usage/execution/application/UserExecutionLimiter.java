package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.domain.TurnSlot;
import com.bifos.assistant.deploy.application.port.InterruptibleWork;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.usage.execution.config.UserExecutionProperties;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunLookup;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 한 사용자가 Hermes 에 동시에 맡긴 실행의 수를 센다(ADR-069, {@code docs/features/agent/execution/README.md}).
 *
 * <p>사용자가 쥔 자리는 turn 자리, 원격 종료 확인 자리, 대화 turn 의 루트가 아닌 {@code RUNNING} 실행 줄의 합이다. 판정과
 * 자리 만들기는 사용자 잠금 하나 안에서 한다. turn 자리와 실행 줄을 각자 세고 각자 만들면 두 경로가 나란히 통과해 합이 한도를
 * 넘는다.
 *
 * <p>turn 자리와 잠금은 프로세스 메모리에 둔다. Control Plane 이 한 대라는 전제다. 실행 줄은 데이터베이스에서 세므로, 줄의
 * 상태가 바뀌면 따로 돌려주지 않아도 자리가 빈다.
 *
 * <p>원격 종료 확인 자리도 메모리에만 둔다. 실행 줄을 먼저 끝냈는데 Hermes 에서 그 run 이 끝났는지 모를 때 쥐고, Hermes 가
 * 끝났다거나 그 run 을 모른다고 답하면 돌려준다. 재기동하면 사라진다.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class UserExecutionLimiter implements InterruptibleWork {

    /** Hermes 에 닿지 못해 다시 묻는 간격은 여기까지만 늘린다. */
    private static final Duration MAX_RETRY_INTERVAL = Duration.ofSeconds(5);

    private final LiveProperties<UserExecutionProperties> properties;
    private final AgentExecutionRepository executions;
    private final AgentRuntimes runtimes;
    private final LiveProperties<HermesProperties> hermesProperties;
    private final BackgroundTasks backgroundTasks;

    private final Map<Long, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Map<Long, Integer> turnSlots = new ConcurrentHashMap<>();
    private final Set<Long> backgroundConversations = ConcurrentHashMap.newKeySet();
    private final Map<Long, Set<Long>> remoteEndHolds = new ConcurrentHashMap<>();
    /** 끝났는지 모르는 run 의 실행 번호와 그 run 이 도는 곳의 단위(Hermes profile)다. 실행 공간을 옮겨도 되는지 볼 때 쓴다. */
    private final Map<Long, String> remoteEndUnits = new ConcurrentHashMap<>();


    /**
     * 대화 turn 의 자리를 얻는다.
     *
     * @throws ApiException {@code USER_BUSY}. 쥔 자리가 이미 {@code max-running} 이상이다
     */
    public TurnSlot acquireTurn(Long userId) {
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            int maxRunning = properties.current().maxRunning();
            Usage usage = usage(userId);
            if (usage.total() >= maxRunning) {
                throw reject(userId, "turn", usage, maxRunning);
            }
            return addTurn(userId);
        } finally {
            lock.unlock();
        }
    }


    /** 매일 깨우기의 turn 자리를 얻으며 사용자 대화를 위한 자리를 적어도 하나 남긴다. */
    public TurnSlot acquireBackgroundTurn(Long userId) {
        return acquireBackgroundTurn(userId, null);
    }


    /** 점검 대화를 함께 등록해 그 실행의 위임 자식도 사용자 대화 자리를 남기게 한다. */
    public TurnSlot acquireBackgroundTurn(Long userId, Long conversationId) {
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            UserExecutionProperties settings = properties.current();
            Usage usage = usage(userId);
            if (!backgroundTurnRoom(usage, settings)) {
                throw reject(userId, "background-turn", usage, settings.maxRunning());
            }
            turnSlots.merge(userId, 1, Integer::sum);
            if (conversationId != null) {
                backgroundConversations.add(conversationId);
            }
            return new TurnSlot(() -> releaseTurn(userId, conversationId));
        } finally {
            lock.unlock();
        }
    }


    /** 사용자 대화 자리를 남겨 두고 백그라운드 turn 을 열 수 있는지 본다. */
    public boolean hasBackgroundTurnRoom(Long userId) {
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            return backgroundTurnRoom(usage(userId), properties.current());
        } finally {
            lock.unlock();
        }
    }


    private static boolean backgroundTurnRoom(Usage usage, UserExecutionProperties settings) {
        return usage.total() + 1 + Math.max(1, settings.backgroundReserve()) <= settings.maxRunning();
    }


    /** 그 대화가 현재 매일 깨우기의 turn 자리를 쥐고 있다. */
    public boolean isBackgroundConversation(Long conversationId) {
        return conversationId != null && backgroundConversations.contains(conversationId);
    }


    /** 한도를 보지 않고 turn 자리를 얻는다. 기동 정리 전용이다. 그 turn 은 이미 Hermes 에서 돌고 있어 거절할 수 없다. */
    public TurnSlot acquireRecoveredTurn(Long userId) {
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            return addTurn(userId);
        } finally {
            lock.unlock();
        }
    }


    /**
     * 실행 줄을 만들기 전에 사용자 한도를 보고, 통과하면 같은 잠금 안에서 {@code create} 를 부른다.
     *
     * <p>{@code TURN_ROOT} 는 turn 자리가 이미 그 turn 을 세었으므로 보지 않는다. {@code CHILD} 와 {@code BACKGROUND} 는
     * 줄의 커밋이 잠금 안에서 끝나야 다음 판정이 그 줄을 센다. 그래서 활성 트랜잭션 안에서 부르면 거절한다.
     *
     * @throws ApiException {@code USER_BUSY}. {@code create} 를 부르지 않는다
     * @throws IllegalStateException {@code CHILD} 나 {@code BACKGROUND} 를 활성 트랜잭션 안에서 불렀다
     */
    public <T> T admit(Long userId, ExecutionAdmission admission, Supplier<T> create) {
        return admit(userId, admission, () -> false, create);
    }


    /**
     * {@link #admit(Long, ExecutionAdmission, Supplier)} 와 같고, {@code SUBTASK_DESCENDANT} 면 같은 잠금 안에서 하위 작업 4자리가 찼는지도
     * 본다(docs/features/agent/multi-task-card/design.md 의 「차례 정하기」).
     *
     * @param subtaskSlotsFull 잠금 안에서 부른다. 참이면 거절한다
     */
    public <T> T admit(Long userId, ExecutionAdmission admission, BooleanSupplier subtaskSlotsFull, Supplier<T> create) {
        if (admission == ExecutionAdmission.TURN_ROOT) {
            return create.get();
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                "execution rows for " + admission + " must be created outside a transaction");
        }
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            UserExecutionProperties settings = properties.current();
            Usage usage = usage(userId);
            int reserve = admission == ExecutionAdmission.BACKGROUND_CHILD || admission == ExecutionAdmission.SUBTASK_DESCENDANT
                ? Math.max(1, settings.backgroundReserve())
                : settings.backgroundReserve();
            boolean full;
            if (admission == ExecutionAdmission.CHILD) {
                full = usage.total() >= settings.maxRunning();
            } else {
                full = usage.total() + 1 + reserve > settings.maxRunning()
                    || admission == ExecutionAdmission.SUBTASK_DESCENDANT && subtaskSlotsFull.getAsBoolean();
            }
            if (full) {
                throw reject(userId, admission.name(), usage, settings.maxRunning());
            }
            return create.get();
        } finally {
            lock.unlock();
        }
    }


    /**
     * 그 사용자의 잠금을 쥔 채 {@code work} 를 부른다. 하위 작업 차례 정하기가 4자리를 세고 줄을 바꾸는 일을 손자의 한도 판정과 겹치지 않게
     * 한다. 안에서 Hermes 를 부르거나 기다리지 않는다. 안에서 바꾼 줄은 잠금을 놓기 전에 커밋해야 하므로 활성 트랜잭션 안에서 부르면 거절한다.
     *
     * @throws IllegalStateException 활성 트랜잭션 안에서 불렀다
     */
    public <T> T underUserLock(Long userId, Supplier<T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("work under the user lock must run outside a transaction");
        }
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }


    /** turn 자리가 하나 남았는지 본다. 자리를 만들지 않는다. */
    public boolean hasTurnRoom(Long userId) {
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            return usage(userId).total() < properties.current().maxRunning();
        } finally {
            lock.unlock();
        }
    }


    /** 그 사용자가 지금 쥔 자리 수다. turn 자리, 원격 종료 확인 자리, 대화 turn 의 루트가 아닌 {@code RUNNING} 실행 줄의 합이다. */
    public int used(Long userId) {
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            return usage(userId).total();
        } finally {
            lock.unlock();
        }
    }


    /**
     * 모든 사용자가 지금 쥔 자리의 합이다. 운영 정기 작업이 공유 gateway 를 재시작해도 되는지 볼 때 쓴다(ADR-20261204 / connector-apply).
     *
     * <p>turn 자리, 원격 종료 확인 자리, {@code RUNNING} 실행 줄을 모두 더한다. 대화 turn 의 루트 줄은 turn 자리와 겹쳐 실제보다 많이 세지만,
     * 재기동 뒤 turn 자리 없이 남은 루트 줄도 놓치지 않는다. 많이 세면 재시작이 늦어질 뿐이고 적게 세면 도는 실행을 끊는다. 사용자 잠금을 잡지
     * 않으므로 그 순간의 근사값이다. {@code RUNNING} 줄은 몇 개뿐이라 엔티티로 읽는다.
     *
     * <p>{@code RUNNING} 줄을 메모리 자리보다 먼저 읽는다. 실행을 끝내는 쪽은 원격 종료 확인 자리를 먼저 쥐고 줄을 끝내므로, 줄을 읽은 뒤
     * 자리를 읽으면 그 사이에 넘어간 실행도 한쪽에는 잡힌다. 반대 차례면 둘 다 놓쳐 도는 실행이 있는데 0 을 답할 수 있다.
     */
    public int runningTotal() {
        int rows = executions.findByStatus(ExecutionStatus.RUNNING).size();
        int remote = remoteEndHolds.values().stream().mapToInt(Set::size).sum();
        int turns = turnSlots.values().stream().mapToInt(Integer::intValue).sum();
        return rows + remote + turns;
    }


    /**
     * 배포의 끊길 일을 종류별로 답한다(무중단 배포 스펙 REQ3). 도는 실행 줄, Hermes 에 보낸 중지가 확인되지 않은 실행, 열린 turn 자리다.
     *
     * <p>{@link #runningTotal()} 과 같은 까닭으로 줄을 메모리 자리보다 먼저 읽는다.
     */
    @Override
    public Map<String, Integer> count() {
        int rows = executions.findByStatus(ExecutionStatus.RUNNING).size();
        int remote = remoteEndHolds.values().stream().mapToInt(Set::size).sum();
        int turns = turnSlots.values().stream().mapToInt(Integer::intValue).sum();
        return Map.of("RUNNING_EXECUTIONS", rows, "UNCONFIRMED_STOPS", remote, "OPEN_TURNS", turns);
    }


    /**
     * Hermes 에서 끝났는지 모르는 run 의 자리를 그 run 이 끝날 때까지 쥔다(ADR-069).
     *
     * <p>가상 스레드 하나가 아직 중지를 보내지 않았으면 중지를 한 번 보내고, {@code lookupRun} 이 끝났다거나 그 run 을 모른다고
     * 답할 때까지 묻는다. {@code remote-end-max-wait} 를 넘으면 경고 로그를 남기고 돌려준다. 이 메서드는 그 스레드를 기다리지
     * 않는다.
     *
     * @param runId 비어 있으면 물을 수 없어 쥐지 않는다
     * @param stopAlreadySent 부르는 쪽이 이미 중지를 보냈다. 참이면 다시 보내지 않는다
     */
    public void holdUntilRemoteEnds(
        Long userId,
        Long executionId,
        RuntimeTarget target,
        String runId,
        boolean stopAlreadySent) {
        if (runId == null || runId.isBlank()) {
            return;
        }
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            // 같은 실행을 두 번 쥐지 않는다.
            if (!remoteEndHolds.computeIfAbsent(userId, id -> new HashSet<>()).add(executionId)) {
                return;
            }
            remoteEndUnits.put(executionId, target.unit());
        } finally {
            lock.unlock();
        }
        try {
            backgroundTasks.start(
                "remote-end-" + executionId,
                () -> followRemoteEnd(userId, executionId, target, runId, stopAlreadySent));
        } catch (RuntimeException | Error ex) {
            log.warn("Hermes 에서 끝났는지 확인할 스레드를 띄우지 못해 사용자 자리를 곧바로 돌려준다 executionId={} runId={}", executionId, runId, ex);
            releaseRemoteEnd(userId, executionId);
        }
    }


    /**
     * 그 단위(Hermes profile)에서 끝났는지 아직 확인하지 못한 run 이 있는가. 실행 줄은 이미 닫혔어도 원격 run 이 대기열에 남아 있을 수
     * 있다. {@code remote-end-max-wait} 를 넘겨 포기한 run 은 세지 않는다.
     */
    public boolean holdsUnconfirmedRunOn(String unit) {
        return unit != null && remoteEndUnits.containsValue(unit);
    }


    /** {@link TurnSlot#release()} 가 부른다. 0 이 되면 맵에서 지운다. */
    private void releaseTurn(Long userId, Long backgroundConversationId) {
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            turnSlots.computeIfPresent(userId, (id, count) -> count <= 1 ? null : count - 1);
            if (backgroundConversationId != null) {
                backgroundConversations.remove(backgroundConversationId);
            }
        } finally {
            lock.unlock();
        }
    }


    /** 어느 경우든 끝나면 자리를 돌려준다. */
    private void followRemoteEnd(
        Long userId,
        Long executionId,
        RuntimeTarget target,
        String runId,
        boolean stopAlreadySent) {
        try {
            if (!stopAlreadySent) {
                sendStop(executionId, target, runId);
            }
            awaitRemoteEnd(executionId, target, runId);
        } finally {
            releaseRemoteEnd(userId, executionId);
        }
    }


    /** 보내지 못해도 묻기는 이어 간다. 그 run 이 스스로 끝나면 자리를 돌려줄 수 있다. */
    private void sendStop(Long executionId, RuntimeTarget target, String runId) {
        try {
            runtimes.of(target).stop(target, runId);
        } catch (RuntimeException ex) {
            log.warn("끝났는지 모르는 run 에 중지를 보내지 못했다 executionId={} runId={}", executionId, runId, ex);
        }
    }


    /**
     * Hermes 가 그 run 이 끝났다거나 모른다고 답할 때까지, 또는 상한까지 묻는다.
     *
     * <p>아직 돌면 {@code hermes.poll-interval} 뒤 다시 묻고, 닿지 못하면 간격을 두 배씩 {@link #MAX_RETRY_INTERVAL} 까지
     * 늘린다. 끊기면 곧바로 돌아간다.
     */
    private void awaitRemoteEnd(Long executionId, RuntimeTarget target, String runId) {
        long deadline = System.nanoTime() + remoteEndMaxWait().toNanos();
        Duration pollInterval = hermesProperties.current().pollInterval();
        Duration interval = pollInterval;
        while (true) {
            try {
                RunLookup lookup = runtimes.of(target).lookupRun(target, runId);
                if (lookup.state() != RunLookup.State.RUNNING) {
                    return;
                }
                interval = pollInterval;
            } catch (RuntimeException ex) {
                Duration doubled = interval.multipliedBy(2);
                interval = doubled.compareTo(MAX_RETRY_INTERVAL) > 0 ? MAX_RETRY_INTERVAL : doubled;
                log.warn("끝났는지 모르는 run 을 묻지 못해 다시 묻는다 executionId={} runId={}", executionId, runId, ex);
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                log.warn("Hermes 에서 끝났는지 확인하지 못한 채 사용자 자리를 돌려준다 executionId={} runId={}", executionId, runId);
                return;
            }
            try {
                Thread.sleep(Duration.ofNanos(Math.min(interval.toNanos(), remaining)));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }


    private Duration remoteEndMaxWait() {
        UserExecutionProperties settings = properties.current();
        return settings.remoteEndMaxWait() == null
            ? hermesProperties.current().runTimeout()
            : settings.remoteEndMaxWait();
    }


    /** 모음에서 빼고, 빈 모음은 맵에서 지운다. */
    private void releaseRemoteEnd(Long userId, Long executionId) {
        ReentrantLock lock = lockOf(userId);
        lock.lock();
        try {
            remoteEndHolds.computeIfPresent(userId, (id, held) -> {
                held.remove(executionId);
                return held.isEmpty() ? null : held;
            });
            remoteEndUnits.remove(executionId);
        } finally {
            lock.unlock();
        }
    }


    private ReentrantLock lockOf(Long userId) {
        return locks.computeIfAbsent(userId, id -> new ReentrantLock());
    }


    /** 잠금을 쥔 채 부른다. */
    private TurnSlot addTurn(Long userId) {
        turnSlots.merge(userId, 1, Integer::sum);
        return new TurnSlot(() -> releaseTurn(userId, null));
    }


    /** 잠금을 쥔 채 부른다. */
    private Usage usage(Long userId) {
        int turns = turnSlots.getOrDefault(userId, 0);
        int remote = remoteEndHolds.getOrDefault(userId, Set.of()).size();
        long rows = executions.countRunningOutsideTurns(userId, ExecutionStatus.RUNNING);
        return new Usage(turns, remote, rows);
    }


    private ApiException reject(Long userId, String kind, Usage usage, int maxRunning) {
        log.info(
            "사용자 실행 한도에 닿아 거절했다 userId={} kind={} turnSlots={} remoteEndHolds={} runningRows={} maxRunning={}",
            userId,
            kind,
            usage.turns(),
            usage.remote(),
            usage.rows(),
            maxRunning);
        return new ApiException(ErrorCode.USER_BUSY, "this user has reached the concurrent execution limit");
    }


    /** 한 번 센 세 값이다. 잠금 밖으로 나가지 않는다. */
    private record Usage(int turns, int remote, long rows) {
        int total() {
            return Math.toIntExact(turns + remote + rows);
        }
    }
}
