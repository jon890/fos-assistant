package com.bifos.assistant.usage.execution.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.usage.execution.application.dto.LiveRunRegistration;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 스트림을 읽는 실행에 막힌 도구 줄을 한 번 넣고, 스트림을 열기 전에 온 것은 맡아 두었다가 넘기는지 본다. */
class LiveRunEventsTest {
    private static final String TOOL = "mcp_naver_shopping_prepare_checkout";
    private static final Instant NOW = Instant.parse("2026-12-03T00:00:00Z");

    private final MovableClock clock = new MovableClock(NOW);
    private final LiveRunEvents live = new LiveRunEvents(clock);
    private final List<RunEvent> received = new ArrayList<>();


    @Test
    @DisplayName("막힌 호출은 받을 곳에 시작과 실패한 끝을 막힘 표시와 까닭 요약을 담아 넘긴다")
    void deliversStartedAndFailedCompletion() {
        live.open(11L, received::add);

        live.showBlocked(11L, "call-1", TOOL, "연결 상태가 맞지 않아 막았다", "key");

        assertThat(received).extracting(RunEvent::kind).containsExactly(RunEventKind.TOOL_STARTED, RunEventKind.TOOL_COMPLETED);
        assertThat(received).allSatisfy(event -> {
            assertThat(event.blocked()).isTrue();
            assertThat(event.toolName()).isEqualTo(TOOL);
            assertThat(event.toolCallId()).isEqualTo("call-1");
        });
        assertThat(received.get(0).failed()).isNull();
        assertThat(received.get(1).failed()).isTrue();
        assertThat(received.get(1).blockNote()).isEqualTo("연결 상태가 맞지 않아 막았다");
    }


    @Test
    @DisplayName("같은 호출의 판정이 다시 오면 줄은 한 번이고, 호출 번호를 다시 쓴 다른 호출은 따로 넣는다")
    void showsOncePerCallAndSeparatesReusedIds() {
        live.open(11L, received::add);

        live.showBlocked(11L, "call-1", TOOL, null, "session|tool|args-a");
        live.showBlocked(11L, "call-1", TOOL, null, "session|tool|args-a");
        live.showBlocked(11L, "call-1", TOOL, null, "session|tool|args-b");

        assertThat(received).hasSize(4);
    }


    @Test
    @DisplayName("스트림을 열기 전에 막힌 호출은 맡아 두었다가 받을 곳을 맡길 때 차례대로 넘긴다")
    void holdsCallsUntilStreamOpens() {
        live.showBlocked(11L, "call-1", TOOL, null, "a");
        live.showBlocked(11L, "call-2", TOOL, null, "b");
        live.showBlocked(12L, "call-9", TOOL, null, "c");

        live.open(11L, received::add);

        assertThat(received).extracting(RunEvent::toolCallId).containsExactly("call-1", "call-1", "call-2", "call-2");
        // 넘긴 것은 다시 넘기지 않는다.
        live.open(11L, received::add);
        assertThat(received).hasSize(4);
    }


    @Test
    @DisplayName("맡아 둔 시간이 지나도록 스트림을 열지 않은 실행의 막힌 호출은 버린다")
    void dropsHeldCallsAfterHold() {
        live.showBlocked(11L, "call-1", TOOL, null, "a");
        clock.now = NOW.plus(LiveRunEvents.HOLD);

        live.open(11L, received::add);

        assertThat(received).isEmpty();
    }


    @Test
    @DisplayName("받을 곳을 거둔 실행과 호출 번호가 없는 호출에는 바로 넣지 않는다")
    void skipsClosedExecutionAndMissingCallId() {
        LiveRunRegistration registration = live.open(11L, received::add);
        live.showBlocked(11L, "", TOOL, null, "a");
        registration.close();

        live.showBlocked(11L, "call-1", TOOL, null, "a");

        assertThat(received).isEmpty();
    }


    @Test
    @DisplayName("앞 스트림의 거두기가 늦게 와도 같은 실행에 새로 맡긴 곳은 남는다")
    void keepsNewerRegistration() {
        LiveRunRegistration older = live.open(11L, event -> {
        });
        live.open(11L, received::add);
        older.close();

        live.showBlocked(11L, "call-1", TOOL, null, "a");

        assertThat(received).hasSize(2);
    }


    @Test
    @DisplayName("받을 곳이 실패해도 예외를 던지지 않는다")
    void swallowsSinkFailure() {
        live.open(11L, event -> {
            throw new IllegalStateException("저장 실패");
        });

        live.showBlocked(11L, "call-1", TOOL, null, "a");

        assertThat(received).isEmpty();
    }


    /** 테스트가 시각을 옮기는 시계다. */
    private static final class MovableClock extends Clock {
        private Instant now;


        private MovableClock(Instant now) {
            this.now = now;
        }


        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }


        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }


        @Override
        public Instant instant() {
            return now;
        }
    }
}
