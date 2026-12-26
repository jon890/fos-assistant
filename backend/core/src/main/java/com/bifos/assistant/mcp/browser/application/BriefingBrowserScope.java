package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices.ResumeScope;
import java.util.function.Supplier;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeRoot;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Web;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 아침 브리핑 트리와 [이어 하기] 읽기 turn 의 브라우저 도구 판정이다(docs/features/proactive/briefing-personalization/design.md 의 「브리핑 트리의 브라우저
 * 경계」, 「서비스마다의 시간과 결과」).
 *
 * <p>브리핑 루트는 등록 웹 서비스의 읽기 결과와 시간 상한을 기록하면서 다른 공개 웹 페이지도 읽을 수 있다.
 * [이어 하기] 읽기 turn 의 루트와 자식은 예전처럼 해당 항목의 웹 서비스 범위를 따른다. 다른 살펴보기와 브리핑의 맡긴 실행은 일반 브라우저 판정을 따른다.
 *
 * <p>범위, 연 화면, 서비스마다의 마감과 결과는 루트 실행마다 메모리에 둔다. Control Plane 이 다시 뜨면 비어 「연 화면」 이 없으므로 읽기가 거절되고 모델이 다시
 * 열어야 한다. 막는 쪽으로 실패한다. 사이트마다 다른 규칙은 없다. 등록 도메인은 사용자가 더한 주소에서 계산한다(rule-65).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BriefingBrowserScope implements BriefingWebOutcomes {

    public static final String OUTSIDE_SERVICE = "outside_service";
    public static final String NOT_OPENED_HERE = "not_opened_here";
    public static final String SERVICE_TIME_UP = "service_time_up";
    public static final String RUN_TIME_UP = "run_time_up";
    public static final String LOGIN_CHECK_FAILED = "login_check_failed";
    public static final String CAPACITY_WAIT = "capacity_wait";
    /** 실행 한도까지 이만큼 아래로 남으면 브라우저 도구를 받지 않는다. 모델이 답을 쓸 시간을 남긴다. */
    static final Duration RUN_MARGIN = Duration.ofMinutes(1);
    /** 범위가 없다고 기억한 루트를 메모리에 두는 시간이다. 사람이 연 실행의 한도보다 넉넉히 길다. */
    private static final Duration KEEP = Duration.ofHours(6);
    private static final int SWEEP_ABOVE = 500;
    private final ProactiveCheckGuard checks;
    private final BriefingWebServices services;
    private final LiveProperties<HermesProperties> hermes;
    private final BrowserTabControl tabs;
    private final LoginPages pages;
    private final Clock clock;
    private final Map<Long, BrowserScopeRoot> roots = new ConcurrentHashMap<>();
    private final McpBrowserTabDefinitions resources;


    /**
     * 그 호출의 판정이다. 범위가 없는 트리면 {@link BrowserScopeAccess#refusal} 이, 범위가 있는 루트면 {@link BrowserScopeAccess#root} 가 있다. 둘 다 없으면 판정하지 않는 실행이고
     * 도구는 지금 그대로 돈다.
     */
    public BrowserScopeAccess access(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        Long rootId = origin.treeRootId();
        boolean isRoot = Objects.equals(origin.id(), rootId);
        Optional<ProactiveCheck> check = checks.checkOf(origin);
        if (check.isPresent()) {
            CheckTrigger trigger = check.get().trigger();
            if (ProactiveCheckGuard.restrictedMemory(check.get())) {
                return BrowserScopeAccess.refused(McpToolService.failure(ToolFailureText.askUser("전용 기억을 정리하는 실행에서는 브라우저를 쓸 수 없다.")));
            }
            if (trigger != CheckTrigger.BRIEFING || !isRoot) {
                return BrowserScopeAccess.NONE;
            }
            return BrowserScopeAccess.scoped(rootOf(rootId, () -> newRoot(origin, true, true, services.enabled(caller.user().id()))));
        }
        BrowserScopeRoot root = rootOf(rootId, () -> {
            Optional<ResumeScope> resumed = services.resumed(caller.user().id(), rootId);
            return newRoot(origin, false, resumed.isPresent(), resumed.map(ResumeScope::services).orElseGet(List::of));
        });
        if (!root.limited()) {
            return BrowserScopeAccess.NONE;
        }
        // 읽기 turn 인데 서비스가 없으면(지웠거나 껐거나 실행을 적지 못했다) 보통 대화로 풀지 않고 모두 거절한다
        if (root.services().isEmpty()) {
            return BrowserScopeAccess.refused(McpToolService.failure(ToolFailureText.alternative(
                resources.text(BrowserToolText.BRIEFING_RESUME_GONE_MESSAGE),
                resources.text(BrowserToolText.BRIEFING_RESUME_GONE_NEXT))));
        }
        return isRoot ? BrowserScopeAccess.scoped(root) : BrowserScopeAccess.refused(McpToolService.failure(ToolFailureText.alternative(
            resources.text(BrowserToolText.BRIEFING_RESUME_MESSAGE), resources.text(BrowserToolText.BRIEFING_RESUME_NEXT))));
    }


    /** 그 루트의 범위 상태다. 없으면 만든다. 오래된 상태의 정리는 맵의 계산 함수 밖에서 한다. */
    private BrowserScopeRoot rootOf(Long rootId, Supplier<BrowserScopeRoot> create) {
        BrowserScopeRoot found = roots.get(rootId);
        if (found != null) {
            return found;
        }
        if (roots.size() > SWEEP_ABOVE) {
            Instant now = clock.instant();
            roots.values().removeIf(each -> each.createdAt().plus(KEEP).isBefore(now));
        }
        BrowserScopeRoot created = create.get();
        BrowserScopeRoot raced = roots.putIfAbsent(rootId, created);
        return raced == null ? created : raced;
    }


    /** 그 호출이 브리핑 루트의 범위 안인가. 브리핑 답에는 화면 카드와 거절 알림 줄을 남기지 않는다. */
    public boolean quiet(McpCaller caller) {
        BrowserScopeRoot root = roots.get(caller.originExecution().treeRootId());
        return root != null && root.briefing();
    }


    private BrowserScopeRoot newRoot(AgentExecution origin, boolean briefing, boolean limited, List<Web> scope) {
        Instant now = clock.instant();
        HermesProperties limits = hermes.current();
        // 사람이 기다리지 않는 실행(브리핑)은 배경 실행 한도를, 사람이 연 turn 은 보통 실행 한도를 받는다
        boolean background = briefing || origin.parentExecutionId() != null || origin.delegationKey() != null || origin.unattended();
        Instant started = origin.startedAt() == null ? now : origin.startedAt();
        Duration limit = background ? limits.backgroundRunTimeout() : limits.runTimeout();
        // 한도가 여유의 두 배보다 짧으면 한도의 절반을 여유로 둔다. 여유가 한도보다 길어 처음부터 모두 거절되는 일이 없게 한다
        Duration margin = limit.compareTo(RUN_MARGIN.multipliedBy(2)) < 0 ? limit.dividedBy(2) : RUN_MARGIN;
        return new BrowserScopeRoot(briefing, limited, scope, now, started.plus(limit).minus(margin));
    }


    /**
     * {@code browser_page_open}(과 주소를 준 {@code browser_login_needed})의 열기 전 판정이다. 브리핑은 등록 도메인과 맞는 서비스의 결과를 기록하고 다른 공개 주소도 열 수 있다. 이어 하기에서는 등록 도메인이 맞아야 한다. 받으면
     * 그 서비스가 「지금 서비스」 가 되고, 첫 시도면 그 서비스의 마감을 정한다. 같은 등록 도메인의 서비스가 여럿이면 주소가 그 서비스의 주소로 시작하는 것을 먼저
     * 고르고 그래도 여럿이면 목록의 앞 것이다.
     */
    public Optional<Map<String, Object>> beforeOpen(BrowserScopeRoot root, String url) {
        synchronized (root) {
            Instant now = clock.instant();
            if (!now.isBefore(root.runEnd())) {
                return Optional.of(refuse(RUN_TIME_UP, resources.text(BrowserToolText.RUN_TIME_UP_MESSAGE), resources.text(BrowserToolText.RUN_TIME_UP_NEXT)));
            }
            Optional<String> site = LoginSites.urlSite(url);
            List<Web> matched = root.services().stream().filter(each -> site.isPresent() && each.site().equals(site.get())).toList();
            if (matched.isEmpty()) {
                if (!root.briefing()) {
                    return Optional.of(outside(resources.text(BrowserToolText.OUTSIDE_SERVICE_SITE_MESSAGE)));
                }
                root.current(null);
                root.openedAt(null);
                return Optional.empty();
            }
            Web chosen = matched.stream().filter(each -> url.startsWith(each.url())).findFirst().orElse(matched.get(0));
            root.current(chosen);
            root.openedAt(null);
            root.deadlines().putIfAbsent(chosen.id(), earlier(now.plus(services.limits().readLimit()), root.runEnd()));
            return timeUp(root, now);
        }
    }


    /**
     * 열린 뒤 도착한 주소의 판정이다. 이어 하기에서는 지금 서비스의 사이트이거나 그 로그인 화면이어야 「연 화면」 이 된다. 사이트가 열자마자 다른 도메인의 로그인 화면으로 보내도
     * 받는다.
     */
    public Optional<Map<String, Object>> afterOpen(BrowserScopeRoot root, McpCaller caller, String tabId, String arrivedUrl) {
        Optional<Map<String, Object>> refused = onPage(root, caller, tabId, WebHosts.host(arrivedUrl));
        if (refused.isEmpty()) {
            synchronized (root) {
                root.openedAt(clock.instant());
            }
        }
        return refused;
    }


    /**
     * 지금 화면을 다루는 도구(읽기, 사진, 누르기, 주소 없는 로그인 알림)의 판정이다. 이 루트가 이번에 연 화면이어야 한다. 마지막으로 연 시각이 그 브라우저가 지금
     * 화면으로 켜진 시각보다 앞이면 그사이 사람이나 다른 일이 화면을 가져갔다 돌려준 것이라 다시 열어야 한다.
     */
    public Optional<Map<String, Object>> beforeScreen(BrowserScopeRoot root, BrowserKey browserKey) {
        Optional<Instant> screenSince = screenSince(browserKey);
        synchronized (root) {
            Instant now = clock.instant();
            if (!now.isBefore(root.runEnd())) {
                return Optional.of(refuse(RUN_TIME_UP, resources.text(BrowserToolText.RUN_TIME_UP_MESSAGE), resources.text(BrowserToolText.RUN_TIME_UP_NEXT)));
            }
            if (root.openedAt() == null || screenSince.isEmpty() || root.openedAt().isBefore(screenSince.get())) {
                return Optional.of(refuse(NOT_OPENED_HERE, resources.text(BrowserToolText.NOT_OPENED_HERE_MESSAGE),
                    resources.text(BrowserToolText.NOT_OPENED_HERE_NEXT)));
            }
            return timeUp(root, now);
        }
    }


    /** {@code browser_turn_wait} 의 판정이다. 지금 서비스의 마감만 본다. */
    public Optional<Map<String, Object>> beforeWait(BrowserScopeRoot root) {
        synchronized (root) {
            return root.current() == null ? Optional.empty() : timeUp(root, clock.instant());
        }
    }


    /**
     * 이어 하기에서 지금 화면의 호스트가 지금 서비스의 사이트이거나 그 로그인 화면인지 본다. 사이트 밖이면 그 화면의 첫 판단이 로그인 화면일 때만 받는다. 판단이 실패하면 막는 쪽으로
     * 실패한다. 판단 실행이 Hermes 를 기다리므로 잠금 밖에서 부른다.
     */
    public Optional<Map<String, Object>> onPage(BrowserScopeRoot root, McpCaller caller, String tabId, String host) {
        Web current;
        synchronized (root) {
            current = root.current();
        }
        if (current == null) {
            return root.briefing() ? Optional.empty() : Optional.of(outside(resources.text(BrowserToolText.OUTSIDE_SERVICE_SCREEN_MESSAGE)));
        }
        if (inSite(current, host)) {
            return Optional.empty();
        }
        ScreenVerdict verdict;
        try {
            verdict = pages.screen(caller.browserKey(), caller.originExecution().id(), caller.originExecution().treeRootId(), tabId, false).verdict();
        } catch (RuntimeException ex) {
            log.warn("briefing browser scope login check failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            verdict = ScreenVerdict.FAILED;
        }
        if (root.briefing()) {
            if (verdict != ScreenVerdict.LOGIN) {
                synchronized (root) {
                    if (root.current() == current) {
                        root.current(null);
                    }
                }
            }
            return Optional.empty();
        }
        return switch (verdict) {
            case LOGIN -> Optional.empty();
            case NOT_LOGIN, BLOCKED, NOT_HTTPS -> Optional.of(outside(resources.text(BrowserToolText.OUTSIDE_SERVICE_OUTSIDE_SCREEN_MESSAGE)));
            // 오류 페이지와 열지 않은 로그인 화면은 비서가 로그인을 요청한 물음에만 답하는 값이라 여기로 오지 않는다
            case FAILED, LIMIT, UNREADABLE, PAGE_ERROR, NOT_OPENED -> Optional.of(refuse(LOGIN_CHECK_FAILED,
                resources.text(BrowserToolText.BRIEFING_LOGIN_CHECK_FAILED_MESSAGE), resources.text(BrowserToolText.BRIEFING_LOGIN_CHECK_FAILED_NEXT)));
        };
    }


    /**
     * 지금 서비스의 사이트 화면을 읽었다. 결과를 「읽음」 으로 둔다. 사이트 밖의 로그인 화면을 읽은 것은 세지 않는다.
     *
     * <p>[이어 하기] 읽기 turn 은 끝 처리 자리가 없어 여기서 「로그인 필요」 표시를 끈다. 등록 사이트와 같은 도메인의 로그인 화면을 읽은 것만으로 끄지 않게, 그 화면이
     * 로그인 화면이 아니라고 판단됐을 때만 끈다. 판단하지 못하면 끄지 않는다. 판단 실행이 Hermes 를 기다리므로 잠금 밖에서 부른다.
     */
    public void read(BrowserScopeRoot root, McpCaller caller, String tabId, String host) {
        Web current;
        synchronized (root) {
            current = root.current();
            if (current == null || !inSite(current, host)) {
                return;
            }
            if (root.briefing()) {
                root.outcomes().put(current.id(), Outcome.READ);
                return;
            }
            if (root.outcomes().get(current.id()) == Outcome.READ) {
                return;
            }
        }
        try {
            ScreenVerdict verdict = pages
                .screen(caller.browserKey(), caller.originExecution().id(), caller.originExecution().treeRootId(), tabId, false).verdict();
            if (verdict != ScreenVerdict.NOT_LOGIN) {
                return;
            }
            services.readAgain(caller.user().id(), current.id());
            synchronized (root) {
                root.outcomes().put(current.id(), Outcome.READ);
            }
        } catch (RuntimeException ex) {
            log.warn("briefing web login mark failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        }
    }


    /** 지금 서비스가 로그인이 필요한 채로 끝났다. 뒤에 다시 읽으면 「읽음」 으로 바뀐다. */
    public void loginRequired(BrowserScopeRoot root) {
        synchronized (root) {
            if (root.current() != null) {
                root.outcomes().put(root.current().id(), Outcome.LOGIN_REQUIRED);
            }
        }
    }


    /** 지금 서비스다. 없으면 빈 값이다. */
    public Optional<Web> current(BrowserScopeRoot root) {
        synchronized (root) {
            return Optional.ofNullable(root.current());
        }
    }


    /** 링크 목적지가 지금 서비스의 사이트 밖이면 참이고 {@code seen} 에 표시를 남기는 술어다. 누르기가 그 링크로 옮겨 가지 않게 한다. */
    public Predicate<String> outsideMarking(BrowserScopeRoot root, AtomicBoolean seen) {
        return url -> {
            Web current;
            synchronized (root) {
                current = root.current();
            }
            boolean outside = !root.briefing() && (current == null || !inSite(current, WebHosts.host(url)));
            if (outside) {
                seen.set(true);
            }
            return outside;
        };
    }


    /** 누른 링크의 목적지가 사이트 밖이라 옮겨 가지 않았다는 결과다. */
    public Map<String, Object> outsideLink() {
        return outside(resources.text(BrowserToolText.OUTSIDE_SERVICE_LINK_MESSAGE));
    }


    /** 자리를 기다릴 상한이다. 지금 서비스의 마감보다 길게 기다리지 않는다. */
    public Duration capacityWait(BrowserScopeRoot root) {
        synchronized (root) {
            Duration wait = services.limits().capacityWait();
            Instant deadline = root.current() == null ? null : root.deadlines().get(root.current().id());
            if (deadline == null) {
                return wait;
            }
            Duration left = Duration.between(clock.instant(), deadline);
            return left.isNegative() ? Duration.ZERO : left.compareTo(wait) < 0 ? left : wait;
        }
    }


    @Override
    public Map<String, Outcome> finish(Long userId, Long rootExecutionId, List<Web> scope) {
        BrowserScopeRoot root = roots.remove(rootExecutionId);
        Map<String, Outcome> outcomes = new LinkedHashMap<>();
        for (Web each : scope) {
            outcomes.put(each.id(), Outcome.NOT_READ);
        }
        if (root == null) {
            return outcomes;
        }
        Instant openedAt;
        synchronized (root) {
            outcomes.replaceAll((id, before) -> root.outcomes().getOrDefault(id, before));
            openedAt = root.openedAt();
        }
        // 이 루트가 연 화면이 지금 화면이면 빈 화면으로 보낸다. 사람이 쥐었거나 그사이 화면이 넘어갔으면 건드리지 않는다
        try {
            BrowserKey browserKey = new BrowserKey(userId, BrowserTurnKeys.root(rootExecutionId));
            if (openedAt != null && screenSince(browserKey).filter(since -> !openedAt.isBefore(since)).isPresent()) {
                tabs.blankScreen(browserKey);
            }
        } catch (RuntimeException ex) {
            log.info("briefing browser screen left as is rootExecutionId={} kind={}", rootExecutionId, ex.getClass().getSimpleName());
        }
        return outcomes;
    }


    private Optional<Instant> screenSince(BrowserKey browserKey) {
        try {
            return tabs.screenSince(browserKey);
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }


    private Optional<Map<String, Object>> timeUp(BrowserScopeRoot root, Instant now) {
        Instant deadline = root.current() == null ? null : root.deadlines().get(root.current().id());
        if (deadline != null && !now.isBefore(deadline)) {
            return Optional.of(refuse(SERVICE_TIME_UP, resources.text(BrowserToolText.SERVICE_TIME_UP_MESSAGE), resources.text(BrowserToolText.SERVICE_TIME_UP_NEXT)));
        }
        return Optional.empty();
    }


    private static boolean inSite(Web service, String host) {
        return LoginSites.site(host).filter(service.site()::equals).isPresent();
    }


    private static Instant earlier(Instant left, Instant right) {
        return left.isBefore(right) ? left : right;
    }


    private Map<String, Object> outside(String message) {
        return refuse(OUTSIDE_SERVICE, message, resources.text(BrowserToolText.OUTSIDE_SERVICE_NEXT));
    }


    private static Map<String, Object> refuse(String status, String message, String next) {
        return McpToolService.jsonFailure(Map.of("status", status, "message", message), ToolFailureText.alternative(status, next));
    }
}
