package com.bifos.assistant.browser.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpTimeoutException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ScreenFailureTest {

    @Test
    @DisplayName("감싼 예외의 원인 사슬에서 CDP 실패를 찾아 종류와 명령 이름만 로그 한 줄로 쓴다")
    void describesWrappedFailure() {
        RuntimeException wrapped = new IllegalStateException("page read failed",
            new CompletionException(new ScreenFailure(ScreenFailure.Kind.TIMEOUT, "Runtime.evaluate", null, new TimeoutException())));

        assertThat(ScreenFailure.describe(wrapped)).isEqualTo("cdp=timeout method=Runtime.evaluate cause=TimeoutException");
        assertThat(ScreenFailure.crashed(wrapped)).isFalse();
    }


    @Test
    @DisplayName("렌더러가 죽은 실패는 crashed 로 알아보고, 메시지에는 종류와 명령 이름만 있다")
    void recognizesCrash() {
        ScreenFailure crash = new ScreenFailure(ScreenFailure.Kind.CRASHED, "Inspector.enable");

        assertThat(ScreenFailure.crashed(new IllegalStateException("page click failed", new CompletionException(crash)))).isTrue();
        assertThat(crash.getMessage()).isEqualTo("cdp crashed Inspector.enable");
        assertThat(ScreenFailure.describe(crash)).isEqualTo("cdp=crashed method=Inspector.enable");
    }


    @Test
    @DisplayName("CDP 실패가 없으면 사슬 맨 아래 예외의 이름만 쓰고 메시지는 넣지 않는다")
    void describesOtherFailure() {
        RuntimeException other = new IllegalStateException("cdp target list failed https://example.com/secret",
            new HttpTimeoutException("request timed out https://example.com/secret"));

        assertThat(ScreenFailure.describe(other)).isEqualTo("cdp=none cause=HttpTimeoutException").doesNotContain("example.com");
        assertThat(ScreenFailure.describe(new IllegalStateException("x", new TimeoutException()))).isEqualTo("cdp=timeout");
    }
}
