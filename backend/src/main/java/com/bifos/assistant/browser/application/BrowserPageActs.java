package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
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
 * 사람이 승인한 화면 묶음 조작(누르기와 글자 넣기)을 그 사용자의 탭 하나에서 한다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음
 * 조작」).
 *
 * <p>하는 동안 그 탭을 에이전트가 쥔 탭으로 두어 사람에게 보기 전용으로 보인다. 사람이 「직접 할게요」 로 넘겨받으면 연결을 닫고 남은 단계를
 * 멈춘다. 먼저 화면을 읽어 승인 지문({@link PageRead#screen(List)})이 승인 때와 같은지 보고, 단계마다 직전에 다시 읽어 같은 문서이고 그
 * 단계의 대상 요소가 그대로일 때만 한다. 사람만 할 요소({@code human_only})는 누르지도 채우지도 않는다.
 * 결과에 화면 글과 넣은 글을 넣지 않는다.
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
                Optional<Map<String, Object>> element = now.element(step.ref());
                if (!unchanged(approvedRead, now, step.ref()) || element.isEmpty() || Boolean.TRUE.equals(element.get().get("human_only"))) {
                    return new PageActResult(done == 0 ? PageActStatus.SCREEN_CHANGED : PageActStatus.STOPPED, done);
                }
                if (!perform(connection, context, step, element.get())) {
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


    /**
     * 지금 화면이 승인 지문을 확인한 화면과 같은 문서이고 그 단계의 대상 요소가 그대로인가. 다른 영역의 글과 앞 단계가 다룬 요소가 바뀐 것은 보지
     * 않는다.
     */
    private static boolean unchanged(PageRead approved, PageRead now, String ref) {
        return now.status() == PageReadStatus.OK && now.document().equals(approved.document()) && now.identity(ref).equals(approved.identity(ref));
    }


    /** 요소 하나를 누르거나, 초점을 옮긴 뒤 글자를 넣는다. 식이 요소를 찾지 못했거나 승인 때와 다르면 거짓이다. */
    private static boolean perform(CdpConnection connection, long context, PageStep step, Map<String, Object> element) {
        String expression = PageReadScript.command(step.ref(), step.type() ? "focus" : "click", String.valueOf(element.get("kind")),
            String.valueOf(element.get("label")));
        boolean ok = BrowserTabControl.evaluate(connection, context, expression).path("result").path("value").path("ok").asBoolean(false);
        if (ok && step.type()) {
            // 초점이 간 칸에 사람이 친 것처럼 넣는다. 사이트의 입력 처리(React 같은 화면 틀)가 값을 알아챈다
            connection.send("Input.insertText", Map.of("text", step.text())).join();
        }
        return ok;
    }
}
