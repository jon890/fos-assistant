package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.dto.EntryPress;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActTarget;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Entered;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Entry;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 간편인증 화면을 여는 항목 하나를 브라우저 서비스에 시켜 한 번 누른다(docs/features/connectors/chat-service-connection/design.md 의 「PR8c 여는 항목 대신
 * 누르기」).
 *
 * <p>누를 요소와 화면이 여는 항목의 경계 안인지는 부르는 쪽이 먼저 확인한다. 여기서는 사람이 쥐었는지와 지킬 창을 보고 요청 한 번을 보낸 뒤 서명된 응답을 다시
 * 판정한다. 눌렀고, 끊은 이동과 닫은 새 창이 없으며, 누른 뒤의 주소가 부르는 쪽의 경계를 지날 때만 열렸다고 답한다. 누르는 동안 그 창을 에이전트가 쥔 창으로
 * 두고, 사람이 「직접 할게요」 로 넘겨받으면 이 누르기의 번호로 멈춤을 보낸다. 결과와 로그에 화면 글과 주소를 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserEntryPress {

    /** 서비스가 누르지 않고 끝냈다고 서명해 답하는 원인 code 다. 이 동작이 없는 브라우저의 답도 여기 든다. 이 밖의 실패는 눌렸는지 모른다. */
    private static final Set<String> NOT_PRESSED = Set.of("page_changed", "tab_in_use", "blocked_site", "owned_site", "page_unreachable", "tab_crashed",
        "dialog_open", "page_waiting", "unknown_operation");

    private final BrowserTabControl tabs;
    private final BrowserScreenLink service;
    private final BrowserAgentTabs agentTabs;
    private final BrowserHumanHold holds;
    private final BrowserOwnership owners;
    private final BrowserUsage usage;
    private final UserBrowserService browsers;
    private final BackgroundTasks background;


    /**
     * 확인한 화면의 그 요소를 한 번 누른다. 던지지 않고 결과로 답한다.
     *
     * @param seen 여는 항목을 확인할 때 읽은 화면. 창 번호와 문서의 주소, 문서가 열린 시각을 그대로 보낸다
     * @param target 확인한 요소의 대상 줄
     * @param site 지금 화면의 사이트(등록 도메인)
     * @param ownedSites 플러그인이 맡는 사이트
     * @param inside 그 주소가 여는 항목의 경계 안인가. 같은 사이트의 공개 웹 주소이고 승인 주소가 아니며 플러그인이 맡지 않아야 한다. 누르기 직전과 누른 뒤의
     * 주소를 이것으로 다시 본다
     */
    public EntryPress press(BrowserKey browserKey, ScreenRead seen, ActTarget target, String site, List<OwnedSite> ownedSites, Predicate<String> inside) {
        if (owners.human(browserKey.userId())) {
            return EntryPress.TAKEN;
        }
        Optional<RunningBrowser> running = tabs.running(browserKey);
        if (running.isEmpty()) {
            return EntryPress.NOT_PRESSED;
        }
        RunningBrowser browser = running.get();
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            // 판정 목록은 창을 쥐기 전에 만든다. 쥔 뒤에는 이 창이 중계가 쥔 창으로 보인다
            Optional<BrowserScreenLink.Rules> rules = tabs.rules(browserKey, browser, null, ownedSites);
            if (rules.isEmpty() || BrowserScreenReplies.inUse(rules.get(), seen.tabId())) {
                return EntryPress.NOT_PRESSED;
            }
            EntryPress result = judge(browserKey, seen, target, inside, exchange(browserKey, browser, seen, target, site, rules.get()));
            browsers.touch(browserKey.userId());
            return result;
        } catch (RuntimeException ex) {
            // 요청이 나갔는지 알 수 없다. 눌렸을 수 있는 쪽으로 답해 그 탭에서 다시 누르지 않게 한다
            log.warn("browser entry press failed kind={}", ex.getClass().getSimpleName());
            return EntryPress.UNSURE;
        }
    }


    private EntryPress judge(BrowserKey browserKey, ScreenRead seen, ActTarget target, Predicate<String> inside, Sent sent) {
        return switch (sent.reply()) {
            case BrowserScreenLink.Unreachable<Entered> unreachable -> sent.taken() ? EntryPress.TAKEN_AFTER : EntryPress.UNSURE;
            case BrowserScreenLink.Refused<Entered> refused -> {
                if ("tab_crashed".equals(refused.code())) {
                    tabs.crashed(browserKey, refused.tabId());
                }
                if (!NOT_PRESSED.contains(refused.code())) {
                    log.warn("browser entry press refused code={}", refused.code());
                    yield sent.taken() ? EntryPress.TAKEN_AFTER : EntryPress.UNSURE;
                }
                yield sent.taken() ? EntryPress.TAKEN : EntryPress.NOT_PRESSED;
            }
            case BrowserScreenLink.Done<Entered> done -> {
                Entered entered = done.value();
                boolean same = entered.tabId().equals(seen.tabId()) && entered.document().equals(seen.documentOpened())
                    && entered.target().sameAs(target);
                if (!same) {
                    // 보낸 것과 다른 창이나 문서, 요소를 다뤘다고 답했다. 무엇을 눌렀는지 믿을 수 없다
                    log.warn("browser entry press reply did not match the request");
                    yield sent.taken() ? EntryPress.TAKEN_AFTER : EntryPress.UNSURE;
                }
                if (!entered.clicked()) {
                    boolean unsure = BrowserScreenLink.FAILED.equals(entered.stopped());
                    boolean taken = sent.taken() || BrowserScreenLink.TAKEN.equals(entered.stopped());
                    yield taken ? unsure ? EntryPress.TAKEN_AFTER : EntryPress.TAKEN : unsure ? EntryPress.UNSURE : EntryPress.NOT_PRESSED;
                }
                if (sent.taken() || owners.human(browserKey.userId())) {
                    yield EntryPress.TAKEN_AFTER;
                }
                boolean stayed = entered.cut() == 0 && entered.closed() == 0 && inside.test(entered.beforeUrl()) && inside.test(entered.afterUrl());
                yield stayed ? EntryPress.OPENED : EntryPress.LEFT;
            }
        };
    }


    /**
     * 그 창을 에이전트가 쥔 창으로 두고 요청 한 번을 보낸다. 「직접 할게요」 회수 감시에 멈춤을 등록하고, 등록 직후에 잠금을 다시 본다. 사람이 가져갔으면 보내지
     * 않는다. 보낸 뒤 가져가면 감시가 이 누르기의 번호로 멈춤을 보낸다. 멈춤은 따로 띄워 가져오기가 그 답을 기다리지 않는다.
     */
    private Sent exchange(BrowserKey browserKey, RunningBrowser browser, ScreenRead seen, ActTarget target, String site, BrowserScreenLink.Rules rules) {
        Long browserId = browser.browser().id();
        BrowserScreenLink.Target container = new BrowserScreenLink.Target(browser.browser().containerId(), browser.cdp());
        String actId = UUID.randomUUID().toString();
        AtomicBoolean taken = new AtomicBoolean();
        try (BrowserUsageHandle held = agentTabs.hold(browserId, seen.tabId());
            BrowserUsageHandle watched = holds.watch(browserId, () -> {
                if (taken.compareAndSet(false, true)) {
                    background.start("browser-entry-stop", () -> stop(container, actId));
                }
            })) {
            if (taken.get() || owners.human(browserKey.userId())) {
                return new Sent(new BrowserScreenLink.Refused<>("page_changed", "", "", ""), true);
            }
            Set<String> openBefore = tabs.openBefore(browserKey);
            BrowserScreenLink.Reply<Entered> reply = null;
            try {
                reply = service.entry(container, new Entry(actId, seen.tabId(), seen.documentUrl(), seen.documentOpened(), target, site), rules);
                return new Sent(reply, taken.get());
            } finally {
                boolean untouched = reply instanceof BrowserScreenLink.Refused<Entered> refused && NOT_PRESSED.contains(refused.code())
                    || reply instanceof BrowserScreenLink.Done<Entered> done && !done.value().clicked() && !BrowserScreenLink.FAILED.equals(done.value().stopped());
                if (!untouched) {
                    tabs.acted(browserKey, seen, openBefore);
                }
            }
        }
    }


    private void stop(BrowserScreenLink.Target container, String actId) {
        try {
            if (!(service.stop(container, actId) instanceof BrowserScreenLink.Done<Void>)) {
                log.warn("browser entry press stop was not delivered");
            }
        } catch (RuntimeException ex) {
            log.warn("browser entry press stop failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 누르기 요청의 답과 그 사이 사람이 가져갔는지다. */
    private record Sent(BrowserScreenLink.Reply<Entered> reply, boolean taken) {
    }
}
