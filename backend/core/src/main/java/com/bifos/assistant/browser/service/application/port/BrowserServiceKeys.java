package com.bifos.assistant.browser.service.application.port;

import com.bifos.assistant.browser.domain.BrowserRef;

/** 브라우저마다의 서비스 열쇠를 만든다. 보관하지 않고 부를 때마다 다시 만든다. */
public interface BrowserServiceKeys {

    byte[] key(BrowserRef browser);
}
