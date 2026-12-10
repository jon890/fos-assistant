package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserWindowSnapshot;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PluginTab;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 지금 화면을 답한다. 비서 도구의 지금 화면은 컨테이너 안의 브라우저 서비스가 고르고(docs/features/browser/browser-service/design.md 의 「2단계 읽는
 * 동작」), 여기서는 서비스에 묻기만 한다. 창을 맞추고 죽은 창을 치우고 임시 탭을 여는 일도 서비스 동작이다.
 *
 * <p>원격 화면은 서비스가 멈춰도 보여야 한다. 그래서 중계의 탭 목록으로 창이 열린 순서를 기억하는 길을 남겨 두고, 서비스가 짧은 마감 안에 답하면 그 답의 지금
 * 화면과 창 목록을 쓴다. 원격 화면을 서비스로 옮기는 단계에서 이 길을 없앤다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserCurrentScreen {

    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserScreenLink service;
    private final UserBrowserRepository repository;
    private final Map<Long, Windows> browsers = new ConcurrentHashMap<>();


    /**
     * 비서 도구가 조작할 지금 화면이다. 살아 있는 창이 없으면 빈 값이다. 창을 열거나 닫지 않는다.
     *
     * @throws IllegalStateException 서비스에 닿지 못했거나 서비스가 거절했다
     */
    Optional<CdpTarget> forTool(RunningBrowser running) {
        return switch (service.tabs(target(running), pluginTabs(running.browser().id()))) {
            case BrowserScreenLink.Done<BrowserScreenLink.Tabs> done -> done.value().tabs().stream()
                .filter(tab -> tab.id().equals(done.value().currentTabId()))
                .findFirst()
                .map(tab -> new CdpTarget(tab.id(), "", tab.url()));
            case BrowserScreenLink.Refused<BrowserScreenLink.Tabs> refused -> throw new IllegalStateException("browser service refused code=" + refused.code());
            case BrowserScreenLink.Unreachable<BrowserScreenLink.Tabs> unreachable -> throw new IllegalStateException("browser service unreachable");
        };
    }


    /**
     * 주소로 갈 지금 화면이다. 살아 있는 창이 없으면 서비스가 빈 화면을 만든다.
     *
     * @throws IllegalStateException 서비스에 닿지 못했거나 서비스가 거절했다
     */
    CdpTarget ensure(RunningBrowser running) {
        return switch (service.ensure(target(running), pluginTabs(running.browser().id()))) {
            case BrowserScreenLink.Done<BrowserScreenLink.Tab> done -> new CdpTarget(done.value().id(), "", done.value().url());
            case BrowserScreenLink.Refused<BrowserScreenLink.Tab> refused -> throw new IllegalStateException("browser service refused code=" + refused.code());
            case BrowserScreenLink.Unreachable<BrowserScreenLink.Tab> unreachable -> throw new IllegalStateException("browser service unreachable");
        };
    }


    /** Control Plane 이 아는 중계 탭과 그 탭이 지금 살아 있는지다. 서비스가 플러그인 창을 지금 화면 후보에서 빼거나 넣는 데 쓴다. */
    List<PluginTab> pluginTabs(Long browserId) {
        Windows windows = browsers.get(browserId);
        if (windows == null) {
            return List.of();
        }
        Map<String, Plugin> plugins;
        synchronized (windows) {
            plugins = Map.copyOf(windows.plugins);
        }
        // 판정은 잠금 밖에서 한다. 넘기기 카드 조회가 데이터베이스를 읽는다
        return plugins.entrySet().stream()
            .map(entry -> new PluginTab(entry.getKey(), entry.getValue().active().getAsBoolean(), entry.getValue().guarded().getAsBoolean()))
            .toList();
    }


    private static Target target(RunningBrowser running) {
        return new Target(running.browser().containerId(), running.cdp());
    }


    /**
     * 원격 화면이 쓸 지금 화면과 창 목록이다. 탭 목록 순서가 달라져도 이미 관찰한 창의 순서는 유지한다. 서비스가 이번에 답하지 못하면 마지막으로 답한 창 안에서만
     * 고른다. 서비스가 문서 읽기로 바쁜 동안 그 임시 탭으로 화면이 옮겨 가지 않게 하려는 것이다. 한 번도 답한 적이 없으면 중계의 목록 그대로다.
     */
    BrowserWindowSnapshot snapshot(Long browserId, URI cdp) {
        BrowserWindowSnapshot local = relaySnapshot(browserId, cdp);
        Windows windows = browsers.computeIfAbsent(browserId, unused -> new Windows());
        Optional<BrowserScreenLink.Tabs> answered = serviceTabs(browserId, cdp).filter(tabs -> tabs.currentTabId() != null);
        answered.ifPresent(tabs -> windows.served = new Served(tabs.tabs().stream().map(BrowserScreenLink.Tab::id).collect(Collectors.toSet()),
            tabs.currentTabId()));
        Served served = windows.served;
        if (served == null) {
            return local;
        }
        List<CdpTarget> pages = local.pages().stream().filter(page -> served.live().contains(page.id())).toList();
        Optional<CdpTarget> current = pages.stream().filter(page -> page.id().equals(served.current())).findFirst();
        if (current.isEmpty() && answered.isEmpty() && !pages.isEmpty()) {
            // 마지막에 고른 창이 그 사이 닫혔다. 서비스가 알던 창 가운데 중계가 고른 창이나 가장 최근 창을 쓴다
            current = Optional.of(pages.contains(local.current()) ? local.current() : pages.getLast());
        }
        return current.map(page -> new BrowserWindowSnapshot(page, pages, attached(browserId, page.id()))).orElse(local);
    }


    /** 서비스가 짧은 마감 안에 답한 지금 화면이다. 답하지 못하면 빈 값이고 중계의 목록으로 이어 간다. 실패를 기록이나 되살리기 신호에 남기지 않는다. */
    private Optional<BrowserScreenLink.Tabs> serviceTabs(Long browserId, URI cdp) {
        try {
            Windows windows = browsers.computeIfAbsent(browserId, unused -> new Windows());
            String container = windows.containerId;
            if (container == null) {
                container = repository.findById(browserId).map(UserBrowser::containerId).orElse(null);
                windows.containerId = container;
            }
            if (container == null) {
                return Optional.empty();
            }
            if (service.tabsForScreen(new Target(container, cdp), pluginTabs(browserId)) instanceof BrowserScreenLink.Done<BrowserScreenLink.Tabs> done) {
                return Optional.of(done.value());
            }
            // 브라우저를 다시 켜 컨테이너가 바뀌었을 수 있다. 다음에는 번호를 다시 읽는다
            windows.containerId = null;
            return Optional.empty();
        } catch (RuntimeException ex) {
            log.debug("browser screen service lookup failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    private boolean attached(Long browserId, String current) {
        Windows windows = browsers.computeIfAbsent(browserId, unused -> new Windows());
        synchronized (windows) {
            return !windows.order.isEmpty() && !current.equals(windows.order.getFirst()) && !windows.plugins.containsKey(current);
        }
    }


    private BrowserWindowSnapshot relaySnapshot(Long browserId, URI cdp) {
        Windows windows = browsers.computeIfAbsent(browserId, unused -> new Windows());
        synchronized (windows) {
            List<CdpTarget> all = targets.list(cdp);
            Map<String, CdpTarget> byId = new LinkedHashMap<>();
            all.reversed().forEach(page -> byId.put(page.id(), page));
            Set<String> observed = new HashSet<>(byId.keySet());
            windows.order.retainAll(byId.keySet());
            List<String> fresh = new ArrayList<>(byId.keySet());
            fresh.removeAll(windows.order);
            if (!fresh.isEmpty()) {
                windows.parents.putAll(openers(cdp));
                appendInOpenerOrder(windows.order, fresh, windows.parents);
            }
            windows.retainAncestors(observed);
            Map<Plugin, Boolean> active = new HashMap<>();
            List<String> live = windows.order.stream().filter(id -> windows.isLive(id, active)).toList();
            if (live.isEmpty()) {
                CdpTarget blank = targets.create(cdp, "about:blank");
                windows.order.add(blank.id());
                return new BrowserWindowSnapshot(blank, List.of(blank), false);
            }
            // 창 순서의 맨 앞이 바탕 화면이다. 그 뒤에 사이트가 띄운 창만 딸린 창이다. 중계가 만든 플러그인 창은 넘긴 화면 자체라 딸린 창으로 보지 않는다
            String current = live.getLast();
            return new BrowserWindowSnapshot(byId.get(current), all.stream().filter(page -> live.contains(page.id())).toList(),
                !current.equals(windows.order.getFirst()) && !windows.plugins.containsKey(current));
        }
    }


    /**
     * 중계가 만든 창이다. 중계의 연결이 쥐었거나({@code active}) 넘기기 카드가 지키는({@code guarded}) 동안만 화면 후보로 둔다.
     */
    void pluginWindow(Long browserId, String target, BooleanSupplier active, BooleanSupplier guarded) {
        Windows windows = browsers.computeIfAbsent(browserId, unused -> new Windows());
        synchronized (windows) {
            windows.plugins.put(target, new Plugin(active, guarded));
        }
    }


    /** 인계 전에 지금 화면을 남기거나 오래된 딸린 창부터 설정 상한에 맞춘다. 서비스가 닫는다. 실패는 종류만 남기고 던지지 않는다. */
    public void trim(UserBrowser browser, URI cdp, int maxAttached, Set<String> guarded, boolean finishing, boolean onlyOverflow) {
        try {
            var reply = service.trim(new Target(browser.containerId(), cdp), pluginTabs(browser.id()), maxAttached, guarded, finishing, onlyOverflow);
            if (!(reply instanceof BrowserScreenLink.Done<Void>)) {
                log.warn("browser window trim failed code={}", reply instanceof BrowserScreenLink.Refused<Void> refused ? refused.code() : "unreachable");
            }
        } catch (RuntimeException ex) {
            log.warn("browser window trim failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 렌더러가 죽은 창만 정리한다. 마지막 창이면 서비스가 빈 화면을 먼저 연다. */
    void crashed(RunningBrowser running, String failedId) {
        var reply = service.recover(target(running), failedId);
        if (!(reply instanceof BrowserScreenLink.Done<Void>)) {
            log.warn("browser crashed window cleanup failed code={}", reply instanceof BrowserScreenLink.Refused<Void> refused ? refused.code() : "unreachable");
        }
    }


    /**
     * 로그인 끝 확인이 쓸 임시 탭을 연다. 서비스가 이 탭을 지금 화면으로 세지 않는다. 닫는 것은 부른 쪽이다.
     *
     * @throws IllegalStateException 서비스가 탭을 열지 못했다
     */
    public String openTemporary(RunningBrowser running) {
        if (service.openTemporary(target(running)) instanceof BrowserScreenLink.Done<String> done) {
            return done.value();
        }
        throw new IllegalStateException("browser temporary tab failed");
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


    /** 중계가 만든 창의 판정이다. */
    /** 서비스가 마지막으로 답한 살아 있는 창과 지금 화면이다. */
    private record Served(Set<String> live, String current) {
    }

    private record Plugin(BooleanSupplier active, BooleanSupplier guarded) {
    }

    private static final class Windows {
        private final List<String> order = new ArrayList<>();
        private final Map<String, String> parents = new HashMap<>();
        private final Map<String, Plugin> plugins = new HashMap<>();
        private final Set<String> seen = new HashSet<>();
        /** 서비스를 부를 컨테이너 번호다. 브라우저가 꺼지면 이 객체와 함께 잊는다. */
        private volatile String containerId;
        /** 서비스가 마지막으로 답한 창이다. 답한 적이 없으면 null 이다. */
        private volatile Served served;


        /** 자식이 남아 있으면 이미 닫힌 부모의 플러그인 판정도 남긴다. */
        private void retainAncestors(Set<String> open) {
            Set<String> retained = new HashSet<>();
            for (String id : open) {
                String current = id;
                while (current != null && retained.add(current)) {
                    current = parents.get(current);
                }
            }
            parents.keySet().retainAll(retained);
            plugins.keySet().removeIf(id -> seen.contains(id) && !retained.contains(id));
            seen.clear();
            seen.addAll(retained);
        }


        private boolean isLive(String id, Map<Plugin, Boolean> active) {
            Set<String> visited = new HashSet<>();
            while (id != null && visited.add(id)) {
                Plugin plugin = plugins.get(id);
                if (plugin != null) {
                    return active.computeIfAbsent(plugin, each -> each.active().getAsBoolean() || each.guarded().getAsBoolean());
                }
                id = parents.get(id);
            }
            return true;
        }
    }
}
