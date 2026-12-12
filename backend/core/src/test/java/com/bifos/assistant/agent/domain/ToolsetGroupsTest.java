package com.bifos.assistant.agent.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolsetGroupsTest {

    @Test
    @DisplayName("원본 리소스에서 읽은 실행 공간 toolset 여섯과 사람 없는 실행에서 막는 cronjob 이 옮기기 전 값과 같고, 둘은 겹치지 않는다")
    void loadsBothGroupsFromResource() {
        assertThat(ToolsetGroups.SANDBOXED)
            .containsExactlyInAnyOrder("terminal", "file", "code_execution", "vision", "image_gen", "video_gen");
        assertThat(ToolsetGroups.UNATTENDED_BLOCKED).containsExactly("cronjob");
        assertThat(ToolsetGroups.SANDBOXED).doesNotContainAnyElementsOf(ToolsetGroups.UNATTENDED_BLOCKED);
    }
}
