package com.bifos.assistant.shared.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpToolNameTest {

    @Test
    @DisplayName("실행 기록의 이름이 맨 이름이든 서버 이름이 앞에 붙었든 같은 도구로 본다")
    void matchesBareAndPrefixedNames() {
        for (McpToolName tool : McpToolName.values()) {
            assertThat(tool.recordedAs(tool.wire())).as(tool.wire()).isTrue();
            assertThat(tool.recordedAs(tool.runName())).as(tool.runName()).isTrue();
            assertThat(tool.recordedAs("mcp__other_server__" + tool.wire())).as("다른 서버의 %s", tool).isTrue();
        }
    }


    @Test
    @DisplayName("이름의 일부만 같거나 이름이 없는 기록은 그 도구로 보지 않는다")
    void rejectsPartialAndMissingNames() {
        assertThat(McpToolName.TASK_READ.recordedAs(null)).isFalse();
        assertThat(McpToolName.TASK_READ.recordedAs("")).isFalse();
        assertThat(McpToolName.TASK_READ.recordedAs("my_task_read")).isFalse();
        assertThat(McpToolName.TASK_READ.recordedAs("task_read_all")).isFalse();
        assertThat(McpToolName.AGENT_DELEGATE.recordedAs(McpToolName.AGENT_DELEGATE_STEPS.runName())).isFalse();
    }
}
