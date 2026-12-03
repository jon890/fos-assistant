package com.bifos.assistant.usage.execution.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.usage.execution.application.dto.LiveRunRegistration;
import com.bifos.assistant.usage.execution.application.dto.ToolTrace;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 스트림을 읽는 실행에만 막힌 도구 줄을 한 번 넣는지 본다. */
class LiveRunEventsTest {
    private static final String TOOL = "mcp_naver_shopping_prepare_checkout";

    private final ToolTraceWriter toolTraces = mock(ToolTraceWriter.class);
    private final LiveRunEvents live = new LiveRunEvents(toolTraces);
    private final List<RunEvent> received = new ArrayList<>();


    @Test
    @DisplayName("막힌 호출은 받을 곳에 시작과 실패한 끝을 막힘 표시로 넘기고 오류 종류와 요약을 도구 기록으로 맡긴다")
    void deliversStartedAndFailedCompletion() {
        live.open(11L, received::add);

        live.showBlocked(11L, "call-1", TOOL, "연결 상태가 맞지 않아 막았다");

        assertThat(received).extracting(RunEvent::kind).containsExactly(RunEventKind.TOOL_STARTED, RunEventKind.TOOL_COMPLETED);
        assertThat(received).allSatisfy(event -> {
            assertThat(event.blocked()).isTrue();
            assertThat(event.toolName()).isEqualTo(TOOL);
            assertThat(event.toolCallId()).isEqualTo("call-1");
        });
        assertThat(received.get(0).failed()).isNull();
        assertThat(received.get(1).failed()).isTrue();
        verify(toolTraces).receive(11L, "call-1",
            new ToolTrace(TOOL, null, ExecutionEvent.BLOCKED_ERROR_TYPE, "연결 상태가 맞지 않아 막았다"));
    }


    @Test
    @DisplayName("같은 호출의 판정이 다시 와도 줄은 한 번만 넣는다")
    void showsOncePerCall() {
        live.open(11L, received::add);

        live.showBlocked(11L, "call-1", TOOL, null);
        live.showBlocked(11L, "call-1", TOOL, null);

        assertThat(received).hasSize(2);
    }


    @Test
    @DisplayName("받을 곳을 거둔 실행과 호출 번호가 없는 호출에는 넣지 않는다")
    void skipsClosedExecutionAndMissingCallId() {
        LiveRunRegistration registration = live.open(11L, received::add);
        live.showBlocked(11L, "", TOOL, null);
        registration.close();

        live.showBlocked(11L, "call-1", TOOL, null);

        assertThat(received).isEmpty();
        verifyNoInteractions(toolTraces);
    }


    @Test
    @DisplayName("앞 스트림의 거두기가 늦게 와도 같은 실행에 새로 맡긴 곳은 남는다")
    void keepsNewerRegistration() {
        LiveRunRegistration older = live.open(11L, event -> {
        });
        live.open(11L, received::add);
        older.close();

        live.showBlocked(11L, "call-1", TOOL, null);

        assertThat(received).hasSize(2);
    }


    @Test
    @DisplayName("받을 곳이 실패해도 예외를 던지지 않는다")
    void swallowsSinkFailure() {
        live.open(11L, event -> {
            throw new IllegalStateException("저장 실패");
        });

        live.showBlocked(11L, "call-1", TOOL, null);

        assertThat(received).isEmpty();
    }
}
