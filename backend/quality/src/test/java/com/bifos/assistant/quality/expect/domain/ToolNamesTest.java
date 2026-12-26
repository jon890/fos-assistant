package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolNamesTest {

    @Test
    @DisplayName("Hermes 내장 도구와 플러그인 도구는 원래 이름으로 세고 Control Plane 도구만 접두사를 뗀다")
    void keepsBuiltinNamesAndStripsControlPlanePrefix() {
        List<ToolObservation> tools = Stream.of("mcp__fos_assistant__browser_page_read", "terminal", "write_file", "read_file", "execute_code",
            "mcp__other__terminal").map(name -> new ToolObservation(name, false)).toList();

        assertThat(ToolNames.completed(tools)).containsExactlyInAnyOrder("browser_page_read", "terminal", "write_file", "read_file", "execute_code",
            "mcp__other__terminal");
        assertThat(ToolNames.completed(List.of(new ToolObservation("mcp__other__terminal", false)))).as("플러그인 도구를 같은 이름의 내장 도구로 세지 않는다")
            .doesNotContain("terminal");
    }
}
