package com.bifos.assistant.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.testsupport.CapturedLogs;
import java.net.SocketTimeoutException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.NoHandlerFoundException;

/** 전역 처리기가 오류마다 어느 수준으로 남기는지 본다. */
class GlobalExceptionHandlerLogTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();


    @Test
    @DisplayName("원인을 붙인 5xx 는 502 로 답하고 ERROR 로 원인 사슬과 앱 프레임을 남긴다")
    void serverErrorWithCauseIsErrorWithCauseSummary() {
        var failure = new ApiException(ErrorCode.HERMES_UNAVAILABLE, "hermes is not reachable",
            new ResourceAccessException("I/O error token=abc", new SocketTimeoutException("timed out")));

        try (var logs = CapturedLogs.of(GlobalExceptionHandler.class)) {
            var response = handler.handleApi(failure, new MockHttpServletRequest("GET", "/api/v1/sample"));

            assertThat(response.getStatusCode().value()).isEqualTo(502);
            assertThat(response.getBody().code()).isEqualTo("HERMES_UNAVAILABLE");
            assertThat(logs.messages(Level.ERROR)).singleElement()
                .satisfies(line -> assertThat(line)
                    .contains("code=HERMES_UNAVAILABLE",
                        "cause=ApiException(HERMES_UNAVAILABLE) <- ResourceAccessException <- SocketTimeoutException at ",
                        "GlobalExceptionHandlerLogTest.")
                    .doesNotContain("token=abc"));
            assertThat(logs.messages(Level.WARN)).isEmpty();
        }
    }


    @Test
    @DisplayName("4xx 는 그 상태로 답하고 INFO 로만 남기며, 어느 요청인지 맞은 경로 틀을 남기고 경로 안의 id 와 쿼리는 남기지 않는다")
    void clientErrorIsInfo() {
        var failure = new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "conversation not found");
        var request = new MockHttpServletRequest("GET", "/api/v1/sample/secret-id-1");
        request.setQueryString("token=hidden");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/sample/{id}");

        try (var logs = CapturedLogs.of(GlobalExceptionHandler.class)) {
            var response = handler.handleApi(failure, request);

            assertThat(response.getStatusCode().value()).isEqualTo(404);
            assertThat(logs.messages(Level.INFO)).singleElement()
                .satisfies(line -> assertThat(line).contains("code=CONVERSATION_NOT_FOUND").contains("path=/api/v1/sample/{id}").doesNotContain("hidden").doesNotContain("secret-id-1"));
            assertThat(logs.events()).noneMatch(event -> event.getLevel().isGreaterOrEqual(Level.WARN));
        }
    }


    @Test
    @DisplayName("없는 경로와 받지 않는 메서드는 404 와 405 로 답하고 DEBUG 로만 남긴다")
    void noRouteAndMethodNotAllowedAreDebug() {
        try (var logs = CapturedLogs.of(GlobalExceptionHandler.class)) {
            var noRoute = handler.handleNoRoute(new NoHandlerFoundException("GET", "/api/v1/gone", new HttpHeaders()));
            var notAllowed = handler.handleMethodNotSupported(
                new HttpRequestMethodNotSupportedException("HEAD", List.of("POST")));

            assertThat(noRoute.getStatusCode().value()).isEqualTo(404);
            assertThat(notAllowed.getStatusCode().value()).isEqualTo(405);
            assertThat(logs.messages(Level.DEBUG)).hasSize(2);
            assertThat(logs.events()).noneMatch(event -> event.getLevel().isGreaterOrEqual(Level.INFO));
        }
    }
}
