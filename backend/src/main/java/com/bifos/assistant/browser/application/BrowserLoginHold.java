package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
    private final Map<Long, AtomicInteger> holds = new ConcurrentHashMap<>();
    /** 사용자마다 지키는 로그인 탭이다. */
    private final Map<Long, Set<String>> tabs = new ConcurrentHashMap<>();
    /** 브라우저마다 열린 중계 연결을 닫는 함수다. */
    private final Map<Long, Set<Runnable>> relays = new ConcurrentHashMap<>();


    /** 잠금을 잡고 그 브라우저의 중계 연결을 모두 닫는다. 돌려받은 핸들을 닫으면 놓는다. */
    public BrowserUsageHandle hold(Long userId, Long browserId) {
        holds.computeIfAbsent(userId, id -> new AtomicInteger()).incrementAndGet();
        for (Runnable close : List.copyOf(relays.getOrDefault(browserId, Set.of()))) {
            try {
                close.run();
            } catch (RuntimeException ex) {
                log.debug("browser relay close failed id={} error={}", browserId, ex.getClass().getSimpleName());
            }
        }
        AtomicBoolean released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)) {
                holds.computeIfPresent(userId, (id, count) -> count.decrementAndGet() <= 0 ? null : count);
            }
        };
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
