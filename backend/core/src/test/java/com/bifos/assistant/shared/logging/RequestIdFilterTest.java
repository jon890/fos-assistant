package com.bifos.assistant.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    @Test
    @DisplayName("요청을 처리하는 동안만 추적 번호를 로그 맥락에 둔다")
    void putsRequestIdOnlyWhileHandling() throws Exception {
        var seen = new AtomicReference<String>();
        var request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "client-made");

        new RequestIdFilter().doFilter(request, new MockHttpServletResponse(),
            (req, res) -> seen.set(MDC.get(RequestIdFilter.MDC_KEY)));

        assertThat(seen.get()).isNotBlank().isNotEqualTo("client-made");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }
}
