package com.bifos.assistant.agent.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolsetGroupsTest {

    @Test
    @DisplayName("원본 리소스에서 실행 공간 toolset 과 사람 없는 실행에서 막는 toolset 을 읽고, 둘은 겹치지 않는다")
    void loadsBothGroupsFromResource() {
        assertThat(ToolsetGroups.SANDBOXED).contains(AgentToolPolicy.TERMINAL, AgentToolPolicy.FILE, AgentToolPolicy.CODE_EXECUTION);
        assertThat(ToolsetGroups.UNATTENDED_BLOCKED).contains("cronjob");
        assertThat(ToolsetGroups.SANDBOXED).doesNotContainAnyElementsOf(ToolsetGroups.UNATTENDED_BLOCKED);
    }
}
