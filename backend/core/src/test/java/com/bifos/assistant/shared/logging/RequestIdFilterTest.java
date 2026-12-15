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


    @Test
    @DisplayName("요청 처리 중 다른 곳이 넣은 로그 칸은 요청이 끝나면 지우고 요청 전 칸은 남긴다")
    void restoresContextAfterHandling() throws Exception {
        MDC.clear();
        MDC.put("outer", "keep");
        try {
            new RequestIdFilter().doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(),
                (req, res) -> MDC.put("execution_id", "10"));

            assertThat(MDC.get("execution_id")).isNull();
            assertThat(MDC.get("outer")).isEqualTo("keep");
        } finally {
            MDC.clear();
        }
    }
}
