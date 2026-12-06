package com.bifos.assistant.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.web.SseShutdown;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 내려갈 때 열린 SSE 를 웹 서버의 정상 종료보다 먼저 끝내는지 본다(무중단 배포 스펙 REQ8). */
class SseShutdownTest {

    @Test
    @DisplayName("멈추면 등록한 SSE 를 모두 끝내고, 그 뒤에 등록한 것도 곧바로 끝낸다")
    void completesRegisteredEmittersOnStop() {
        SseShutdown shutdown = new SseShutdown();
        shutdown.start();
        List<Boolean> completed = new ArrayList<>();
        SseEmitter first = tracked(completed);
        SseEmitter second = tracked(completed);
        shutdown.register(first);
        shutdown.register(second);
        assertThat(completed).isEmpty();

        shutdown.stop();
        assertThat(shutdown.isRunning()).isFalse();
        assertThat(completed).hasSize(2);

        shutdown.register(tracked(completed));
        assertThat(completed).hasSize(3);
    }


    @Test
    @DisplayName("멈추는 단계가 웹 서버 정상 종료 단계보다 높아 먼저 멈춘다")
    void stopsBeforeWebServerGracefulShutdown() {
        assertThat(new SseShutdown().getPhase()).isGreaterThan(WebServerApplicationContext.GRACEFUL_SHUTDOWN_PHASE);
        assertThat(new SseShutdown().getPhase()).isLessThan(SmartLifecycle.DEFAULT_PHASE);
    }


    /** 끝나면 표시를 남기는 emitter. 응답에 붙지 않아 complete 는 끝났다는 표시만 바꾼다. */
    private static SseEmitter tracked(List<Boolean> completed) {
        return new SseEmitter(0L) {
            @Override
            public synchronized void complete() {
                completed.add(true);
                super.complete();
            }
        };
    }
}
