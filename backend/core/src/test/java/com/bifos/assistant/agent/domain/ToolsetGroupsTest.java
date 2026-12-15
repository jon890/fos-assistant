package com.bifos.assistant.agent.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolsetGroupsTest {

    @Test
    @DisplayName("원본 리소스에서 읽은 실행 공간 toolset 에 셸과 파일, 코드 실행이 들고 사람 없는 실행은 cronjob 을 막으며, 둘은 겹치지 않는다")
    void loadsBothGroupsFromResource() {
        assertThat(ToolsetGroups.SANDBOXED)
            .contains("terminal", "file", "code_execution");
        assertThat(ToolsetGroups.UNATTENDED_BLOCKED).contains("cronjob");
        assertThat(ToolsetGroups.SANDBOXED).doesNotContainAnyElementsOf(ToolsetGroups.UNATTENDED_BLOCKED);
    }
}
