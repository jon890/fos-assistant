package com.bifos.assistant.browser.lock.application;

import java.util.function.Supplier;
import java.util.concurrent.ConcurrentHashMap;
import java.util.HashSet;
import java.util.Set;
import com.bifos.assistant.browser.application.dto.BrowserSeatVacated;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.BrowserSeats;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.annotation.PostConstruct;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 일마다 브라우저 자리를 나눠 주고, 한 브라우저를 한 번에 한쪽만 조작하게 하는 줄이다(docs/features/browser/browser-per-subtask/design.md 의 「배정과
 * 대기」).
 *
 * <p>자리가 모자라면 먼저 청한 일부터 받는다. 자기 몫이 찬 사용자의 일은 건너뛴다. 처음 청한 때부터 {@code give-up-after} 가 지나면 포기한다. 자리는 그 일이
 * 끝날 때까지 지키고, 사람의 답을 기다리는 동안에도 놓지 않는다. 일이 끝났는지는 {@link BrowserTurnHolders} 에 묻는다.
 *
 * <p>배정은 {@link #lock} 하나로 차례대로 한다. 이 잠금 안에서는 자리 줄을 쓰는 짧은 트랜잭션만 열고, 상태를 묻거나 컨테이너를 끄는 일은 잠금 밖에서 한다.
 * 활성 트랜잭션 안에서는 청하기와 {@link #refresh} 를 부르지 않는다. 메모리만 보는 조회는 어디서나 부른다. 서버가 다시 뜨면 배정은 자리 줄에서 되찾고, 기다리던
 * 하위 작업은 {@code orchestration} 이 다시 세운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserTurns {

    /** 사람 차지를 읽는 사이 카드가 바뀌면 다시 읽는 횟수의 상한이다. */
    private static final int MAX_READS = 3;
    private final BrowserSeats seats;
    private final BrowserHumanCharge charge;
    private final BrowserTurnHolders holders;
    private final ApplicationEventPublisher events;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final Clock clock;
    /** 화면과 켜기 쪽 빈이 이 줄에 기대므로 늦게 받는다. */
    private final ObjectProvider<BrowserScreens> screens;
    private final ObjectProvider<UserBrowserService> browsers;
    private final BackgroundTasks tasks;
    private final Map<BrowserKey, BrowserWorkLine> lines = new HashMap<>();
    /** 모든 사이트에서 로그아웃하는 중인 사용자다. 그동안 새 자리를 주지 않는다. */
    private final Set<Long> loggingOut = new HashSet<>();
    /** 실행 줄 없이 서버가 시작한 일이다. {@link BrowserTurnHolders} 가 모르므로 여기서 일하는 중으로 본다. */
    private final Set<BrowserKey> occupied = ConcurrentHashMap.newKeySet();
    /** 사람이 원격 화면에 마지막으로 입력한 시각이다. 카드가 닫혀도 자리를 비울 때까지 남긴다. */
    private final Map<BrowserKey, Instant> humanInputs = new ConcurrentHashMap<>();
    /** 지금 비우고 있는 자리다. */
    private final Set<BrowserKey> vacating = ConcurrentHashMap.newKeySet();
    private final Object lock = new Object();
    private long changes;


    /** 서버가 다시 뜨기 전에 배정한 자리를 되찾는다. 살아 있는 일인지는 첫 훑기가 본다. */
    @PostConstruct
    void restore() {
        synchronized (lock) {
            for (BrowserKey browserKey : seats.assigned()) {
                BrowserWorkLine line = line(browserKey);
                line.seated(clock.instant());
                line.used = true;
            }
        }
    }


    /**
     * 비서 일이 브라우저를 쓰기 직전에 청한다. 쓸 수 있으면 쓴 것으로 적고, 아니면 줄에 세운다.
     *
     * @param parks 쓸 수 없으면 실행을 멈췄다가 다시 실행하는 쪽(하위 작업)인가. 그렇다면 막혔다고 적는다
     */
    public BrowserTurnAnswer request(BrowserKey browserKey, boolean parks) {
        for (int read = 1;; read++) {
            boolean human = charge.cached(browserKey).human();
            BrowserTurnAnswer answer = request(browserKey, parks, human);
            // 읽은 뒤 줄을 잠그기 전에 카드가 열리거나 닫혔으면 옛 답으로 조작하거나 넘겼다고 답하지 않는다
            if (read == MAX_READS || charge.cached(browserKey).human() == human) {
                return answer;
            }
        }
    }


    private BrowserTurnAnswer request(BrowserKey browserKey, boolean parks, boolean human) {
        List<Granted> granted = new ArrayList<>();
        BrowserTurnAnswer answer;
        boolean entered = false;
        synchronized (lock) {
            BrowserWorkLine line = touch(browserKey);
            line.parks |= parks;
            line.resumingAt = null;
            answer = ask(line, human, granted);
            if (answer.granted()) {
                entered = !line.works();
                line.actor = browserKey.work();
                line.used = true;
                line.blocked = false;
                line.waitingSince = null;
            } else if (parks && answer.reason() == BrowserTurnReason.OTHER) {
                line.blocked = true;
            }
        }
        publish(granted);
        if (entered) {
            try {
                enter(browserKey, browserKey.work());
            } catch (RuntimeException ex) {
                // 조작을 시작하지 못했다. 쥔 채로 두면 다음 청하기가 이미 쓰는 중으로 보아 앞 입력과 사람 차지를 확인하지 않는다
                release(browserKey);
                throw ex;
            }
        }
        return answer;
    }


    /** 쓸 수 있을 때까지 {@code max} 안에서 기다린다. 쓴 것으로 적지 않는다. 기다린 시간은 벽시계가 아니라 흐른 시간으로 센다. */
    public BrowserTurnAnswer await(BrowserKey browserKey, Duration max) {
        long deadline = System.nanoTime() + max.toNanos();
        int stale = 0;
        while (true) {
            boolean human = charge.cached(browserKey).human();
            List<Granted> granted = new ArrayList<>();
            BrowserTurnAnswer answer;
            synchronized (lock) {
                answer = ask(touch(browserKey), human, granted);
                long left = (deadline - System.nanoTime()) / 1_000_000;
                if (granted.isEmpty() && answer.reason() == BrowserTurnReason.OTHER && left > 0) {
                    try {
                        lock.wait(left);
                        continue;
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return answer;
                    }
                }
            }
            publish(granted);
            // 줄 앞의 다른 일에 자리를 줬으면 알린 뒤 이어서 기다린다. 사람 차지를 읽은 뒤 카드가 끝났으면 다시 본다
            if (answer.reason() == BrowserTurnReason.OTHER && !granted.isEmpty() && deadline > System.nanoTime()
                || answer.reason() == BrowserTurnReason.HANDED && ++stale < MAX_READS && !charge.cached(browserKey).human()) {
                continue;
            }
            return answer;
        }
    }


    /**
     * 승인한 실행이 그 일의 브라우저를 청한다. 비서 일이 조작을 마쳤고 앞선 승인이 없으면 바로 받는다. 받지 못하면 줄에 서고, 받을 때
     * {@link BrowserTurnGranted} 를 낸다.
     */
    BrowserTurnAnswer requestApproval(BrowserKey browserKey, String key) {
        Observed seen = observe(browserKey);
        List<Granted> granted = new ArrayList<>();
        BrowserTurnAnswer answer;
        synchronized (lock) {
            BrowserWorkLine line = touch(browserKey);
            line.human = seen.human();
            settle(line, seen);
            if (!line.assigned) {
                line.waitFrom(clock.instant());
                line.gaveUp = false;
                promoteFor(line, granted);
            }
            if (line.freeForWork() && !line.works() && !seen.human() && (line.approvals.isEmpty() || line.approvals.iterator().next().equals(key))) {
                line.approvals.remove(key);
                line.actor = key;
                line.used = true;
                line.waitingSince = null;
                answer = BrowserTurnAnswer.GRANTED;
            } else if (key.equals(line.actor)) {
                answer = BrowserTurnAnswer.GRANTED;
            } else {
                line.approvals.add(key);
                answer = seen.human() ? BrowserTurnAnswer.refused(BrowserTurnReason.HANDED, 0)
                    : BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, line.assigned ? 0 : aheadOf(line));
            }
        }
        publish(granted);
        return answer;
    }


    /** 승인한 실행이 받은 조작을 시작하기 직전에 부른다. 사람이 보내던 입력이 끝나기를 기다린다. 그사이 바뀌었으면 {@code BROWSER_START_FAILED} 다. */
    void approvalEntered(BrowserKey browserKey, String key) {
        enter(browserKey, key);
    }


    /** 승인한 실행이 끝났거나 포기했다. 기다리던 승인이나 비서 일이 이어서 받는다. */
    void leaveApproval(BrowserKey browserKey, String key) {
        List<Granted> granted = new ArrayList<>();
        synchronized (lock) {
            BrowserWorkLine line = lines.get(browserKey);
            if (line == null) {
                return;
            }
            touch(browserKey);
            line.approvals.remove(key);
            if (key.equals(line.actor)) {
                line.actor = null;
                next(line, granted);
            }
            lock.notifyAll();
        }
        publish(granted);
        refresh(browserKey);
    }


    /** 비서 일이 조작을 마치고 승인을 기다린다. 자리는 지키고 조작만 놓는다. */
    public void release(BrowserKey browserKey) {
        List<Granted> granted = new ArrayList<>();
        synchronized (lock) {
            BrowserWorkLine line = lines.get(browserKey);
            if (line != null && line.works()) {
                touch(browserKey);
                line.actor = null;
                next(line, granted);
                lock.notifyAll();
            }
        }
        publish(granted);
    }


    /** 그 브라우저를 지금 조작하는 쪽의 키다. 아무도 조작하지 않으면 비어 있다. 원격 화면이 입력마다 읽는다. */
    public Optional<String> actor(BrowserKey browserKey) {
        synchronized (lock) {
            return Optional.ofNullable(lines.get(browserKey)).map(line -> line.actor);
        }
    }


    void humanInput(BrowserKey browserKey) {
        humanInputs.put(browserKey, clock.instant());
    }


    /** 사람이 원격 화면에 마지막으로 입력한 시각이다. 없으면 빈 값이다. */
    Optional<Instant> lastHumanInput(BrowserKey browserKey) {
        return Optional.ofNullable(humanInputs.get(browserKey));
    }


    /** 비서 일이 지금 이어서 쓸 수 있는가. 쓴 것으로 적지 않는다. */
    public boolean usable(BrowserKey browserKey) {
        synchronized (lock) {
            BrowserWorkLine line = lines.get(browserKey);
            return line != null && line.freeForWork();
        }
    }


    /** 그 일이 막힌 뒤 브라우저 호출이 통과한 적이 없는가. 하위 작업을 브라우저 대기로 옮길지와 이어 갈 글을 정한다. */
    public boolean blocked(BrowserKey browserKey) {
        synchronized (lock) {
            BrowserWorkLine line = lines.get(browserKey);
            return line != null && line.blocked;
        }
    }


    /** 막혔다는 표시를 지우고 막혔었는지 답한다. 브라우저 대기에서 이어 가는 실행이 시작할 때 부른다. */
    public boolean takeBlocked(BrowserKey browserKey) {
        synchronized (lock) {
            BrowserWorkLine line = lines.get(browserKey);
            boolean blocked = line != null && line.blocked;
            if (blocked) {
                line.blocked = false;
            }
            return blocked;
        }
    }


    /** 자리를 기다리는 줄에서 앞에 선 일의 수다. 자리를 받았으면 0, 줄에 없으면 비어 있다. */
    public Optional<Integer> ahead(BrowserKey browserKey) {
        synchronized (lock) {
            BrowserWorkLine line = lines.get(browserKey);
            if (line == null || (!line.assigned && line.waitingSince == null)) {
                return Optional.empty();
            }
            return Optional.of(line.assigned ? 0 : aheadOf(line));
        }
    }


    public boolean gaveUp(BrowserKey browserKey) {
        synchronized (lock) {
            BrowserWorkLine line = lines.get(browserKey);
            return line != null && line.gaveUp;
        }
    }


    /** 자리나 조작 차례를 처음 청한 때다. 기다리지 않으면 비어 있다. */
    public Optional<Instant> waitingSince(BrowserKey browserKey) {
        synchronized (lock) {
            return Optional.ofNullable(lines.get(browserKey)).map(line -> line.waitingSince);
        }
    }


    /** 너무 오래 기다린 일이 포기한다. 받은 자리가 있으면 놓지 않고 다시 청하지만 않는다. */
    public void giveUp(BrowserKey browserKey) {
        synchronized (lock) {
            giveUp(touch(browserKey));
            lock.notifyAll();
        }
    }


    /**
     * 브라우저 대기 하위 작업을 줄에 남긴다. 줄에 없으면(서버가 다시 떴다) 멈춘 때부터 기다린 것으로 다시 세우고, 그때부터 {@code give-up-after} 가 지났으면
     * 포기한다.
     */
    public void keepBlocked(BrowserKey browserKey, Instant blockedAt) {
        List<Granted> granted = new ArrayList<>();
        synchronized (lock) {
            BrowserWorkLine line = touch(browserKey);
            line.parks = true;
            if (line.assigned || line.gaveUp) {
                return;
            }
            line.blocked = true;
            if (blockedAt != null && (line.waitingSince == null || blockedAt.isBefore(line.waitingSince))) {
                line.waitingSince = blockedAt;
            }
            line.waitFrom(clock.instant());
            if (expired(line)) {
                giveUp(line);
            } else {
                promote(granted);
            }
            lock.notifyAll();
        }
        publish(granted);
    }


    /**
     * 사람이 카드를 닫고 이어 갈 실행을 만드는 동안 그 일의 자리를 지키거나 푼다. 처리가 죽어도 {@code resume-hold} 가 지나면 풀린다.
     */
    public void holdForResume(BrowserKey browserKey, boolean held) {
        synchronized (lock) {
            BrowserWorkLine line = lines.get(browserKey);
            if (line != null && line.assigned) {
                line.resumingAt = held ? clock.instant() : null;
                touch(browserKey);
            }
        }
    }


    /**
     * 그 일의 상태를 다시 보고 자리를 지키거나 돌려준다. turn 이 닫히거나 하위 작업이 멈춘 뒤, 카드가 바뀐 뒤와 주기마다 부른다. 상태를 묻는 동안은 잠그지 않는다.
     */
    public void refresh(BrowserKey browserKey) {
        synchronized (lock) {
            if (!lines.containsKey(browserKey)) {
                return;
            }
        }
        charge.refresh(browserKey);
        Observed seen = observe(browserKey);
        if (seen.lost()) {
            vacated(browserKey, seen.since());
            return;
        }
        List<Granted> granted = new ArrayList<>();
        // 트랜잭션이나 그 커밋 뒤 처리 안에서는 컨테이너를 끄고 자리 줄을 저장할 수 없다. 다른 스레드가 상태를 다시 읽고 비운다
        boolean later = TransactionSynchronizationManager.isSynchronizationActive();
        boolean close;
        synchronized (lock) {
            BrowserWorkLine line = lines.get(browserKey);
            if (line == null) {
                return;
            }
            line.human = seen.human();
            settle(line, seen);
            close = finished(line, seen);
            if (close && !later && line.touched <= seen.since() && seen.state() == HolderState.GONE) {
                // 받은 자리를 쓰지 않고 끝난 일은 처음 청한 때가 남아 있다. 지우지 않으면 비운 자리를 그 일이 먼저 온 순서로 다시 받는다
                line.stopWaiting();
            }
            close |= unused(line);
            if (close && later) {
                close = false;
            } else if (close) {
                line.closing = true;
            } else {
                later = false;
                next(line, granted);
            }
            if (line.empty()) {
                lines.remove(browserKey);
            }
            promote(granted);
            lock.notifyAll();
        }
        publish(granted);
        if (close) {
            close(browserKey);
        } else if (later) {
            tasks.start("browser-seat-close", () -> refreshQuietly(browserKey));
        }
    }


    /**
     * 그 사용자에게 새 자리를 주지 않는 동안 {@code work} 를 한다. 끝나면 기다리던 일에 다시 준다.
     *
     * @throws ApiException 이미 다른 요청이 하고 있으면 {@code BROWSER_BUSY}
     */
    public void withoutSeats(Long userId, Runnable work) {
        synchronized (lock) {
            if (!loggingOut.add(userId)) {
                throw new ApiException(ErrorCode.BROWSER_BUSY, "user browser is logging out");
            }
        }
        List<Granted> granted = new ArrayList<>();
        try {
            work.run();
        } finally {
            synchronized (lock) {
                loggingOut.remove(userId);
                promote(granted);
                lock.notifyAll();
            }
            publish(granted);
        }
    }


    /** 그 사용자가 모든 사이트에서 로그아웃하는 중인가. 구매를 제출하기 직전에 본다. */
    public boolean loggingOut(Long userId) {
        synchronized (lock) {
            return loggingOut.contains(userId);
        }
    }


    /** 그 사용자의 모든 일을 다시 본다. */
    public void refreshUser(Long userId) {
        keys().stream().filter(browserKey -> browserKey.userId().equals(userId)).forEach(this::refreshQuietly);
    }


    @Scheduled(fixedDelayString = "${assistant.browser-turn.sweep-delay:15s}", initialDelayString = "${assistant.browser-turn.sweep-delay:15s}")
    public void sweep() {
        keys().forEach(this::refreshQuietly);
    }


    /** 카드가 열리거나 닫혔다. 그 일의 줄을 다시 본다. */
    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        refreshQuietly(event.browserKey());
    }


    /**
     * 실행 줄 없이 서버가 시작한 일이 자리를 받아 {@code work} 를 하고, 끝나면 자리를 비운다. 하는 동안은 일하는 중으로 본다.
     *
     * @throws ApiException {@code max} 안에 자리를 받지 못하면 {@code BROWSER_CAPACITY}
     */
    public <T> T occupy(BrowserKey browserKey, Duration max, Supplier<T> work) {
        occupied.add(browserKey);
        try {
            if (!await(browserKey, max).granted() || !request(browserKey, false).granted()) {
                throw new ApiException(ErrorCode.BROWSER_CAPACITY, "no browser seat for the server job");
            }
            return work.get();
        } finally {
            occupied.remove(browserKey);
            refresh(browserKey);
        }
    }


    /** 자리를 비웠다. 기다리는 다음 일에 준다. 그 일이 다시 청하면 새 자리를 빈 화면으로 받는다. */
    @EventListener
    public void onVacated(BrowserSeatVacated event) {
        vacated(event.browserKey(), Long.MAX_VALUE);
    }


    /** @param since 이 번호 뒤에 손댄 줄은 두고 다음 훑기에서 다시 본다 */
    private void vacated(BrowserKey browserKey, long since) {
        charge.forget(browserKey);
        List<Granted> granted = new ArrayList<>();
        synchronized (lock) {
            BrowserWorkLine line = lines.get(browserKey);
            if (line != null && line.touched <= since) {
                touch(browserKey);
                line.unseated();
                humanInputs.remove(browserKey);
                if (!line.approvals.isEmpty()) {
                    line.waitFrom(clock.instant());
                }
                if (line.empty()) {
                    lines.remove(browserKey);
                }
            }
            promote(granted);
            lock.notifyAll();
        }
        publish(granted);
    }


    private void close(BrowserKey browserKey) {
        if (!vacating.add(browserKey)) {
            // 비우는 도중에 낸 사건이나 훑기가 같은 자리를 다시 비우려 한다
            return;
        }
        try {
            browsers.getObject().vacate(browserKey);
        } catch (RuntimeException ex) {
            // 비우지 못한 자리는 다시 배정하지 않고 상한에 센다. 다음 훑기가 다시 비운다
            log.warn("browser seat close failed userId={} kind={}", browserKey.userId(), ex.getClass().getSimpleName());
        } finally {
            vacating.remove(browserKey);
        }
    }


    private BrowserTurnAnswer ask(BrowserWorkLine line, boolean human, List<Granted> granted) {
        if (line.gaveUp) {
            return BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0);
        }
        if (!line.assigned) {
            line.waitFrom(clock.instant());
            promoteFor(line, granted);
        }
        // 서버를 다시 띄운 뒤에는 줄이 배정을 모를 수 있다. 배정한 뒤에 본다
        if (human && line.assigned) {
            return BrowserTurnAnswer.refused(BrowserTurnReason.HANDED, 0);
        }
        if (line.freeForWork()) {
            return BrowserTurnAnswer.GRANTED;
        }
        line.waitFrom(clock.instant());
        line.offered = false;
        return BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, line.assigned ? 0 : aheadOf(line));
    }


    /** 기다리는 일에 먼저 온 순서로 자리를 준다. 자기 몫이 찬 사용자의 일은 건너뛴다. */
    private void promote(List<Granted> granted) {
        for (BrowserWorkLine line : waiting()) {
            if (expired(line)) {
                giveUp(line);
            } else if (!loggingOut.contains(line.browserKey.userId()) && seats.assign(line.browserKey)) {
                line.seated(clock.instant());
                next(line, granted);
                // 다른 일이 청하다가 자리를 준 것이면 그 일의 기다리는 도구를 깨운다
                lock.notifyAll();
            }
        }
    }


    /** 지금 청한 일은 답으로 받은 것을 안다. 그 일에는 자리가 났다는 알림을 내지 않는다. */
    private void promoteFor(BrowserWorkLine asking, List<Granted> granted) {
        promote(granted);
        granted.removeIf(each -> each.browserKey().equals(asking.browserKey) && each.key().equals(asking.browserKey.work()));
    }


    /** 비어 있는 조작 차례를 기다리던 승인이나 멈춘 비서 일에 준다. */
    private void next(BrowserWorkLine line, List<Granted> granted) {
        Optional<String> approval = line.nextApproval();
        if (approval.isPresent()) {
            line.waitingSince = null;
            granted.add(new Granted(line.browserKey, approval.get()));
        } else if (line.freeForWork() && !line.human && line.actor == null && line.waitingSince != null && !line.offered) {
            // 처음 청한 때는 실제로 쓸 때 지운다. 쓰지 못하고 넘기면 그때부터 다시 센다
            line.offered = true;
            granted.add(new Granted(line.browserKey, line.browserKey.work()));
        }
    }


    /** 상태를 읽는 동안 다시 청한 줄은 건드리지 않는다. 이어서 쓰는 일을 옛 상태로 놓지 않는다. */
    private void settle(BrowserWorkLine line, Observed seen) {
        if (line.touched > seen.since() || seen.state() == HolderState.ACTIVE) {
            return;
        }
        if (line.works()) {
            line.actor = null;
        }
        if (seen.state() == HolderState.GONE && line.approvals.isEmpty() && !line.assigned) {
            line.stopWaiting();
        }
    }


    private boolean finished(BrowserWorkLine line, Observed seen) {
        if (!line.assigned) {
            return false;
        }
        if (line.closing) {
            return true;
        }
        boolean resuming = line.resumingAt != null && line.resumingAt.plus(properties.current().resumeHold()).isAfter(clock.instant());
        return line.touched <= seen.since() && seen.state() == HolderState.GONE && !seen.human() && !resuming && line.actor == null && line.approvals.isEmpty();
    }


    /** 받은 자리를 시간 안에 쓰지 않아 돌려줄 일인가. 처음 청한 때는 그대로 두고 지금 기다리는 일들 뒤에 다시 선다. */
    private boolean unused(BrowserWorkLine line) {
        if (!line.assigned || line.used) {
            return false;
        }
        Duration hold = line.parks ? properties.current().subtaskStartHold() : properties.current().grantHold();
        if (line.grantedAt.plus(hold).isAfter(clock.instant())) {
            return false;
        }
        if (line.parks && waiting().isEmpty()) {
            // 넘겨받을 일이 없다. 실행 자리가 날 때까지 그대로 둔다
            line.grantedAt = clock.instant();
            return false;
        }
        line.passedAt = clock.instant();
        return true;
    }


    private List<BrowserWorkLine> waiting() {
        return lines.values().stream().filter(BrowserWorkLine::waitsForSeat)
            .sorted(Comparator.comparing(BrowserWorkLine::order).thenComparing(line -> line.browserKey.work())).toList();
    }


    private int aheadOf(BrowserWorkLine line) {
        return Math.max(0, waiting().indexOf(line));
    }


    private boolean expired(BrowserWorkLine line) {
        return !line.waitingSince.plus(properties.current().giveUpAfter()).isAfter(clock.instant());
    }


    private static void giveUp(BrowserWorkLine line) {
        line.gaveUp = true;
        line.waitingSince = null;
        line.blocked = false;
    }


    private void enter(BrowserKey browserKey, String key) {
        screens.getObject().awaitInputs(browserKey);
        if (!actor(browserKey).filter(key::equals).isPresent() || charge.human(browserKey)) {
            throw new ApiException(ErrorCode.BROWSER_START_FAILED, "browser turn changed");
        }
    }


    private BrowserWorkLine line(BrowserKey browserKey) {
        return lines.computeIfAbsent(browserKey, BrowserWorkLine::new);
    }


    private BrowserWorkLine touch(BrowserKey browserKey) {
        BrowserWorkLine line = line(browserKey);
        line.touched = ++changes;
        return line;
    }


    private List<BrowserKey> keys() {
        synchronized (lock) {
            return List.copyOf(lines.keySet());
        }
    }


    private void refreshQuietly(BrowserKey browserKey) {
        try {
            refresh(browserKey);
        } catch (RuntimeException ex) {
            log.warn("browser turn refresh failed userId={} kind={}", browserKey.userId(), ex.getClass().getSimpleName());
        }
    }


    /** 그 일의 상태와 사람 차지를 잠금 밖에서 읽는다. 읽지 못하면 쓰는 중으로 보고 자리를 놓지 않는다. */
    private Observed observe(BrowserKey browserKey) {
        long since;
        boolean assigned;
        synchronized (lock) {
            since = changes;
            BrowserWorkLine line = lines.get(browserKey);
            assigned = line != null && line.assigned;
        }
        try {
            boolean human = charge.human(browserKey);
            return new Observed(since, occupied.contains(browserKey) ? HolderState.ACTIVE : holders.state(browserKey, charge.cached(browserKey)), human, assigned && !seats.holds(browserKey));
        } catch (RuntimeException ex) {
            log.warn("browser turn holder state failed userId={} kind={}", browserKey.userId(), ex.getClass().getSimpleName());
            return new Observed(since, HolderState.ACTIVE, true, false);
        }
    }


    private void publish(List<Granted> granted) {
        for (Granted next : granted) {
            try {
                events.publishEvent(new BrowserTurnGranted(next.browserKey(), next.key()));
            } catch (RuntimeException ex) {
                log.warn("browser turn event failed userId={} kind={}", next.browserKey().userId(), ex.getClass().getSimpleName());
            }
        }
    }


    private record Granted(BrowserKey browserKey, String key) {
    }

    /** @param lost 줄은 자리를 받은 것으로 알지만 자리 줄이 이미 비었다. 정리 트랜잭션 안에서 비운 자리다 */
    private record Observed(long since, HolderState state, boolean human, boolean lost) {
    }
}
