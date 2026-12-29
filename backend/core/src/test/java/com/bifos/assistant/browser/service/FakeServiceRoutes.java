package com.bifos.assistant.browser.service;

import com.bifos.assistant.browser.service.application.BrowserServiceSecret;
import com.bifos.assistant.browser.service.application.dto.ServiceRoute;
import com.bifos.assistant.browser.service.application.port.BrowserServiceRoutes;
import java.net.URI;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 어느 브라우저를 물어도 지어낸 같은 주소와 그 브라우저의 열쇠를 주는 길이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FakeServiceRoutes {

    public static BrowserServiceRoutes of(BrowserServiceSecret secret) {
        return browser -> Optional.of(new ServiceRoute(URI.create("http://browser-host:9002"), URI.create("ws://browser-host:9002"), secret.key(browser)));
    }
}
