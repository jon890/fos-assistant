package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserNavigationException;
import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.BrowserWindows;
import com.bifos.assistant.browser.application.dto.PageOpened;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.application.port.BrowserWorkConversations;
import com.bifos.assistant.browser.domain.BrowserHost;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.ScreenFailure;
import com.bifos.assistant.browser.domain.CrashedTabException;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 에이전트가 그 사용자의 「내 브라우저」 에서 탭을 보고 열고 닫는다(docs/features/browser/agent-browser/design.md 의 「PR1 도구」).
 *
 * <p>사용자 번호로만 브라우저를 고른다. 다른 사용자의 탭 번호를 받아도 그 사용자의 브라우저에서 찾지 못해 건너뛴다. 에이전트가 쥔 탭과 넘기기
 * 카드가 지키는 탭, 공개 웹 주소가 아닌 탭은 목록에서 빼고 읽지 않는다. 구매를 이어 가도록 넘긴 탭은 해당
 * 대화와 하위 작업에서 목록에 보이고 읽힌다. 켜고 끄는 스위치의 판정은 부르는 쪽({@link BrowserAgentControl})이 한다. 실패 결과에 탭 제목과
 * 주소를 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserTabControl {

    /** 연 탭을 따라 올라가는 깊이의 상한이다. */
    static final int MAX_LOGIN_OPENER_DEPTH = 5;

    private final UserBrowserRepository repository;
    private final UserBrowserService browsers;
    private final BrowserHost host;
    private final BrowserWindowLink targets;
    private final BrowserAgentTabs agentTabs;
    private final BrowserKeptTabs keptTabs;
    private final BrowserOwnership owners;
    private final BrowserUsage usage;
    private final BrowserLoginHold loginHold;
    private final BrowserStartupCookies startupCookies;
    private final BrowserCurrentScreen screens;
    private final UserBrowserRevival revival;
    private final BrowserScreenLink service;
    private final BrowserWorkConversations conversations;


    /** 렌더러가 죽은 창만 정리한다. 복구 실패가 원래 도구의 결과를 가리지 않는다. */
    public void crashed(BrowserKey browserKey, String target) {
        try {
            running(browserKey).ifPresent(browser -> screens.crashed(browser, target));
        } catch (RuntimeException ex) {
            log.warn("browser crashed window cleanup failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /**
     * 켜진 브라우저의 지금 화면이다. 브라우저 서비스가 고른다. 창을 열거나 닫지 않는다.
     *
     * @throws IllegalStateException 서비스에 닿지 못했다
     */
    public Optional<BrowserWindow> current(BrowserKey browserKey) {
        return running(browserKey).flatMap(screens::forTool);
    }


    /** 로그인 잠금이 풀리기를 {@link BrowserLoginHold#SETTLE} 까지 기다린다. 풀렸으면 참이다. 화면 작업 안에서 부르지 않는다. */
    public boolean awaitLoginReleased(BrowserKey browserKey) {
        return loginHold.awaitReleased(browserKey, BrowserLoginHold.SETTLE);
    }


    /** 로그인 진행이 이 사용자의 브라우저를 보호하는지 본다. */
    public boolean loginInProgress(BrowserKey browserKey) {
        return loginHold.held(browserKey);
    }


    /** 로그인 잠금을 잡는 순간과 비서의 화면 접근이 겹치지 않도록 같은 자리의 작업을 직렬화한다. */
    public <T> T withScreenAccess(BrowserKey browserKey, Supplier<T> action) {
        browsers.awaitScreenInputs(browserKey);
        return loginHold.withScreen(browserKey, () -> {
            if (loginHold.held(browserKey)) {
                throw new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "login in progress");
            }
            return action.get();
        });
    }


    /** 그 주소의 지문이다. 승인 카드와 실행이 같은 값을 쓴다. */
    public static String urlHash(String url) {
        return Sha256.hex(url == null ? "" : url);
    }


    /** 사람이 쓰는 탭 목록이다. 브라우저가 꺼져 있으면 켜지 않고 빈 목록이다. */
    public BrowserTabs list(BrowserKey browserKey) {
        return list(browserKey, null);
    }


    /** 그 범위에 구매를 이어 가도록 넘긴 탭도 목록에 넣는다. */
    public BrowserTabs list(BrowserKey browserKey, BrowserTabScope scope) {
        Optional<RunningBrowser> running = running(browserKey);
        if (running.isEmpty()) {
            return new BrowserTabs(false, List.of());
        }
        List<BrowserWindow> pages = targets.windows(running.get().target());
        Set<String> blocked = blocked(browserKey, running.get(), pages, scope);
        return new BrowserTabs(true, pages.stream()
            .filter(page -> !blocked.contains(page.id()) && !nonPublicAddress(page.url()))
            .toList());
    }


    /**
     * 그 범위의 비서가 떠난 결제 화면이라 카드가 지키는 중에도 조작을 받는 탭인가. {@link #list} 에는 나오지 않으므로, 목록에 없으면 조작도 막힌다고 보는 쪽이 함께
     * 묻는다. 판정하지 못하면 예외를 낸다.
     */
    public boolean actable(BrowserKey browserKey, BrowserTabScope scope, String tabId) {
        Optional<RunningBrowser> running = running(browserKey).filter(found -> found.browser().screenSince() != null);
        if (running.isEmpty()) {
            return false;
        }
        List<BrowserWindow> pages = targets.windows(running.get().target());
        return pages.stream().anyMatch(page -> page.id().equals(tabId) && !nonPublicAddress(page.url()))
            && !busyTabs(browserKey, running.get(), pages).contains(tabId)
            && !keptTabs.keptTabs(browserKey.userId(), running.get().browser().screenSince(), scope.forActs()).contains(tabId);
    }


    /** 켜져 있는 브라우저의 모든 창이다. 비서에게 줄 목록은 {@link #list} 다. 꺼져 있으면 빈 값이고, 서비스에 닿지 못하면 예외다. */
    public Optional<BrowserWindows> windows(BrowserKey browserKey) {
        return running(browserKey).map(running -> new BrowserWindows(Sha256.hex(running.browser().browserRef().value()), targets.windows(running.target())));
    }


    /** 열려 있는 탭의 번호 모두다. 비서에게 감추는 탭도 넣어, 닫힌 탭과 감춘 탭을 가른다. 브라우저가 꺼져 있으면 비어 있다. */
    public Set<String> openIds(BrowserKey browserKey) {
        return running(browserKey).map(browser -> targets.windows(browser.target()).stream().map(BrowserWindow::id).collect(Collectors.toSet()))
            .orElse(Set.of());
    }


    /** 그 사용자의 브라우저가 지금 화면으로 켜진 시각이다. 꺼져 있거나 화면 시각을 모르면 빈 값이다. 화면을 사람이 넘겨받았다 마치면 새로 적힌다. */
    public Optional<Instant> screenSince(BrowserKey browserKey) {
        return running(browserKey).map(browser -> browser.browser().screenSince());
    }


    /** 사람이 쥐지 않았고, {@code since} 에 켜진 화면 그대로이며, 그 탭이 아직 열려 있는가. 확인하지 못하면 거짓이다. */
    public boolean stillOpen(BrowserKey browserKey, String tab, Instant since) {
        try {
            return !owners.human(browserKey) && running(browserKey).filter(browser -> since.equals(browser.browser().screenSince()))
                .filter(browser -> targets.windows(browser.target()).stream().anyMatch(page -> page.id().equals(tab))).isPresent();
        } catch (RuntimeException ex) {
            log.warn("browser tab check failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /**
     * 지금 화면을 빈 화면으로 보낸다. 읽기만 하는 일이 연 화면을 일이 끝날 때 남기지 않으려고 쓴다(briefing-personalization 설계 「브리핑이 연 화면 닫기」). 꺼져
     * 있으면 아무것도 하지 않고 켜지 않는다. 브라우저 서비스의 빈 화면 동작을 부른다. 페이지를 읽거나 다루지 않는다.
     *
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     * @throws IllegalStateException 브라우저 서비스에 닿지 못했다
     */
    public void blankScreen(BrowserKey browserKey) {
        withScreenAccess(browserKey, () -> {
            requireNotHeld(browserKey);
            running(browserKey).ifPresent(browser -> {
                try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
                    targets.blank(browser.target());
                }
            });
            return null;
        });
    }


    /**
     * 지금 화면을 그 주소로 보내고 실제로 도착한 최상위 문서의 주소를 돌려준다. 가는 일은 브라우저 서비스가 하고 호출은 한 번이다
     * (docs/features/browser/browser-service/design.md 의 「3단계 바꾸는 동작」). 살아 있는 창이 없으면 서비스가 빈 화면을 만들어 간다. 도착 주소의 판정은 부르는
     * 쪽이 한다.
     *
     * <p>플러그인이 맡는 사이트를 보지 않는다. 플러그인 사이트의 로그인 화면을 여는 연결 흐름이 쓴다.
     *
     * @return 간 창의 번호와 도착 주소. 꺼져 있고 켜지 않았으면 빈 값이다
     * @throws IllegalArgumentException 주소가 공개 웹 주소가 아니다
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}. 여는 사이 카드로 넘겨받았을 때도 던진다. 로그인 진행 중이면 {@code BROWSER_LOGIN_BUSY}
     * @throws IllegalStateException 서비스에 닿지 못했거나 그 주소에 접속하지 못했다. 닿지 못해도 다시 보내지 않는다. 렌더러가 죽었으면 {@link CrashedTabException} 이다
     */
    public Optional<BrowserWindow> navigate(BrowserKey browserKey, String url, boolean start) {
        return withScreenAccess(browserKey, () -> navigateCurrent(browserKey, url, start, List.of(), null).map(PageOpened::tab));
    }


    /**
     * 비서 도구의 열기다. {@link #navigate(BrowserKey, String, boolean)} 와 같고, 떠나는 화면에 뜬 알림창을 서비스가 닫게 해 그 글도 돌려준다. 사람에게 넘겼거나 다른 일이
     * 쥔 화면의 창은 닫지 않는다.
     *
     * @param ownedSites 플러그인이 맡는 사이트. 요청한 주소가 여기 걸리면 서비스가 가지 않는다
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}. 여는 사이 카드로 넘겨받았을 때도 던진다. 그때는 화면이 이미 열렸을 수 있다
     */
    public Optional<PageOpened> open(BrowserKey browserKey, BrowserTabScope scope, String url, boolean start, List<OwnedSite> ownedSites) {
        return withScreenAccess(browserKey, () -> navigateCurrent(browserKey, url, start, ownedSites,
            browser -> rules(browserKey, browser, scope, ownedSites).map(BrowserScreenLink.Rules::excludedTabIds).orElse(null)));
    }


    /** 화면을 바꾸는 요청이 부를 컨테이너다. 그 뒤에 받은 파일이 어느 대화의 것인지 가리도록 이 일을 시킨 대화를 함께 담는다. */
    public BrowserScreenLink.Target acting(BrowserKey browserKey, BrowserScreenLink.Target target) {
        try {
            return target.of(conversations.conversationOf(browserKey).orElse(null));
        } catch (RuntimeException ex) {
            // 대화를 몰라도 화면은 쓸 수 있다. 그때 받은 파일만 저장하지 못한다
            log.warn("browser work conversation lookup failed kind={}", ex.getClass().getSimpleName());
            return target;
        }
    }


    BrowserScreenLink.Target acting(BrowserKey browserKey, RunningBrowser browser) {
        return acting(browserKey, browser.target());
    }


    private Optional<PageOpened> navigateCurrent(BrowserKey browserKey, String url, boolean start, List<OwnedSite> ownedSites,
        Function<RunningBrowser, Set<String>> excluded) {
        requireWebAddress(url);
        requireNotHeld(browserKey);
        if (start) {
            revival.ensureUsable(browserKey, BrowserUse.AUTOMATION);
        }
        return running(browserKey).map(browser -> {
            BrowserScreenLink.Target target = acting(browserKey, browser);
            BrowserScreenLink.Reply<BrowserScreenLink.Navigated> reply;
            try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
                reply = service.navigate(target, url, List.copyOf(ownedSites), excluded == null ? null : excluded.apply(browser));
            }
            // 여는 사이 사람이 카드로 넘겨받았으면 성공이든 실패든 도착한 화면을 비서에게 주지 않고 멈춘 일로 답하게 한다
            requireNotHeld(browserKey);
            return switch (reply) {
                case BrowserScreenLink.Unreachable<BrowserScreenLink.Navigated> unreachable -> throw new IllegalStateException("browser service unreachable");
                case BrowserScreenLink.Refused<BrowserScreenLink.Navigated> refused -> throw "tab_crashed".equals(refused.code())
                    ? new CrashedTabException(refused.tabId()) : new BrowserNavigationException(refused.code(), refused.connectorId(), refused.dialogs());
                case BrowserScreenLink.Done<BrowserScreenLink.Navigated> done -> {
                    browsers.touch(browserKey);
                    yield new PageOpened(new BrowserWindow(done.value().tabId(), "", done.value().arrivedUrl()), done.value().dialogs());
                }
            };
        });
    }


    /**
     * 지금 화면의 보이는 글과 누를 수 있는 요소를 읽는다. 화면을 바꾸지 않는다. 꺼진 브라우저는 켜지 않는다. 읽는 일은 브라우저 서비스가 하고 호출은 한 번이다
     * (docs/features/browser/browser-service/design.md 의 「2단계 읽는 동작」). 사람이 쥐었는지와 지킬 창은 부르기 전에 보고, 돌아온 탭 번호와 주소를 다시 판정한다.
     *
     * @param scope 그 범위에 구매를 이어 가도록 넘긴 탭은 읽을 수 있다
     * @param ownedSites 플러그인이 맡는 사이트. 지금 화면이 여기 걸리면 {@link ScreenRead#connectorId()} 에 그 플러그인을 담아 돌려준다
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}. 읽는 사이 가져갔을 때도 결과를 버리고 던진다
     * @throws IllegalStateException 서비스에 닿지 못했다. 렌더러가 죽었으면 원인이 {@code CRASHED} 인 {@link ScreenFailure} 다
     */
    public ScreenRead read(BrowserKey browserKey, BrowserTabScope scope, List<OwnedSite> ownedSites) {
        return onScreen(browserKey, scope, ownedSites, false, null, null, true, UnaryOperator.identity());
    }


    /** {@link #read} 와 같고, 요소가 많아 목록에서 빠진 것도 이름이 맞으면 담는다. 그 문서의 뒤이은 읽기와 조작에서도 그 요소가 남는다. */
    public ScreenRead find(BrowserKey browserKey, BrowserTabScope scope, List<OwnedSite> ownedSites, String name) {
        return onScreen(browserKey, scope, ownedSites, false, null, null, true, rules -> rules.finding(name));
    }


    /** {@link #read} 와 같은 판정을 거치고, 글은 앞 읽기가 준 {@link ScreenRead.TextRest#next()} 자리부터 준다. */
    public ScreenRead readOn(BrowserKey browserKey, BrowserTabScope scope, List<OwnedSite> ownedSites, String textFrom) {
        return onScreen(browserKey, scope, ownedSites, false, null, null, true, rules -> rules.continuing(textFrom));
    }


    /**
     * {@link #read} 와 같고 떠 있는 알림창을 닫지 않는다. 그 글을 비서에게 전하지 않는 서버의 확인과 사람에게 넘기기 전 확인이 쓴다. 창이 떠 있으면
     * {@link PageReadStatus#DIALOG_OPEN} 이고 사람이 그 글을 보고 닫는다.
     */
    public ScreenRead readLeavingAlerts(BrowserKey browserKey, BrowserTabScope scope, List<OwnedSite> ownedSites) {
        return onScreen(browserKey, scope, ownedSites, false, null, null, false, UnaryOperator.identity());
    }


    /** @param textFrom 잘린 글을 이어 읽을 위치. 처음부터 읽으면 null 이다 */
    public ScreenRead readAssigned(BrowserKey browserKey, BrowserTabScope scope, List<OwnedSite> sites, String tab, Instant since, String textFrom) {
        return onScreen(browserKey, scope, sites, false, tab, since, true, rules -> rules.continuing(textFrom));
    }


    /**
     * 지금 화면의 보이는 영역을 JPEG 로 찍는다. 읽기({@link #read})와 같은 판정을 거친다. 비밀 칸에 값이 있거나 검사하지 못한 화면이 끼워져 있으면 서비스가 찍지
     * 않는다. 사진은 {@link PageRead#image()} 에 담고 글과 요소는 비운다.
     */
    public ScreenRead screenshot(BrowserKey browserKey, BrowserTabScope scope, List<OwnedSite> ownedSites) {
        return onScreen(browserKey, scope, ownedSites, true, null, null, true, UnaryOperator.identity());
    }


    /** 결제 창을 건드리지 않고 원래 주문서에서만 내역을 읽는다. 차지나 브라우저가 바뀌면 읽은 내용도 버린다. */
    public ScreenRead readOrders(BrowserKey key, BrowserTabScope scope, List<OwnedSite> sites, Instant since, BrowserScreenLink.OrderLookup lookup, String url) {
        requireNotHeld(key);
        var browser = running(key).filter(it -> since.equals(it.browser().screenSince())).orElse(null);
        if (browser == null) {
            return ScreenRead.failed(PageReadStatus.PAGE_CHANGED);
        }
        var allowed = rules(key, browser, scope, sites)
            .filter(it -> !it.excludedTabIds().contains(lookup.sheet()) && !it.excludedTabIds().contains(lookup.popup()));
        if (allowed.isEmpty()) {
            return ScreenRead.failed(PageReadStatus.UNKNOWN_TAB);
        }
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            var reply = service.readOrders(acting(key, browser), allowed.get(), lookup, url);
            requireNotHeld(key);
            if (reply instanceof BrowserScreenLink.Done<BrowserScreenLink.Screen> done && lookup.sheet().equals(done.value().tabId())
                && screenSince(key).filter(since::equals).isPresent() && rules(key, browser, scope, sites).filter(it -> !it.excludedTabIds().contains(lookup.popup())).isPresent()) {
                return accepted(key, browser, scope, sites, done.value());
            }
            return ScreenRead.failed(PageReadStatus.PAGE_CHANGED);
        }
    }


    private ScreenRead onScreen(BrowserKey browserKey, BrowserTabScope scope, List<OwnedSite> ownedSites, boolean photo, String assignedTab, Instant since,
        boolean closesAlerts, UnaryOperator<BrowserScreenLink.Rules> asking) {
        requireNotHeld(browserKey);
        Optional<RunningBrowser> running = running(browserKey);
        if (running.isEmpty()) {
            return ScreenRead.failed(PageReadStatus.BROWSER_STOPPED);
        }
        RunningBrowser browser = running.get();
        Optional<BrowserScreenLink.Rules> rules = rules(browserKey, browser, scope, ownedSites)
            .map(each -> closesAlerts ? each.closingAlerts() : each).map(asking);
        if (rules.isEmpty()) {
            // 지킬 창을 알 수 없으면 서비스에 보내지 않고 막는다
            return ScreenRead.failed(PageReadStatus.UNKNOWN_TAB);
        }
        BrowserScreenLink.Target target = browser.target();
        BrowserScreenLink.Reply<BrowserScreenLink.Screen> reply;
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            if (assignedTab != null && !since.equals(browser.browser().screenSince())) {
                return ScreenRead.failed(PageReadStatus.PAGE_CHANGED);
            }
            reply = photo ? service.screenshot(target, rules.get()) : service.read(target, assignedTab == null ? rules.get() : rules.get().assigned(assignedTab));
        }
        // 읽는 사이 사람이 가져갔으면 그 화면의 글과 사진을 비서에게 주지 않는다
        requireNotHeld(browserKey);
        return switch (reply) {
            case BrowserScreenLink.Unreachable<BrowserScreenLink.Screen> unreachable -> throw new IllegalStateException("browser service unreachable");
            case BrowserScreenLink.Refused<BrowserScreenLink.Screen> refused -> refused(browserKey, browser, scope, ownedSites, refused);
            case BrowserScreenLink.Done<BrowserScreenLink.Screen> done -> accepted(browserKey, browser, scope, ownedSites, done.value());
        };
    }


    /** 실패에 붙은 창의 글도 화면 글이다. 읽는 사이 지킬 창이 됐으면 버린다. */
    private ScreenRead refused(BrowserKey browserKey, RunningBrowser browser, BrowserTabScope scope, List<OwnedSite> ownedSites,
        BrowserScreenLink.Refused<BrowserScreenLink.Screen> refused) {
        ScreenRead read = BrowserScreenReplies.refused(refused);
        if (PageDialogs.NONE.equals(read.dialogs())) {
            return read;
        }
        boolean allowed = rules(browserKey, browser, scope, ownedSites).filter(latest -> !latest.excludedTabIds().contains(refused.tabId())).isPresent();
        return allowed ? read : ScreenRead.failed(PageReadStatus.UNKNOWN_TAB);
    }


    /** 서비스가 성공으로 답한 화면을 최신 판정으로 다시 보고 도구 결과로 옮긴다. 달라졌으면 내용을 버린다. */
    private ScreenRead accepted(BrowserKey browserKey, RunningBrowser browser, BrowserTabScope scope, List<OwnedSite> ownedSites, BrowserScreenLink.Screen screen) {
        // 읽는 사이 지킬 창이 됐거나 조작이나 로그인이 쥐었으면 버린다
        Optional<BrowserScreenLink.Rules> latest = rules(browserKey, browser, scope, ownedSites);
        if (latest.isEmpty() || BrowserScreenReplies.inUse(latest.get(), screen)) {
            return new ScreenRead(screen.tabId(), PageRead.failed(PageReadStatus.UNKNOWN_TAB), null);
        }
        ScreenRead read = BrowserScreenReplies.read(screen);
        browsers.touch(browserKey);
        return read;
    }


    /**
     * 읽기와 사진, 조작에 붙일 판정 목록이다. 지킬 창은 이번 켜기 이후의 넘기기와 사람 기다림, 로그인이 지키는 탭이다. 지킬 창을 읽지 못하면 빈 값이고 부르는 쪽은 서비스에
     * 보내지 않는다.
     */
    public Optional<BrowserScreenLink.Rules> rules(BrowserKey browserKey, RunningBrowser running, BrowserTabScope scope, List<OwnedSite> ownedSites) {
        if (running.browser().screenSince() == null) {
            return Optional.empty();
        }
        Set<String> excluded;
        try {
            excluded = new HashSet<>(keptTabs.keptTabs(browserKey.userId(), running.browser().screenSince(), scope));
        } catch (RuntimeException ex) {
            log.warn("browser kept tab list failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
        Set<String> guarded = loginHold.guarded(browserKey);
        excluded.addAll(guarded);
        Set<String> roots = new HashSet<>(agentTabs.direct(running.browser().id()));
        excluded.addAll(roots);
        if (loginHold.held(browserKey)) {
            roots.addAll(guarded);
        }
        return Optional.of(new BrowserScreenLink.Rules(List.copyOf(ownedSites), Set.copyOf(excluded), Set.copyOf(roots)));
    }


    /** 그 사용자의 켜져 있는 브라우저다. 화면 동작이 부를 길을 여기서 찾는다. 길이 없거나 꺼져 있거나 쿠키 삭제가 남아 있으면 빈 값이다. */
    public Optional<RunningBrowser> running(BrowserKey browserKey) {
        // 정상 삭제가 끝나는 동안 로그인 탭을 닫는 쪽에서 브라우저가 꺼졌다고 보지 않게 한다.
        return loginHold.exclusive(browserKey, () -> repository.find(browserKey)
            .filter(browser -> browser.status() == UserBrowserStatus.RUNNING && browser.browserRef() != null)
            .filter(browser -> !startupCookies.pending(browserKey.userId()))
            .filter(browser -> host.locate(browser.browserRef()))
            .map(RunningBrowser::new));
    }


    /** 에이전트가 쥔 탭과 지킬 탭, Control Plane 이 로그인 칸에 넣는 로그인 탭이다. 지킬 탭을 판정하지 못하면 그 탭을 지킨다. */
    Set<String> blocked(BrowserKey browserKey, RunningBrowser running, List<BrowserWindow> pages) {
        return blocked(browserKey, running, pages, null);
    }


    private Set<String> blocked(BrowserKey browserKey, RunningBrowser running, List<BrowserWindow> pages, BrowserTabScope scope) {
        Set<String> blocked = busyTabs(browserKey, running, pages);
        for (BrowserWindow page : pages) {
            if (!blocked.contains(page.id()) && protection(browserKey, running, page.id(), scope) == BrowserTabProtection.KEPT) {
                blocked.add(page.id());
            }
        }
        return blocked;
    }


    /** 구매 허락으로 조작하기 직전에도 이 범위가 이어 갈 탭인지 확인한다. */
    Optional<BrowserWindow> purchaseTarget(BrowserKey browserKey, RunningBrowser running, List<BrowserWindow> pages, String tabId, BrowserTabScope scope) {
        if (busyTabs(browserKey, running, pages).contains(tabId) || protection(browserKey, running, tabId, scope) != BrowserTabProtection.PURCHASE) {
            return Optional.empty();
        }
        return pages.stream().filter(page -> page.id().equals(tabId)).findFirst();
    }


    private Set<String> busyTabs(BrowserKey browserKey, RunningBrowser running, List<BrowserWindow> pages) {
        Set<String> roots = new HashSet<>(agentTabs.direct(running.browser().id()));
        Set<String> guarded = loginHold.guarded(browserKey);
        if (loginHold.held(browserKey)) {
            roots.addAll(guarded);
        }
        Set<String> blocked = new HashSet<>(guarded);
        blocked.addAll(roots);
        Map<String, String> parents = pages.stream().collect(Collectors.toMap(BrowserWindow::id, BrowserWindow::openerTabId));
        for (BrowserWindow page : pages) {
            String parent = page.openerTabId();
            for (int depth = 0; parent != null && !parent.isEmpty() && depth < MAX_LOGIN_OPENER_DEPTH; depth++) {
                if (roots.contains(parent)) {
                    blocked.add(page.id());
                    break;
                }
                parent = parents.get(parent);
            }
        }
        return blocked;
    }


    private BrowserTabProtection protection(BrowserKey browserKey, RunningBrowser running, String tabId, BrowserTabScope scope) {
        try {
            return running.browser().screenSince() == null ? BrowserTabProtection.KEPT
                : keptTabs.protection(browserKey.userId(), tabId, running.browser().screenSince(), scope);
        } catch (RuntimeException ex) {
            log.warn("browser kept tab check failed kind={}", ex.getClass().getSimpleName());
            return BrowserTabProtection.KEPT;
        }
    }


    private void requireNotHeld(BrowserKey browserKey) {
        if (owners.human(browserKey)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
    }


    /** 공개 웹 주소 검사에서 거절하는 주소인가. */
    public static boolean nonPublicAddress(String url) {
        try {
            requireWebAddress(url);
            return false;
        } catch (IllegalArgumentException ex) {
            return true;
        }
    }


    public static void requireWebAddress(String url) {
        BrowserWebAddress.requireWebAddress(url);
    }
}
