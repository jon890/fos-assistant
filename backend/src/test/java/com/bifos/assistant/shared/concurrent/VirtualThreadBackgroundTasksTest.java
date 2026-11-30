package com.bifos.assistant.shared.concurrent;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.testsupport.CapturedLogs;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class VirtualThreadBackgroundTasksTest {

    private final VirtualThreadBackgroundTasks tasks = new VirtualThreadBackgroundTasks();


    @AfterEach
    void tearDown() {
        MDC.clear();
    }


    @Test
    @DisplayName("띄운 작업은 맡긴 스레드의 로그 맥락을 이어받는다")
    void taskInheritsCallerLogContext() throws Exception {
        MDC.put("request_id", "req-1");
        var seen = new AtomicReference<String>();

        tasks.start("mdc-check", () -> seen.set(MDC.get("request_id"))).join();

        assertThat(seen.get()).isEqualTo("req-1");
    }


    @Test
    @DisplayName("만들기만 한 작업도 만든 때의 로그 맥락을 시작한 뒤에 쓴다")
    void unstartedTaskUsesContextCapturedWhenCreated() throws Exception {
        MDC.put("request_id", "req-2");
        var seen = new AtomicReference<String>();
        Thread thread = tasks.unstarted("mdc-later", () -> seen.set(MDC.get("request_id")));
        MDC.clear();

        thread.start();
        thread.join();

        assertThat(seen.get()).isEqualTo("req-2");
    }


    @Test
    @DisplayName("작업이 밖으로 던진 예외는 스레드 이름과 맡긴 쪽의 로그 맥락과 함께 ERROR 로 남는다")
    void uncaughtFailureIsLoggedAsErrorWithThreadNameAndCallerContext() throws Exception {
        MDC.put("request_id", "req-3");
        try (var logs = CapturedLogs.of(VirtualThreadBackgroundTasks.class)) {
            tasks.start("event-watch", () -> {
                throw new IllegalStateException("boom");
            }).join();

            assertThat(logs.events())
                .anySatisfy(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                    assertThat(event.getFormattedMessage()).contains("thread=event-watch");
                    assertThat(event.getThrowableProxy().getClassName())
                        .isEqualTo(IllegalStateException.class.getName());
                    assertThat(event.getMDCPropertyMap()).containsEntry("request_id", "req-3");
                });
        }
    }
}
