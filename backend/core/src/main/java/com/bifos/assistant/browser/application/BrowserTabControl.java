package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.dto.TabCloseResult;
import com.bifos.assistant.browser.application.dto.TabRef;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.BrowserWorkTabs;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 에이전트가 그 사용자의 「내 브라우저」 에서 탭을 보고 열고 닫는다(docs/features/browser/agent-browser/design.md 의 「PR1 도구」).
 *
 * <p>사용자 번호로만 브라우저를 고른다. 다른 사용자의 탭 번호를 받아도 그 사용자의 브라우저에서 찾지 못해 건너뛴다. 에이전트가 쥔 탭과 넘기기
 * 카드가 지키는 탭, 그룹이 막는 사이트({@link BrowserSiteBlocks})의 탭은 목록에서 빼고 닫지도 읽지도 않는다. 구매를 이어 가도록 넘긴 탭은 해당
 * 대화와 하위 작업에서 목록에 보이고 읽힌다. 켜고 끄는 스위치의 판정은 부르는 쪽({@link BrowserAgentControl})이 한다. 실패 결과에 탭 제목과
 * 주소를 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserTabControl {

    /** 연 탭을 따라 올라가는 깊이의 상한이다. */
    private static final int MAX_LOGIN_OPENER_DEPTH = 5;
    /** 0 으로 시작하지 않는 네 마디 십진 IPv4 표기다. */
    private static final Pattern IPV4 = Pattern.compile("^((25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])$");
    /** 마디가 모두 숫자나 0x 16진수인 호스트다. 브라우저가 IP 로 읽는다. */
    /** 받는 호스트 모양이다. 괄호 든 IPv6 이거나 소문자 ASCII 이름이다. */
    private static final Pattern HOST = Pattern.compile("^(\\[[0-9a-f:.]+]|[a-z0-9._-]+)$");
    /** 사진의 JPEG 품질이다. 글자를 읽을 수 있고 크기가 작은 값이다. */
    private static final int SCREENSHOT_QUALITY = 70;
    /** 사진의 base64 글자 수 상한이다. 약 2MB 다. */
    static final int MAX_SCREENSHOT_BASE64 = 2 * 1024 * 1024 * 4 / 3;
    private static final Pattern NUMERIC = Pattern.compile("^(0x[0-9a-f]*|[0-9]+)(\\.(0x[0-9a-f]*|[0-9]+))*$");

    private final UserBrowserRepository repository;
    private final UserBrowserService browsers;
    private final BrowserRuntime runtime;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserAgentTabs agentTabs;
    private final BrowserKeptTabs keptTabs;
    private final BrowserOwnership owners;
    private final BrowserUsage usage;
    private final BrowserSiteBlocks sites;
    private final BrowserLoginHold loginHold;
    private final BrowserStartupCookies startupCookies;
    private final BrowserWorkTabs workTabs;


    /** 그 주소의 지문이다. 승인 카드와 실행이 같은 값을 쓴다. */
    public static String urlHash(String url) {
        return Sha256.hex(url == null ? "" : url);
    }


    /** 사람이 쓰는 탭 목록이다. 브라우저가 꺼져 있으면 켜지 않고 빈 목록이다. */
    public BrowserTabs list(Long userId) {
        return list(userId, null);
    }


    /** 그 범위에 구매를 이어 가도록 넘긴 탭도 목록에 넣는다. */
    public BrowserTabs list(Long userId, BrowserTabScope scope) {
        Optional<RunningBrowser> running = running(userId);
        if (running.isEmpty()) {
            return new BrowserTabs(false, List.of());
        }
        List<CdpTarget> pages = targets.list(running.get().cdp());
        Set<String> blocked = blocked(userId, running.get(), pages, scope);
        Predicate<String> blockedSite = sites.forUser(userId);
        return new BrowserTabs(true, pages.stream()
            .filter(page -> !blocked.contains(page.id()) && !blockedSite.test(page.url()))
            .toList());
    }


    /**
     * 그 주소로 새 탭을 연다. 꺼져 있으면 {@code start} 가 참일 때만 켠다. 먼저 살펴보기는 켜지 않는다(profile-browser-sync 설계 DECISION9).
     *
     * @return 연 탭 번호. 꺼져 있고 켜지 않았으면 빈 값이다
     * @throws IllegalArgumentException 주소가 공개 웹 주소가 아니거나 막는 사이트다
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}. 켜지 못하면 {@link UserBrowserService#ensureRunning} 의 오류
     */
    public Optional<String> open(Long userId, String url, boolean start) {
        requireWebAddress(url);
        if (sites.forUser(userId).test(url)) {
            throw new IllegalArgumentException("browser tab url is a blocked site");
        }
        requireNotHeld(userId);
        Optional<BrowserEndpoint> ready = start
            ? Optional.of(browsers.ensureRunning(userId))
            : running(userId).map(browser -> new BrowserEndpoint(browser.browser().id(), browser.cdp()));
        if (ready.isEmpty()) {
            return Optional.empty();
        }
        BrowserEndpoint endpoint = ready.get();
        try (BrowserUsageHandle ignored = usage.open(endpoint.browserId())) {
            String id = targets.create(endpoint.cdp(), url).id();
            workTabs.opened(userId, null, id); // 그 순간 차례를 쥔 일의 탭이다(browser-lock 설계 「비서 일의 탭」)
            browsers.touch(userId);
            return Optional.of(id);
        }
    }


    /**
     * 그 탭의 보이는 글과 누를 수 있는 요소를 읽는다. 화면을 바꾸지 않는다. 꺼진 브라우저는 켜지 않는다. 붙기 전에 탭이 목록에 있고 공개 웹
     * 주소이면서 막는 사이트가 아닌지 보고, 식이 돈 페이지의 주소도 같은 판정으로 본다. 읽은 뒤 탭 주소가 그대로인지 다시 본다. 그 사이 다른
     * 페이지로 갔으면 읽은 것을 버린다.
     *
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     * @throws IllegalStateException CDP 에 닿지 못했거나 읽기 식이 실패했다
     */
    public PageRead read(Long userId, String tabId) {
        return read(userId, tabId, null);
    }


    /** 탭을 그대로 읽되, 그 범위에 구매를 이어 가도록 넘긴 탭도 읽을 수 있다. */
    public PageRead read(Long userId, String tabId, BrowserTabScope scope) {
        return onPage(userId, tabId, scope, BrowserTabControl::readOn);
    }


    /**
     * 그 탭의 보이는 영역을 JPEG 로 찍는다. 읽기({@link #read})와 같은 판정을 거친다. 비밀번호 칸이 아닌 비밀 칸에 값이 있거나 막는 사이트의 화면이
     * 끼워져 있으면 찍지 않는다(「PR4 화면 사진」). 찍은 뒤 탭 주소가 바뀌었으면 사진을 버린다. 사진은 {@link PageRead#image()} 에 담고 글과 요소는 비운다.
     *
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     * @throws IllegalStateException CDP 에 닿지 못했거나 식이 실패했다
     */
    public PageRead screenshot(Long userId, String tabId) {
        return screenshot(userId, tabId, null);
    }


    /** 읽기와 같이, 그 범위에 구매를 이어 가도록 넘긴 탭도 찍을 수 있다. */
    public PageRead screenshot(Long userId, String tabId, BrowserTabScope scope) {
        return onPage(userId, tabId, scope, (connection, context, url, readable) -> {
            PageRead read = readOn(connection, context, url, readable);
            if (read.status() != PageReadStatus.OK) {
                return read;
            }
            if (read.shotUnsafe() || !framesReadable(connection.send("Page.getFrameTree", Map.of()).join().path("frameTree"), readable)) {
                return PageRead.failed(PageReadStatus.SECRET_VISIBLE);
            }
            String data = connection.send("Page.captureScreenshot", Map.of("format", "jpeg", "quality", SCREENSHOT_QUALITY))
                .join().path("data").asString("");
            if (data.isEmpty()) {
                throw new IllegalStateException("screenshot missing");
            }
            // 찍는 사이 다른 문서로 옮겨 갔으면 읽은 문서와 다른 화면이라 버린다. 주소를 확인하지 못해도 버린다
            String after = BlockedSites.host(evaluate(connection, context, "location.href").path("result").path("value").asString(""));
            if (!after.equals(read.site())) {
                return PageRead.failed(PageReadStatus.PAGE_CHANGED);
            }
            return data.length() > MAX_SCREENSHOT_BASE64 ? PageRead.failed(PageReadStatus.TOO_LARGE) : PageRead.image(read.site(), data);
        });
    }


    /**
     * 끼워진 화면들이 지금 있는 주소가 모두 읽어도 되는 주소인가. 페이지가 꾸미지 못하는 CDP 의 frame 주소라, 끼운 뒤 다른 곳으로 옮겨 간 화면도
     * 잡는다. 빈 화면({@code about:blank}, {@code about:srcdoc})은 끼운 문서와 같은 출처라 읽기 식이 안을 본다.
     */
    static boolean framesReadable(JsonNode tree, Predicate<String> readable) {
        for (JsonNode child : tree.path("childFrames")) {
            String url = child.path("frame").path("url").asString("");
            if (!(url.equals("about:blank") || url.equals("about:srcdoc") || readable.test(url)) || !framesReadable(child, readable)) {
                return false;
            }
        }
        return true;
    }


    /** 붙은 탭에서 하는 읽기 한 번이다. */
    @FunctionalInterface
    private interface PageWork {
        PageRead run(CdpConnection connection, long context, String url, Predicate<String> readable);
    }


    /** 읽기와 사진이 함께 쓰는 판정과 연결이다. 붙기 전과 뒤에 탭이 읽어도 되는 탭인지 보고, 뒤에 주소가 바뀌었으면 결과를 버린다. */
    private PageRead onPage(Long userId, String tabId, BrowserTabScope scope, PageWork work) {
        requireNotHeld(userId);
        Optional<RunningBrowser> running = running(userId);
        if (running.isEmpty()) {
            return PageRead.failed(PageReadStatus.BROWSER_STOPPED);
        }
        URI cdp = running.get().cdp();
        Predicate<String> readable = readable(userId);
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            List<CdpTarget> pages = targets.list(cdp);
            Set<String> busy = busyTabs(userId, running.get(), pages);
            Optional<CdpTarget> page = pages.stream().filter(each -> each.id().equals(tabId) && !busy.contains(each.id())).findFirst();
            if (page.isEmpty()) {
                return PageRead.failed(PageReadStatus.UNKNOWN_TAB);
            }
            BrowserTabProtection protection = protection(userId, running.get(), tabId, scope);
            if (protection == BrowserTabProtection.KEPT) {
                return PageRead.failed(PageReadStatus.UNKNOWN_TAB);
            }
            if (!readable.test(page.get().url())) {
                return PageRead.failed(PageReadStatus.BLOCKED_SITE);
            }
            PageRead read;
            try (CdpConnection connection = connector.connect(cdp, tabId, event -> {
            }, () -> {
            })) {
                read = work.run(connection, isolatedContext(connection), page.get().url(), readable);
            } catch (CompletionException ex) {
                throw new IllegalStateException("page read failed", ex);
            }
            String before = urlHash(page.get().url());
            boolean same = targets.list(cdp).stream().anyMatch(each -> each.id().equals(tabId) && urlHash(each.url()).equals(before));
            if (protection == BrowserTabProtection.PURCHASE && protection(userId, running.get(), tabId, scope) != BrowserTabProtection.PURCHASE) {
                return PageRead.failed(PageReadStatus.UNKNOWN_TAB);
            }
            browsers.touch(userId);
            return same || read.status() != PageReadStatus.OK ? read : PageRead.failed(PageReadStatus.PAGE_CHANGED);
        }
    }


    /**
     * 그 탭들을 닫는다. 지금 없거나, 주소의 지문이 다르거나, 에이전트가 쥐었거나, 넘기기 카드가 지키는 탭은 건너뛴다. 꺼져 있으면 켜지 않고
     * 모두 건너뛴다. 닫다 실패한 탭도 건너뛴 것으로 센다.
     *
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public TabCloseResult close(Long userId, List<TabRef> refs) {
        requireNotHeld(userId);
        Optional<RunningBrowser> running = running(userId);
        if (running.isEmpty()) {
            return new TabCloseResult(0, refs.size());
        }
        URI cdp = running.get().cdp();
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            List<CdpTarget> pages = targets.list(cdp);
            Map<String, CdpTarget> byId = pages.stream().collect(Collectors.toMap(CdpTarget::id, Function.identity(), (a, b) -> a));
            Set<String> blocked = blocked(userId, running.get(), pages);
            Predicate<String> blockedSite = sites.forUser(userId);
            int closed = 0;
            for (TabRef ref : refs) {
                CdpTarget page = byId.get(ref.id());
                if (page == null || blocked.contains(page.id()) || blockedSite.test(page.url()) || !urlHash(page.url()).equals(ref.urlHash())) {
                    continue;
                }
                try {
                    targets.close(cdp, page.id());
                    closed++;
                } catch (RuntimeException ex) {
                    log.warn("browser tab close failed kind={}", ex.getClass().getSimpleName());
                }
            }
            browsers.touch(userId);
            return new TabCloseResult(closed, refs.size() - closed);
        }
    }


    /**
     * 격리된 실행 공간을 만들고 그 번호를 돌려준다. 페이지 스크립트가 바꿔 끼운 내장 함수가 사람만 할 요소의 판정을 지우지 못하게 한다.
     *
     * <p>먼저 {@code Inspector.enable} 을 보낸다. 렌더러가 이미 죽은 탭이면 Chrome 이 그 답보다 먼저 {@code Inspector.targetCrashed} 를
     * 보내므로 연결이 이 명령을 바로 {@link com.bifos.assistant.browser.domain.CdpFailure.Kind#CRASHED} 로 끝낸다. 죽은 탭은 새로 고치기 전까지
     * 다른 명령에 답하지 않아, 보내지 않으면 명령 시간 초과(10초)까지 기다린다(2026-12-05 로컬 Chrome 으로 확인).
     *
     * @throws IllegalStateException 공간을 만들지 못했다. 렌더러가 죽었으면 원인 사슬에 {@code CRASHED} 가 있다
     */
    static long isolatedContext(CdpConnection connection) {
        connection.send("Inspector.enable", Map.of()).join();
        String frame = connection.send("Page.getFrameTree", Map.of()).join().path("frameTree").path("frame").path("id").asString("");
        long context = connection.send("Page.createIsolatedWorld", Map.of("frameId", frame, "worldName", "fos-page-read"))
            .join().path("executionContextId").asLong(0);
        if (frame.isEmpty() || context == 0) {
            throw new IllegalStateException("page read context missing");
        }
        return context;
    }


    /**
     * 그 공간에서 읽기 식을 한 번 돌린다. 식이 돈 주소가 {@code readable} 을 지나지 않으면 {@link PageReadStatus#PAGE_CHANGED} 다.
     *
     * @param readable {@link #readable(Long)} 이 만든 그 사용자의 판정
     */
    static PageRead readOn(CdpConnection connection, long context, String url, Predicate<String> readable) {
        return PageReadScript.parse(evaluate(connection, context, PageReadScript.EXPRESSION), BlockedSites.host(url), readable);
    }


    /** 그 공간에서 식 하나를 돌리고 CDP 의 답을 그대로 돌려준다. */
    static JsonNode evaluate(CdpConnection connection, long context, String expression) {
        return connection.send("Runtime.evaluate", Map.of("expression", expression, "returnByValue", true, "contextId", context)).join();
    }


    /** 그 사용자의 켜져 있는 브라우저와 CDP 주소다. 꺼져 있거나 쿠키 삭제가 남아 있으면 빈 값이다. */
    public Optional<RunningBrowser> running(Long userId) {
        // 정상 삭제가 끝나는 동안 로그인 탭을 닫는 쪽에서 브라우저가 꺼졌다고 보지 않게 한다.
        return loginHold.exclusive(userId, () -> repository.findByUserId(userId)
            .filter(browser -> browser.status() == UserBrowserStatus.RUNNING && browser.containerId() != null)
            .filter(browser -> !startupCookies.pending(userId))
            .flatMap(browser -> runtime.cdpAddress(browser.containerId()).map(cdp -> new RunningBrowser(browser, cdp))));
    }


    /**
     * 로그인 잠금이 있는 동안 연 탭을 따라 올라가 지키는 로그인 탭에 닿는 탭이다. 간편 로그인 팝업을 지킬 탭에 넣기 전의 짧은 사이에도 에이전트 도구가 보지
     * 못하게 한다(in-chat-login 설계 「PR7 고른 단추와 새 탭, 팝업」). 연 탭을 읽지 못하면 지키는 탭 밖의 탭을 모두 가린다.
     */
    private Set<String> openedByLoginTabs(Long userId, RunningBrowser running, List<CdpTarget> pages) {
        Set<String> guarded = loginHold.guarded(userId);
        if (!loginHold.held(userId) || guarded.isEmpty()) {
            return Set.of();
        }
        Map<String, String> openers;
        try {
            openers = connector.openers(running.cdp());
        } catch (RuntimeException ex) {
            log.warn("browser login opener lookup failed kind={}", ex.getClass().getSimpleName());
            return pages.stream().map(CdpTarget::id).collect(Collectors.toSet());
        }
        Set<String> opened = new HashSet<>();
        for (CdpTarget page : pages) {
            String current = openers.get(page.id());
            for (int depth = 0; current != null && depth < MAX_LOGIN_OPENER_DEPTH; depth++) {
                if (guarded.contains(current)) {
                    opened.add(page.id());
                    break;
                }
                current = openers.get(current);
            }
        }
        return opened;
    }


    /** 에이전트가 쥔 탭과 지킬 탭, Control Plane 이 로그인 칸에 넣는 로그인 탭이다. 지킬 탭을 판정하지 못하면 그 탭을 지킨다. */
    Set<String> blocked(Long userId, RunningBrowser running, List<CdpTarget> pages) {
        return blocked(userId, running, pages, null);
    }


    private Set<String> blocked(Long userId, RunningBrowser running, List<CdpTarget> pages, BrowserTabScope scope) {
        Set<String> blocked = busyTabs(userId, running, pages);
        for (CdpTarget page : pages) {
            if (!blocked.contains(page.id()) && protection(userId, running, page.id(), scope) == BrowserTabProtection.KEPT) {
                blocked.add(page.id());
            }
        }
        return blocked;
    }


    /** 구매 허락으로 조작하기 직전에도 이 범위가 이어 갈 탭인지 확인한다. */
    Optional<CdpTarget> purchaseTarget(Long userId, RunningBrowser running, List<CdpTarget> pages, String tabId, BrowserTabScope scope) {
        if (busyTabs(userId, running, pages).contains(tabId) || protection(userId, running, tabId, scope) != BrowserTabProtection.PURCHASE) {
            return Optional.empty();
        }
        return pages.stream().filter(page -> page.id().equals(tabId)).findFirst();
    }


    private Set<String> busyTabs(Long userId, RunningBrowser running, List<CdpTarget> pages) {
        Set<String> blocked = new HashSet<>(agentTabs.agentTabs(running.browser().id(), running.cdp(), pages));
        blocked.addAll(loginHold.guarded(userId));
        blocked.addAll(openedByLoginTabs(userId, running, pages));
        blocked.addAll(workTabs.hidden(userId, running.browser().startedAt())); // 다른 일의 탭과 닫을 탭(browser-lock 설계 「비서 일의 탭」)
        return blocked;
    }


    private BrowserTabProtection protection(Long userId, RunningBrowser running, String tabId, BrowserTabScope scope) {
        try {
            return running.browser().startedAt() == null ? BrowserTabProtection.KEPT
                : keptTabs.protection(userId, tabId, running.browser().startedAt(), scope);
        } catch (RuntimeException ex) {
            log.warn("browser kept tab check failed kind={}", ex.getClass().getSimpleName());
            return BrowserTabProtection.KEPT;
        }
    }


    private void requireNotHeld(Long userId) {
        if (owners.human(userId)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
    }


    /** 그 사용자가 읽어도 되는 주소인지의 판정이다. 공개 웹 주소이고 그 그룹이 막는 사이트가 아니다. 한 동작에 한 번 만든다. */
    Predicate<String> readable(Long userId) {
        Predicate<String> blockedSite = sites.forUser(userId);
        return url -> {
            try {
                requireWebAddress(url);
            } catch (IllegalArgumentException ex) {
                return false;
            }
            return !blockedSite.test(url);
        };
    }


    /**
     * 사람이 보는 웹 주소인지 본다. {@code http}, {@code https} 이고, 브라우저 망 안이나 그 기계를 가리키는 주소(localhost, 점 없는 호스트,
     * loopback·사설·link-local IP)가 아니어야 한다. 이름 풀이는 하지 않는다. 막는 사이트는 {@link BrowserSiteBlocks} 가 따로 본다.
     *
     * <p>{@code URI} 로 읽지 않는다. Chrome 은 쿼리의 {@code |} 같은 글자를 그대로 두고 열어, {@code URI} 로 읽으면 공개 페이지를 읽지
     * 못한다. 호스트는 {@link BlockedSites#host} 로 꺼내고 ASCII 글자, 숫자, 점, 하이픈, 밑줄과 괄호 든 IPv6 만 받는다. {@code %} 로 숨긴
     * 숫자 꼴 호스트를 Chrome 이 풀어 내부 주소로 가는 길을 막는다.
     */
    public static void requireWebAddress(String url) {
        String address = url == null ? "" : url.strip();
        int separator = address.indexOf("://");
        String scheme = separator < 0 ? "" : address.substring(0, separator).toLowerCase(Locale.ROOT);
        String host = BlockedSites.host(address);
        if (!("http".equals(scheme) || "https".equals(scheme)) || address.chars().anyMatch(c -> c < 0x21 || c == 0x7f)
            || !HOST.matcher(host).matches() || internalHost(host)) {
            throw new IllegalArgumentException("browser tab url is not a public web address");
        }
    }


    /** 끝의 점을 떼고 본다. 숫자 꼴의 호스트는 0 으로 시작하지 않는 네 마디 십진 표기만 받는다. Chrome 이 8진수와 16진수로 읽기 때문이다. */
    private static boolean internalHost(String raw) {
        String host = raw.replaceAll("\\.+$", "");
        if (NUMERIC.matcher(host).matches() && !IPV4.matcher(host).matches()) {
            return true;
        }
        if (host.startsWith("[") || IPV4.matcher(host).matches()) {
            try {
                // IP 표기라 이름 풀이 없이 읽는다. 표기가 틀려 풀이로 넘어가 실패하면 내부 주소로 본다
                InetAddress address = InetAddress.getByName(host.startsWith("[") ? host.substring(1, host.length() - 1) : host);
                return address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                    || address.isAnyLocalAddress() || address.isMulticastAddress() || uniqueLocal(address);
            } catch (UnknownHostException | IllegalArgumentException ex) {
                return true;
            }
        }
        return !host.contains(".") || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal");
    }


    /** IPv6 의 사설 범위(fc00::/7)다. {@link InetAddress#isSiteLocalAddress()} 는 옛 fec0::/10 만 본다. */
    private static boolean uniqueLocal(InetAddress address) {
        byte[] bytes = address.getAddress();
        return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
    }
}
