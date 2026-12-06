package com.bifos.assistant.deploy.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.shared.web.OpensRun;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

/**
 * 스트림 요청이 정상 끝, 오류, 시간 초과 어느 쪽으로 끝나도 입장권이 남지 않는지 본다(무중단 배포 설계 「경합」, rule-68). 남으면 배포가 늘
 * 기다리는 중이라 3분 뒤 접힌다.
 */
class OpensRunInterceptorTest {
    private final AtomicInteger held = new AtomicInteger();
    private final DeployIntake intake = mock(DeployIntake.class);
    private final OpensRunInterceptor interceptor = new OpensRunInterceptor(intake);
    private final MockHttpServletResponse response = new MockHttpServletResponse();


    @BeforeEach
    void setUp() {
        when(intake.admitRequest()).thenAnswer(invocation -> {
            held.incrementAndGet();
            return Optional.of(new Admission(held::decrementAndGet));
        });
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"complete", "error", "timeout"})
    @DisplayName("비동기 스트림이 어떻게 끝나도 입장권을 한 번만 닫는다")
    void closesStreamAdmissionOnEveryEnding(String ending) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/chat/messages/stream");
        request.setAsyncSupported(true);

        interceptor.preHandle(request, response, handler());
        assertThat(held).hasValue(1);
        MockAsyncContext async = (MockAsyncContext)request.startAsync();
        interceptor.afterConcurrentHandlingStarted(request, response, handler());
        // 비동기 처리가 남아 있는 동안 요청 스레드의 끝은 입장권을 닫지 않는다.
        interceptor.afterCompletion(request, response, handler(), null);
        assertThat(held).hasValue(1);

        AsyncEvent event = new AsyncEvent(async);
        for (AsyncListener listener : async.getListeners()) {
            end(listener, event, ending);
            end(listener, event, ending);
        }
        assertThat(held).hasValue(0);
    }


    @ParameterizedTest(name = "예외 {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("동기 요청은 예외로 끝나도 요청이 끝날 때 입장권을 닫는다")
    void closesAdmissionWhenRequestEnds(boolean failed) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/chat/messages");

        interceptor.preHandle(request, response, handler());
        interceptor.afterCompletion(request, response, handler(), failed ? new IllegalStateException("x") : null);

        assertThat(held).hasValue(0);
    }


    private static void end(AsyncListener listener, AsyncEvent event, String ending) throws IOException {
        switch (ending) {
            case "complete" -> listener.onComplete(event);
            case "error" -> listener.onError(event);
            default -> listener.onTimeout(event);
        }
    }


    private static HandlerMethod handler() throws NoSuchMethodException {
        return new HandlerMethod(new Target(), Target.class.getDeclaredMethod("open"));
    }


    static class Target {
        @OpensRun
        void open() {
        }
    }
}
