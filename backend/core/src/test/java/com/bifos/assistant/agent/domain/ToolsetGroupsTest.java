package com.bifos.assistant.agent.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolsetGroupsTest {

    @Test
    @DisplayName("원본 리소스의 실행 공간 toolset 을 읽고 사람 없는 실행을 시작할 때 막는 toolset 목록은 비어 있다")
    void loadsBothGroupsFromResource() {
        assertThat(ToolsetGroups.SANDBOXED)
            .containsExactlyInAnyOrder("terminal", "file", "code_execution", "vision", "image_gen", "video_gen");
        assertThat(ToolsetGroups.UNATTENDED_BLOCKED).isEmpty();
    }
}
