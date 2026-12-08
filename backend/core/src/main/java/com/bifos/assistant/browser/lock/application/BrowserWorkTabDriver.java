package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.lock.application.dto.BrowserTabOpened;
import com.bifos.assistant.browser.lock.application.dto.BrowserWorkEnded;
import com.bifos.assistant.browser.lock.application.dto.BrowserWorkHandedOver;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 비서 일의 탭을 브라우저에서 다룬다(docs/features/browser/browser-lock/design.md 의 「비서 일의 탭」, 「탭을 닫는 때」). 탭 하나 규칙으로 그 일의 탭에서 주소를
 * 바꾸고, 주인이 바뀔 때 탭 목록을 읽어 새 창을 붙이며, 일이 끝나면 지킬 탭과 남긴 탭을 빼고 그 일의 탭을 닫는다. 기록은 {@link BrowserWorkTabs} 가 갖는다.
 *
 * <p>사람 차지 동안은 어떤 탭도 닫지 않는다. 사람이 그 탭에서 일하는 중일 수 있다. 지킬 탭인지 판정하지 못하면 닫지 않는다. 닫기 실패는 경고 로그만 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserWorkTabDriver {

    private final BrowserWorkTabs workTabs;
    private final BrowserTabControl tabControl;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserKeptTabs keptTabs;
    private final BrowserLoginHold loginHold;
    private final BrowserOwnership owners;
    private final BackgroundTasks backgroundTasks;
    private final UserBrowserService browsers;
    private final BrowserUsage usage;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final Clock clock;
    /** 닫을 탭 가운데 지킴 때문에 닫지 못했던 탭과 마지막으로 지켜진 시각이다. 지킴이 풀린 뒤 이어 가는 일이 넘겨받을 틈을 준다 */
    private final Map<String, Instant> guardedAt = new ConcurrentHashMap<>();


    /**
     * 그 주소를 차례를 쥔 일의 탭에서 연다. 그 일의 지금 탭이 그 일의 것이고 지킬 탭이 아니면 그 탭에서 주소를 바꾸고, 아니면 새 탭을 열어 그 일에 붙인다.
     * 주소와 사이트 판정은 부르는 쪽이 이미 했다.
     *
     * @return 연 탭. 꺼져 있고 켜지 않았으면 빈 값이다
     */
    public Optional<BrowserTabOpened> open(Long userId, String url, boolean start) {
        Optional<RunningBrowser> running = tabControl.running(userId);
        if (running.isPresent() && !owners.human(userId)) {
            Optional<String> reused = workTabs.reusable(userId, running.get().browser().startedAt())
                .filter(tab -> !guarded(userId, running.get(), tab))
                .filter(tab -> navigate(running.get(), tab, url));
            if (reused.isPresent()) {
                browsers.touch(userId);
                return Optional.of(new BrowserTabOpened(reused.get(), true));
            }
        }
        // 새 탭은 BrowserTabControl.open 이 차례를 쥔 일에 붙인다
        return tabControl.open(userId, url, start).map(tab -> new BrowserTabOpened(tab, false));
    }


    /** 앞 열쇠의 탭을 받는 열쇠에 넘긴다. */
    @EventListener
    public void onHandedOver(BrowserWorkHandedOver event) {
        workTabs.handedOver(event.userId(), event.from(), event.to());
    }


    /**
     * 일이 끝났다. 차례 줄의 잠금과 도구 판정 밖에서 탭 목록을 먼저 읽어 그 일이 마지막에 연 새 창까지 붙인 뒤, 그 일의 탭을 닫을 탭으로 옮기고 닫는다. 기록을 먼저
     * 지우면 마지막 새 창의 연 탭을 찾지 못해 그 창이 남는다.
     */
    @EventListener
    public void onEnded(BrowserWorkEnded event) {
        later(event.userId(), event.key());
    }


    /** 주인이 바뀌었다. 탭 목록을 읽어 새 창을 붙인다. */
    @EventListener
    public void onGranted(BrowserTurnGranted event) {
        later(event.userId(), null);
    }


    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        later(event.userId(), null);
    }


    /** 닫을 탭을 다시 본다. 지킴이 풀렸고 아무도 넘겨받지 않았으면 닫는다. */
    @Scheduled(fixedDelayString = "${assistant.browser-turn.sweep-delay:15s}", initialDelayString = "${assistant.browser-turn.sweep-delay:15s}")
    public void sweep() {
        for (Long userId : workTabs.users()) {
            try {
                settle(userId, null);
            } catch (RuntimeException ex) {
                log.warn("browser work tabs sweep failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            }
        }
    }


    /**
     * 탭 목록과 연 탭을 한 번 읽어 새 창을 붙이고, 끝난 일이 있으면 그 일의 탭을 닫을 탭으로 옮긴 뒤, 사람 차지가 아니면 닫을 탭을 닫는다.
     *
     * @param ended 끝난 일의 열쇠. 없으면 {@code null}
     */
    void settle(Long userId, String ended) {
        Optional<RunningBrowser> running;
        boolean human;
        // 탭 목록을 읽지 못해도 끝난 일의 소유는 지운다. 남기면 그 탭이 다른 일에서 계속 숨는다
        try {
            running = tabControl.running(userId);
            if (running.isEmpty()) {
                return;
            }
            human = owners.human(userId);
            learn(userId, running.get(), human);
        } finally {
            if (ended != null) {
                workTabs.ended(userId, ended);
            }
        }
        if (human) {
            return;
        }
        Instant now = clock.instant();
        for (String tab : workTabs.closing(userId)) {
            String slot = userId + ":" + tab;
            if (guarded(userId, running.get(), tab)) {
                guardedAt.put(slot, now);
                continue;
            }
            // 카드나 승인이 지키던 탭은 지킴이 풀린 뒤 resume-hold 동안 남겨 이어 가는 일이 넘겨받게 한다(설계 「이어 가는 일의 탭」)
            Instant lastGuarded = guardedAt.get(slot);
            if (lastGuarded != null && lastGuarded.plus(properties.current().resumeHold()).isAfter(now) || !workTabs.closed(userId, tab)) {
                continue;
            }
            guardedAt.remove(slot);
            try {
                targets.close(running.get().cdp(), tab);
            } catch (RuntimeException ex) {
                log.warn("browser work tab close failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            }
        }
    }


    private void learn(Long userId, RunningBrowser running, boolean human) {
        List<CdpTarget> pages = targets.list(running.cdp());
        Set<String> ids = pages.stream().map(CdpTarget::id).collect(Collectors.toSet());
        Map<String, String> openers;
        try {
            openers = connector.openers(running.cdp());
        } catch (RuntimeException ex) {
            openers = Map.of();
        }
        workTabs.learn(userId, running.browser().startedAt(), ids, openers, human);
    }


    private void later(Long userId, String ended) {
        try {
            backgroundTasks.start("browser-work-tabs", () -> {
                try {
                    settle(userId, ended);
                } catch (RuntimeException ex) {
                    log.warn("browser work tabs settle failed userId={} kind={}", userId, ex.getClass().getSimpleName());
                }
            });
        } catch (RuntimeException | Error ex) {
            log.warn("browser work tabs thread failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            if (ended != null) {
                workTabs.ended(userId, ended);
            }
        }
    }


    /** 지킬 탭인가. 열린 넘기기, 살아 있는 기다림, 탭을 가리키는 기다리는 승인 줄, 로그인 탭이다. 판정하지 못하면 지킨다. */
    private boolean guarded(Long userId, RunningBrowser running, String tab) {
        if (loginHold.guarded(userId).contains(tab)) {
            return true;
        }
        try {
            return running.browser().startedAt() == null || keptTabs.kept(userId, tab, running.browser().startedAt());
        } catch (RuntimeException ex) {
            log.warn("browser work tab kept check failed kind={}", ex.getClass().getSimpleName());
            return true;
        }
    }


    /** 그 탭에서 주소를 바꾼다. 탭이 없어졌거나 실패하면 거짓이고 새 탭을 연다. */
    private boolean navigate(RunningBrowser running, String tab, String url) {
        if (targets.list(running.cdp()).stream().noneMatch(page -> page.id().equals(tab))) {
            return false;
        }
        // 새 탭 열기와 같이 쓰는 동안 사용 중으로 세어 유휴 끄기가 그 사이 브라우저를 끄지 않게 한다
        try (BrowserUsageHandle ignored = usage.open(running.browser().id()); CdpConnection connection = connector.connect(running.cdp(), tab, event -> {
        }, () -> {
        })) {
            connection.send("Page.navigate", Map.of("url", url)).join();
            targets.activate(running.cdp(), tab);
            return true;
        } catch (RuntimeException ex) {
            log.warn("browser work tab navigate failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }
}
