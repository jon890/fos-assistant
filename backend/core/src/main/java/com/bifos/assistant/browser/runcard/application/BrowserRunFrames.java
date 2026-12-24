package com.bifos.assistant.browser.runcard.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;

import com.bifos.assistant.browser.runcard.application.dto.RunCard;
import com.bifos.assistant.browser.runcard.application.dto.RunTab;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 브라우저 카드가 보일 탭과 그 탭의 작은 그림이다(docs/features/connectors/chat-service-connection/design.md 의 「PR5 브라우저 카드」, 설계 DECISION4).
 *
 * <p>서비스가 화면 사진과 같은 비밀 칸 검사를 한다. 그림은 저장하지 않고 로그에 남기지 않는다. 꺼진 브라우저는 켜지
 * 않는다. 대화와 실행의 주인 확인은 부르는 쪽이 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserRunFrames {

    private final Set<Long> capturing = ConcurrentHashMap.newKeySet();

    private final BrowserRunTabs runTabs;
    private final BrowserTabControl tabs;
    private final BrowserWindowLink targets;
    private final BrowserUsage usage;


    /** 그 루트 실행이 그 사용자의 브라우저에서 그 탭을 다뤘다. 브라우저가 꺼져 있으면 적지 않는다. 적지 못해도 부른 도구는 그대로 끝나게 던지지 않는다. */
    public void record(BrowserKey browserKey, Long rootExecutionId, String tabId, String site) {
        try {
            tabs.running(browserKey).ifPresent(browser -> runTabs.record(rootExecutionId, browserKey, browser.browser().id(), tabId, site));
        } catch (RuntimeException ex) {
            log.debug("browser run tab record failed rootExecutionId={} kind={}", rootExecutionId, ex.getClass().getSimpleName());
        }
    }


    /** 카드가 보일 화면이다. 적힌 것이 없으면 비어 있다. {@code live} 는 그 브라우저가 켜져 있는가다. */
    public Optional<RunCard> card(Long userId, Long rootExecutionId) {
        Optional<RunTab> tab = find(userId, rootExecutionId);
        if (tab.isEmpty()) {
            return Optional.empty();
        }
        Optional<RunningBrowser> running = tabs.running(tab.get().browserKey());
        boolean live = running.isPresent() && running.get().browser().id().equals(tab.get().browserId());
        return Optional.of(new RunCard(tab.get().site(), live, live && changed(running.get(), tab.get())));
    }


    /**
     * 그 실행이 화면을 마지막으로 적은 뒤 화면이 다른 일에 넘어갔거나 브라우저가 다시 켜졌는가(browser-single-screen 설계 DECISION12). 같은 일의 승인한
     * 실행과 이어 가는 turn 은 넘어간 때를 적지 않으므로 바뀐 것으로 보지 않는다.
     */
    private static boolean changed(RunningBrowser running, RunTab tab) {
        Instant since = running.browser().screenSince();
        return since != null && since.isAfter(tab.at());
    }


    /** 그 탭의 보이는 영역을 JPEG 로 찍는다. 항목이 없거나 브라우저가 꺼졌거나 그 탭이 없거나 화면이 다른 일에 넘어갔으면 비어 있다. */
    public Optional<byte[]> frame(Long userId, Long rootExecutionId) {
        Optional<RunTab> tab = find(userId, rootExecutionId);
        Optional<RunningBrowser> running = tab.flatMap(seen -> tabs.running(seen.browserKey()));
        // 화면이 다른 일에 넘어간 뒤에는 찍지 않는다. 다른 일의 화면이 앞 답의 카드에 보이지 않게 한다
        if (tab.isEmpty() || running.isEmpty() || !running.get().browser().id().equals(tab.get().browserId())
            || changed(running.get(), tab.get())) {
            return Optional.empty();
        }
        Long browserId = tab.get().browserId();
        if (!capturing.add(browserId)) {
            return Optional.empty();
        }
        try (BrowserUsageHandle ignored = usage.open(browserId)) {
            byte[] image = targets.frame(running.get().target(), tab.get().tabId());
            return tabs.running(tab.get().browserKey()).filter(now -> browserId.equals(now.browser().id()) && !changed(now, tab.get()))
                .map(now -> image);
        } catch (IllegalStateException | IllegalArgumentException ex) {
            log.debug("browser run frame failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        } finally {
            capturing.remove(browserId);
        }
    }


    /** 그 사용자의 그 루트 실행이 마지막으로 다룬 탭이다. 그 탭을 다룬 일의 브라우저를 함께 갖고 있다. */
    private Optional<RunTab> find(Long userId, Long rootExecutionId) {
        return runTabs.find(rootExecutionId).filter(tab -> tab.browserKey().userId().equals(userId));
    }
}
