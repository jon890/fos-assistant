package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import org.mockito.Mockito;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 메모리의 브라우저 서비스 화면 동작이다. 이미지 서비스({@code browser-image/service/screen-service.ts})의 판정 순서를 따른다. 지금 화면을 고르고, 쓰는 중인
 * 창과 사이트 판정을 본 뒤 읽기 식의 원값을 돌려준다. 탭과 읽기 식의 답은 검사가 쓰던 CDP 대역에서 가져온다.
 *
 * <p>받은 동작 이름을 {@link #calls} 에 적는다. 서명과 요청·응답의 모양은 {@code browser.service} 의 테스트가 응답 견본으로 본다.
 */
public final class FakeBrowserScreens implements BrowserScreenLink {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_DEPTH = 5;

    /** 받은 동작 이름이다. 받은 차례대로 담는다. */
    public final List<String> calls = new CopyOnWriteArrayList<>();
    /** 읽기와 사진이 받은 판정 목록이다. */
    public final List<Rules> rules = new CopyOnWriteArrayList<>();
    /** 문서 한 건이 받은 주소다. */
    public final List<String> documents = new CopyOnWriteArrayList<>();
    /** 주소로 가기가 받은 주소다. */
    public final List<String> navigated = new CopyOnWriteArrayList<>();
    /** 받은 조작 요청이다. 받은 차례대로 담는다. */
    public final List<Act> acts = new CopyOnWriteArrayList<>();
    /** 조작이 받은 판정 목록이다. */
    public final List<Rules> actRules = new CopyOnWriteArrayList<>();
    /** 받은 여는 항목 누르기 요청이다. 받은 차례대로 담는다. */
    public final List<Entry> entries = new CopyOnWriteArrayList<>();
    /** 여는 항목 누르기의 답을 정한다. 기본은 눌렀고 끊은 이동과 닫은 창이 없으며 주소가 그대로라는 답이다. 누르는 동안 일어나는 일을 여기서 흉내 낸다. */
    public volatile Function<Entry, Reply<Entered>> entering = entry -> new Done<>(entered(entry, true, null, 0, 0, entry.documentUrl()));
    /** 멈춤을 받은 조작 번호다. */
    public final List<String> stops = new CopyOnWriteArrayList<>();
    /** 주소로 가기가 이 답으로 끝난다. 판정을 하지 않는다. */
    public volatile Reply<Navigated> navigateAnswer;
    /** 조작이 이 답으로 끝난다. 판정을 하지 않는다. */
    public volatile Reply<Acted> actAnswer;
    /** 창과 판정을 지난 조작의 답을 정한다. 기본은 모든 단계를 했다는 답이다. 조작이 도는 동안 일어나는 일을 여기서 흉내 낸다. */
    public volatile Function<Act, Reply<Acted>> acting = FakeBrowserScreens::allDone;
    /** 창을 그 주소로 옮기고 도착한 주소를 돌려준다. 기본은 옮기지 않고 요청한 주소에 도착했다고 답한다. */
    public volatile BinaryOperator<String> moved = (tabId, url) -> url;
    /** 지금 화면으로 고를 탭 번호다. 없으면 가장 나중에 뜬 살아 있는 창이다. */
    public volatile String current;
    /** 읽기와 사진, 문서 한 건이 이 답으로 끝난다. 판정과 읽기를 하지 않는다. */
    public volatile Reply<?> answer;
    /** 창 동작(목록, 빈 화면, 맞추기, 복구, 임시 탭)이 닿지 못한다. */
    public volatile boolean unreachable;
    /** 읽기 식이 돈 직후 부른다. 읽는 사이 일어나는 일을 흉내 낸다. */
    public volatile Runnable onRead = () -> {
    };
    /** 사진의 base64 다. */
    public volatile String image = "AAAA";
    /** 문서 한 건의 답이다. */
    public volatile Function<String, Reply<Document>> document = url -> new Done<>(new Document(url, 200, null, new byte[0], "text/html"));

    /**
     * 참이면 읽기 식 답이 보고한 주소를 그 탭의 주소로 본다. 탭 창구 대역의 주소를 읽기 식 답과 맞추지 않는 통합 검사가 쓴다. 실제 서비스는 두 주소가 다르면
     * {@code page_changed} 로 거절한다.
     */
    public volatile boolean documentIsTab;

    private final Supplier<List<CdpTarget>> pages;
    private final Function<String, String> evaluated;
    private final Supplier<Map<String, String>> openers;
    private final Function<String, CdpTarget> create;
    private final List<String> order = new ArrayList<>();
    private final Set<String> temporary = new HashSet<>();


    /**
     * @param pages 열린 탭. Chrome 처럼 새 탭이 앞에 온다
     * @param evaluated 탭 번호에서 읽기 식의 {@code Runtime.evaluate} 답(JSON 글). 없으면 null
     * @param openers 탭에서 그 탭을 연 탭으로 가는 표
     * @param create 주소로 새 탭을 만든다
     */
    public FakeBrowserScreens(
        Supplier<List<CdpTarget>> pages, Function<String, String> evaluated, Supplier<Map<String, String>> openers,
        Function<String, CdpTarget> create) {
        this.pages = pages;
        this.evaluated = evaluated;
        this.openers = openers;
        this.create = create;
    }


    /** {@link FakeCdp} 의 탭과 읽기 식 답을 쓰는 서비스다. 주소로 가기와 목적지로 가는 단계는 그 탭의 주소를 옮긴다. */
    public static FakeBrowserScreens over(FakeCdp cdp) {
        FakeBrowserScreens screens = new FakeBrowserScreens(() -> List.copyOf(cdp.pages), tab -> cdp.responses.get("Runtime.evaluate"),
            () -> Map.copyOf(cdp.openers), url -> cdp.create(URI.create("http://fake"), url));
        screens.moved = (tabId, url) -> {
            cdp.pages.replaceAll(page -> page.id().equals(tabId) ? new CdpTarget(tabId, page.title(), url) : page);
            return url;
        };
        return screens;
    }


    /**
     * 서비스가 답하지 않을 때의 지금 화면이다. 원격 화면이 중계의 탭 목록만으로 도는 검사가 쓴다.
     */
    public static BrowserCurrentScreen relayOnly(CdpTargets targets, CdpConnector connector) {
        FakeBrowserScreens silent = new FakeBrowserScreens(List::of, tab -> null, Map::of, url -> targets.create(URI.create("http://fake"), url));
        silent.unreachable = true;
        return new BrowserCurrentScreen(targets, connector, silent, Mockito.mock(UserBrowserRepository.class));
    }


    /** 검사 사이에 기억과 설정을 비운다. */
    public synchronized void reset() {
        calls.clear();
        navigated.clear();
        acts.clear();
        actRules.clear();
        stops.clear();
        entries.clear();
        entering = entry -> new Done<>(entered(entry, true, null, 0, 0, entry.documentUrl()));
        navigateAnswer = null;
        actAnswer = null;
        acting = FakeBrowserScreens::allDone;
        rules.clear();
        documents.clear();
        order.clear();
        temporary.clear();
        current = null;
        answer = null;
        unreachable = false;
        // documentIsTab 은 만든 쪽의 설정이라 비우지 않는다
        onRead = () -> {
        };
        image = "AAAA";
        document = url -> new Done<>(new Document(url, 200, null, new byte[0], "text/html"));
    }


    /** 그 동작을 받은 횟수다. */
    public long count(String operation) {
        return calls.stream().filter(operation::equals).count();
    }


    @Override
    public synchronized Reply<Tabs> tabs(Target target, List<PluginTab> pluginTabs) {
        calls.add("screen.tabs");
        return unreachable ? new Unreachable<>() : new Done<>(snapshot(pluginTabs));
    }


    @Override
    public synchronized Reply<Tabs> tabsForScreen(Target target, List<PluginTab> pluginTabs) {
        calls.add("screen.tabs:screen");
        return unreachable ? new Unreachable<>() : new Done<>(snapshot(pluginTabs));
    }


    @Override
    public Reply<Screen> read(Target target, Rules sent) {
        return screen("screen.read", sent, false);
    }


    @Override
    public Reply<Screen> screenshot(Target target, Rules sent) {
        return screen("screen.screenshot", sent, true);
    }


    @SuppressWarnings("unchecked")
    private synchronized Reply<Screen> screen(String operation, Rules sent, boolean photo) {
        calls.add(operation);
        rules.add(sent);
        if (answer != null) {
            return (Reply<Screen>)answer;
        }
        Tabs tabs = snapshot(sent.pluginTabs());
        Tab page = tabs.tabs().stream().filter(tab -> tab.id().equals(tabs.currentTabId())).findFirst().orElse(null);
        if (page == null) {
            return refused(current == null ? "blocked_site" : "page_changed", "");
        }
        List<String> ancestors = ancestors(page.id());
        if (sent.excludedTabIds().contains(page.id()) || sent.relayTabIds().contains(page.id())
            || ancestors.stream().limit(MAX_DEPTH).anyMatch(id -> sent.relayTabIds().contains(id) || sent.loginTabIds().contains(id))) {
            return refused("tab_in_use", "");
        }
        String reply = evaluated.apply(page.id());
        JsonNode value = reply == null ? JSON.missingNode() : JSON.readTree(reply).path("result").path("value");
        String document = value.path("url").asString("");
        String before = documentIsTab && !document.isEmpty() && !document.startsWith("chrome-error://") ? document : page.url();
        Reply<Screen> site = site(before, sent.ownedSites());
        if (site != null) {
            return site;
        }
        if (!value.isObject()) {
            return refused("page_changed", "");
        }
        if (document.startsWith("chrome-error://")) {
            return refused("page_unreachable", "");
        }
        if (!document.isEmpty() && !document.equals(before)) {
            return refused("page_changed", "");
        }
        if (photo && (value.path("secret_filled").asBoolean(true) || value.path("frames_truncated").asBoolean(true)
            || !value.path("frames").isArray() || value.path("frames").size() > 0)) {
            return refused("secret_visible", "");
        }
        onRead.run();
        String after = pages.get().stream().filter(tab -> tab.id().equals(page.id())).map(CdpTarget::url).findFirst().orElse(null);
        if (after == null || !after.equals(page.url())) {
            return refused("page_changed", "");
        }
        return new Done<>(new Screen(page.id(), ancestors, before, before, before, photo ? null : value, photo ? image : null));
    }


    @Override
    public synchronized Reply<Document> document(Target target, String url, List<OwnedSite> ownedSites) {
        calls.add("document.read");
        documents.add(url);
        @SuppressWarnings("unchecked")
        Reply<Document> forced = (Reply<Document>)answer;
        return forced != null ? forced : document.apply(url);
    }


    @Override
    public synchronized Reply<Navigated> navigate(Target target, String url, List<OwnedSite> ownedSites, List<PluginTab> pluginTabs) {
        calls.add("screen.navigate");
        navigated.add(url);
        if (navigateAnswer != null) {
            return navigateAnswer;
        }
        if (unreachable) {
            return new Unreachable<>();
        }
        Reply<Navigated> site = site(url, ownedSites);
        if (site != null) {
            return site;
        }
        Tabs tabs = snapshot(pluginTabs);
        Tab page = tabs.tabs().stream().filter(tab -> tab.id().equals(tabs.currentTabId())).findFirst().orElseGet(() -> {
            CdpTarget blank = create.apply("about:blank");
            order.add(blank.id());
            return new Tab(blank.id(), blank.url());
        });
        return new Done<>(new Navigated(page.id(), page.url(), moved.apply(page.id(), url)));
    }


    /** 한 요청에 담는 단계 수의 상한이다. 본문이 서비스의 상한을 넘는 화면을 흉내 낼 때 줄인다. */
    public volatile int fits = Integer.MAX_VALUE;


    @Override
    public int fitting(Act act, Rules sent) {
        return Math.min(fits, act.steps().size());
    }


    /**
     * 조작을 받는다. 지금 화면이 그 창이 아니거나 쥔 창이면 실제 서비스처럼 거절한다. 그 밖에는 {@link #acting} 이 답을 정하고, 기본은 모든 단계를 했다고 답한다.
     * 목적지로 가는 단계는 그 창의 주소를 옮긴다. 멈춤을 먼저 받은 번호의 조작은 시작하지 않는다.
     */
    @Override
    public Reply<Acted> act(Target target, Act act, Rules sent) {
        synchronized (this) {
            calls.add("screen.act");
            acts.add(act);
            actRules.add(sent);
            if (actAnswer != null) {
                return actAnswer;
            }
            if (unreachable) {
                return new Unreachable<>();
            }
            if (stops.contains(act.actId())) {
                return new Done<>(new Acted(act.tabId(), 0, TAKEN, List.of()));
            }
            Tabs tabs = snapshot(sent.pluginTabs());
            Tab page = tabs.tabs().stream().filter(tab -> tab.id().equals(tabs.currentTabId())).findFirst().orElse(null);
            if (page == null || !page.id().equals(act.tabId())) {
                return refused("page_changed", "");
            }
            if (sent.excludedTabIds().contains(page.id()) || sent.relayTabIds().contains(page.id()) || ancestors(page.id()).stream().limit(MAX_DEPTH)
                .anyMatch(id -> sent.relayTabIds().contains(id) || sent.loginTabIds().contains(id))) {
                return refused("tab_in_use", "");
            }
        }
        // 조작이 도는 동안 멈춤이 들어올 수 있게 잠금 밖에서 답을 만든다
        Reply<Acted> reply = acting.apply(act);
        if (reply instanceof Done<Acted> done) {
            for (int i = 0; i < done.value().done(); i++) {
                ActStep step = act.steps().get(i);
                if (GOTO.equals(step.action())) {
                    moved.apply(act.tabId(), step.href());
                }
            }
        }
        return reply;
    }


    /** 모든 단계를 했다는 답이다. 단계마다 직전 주소와 문서, 대상 줄은 요청 그대로다. */
    public static Reply<Acted> allDone(Act act) {
        return new Done<>(stoppedAt(act, act.steps().size(), null));
    }


    /**
     * {@code done} 개를 하고 멈췄다는 답이다. 멈춘 까닭이 대상이 달라진 것이면 그 단계는 시작하지 않아 줄이 없고, 그 밖에는 멈춘 단계의 줄이 하나 더 있다.
     *
     * @param stopped 멈춘 까닭. 다 했으면 null
     */
    public static Acted stoppedAt(Act act, int done, String stopped) {
        int started = stopped == null || CHANGED.equals(stopped) || TAKEN.equals(stopped) ? done : Math.min(done + 1, act.steps().size());
        List<ActedStep> steps = new ArrayList<>();
        for (int i = 0; i < started; i++) {
            ActTarget sent = act.steps().get(i).target();
            steps.add(new ActedStep(act.documentUrl(), act.document(), new ActTarget(sent.ref(), sent.kind(), sent.label(), sent.human(), sent.state(), null)));
        }
        return new Acted(act.tabId(), done, stopped, steps);
    }


    /**
     * 여는 항목 누르기를 받는다. 닿지 못하게 해 두었으면 닿지 못하고, 멈춤을 먼저 받은 번호면 누르지 않는다. 그 밖에는 {@link #entering} 이 답을 정한다.
     */
    @Override
    public Reply<Entered> entry(Target target, Entry entry, Rules sent) {
        synchronized (this) {
            calls.add("screen.entry");
            entries.add(entry);
            if (unreachable) {
                return new Unreachable<>();
            }
            if (stops.contains(entry.actId())) {
                return new Done<>(entered(entry, false, TAKEN, 0, 0, entry.documentUrl()));
            }
        }
        // 누르는 동안 멈춤이 들어올 수 있게 잠금 밖에서 답을 만든다
        return entering.apply(entry);
    }


    /** 요청 그대로의 창과 문서, 대상 줄로 만든 여는 항목 누르기의 답이다. */
    public static Entered entered(Entry entry, boolean clicked, String stopped, int cut, int closed, String afterUrl) {
        ActTarget sent = entry.target();
        return new Entered(entry.tabId(), clicked, stopped, cut, closed, entry.documentUrl(), entry.document(),
            new ActTarget(sent.ref(), sent.kind(), sent.label(), sent.human(), sent.state(), null), afterUrl);
    }


    @Override
    public Reply<Void> stop(Target target, String actId) {
        calls.add("screen.stop");
        stops.add(actId);
        return unreachable ? new Unreachable<>() : new Done<>(null);
    }


    @Override
    public synchronized Reply<Void> trim(Target target, List<PluginTab> pluginTabs, int maxAttached, Set<String> guardedTabIds, boolean finishing) {
        calls.add("screen.trim");
        return unreachable ? new Unreachable<>() : new Done<>(null);
    }


    @Override
    public synchronized Reply<Void> recover(Target target, String tabId) {
        calls.add("screen.recover:" + tabId);
        return unreachable ? new Unreachable<>() : new Done<>(null);
    }


    @Override
    public synchronized Reply<String> openTemporary(Target target) {
        calls.add("screen.temporary.open");
        if (unreachable) {
            return new Unreachable<>();
        }
        String id = create.apply("about:blank").id();
        temporary.add(id);
        return new Done<>(id);
    }


    /** 창이 뜬 순서를 기억해 가장 나중에 뜬 살아 있는 창을 지금 화면으로 고른다. 임시 탭과 죽은 플러그인 창은 뺀다. */
    private Tabs snapshot(List<PluginTab> pluginTabs) {
        List<CdpTarget> all = pages.get();
        List<String> ids = all.stream().map(CdpTarget::id).filter(id -> !temporary.contains(id)).toList();
        order.retainAll(ids);
        ids.reversed().stream().filter(id -> !order.contains(id)).forEach(order::add);
        List<String> live = order.stream().filter(id -> live(id, pluginTabs)).toList();
        String chosen = current != null ? (live.contains(current) ? current : null) : (live.isEmpty() ? null : live.getLast());
        return new Tabs(chosen, all.stream().filter(page -> live.contains(page.id())).map(page -> new Tab(page.id(), page.url())).toList());
    }


    private boolean live(String id, List<PluginTab> pluginTabs) {
        List<String> chain = new ArrayList<>(List.of(id));
        chain.addAll(ancestors(id));
        for (String candidate : chain) {
            for (PluginTab plugin : pluginTabs) {
                if (plugin.id().equals(candidate)) {
                    return plugin.active() || plugin.guarded();
                }
            }
        }
        return true;
    }


    private List<String> ancestors(String id) {
        Map<String, String> parents = openers.get();
        List<String> found = new ArrayList<>();
        String next = parents.get(id);
        while (next != null && !next.equals(id) && !found.contains(next)) {
            found.add(next);
            next = parents.get(next);
        }
        return found;
    }


    private static <T> Reply<T> site(String url, List<OwnedSite> ownedSites) {
        if (BrowserTabControl.nonPublicAddress(url)) {
            return refused("blocked_site", "");
        }
        String host = WebHosts.host(url);
        return ownedSites.stream().filter(site -> host.equals(site.host()) || host.endsWith("." + site.host())).findFirst()
            .map(site -> FakeBrowserScreens.<T>refused("owned_site", site.connectorId())).orElse(null);
    }


    private static <T> Reply<T> refused(String code, String connectorId) {
        return new Refused<>(code, "", connectorId, "");
    }
}
