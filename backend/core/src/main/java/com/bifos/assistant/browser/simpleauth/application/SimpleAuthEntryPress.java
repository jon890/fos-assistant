package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthEntryOutcome;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 간편인증 칸 앞의 화면(로그인 방식 고르기, 간편인증 탭)에서 비서가 짚고 {@code mcp} 의 여는 항목 확인이 통과시킨 항목 하나를 대신 누른다
 * (docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」 의 「여는 항목 누르기」, 설계 DECISION14).
 *
 * <p>탭을 에이전트 쪽으로 쥔 채 화면을 다시 읽어 확인 때와 같은 요소(신원)일 때만 누른다. 누르는 동안 그 탭의 문서 요청을 멈춰 세워 OAuth 승인 주소와 다른 사이트로
 * 가는 최상위 이동을 끊고, 그 탭이 여는 새 창은 닫는다. 끊는 장치를 켜지 못하면 누르지 않는다. 누르는 것은 탭마다 한 번이고, 누른 항목은 기억해 두어 카드 요청이
 * 여는 항목을 적지 않으면 새로 연 인증 탭에서 그 화면을 다시 만들 때 쓴다. 주소와 화면 글을 로그에 넣지 않는다. CDP 를 부르므로 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SimpleAuthEntryPress {

    /** 누른 항목을 기억하는 시간이다. 간편인증 카드가 열려 있을 수 있는 시간과 맞춘다. */
    private static final Duration REMEMBER = Duration.ofMinutes(10);
    /** 새 칸으로 보는 입력 칸의 종류다. 이름, 생년월일, 휴대폰, 주민등록번호 뒷자리 칸이 이 모양이다. */
    private static final Set<String> FIELD_TYPES = Set.of("", "text", "tel", "number", "password");

    private final BrowserTabControl tabs;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserUsage usage;
    private final BrowserAgentTabs agentTabs;
    private final SimpleAuthScreens screens;
    private final BrowserOwnership owners;
    /** 사용자와 탭마다 누른 항목이다. 다시 뜨면 잊고, 그때는 한 번 더 누를 수 있다. */
    private final Map<String, Pressed> pressed = new ConcurrentHashMap<>();
    /** 누른 뒤 새 칸을 기다리는 간격과 상한이다. 이 동안 이동을 끊는 장치가 켜져 있다. 테스트가 줄인다. */
    private volatile Duration poll = Duration.ofMillis(300);
    private volatile Duration limit = Duration.ofSeconds(5);


    void timing(Duration pollEvery, Duration upTo) {
        this.poll = pollEvery;
        this.limit = upTo;
    }


    /**
     * 그 탭의 그 요소({@code ref}, 읽기 도구의 요소 번호)를 누르고 간편인증 칸이 나오는지 본다.
     *
     * @param identity 여는 항목 확인이 본 문서와 요소의 신원({@link PageRead#document()}, {@link PageRead#identity(String)}). 지금 화면의 문서나 같은
     * 번호 요소가 이와 다르면 누르지 않는다
     */
    public SimpleAuthEntryOutcome open(Long userId, String tab, String ref, List<Object> identity) {
        String key = key(userId, tab);
        if (remembered(key).isPresent()) {
            return SimpleAuthEntryOutcome.ALREADY;
        }
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return SimpleAuthEntryOutcome.UNREADABLE;
        }
        RunningBrowser browser = running.get();
        if (owners.human(userId)) {
            return SimpleAuthEntryOutcome.UNREADABLE;
        }
        try (BrowserUsageHandle used = usage.open(browser.browser().id())) {
            List<CdpTarget> pages = targets.list(browser.cdp());
            // 지킬 탭과 로그인 탭, 다른 일이 쥔 탭은 누르지 않는다. 일반 누르기와 같은 판정이다
            Set<String> blocked = tabs.blocked(userId, browser, pages);
            Optional<CdpTarget> page = pages.stream().filter(each -> each.id().equals(tab) && !blocked.contains(each.id())).findFirst();
            if (page.isEmpty()) {
                return SimpleAuthEntryOutcome.UNREADABLE;
            }
            // 사건을 켜면 이미 있던 창의 생성 사건도 온다. 그 창은 닫지 않는다
            Guard guard = new Guard(tab, pages.stream().map(CdpTarget::id).collect(Collectors.toSet()));
            try (BrowserUsageHandle held = agentTabs.hold(browser.browser().id(), tab);
                CdpConnection windows = connector.connectBrowser(browser.cdp(), guard::window, () -> {
                });
                CdpConnection connection = connector.connect(browser.cdp(), tab, guard::request, () -> {
                })) {
                guard.connections(connection, windows);
                return press(connection, guard, key, page.get().url(), ref, identity, () -> owners.human(userId));
            }
        } catch (CompletionException | IllegalStateException ex) {
            log.warn("simple auth entry press failed kind={}", ex.getClass().getSimpleName());
            return SimpleAuthEntryOutcome.UNREADABLE;
        }
    }


    /** 그 탭에서 이 도구가 누른 여는 항목이다. 판정한 화면과 호스트가 같을 때만 준다. */
    public Optional<SimpleAuthPlan.Target> pressedEntry(Long userId, String tab, String host) {
        return remembered(key(userId, tab)).filter(each -> each.host().equals(host)).map(Pressed::entry);
    }


    private SimpleAuthEntryOutcome press(CdpConnection connection, Guard guard, String key, String url, String ref, List<Object> identity,
        BooleanSupplier human) {
        Predicate<String> readable = each -> !BrowserTabControl.nonPublicAddress(each);
        PageRead before = BrowserTabControl.readNow(connection, url, readable);
        if (before.status() != PageReadStatus.OK) {
            return SimpleAuthEntryOutcome.UNREADABLE;
        }
        Optional<Map<String, Object>> element = before.element(ref);
        Optional<String> site = LoginSites.site(before.site());
        if (element.isEmpty() || !List.of(before.document(), before.identity(ref)).equals(identity) || !pressable(element.get(), site)) {
            return SimpleAuthEntryOutcome.INVALID;
        }
        Optional<SimpleAuthPlan.Target> target = screens.entryTarget(connection, ref);
        if (site.isEmpty() || target.isEmpty()) {
            return SimpleAuthEntryOutcome.BLOCKED;
        }
        if (!guard.arm(site.get())) {
            return SimpleAuthEntryOutcome.UNGUARDED;
        }
        // 누르기 전에 자리를 잡는다. 같은 탭으로 동시에 와도 다시 누르지 않는다. 누르지 않고 끝나는 길에서는 자리를 놓는다
        Pressed mine = new Pressed(before.site(), target.get(), System.nanoTime());
        if (pressed.putIfAbsent(key, mine) != null) {
            return SimpleAuthEntryOutcome.ALREADY;
        }
        if (human.getAsBoolean()) {
            // 사람이 「직접 할게요」 로 가져갔다. 누르지 않는다
            pressed.remove(key, mine);
            return SimpleAuthEntryOutcome.UNREADABLE;
        }
        guard.watch();
        if (!BrowserTabControl.clickNow(connection, ref, String.valueOf(element.get().get("kind")), String.valueOf(element.get().get("label")))) {
            // 식이 요소를 다시 찾지 못해 누르지 않았다
            pressed.remove(key, mine);
            return SimpleAuthEntryOutcome.INVALID;
        }
        log.info("simple auth entry pressed");
        boolean opened = awaitFields(connection, url, readable, before, guard);
        if (guard.stopped()) {
            log.info("simple auth entry navigation stopped");
            return SimpleAuthEntryOutcome.LEFT;
        }
        return opened ? SimpleAuthEntryOutcome.OPENED : SimpleAuthEntryOutcome.NO_FIELDS;
    }


    /** 새 글자 칸이 나올 때까지 다시 읽는다. 문서가 바뀌었으면 보이는 글자 칸이 모두 새 칸이다. 이동이나 새 창을 막았으면 그만 본다. */
    private boolean awaitFields(CdpConnection connection, String url, Predicate<String> readable, PageRead before, Guard guard) {
        Set<List<Object>> seen = fields(before);
        long deadline = System.nanoTime() + limit.toNanos();
        do {
            sleep(poll);
            if (guard.stopped()) {
                return false;
            }
            PageRead now;
            try {
                now = BrowserTabControl.readNow(connection, url, readable);
            } catch (CompletionException | IllegalStateException ex) {
                // 문서가 바뀌는 중이다. 다음 차례에 다시 읽는다
                continue;
            }
            if (now.status() != PageReadStatus.OK) {
                continue;
            }
            Set<List<Object>> current = fields(now);
            if (!now.document().equals(before.document()) ? !current.isEmpty() : !seen.containsAll(current)) {
                return !guard.stopped();
            }
        } while (System.nanoTime() < deadline);
        return false;
    }


    /**
     * 탭을 쥔 채 다시 읽은 요소에 여는 항목 확인의 정적 판정을 다시 한다. 글자 칸과 고를 칸이 아니고, 사람만 할 요소면 목적지가 공개 웹이 아닌 링크(blocked)뿐이며,
     * 목적지를 아는 링크는 같은 사이트이고 OAuth 승인 주소가 아니어야 한다.
     */
    private static boolean pressable(Map<String, Object> element, Optional<String> site) {
        Object kind = element.get("kind");
        boolean typing = "select".equals(kind) || "textarea".equals(kind) || "editor".equals(kind)
            || ("input".equals(kind) && !Boolean.TRUE.equals(element.get("toggle")));
        boolean human = Boolean.TRUE.equals(element.get("human_only")) && !"blocked".equals(element.get("reason"));
        boolean leaving = element.get(PageRead.HREF) instanceof String href
            && (OAuthRequests.authorize(href) || site.isEmpty() || !LoginSites.urlSite(href).equals(site));
        return !typing && !human && !leaving;
    }


    /** 글자 칸의 종류와 이름이다. 요소 번호는 화면이 바뀌면 밀리므로 넣지 않는다. */
    private static Set<List<Object>> fields(PageRead read) {
        return read.elements().stream().filter(each -> "input".equals(each.get("kind")) && !Boolean.TRUE.equals(each.get("toggle")))
            .filter(each -> FIELD_TYPES.contains(String.valueOf(Objects.requireNonNullElse(each.get("input_type"), ""))))
            .map(each -> List.<Object>of(String.valueOf(each.get("label")), String.valueOf(each.get("input_type")))).collect(Collectors.toSet());
    }


    private Optional<Pressed> remembered(String key) {
        long now = System.nanoTime();
        pressed.values().removeIf(each -> now - each.at() > REMEMBER.toNanos());
        return Optional.ofNullable(pressed.get(key));
    }


    private static String key(Long userId, String tab) {
        return userId + "\n" + tab;
    }


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", ex);
        }
    }


    private record Pressed(String host, SimpleAuthPlan.Target entry, long at) {
    }

    /**
     * 누르는 동안 이동과 새 창을 끊는다. 사건은 CDP 처리기 스레드에서 오므로 답을 기다리지 않고 보낸다. 멈춰 세운 문서 요청은 공개 웹 주소이고 OAuth 승인 주소가
     * 아니며, 최상위 문서면 같은 사이트일 때만 이어 간다. 그 탭이 연 새 창은 닫는다.
     */
    private static final class Guard {
        private final String tab;
        private final AtomicReference<CdpConnection> page = new AtomicReference<>();
        private final AtomicReference<CdpConnection> browser = new AtomicReference<>();
        private final AtomicBoolean stopped = new AtomicBoolean();
        private volatile String site;
        private volatile String mainFrame = "";

        /** 사건을 켜기 전에 있던 창이다. 그 창의 생성 사건은 무시한다. */
        private final Set<String> existing;
        /** 누르기 직전에 켠다. 그 전의 새 창 사건은 누르기와 무관하다. */
        private volatile boolean watching;


        private Guard(String tab, Set<String> existing) {
            this.tab = tab;
            this.existing = Set.copyOf(existing);
        }


        void watch() {
            watching = true;
        }


        void connections(CdpConnection pageConnection, CdpConnection browserConnection) {
            page.set(pageConnection);
            browser.set(browserConnection);
        }


        /** 새 창 사건과 문서 요청 멈춤을 켠다. 하나라도 켜지 못하면 거짓이고 부르는 쪽은 누르지 않는다. */
        boolean arm(String pageSite) {
            this.site = pageSite;
            try {
                browser.get().send("Target.setDiscoverTargets", Map.of("discover", true)).join();
                mainFrame = page.get().send("Page.getFrameTree", Map.of()).join().path("frameTree").path("frame").path("id").asString("");
                page.get().send("Fetch.enable", Map.of("patterns", List.of(Map.of("urlPattern", "*", "resourceType", "Document", "requestStage", "Request"))))
                    .join();
                return !mainFrame.isEmpty();
            } catch (RuntimeException ex) {
                log.warn("simple auth entry guard failed kind={}", ex.getClass().getSimpleName());
                return false;
            }
        }


        boolean stopped() {
            return stopped.get();
        }


        /** 그 탭 연결의 사건이다. 멈춰 세운 문서 요청을 이어 가거나 끊는다. */
        void request(CdpEvent event) {
            if (!"Fetch.requestPaused".equals(event.method()) || page.get() == null) {
                return;
            }
            String id = event.params().path("requestId").asString("");
            boolean allowed;
            try {
                allowed = allowed(event.params());
            } catch (RuntimeException ex) {
                // 판정하지 못한 이동은 끊는다. 처리기 예외는 연결 쪽이 삼켜 요청이 그대로 지나갈 수 있다
                allowed = false;
            }
            if (allowed) {
                page.get().send("Fetch.continueRequest", Map.of("requestId", id));
                return;
            }
            stopped.set(true);
            page.get().send("Fetch.failRequest", Map.of("requestId", id, "errorReason", "BlockedByClient"));
        }


        private boolean allowed(JsonNode params) {
            String url = params.path("request").path("url").asString("");
            boolean top = mainFrame.equals(params.path("frameId").asString(""));
            return !BrowserTabControl.nonPublicAddress(url) && !OAuthRequests.authorize(url)
                && (!top || LoginSites.urlSite(url).filter(each -> each.equals(site)).isPresent());
        }


        /** 브라우저 연결의 사건이다. 그 탭이 연 새 창을 닫는다. */
        void window(CdpEvent event) {
            if (!"Target.targetCreated".equals(event.method()) || browser.get() == null) {
                return;
            }
            JsonNode info = event.params().path("targetInfo");
            String id = info.path("targetId").asString("");
            if (watching && !existing.contains(id) && tab.equals(info.path("openerId").asString("")) && "page".equals(info.path("type").asString(""))) {
                stopped.set(true);
                browser.get().send("Target.closeTarget", Map.of("targetId", id));
            }
        }
    }
}
