package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.dto.BrowserQueueView;
import com.bifos.assistant.browser.lock.application.dto.BrowserTurnHold;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 승인한 실행이 브라우저를 쓰기 전에 차례 줄에 선다(docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」). 차례면 바로 실행하고, 아니면
 * "차례가 오면 다시 부를 길" 을 메모리에 두었다가 {@link BrowserTurnGranted} 를 받으면 새 스레드에서 부른다. 승인 길은 이 부품보다 위의 하위 기능에 흩어져
 * 있어 길을 함수로 받는다.
 *
 * <p>기다리는 동안 승인 줄의 상태를 바꾸지 않고 저장하지 않는다. 서버가 다시 뜨면 기다리던 승인을 잃고 카드는 평범한 승인 대기로 돌아간다(스펙 DECISION21).
 * 차례를 청한 때부터 {@code give-up-after} 가 지나면 그 길을 부르지 않고 포기를 알린다. 다시 부른 길은 그 승인이 아직 시작할 수 있는지 스스로 다시 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserQueuedApprovals {

    /** 넘긴 일이 차례를 쥐는 상한이다. 원고 저장의 차례 쥐기 상한과 같다. 지나면 일은 그대로 두고 차례만 놓는다 */
    static final Duration HAND_OFF_MAX = Duration.ofMinutes(15);

    private final BrowserTurns turns;
    private final BrowserTurnSeats seats;
    private final BackgroundTasks backgroundTasks;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final Clock clock;
    private final Map<Slot, Waiting> waiting = new ConcurrentHashMap<>();
    private final Set<Slot> running = ConcurrentHashMap.newKeySet();
    private final Set<Slot> gaveUp = ConcurrentHashMap.newKeySet();
    /** 실행 중에 남은 일을 새 스레드로 넘긴 열쇠다. 그 스레드가 끝날 때 차례를 놓는다 */
    private final Set<Slot> handed = ConcurrentHashMap.newKeySet();
    /** 넘긴 일이 지금 도는 열쇠와 시작한 때다. 그 일 안에서 다시 넘기면 이어서 할 일로 모은다 */
    private final Map<Slot, Instant> handing = new ConcurrentHashMap<>();
    /** 넘긴 일 안에서 다시 넘긴 일이다. 넘긴 일이 끝난 뒤 같은 스레드에서 차례를 쥔 채 차례로 한다 */
    private final Map<Slot, Queue<Runnable>> followUps = new ConcurrentHashMap<>();
    /** 같은 승인 열쇠로 들어오는 요청을 차례로 세우는 잠금이다 */
    private final Map<Slot, ReentrantLock> entering = new ConcurrentHashMap<>();


    /**
     * 승인 열쇠로 차례를 청한다. 차례면 지금 스레드에서 {@code run} 을 부르고 그 결과를 낸다. 아니면 줄에 세우고 비어 있다. 줄에 선 길은 차례가 오면 새
     * 스레드에서 한 번 부르고, 상한이 지나면 부르지 않고 {@code onGaveUp} 을 부른다. 사람 차지 동안에도 줄에 남는다(스펙 DECISION33).
     */
    public <T> Optional<T> enter(Long userId, String key, Supplier<T> run, Runnable onGaveUp) {
        Slot slot = new Slot(userId, key);
        // 같은 승인을 동시에 여러 번 누르면 차례대로 들어온다. 앞 요청이 바로 실행하는 동안 뒤 요청은 기다렸다가 그 결과(이미 결정된 줄)를 본다
        ReentrantLock lock = entering.computeIfAbsent(slot, found -> new ReentrantLock());
        lock.lock();
        try {
            return enterLocked(slot, run, onGaveUp);
        } finally {
            lock.unlock();
            if (!lock.hasQueuedThreads()) {
                entering.remove(slot, lock);
            }
        }
    }


    private <T> Optional<T> enterLocked(Slot slot, Supplier<T> run, Runnable onGaveUp) {
        Long userId = slot.userId();
        String key = slot.key();
        gaveUp.remove(slot);
        // 줄에 선 뒤 다른 스레드가 바로 차례를 주어도 놓치지 않게 먼저 둔다. 같은 승인이 이미 돌고 있으면 그 실행의 차례를 건드리지 않는다
        Waiting entry = new Waiting(run::get, onGaveUp, clock.instant());
        synchronized (running) {
            if (running.contains(slot)) {
                return Optional.empty();
            }
            waiting.put(slot, entry);
        }
        BrowserTurnAnswer answer;
        try {
            answer = requestTurn(userId, key);
        } catch (RuntimeException ex) {
            waiting.remove(slot, entry);
            throw ex;
        }
        synchronized (running) {
            if (!answer.granted() || !waiting.remove(slot, entry)) {
                return Optional.empty();
            }
            running.add(slot);
        }
        try {
            turns.approvalGranted(userId, key);
            return Optional.of(run.get());
        } finally {
            if (!handed.remove(slot)) {
                finish(slot);
            }
        }
    }


    private BrowserTurnAnswer requestTurn(Long userId, String key) {
        Optional<String> origin = turns.approvalOrigin(userId, key);
        boolean human = turns.humanNow(userId, origin.orElse(key));
        boolean multiple = turns.multipleAllowed();
        return turns.change(userId, lines -> multiple
            ? origin.flatMap(lines::seatOf).flatMap(lines::line)
                .orElseThrow(() -> new ApiException(ErrorCode.BROWSER_START_FAILED, "browser approval seat missing"))
            : lines.placeApproval(key, origin), line -> {
                origin.ifPresent(owner -> line.approvalOrigins.put(key, owner));
                line.touch(key);
                line.gaveUp.remove(key);
                BrowserTurnAnswer peeked = line.peekApproval(key, human || turns.lastKnownHuman(userId, line.seatNo), turns.now());
                if (peeked.granted()) {
                    line.holder.used = true;
                }
                return turns.countHeld(line, key, peeked);
            });
    }


    /**
     * 차례를 쥐고 도는 {@code enter} 의 길 안에서 남은 일을 새 스레드로 넘긴다. 차례는 그 스레드가 끝날 때 놓는다. 결정은 요청 안에서 하고 오래 걸리는 실행만
     * 요청 밖에서 하는 길(상품 카드의 결제)이 쓴다.
     */
    public void handOff(Long userId, String key, String name, Runnable task) {
        Slot slot = new Slot(userId, key);
        handed.add(slot);
        // 넘긴 때는 넘기는 쪽에서 적는다. 스레드가 늦게 떠도 상한을 넘긴 때부터 센다
        handing.put(slot, clock.instant());
        try {
            backgroundTasks.start(name, () -> {
                try {
                    task.run();
                } finally {
                    runFollowUps(slot);
                    handing.remove(slot);
                    finish(slot);
                }
            });
        } catch (RuntimeException | Error ex) {
            handed.remove(slot);
            handing.remove(slot);
            throw ex;
        }
    }


    /**
     * 지금 차례를 쥐고 도는 {@code enter} 의 길 안이면 {@link #handOff} 로 남은 일을 넘기고 참이다. 넘긴 일 안에서 부르면 그 일이 끝난 뒤 같은 스레드에서
     * 이어서 하도록 모으고 참이다. 그 열쇠가 돌지 않으면 아무것도 하지 않고 거짓이다. 승인 실행이 커밋한 뒤 이어서 할 일(저장 로그인으로 다시 로그인한 뒤 이어
     * 가기)이 차례를 놓지 않게 한다.
     *
     * <p>{@code running} 은 {@code enter} 가 실행을 시작할 때 넣고 그 길이 끝나거나 넘긴 일이 끝날 때 빼므로, 참이면 이 열쇠의 길이 지금 차례를 쥐고 있다. 확인과
     * 넘기기 사이에 그 길이 끝나는 일은 없다. 이 메서드는 그 길의 스레드(커밋 뒤 사건)나 넘긴 일의 스레드에서만 불린다.
     */
    public boolean handOffIfRunning(Long userId, String key, String name, Runnable task) {
        Slot slot = new Slot(userId, key);
        if (!running.contains(slot)) {
            return false;
        }
        if (handing.containsKey(slot)) {
            followUps.computeIfAbsent(slot, ignored -> new ConcurrentLinkedQueue<>()).add(task);
            return true;
        }
        if (handed.contains(slot)) {
            return false;
        }
        handOff(userId, key, name, task);
        return true;
    }


    /** 넘긴 일 안에서 모은 일을 차례로 한다. 하나가 실패해도 나머지를 한다. */
    private void runFollowUps(Slot slot) {
        Queue<Runnable> queued = followUps.get(slot);
        Runnable next;
        while (queued != null && (next = queued.poll()) != null) {
            try {
                next.run();
            } catch (RuntimeException ex) {
                log.warn("넘긴 승인 실행의 이어서 할 일이 실패했다 kind={}", ex.getClass().getSimpleName());
            }
        }
        followUps.remove(slot);
    }


    /** 그 승인 열쇠의 길이 차례를 쥐고 도는가. 넘긴 일이 도는 동안도 참이다. */
    public boolean running(Long userId, String key) {
        return running.contains(new Slot(userId, key));
    }


    /** 그 승인 열쇠가 줄에서 기다리거나 실행 중인가. 차례 줄이 열쇠의 상태를 물을 때 쓴다. */
    public boolean active(Long userId, String key) {
        Slot slot = new Slot(userId, key);
        return waiting.containsKey(slot) || running.contains(slot);
    }


    /** 승인 줄 응답의 {@code browserQueue} 다. 기다리지도 포기하지도 않았으면 비어 있다. */
    public Optional<BrowserQueueView> state(Long userId, String key) {
        Slot slot = new Slot(userId, key);
        if (waiting.containsKey(slot)) {
            return Optional.of(BrowserQueueView.queued(turns.ahead(userId, key).orElse(0)));
        }
        return gaveUp.contains(slot) ? Optional.of(BrowserQueueView.gaveUp()) : Optional.empty();
    }


    /** 차례가 기다리던 승인에 왔으면 새 스레드에서 그 길을 부른다. 차례를 넘긴 쪽의 잠금과 트랜잭션 밖에서 하려는 것이다. */
    @EventListener
    public void onGranted(BrowserTurnGranted granted) {
        Slot slot = new Slot(granted.userId(), granted.holderKey());
        Waiting entry;
        synchronized (running) {
            entry = waiting.remove(slot);
            if (entry == null) {
                return;
            }
            running.add(slot);
        }
        try {
            backgroundTasks.start("browser-approval", () -> runQueued(slot, entry));
        } catch (RuntimeException | Error ex) {
            log.warn("브라우저 차례가 온 승인을 실행할 스레드를 띄우지 못했다 kind={}", ex.getClass().getSimpleName());
            finish(slot);
        }
    }


    /** 상한이 지난 기다리는 승인을 줄에서 빼고 포기를 알린다. 넘긴 일이 {@link #HAND_OFF_MAX} 를 넘겨 돌면 차례를 놓는다. */
    @Scheduled(fixedDelayString = "${assistant.browser-turn.sweep-delay:15s}", initialDelayString = "${assistant.browser-turn.sweep-delay:15s}")
    public void sweep() {
        Instant handOffLimit = clock.instant().minus(HAND_OFF_MAX);
        handing.forEach((slot, since) -> {
            if (since.isBefore(handOffLimit) && running.contains(slot)) {
                log.warn("넘긴 승인 실행이 상한을 넘겨 브라우저 차례를 놓는다");
                finish(slot);
            }
        });
        Instant limit = clock.instant().minus(properties.current().giveUpAfter());
        for (Map.Entry<Slot, Waiting> found : List.copyOf(waiting.entrySet())) {
            Slot slot = found.getKey();
            if ((found.getValue().at().isAfter(limit) && !seats.gaveUp(slot.userId(), slot.key())) || !waiting.remove(slot, found.getValue())) {
                continue;
            }
            seats.giveUp(slot.userId(), slot.key());
            gaveUp.add(slot);
            try {
                found.getValue().onGaveUp().run();
            } catch (RuntimeException ex) {
                log.warn("브라우저 차례를 포기한 승인의 알림이 실패했다 kind={}", ex.getClass().getSimpleName());
            }
        }
    }


    private void runQueued(Slot slot, Waiting entry) {
        boolean requeued = false;
        try {
            boolean held = turns.change(slot.userId(), slot.key(), line -> {
                if (!line.holds(slot.key())) {
                    return false;
                }
                line.holder.seat = false;
                line.holder.used = true;
                return true;
            });
            if (!held) {
                // 차례와 실행 사이에 사람이 가져가 맡아 둔 자리로 갔다. 다시 차례가 오기를 기다린다. 이 호출은 더 실행하지 않으므로 끝에서 정리하지 않는다.
                // 정리하면 그사이 다시 차례를 받아 시작한 실행의 차례를 놓는다
                requeued = true;
                synchronized (running) {
                    running.remove(slot);
                    waiting.putIfAbsent(slot, entry);
                }
                // 다시 줄에 넣기 전에 사람 차지가 끝나 차례가 다시 왔으면 그 사건을 놓쳤다. 이미 쥐었으면 지금 시작한다
                if (turns.usable(slot.userId(), slot.key())) {
                    onGranted(new BrowserTurnGranted(slot.userId(), slot.key()));
                }
                return;
            }
            turns.approvalGranted(slot.userId(), slot.key());
            entry.run().run();
        } catch (RuntimeException ex) {
            log.warn("브라우저 차례가 온 승인의 실행이 실패했다 kind={}", ex.getClass().getSimpleName());
        } finally {
            // 넘긴 일이 먼저 끝나 running 에서 빠졌어도 넘긴 표시는 지운다. 남기면 같은 승인의 다음 실행이 넘긴 줄 알고 차례를 놓지 않는다
            if (!requeued && !handed.remove(slot) && running.contains(slot)) {
                finish(slot);
            }
        }
    }


    /** 실행이 끝났다. 쥔 차례를 놓고 줄에서 뺀다. */
    private void finish(Slot slot) {
        boolean cleanup = turns.change(slot.userId(), slot.key(), line -> {
            boolean owned = line.holds(slot.key()) || line.reserved.containsKey(slot.key());
            if (line.holds(slot.key())) {
                line.holder = null;
            }
            String origin = line.approvalOrigins.remove(slot.key());
            if (origin != null && line.reserved.containsKey(origin)) {
                // 승인을 기다리던 일이 브라우저를 다시 받으면 풀린다. 여기서는 놓아 줄 쪽이 없다
                line.holdForResume(origin, BrowserTurnHold.Kind.UNTIL_USED, clock.instant());
            }
            line.approvals.remove(slot.key());
            // 실행 중에 카드가 열려 맡아 둔 자리로 갔다가 끝났으면 그 자리와 이어 가기 표시도 지운다. 남기면 사람 차지가 끝날 때 끝난 열쇠가 다시 차례를 받는다
            line.reserved.remove(slot.key());
            line.resuming.remove(slot.key());
            line.forget(slot.key());
            if (owned && line.holder == null && line.reserved.isEmpty()) {
                line.cleanupPending = true;
                return true;
            }
            return false;
        });
        synchronized (running) {
            running.remove(slot);
        }
        if (cleanup) {
            try {
                turns.refresh(slot.userId());
            } catch (RuntimeException ex) {
                log.warn("승인이 끝난 뒤 브라우저 창 정리에 실패했다 kind={}", ex.getClass().getSimpleName());
            }
        }
    }


    private record Slot(Long userId, String key) {
    }

    private record Waiting(Runnable run, Runnable onGaveUp, Instant at) {
    }
}
