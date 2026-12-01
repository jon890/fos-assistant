package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageClickResult;
import com.bifos.assistant.browser.application.dto.PageClickStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 사람이 승인한 화면 묶음 조작(누르기와 글자 넣기)을 그 사용자의 탭 하나에서 한다(docs/features/agent-browser/design.md 의 「PR3 화면 묶음
 * 조작」).
 *
 * <p>하는 동안 그 탭을 에이전트가 쥔 탭으로 두어 사람에게 보기 전용으로 보인다. 사람이 「직접 할게요」 로 넘겨받으면 연결을 닫고 남은 단계를
 * 멈춘다. 먼저 화면을 읽어 승인 지문({@link PageRead#screen(List)})이 승인 때와 같은지 보고, 단계마다 직전에 다시 읽어 같은 문서이고 그
 * 단계의 대상 요소가 그대로일 때만 한다. 사람만 할 요소({@code human_only})는 누르지도 채우지도 않는다.
 * 결과에 화면 글과 넣은 글을 넣지 않는다.
 *
 * <p>단계의 대상은 승인 지문을 확인한 화면에서 이름으로 다시 찾는다({@link PageRead#locate}). 앞 단계의 체크 칸이 다른 칸을 숨겨 번호가 밀려도
 * 이름이 하나뿐인 대상은 한다(docs/features/profile-browser-sync/design.md 의 「두 번째 PR 한 카드 안에서 화면 구성이 바뀔 때」). 승인 지문을
 * 첫 단계 전에 확인하는 순서가 그 이름의 출처를 보장하므로 바꾸지 않는다.
 *
 * <p>카드 없는 누르기({@link #click})도 여기서 한다. 읽기 식이 쓰기가 아니라고 정한 요소({@code free_click}) 하나만 누르고, 링크는 누르지 않고
 * 그 주소로 탭을 옮긴다. 페이지의 클릭 처리가 돌지 않는다(「두 번째 PR 쓰기 판정과 승인 없는 동작」).
 */
@Service
@RequiredArgsConstructor
public class BrowserPageActs {

    private final BrowserTabControl tabs;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserAgentTabs agentTabs;
    private final BrowserHumanHold holds;
    private final BrowserUsage usage;
    private final UserBrowserService browsers;


    /** 단계 하나를 한 결과다. */
    private enum Performed {
        DONE,
        FAILED,
        CLEARED
    }


    /**
     * 단계를 차례대로 한다.
     *
     * @param screen 승인 때의 승인 지문({@link PageRead#screen(List)})
     * @param stop 모든 단계 뒤에 사람에게 넘길 사람만 할 단추가 있는가
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     * @throws IllegalStateException CDP 에 닿지 못했거나 식이 실패했다
     */
    public PageActResult act(Long userId, String tabId, String screen, List<PageStep> steps, boolean stop) {
        if (holds.held(userId)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return new PageActResult(PageActStatus.BROWSER_STOPPED, 0);
        }
        RunningBrowser browser = running.get();
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            List<CdpTarget> pages = targets.list(browser.cdp());
            Set<String> blocked = tabs.blocked(userId, browser, pages);
            Optional<CdpTarget> page = pages.stream().filter(each -> each.id().equals(tabId) && !blocked.contains(each.id())).findFirst();
            if (page.isEmpty()) {
                return new PageActResult(PageActStatus.UNKNOWN_TAB, 0);
            }
            Predicate<String> readable = tabs.readable(userId);
            if (!readable.test(page.get().url())) {
                return new PageActResult(PageActStatus.BLOCKED_SITE, 0);
            }
            PageActResult result = run(userId, browser, page.get(), new Approved(screen, steps, stop), readable);
            browsers.touch(userId);
            return result;
        }
    }


    /** 승인 때의 승인 지문과 단계, 끝에 넘길지다. */
    private record Approved(String screen, List<PageStep> steps, boolean stop) {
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
            if (taken.get() || holds.held(userId)) {
                return new PageActResult(PageActStatus.TAKEN_OVER, 0);
            }
            long context = BrowserTabControl.isolatedContext(connection);
            PageRead approvedRead = BrowserTabControl.readOn(connection, context, page.url(), readable);
            // 넘기기만 하는 카드도 같은 판정으로 승인 때 화면인지 본다
            if (approvedRead.status() != PageReadStatus.OK || !approvedRead.screen(steps.stream().map(PageStep::ref).toList()).equals(screen)) {
                return new PageActResult(PageActStatus.SCREEN_CHANGED, 0);
            }
            for (PageStep step : steps) {
                if (taken.get() || holds.held(userId)) {
                    return new PageActResult(PageActStatus.TAKEN_OVER, done);
                }
                PageRead now = approvedRead;
                if (done > 0) {
                    // 앞 단계가 페이지를 옮기면 격리된 공간이 사라지므로 단계마다 새로 만든다
                    context = BrowserTabControl.isolatedContext(connection);
                    now = BrowserTabControl.readOn(connection, context, page.url(), readable);
                }
                Optional<String> ref = sameDocument(approvedRead, now) ? now.locate(approvedRead, step.ref()) : Optional.empty();
                Optional<Map<String, Object>> element = ref.flatMap(now::element);
                if (element.isEmpty() || Boolean.TRUE.equals(element.get().get("human_only"))) {
                    return new PageActResult(done == 0 ? PageActStatus.SCREEN_CHANGED : PageActStatus.STOPPED, done);
                }
                Performed performed = perform(connection, context, step, ref.get(), element.get());
                if (performed == Performed.CLEARED) {
                    return new PageActResult(PageActStatus.EDITOR_CLEARED, done);
                }
                if (performed == Performed.FAILED) {
                    return new PageActResult(done == 0 ? PageActStatus.SCREEN_CHANGED : PageActStatus.STOPPED, done);
                }
                done++;
            }
            if (taken.get() || holds.held(userId)) {
                return new PageActResult(PageActStatus.TAKEN_OVER, done);
            }
            return new PageActResult(stop ? PageActStatus.HANDED_OFF : PageActStatus.DONE, done);
        } catch (CompletionException | IllegalStateException ex) {
            if (taken.get()) {
                return new PageActResult(PageActStatus.TAKEN_OVER, done);
            }
            if (done > 0) {
                // 앞 단계가 페이지를 옮겨 다음 단계의 화면을 읽지 못했다. 한 것까지 알리고 남은 단계를 멈춘다
                return new PageActResult(PageActStatus.STOPPED, done);
            }
            throw new IllegalStateException("page act failed", ex);
        }
    }


    /** 지금 화면이 승인 지문을 확인한 화면과 같은 문서인가. 다른 페이지로 가거나 새로 고쳤으면 다르다. */
    private static boolean sameDocument(PageRead approved, PageRead now) {
        return now.status() == PageReadStatus.OK && now.document().equals(approved.document());
    }


    /**
     * 요소 하나를 누르거나, 고르거나, 초점을 옮긴 뒤 글자를 넣는다. 식이 요소를 찾지 못했거나 승인 때와 다르면 {@code FAILED} 다.
     *
     * <p>편집기에 넣는 글의 {@code \n} 은 조각마다 넣고 조각 사이에 키 사건 없이 문단을 나눈다(설계 DECISION12). 문단을 나눈 뒤 편집기의 글이
     * 비었으면 편집기가 그 입력을 보내기로 다룬 것일 수 있어 남은 조각을 넣지 않고 {@code CLEARED} 다. 여러 줄 칸과 한 줄 칸은 글 전체를 한 번에
     * 넣는다. 한 줄 칸에 줄바꿈이 든 단계는 요청 때 거절했다.
     *
     * @param ref 지금 화면에서 다시 찾은 대상의 번호
     */
    private static Performed perform(CdpConnection connection, long context, PageStep step, String ref, Map<String, Object> element) {
        String kind = String.valueOf(element.get("kind"));
        String label = String.valueOf(element.get("label"));
        if (step.action() == PageStep.Action.SELECT) {
            return ok(connection, context, PageReadScript.command(ref, "select", kind, label, Map.of("option", step.option())))
                ? Performed.DONE : Performed.FAILED;
        }
        if (!ok(connection, context, PageReadScript.command(ref, step.typing() ? "focus" : "click", kind, label))) {
            return Performed.FAILED;
        }
        if (!step.typing()) {
            return Performed.DONE;
        }
        String text = step.text().replaceAll("\\r\\n?", "\n");
        if (!"editor".equals(kind) || !text.contains("\n")) {
            insert(connection, text);
            return Performed.DONE;
        }
        String[] pieces = text.split("\n", -1);
        boolean filled = false;
        for (int i = 0; i < pieces.length; i++) {
            if (!pieces[i].isEmpty()) {
                insert(connection, pieces[i]);
                filled = true;
            }
            if (i < pieces.length - 1
                && !ok(connection, context, PageReadScript.command(ref, "paragraph", kind, label, Map.of("filled", filled)))) {
                return Performed.CLEARED;
            }
        }
        return Performed.DONE;
    }


    /** 초점이 간 칸에 사람이 친 것처럼 넣는다. 사이트의 입력 처리(React 같은 화면 틀)가 값을 알아챈다. */
    private static void insert(CdpConnection connection, String text) {
        connection.send("Input.insertText", Map.of("text", text)).join();
    }


    private static boolean ok(CdpConnection connection, long context, String expression) {
        return BrowserTabControl.evaluate(connection, context, expression).path("result").path("value").path("ok").asBoolean(false);
    }


    /**
     * 카드 없이 요소 하나를 누른다(docs/features/profile-browser-sync/design.md 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」). 그 탭을 읽어
     * 요소가 {@code free_click} 일 때만 그 탭을 쥐고 누른다. 링크는 요소를 누르지 않고 읽기의 목적지로 탭을 옮겨, 페이지의 클릭 처리(POST, API
     * 호출)가 돌지 않는다. 펼치기 단추는 요소를 누르되 식이 같은 차례의 요소가 종류, 이름, {@code free_click} 이 그대로일 때만 누른다. 누른 뒤의
     * 화면은 돌려주지 않는다.
     *
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     * @throws IllegalStateException CDP 에 닿지 못했거나 식이 실패했다
     */
    public PageClickResult click(Long userId, String tabId, String ref) {
        if (holds.held(userId)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return PageClickResult.of(PageClickStatus.BROWSER_STOPPED);
        }
        RunningBrowser browser = running.get();
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            List<CdpTarget> pages = targets.list(browser.cdp());
            Set<String> blocked = tabs.blocked(userId, browser, pages);
            Optional<CdpTarget> page = pages.stream().filter(each -> each.id().equals(tabId) && !blocked.contains(each.id())).findFirst();
            if (page.isEmpty()) {
                return PageClickResult.of(PageClickStatus.UNKNOWN_TAB);
            }
            Predicate<String> readable = tabs.readable(userId);
            if (!readable.test(page.get().url())) {
                return PageClickResult.of(PageClickStatus.BLOCKED_SITE);
            }
            PageClickStatus status = clickOn(browser, page.get(), ref, readable);
            browsers.touch(userId);
            return new PageClickResult(status, BlockedSites.host(page.get().url()));
        }
    }


    private PageClickStatus clickOn(RunningBrowser browser, CdpTarget page, String ref, Predicate<String> readable) {
        try (CdpConnection connection = connector.connect(browser.cdp(), page.id(), event -> {
        }, () -> {
        })) {
            long context = BrowserTabControl.isolatedContext(connection);
            PageRead read = BrowserTabControl.readOn(connection, context, page.url(), readable);
            if (read.status() != PageReadStatus.OK) {
                return PageClickStatus.PAGE_CHANGED;
            }
            Optional<Map<String, Object>> element = read.element(ref);
            if (element.isEmpty()) {
                return PageClickStatus.UNKNOWN_ELEMENT;
            }
            if (Boolean.TRUE.equals(element.get().get("human_only"))) {
                return PageClickStatus.HUMAN_ONLY;
            }
            if (!Boolean.TRUE.equals(element.get().get("free_click"))) {
                return PageClickStatus.NEEDS_APPROVAL;
            }
            try (BrowserUsageHandle held = agentTabs.hold(browser.browser().id(), page.id())) {
                String href = read.links().get(ref);
                if (href != null) {
                    if (!readable.test(href)) {
                        return PageClickStatus.BLOCKED_SITE;
                    }
                    connection.send("Page.navigate", Map.of("url", href)).join();
                    return PageClickStatus.OK;
                }
                return ok(connection, context, PageReadScript.command(ref, "click", String.valueOf(element.get().get("kind")),
                    String.valueOf(element.get().get("label")), Map.of("free", true))) ? PageClickStatus.OK : PageClickStatus.PAGE_CHANGED;
            }
        } catch (CompletionException ex) {
            throw new IllegalStateException("page click failed", ex);
        }
    }
}
