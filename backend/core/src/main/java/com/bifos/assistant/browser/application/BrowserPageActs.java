package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.WriteClickNames;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사람이 승인한 화면 묶음 조작(누르기와 글자 넣기)을 그 사용자의 탭 하나에서 한다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음
 * 조작」).
 *
 * <p>하는 동안 그 탭을 에이전트가 쥔 탭으로 두어 사람에게 보기 전용으로 보인다. 사람이 「직접 할게요」 로 넘겨받으면 연결을 닫고 남은 단계를
 * 멈춘다. 먼저 화면을 읽어 승인 지문({@link PageRead#screen(List)})이 승인 때와 같은지 보고, 단계마다 직전에 다시 읽어 같은 문서이고 그
 * 단계의 대상 요소가 그대로일 때만 한다. 사람만 할 요소({@code human_only})는 누르지도 채우지도 않는다.
 * 결과에 화면 글과 넣은 글을 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserPageActs {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserTabControl tabs;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserAgentTabs agentTabs;
    private final BrowserHumanHold holds;
    private final BrowserOwnership owners;
    private final BrowserUsage usage;
    private final UserBrowserService browsers;
    private final WorkLogWriter workLogs;
    private final WorkLogResults workLogResults;


    /**
     * 단계를 차례대로 한다.
     *
     * @param screen 승인 때의 승인 지문({@link PageRead#screen(List)})
     * @param stop 모든 단계 뒤에 사람에게 넘길 사람만 할 단추가 있는가
     * @param actLog 단계마다 실행 직전에 남길 작업 기록의 맥락(ADR-20261203 / work-log)
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     * @throws IllegalStateException CDP 에 닿지 못했거나 식이 실패했다
     */
    public PageActResult act(Long userId, String tabId, String screen, List<PageStep> steps, boolean stop, PageActLog actLog) {
        return act(userId, tabId, screen, steps, stop, false, null, actLog, null, List.of());
    }


    /**
     * 카드 없이 허락한 단계를 한다(docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」). {@code allowHuman} 이면 마지막
     * 단계의 사람 몫 단추를 누른다. 비밀 칸에는 넣지 않는다. 구매 허락을 쓰면 실행 직전에 같은 범위의 구매 탭이고 주소가 판정 때와 같은지 확인한다.
     * 각 단계는 다른 화면 조작과 같이 실행 직전에 작업 기록을 남긴다.
     */
    public PageActResult act(Long userId, String tabId, String screen, List<PageStep> steps, boolean stop, boolean allowHuman,
        String expectedUrl, PageActLog actLog, BrowserTabScope purchaseScope) {
        return act(userId, tabId, screen, steps, stop, allowHuman, expectedUrl, actLog, purchaseScope, List.of());
    }


    /** 검증한 주문서 주소로만 읽기 이동한다. 링크를 눌러 사이트의 클릭 처리기를 실행하지 않는다. */
    public PageActResult prepareCheckout(Long userId, String tabId, String screen, List<PageStep> steps, boolean stop,
        String expectedUrl, List<String> checkoutPages, PageActLog actLog) {
        return act(userId, tabId, screen, steps, stop, false, expectedUrl, actLog, null, List.copyOf(checkoutPages));
    }


    private PageActResult act(Long userId, String tabId, String screen, List<PageStep> steps, boolean stop, boolean allowHuman,
        String expectedUrl, PageActLog actLog, BrowserTabScope purchaseScope, List<String> checkoutPages) {
        Objects.requireNonNull(actLog, "page act log");
        if (owners.human(userId)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return new PageActResult(PageActStatus.BROWSER_STOPPED, 0);
        }
        RunningBrowser browser = running.get();
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            List<CdpTarget> pages = targets.list(browser.cdp());
            Optional<CdpTarget> page = purchaseScope == null ? ordinaryTarget(userId, browser, pages, tabId)
                : tabs.purchaseTarget(userId, browser, pages, tabId, purchaseScope);
            if (page.isEmpty()) {
                return new PageActResult(PageActStatus.UNKNOWN_TAB, 0);
            }
            Predicate<String> readable = url -> !BrowserTabControl.nonPublicAddress(url);
            if (!readable.test(page.get().url())) {
                return new PageActResult(PageActStatus.NON_PUBLIC_ADDRESS, 0);
            }
            if ((purchaseScope != null || expectedUrl != null) && !page.get().url().equals(expectedUrl)) {
                return new PageActResult(PageActStatus.SCREEN_CHANGED, 0);
            }
            var approved = new Approved(screen, steps, stop, purchaseScope != null && allowHuman, actLog, checkoutPages);
            PageActResult result = run(userId, browser, page.get(), approved, readable);
            browsers.touch(userId);
            return result;
        }
    }


    private Optional<CdpTarget> ordinaryTarget(Long userId, RunningBrowser browser, List<CdpTarget> pages, String tabId) {
        Set<String> blocked = tabs.blocked(userId, browser, pages);
        return pages.stream().filter(each -> each.id().equals(tabId) && !blocked.contains(each.id())).findFirst();
    }


    /**
     * 쓰기가 아닌 누르기({@code free_click}) 하나를 카드 없이 한다(「두 번째 PR 쓰기 판정과 승인 없는 동작」). 그 탭을 읽어 요소가
     * {@code free_click} 일 때만 탭을 쥐고, 링크면 요소를 누르지 않고 그 목적지로 {@code Page.navigate} 한다. 페이지의 클릭 처리가 돌지 않아 같은
     * 주소를 새 탭으로 여는 것과 같은 GET 하나다. 펼치기 단추와 {@code summary} 는 요소를 누르되, 식이 같은 호출 안에서 종류, 이름,
     * {@code free_click} 을 다시 본다. 스위치는 부르는 쪽이 본다.
     *
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     * @throws IllegalStateException CDP 에 닿지 못했거나 식이 실패했다
     */
    public PageClick click(Long userId, String tabId, String ref) {
        return click(userId, tabId, ref, url -> false);
    }


    /**
     * {@link #click(Long, String, String)} 와 같고, 그 탭의 주소나 링크 목적지를 {@code owned} 가 참으로 보면(플러그인이 맡는 사이트) 누르지 않고
     * {@link PageClick.Status#OWNED_SITE} 로 끝낸다. 그때 결과의 사이트는 맡는 쪽 호스트다.
     */
    public PageClick click(Long userId, String tabId, String ref, Predicate<String> owned) {
        return click(userId, tabId, ref, owned, false);
    }


    /**
     * {@link #click(Long, String, String, Predicate)} 와 같고, {@code wide} 가 참이면 넓힌 누르기({@link PageRead#wideClick}, {@link WriteClickNames})도 카드 없이 받는다. 읽기만 하는
     * 범위(아침 브리핑의 웹 서비스 읽기)가 쓴다. 탭과 선택지 모양, 정할 수 없는 단추와 제자리 링크를 누르되 이름이 쓰기 낱말을 담으면 받지 않는다. 넓힌 누르기는
     * 링크도 옮기지 않고 요소를 누르며, 식이 같은 호출 안에서 넓힌 누르기 종류를 다시 본다(briefing-personalization 설계 「넓힌 누르기」).
     */
    public PageClick click(Long userId, String tabId, String ref, Predicate<String> owned, boolean wide) {
        if (owners.human(userId)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return new PageClick(PageClick.Status.BROWSER_STOPPED, "");
        }
        RunningBrowser browser = running.get();
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            List<CdpTarget> pages = targets.list(browser.cdp());
            Optional<CdpTarget> page = ordinaryTarget(userId, browser, pages, tabId);
            if (page.isEmpty()) {
                return new PageClick(PageClick.Status.UNKNOWN_TAB, "");
            }
            String site = WebHosts.host(page.get().url());
            Predicate<String> readable = url -> !BrowserTabControl.nonPublicAddress(url);
            if (!readable.test(page.get().url())) {
                return new PageClick(PageClick.Status.NON_PUBLIC_ADDRESS, site);
            }
            if (owned.test(page.get().url())) {
                return new PageClick(PageClick.Status.OWNED_SITE, site);
            }
            AtomicReference<String> movedTo = new AtomicReference<>();
            ClickGuard guard = new ClickGuard(readable, target -> {
                if (!owned.test(target)) {
                    return false;
                }
                movedTo.set(WebHosts.host(target));
                return true;
            }, movedTo);
            PageClick.Status status;
            AtomicBoolean taken = new AtomicBoolean();
            try (CdpConnection connection = connector.connect(browser.cdp(), page.get().id(), event -> {
            }, () -> {
            })) {
                status = clickOn(connection, browser, page.get(), ref, guard, wide, () -> {
                    taken.set(true);
                    connection.close();
                }, () -> taken.get() || owners.human(userId));
            } catch (CompletionException | IllegalStateException ex) {
                if (taken.get()) {
                    return new PageClick(PageClick.Status.TAKEN_OVER, site);
                }
                throw new IllegalStateException("page click failed", ex);
            }
            browsers.touch(userId);
            return new PageClick(status, status == PageClick.Status.OWNED_SITE && movedTo.get() != null ? movedTo.get() : site);
        }
    }


    /**
     * 그 연결에서 요소 하나를 다룬다. 탭을 쥔 뒤 「직접 할게요」 회수 감시에 연결을 등록하고, 등록 직후와 다루기 직전에 잠금을 다시 본다. 사람이
     * 가져갔으면 아무것도 하지 않고 {@link PageClick.Status#TAKEN_OVER} 다. 그 사이 가져가면 감시가 연결을 닫아 남은 명령이 가지 않는다.
     */
    private PageClick.Status clickOn(CdpConnection connection, RunningBrowser browser, CdpTarget page, String ref, ClickGuard guard,
        boolean wide, Runnable takeOver, BooleanSupplier takenOver) {
        long context = BrowserTabControl.isolatedContext(connection);
        PageRead read = BrowserTabControl.readOn(connection, context, page.url(), guard.readable());
        if (read.status() == PageReadStatus.PAGE_UNREACHABLE) {
            return PageClick.Status.PAGE_UNREACHABLE;
        }
        if (read.status() != PageReadStatus.OK) {
            return PageClick.Status.PAGE_CHANGED;
        }
        // 탭 목록을 본 뒤 읽기까지 사이에 문서가 옮겨 갔을 수 있다. 실제로 읽은 문서의 사이트도 플러그인이 맡는지 본다. 사이트를 모르면 누르지 않는다
        if (read.site() == null || read.site().isBlank()) {
            return PageClick.Status.PAGE_CHANGED;
        }
        if (guard.owned().test("https://" + read.site() + "/")) {
            return PageClick.Status.OWNED_SITE;
        }
        Optional<Map<String, Object>> element = read.element(ref);
        if (element.isEmpty()) {
            return PageClick.Status.UNKNOWN_ELEMENT;
        }
        if (Boolean.TRUE.equals(element.get().get("human_only"))) {
            return PageClick.Status.HUMAN_ONLY;
        }
        boolean free = Boolean.TRUE.equals(element.get().get("free_click"));
        if (!free && !(wide && PageRead.wideClick(element.get(), WriteClickNames::write))) {
            return PageClick.Status.WRITE_REQUIRED;
        }
        try (BrowserUsageHandle held = agentTabs.hold(browser.browser().id(), page.id());
            BrowserUsageHandle watched = holds.watch(browser.browser().id(), takeOver)) {
            if (takenOver.getAsBoolean()) {
                return PageClick.Status.TAKEN_OVER;
            }
            Object href = element.get().get(PageRead.HREF);
            if (free && "link".equals(element.get().get("kind"))) {
                // 링크는 누르지 않는다. 목적지도 읽기와 같은 판정(공개 웹 주소)을 다시 지난다
                if (!(href instanceof String target) || !guard.readable().test(target)) {
                    return PageClick.Status.NON_PUBLIC_ADDRESS;
                }
                if (guard.owned().test(target)) {
                    return PageClick.Status.OWNED_SITE;
                }
                connection.send("Page.navigate", Map.of("url", target)).join();
                return PageClick.Status.CLICKED;
            }
            if (!free && href instanceof String target) {
                // 넓힌 누르기의 링크가 다른 문서로 가면(읽기가 목적지를 남긴 링크) 목적지도 링크 옮기기와 같은 판정(공개 웹 주소, 맡는 사이트, 범위 밖)을 지난다
                if (!guard.readable().test(target)) {
                    return PageClick.Status.NON_PUBLIC_ADDRESS;
                }
                if (guard.owned().test(target)) {
                    return PageClick.Status.OWNED_SITE;
                }
            }
            String expression = PageReadScript.command(ref, "click", String.valueOf(element.get().get("kind")),
                String.valueOf(element.get().get("label")), free ? Map.of("free", true) : Map.of("free", true, "wide", true));
            boolean ok = BrowserTabControl.evaluate(connection, context, expression).path("result").path("value").path("ok").asBoolean(false);
            return ok ? PageClick.Status.CLICKED : PageClick.Status.PAGE_CHANGED;
        }
    }


    /** 누르기가 지킬 경계다. 읽을 수 있는 주소인지와 플러그인이 맡는 주소인지다. 맡는 주소였으면 그 호스트를 {@code movedTo} 에 남긴다. */
    private record ClickGuard(Predicate<String> readable, Predicate<String> owned, AtomicReference<String> movedTo) {
    }

    /** 승인 때의 승인 지문과 단계, 끝에 넘길지, 마지막 사람 몫 단추를 누를지, 작업 기록의 맥락이다. 맥락이 없으면 기록하지 않는다. */
    private record Approved(String screen, List<PageStep> steps, boolean stop, boolean allowHuman, PageActLog actLog,
        List<String> checkoutPages) {
    }


    private PageActResult run(Long userId, RunningBrowser browser, CdpTarget page, Approved approved, Predicate<String> readable) {
        String screen = approved.screen();
        List<PageStep> steps = approved.steps();
        boolean stop = approved.stop();
        AtomicBoolean taken = new AtomicBoolean();
        int done = 0;
        try (BrowserUsageHandle held = agentTabs.hold(browser.browser().id(), page.id());
            CdpConnection connection = connector.connect(browser.cdp(), page.id(), event -> {
            }, () -> {
            });
            BrowserUsageHandle watched = holds.watch(browser.browser().id(), () -> {
                taken.set(true);
                connection.close();
            })) {
            if (taken.get() || owners.human(userId)) {
                return new PageActResult(PageActStatus.TAKEN_OVER, 0);
            }
            long context = BrowserTabControl.isolatedContext(connection);
            PageRead approvedRead = BrowserTabControl.readOn(connection, context, page.url(), readable);
            // 넘기기만 하는 카드도 같은 판정으로 승인 때 화면인지 본다
            if (approvedRead.status() != PageReadStatus.OK || !approvedRead.screen(steps.stream().map(PageStep::ref).toList()).equals(screen)) {
                return new PageActResult(PageActStatus.SCREEN_CHANGED, 0);
            }
            for (PageStep step : steps) {
                if (taken.get() || owners.human(userId)) {
                    return new PageActResult(PageActStatus.TAKEN_OVER, done);
                }
                PageRead now = approvedRead;
                if (done > 0) {
                    // 앞 단계가 페이지를 옮기면 격리된 공간이 사라지므로 단계마다 새로 만든다
                    context = BrowserTabControl.isolatedContext(connection);
                    now = BrowserTabControl.readOn(connection, context, page.url(), readable);
                }
                // 대상은 이름 열쇠로 다시 찾는다. 앞 단계가 체크 칸을 눌러 다른 칸이 숨거나 나타나도 이름이 하나뿐인 대상은 찾는다
                Optional<String> ref = approvedRead.locate(now, step.ref());
                Optional<Map<String, Object>> element = ref.flatMap(now::element);
                boolean human = element.isPresent() && Boolean.TRUE.equals(element.get().get("human_only"));
                boolean allowed = human && approved.allowHuman() && done == steps.size() - 1 && step.action() == PageStep.Action.CLICK;
                if (element.isEmpty() || human && !allowed) {
                    return new PageActResult(done == 0 ? PageActStatus.SCREEN_CHANGED : PageActStatus.STOPPED, done);
                }
                var liveElement = element.get();
                var liveContext = context;
                Performed performed = performLogged(approved.actLog(), done, now.site(), step, liveElement, () -> approved.checkoutPages().isEmpty() || step.action() != PageStep.Action.CLICK
                    ? perform(connection, liveContext, ref.get(), step, liveElement, allowed)
                    : prepareClick(connection, liveContext, ref.get(), liveElement, target -> readable.test(target) && approved.checkoutPages().stream().anyMatch(target::startsWith)));
                if (performed == Performed.NOT_LOGGED) {
                    return new PageActResult(PageActStatus.NOT_LOGGED, done);
                }
                if (performed != Performed.OK) {
                    return new PageActResult(performed == Performed.CLEARED ? PageActStatus.EDITOR_CLEARED
                        : done == 0 ? PageActStatus.SCREEN_CHANGED : PageActStatus.STOPPED, done);
                }
                done++;
            }
            if (taken.get() || owners.human(userId)) {
                return new PageActResult(PageActStatus.TAKEN_OVER, done);
            }
            return new PageActResult(stop ? PageActStatus.HANDED_OFF : PageActStatus.DONE, done);
        } catch (CompletionException | IllegalStateException ex) {
            if (taken.get()) {
                return new PageActResult(PageActStatus.TAKEN_OVER, done);
            }
            if (done > 0) {
                // 앞 단계가 페이지를 옮겨 다음 단계의 화면을 읽지 못했다. 한 것까지 알리고 남은 단계를 멈춘다
                log.warn("browser page act stopped after step done={} {}", done, CdpFailure.describe(ex));
                return new PageActResult(PageActStatus.STOPPED, done);
            }
            throw new IllegalStateException("page act failed", ex);
        }
    }


    /**
     * 작업 기록을 남긴 뒤 단계 하나를 하고 그 결과를 채운다. 기록하지 못하면 하지 않는다(스펙 open-agent-tools DECISION30). 식이 요소를 찾지 못했으면
     * 아무것도 하지 않은 실패이고, 문단 사이에 글이 비었거나 연결이 끊기면 일부가 들어갔을 수 있어 결과를 모른다.
     */
    private Performed performLogged(PageActLog actLog, int index, String host, PageStep step, Map<String, Object> element,
        Supplier<Performed> operation) {
        Long logged;
        try {
            logged = logBefore(actLog, index, host, step, element.get("label"));
        } catch (RuntimeException ex) {
            return Performed.NOT_LOGGED;
        }
        Performed performed;
        try {
            performed = operation.get();
        } catch (RuntimeException ex) {
            settle(logged, WorkLogResult.UNKNOWN);
            throw ex;
        }
        settle(logged, performed == Performed.OK ? WorkLogResult.DONE
            : performed == Performed.CHANGED ? WorkLogResult.FAILED : WorkLogResult.UNKNOWN);
        return performed;
    }


    /** 결과 채우기가 실패해도 이미 한 조작을 실패로 바꾸지 않는다. 줄은 확인 중으로 남는다. */
    private void settle(Long workLogId, WorkLogResult result) {
        try {
            workLogResults.settle(workLogId, result);
        } catch (RuntimeException ex) {
            log.warn("화면 조작 단계의 작업 기록 결과를 채우지 못했다 workLogId={} kind={}", workLogId, ex.getClass().getSimpleName());
        }
    }


    /**
     * 쓰기 단계 하나를 실행 직전에 작업 기록에 남긴다(ADR-20261203 / work-log). 요약은 호스트와 단계 종류뿐이고, 누른 요소 이름과 넣은 글은 가린 뒤
     * 원문에만 둔다(설계 open-agent-tools DECISION2). 키는 맥락의 키와 0부터 센 단계 번호다.
     *
     * @return 작업 기록 줄 번호
     * @throws RuntimeException 기록하지 못했을 때. 그 단계를 하지 않는다
     */
    private Long logBefore(PageActLog actLog, int index, String host, PageStep step, Object label) {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("action", step.action().name().toLowerCase(Locale.ROOT));
        raw.put("label", label == null ? "" : String.valueOf(label));
        if (step.typing()) {
            raw.put("text", step.text());
        }
        if (step.option() != null) {
            raw.put("option", step.option());
        }
        String target = host == null || host.isBlank() ? "내 브라우저" : host;
        String verb = switch (step.action()) {
            case CLICK -> "누르기를 했다";
            case TYPE -> "글자를 넣었다";
            case SELECT -> "고르기를 했다";
        };
        return workLogs.record(new WorkLogEntry(actLog.context(), WorkLogKind.BROWSER, target, target + " 에서 " + verb, actLog.keyPrefix() + ":" + index,
            ToolDetailRedactor.redactArguments(JSON.writeValueAsString(raw)))).id();
    }


    /** 단계 하나를 한 결과다. */
    private enum Performed {
        OK,
        /** 식이 요소를 찾지 못했거나 승인 때와 다르다. */
        CHANGED,
        /** 문단을 나누는 사이 편집기 글이 비었다. 남은 조각을 넣지 않았다. */
        CLEARED,
        /** 작업 기록을 남기지 못해 하지 않았다. */
        NOT_LOGGED
    }


    /**
     * 요소 하나를 누르거나, 고르거나, 초점을 옮긴 뒤 글자를 넣는다(profile-browser-sync 설계의 「두 번째 PR 문단 나눔과 고르기」). 편집기에 넣는
     * 글의 {@code \n} 은 조각 사이에 문단 나눔({@code insertParagraph})으로 넣는다. 키 사건을 보내지 않아 Enter 로 보내는 편집기도 보내지 않는다.
     * 여러 줄 칸은 글 그대로 한 번에 넣는다. 한 줄 칸의 {@code \n} 은 요청 때 거절했다.
     */
    private static Performed prepareClick(CdpConnection connection, long context, String ref, Map<String, Object> element,
        Predicate<String> allowedPage) {
        if (!Boolean.TRUE.equals(element.get("free_click"))) {
            return Performed.CHANGED;
        }
        if ("link".equals(element.get("kind"))) {
            if (!(element.get(PageRead.HREF) instanceof String target) || !allowedPage.test(target)) {
                return Performed.CHANGED;
            }
            connection.send("Page.navigate", Map.of("url", target)).join();
            return Performed.OK;
        }
        String command = PageReadScript.command(ref, "click", "button", String.valueOf(element.get("label")), Map.of("free", true));
        return ok(BrowserTabControl.evaluate(connection, context, command)) ? Performed.OK : Performed.CHANGED;
    }


    private static Performed perform(CdpConnection connection, long context, String ref, PageStep step, Map<String, Object> element,
        boolean allowHuman) {
        String kind = String.valueOf(element.get("kind"));
        String label = String.valueOf(element.get("label"));
        String op = switch (step.action()) {
            case CLICK -> "click";
            case TYPE -> "focus";
            case SELECT -> "select";
        };
        Map<String, Object> extra = step.action() == PageStep.Action.SELECT ? Map.of("option", step.option())
            : allowHuman ? Map.of("allow_human", true) : Map.of();
        if (!ok(BrowserTabControl.evaluate(connection, context, PageReadScript.command(ref, op, kind, label, extra)))) {
            return Performed.CHANGED;
        }
        if (!step.typing()) {
            return Performed.OK;
        }
        if (!"editor".equals(kind) || !step.text().contains("\n")) {
            // 초점이 간 칸에 사람이 친 것처럼 넣는다. 사이트의 입력 처리(React 같은 화면 틀)가 값을 알아챈다
            connection.send("Input.insertText", Map.of("text", step.text())).join();
            return Performed.OK;
        }
        String[] pieces = step.text().split("\n", -1);
        String after = "";
        for (int i = 0; i < pieces.length; i++) {
            if (!pieces[i].isEmpty()) {
                connection.send("Input.insertText", Map.of("text", pieces[i])).join();
                after = pieces[i];
            }
            if (i < pieces.length - 1
                && !ok(BrowserTabControl.evaluate(connection, context, PageReadScript.command(ref, "paragraph", kind, label, Map.of("after", after))))) {
                return Performed.CLEARED;
            }
        }
        return Performed.OK;
    }


    private static boolean ok(JsonNode answer) {
        return answer.path("result").path("value").path("ok").asBoolean(false);
    }
}
