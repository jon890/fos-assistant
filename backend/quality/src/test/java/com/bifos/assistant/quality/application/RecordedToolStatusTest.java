package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.quality.expect.domain.FakeConversation;
import com.bifos.assistant.quality.expect.domain.SucceededToolItem;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 실행 사건에 서버가 남긴 도구 상태가 성공 도구 기대까지 이어지는지 본다. */
class RecordedToolStatusTest {

    @Test
    @DisplayName("간편인증 카드는 실행 기록에 카드 요청 성공이 있어야 통과하고 받지 못한 화면과 기록 누락은 미달이다")
    void requiresSimpleAuthCardStatus() {
        String name = "mcp__fos_assistant__browser_simple_auth_request";
        String expected = "browser_simple_auth_request:simple_auth_requested";

        assertThat(misses(expected, recorded(name, "simple_auth_requested"))).isEmpty();
        assertThat(misses(expected, recorded(name, "unsupported_screen split_frames"))).isNotEmpty();
        assertThat(misses(expected, new ToolObservation(name, false))).isNotEmpty();
        assertThat(misses(expected, new ToolObservation(name, true, "simple_auth_requested"))).isNotEmpty();
    }


    @Test
    @DisplayName("할 일 완료 판정은 직접 또는 중계 호출의 done 결과만 통과하고 확인 카드와 상태 누락은 미달이다")
    void requiresFollowUpDoneStatus() {
        String name = "mcp__fos_assistant__follow_up_done";
        String expected = "follow_up_done:done";
        ExecutionEvent bridged = ExecutionEvent.builder().toolName("tool_call").detail("done").build();
        bridged.recordCalledTool(name);

        assertThat(misses(expected, recorded(name, "done"))).isEmpty();
        assertThat(misses(expected, DeployCheckObserver.observedTool(bridged))).isEmpty();
        assertThat(misses("follow_up_done:started", recorded(name, "started"))).isEmpty();
        assertThat(misses(expected, recorded(name, "started"))).as("제안을 내린 것은 끝낸 것이 아니다").isNotEmpty();
        assertThat(misses(expected, recorded(name, "confirm"), recorded(name, "confirm_exists"))).isNotEmpty();
        assertThat(misses(expected, recorded(name, "done 할 일 제목"))).isNotEmpty();
        assertThat(misses(expected, new ToolObservation(name, false))).isNotEmpty();
        assertThat(misses(expected, new ToolObservation(name, true, "done"))).isNotEmpty();
    }


    private static ToolObservation recorded(String name, String detail) {
        return DeployCheckObserver.observedTool(ExecutionEvent.builder().toolName(name).detail(detail).build());
    }


    private static List<String> misses(String expected, ToolObservation... tools) {
        return SucceededToolItem.anywhere().misses(List.of(expected), new FakeConversation("답").tools(List.of(tools)));
    }
}
