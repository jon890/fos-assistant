package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PluginTab;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.UserBrowser;
import java.net.URI;
import java.util.function.BooleanSupplier;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 지금 화면을 답한다. 비서 도구의 지금 화면은 컨테이너 안의 브라우저 서비스가 고르고(docs/features/browser/browser-service/design.md 의 「2단계 읽는
 * 동작」), 여기서는 서비스에 묻기만 한다. 창을 맞추고 죽은 창을 치우고 임시 탭을 여는 일도 서비스 동작이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserCurrentScreen {

    private final BrowserScreenLink service;
    private final Map<Long, Map<String, Plugin>> browsers = new ConcurrentHashMap<>();


    /**
     * 비서 도구가 조작할 지금 화면이다. 살아 있는 창이 없으면 빈 값이다. 창을 열거나 닫지 않는다.
     *
     * @throws IllegalStateException 서비스에 닿지 못했거나 서비스가 거절했다
     */
    Optional<CdpTarget> forTool(RunningBrowser running) {
        return switch (service.tabs(target(running), pluginTabs(running.browser().id()))) {
            case BrowserScreenLink.Done<BrowserScreenLink.Tabs> done -> done.value().tabs().stream()
                .filter(tab -> tab.id().equals(done.value().currentTabId()))
                .findFirst()
                .map(tab -> new CdpTarget(tab.id(), "", tab.url()));
            case BrowserScreenLink.Refused<BrowserScreenLink.Tabs> refused -> throw new IllegalStateException("browser service refused code=" + refused.code());
            case BrowserScreenLink.Unreachable<BrowserScreenLink.Tabs> unreachable -> throw new IllegalStateException("browser service unreachable");
        };
    }


    /** Control Plane 이 아는 중계 탭과 그 탭이 지금 살아 있는지다. 서비스가 플러그인 창을 지금 화면 후보에서 빼거나 넣는 데 쓴다. */
    List<PluginTab> pluginTabs(Long browserId) {
        Map<String, Plugin> plugins = browsers.getOrDefault(browserId, Map.of());
        // 판정은 잠금 밖에서 한다. 넘기기 카드 조회가 데이터베이스를 읽는다
        return plugins.entrySet().stream()
            .map(entry -> new PluginTab(entry.getKey(), entry.getValue().active().getAsBoolean(), entry.getValue().guarded().getAsBoolean()))
            .toList();
    }


    private static Target target(RunningBrowser running) {
        return new Target(running.browser().containerId(), running.cdp());
    }


    /**
     * 중계가 만든 창이다. 중계의 연결이 쥐었거나({@code active}) 넘기기 카드가 지키는({@code guarded}) 동안만 화면 후보로 둔다.
     */
    void pluginWindow(Long browserId, String target, BooleanSupplier active, BooleanSupplier guarded) {
        browsers.computeIfAbsent(browserId, unused -> new ConcurrentHashMap<>()).put(target, new Plugin(active, guarded));
    }


    /** 인계 전에 지금 화면을 남기거나 오래된 딸린 창부터 설정 상한에 맞춘다. 서비스가 닫는다. 실패는 종류만 남기고 던지지 않는다. */
    public void trim(UserBrowser browser, URI cdp, int maxAttached, Set<String> guarded, boolean finishing) {
        try {
            var reply = service.trim(new Target(browser.containerId(), cdp), pluginTabs(browser.id()), maxAttached, guarded, finishing);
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


    /**
     * 로그인 끝 확인이 쓸 임시 탭을 연다. 서비스가 이 탭을 지금 화면으로 세지 않는다. 닫는 것은 부른 쪽이다.
     *
     * @throws IllegalStateException 서비스가 탭을 열지 못했다
     */
    public String openTemporary(RunningBrowser running) {
        if (service.openTemporary(target(running)) instanceof BrowserScreenLink.Done<String> done) {
            return done.value();
        }
        throw new IllegalStateException("browser temporary tab failed");
    }


    /** 브라우저가 종료되면 그 프로세스의 창 번호를 모두 잊는다. */
    public void forget(Long browserId) {
        browsers.remove(browserId);
    }


    private record Plugin(BooleanSupplier active, BooleanSupplier guarded) {
    }
}
