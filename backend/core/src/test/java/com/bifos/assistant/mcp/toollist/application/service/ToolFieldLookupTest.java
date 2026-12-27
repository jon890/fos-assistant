package com.bifos.assistant.mcp.toollist.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolFieldLookupTest {
    private final ToolFieldLookup fields = new ToolFieldLookup(TestToolCatalogs.catalog(LiveProperties.fixed(DelegationProperties.class,
        new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO))));


    @Test
    @DisplayName("화면 도구와 등록부의 도구 모두 입력 스키마의 맨 바깥 칸 이름을 찾는다")
    void findsDeclaredFields() {
        assertThat(fields.of("mcp__fos_assistant__browser_page_act")).contains("steps", "money");
        assertThat(fields.of("mcp__fos_assistant__follow_up_propose")).contains("title", "due_at");
    }


    @Test
    @DisplayName("없는 도구, 플러그인 도구, 이름이 없는 기록이면 빈 묶음이다")
    void findsNothingForUnknownTool() {
        assertThat(fields.of("mcp__fos_assistant__no_such_tool")).isEmpty();
        assertThat(fields.of("mcp__mail__browser_page_act")).isEmpty();
        assertThat(fields.of("browser_page_act")).isEmpty();
        assertThat(fields.of(null)).isEmpty();
    }
}
