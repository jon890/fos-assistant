package com.bifos.assistant.chat.turn.presentation;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.client.ResourceAccessException;

class ChatEventStreamsTest {

    private final Logger logger = (Logger)LoggerFactory.getLogger(ChatEventStreams.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final ChatEventStreams streams = new ChatEventStreams(Duration.ofSeconds(20));


    @BeforeEach
    void setUp() {
        logs.list = new CopyOnWriteArrayList<>();
        logs.start();
        logger.addAppender(logs);
    }


    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        logs.stop();
    }


    @Test
    @DisplayName("스트림 안의 4xx API 거절은 코드와 문구를 스택 트레이스 없이 info 로그로 남긴다")
    void logsClientApiExceptionAsInfo() throws InterruptedException {
        streams.open(events -> {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the selected model is unavailable for this agent");
        });

        awaitLog(Level.INFO, "chat stream api error code=VALIDATION_FAILED "
            + "message=the selected model is unavailable for this agent");

        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.INFO)
            .singleElement().satisfies(event -> assertThat(event.getThrowableProxy()).isNull());
        assertThat(logs.list).noneMatch(event -> event.getLevel().isGreaterOrEqual(Level.WARN));
    }


    @Test
    @DisplayName("스트림 안의 5xx API 실패는 원인 사슬을 붙여 error 로그로 남기고 요청의 로그 맥락을 잇는다")
    void logsServerApiExceptionAsErrorWithCauseAndCallerContext() throws InterruptedException {
        MDC.put("request_id", "req-chat");
        try {
            streams.open(events -> {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "hermes is not reachable",
                    new ResourceAccessException("I/O error secret=abc", new SocketTimeoutException("timed out")));
            });
        } finally {
            MDC.clear();
        }

        String expected = "chat stream api error code=HERMES_UNAVAILABLE message=hermes is not reachable "
            + "cause=ApiException(HERMES_UNAVAILABLE) <- ResourceAccessException <- SocketTimeoutException at ";
        awaitLogStartingWith(Level.ERROR, expected);

        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.ERROR).singleElement()
            .satisfies(event -> {
                assertThat(event.getFormattedMessage()).doesNotContain("secret=abc");
                assertThat(event.getMDCPropertyMap()).containsEntry("request_id", "req-chat");
            });
    }


    @Test
    @DisplayName("스트림 안의 일반 예외는 기존 error 로그만 남기고 API 오류 로그는 남기지 않는다")
    void logsUnexpectedExceptionAsError() throws InterruptedException {
        streams.open(events -> {
            throw new IllegalStateException("unexpected failure");
        });

        awaitLog(Level.ERROR, "chat stream failed");

        assertThat(logs.list).noneMatch(event -> event.getFormattedMessage().startsWith("chat stream api error"));
    }


    private void awaitLogStartingWith(Level level, String prefix) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (System.nanoTime() < deadline) {
            if (logs.list.stream().anyMatch(event -> event.getLevel() == level
                && event.getFormattedMessage().startsWith(prefix))) {
                return;
            }
            Thread.sleep(20);
        }
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(level);
            assertThat(event.getFormattedMessage()).startsWith(prefix);
        });
    }


    private void awaitLog(Level level, String message) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (System.nanoTime() < deadline) {
            if (logs.list.stream().anyMatch(event -> event.getLevel() == level
                && event.getFormattedMessage().equals(message))) {
                return;
            }
            Thread.sleep(20);
        }
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(level);
            assertThat(event.getFormattedMessage()).isEqualTo(message);
        });
    }
}
