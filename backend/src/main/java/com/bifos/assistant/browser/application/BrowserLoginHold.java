package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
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
 */
@Slf4j
@Component
public class BrowserLoginHold {

    /** 사용자마다 잡은 잠금 수다. 카드 둘이 같은 브라우저에서 겹칠 수 있다. */
    private final Map<Long, Integer> holds = new ConcurrentHashMap<>();
    /** 사용자마다 지키는 로그인 탭이다. */
    private final Map<Long, Set<String>> tabs = new ConcurrentHashMap<>();
    /** 브라우저마다 열린 중계 연결을 닫는 함수다. */
    private final Map<Long, Set<Runnable>> relays = new ConcurrentHashMap<>();
    /** 사용자의 마지막 잠금이 풀리면 부를 함수다. 브라우저 차례 줄이 차례를 쥔 쪽에 다시 알린다. */
    private final List<Consumer<Long>> releaseListeners = new CopyOnWriteArrayList<>();


    /** 잠금을 잡고 그 브라우저의 중계 연결을 모두 닫는다. 돌려받은 핸들을 닫으면 놓는다. */
    public BrowserUsageHandle hold(Long userId, Long browserId) {
        // 더하기와 빼기를 같은 키의 맵 갱신 안에서 한다. 마지막 잠금을 놓으며 줄을 지우는 것과 새로 잡는 것이 엇갈려도 잠금이 남는다
        holds.merge(userId, 1, Integer::sum);
        for (Runnable close : List.copyOf(relays.getOrDefault(browserId, Set.of()))) {
            try {
                close.run();
            } catch (RuntimeException ex) {
                log.debug("browser relay close failed id={} error={}", browserId, ex.getClass().getSimpleName());
            }
        }
        AtomicBoolean released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)
                && holds.computeIfPresent(userId, (id, count) -> count <= 1 ? null : count - 1) == null) {
                releaseListeners.forEach(listener -> notifyReleased(listener, userId));
            }
        };
    }


    /** 그 사용자의 마지막 잠금이 풀릴 때 부를 함수를 더한다. 잠금을 놓는 스레드에서 부르므로 오래 걸리는 일을 하지 않는다. */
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


    /** Control Plane 이 그 사용자의 브라우저에서 로그인 칸에 넣는 중인가. */
    public boolean held(Long userId) {
        return holds.containsKey(userId);
    }


    /** 로그인 탭을 지킨다. 돌려받은 핸들을 닫으면 놓는다. */
    public BrowserUsageHandle guard(Long userId, String tabId) {
        tabs.compute(userId, (id, set) -> {
            Set<String> guarded = set == null ? ConcurrentHashMap.newKeySet() : set;
            guarded.add(tabId);
            return guarded;
        });
        AtomicBoolean released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)) {
                tabs.computeIfPresent(userId, (id, set) -> {
                    set.remove(tabId);
                    return set.isEmpty() ? null : set;
                });
            }
        };
    }


    /** 그 사용자의 지키는 로그인 탭이다. */
    public Set<String> guarded(Long userId) {
        return Set.copyOf(tabs.getOrDefault(userId, Set.of()));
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
