package com.bifos.assistant.browser.service.application.port;

import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.application.dto.ServiceResponse;
import java.util.Optional;

/** 서명한 요청을 서비스에 보낸다. 서명과 다시 보내기는 부르는 쪽이 한다. */
public interface BrowserServiceTransport {

    /** 응답이다. 연결하지 못했거나 시간 안에 답이 없으면 비어 있다. */
    Optional<ServiceResponse> send(ServiceRequest request);
}
