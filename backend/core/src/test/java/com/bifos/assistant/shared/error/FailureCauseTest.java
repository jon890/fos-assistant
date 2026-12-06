package com.bifos.assistant.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

class FailureCauseTest {

    private static final String SECRET = "Bearer secret-token-in-body";


    @Test
    @DisplayName("오류 코드와 HTTP 상태와 사슬의 클래스를 잇고 메시지와 응답 본문은 넣지 않는다")
    void joinsCodeStatusAndClassesWithoutMessagesOrBody() {
        var upstream = HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "Bad Gateway", new HttpHeaders(),
            SECRET.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        var failure = new ApiException(ErrorCode.HERMES_UNAVAILABLE, "hermes " + SECRET, upstream);

        String summary = FailureCause.summarize(failure);

        assertThat(summary)
            .startsWith("ApiException(HERMES_UNAVAILABLE) <- HttpServerErrorException$BadGateway(status=502)")
            .doesNotContain("secret-token");
    }


    @Test
    @DisplayName("가장 안쪽 원인의 스택에서 처음 만나는 앱 프레임을 파일과 줄로 붙인다")
    void appendsFirstAppFrameOfInnermostCause() {
        var root = timeoutHere();
        var failure = new ApiException(ErrorCode.HERMES_UNAVAILABLE, "hermes timed out",
            new ResourceAccessException("I/O error " + SECRET, root));

        String summary = FailureCause.summarize(failure);

        assertThat(summary)
            .startsWith("ApiException(HERMES_UNAVAILABLE) <- ResourceAccessException <- SocketTimeoutException at ")
            .contains("FailureCauseTest.timeoutHere(FailureCauseTest.java:")
            .doesNotContain("secret-token");
    }


    @Test
    @DisplayName("원인이 스스로를 가리켜도 한 번만 적고 끝난다")
    void stopsOnCyclicCause() {
        var outer = new IllegalStateException("outer");
        var inner = new IOException("inner", outer);
        outer.initCause(inner);

        assertThat(FailureCause.summarize(outer)).startsWith("IllegalStateException <- IOException at ");
    }


    @Test
    @DisplayName("예외가 없으면 none 이다")
    void nullIsNone() {
        assertThat(FailureCause.summarize(null)).isEqualTo("none");
    }


    private static SocketTimeoutException timeoutHere() {
        return new SocketTimeoutException("connect timed out");
    }
}
