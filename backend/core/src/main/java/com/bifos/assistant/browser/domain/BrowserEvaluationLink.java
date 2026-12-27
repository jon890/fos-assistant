package com.bifos.assistant.browser.domain;

import java.time.Duration;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * 평가용 주문의 격리 세션을 다룬다. 일반 탭에는 닿지 않는다. 셋 모두 다시 보내지 않고, 거절됐거나 닿지 못했거나 응답을 확인하지 못하면
 * {@link IllegalStateException} 을 던진다. 그 가운데 모의 사이트가 받지 않는 조작은 {@link Refused} 다.
 */
public interface BrowserEvaluationLink {

    /** 모의 사이트가 받지 않는 조작이라 서비스가 서명한 거절로 답했다. 닿지 못한 장애와 나눈다. */
    final class Refused extends IllegalStateException {
        public Refused() {
            super("모의 사이트가 받지 않는 조작입니다.");
        }
    }


    /** 격리 세션을 연다. */
    JsonNode open(BrowserRef browser, Map<String, ?> request, Duration deadline);


    /** 연 세션에서 비서 도구 하나를 하거나 시나리오를 넘긴다. */
    JsonNode tool(BrowserRef browser, Map<String, ?> request, Duration deadline);


    /** 세션을 닫고 그동안의 주문 기록을 받는다. */
    JsonNode close(BrowserRef browser, Map<String, ?> request, Duration deadline);
}
