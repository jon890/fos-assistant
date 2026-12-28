package com.bifos.assistant.browser.infra.repository;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.UserBrowser;
import java.util.Optional;

/** 일의 열쇠로 브라우저를 찾는다. */
public interface UserBrowserLookup {

    /** 그 일이 쓰는 자리의 브라우저다. 여러 자리를 쓸 수 있고 아직 자리가 없으면 비어 있다. */
    Optional<UserBrowser> find(BrowserKey browserKey);
}
