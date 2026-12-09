package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserWindowSnapshot;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.function.BooleanSupplier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 브라우저별로 창이 열린 순서를 기억해 가장 최근에 열린 화면을 돌려준다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserCurrentScreen {

    private final CdpTargets targets;
    private final CdpConnector connector;
    private final Map<Long, Windows> browsers = new ConcurrentHashMap<>();


    /** 탭 목록 순서가 달라져도 이미 관찰한 창의 순서는 유지한다. */
    public CdpTarget current(Long browserId, URI cdp) {
        return snapshot(browserId, cdp).current();
    }


    /** 도구가 붙기 직전에 창이 닫혔으면 한 번만 다시 고른다. 조작을 시작한 뒤에는 반복하지 않는다. */
    Optional<CdpTarget> forTool(Long browserId, URI cdp) {
        for (int attempt = 0; attempt < 2; attempt++) {
            CdpTarget selected = current(browserId, cdp);
            if (targets.list(cdp).stream().anyMatch(page -> page.id().equals(selected.id()))) {
                return Optional.of(selected);
            }
        }
        return Optional.empty();
    }


    BrowserWindowSnapshot snapshot(Long browserId, URI cdp) {
        Windows windows = browsers.computeIfAbsent(browserId, unused -> new Windows());
        synchronized (windows) {
            List<CdpTarget> all = targets.list(cdp);
            Map<String, CdpTarget> byId = new LinkedHashMap<>();
            all.reversed().forEach(page -> byId.put(page.id(), page));
            windows.temporary.removeIf(id -> windows.seen.contains(id) && !byId.containsKey(id));
            windows.plugins.keySet().removeIf(id -> windows.seen.contains(id) && !byId.containsKey(id));
            windows.seen.clear();
            windows.seen.addAll(byId.keySet());
            byId.keySet().removeAll(windows.temporary);
            windows.order.retainAll(byId.keySet());
            List<String> fresh = new ArrayList<>(byId.keySet());
            fresh.removeAll(windows.order);
            if (fresh.size() > 1) {
                appendInOpenerOrder(windows.order, fresh, openers(cdp));
            } else {
                windows.order.addAll(fresh);
            }
            List<String> live = windows.order.stream().filter(id -> !windows.plugins.containsKey(id) || windows.plugins.get(id).getAsBoolean()).toList();
            if (live.isEmpty()) {
                CdpTarget blank = targets.create(cdp, "about:blank");
                windows.order.add(blank.id());
                return new BrowserWindowSnapshot(blank, List.of(blank));
            }
            return new BrowserWindowSnapshot(byId.get(live.getLast()), all.stream().filter(page -> live.contains(page.id())).toList());
        }
    }


    /** 중계의 연결이나 넘기기 카드가 창을 지키는 동안만 화면 후보로 둔다. */
    void pluginWindow(Long browserId, String target, BooleanSupplier active) {
        Windows windows = browsers.computeIfAbsent(browserId, unused -> new Windows());
        synchronized (windows) {
            windows.plugins.put(target, active);
        }
    }


    /** 인계 전에 지금 화면을 남기거나 오래된 딸린 창부터 설정 상한에 맞춘다. 임시 문서는 순서에 포함되지 않는다. */
    public void trim(Long browserId, URI cdp, int maxAttached, Set<String> guarded, boolean finishing) {
        trim(browserId, cdp, maxAttached, guarded, finishing, false);
    }


    public void trim(Long browserId, URI cdp, int maxAttached, Set<String> guarded, boolean finishing, boolean onlyOverflow) {
        Windows windows = browsers.computeIfAbsent(browserId, unused -> new Windows());
        synchronized (windows) {
            CdpTarget active = snapshot(browserId, cdp).current();
            List<String> order = List.copyOf(windows.order);
            int limit = finishing ? 1 : maxAttached + 1;
            if (onlyOverflow && order.size() <= limit) {
                return;
            }
            for (String id : order) {
                if (windows.order.size() <= limit) {
                    break;
                }
                if (id.equals(active.id()) || guarded.contains(id) || (!finishing && id.equals(order.getFirst()))) {
                    continue;
                }
                try {
                    targets.close(cdp, id);
                    windows.order.remove(id);
                    windows.plugins.remove(id);
                } catch (RuntimeException ex) {
                    log.warn("browser window close failed kind={}", ex.getClass().getSimpleName());
                }
            }
            try (var session = connector.connectBrowser(cdp, ignored -> {
            }, () -> {
            })) {
                int frames = 0;
                for (var info : session.send("Target.getTargets", Map.of()).join().path("targetInfos")) {
                    if ("iframe".equals(info.path("type").asString(""))) {
                        frames++;
                    }
                }
                log.info("browser windows={} iframes={} closed={}", windows.order.size(), frames, order.size() - windows.order.size());
            } catch (RuntimeException ex) {
                log.warn("browser window count={} frame count unavailable kind={}", windows.order.size(), ex.getClass().getSimpleName());
            }
        }
    }


    /** 실패한 대상만 정리한다. 마지막 창이면 브라우저가 꺼지지 않게 빈 화면을 먼저 연다. */
    void crashed(Long browserId, URI cdp, String failedId) {
        Windows windows = browsers.get(browserId);
        if (windows == null) {
            return;
        }
        synchronized (windows) {
            if (!windows.order.contains(failedId) || windows.temporary.contains(failedId)) {
                return;
            }
            if (failedId.equals(windows.order.getFirst())) {
                CdpTarget blank = targets.create(cdp, "about:blank");
                windows.order.addFirst(blank.id());
            }
            targets.close(cdp, failedId);
            windows.order.remove(failedId);
            windows.plugins.remove(failedId);
        }
    }


    /** 임시 창을 만드는 동안 목록 확인이 끼어들지 않도록 같은 잠금 안에서 번호를 등록한다. */
    public String openTemporary(Long browserId, URI cdp) {
        Windows windows = browsers.computeIfAbsent(browserId, unused -> new Windows());
        synchronized (windows) {
            String id = targets.create(cdp, "about:blank").id();
            windows.temporary.add(id);
            return id;
        }
    }


    /** 브라우저가 종료되면 그 프로세스의 창 번호를 모두 잊는다. */
    public void forget(Long browserId) {
        browsers.remove(browserId);
    }


    private Map<String, String> openers(URI cdp) {
        try {
            return connector.openers(cdp);
        } catch (RuntimeException ex) {
            log.debug("browser opener lookup failed kind={}", ex.getClass().getSimpleName());
            return Map.of();
        }
    }


    private static void appendInOpenerOrder(List<String> order, List<String> pending, Map<String, String> openers) {
        while (!pending.isEmpty()) {
            String next = pending.stream().filter(id -> !pending.contains(openers.get(id))).findFirst().orElse(pending.getFirst());
            order.add(next);
            pending.remove(next);
        }
    }


    private static final class Windows {
        private final List<String> order = new ArrayList<>();
        private final Map<String, BooleanSupplier> plugins = new HashMap<>();
        private final Set<String> seen = new HashSet<>();
        private final Set<String> temporary = new HashSet<>();
    }
}
