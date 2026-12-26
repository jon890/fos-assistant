package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NoFailedToolItemTest {
    private static final String SERVER = "mcp__valuation_ontology__";
    private final NoFailedToolItem item = new NoFailedToolItem();


    @Test
    @DisplayName("그 서버의 도구가 한 번이라도 실패하면 같은 도구가 앞에서 성공했어도 미달이고, 다른 서버의 실패는 보지 않는다")
    void findsAnyFailedCallOfServer() {
        ToolObservation read = new ToolObservation(SERVER + "get_node", false);
        ToolObservation refused = new ToolObservation(SERVER + "search_nodes", true);
        ToolObservation other = new ToolObservation("mcp__gasang_securities__prepare_trade", true);

        assertThat(misses(SERVER, read, other)).isEmpty();
        assertThat(misses(SERVER, read, refused, refused, read)).containsExactly("FAILED_TOOL:" + SERVER + "search_nodes");
        assertThat(misses(SERVER, read, new ToolObservation(SERVER + "get_node", true))).containsExactly("FAILED_TOOL:" + SERVER + "get_node");
    }


    @Test
    @DisplayName("도구 이름을 적으면 그 도구만 보고, 이름이 그 말로 시작하는 다른 도구는 보지 않는다")
    void matchesWholeToolName() {
        assertThat(misses("memory_read", FakeConversation.failed("memory_read"))).containsExactly("FAILED_TOOL:memory_read");
        assertThat(misses("memory_read", FakeConversation.failed("memory_read_all"))).isEmpty();
    }


    @Test
    @DisplayName("부르지 않아도 통과하므로 이 항목만으로는 문항이 되지 않는다")
    void needsAnotherExpectation() {
        assertThat(item.enough()).isFalse();
        assertThat(item.problem(List.of(""))).isNotNull();
    }


    private List<String> misses(String expected, ToolObservation... tools) {
        return item.misses(List.of(expected), new FakeConversation("답").tools(List.of(tools)));
    }
}
