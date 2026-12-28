package com.bifos.assistant.browser.docker.infra;

import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.service.application.dto.ServiceRoute;
import com.bifos.assistant.browser.service.application.port.BrowserServiceKeys;
import com.bifos.assistant.browser.service.application.port.BrowserServiceRoutes;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@link DockerProxyBrowserRuntime} 이 찾은 컨테이너의 망 주소를 이 프로세스의 메모리에 보관한다
 * (docs/features/browser/browser-runtime/design.md 의 「길을 찾는 때와 보관하는 규칙」).
 *
 * <p>주소와 열쇠를 늘 같은 번호로 구한다. 그 주소를 새 컨테이너가 물려받았어도 열쇠가 달라 요청이 거절된다.
 */
@Component
@RequiredArgsConstructor
public class DockerServiceRoutes implements BrowserServiceRoutes {

    /** 설정의 기준 포트의 다음 포트가 Chromium 의 loopback CDP 이고 그 다음 포트가 서비스다. */
    private static final int PORT_OFFSET = 2;

    private final BrowserServiceKeys keys;
    private final Map<BrowserRef, String> hosts = new ConcurrentHashMap<>();


    @Override
    public Optional<ServiceRoute> route(BrowserRef browser) {
        return Optional.ofNullable(hosts.get(browser))
            .map(host -> new ServiceRoute(URI.create("http://" + host), URI.create("ws://" + host), keys.key(browser)));
    }


    /** 찾아 둔 길이 있는가. */
    boolean knows(BrowserRef browser) {
        return hosts.containsKey(browser);
    }


    /** 지금 길을 찾아 둔 번호들이다. */
    Set<BrowserRef> known() {
        return Set.copyOf(hosts.keySet());
    }


    void found(BrowserRef browser, String ip, int basePort) {
        hosts.put(browser, ip + ":" + (basePort + PORT_OFFSET));
    }


    void forget(BrowserRef browser) {
        hosts.remove(browser);
    }
}
