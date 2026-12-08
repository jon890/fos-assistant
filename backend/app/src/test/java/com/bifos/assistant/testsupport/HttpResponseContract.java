package com.bifos.assistant.testsupport;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.HandlerMapping;

/** 실제 HTTP 로 부르는 통합 테스트의 응답도 MockMvc 와 같은 계약 검사에 넣는다. 고른 영역의 경로만 본다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class HttpResponseContract {

    public static HttpResponse<String> check(HttpResponse<String> response, String tag, Predicate<String> inArea) throws Exception {
        return check(response, tag, inArea, uri -> null);
    }


    /**
     * 여러 조각을 받는 경로({@code {*path}})는 실제 주소만으로 계약 연산을 찾지 못한다. {@code pattern} 이 그 주소의 Spring 경로 틀을 돌려주면 MockMvc 처럼
     * 요청에 붙여 계약 검사가 틀로 연산을 찾게 한다.
     */
    public static HttpResponse<String> check(
        HttpResponse<String> response, String tag, Predicate<String> inArea, Function<String, String> pattern) throws Exception {
        match(response, response.body().getBytes(StandardCharsets.UTF_8), tag, inArea, pattern);
        return response;
    }


    /** 파일 내려받기처럼 본문을 바이트로 받는 테스트의 응답이다. */
    public static HttpResponse<byte[]> checkBytes(
        HttpResponse<byte[]> response, String tag, Predicate<String> inArea, Function<String, String> pattern) throws Exception {
        match(response, response.body(), tag, inArea, pattern);
        return response;
    }


    private static void match(
        HttpResponse<?> response, byte[] body, String tag, Predicate<String> inArea, Function<String, String> pattern) throws Exception {
        var request = response.request();
        String uri = request.uri().getRawPath();
        if (!inArea.test(uri)) {
            return;
        }

        var servletResponse = new MockHttpServletResponse();
        servletResponse.setStatus(response.statusCode());
        response.headers().map().forEach((name, values) -> values.forEach(value -> servletResponse.addHeader(name, value)));
        servletResponse.getOutputStream().write(body);
        var result = mock(MvcResult.class);
        var servletRequest = new MockHttpServletRequest(request.method(), uri);
        String template = pattern.apply(uri);
        if (template != null) {
            servletRequest.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, template);
        }
        when(result.getRequest()).thenReturn(servletRequest);
        when(result.getResponse()).thenReturn(servletResponse);
        matchesContract(tag).match(result);
    }
}
