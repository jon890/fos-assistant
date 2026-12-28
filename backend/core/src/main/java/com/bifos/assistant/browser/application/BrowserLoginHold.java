package com.bifos.assistant.browser.application;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import com.bifos.assistant.browser.domain.BrowserSeatMap;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.google.common.collect.MapMaker;
import com.google.common.util.concurrent.Striped;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.lang.ref.Reference;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Lock;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Control Plane 이 로그인 칸에 넣는 동안 그 브라우저의 플러그인 중계를 막는 잠금이다(docs/features/browser/in-chat-login/design.md 의 「PR1
 * 로그인 탭과 잠금」, 설계 DECISION5).
 *
 * <p>잡는 순간 등록된 중계 연결을 모두 닫고, 놓을 때까지 새 중계 요청은 {@code BROWSER_LOGIN_BUSY} 로 거절된다. 플러그인이 사람 잠금(423,
 * 4423)으로 읽지 않게 사람 잠금과 다른 신호다. 잠금은 JVM 메모리에 두고 Control Plane 이 다시 뜨면 사라진다. 사람이 쓰는 원격 화면과 에이전트
 * 도구는 이 잠금이 닫지 않는다.
 *
 * <p>로그인 탭은 {@link #guard} 로 지킨다. 지키는 탭은 에이전트 도구의 목록, 읽기, 사진, 조작과 중계의 닫기에서 빠진다. 에이전트가 쥔 탭과 달리
 * 사람이 원격 화면으로 그 탭에 입력할 수 있다.
 *
 * <p>잡는 쪽은 어느 일의 브라우저인지({@link BrowserKey}) 넘기고, 안에서는 그 일이 쓰는 자리마다 잠근다. 일마다 잠그면 한 자리를 번갈아 쓰는 두 일이 같은 화면을 함께
 * 건드리고, 사용자마다 잠그면 한 브라우저의 로그인이 같은 사람의 다른 일을 막는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserLoginHold {

    /** 도구 호출이 로그인 잠금을 쥔 동안 새 입력 확인을 기다리면 로그인 시작까지 막힌다. */
    private static final ScopedValue<Long> SCREEN_USER = ScopedValue.newInstance();

    /** 그 일이 쓰는 자리를 묻는다. 차례 줄이 이 잠금에 기대므로 늦게 받는다. */
    private final ObjectProvider<BrowserSeatMap> assignments;
    /** 자리마다 잠금이 지키는 사이트다. 카드 둘이 같은 브라우저에서 겹칠 수 있다. */
    private final Map<BrowserSeat, List<Predicate<String>>> holds = new ConcurrentHashMap<>();
    /** 로그인 시작과 도구 호출 사이의 잠금이다. 호출이 끝난 자리의 잠금은 회수할 수 있다. */
    private final Map<BrowserSeat, ReentrantReadWriteLock> screenLocks = new MapMaker().weakValues().makeMap();
    private final Striped<Lock> transitions = Striped.lazyWeakLock(64);
    /** 자리마다 지키는 로그인 탭이다. */
    private final Map<BrowserSeat, Set<String>> tabs = new ConcurrentHashMap<>();
    /** 브라우저마다 열린 중계 연결을 닫는 함수다. */
    private final Map<Long, Set<Runnable>> relays = new ConcurrentHashMap<>();
    /** 한 자리의 마지막 잠금이 풀리면 부를 함수다. 브라우저 차례 줄이 차례를 쥔 쪽에 다시 알린다. */
    private final List<Consumer<Long>> releaseListeners = new CopyOnWriteArrayList<>();


    static boolean inScreenAccess(Long userId) {
        return SCREEN_USER.isBound() && userId.equals(SCREEN_USER.get());
    }


    /** 잠금을 잡고 그 브라우저의 중계 연결을 모두 닫는다. 돌려받은 핸들을 닫으면 놓는다. */
    public BrowserUsageHandle hold(BrowserKey browserKey, Long browserId) {
        return hold(browserKey, browserId, site -> true);
    }


    /** 로그인 탭을 여는 동안 사이트를 확인하기 전에는 모든 사이트를 지킨다. */
    public BrowserUsageHandle hold(BrowserKey browserKey, Long browserId, Predicate<String> protects) {
        BrowserSeat seat = seat(browserKey);
        var screen = screenLocks.computeIfAbsent(seat, ignored -> new ReentrantReadWriteLock(true));
        Lock lock = screen.writeLock();
        lock.lock();
        try {
            return exclusive(browserKey, () -> register(seat, browserId, protects));
        } finally {
            lock.unlock();
            Reference.reachabilityFence(screen);
        }
    }


    /** 화면 작업 동안 같은 자리의 로그인 시작만 기다리게 한다. 사람의 가져오기는 계속 가능하다. */
    public <T> T withScreen(BrowserKey browserKey, Supplier<T> action) {
        BrowserSeat seat = seat(browserKey);
        var screen = screenLocks.computeIfAbsent(seat, ignored -> new ReentrantReadWriteLock(true));
        Lock lock = screen.readLock();
        lock.lock();
        try {
            return ScopedValue.where(SCREEN_USER, browserKey.userId()).call(action::get);
        } finally {
            lock.unlock();
            Reference.reachabilityFence(screen);
        }
    }


    private BrowserUsageHandle register(BrowserSeat seat, Long browserId, Predicate<String> protects) {
        // 더하기와 빼기를 같은 키의 맵 갱신 안에서 한다. 마지막 잠금을 놓으며 줄을 지우는 것과 새로 잡는 것이 엇갈려도 잠금이 남는다
        holds.compute(seat, (id, current) -> {
            List<Predicate<String>> next = current == null ? new CopyOnWriteArrayList<>() : current;
            next.add(protects);
            return next;
        });
        closeRelays(browserId);
        AtomicBoolean released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)
                && holds.computeIfPresent(seat, (id, current) -> {
                    current.remove(protects);
                    return current.isEmpty() ? null : current;
                }) == null) {
                releaseListeners.forEach(listener -> notifyReleased(listener, seat.userId()));
            }
        };
    }


    /** 브라우저를 즉시 쓸 수 없게 할 때 열린 중계를 닫는다. */
    public void closeRelays(Long browserId) {
        for (Runnable close : List.copyOf(relays.getOrDefault(browserId, Set.of()))) {
            try {
                close.run();
            } catch (RuntimeException ex) {
                log.debug("browser relay close failed id={} error={}", browserId, ex.getClass().getSimpleName());
            }
        }
    }


    /** 한 자리의 마지막 잠금이 풀릴 때 부를 함수를 더한다. 잠금을 놓는 스레드에서 부르므로 오래 걸리는 일을 하지 않는다. */
    public void onReleased(Consumer<Long> listener) {
        releaseListeners.add(listener);
    }


    private static void notifyReleased(Consumer<Long> listener, Long userId) {
        try {
            listener.accept(userId);
        } catch (RuntimeException ex) {
            log.warn("login hold release listener failed userId={} kind={}", userId, ex.getClass().getSimpleName());
        }
    }


    /**
     * 로그인 카드가 끝나고 잠금을 놓기까지 기다리는 상한이다. 카드가 끝난 직후 비서의 화면 도구가 몇 초 차이로 잠금에 걸리던 것을 막는다(2026-12-16 실측,
     * 끝난 판단 4초 뒤의 읽기가 거절됨).
     */
    public static final Duration SETTLE = Duration.ofSeconds(20);


    /**
     * 그 일의 브라우저에서 로그인 잠금이 풀리기를 상한까지 기다린다. 화면 작업 잠금을 쥔 채 부르지 않는다(로그인 시작이 그 잠금을 기다린다).
     *
     * @return 풀렸으면 참, 상한까지 쥐고 있거나 기다리는 스레드가 끊기면 거짓
     */
    public boolean awaitReleased(BrowserKey browserKey, Duration max) {
        long deadline = System.nanoTime() + max.toNanos();
        while (held(browserKey)) {
            if (System.nanoTime() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(POLL);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }


    private static final Duration POLL = Duration.ofMillis(100);


    /** Control Plane 이 그 일의 브라우저에서 로그인 칸에 넣는 중인가. */
    public boolean held(BrowserKey browserKey) {
        return held(seat(browserKey));
    }


    /** Control Plane 이 그 자리의 브라우저에서 로그인 칸에 넣는 중인가. */
    public boolean held(BrowserSeat seat) {
        return holds.containsKey(seat);
    }


    /** 그 사용자의 어느 브라우저에서든 그 사이트의 로그인 탭이 열린 채인지 본다. */
    public boolean held(Long userId, String site) {
        return holds.entrySet().stream().filter(entry -> entry.getKey().userId().equals(userId))
            .flatMap(entry -> entry.getValue().stream()).anyMatch(protects -> protects.test(site));
    }


    /** 그 일의 브라우저로 본 {@link #exclusive(Long, Supplier)} 다. */
    public <T> T exclusive(BrowserKey browserKey, Supplier<T> action) {
        return exclusive(browserKey.userId(), action);
    }


    /** 쿠키 삭제가 사람 잠금, 로그인 잠금, 브라우저를 열거나 끄는 상태 갱신과 겹치지 않게 한다. */
    public <T> T exclusive(Long userId, Supplier<T> action) {
        Lock lock = transitions.get(userId);
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }


    /** 로그인 탭을 지킨다. 돌려받은 핸들을 닫으면 놓는다. */
    public BrowserUsageHandle guard(BrowserKey browserKey, String tabId) {
        BrowserSeat seat = seat(browserKey);
        tabs.compute(seat, (id, set) -> {
            Set<String> guarded = set == null ? ConcurrentHashMap.newKeySet() : set;
            guarded.add(tabId);
            return guarded;
        });
        AtomicBoolean released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)) {
                tabs.computeIfPresent(seat, (id, set) -> {
                    set.remove(tabId);
                    return set.isEmpty() ? null : set;
                });
            }
        };
    }


    /** 그 일의 브라우저에서 지키는 로그인 탭이다. */
    public Set<String> guarded(BrowserKey browserKey) {
        return guarded(seat(browserKey));
    }


    /** 그 자리에서 지키는 로그인 탭이다. */
    public Set<String> guarded(BrowserSeat seat) {
        return Set.copyOf(tabs.getOrDefault(seat, Set.of()));
    }


    private BrowserSeat seat(BrowserKey browserKey) {
        return assignments.getObject().assignedSeat(browserKey)
            .orElseThrow(() -> new ApiException(ErrorCode.BROWSER_NOT_FOUND, "browser seat missing"));
    }


    /** 열린 중계 연결을 등록한다. 잠그면 {@code close} 를 부른다. 돌려받은 핸들을 닫으면 등록을 뺀다. */
    public BrowserUsageHandle watch(Long browserId, Runnable close) {
        relays.compute(browserId, (id, set) -> {
            Set<Runnable> open = set == null ? ConcurrentHashMap.newKeySet() : set;
            open.add(close);
            return open;
        });
        AtomicBoolean closed = new AtomicBoolean();
        return () -> {
            if (closed.compareAndSet(false, true)) {
                relays.computeIfPresent(browserId, (id, set) -> {
                    set.remove(close);
                    return set.isEmpty() ? null : set;
                });
            }
        };
    }
}
