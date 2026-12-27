package com.bifos.assistant.browser.service.application.service;

import com.bifos.assistant.browser.domain.BrowserEvaluationLink;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.service.application.BrowserServiceClient;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import java.time.Duration;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 평가용 주문의 동작을 서명한 서비스 요청으로 옮긴다. */
@Component
@RequiredArgsConstructor
public class BrowserServiceEvaluations implements BrowserEvaluationLink {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 모의 사이트가 받지 않는 조작에 브라우저 서비스가 답하는 실패 code 다. */
    private static final String REFUSED = "blocked_site";

    private final BrowserServiceClient client;


    @Override
    public JsonNode open(BrowserRef browser, Map<String, ?> request, Duration deadline) {
        return call(ServiceOperation.EVALUATION_OPEN, browser, request, deadline);
    }


    @Override
    public JsonNode tool(BrowserRef browser, Map<String, ?> request, Duration deadline) {
        return call(ServiceOperation.EVALUATION_TOOL, browser, request, deadline);
    }


    @Override
    public JsonNode close(BrowserRef browser, Map<String, ?> request, Duration deadline) {
        return call(ServiceOperation.EVALUATION_CLOSE, browser, request, deadline);
    }


    private JsonNode call(ServiceOperation operation, BrowserRef browser, Map<String, ?> request, Duration deadline) {
        ServiceReply reply = client.call(operation, browser, deadline, false, BrowserScreenLink.SYSTEM, JSON.writeValueAsBytes(request));
        if (reply instanceof ServiceReply.Ok ok && ok.result().isObject()) {
            return ok.result();
        }
        if (reply instanceof ServiceReply.Failed failed && REFUSED.equals(failed.code())) {
            throw new Refused();
        }
        throw new IllegalStateException("격리 세션을 확인할 수 없습니다.");
    }
}
