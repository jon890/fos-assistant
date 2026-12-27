package com.bifos.assistant.browser.login.infra;

import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.domain.LoginSites;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 지울 도메인만 보낸다. 쿠키 목록과 값은 브라우저 안에 남는다. */
@Component
@RequiredArgsConstructor
public class BrowserSiteCookies {
    private final BrowserLoginLink service;
    private final BrowserRuntime runtime;


    public void clearRunning(UserBrowser browser, String site) {
        if (browser.browserRef() == null || !runtime.locate(browser.browserRef())) {
            throw new IllegalStateException("running browser has no route");
        }
        clear(new Target(browser.browserRef()), site);
    }


    public void clear(Target target, String site) {
        service.clearCookies(target, LoginSites.cookieDomains(site));
    }
}
