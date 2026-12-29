package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.port.BrowserCheckoutPages;
import com.bifos.assistant.browser.domain.BrowserEffects;
import com.bifos.assistant.browser.application.BrowserScreenReplies.Sent;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActBlock;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserFileLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Act;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActStep;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActTarget;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Acted;
import com.bifos.assistant.browser.domain.BrowserScreenLink.FileRefusal;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import com.bifos.assistant.browser.domain.CrashedTabException;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.ArrayList;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 화면 묶음 조작(누르기, 글자 넣기, 고르기)과 승인 없는 누르기를 그 사용자의 지금 화면에서 한다(docs/features/browser/browser-service/design.md 의
 * 「3단계 바꾸는 동작」, docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」).
 *
 * <p>화면을 다루는 일은 컨테이너 안의 브라우저 서비스가 한다. 여기서는 읽기 한 번으로 판정하고 조작 요청 한 번을 보낸 뒤 서명된 응답을 다시 판정한다. 승인
 * 지문({@link PageRead#screen(List)})이 승인 때와 같은지, 요소가 사람만 할 요소({@code human_only})인지, 쓰기 단계의 작업 기록을 남겼는지를 보내기 전에
 * 본다. 걸리면 조작 요청을 보내지 않는다. 서비스는 받은 대상이 지금 화면에 그대로일 때만 단계를 한다.
 *
 * <p>하는 동안 그 창을 에이전트가 쥔 창으로 두어 사람에게 보기 전용으로 보인다. 사람이 카드로 넘겨받으면 그 조작의 번호로 멈춤을 보내 남은 단계를
 * 하지 않게 한다. 결과에 화면 글과 넣은 글을 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserPageActs {
    /** 주문서 주소 목록을 읽지 못했을 때의 판정이다. 모든 주소를 막는다. 막은 까닭을 주문서 주소와 나누려고 같은 객체를 쓴다. */
    private static final Predicate<String> UNCHECKED = url -> true;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserTabControl tabs;
    private final BrowserWindowLink targets;
    private final BrowserScreenLink service;
    private final BrowserFileLink files;
    private final BrowserAgentTabs agentTabs;
    private final BrowserHumanStops stops;
    private final BrowserOwnership owners;
    private final BrowserUsage usage;
    private final UserBrowserService browsers;
    private final WorkLogWriter workLogs;
    private final WorkLogResults workLogResults;
    private final BackgroundTasks background;
    private final BrowserCheckoutPages checkoutPages;


    /**
     * 단계를 차례대로 한다.
     *
     * @param view 조작할 화면. 방금 읽은 결과가 없으면 여기서 한 번 읽는다
     * @param screen 승인 때의 승인 지문({@link PageRead#screen(List)})
     * @param stop 모든 단계 뒤에 사람에게 넘길 사람만 할 단추가 있는가
     * @param actLog 쓰기 단계마다 조작 요청 전에 남길 작업 기록의 맥락(ADR-20261203 / work-log)
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     * @throws IllegalStateException 서비스에 닿지 못했다. 단계가 실제로 됐을 수 있다. 렌더러가 죽었으면 {@link CrashedTabException} 이다
     */
    public PageActResult actApproved(BrowserKey browserKey, PageActScreen view, String screen, List<PageStep> steps, boolean stop, PageActLog actLog) {
        return act(browserKey, view, new Approved(screen, steps, stop, Authority.CARD, actLog, List.of()), null, null);
    }


    /** 별도의 승인이나 구매 허락이 없는 도구 실행이다. */
    public PageActResult act(BrowserKey browserKey, PageActScreen view, String screen, List<PageStep> steps, boolean stop, PageActLog actLog) {
        return act(browserKey, view, new Approved(screen, steps, stop, Authority.TOOL, actLog, List.of()), null, null);
    }


    /**
     * 카드 없이 허락한 단계를 한다(docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」). 사람 몫 단추는 누르지 않는다. 비밀 칸에는 넣지 않는다. 구매 허락을 쓰면 보내기 전에 같은 범위의 구매 탭이고 주소가 판정 때와 같은지 확인한다.
     * 각 단계는 다른 화면 조작과 같이 조작 요청 전에 작업 기록을 남긴다.
     */
    public PageActResult act(BrowserKey browserKey, PageActScreen view, String screen, List<PageStep> steps, boolean stop, boolean allowHuman,
        String expectedUrl, PageActLog actLog, BrowserTabScope purchaseScope) {
        return act(browserKey, view, new Approved(screen, steps, stop, purchaseScope == null ? Authority.TOOL : Authority.PURCHASE, actLog, List.of()), expectedUrl, purchaseScope);
    }


    /** 사람이 시작한 대화에서 방금 본 상품 화면의 옵션 선택과 주문서 이동만 허용한다. */
    public PageActResult shop(BrowserKey browserKey, PageActScreen view, String screen, List<PageStep> steps, PageActLog actLog) {
        return shop(browserKey, view, screen, steps, actLog, null);
    }


    /** 플러그인이 넘긴 구매 탭은 전송 직전에도 그 대화와 하위 작업에 속하는지 검사한다. */
    public PageActResult shop(BrowserKey browserKey, PageActScreen view, String screen, List<PageStep> steps, PageActLog actLog, BrowserTabScope purchaseScope) {
        return act(browserKey, view, new Approved(screen, steps, false, Authority.SHOPPING, actLog, List.of()), view.seen().documentUrl(), purchaseScope);
    }


    public PageActResult assigned(BrowserKey browserKey, PageActScreen view, String screen, List<PageStep> steps, PageActLog log, Instant since) {
        return act(browserKey, view, new Approved(screen, steps, false, Authority.SHOPPING, log, List.of()), view.seen().documentUrl(), null, since);
    }


    /**
     * 결제 묶음이 승인 조건을 대조하고 일회 확정 권한을 소비한 뒤 그 탭의 단추 하나만 누른다. 서비스는 누른 뒤에도 그 탭에서 나가는 결제 요청을 읽은 화면의 주소와
     * 비교하고, {@link #endPayment} 를 받거나 다음 화면이 열리면 끝낸다.
     *
     * @param payment 이 확정의 번호. 끝낼 때 같은 번호를 준다
     */
    public PageActResult confirmPayment(BrowserKey browserKey, ScreenRead seen, String ref, String screen, PageActLog actLog, BrowserTabScope scope,
        UUID payment) {
        var command = new Approved(screen, List.of(PageStep.click(ref)), false, Authority.PAYMENT_CONFIRM, actLog, List.of(), payment.toString());
        return act(browserKey, PageActScreen.seen(seen, List.of()), command, seen.documentUrl(), Objects.requireNonNull(scope));
    }


    /** 결제의 결과가 정해져 확정 뒤의 요청 확인을 끝낸다. 보내지 않은 결제 요청의 수를 준다. 브라우저가 꺼져 있거나 닿지 못하면 0 이다. */
    public int endPayment(BrowserKey browserKey, UUID payment) {
        return tabs.running(browserKey).map(browser -> service.stop(browser.target(), payment.toString()))
            .map(reply -> reply instanceof BrowserScreenLink.Done<BrowserScreenLink.Stopped> done ? done.value().refused() : 0).orElse(0);
    }


    /** 결제 뒤 정리 중인 넘긴 탭에서 별도 판단과 일치한 거절 단추 하나만 누른다. */
    public PageActResult dismissPaymentPopup(BrowserKey browserKey, PageActScreen view, String ref, PageActLog actLog, BrowserTabScope scope) {
        ScreenRead seen = Objects.requireNonNull(view.seen());
        var command = new Approved(seen.read().screen(List.of(ref)), List.of(PageStep.click(ref)), false, Authority.PAYMENT_DISMISS, actLog, List.of());
        return act(browserKey, view, command, seen.documentUrl(), Objects.requireNonNull(scope));
    }


    /** 검증한 주문서 주소로만 읽기 이동한다. 링크를 눌러 사이트의 클릭 처리기를 실행하지 않는다. */
    public PageActResult prepareCheckout(BrowserKey browserKey, PageActScreen view, String screen, List<PageStep> steps, boolean stop,
        String expectedUrl, List<String> checkoutPages, PageActLog actLog) {
        return act(browserKey, view, new Approved(screen, steps, stop, Authority.PREPARATION, actLog, List.copyOf(checkoutPages)), expectedUrl, null);
    }


    private PageActResult act(BrowserKey browserKey, PageActScreen view, Approved approved, String expectedUrl, BrowserTabScope purchaseScope) {
        return act(browserKey, view, approved, expectedUrl, purchaseScope, null);
    }


    private PageActResult act(BrowserKey browserKey, PageActScreen view, Approved approved, String expectedUrl, BrowserTabScope purchaseScope, Instant since) {
        Objects.requireNonNull(approved.actLog(), "page act log");
        requireNotHeld(browserKey);
        Optional<RunningBrowser> running = tabs.running(browserKey);
        if (running.isEmpty()) {
            return new PageActResult(PageActStatus.BROWSER_STOPPED, 0);
        }
        RunningBrowser browser = running.get();
        // 구매 허락이나 주소 대조가 걸린 조작은 비서가 떠난 결제 화면의 탭도 지금처럼 지킨다
        BrowserTabScope scope = purchaseScope == null && expectedUrl == null && approved.authority() == Authority.TOOL ? view.caller() : purchaseScope;
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            ScreenRead seen = view.seen() != null ? view.seen() : tabs.read(browserKey, scope, view.ownedSites());
            String tabId = seen.tabId();
            if (seen.connectorId() != null || seen.read().status() != PageReadStatus.OK) {
                return new PageActResult(switch (seen.read().status()) {
                    case BROWSER_STOPPED -> PageActStatus.BROWSER_STOPPED;
                    case UNKNOWN_TAB -> PageActStatus.UNKNOWN_TAB;
                    case NON_PUBLIC_ADDRESS -> PageActStatus.NON_PUBLIC_ADDRESS;
                    case PAGE_WAITING -> PageActStatus.PAGE_WAITING;
                    default -> PageActStatus.SCREEN_CHANGED;
                }, 0, tabId).with(seen.dialogs());
            }
            if (!seen.dialogs().closed().isEmpty()) {
                // 이 단계를 고른 비서나 승인한 사람은 방금 닫은 알림창의 글을 보지 못했다
                return new PageActResult(PageActStatus.SCREEN_CHANGED, 0, tabId).with(seen.dialogs());
            }
            if (view.tabId() != null && !view.tabId().equals(tabId)) {
                return notSent("tab", tabId);
            }
            // 판정 목록은 창을 쥐기 전에 만든다. 쥔 뒤에는 이 조작의 창도 보호 대상에 들어간다
            // 결제 확정은 결과의 글을 비서에게 전하지 않으므로 알림창을 닫지 않고 사람이 보게 남긴다
            Optional<BrowserScreenLink.Rules> rules = tabs.rules(browserKey, browser, scope, view.ownedSites())
                .map(each -> approved.authority() == Authority.PAYMENT_CONFIRM ? each : each.closingAlerts());
            if (rules.isEmpty() || BrowserScreenReplies.inUse(rules.get(), tabId)) {
                return new PageActResult(PageActStatus.UNKNOWN_TAB, 0, tabId);
            }
            if (purchaseScope != null || expectedUrl != null) {
                List<BrowserWindow> pages = targets.windows(browser.target());
                Optional<BrowserWindow> page = purchaseScope == null ? pages.stream().filter(each -> each.id().equals(tabId)).findFirst()
                    : tabs.purchaseTarget(browserKey, browser, pages, tabId, purchaseScope);
                if (page.isEmpty()) {
                    return new PageActResult(PageActStatus.UNKNOWN_TAB, 0, tabId);
                }
                if (!page.get().url().equals(expectedUrl)) {
                    return notSent("url", tabId);
                }
            }
            if (since != null && !since.equals(browser.browser().screenSince())) {
                return notSent("screen_since", tabId);
            }
            PageActResult result = run(browserKey, browser, seen, since == null ? rules.get() : rules.get().assigned(tabId), approved, view.ownedSites(),
                expectedUrl == null && purchaseScope == null);
            browsers.touch(browserKey);
            return result;
        }
    }


    private PageActResult run(BrowserKey browserKey, RunningBrowser browser, ScreenRead seen, BrowserScreenLink.Rules rules, Approved approved,
        List<OwnedSite> ownedSites, boolean ordinary) {
        String tabId = seen.tabId();
        PageRead read = seen.read();
        List<PageStep> steps = approved.steps();
        // 넘기기만 하는 카드도 같은 판정으로 승인 때 화면인지 본다
        if (!read.screen(steps.stream().map(PageStep::ref).toList()).equals(approved.screen())) {
            return notSent("fingerprint", tabId);
        }
        Predicate<String> checkout = approved.authority() == Authority.SHOPPING ? url -> false : checkoutGuard();
        List<ActStep> sendable = sendable(read, approved, ordinary).stream()
            .map(step -> checked(seen, step, approved.authority(), checkout)).takeWhile(Objects::nonNull).toList();
        // 본문이 서비스의 상한을 넘으면 담기는 앞 단계까지만 보낸다. 남은 단계는 멈춘 것으로 알려 화면을 다시 읽고 하게 한다
        List<ActStep> sending = sendable.subList(0,
            service.fitting(new Act(UUID.randomUUID().toString(), tabId, seen.documentUrl(), seen.documentOpened(), sendable), rules));
        if (sending.isEmpty() && !steps.isEmpty()) {
            PageActBlock block = sendable.isEmpty() ? block(seen, approved, checkout) : PageActBlock.TOO_LARGE;
            log.info("browser page act not sent stage=blocked reason={}", block);
            return PageActResult.blocked(tabId, block);
        }
        PageActResult result = sending.isEmpty() ? new PageActResult(PageActStatus.DONE, 0, tabId)
            : send(browserKey, browser, seen, rules, sending, approved, ownedSites);
        if (result.status() != PageActStatus.DONE) {
            return result;
        }
        if (owners.human(browserKey)) {
            // 넘기기만 하는 호출은 브라우저에 보낸 조작이 없어 됐을 수 있는 일도 없다
            return new PageActResult(sending.isEmpty() ? PageActStatus.TAKEN_BEFORE : PageActStatus.TAKEN_OVER, result.done(), tabId).with(result.dialogs());
        }
        if (sending.size() < steps.size()) {
            // 사람만 할 요소나 허락 밖의 단계, 한 요청에 담기지 않는 단계 앞까지만 보냈다. 한 것까지 알리고 남은 단계를 멈춘다
            return new PageActResult(PageActStatus.STOPPED, result.done(), tabId, result.openedTabId()).with(result.dialogs())
                .loading(result.loading());
        }
        return approved.stop() ? new PageActResult(PageActStatus.HANDED_OFF, result.done(), tabId).with(result.dialogs()).loading(result.loading())
            : result;
    }


    /**
     * 첫 단계를 보내지 않은 까닭이다. 막을지는 {@link #sendable} 과 {@link #checked} 가 정하고, 이것은 막은 뒤에 같은 차례로 까닭만 찾는다. 화면 글과 주소는
     * 돌려주지 않는다.
     */
    private static PageActBlock block(ScreenRead seen, Approved approved, Predicate<String> checkout) {
        PageRead read = seen.read();
        String ref = approved.steps().getFirst().ref();
        Map<String, Object> row = read.element(ref).orElse(null);
        if (row == null || read.target(ref).isEmpty()) {
            return PageActBlock.ELEMENT_MISSING;
        }
        if (read.target(ref).get().human()) {
            return PageActBlock.HUMAN_ONLY;
        }
        if (checkout.test(seen.documentUrl())) {
            return checkout == UNCHECKED ? PageActBlock.CHECKOUT_UNCHECKED : PageActBlock.CHECKOUT_PAGE;
        }
        String effect = row.get("effect") instanceof String value ? value : "";
        if ("locked".equals(effect)) {
            return read.paymentScreen() ? PageActBlock.PAYMENT_SCREEN : PageActBlock.PROTECTED_FORM;
        }
        if (!BrowserEffects.readable(seen.documentUrl())) {
            return PageActBlock.PAGE_ADDRESS;
        }
        if (effect.startsWith("purchase-") || BrowserEffects.shopping(effect, read.paymentScreen(), read.elements())) {
            return PageActBlock.PURCHASE;
        }
        return row.get(PageRead.HREF) instanceof String href && (checkout.test(href) || BrowserTabControl.nonPublicAddress(href) || !BrowserEffects.readable(href))
            ? PageActBlock.LINK_ADDRESS : PageActBlock.NOT_ALLOWED;
    }


    /** 조작 요청을 보내기 전에 화면이 달라졌다고 끝낸다. 어느 대조에서 걸렸는지만 남긴다. */
    private static PageActResult notSent(String stage, String tabId) {
        log.info("browser page act not sent stage={}", stage);
        return new PageActResult(PageActStatus.SCREEN_CHANGED, 0, tabId);
    }


    /** 같은 묶음에서는 카탈로그를 한 번만 읽는다. 주소 목록을 확인하지 못하면 어느 화면에서도 조작하지 않는다. */
    private Predicate<String> checkoutGuard() {
        try {
            return checkoutPages.blocked();
        } catch (RuntimeException ex) {
            log.warn("주문서 주소 목록을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return UNCHECKED;
        }
    }


    /** 카드와 별도 클릭이 같은 검사를 지난다. 허락은 선택한 옵션과 수량, 확인한 주문서 이동에만 쓴다. */
    private static ActStep checked(ScreenRead seen, ActStep step, Authority authority, Predicate<String> checkout) {
        var row = seen.read().element(step.target().ref()).orElseThrow();
        boolean upload = BrowserScreenLink.UPLOAD.equals(step.action());
        if (upload && authority != Authority.TOOL) {
            // 구매를 맡긴 탭과 승인 카드로는 파일을 올리지 않는다
            return null;
        }
        if (authority == Authority.PAYMENT_CONFIRM || authority == Authority.PAYMENT_DISMISS) {
            boolean confirm = authority == Authority.PAYMENT_CONFIRM;
            if (!BrowserScreenLink.CLICK.equals(step.action()) || !"button".equals(step.target().kind())
                || !seen.documentUrl().startsWith("https://") || Boolean.TRUE.equals(row.get("disabled")) || Boolean.TRUE.equals(row.get("toggle"))
                || (confirm ? !seen.read().paymentConfirmation(step.target().ref()) : step.target().human())) {
                return null;
            }
            return new ActStep(BrowserScreenLink.CLICK, step.target(), null, null, null, false, false, confirm ? "payment-confirm" : "payment-dismiss",
                List.of(), confirm ? (BrowserScreenLink.Submission)row.get(PageRead.SUBMITS) : null);
        }
        if (authority == Authority.SHOPPING) {
            if (seen.read().paymentScreen() || seen.read().authenticationRequired() || !PageRead.delegatable(row)) {
                return null;
            }
            return new ActStep(step.action(), step.target(), step.text(), step.option(), null, false, false, "delegated");
        }
        if (checkout.test(seen.documentUrl()) || !(row.get("effect") instanceof String effect) || "locked".equals(effect)) {
            return null;
        }
        if (effect.startsWith("purchase-") || authority == Authority.TOOL && BrowserEffects.shopping(effect, seen.read().paymentScreen(), seen.read().elements())
            || authority != Authority.PREPARATION && row.get(PageRead.HREF) instanceof String href
                && (checkout.test(href) || !BrowserEffects.readable(href))) {
            return null;
        }
        if (authority == Authority.CARD) {
            effect = "approved";
        } else if (upload || authority == Authority.TOOL && !step.free()
            && !effect.startsWith("query:") && !effect.startsWith("search:") && !effect.startsWith("details:")) {
            // 일반 쓰기는 사이트의 입력과 변경 처리를 실행한다. 읽기 전용 클릭과 구매 준비에는 주지 않는다.
            effect = "write";
        }
        if (authority == Authority.PREPARATION && BrowserScreenLink.GOTO.equals(step.action()) && effect.startsWith("link:")) {
            effect = "checkout:" + effect.substring("link:".length());
        }
        var bound = new ActStep(step.action(), step.target(), step.text(), step.option(), step.href(), step.free(), false, effect, step.files());
        return BrowserEffects.allows(seen.documentUrl(), bound) ? bound : null;
    }


    private static List<ActStep> sendable(PageRead read, Approved approved, boolean ordinary) {
        List<PageStep> steps = approved.steps();
        List<ActStep> out = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            PageStep step = steps.get(i);
            Optional<Map<String, Object>> element = read.element(step.ref());
            Optional<ActTarget> target = read.target(step.ref());
            if (element.isEmpty() || target.isEmpty()) {
                return out;
            }
            if (target.get().human() && approved.authority() != Authority.PAYMENT_CONFIRM && approved.authority() != Authority.SHOPPING) {
                return out;
            }
            if (approved.authority() == Authority.PREPARATION && step.action() == PageStep.Action.CLICK) {
                Optional<ActStep> prepared = prepareClick(element.get(), target.get(), approved.checkoutPages());
                if (prepared.isEmpty()) {
                    return out;
                }
                out.add(prepared.get());
                continue;
            }
            // 일반 쓰기에서는 링크 모양의 단추도 사이트의 클릭 처리를 실행한다. 읽기 링크만 주소 이동으로 바꾼다.
            if (approved.authority() != Authority.CARD && approved.authority() != Authority.SHOPPING && step.action() == PageStep.Action.CLICK && element.get().get(PageRead.HREF) instanceof String href
                && (approved.authority() != Authority.TOOL || element.get().get("effect") instanceof String effect && effect.startsWith("link:"))) {
                if (BrowserTabControl.nonPublicAddress(href) || !BrowserEffects.readable(href)) {
                    return out;
                }
                out.add(new ActStep(BrowserScreenLink.GOTO, target.get(), null, null, href, true, false));
                continue;
            }
            out.add(switch (step.action()) {
                case CLICK -> new ActStep(BrowserScreenLink.CLICK,
                    ordinary && approved.authority() == Authority.TOOL && steps.size() == 1 && !approved.stop()
                        ? read.clickTarget(target.get()) : target.get(),
                    null, null, null, false, false);
                case TYPE -> new ActStep(BrowserScreenLink.TYPE, target.get(), step.text(), null, null, false, false);
                case SELECT -> new ActStep(BrowserScreenLink.SELECT, target.get(), null, step.option(), null, false, false);
                case UPLOAD -> new ActStep(BrowserScreenLink.UPLOAD, target.get(), null, null, null, false, false, null, step.files());
            });
        }
        return out;
    }


    /** 주문서 준비의 누르기다. 승인 없이 눌러도 되는 요소만 받고, 링크는 누르지 않고 검증한 주문서 주소일 때만 그 목적지로 간다. */
    private static Optional<ActStep> prepareClick(Map<String, Object> element, ActTarget target, List<String> checkoutPages) {
        if (!Boolean.TRUE.equals(element.get("free_click"))) {
            return Optional.empty();
        }
        if (!"link".equals(target.kind())) {
            return Optional.empty();
        }
        if (!(element.get(PageRead.HREF) instanceof String href) || BrowserTabControl.nonPublicAddress(href)
            || !BrowserEffects.checkout(href, checkoutPages)) {
            return Optional.empty();
        }
        return Optional.of(new ActStep(BrowserScreenLink.GOTO, target, null, null, href, true, false));
    }


    /**
     * 쓰기 단계의 작업 기록을 모두 남긴 뒤 조작 요청 한 번을 보내고, 응답으로 줄마다 결과를 채운다. 하나라도 남기지 못하면 보내지 않는다(스펙 open-agent-tools
     * DECISION30, 설계 「작업 기록」).
     *
     * @return 다 했으면 {@link PageActStatus#DONE}. 넘길지와 남은 단계는 부르는 쪽이 본다
     */
    private PageActResult send(BrowserKey browserKey, RunningBrowser browser, ScreenRead seen, BrowserScreenLink.Rules rules, List<ActStep> steps,
        Approved approved, List<OwnedSite> ownedSites) {
        String tabId = seen.tabId();
        List<Long> lines = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            try {
                lines.add(logBefore(approved.actLog(), i, seen.read().site(), steps.get(i)));
            } catch (RuntimeException ex) {
                // 이미 남긴 앞 줄은 하지 않은 단계다. 확인 중으로 남기지 않는다
                settle(lines, 0, WorkLogResult.FAILED);
                return new PageActResult(PageActStatus.NOT_LOGGED, 0, tabId);
            }
        }
        Sent sent = exchange(browserKey, browser, seen, rules, steps, approved.actId());
        if (sent.taken() && !(sent.reply() instanceof BrowserScreenLink.Done<Acted>)) {
            // 멈춤을 보낸 뒤 답을 받지 못했거나 거절됐다. 거절이면 아무것도 하지 않았고, 답이 없으면 어디까지 했는지 모른다
            settle(lines, 0, sent.reply() instanceof BrowserScreenLink.Refused<Acted> ? WorkLogResult.FAILED : WorkLogResult.UNKNOWN);
            return new PageActResult(BrowserScreenReplies.notStarted(sent.reply()) ? PageActStatus.TAKEN_BEFORE : PageActStatus.TAKEN_OVER, 0, tabId);
        }
        PageActResult result = switch (sent.reply()) {
            case BrowserScreenLink.Unreachable<Acted> unreachable -> {
                settle(lines, 0, WorkLogResult.UNKNOWN);
                throw new IllegalStateException("page act failed");
            }
            case BrowserScreenLink.Refused<Acted> refused -> {
                settle(lines, 0, BrowserScreenReplies.NOTHING_DONE.contains(refused.code()) ? WorkLogResult.FAILED : WorkLogResult.UNKNOWN);
                yield new PageActResult(switch (refused.code()) {
                    case "page_changed" -> steps.size() == 1 && steps.getFirst().target().clickMatch() != null
                        ? PageActStatus.PAGE_CHANGED : PageActStatus.SCREEN_CHANGED;
                    case "owned_site", "page_unreachable", "dialog_open" -> PageActStatus.SCREEN_CHANGED;
                    case "page_waiting" -> PageActStatus.PAGE_WAITING;
                    case "tab_in_use" -> PageActStatus.UNKNOWN_TAB;
                    case "blocked_site" -> PageActStatus.NON_PUBLIC_ADDRESS;
                    case BrowserScreenReplies.FILE_NOT_SENT -> PageActStatus.FILE_NOT_SENT;
                    default -> throw BrowserScreenReplies.actFailure(refused);
                }, 0, tabId);
            }
            case BrowserScreenLink.Done<Acted> done -> {
                Acted acted = done.value();
                int verified = BrowserScreenReplies.verified(acted, seen, steps, ownedSites, url -> false);
                // 확인을 지난 단계까지만 한 것으로 센다. 그 뒤는 서비스가 했다고 답했어도 실패로 남긴다
                int count = Math.min(acted.done(), verified);
                // 구매 탭에서는 동작 직전 기록이 하나라도 있으면 클릭 실패와 응답 불일치를 미전송으로 단정할 수 없다.
                // 누르다 확인 창이 떴으면 어느 탭이든 그 누르기가 창을 띄웠을 수 있다.
                boolean uncertain = count == 0 && (rules.assignedTab() != null
                    && (!acted.steps().isEmpty() || acted.done() > 0 || BrowserScreenLink.FAILED.equals(acted.stopped()))
                    || acted.dialogs().open() != null && !acted.steps().isEmpty());
                for (int i = 0; i < lines.size(); i++) {
                    // 가려져서 멈춘 단계는 대상이 눌리지 않은 것이 확실하다
                    boolean halted = i == count && verified >= acted.steps().size() && acted.cover() == null
                        && (BrowserScreenLink.CLEARED.equals(acted.stopped()) || BrowserScreenLink.FAILED.equals(acted.stopped())
                            || acted.refused() == FileRefusal.NO_CHOOSER);
                    boolean unknown = halted || uncertain && i == 0;
                    settle(lines.get(i), i < count ? WorkLogResult.DONE : unknown ? WorkLogResult.UNKNOWN : WorkLogResult.FAILED);
                }
                if (acted.cover() != null && verified >= acted.steps().size() && !sent.taken()) {
                    log.info("browser page act covered done={} elements={}", count, acted.cover().elements().size());
                    // 한 단계도 하지 못했으면 새 창은 이 조작이 연 것이 아니다. 앞 조작이 늦게 연 광고 창으로 구매 허락이 옮겨 가지 않게 한다
                    yield PageActResult.covered(count, tabId, count > 0 ? acted.openedTabId() : null, acted.cover());
                }
                if (uncertain) {
                    boolean taken = sent.taken() || BrowserScreenLink.TAKEN.equals(acted.stopped());
                    yield new PageActResult(taken ? PageActStatus.TAKEN_OVER : PageActStatus.STOPPED, 0, tabId);
                }
                if (verified < acted.steps().size()) {
                    log.warn("browser page act reply did not match the request done={} verified={}", acted.done(), verified);
                    yield new PageActResult(count == 0 ? PageActStatus.SCREEN_CHANGED : PageActStatus.STOPPED, count, tabId);
                }
                if (sent.taken() || BrowserScreenLink.TAKEN.equals(acted.stopped())) {
                    yield new PageActResult(BrowserScreenReplies.notStarted(done) ? PageActStatus.TAKEN_BEFORE : PageActStatus.TAKEN_OVER, count, tabId);
                }
                if (acted.stopped() == null) {
                    yield new PageActResult(PageActStatus.DONE, count, tabId, acted.openedTabId(), BrowserScreenLink.PageDialogs.NONE, null, null, acted.moved(), acted.loading());
                }
                if (acted.refused() != null) {
                    log.info("browser file upload refused reason={}", acted.refused());
                    yield new PageActResult(switch (acted.refused()) {
                        case ACCEPT -> PageActStatus.FILE_TYPE_REFUSED;
                        case MULTIPLE -> PageActStatus.FILE_COUNT_REFUSED;
                        case NO_CHOOSER -> PageActStatus.NO_FILE_CHOOSER;
                    }, count, tabId, acted.openedTabId());
                }
                // 첫 단계부터 못 한 것도 남긴다. 앞 단계가 있으면 페이지가 옮겨져 다음 대상을 찾지 못한 것일 수 있다
                if (!BrowserScreenLink.CLEARED.equals(acted.stopped())) {
                    log.warn("browser page act stopped after step done={} stopped={}", count, acted.stopped());
                }
                yield new PageActResult(BrowserScreenLink.CLEARED.equals(acted.stopped()) ? PageActStatus.EDITOR_CLEARED
                    : count == 0 ? PageActStatus.SCREEN_CHANGED : PageActStatus.STOPPED, count, tabId, acted.openedTabId());
            }
        };
        return result.with(BrowserScreenReplies.dialogs(sent)).loading(BrowserScreenReplies.loading(sent));
    }


    /**
     * 그 창을 에이전트가 쥔 창으로 두고 조작 요청 한 번을 보낸다. 사람 차지 감시에 멈춤을 등록하고, 등록 직후에 잠금을 다시 본다. 사람이 가져갔으면 보내지
     * 않는다. 보낸 뒤 가져가면 감시가 이 조작의 번호로 멈춤을 보낸다. 멈춤은 따로 띄워 가져오기가 그 답을 기다리지 않는다.
     */
    private Sent exchange(BrowserKey browserKey, RunningBrowser browser, ScreenRead seen, BrowserScreenLink.Rules rules, List<ActStep> steps,
        String actId) {
        Long browserId = browser.browser().id();
        BrowserScreenLink.Target target = tabs.acting(browserKey, browser);
        AtomicBoolean taken = new AtomicBoolean();
        try (BrowserUsageHandle held = agentTabs.hold(browserId, seen.tabId());
            BrowserUsageHandle watched = stops.watch(browserId, () -> {
                if (taken.compareAndSet(false, true)) {
                    background.start("browser-act-stop", () -> stop(target, actId));
                }
            })) {
            if (taken.get() || owners.human(browserKey)) {
                return new Sent(new BrowserScreenLink.Refused<>("taken", "", "", ""), true);
            }
            if (!putFiles(target, steps)) {
                return new Sent(new BrowserScreenLink.Refused<>(BrowserScreenReplies.FILE_NOT_SENT, "", "", ""), false);
            }
            if (taken.get() || owners.human(browserKey)) {
                return new Sent(new BrowserScreenLink.Refused<>("taken", "", "", ""), true);
            }
            BrowserScreenLink.Reply<Acted> reply = service.act(target, new Act(actId, seen.tabId(), seen.documentUrl(), seen.documentOpened(), steps), rules);
            return new Sent(reply, taken.get());
        }
    }


    /** 올릴 파일의 사본을 보낸다. 화면의 판정이 모두 끝나 조작 요청만 남았을 때 보낸다. 올릴 파일이 없으면 참이다. */
    private boolean putFiles(BrowserScreenLink.Target target, List<ActStep> steps) {
        try {
            return steps.stream().flatMap(step -> step.files().stream()).allMatch(file -> files.put(target, file) instanceof BrowserFileLink.Done<Void>);
        } catch (RuntimeException ex) {
            log.warn("browser upload copy failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    private void stop(BrowserScreenLink.Target target, String actId) {
        try {
            if (!(service.stop(target, actId) instanceof BrowserScreenLink.Done<BrowserScreenLink.Stopped>)) {
                log.warn("browser page act stop was not delivered");
            }
        } catch (RuntimeException ex) {
            log.warn("browser page act stop failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /**
     * 쓰기가 아닌 누르기({@code free_click}) 하나를 카드 없이 한다(「두 번째 PR 쓰기 판정과 승인 없는 동작」). 읽은 화면에서 요소가 {@code free_click} 일
     * 때만 단계 하나짜리 조작을 보낸다. 링크면 요소를 누르지 않고 그 목적지로 가게 한다. 페이지의 클릭 처리가 돌지 않아 같은 주소를 새 탭으로 여는 것과 같은 GET
     * 하나다. 펼치기 단추와 {@code summary} 는 요소를 누르되, 서비스가 누르기 직전에 종류, 이름, {@code free_click} 을 다시 본다. 쓰기가 아니라 작업 기록을
     * 남기지 않는다. 스위치는 부르는 쪽이 본다.
     *
     * @param view 누를 화면. 방금 읽은 결과가 없으면 여기서 한 번 읽는다
     * @param owned 그 화면의 주소나 링크 목적지를 참으로 보면(플러그인이 맡는 사이트) 누르지 않고 {@link PageClick.Status#OWNED_SITE} 로 끝낸다. 그때 결과의
     * 사이트는 맡는 쪽 호스트다
     * @throws ApiException 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     * @throws IllegalStateException 서비스에 닿지 못했다. 렌더러가 죽었으면 {@link CrashedTabException} 이다
     */
    public PageClick click(BrowserKey browserKey, PageActScreen view, String ref, Predicate<String> owned) {
        return click(browserKey, view, ref, owned, false);
    }


    /**
     * {@link #click(BrowserKey, PageActScreen, String, Predicate)} 와 같고, {@code any} 가 참이면 {@code free_click} 이 아닌 단추와 링크도 카드 없이 누른다. 보기만
     * 하는 범위(아침 브리핑의 웹 서비스 읽기)가 쓴다. 보는 일인지는 비서가 판단하고 서버는 이름과 종류로 거절하지 않는다(assistant-login 설계 「사용자가 없을
     * 때」). 결제 화면은 부르는 쪽이 먼저 거절한다.
     */
    public PageClick click(BrowserKey browserKey, PageActScreen view, String ref, Predicate<String> owned, boolean any) {
        requireNotHeld(browserKey);
        Optional<RunningBrowser> running = tabs.running(browserKey);
        if (running.isEmpty()) {
            return new PageClick(PageClick.Status.BROWSER_STOPPED, "");
        }
        RunningBrowser browser = running.get();
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            ScreenRead seen = view.seen() != null ? view.seen() : tabs.read(browserKey, view.caller(), view.ownedSites());
            PageRead read = seen.read();
            if (seen.connectorId() != null) {
                return new PageClick(PageClick.Status.OWNED_SITE, "");
            }
            if (read.status() != PageReadStatus.OK) {
                return new PageClick(switch (read.status()) {
                    case BROWSER_STOPPED -> PageClick.Status.BROWSER_STOPPED;
                    case UNKNOWN_TAB -> PageClick.Status.UNKNOWN_TAB;
                    case NON_PUBLIC_ADDRESS -> PageClick.Status.NON_PUBLIC_ADDRESS;
                    case PAGE_UNREACHABLE -> PageClick.Status.PAGE_UNREACHABLE;
                    case PAGE_WAITING -> PageClick.Status.PAGE_WAITING;
                    default -> PageClick.Status.PAGE_CHANGED;
                }, "", seen.dialogs(), false);
            }
            if (!seen.dialogs().closed().isEmpty()) {
                return new PageClick(PageClick.Status.PAGE_CHANGED, "", seen.dialogs(), false);
            }
            if (view.tabId() != null && !view.tabId().equals(seen.tabId())) {
                return new PageClick(PageClick.Status.UNKNOWN_TAB, "");
            }
            // 사이트를 모르면 누르지 않는다
            String site = read.site();
            if (site == null || site.isBlank()) {
                return new PageClick(PageClick.Status.PAGE_CHANGED, "");
            }
            if (owned.test(seen.documentUrl()) || owned.test("https://" + site + "/")) {
                return new PageClick(PageClick.Status.OWNED_SITE, site);
            }
            Optional<Map<String, Object>> element = read.element(ref);
            Optional<ActTarget> target = read.target(ref);
            if (element.isEmpty() || target.isEmpty()) {
                return new PageClick(PageClick.Status.UNKNOWN_ELEMENT, site);
            }
            if (target.get().human()) {
                return new PageClick(PageClick.Status.HUMAN_ONLY, site);
            }
            boolean free = Boolean.TRUE.equals(element.get().get("free_click"));
            boolean pressable = any && PageRead.pressed(element.get());
            if (!free && !pressable) {
                return new PageClick(PageClick.Status.WRITE_REQUIRED, site);
            }
            ActStep press = new ActStep(BrowserScreenLink.CLICK, read.clickTarget(target.get()), null, null, null, false, false);
            ActStep step;
            if (!free) {
                if (element.get().get(PageRead.DESTINATION) instanceof String href && owned.test(href)) {
                    return new PageClick(PageClick.Status.OWNED_SITE, WebHosts.host(href));
                }
                step = press;
            } else if ("link".equals(target.get().kind())) {
                // 링크는 누르지 않는다. 목적지도 읽기와 같은 판정(공개 웹 주소)을 다시 지난다
                if (!(element.get().get(PageRead.HREF) instanceof String href) || BrowserTabControl.nonPublicAddress(href)) {
                    return new PageClick(PageClick.Status.NON_PUBLIC_ADDRESS, site);
                }
                if (owned.test(href)) {
                    return new PageClick(PageClick.Status.OWNED_SITE, WebHosts.host(href));
                }
                step = new ActStep(BrowserScreenLink.GOTO, target.get(), null, null, href, true, false);
            } else {
                step = new ActStep(BrowserScreenLink.CLICK, read.clickTarget(target.get()), null, null, null, true, false);
            }
            Optional<BrowserScreenLink.Rules> rules = tabs.rules(browserKey, browser, view.caller(), view.ownedSites()).map(BrowserScreenLink.Rules::closingAlerts);
            if (rules.isEmpty() || BrowserScreenReplies.inUse(rules.get(), seen.tabId())) {
                return new PageClick(PageClick.Status.UNKNOWN_TAB, site);
            }
            step = checked(seen, step, Authority.TOOL, checkoutGuard());
            if (step == null && free && pressable) {
                // 보기만 하는 누르기로 좁혀 받지 못한 단추와 링크도 비서가 골랐으면 그대로 누른다
                step = checked(seen, press, Authority.TOOL, checkoutGuard());
            }
            if (step == null) {
                return new PageClick(PageClick.Status.WRITE_REQUIRED, site);
            }
            Sent sent = exchange(browserKey, browser, seen, rules.get(), List.of(step), UUID.randomUUID().toString());
            PageClick.Status status = BrowserScreenReplies.clicked(sent, seen, step, view.ownedSites(), owned);
            if (status == PageClick.Status.CLICKED && owners.human(browserKey)) {
                status = PageClick.Status.TAKEN_OVER;
            }
            browsers.touch(browserKey);
            BrowserScreenLink.PageDialogs dialogs = BrowserScreenReplies.dialogs(sent);
            return new PageClick(status, site, dialogs, dialogs.open() != null
                && sent.reply() instanceof BrowserScreenLink.Done<Acted> done && !done.value().steps().isEmpty(),
                status == PageClick.Status.COVERED ? BrowserScreenReplies.cover(sent) : null, BrowserScreenReplies.loading(sent));
        }
    }


    /** 일반 도구와 승인 카드, 구매 전용 실행을 구분한다. 도구 인자로 권한을 고르지 못한다. */
    private enum Authority {
        CARD,
        TOOL,
        PURCHASE,
        SHOPPING,
        PREPARATION,
        PAYMENT_CONFIRM,
        PAYMENT_DISMISS
    }

    private record Approved(String screen, List<PageStep> steps, boolean stop, Authority authority, PageActLog actLog,
        List<String> checkoutPages, String actId) {

        private Approved(String screen, List<PageStep> steps, boolean stop, Authority authority, PageActLog actLog, List<String> checkoutPages) {
            this(screen, steps, stop, authority, actLog, checkoutPages, UUID.randomUUID().toString());
        }
    }


    private void requireNotHeld(BrowserKey browserKey) {
        if (owners.human(browserKey)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
    }


    private void settle(List<Long> lines, int from, WorkLogResult result) {
        for (int i = from; i < lines.size(); i++) {
            settle(lines.get(i), result);
        }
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
     * 쓰기 단계 하나를 조작 요청 전에 작업 기록에 남긴다(ADR-20261203 / work-log). 요약은 호스트와 단계 종류뿐이고, 누른 요소 이름과 넣은 글은 가린 뒤
     * 원문에만 둔다. 올린 파일은 이름을 남기지 않고 개수만 둔다(설계 open-agent-tools DECISION2). 키는 맥락의 키와 0부터 센 단계 번호다.
     *
     * @return 작업 기록 줄 번호
     * @throws RuntimeException 기록하지 못했을 때. 조작을 보내지 않는다
     */
    private Long logBefore(PageActLog actLog, int index, String host, ActStep step) {
        boolean typing = BrowserScreenLink.TYPE.equals(step.action());
        boolean selecting = BrowserScreenLink.SELECT.equals(step.action());
        Map<String, Object> raw = new LinkedHashMap<>();
        boolean uploading = BrowserScreenLink.UPLOAD.equals(step.action());
        raw.put("action", typing ? "type" : selecting ? "select" : uploading ? "upload" : "click");
        raw.put("label", step.target().label());
        if (typing) {
            raw.put("text", step.text());
        }
        raw.put("option", selecting ? step.option() : "");
        if (uploading) {
            raw.put("files", step.files().size());
        }
        String target = host == null || host.isBlank() ? "내 브라우저" : host;
        String verb = typing ? "글자를 넣었다" : selecting ? "고르기를 했다" : uploading ? "파일을 올렸다" : "누르기를 했다";
        return workLogs.record(new WorkLogEntry(actLog.context(), WorkLogKind.BROWSER, target, target + "에서 " + verb, actLog.keyPrefix() + ":" + index,
            ToolDetailRedactor.redactArguments(JSON.writeValueAsString(raw)))).id();
    }
}
