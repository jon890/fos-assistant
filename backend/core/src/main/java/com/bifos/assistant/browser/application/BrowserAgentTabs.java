package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import org.springframework.stereotype.Component;

/** 비서의 조작과 로그인 입력이 쥔 창을 센다. 팝업은 서비스가 알려 준 연 창 관계로 판정한다. */
@Component
public class BrowserAgentTabs {

    private final Map<Long, Tabs> browsers = new ConcurrentHashMap<>();

    private volatile BiConsumer<Long, Boolean> changed = (id, taking) -> {
    };


    void onChange(BiConsumer<Long, Boolean> listener) {
        changed = listener;
    }


    /** 조작이 끝나면 그 조작 몫만 놓는다. */
    public BrowserUsageHandle hold(Long browserId, String targetId) {
        // 맵의 잠금 안에서 올린다. 밖에서 올리면 그 사이 release 가 지운 상태에 올려 쥔 탭을 잃는다
        Tabs held = browsers.compute(browserId, (id, current) -> {
            Tabs tabs = current == null ? new Tabs() : current;
            synchronized (tabs) {
                tabs.connections.merge(targetId, 1, Integer::sum);
            }
            return tabs;
        });
        try {
            changed.accept(browserId, true);
            if (browsers.get(browserId) != held) {
                throw new IllegalStateException("browser tab released");
            }
        } catch (RuntimeException ex) {
            release(browserId, targetId, held);
            throw ex;
        }
        AtomicBoolean closed = new AtomicBoolean();
        return () -> {
            if (closed.compareAndSet(false, true)) {
                release(browserId, targetId, held);
            }
        };
    }


    /** 사람이 가져간 브라우저는 이전 조작이 늦게 끝나도 새 조작을 놓지 않는다. */
    public void forget(Long browserId) {
        browsers.remove(browserId);
        changed.accept(browserId, false);
    }


    public boolean held(Long browserId, String targetId) {
        return direct(browserId).contains(targetId);
    }


    /** 옛 이미지가 부모 목록을 주지 않으면 조작을 모두 마칠 때까지 막는다. */
    boolean heldForScreen(Long browserId, String targetId, List<String> openerTabIds) {
        Set<String> held = direct(browserId);
        return openerTabIds == null ? !held.isEmpty() : held.contains(targetId) || openerTabIds.stream().anyMatch(held::contains);
    }


    public Set<String> direct(Long browserId) {
        Tabs tabs = browsers.get(browserId);
        if (tabs == null) {
            return Set.of();
        }
        synchronized (tabs) {
            return Set.copyOf(tabs.connections.keySet());
        }
    }


    private void release(Long browserId, String targetId, Tabs held) {
        browsers.computeIfPresent(browserId, (id, tabs) -> {
            if (held != tabs) {
                return tabs;
            }
            synchronized (tabs) {
                tabs.connections.computeIfPresent(targetId, (tab, count) -> count > 1 ? count - 1 : null);
                return tabs.connections.isEmpty() ? null : tabs;
            }
        });
        changed.accept(browserId, false);
    }


    /** 브라우저 하나의 상태다. 읽고 쓸 때 이 객체로 잠근다. */
    private static final class Tabs {

        private final Map<String, Integer> connections = new HashMap<>();
    }
}
