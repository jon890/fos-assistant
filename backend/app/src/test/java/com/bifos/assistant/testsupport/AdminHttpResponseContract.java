package com.bifos.assistant.testsupport;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;

/** 실제 HTTP 로 호출하는 기존 관리자 통합 테스트도 MockMvc 와 같은 응답 검사를 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AdminHttpResponseContract {

    public static HttpResponse<String> check(HttpResponse<String> response) throws Exception {
        var request = response.request();
        String uri = request.uri().getRawPath();
        if (!uri.startsWith("/api/v1/admin/")) {
            return response;
        }

        var servletResponse = new MockHttpServletResponse();
        servletResponse.setStatus(response.statusCode());
        response.headers().map().forEach((name, values) -> values.forEach(value -> servletResponse.addHeader(name, value)));
        servletResponse.getOutputStream().write(response.body().getBytes(StandardCharsets.UTF_8));
        var result = mock(MvcResult.class);
        when(result.getRequest()).thenReturn(new MockHttpServletRequest(request.method(), uri));
        when(result.getResponse()).thenReturn(servletResponse);
        matchesContract("admin").match(result);
        return response;
    }
}
