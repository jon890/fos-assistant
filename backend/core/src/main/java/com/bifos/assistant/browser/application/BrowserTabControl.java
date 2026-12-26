package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserNavigationException;
import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.DialogAnswer;
import com.bifos.assistant.browser.application.dto.PageOpened;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.browser.domain.CrashedTabException;
import com.bifos.assistant.browser.domain.LedActs;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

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
    /** 확인 창에 답을 보내기 전에 끝난 것이 확실한 원인 code 다. 이 밖의 실패는 답했는지 모른다. */
    private static final Set<String> DIALOG_NOT_SENT = Set.of("page_changed", "unknown_operation");

    /** 연 탭을 따라 올라가는 깊이의 상한이다. */
    static final int MAX_LOGIN_OPENER_DEPTH = 5;

    private final UserBrowserRepository repository;
    private final UserBrowserService browsers;
    private final BrowserRuntime runtime;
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
    /** 브라우저 번호마다 비서가 화면을 다른 곳으로 옮긴 횟수다. */
    private final Map<Long, LedMoves> ledMoves = new ConcurrentHashMap<>();

    /** 화면을 옮기기 전에 거절한 답이다. 떠나려던 문서가 그대로 남는다. */
    private static final Set<String> NOT_MOVED = Set.of("blocked_site", "owned_site");


    /** 시작한 이동의 수와 그 가운데 아직 끝나지 않은 수, 탭마다 화면을 바꿀 수 있는 조작의 기록이다. */
    private record LedMoves(long started, int running, LedActs acts) {


        static final LedMoves NONE = new LedMoves(0, 0, LedActs.NONE);

        LedMoves acts(UnaryOperator<LedActs> change) {
            return new LedMoves(started, running, change.apply(acts));
        }
    }


    /** 렌더러가 죽은 창만 정리한다. 복구 실패가 원래 도구의 결과를 가리지 않는다. */
    public void crashed(BrowserKey browserKey, String target) {
        try {
            running(browserKey).ifPresent(browser -> screens.crashed(browser, target));
        } catch (RuntimeException ex) {
            log.warn("browser crashed window cleanup failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /**
     * 비서가 이 브라우저의 화면을 다른 곳으로 옮기기 시작한다고 적는다. 도구가 아니라 브라우저 서비스에 이동을 보내는 코드가 보내기 직전에 부르고, 답을 받거나 실패하면
     * 닫는다. 응답을 잃어도 옮겨 갔을 수 있어 시작한 것은 모두 센다. 결제 창처럼 사이트가 스스로 연 화면인지 가려야 하는 쪽이 {@link #ledMoves} 로 본다.
     */
    public BrowserUsageHandle led(BrowserKey browserKey) {
        Optional<Long> id = browserId(browserKey);
        id.ifPresent(each -> ledMoves.merge(each, new LedMoves(1, 1, LedActs.NONE), (now, one) -> new LedMoves(now.started() + 1, now.running() + 1, now.acts())));
        AtomicBoolean closed = new AtomicBoolean();
        return () -> {
            if (closed.compareAndSet(false, true)) {
                id.ifPresent(each -> ledMoves.computeIfPresent(each, (key, now) -> new LedMoves(now.started(), now.running() - 1, now.acts())));
            }
        };
    }


    /**
     * 비서가 이 브라우저의 화면을 옮긴 횟수다. 같은 브라우저를 쓰는 다른 일이 옮긴 것도 센다. 아직 끝나지 않은 이동이 있으면 화면이 언제 옮겨 갈지 몰라 빈 값이다. 두
     * 시점의 값이 모두 있고 같으면 그 사이 화면은 사이트가 스스로 옮긴 것이다.
     */
    public Optional<Long> ledMoves(BrowserKey browserKey) {
        LedMoves now = browserId(browserKey).map(ledMoves::get).orElse(LedMoves.NONE);
        return now.running() > 0 ? Optional.empty() : Optional.of(now.started());
    }


    /** 주소를 열어 그 탭의 문서를 바꿨다고 적는다. 어느 탭인지 모르면 {@link LedActs#ANY_TAB} 이다. */
    public void ledInto(BrowserKey browserKey, String tab, Set<String> openBefore) {
        change(browserKey, acts -> acts.with(tab, null, openBefore));
    }


    /** 비서가 그 화면에서 무엇을 눌렀거나 넣었다고 적는다. 그 뒤 문서가 바뀌었는지는 화면을 볼 때 가린다. 보내지 않았거나 거절된 조작은 적지 않는다. */
    void acted(BrowserKey browserKey, ScreenRead seen, Set<String> openBefore) {
        change(browserKey, acts -> acts.with(seen.tabId(), Objects.requireNonNullElse(seen.read().document(), ""), openBefore));
    }


    /** 그 화면에서 마지막으로 누른 것이 승인한 결제를 보내거나 확정하는 단추였다고 적는다. 거기서 이어지는 화면은 비서가 옮긴 것이 아니라 결제의 다음 단계다. */
    public void paymentPressed(BrowserKey browserKey, ScreenRead seen) {
        change(browserKey, acts -> acts.without(seen.tabId(), Objects.requireNonNullElse(seen.read().document(), "")));
    }


    /** 조작하기 전에 열려 있는 탭이다. 결제를 제출한 적이 없는 브라우저면 조작을 적지 않으므로 읽지 않는다. 읽지 못했으면 null 이다. */
    public Set<String> openBefore(BrowserKey browserKey) {
        return ledActs(browserKey).watched() ? tabIds(browserKey).orElse(null) : null;
    }


    /** 결제를 제출하기 직전에 부른다. 이때부터 비서의 조작을 적고, 지금까지의 마지막 번호를 돌려준다. */
    public long watchActs(BrowserKey browserKey) {
        change(browserKey, LedActs::watch);
        return ledActs(browserKey).last();
    }


    public LedActs ledActs(BrowserKey browserKey) {
        return browserId(browserKey).map(ledMoves::get).orElse(LedMoves.NONE).acts();
    }


    private void change(BrowserKey browserKey, UnaryOperator<LedActs> change) {
        browserId(browserKey).ifPresent(id -> ledMoves.compute(id, (key, now) -> (now == null ? LedMoves.NONE : now).acts(change)));
    }


    private Optional<Long> browserId(BrowserKey browserKey) {
        return repository.findByUserId(browserKey.userId()).map(UserBrowser::id);
    }


    /**
     * 켜진 브라우저의 지금 화면이다. 브라우저 서비스가 고른다. 창을 열거나 닫지 않는다.
     *
     * @throws IllegalStateException 서비스에 닿지 못했다
     */
    public Optional<CdpTarget> current(BrowserKey browserKey) {
        return running(browserKey).flatMap(screens::forTool);
    }


    /** 로그인 잠금이 풀리기를 {@link BrowserLoginHold#SETTLE} 까지 기다린다. 풀렸으면 참이다. 화면 작업 안에서 부르지 않는다. */
    public boolean awaitLoginReleased(BrowserKey browserKey) {
        return loginHold.awaitReleased(browserKey.userId(), BrowserLoginHold.SETTLE);
    }


    /** 로그인 진행이 이 사용자의 브라우저를 보호하는지 본다. */
    public boolean loginInProgress(BrowserKey browserKey) {
        return loginHold.held(browserKey.userId());
    }


    /** 로그인 잠금을 잡는 순간과 비서의 화면 접근이 겹치지 않도록 한 사용자의 작업을 직렬화한다. */
    public <T> T withScreenAccess(BrowserKey browserKey, Supplier<T> action) {
        browsers.awaitScreenInputs(browserKey.userId());
        return loginHold.withScreen(browserKey.userId(), () -> {
            if (loginHold.held(browserKey.userId())) {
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
        List<CdpTarget> pages = targets.windows(running.get().target());
        Set<String> blocked = blocked(browserKey, running.get(), pages, scope);
        return new BrowserTabs(true, pages.stream()
            .filter(page -> !blocked.contains(page.id()) && !nonPublicAddress(page.url()))
            .toList());
    }


    /** 그 사용자의 브라우저가 지금 화면으로 켜진 시각이다. 꺼져 있거나 화면 시각을 모르면 빈 값이다. 화면을 사람이 넘겨받았다 마치면 새로 적힌다. */
    public Optional<Instant> screenSince(BrowserKey browserKey) {
        return running(browserKey).map(browser -> browser.browser().screenSince());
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
    public Optional<CdpTarget> navigate(BrowserKey browserKey, String url, boolean start) {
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


    /** 주소로 가기가 옮겼거나 옮겼을 수 있는 탭이다. 가기 전에 거절했으면 빈 값이다. 답에 탭이 없으면 주소로 가기가 고르는 지금 화면의 탭으로 본다. */
    private Optional<String> movedTab(RunningBrowser browser, BrowserScreenLink.Reply<BrowserScreenLink.Navigated> reply) {
        if (reply instanceof BrowserScreenLink.Done<BrowserScreenLink.Navigated> done) {
            return Optional.of(done.value().tabId());
        }
        if (reply instanceof BrowserScreenLink.Refused<BrowserScreenLink.Navigated> refused) {
            if (NOT_MOVED.contains(refused.code())) {
                return Optional.empty();
            }
            if (refused.tabId() != null && !refused.tabId().isEmpty()) {
                return Optional.of(refused.tabId());
            }
        }
        try {
            return screens.forTool(browser).map(CdpTarget::id).or(() -> Optional.of(LedActs.ANY_TAB));
        } catch (RuntimeException ex) {
            log.info("led tab unknown kind={}", ex.getClass().getSimpleName());
            return Optional.of(LedActs.ANY_TAB);
        }
    }


    private Optional<PageOpened> navigateCurrent(BrowserKey browserKey, String url, boolean start, List<OwnedSite> ownedSites,
        Function<RunningBrowser, Set<String>> excluded) {
        requireWebAddress(url);
        requireNotHeld(browserKey);
        if (start) {
            revival.ensureUsable(browserKey.userId(), BrowserUse.AUTOMATION);
        }
        return running(browserKey).map(browser -> {
            BrowserScreenLink.Target target = new BrowserScreenLink.Target(browser.browser().containerId(), browser.cdp());
            BrowserScreenLink.Reply<BrowserScreenLink.Navigated> reply;
            Set<String> openBefore = openBefore(browserKey);
            try (BrowserUsageHandle ignored = usage.open(browser.browser().id()); BrowserUsageHandle moving = led(browserKey)) {
                reply = service.navigate(target, url, List.copyOf(ownedSites), excluded == null ? null : excluded.apply(browser));
                movedTab(browser, reply).ifPresent(tab -> ledInto(browserKey, tab, openBefore));
            }
            // 여는 사이 사람이 카드로 넘겨받았으면 성공이든 실패든 도착한 화면을 비서에게 주지 않고 멈춘 일로 답하게 한다
            requireNotHeld(browserKey);
            return switch (reply) {
                case BrowserScreenLink.Unreachable<BrowserScreenLink.Navigated> unreachable -> throw new IllegalStateException("browser service unreachable");
                case BrowserScreenLink.Refused<BrowserScreenLink.Navigated> refused -> throw "tab_crashed".equals(refused.code())
                    ? new CrashedTabException(refused.tabId()) : new BrowserNavigationException(refused.code(), refused.connectorId(), refused.dialogs());
                case BrowserScreenLink.Done<BrowserScreenLink.Navigated> done -> {
                    browsers.touch(browserKey.userId());
                    yield new PageOpened(new CdpTarget(done.value().tabId(), "", done.value().arrivedUrl()), done.value().dialogs());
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
     * @throws IllegalStateException 서비스에 닿지 못했다. 렌더러가 죽었으면 원인이 {@code CRASHED} 인 {@link CdpFailure} 다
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
        BrowserScreenLink.Target target = new BrowserScreenLink.Target(browser.browser().containerId(), browser.cdp());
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


    /**
     * 지금 화면을 막은 확인 창에 답한다. 답해도 되는 창인지와 무엇을 고를지는 부르는 쪽이 정한다. 사람이 쥐었거나 지킬 창을 모르면 보내지 않는다.
     * 답한 뒤 화면이 넘어가도 단추를 누른 것처럼 사이트가 옮긴 것이라 {@link #led} 로 세지 않는다. 세면 결제 확인을 수락한 뒤의 결제 창을 결제 문서로 보지 못한다.
     *
     * @param tab 지금 탭
     * @param dialog 방금 읽은 창. 서비스는 이 창이 그 탭에 지금도 떠 있을 때만 답한다
     */
    public DialogAnswer answerDialog(BrowserKey browserKey, BrowserTabScope scope, List<OwnedSite> ownedSites, String tab, BrowserScreenLink.PageDialog dialog, boolean accept) {
        requireNotHeld(browserKey);
        RunningBrowser browser = running(browserKey).orElse(null);
        BrowserScreenLink.Rules rules = browser == null ? null : rules(browserKey, browser, scope, ownedSites).orElse(null);
        if (rules == null || dialog.tabId() == null || rules.excludedTabIds().contains(tab) || rules.excludedTabIds().contains(dialog.tabId())) {
            return DialogAnswer.NOT_ANSWERED;
        }
        BrowserScreenLink.Target target = new BrowserScreenLink.Target(browser.browser().containerId(), browser.cdp());
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            return switch (service.answer(target, tab, dialog, accept, rules.closingAlerts())) {
                case BrowserScreenLink.Done<Void> done -> DialogAnswer.ANSWERED;
                case BrowserScreenLink.Refused<Void> refused -> DIALOG_NOT_SENT.contains(refused.code()) ? DialogAnswer.NOT_ANSWERED : DialogAnswer.UNSURE;
                case BrowserScreenLink.Unreachable<Void> unreachable -> DialogAnswer.UNSURE;
            };
        }
    }


    /**
     * 실패에 붙은 창의 글도 화면 글이다. 읽는 사이 지금 탭이 지킬 창이 됐으면 버린다. 창이 뜬 탭만 지킬 탭이면(로그인 창, 다른 작업이 쥔 탭) 그 글만 비운다. 지금 탭이
     * 그 창에 막힌 것은 그대로라, 막혔다는 사실과 탭을 남겨야 사람에게 넘길 수 있다.
     */
    private ScreenRead refused(BrowserKey browserKey, RunningBrowser browser, BrowserTabScope scope, List<OwnedSite> ownedSites,
        BrowserScreenLink.Refused<BrowserScreenLink.Screen> refused) {
        ScreenRead read = BrowserScreenReplies.refused(refused);
        if (PageDialogs.NONE.equals(read.dialogs())) {
            return read;
        }
        Set<String> excluded = rules(browserKey, browser, scope, ownedSites).map(BrowserScreenLink.Rules::excludedTabIds).orElse(null);
        if (excluded == null || excluded.contains(refused.tabId())) {
            return ScreenRead.failed(PageReadStatus.UNKNOWN_TAB);
        }
        BrowserScreenLink.PageDialog open = read.dialogs().open();
        return open == null || open.tabId() == null || !excluded.contains(open.tabId()) ? read : read.with(read.dialogs().withoutText());
    }


    /** 서비스가 성공으로 답한 화면을 최신 판정으로 다시 보고 도구 결과로 옮긴다. 달라졌으면 내용을 버린다. */
    private ScreenRead accepted(BrowserKey browserKey, RunningBrowser browser, BrowserTabScope scope, List<OwnedSite> ownedSites, BrowserScreenLink.Screen screen) {
        // 읽는 사이 지킬 창이 됐거나 조작이나 로그인이 쥐었으면 버린다
        Optional<BrowserScreenLink.Rules> latest = rules(browserKey, browser, scope, ownedSites);
        if (latest.isEmpty() || BrowserScreenReplies.inUse(latest.get(), screen)) {
            return new ScreenRead(screen.tabId(), PageRead.failed(PageReadStatus.UNKNOWN_TAB), null);
        }
        PageRead read = BrowserScreenReplies.page(screen);
        browsers.touch(browserKey.userId());
        JsonNode page = screen.page();
        // 뒤따르는 조작이 같은 문서인지 서비스에 알릴 주소와 문서가 열린 시각이다. 읽기 식이 준 값 그대로다
        return read.status() != PageReadStatus.OK ? new ScreenRead(screen.tabId(), read, null)
            : page == null ? new ScreenRead(screen.tabId(), read, null).with(screen.dialogs())
                : new ScreenRead(screen.tabId(), read, null, page.path("url").asString(""), page.path("document").asString(""), page.get("login_context"), screen.dialogs(),
                    PageReadScript.rest(page));
    }


    /**
     * 읽기와 사진, 조작에 붙일 판정 목록이다. 지킬 창은 이번 켜기 이후의 넘기기와 사람 기다림, 로그인이 지키는 탭이다. 지킬 창을 읽지 못하면 빈 값이고 부르는 쪽은 서비스에
     * 보내지 않는다.
     */
    Optional<BrowserScreenLink.Rules> rules(BrowserKey browserKey, RunningBrowser running, BrowserTabScope scope, List<OwnedSite> ownedSites) {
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
        Set<String> guarded = loginHold.guarded(browserKey.userId());
        excluded.addAll(guarded);
        Set<String> roots = new HashSet<>(agentTabs.direct(running.browser().id()));
        excluded.addAll(roots);
        if (loginHold.held(browserKey.userId())) {
            roots.addAll(guarded);
        }
        return Optional.of(new BrowserScreenLink.Rules(List.copyOf(ownedSites), Set.copyOf(excluded), Set.copyOf(roots)));
    }


    /** 그 사용자의 켜져 있는 브라우저와 서비스 주소 계산에 쓸 기준 주소다. 꺼져 있거나 쿠키 삭제가 남아 있으면 빈 값이다. */
    public Optional<RunningBrowser> running(BrowserKey browserKey) {
        // 정상 삭제가 끝나는 동안 로그인 탭을 닫는 쪽에서 브라우저가 꺼졌다고 보지 않게 한다.
        return loginHold.exclusive(browserKey.userId(), () -> repository.findByUserId(browserKey.userId())
            .filter(browser -> browser.status() == UserBrowserStatus.RUNNING && browser.containerId() != null)
            .filter(browser -> !startupCookies.pending(browserKey.userId()))
            .flatMap(browser -> runtime.cdpAddress(browser.containerId()).map(cdp -> new RunningBrowser(browser, cdp))));
    }


    /** 요청한 탭이 부모 탭에서 직접 열린 자식인지 확인한다. 연결을 읽지 못하면 허락하지 않는다. */
    public boolean directlyOpenedBy(BrowserKey browserKey, String tabId, String parentTabId) {
        return running(browserKey).map(browser -> {
            try {
                return targets.windows(browser.target()).stream().anyMatch(tab -> tab.id().equals(tabId) && !tab.openerTabId().isEmpty() && parentTabId.equals(tab.openerTabId()));
            } catch (RuntimeException ex) {
                log.debug("browser opener lookup failed kind={}", ex.getClass().getSimpleName());
                return false;
            }
        }).orElse(false);
    }


    /** 그 탭이 직접 연, 지금 열린 탭의 번호다. 읽지 못하면 빈 값이다. */
    public Optional<Set<String>> openedBy(BrowserKey browserKey, String parentTabId) {
        return running(browserKey).flatMap(browser -> {
            try {
                return Optional.of(targets.windows(browser.target()).stream().filter(tab -> parentTabId.equals(tab.openerTabId())).map(CdpTarget::id)
                    .collect(Collectors.toUnmodifiableSet()));
            } catch (RuntimeException ex) {
                log.debug("browser opened tabs lookup failed kind={}", ex.getClass().getSimpleName());
                return Optional.empty();
            }
        });
    }


    /** 탭마다 그 탭을 연 탭의 번호다. 연 탭이 없으면 빠진다. 읽지 못하면 비어 있다. */
    public Map<String, String> openers(BrowserKey browserKey) {
        return running(browserKey).map(browser -> {
            try {
                return targets.windows(browser.target()).stream().filter(tab -> !tab.openerTabId().isEmpty())
                    .collect(Collectors.toUnmodifiableMap(CdpTarget::id, CdpTarget::openerTabId, (one, other) -> one));
            } catch (RuntimeException ex) {
                log.debug("browser openers lookup failed kind={}", ex.getClass().getSimpleName());
                return Map.<String, String>of();
            }
        }).orElse(Map.of());
    }


    /** 지금 열린 모든 탭의 번호다. 읽지 못하면 빈 값이다. */
    public Optional<Set<String>> tabIds(BrowserKey browserKey) {
        return windows(browserKey).map(pages -> pages.stream().map(CdpTarget::id).collect(Collectors.toUnmodifiableSet()));
    }


    /** 지금 열린 모든 탭의 번호와 주소, 연 탭이다. 비서에게 보일 목록이 아니라 서버의 판정에만 쓴다. 읽지 못하면 빈 값이다. */
    public Optional<List<CdpTarget>> windows(BrowserKey browserKey) {
        return running(browserKey).flatMap(browser -> {
            try {
                return Optional.of(List.copyOf(targets.windows(browser.target())));
            } catch (RuntimeException ex) {
                log.debug("browser windows lookup failed kind={}", ex.getClass().getSimpleName());
                return Optional.empty();
            }
        });
    }


    /** 에이전트가 쥔 탭과 지킬 탭, Control Plane 이 로그인 칸에 넣는 로그인 탭이다. 지킬 탭을 판정하지 못하면 그 탭을 지킨다. */
    Set<String> blocked(BrowserKey browserKey, RunningBrowser running, List<CdpTarget> pages) {
        return blocked(browserKey, running, pages, null);
    }


    private Set<String> blocked(BrowserKey browserKey, RunningBrowser running, List<CdpTarget> pages, BrowserTabScope scope) {
        Set<String> blocked = busyTabs(browserKey, running, pages);
        for (CdpTarget page : pages) {
            if (!blocked.contains(page.id()) && protection(browserKey, running, page.id(), scope) == BrowserTabProtection.KEPT) {
                blocked.add(page.id());
            }
        }
        return blocked;
    }


    /** 구매 허락으로 조작하기 직전에도 이 범위가 이어 갈 탭인지 확인한다. */
    Optional<CdpTarget> purchaseTarget(BrowserKey browserKey, RunningBrowser running, List<CdpTarget> pages, String tabId, BrowserTabScope scope) {
        if (busyTabs(browserKey, running, pages).contains(tabId) || protection(browserKey, running, tabId, scope) != BrowserTabProtection.PURCHASE) {
            return Optional.empty();
        }
        return pages.stream().filter(page -> page.id().equals(tabId)).findFirst();
    }


    private Set<String> busyTabs(BrowserKey browserKey, RunningBrowser running, List<CdpTarget> pages) {
        Set<String> roots = new HashSet<>(agentTabs.direct(running.browser().id()));
        Set<String> guarded = loginHold.guarded(browserKey.userId());
        if (loginHold.held(browserKey.userId())) {
            roots.addAll(guarded);
        }
        Set<String> blocked = new HashSet<>(guarded);
        blocked.addAll(roots);
        Map<String, String> parents = pages.stream().collect(Collectors.toMap(CdpTarget::id, CdpTarget::openerTabId));
        for (CdpTarget page : pages) {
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
        if (owners.human(browserKey.userId())) {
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
