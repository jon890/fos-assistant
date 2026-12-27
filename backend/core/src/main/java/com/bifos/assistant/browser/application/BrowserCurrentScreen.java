package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.UserBrowser;
import java.net.URI;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 지금 화면을 답한다. 비서 도구의 지금 화면은 컨테이너 안의 브라우저 서비스가 고르고(docs/features/browser/browser-service/design.md 의 「2단계 읽는
 * 동작」), 여기서는 서비스에 묻기만 한다. 창을 맞추고 죽은 창을 치우는 일도 서비스 동작이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserCurrentScreen {

    private final BrowserScreenLink service;


    /**
     * 비서 도구가 조작할 지금 화면이다. 살아 있는 창이 없으면 빈 값이다. 창을 열거나 닫지 않는다.
     *
     * @throws IllegalStateException 서비스에 닿지 못했거나 서비스가 거절했다
     */
    Optional<BrowserWindow> forTool(RunningBrowser running) {
        return switch (service.tabs(target(running))) {
            case BrowserScreenLink.Done<BrowserScreenLink.Tabs> done -> done.value().tabs().stream()
                .filter(tab -> tab.id().equals(done.value().currentTabId()))
                .findFirst()
                .map(tab -> new BrowserWindow(tab.id(), "", tab.url()));
            case BrowserScreenLink.Refused<BrowserScreenLink.Tabs> refused -> throw new IllegalStateException("browser service refused code=" + refused.code());
            case BrowserScreenLink.Unreachable<BrowserScreenLink.Tabs> unreachable -> throw new IllegalStateException("browser service unreachable");
        };
    }


    private static Target target(RunningBrowser running) {
        return new Target(running.browser().containerId(), running.cdp());
    }


    /** 인계 전에 지금 화면을 남기거나 오래된 딸린 창부터 설정 상한에 맞춘다. 서비스가 닫는다. 실패는 종류만 남기고 던지지 않는다. */
    public void trim(UserBrowser browser, URI cdp, int maxAttached, Set<String> guarded, boolean finishing) {
        try {
            var reply = service.trim(new Target(browser.containerId(), cdp), maxAttached, guarded, finishing);
            if (!(reply instanceof BrowserScreenLink.Done<Void>)) {
                log.warn("browser window trim failed code={}", reply instanceof BrowserScreenLink.Refused<Void> refused ? refused.code() : "unreachable");
            }
        } catch (RuntimeException ex) {
            log.warn("browser window trim failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 렌더러가 죽은 창만 정리한다. 마지막 창이면 서비스가 빈 화면을 먼저 연다. */
    void crashed(RunningBrowser running, String failedId) {
        var reply = service.recover(target(running), failedId);
        if (!(reply instanceof BrowserScreenLink.Done<Void>)) {
            log.warn("browser crashed window cleanup failed code={}", reply instanceof BrowserScreenLink.Refused<Void> refused ? refused.code() : "unreachable");
        }
    }
}
