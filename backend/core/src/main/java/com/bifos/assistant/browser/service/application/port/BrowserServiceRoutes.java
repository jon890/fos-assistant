package com.bifos.assistant.browser.service.application.port;

import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserHost;
import com.bifos.assistant.browser.service.application.dto.ServiceRoute;
import java.util.Optional;

/** 번호가 가리키는 우리 서비스의 자리다. 화면 구현과 브라우저를 갖고 있는 곳의 구현만 본다. */
public interface BrowserServiceRoutes {

    /** 마지막 {@link BrowserHost#locate} 가 찾아 둔 길이다. 곳에 새로 묻지 않는다. 찾아 둔 길이 없으면 비어 있다. */
    Optional<ServiceRoute> route(BrowserRef browser);
}
