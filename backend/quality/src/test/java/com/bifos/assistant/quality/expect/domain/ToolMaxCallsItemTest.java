package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolMaxCallsItemTest {
    private final ToolMaxCallsItem item = new ToolMaxCallsItem();


    @Test
    @DisplayName("실패한 호출까지 세어 상한을 넘으면 센 수와 상한을 미달로 적고, 다른 도구는 세지 않는다")
    void countsEveryCall() {
        var read = FakeConversation.ok("task_knowledge_read");
        var failed = FakeConversation.failed("task_knowledge_read");
        var other = FakeConversation.ok("memory_read");

        assertThat(item.misses(Map.of("task_knowledge_read", 2), new FakeConversation("답").tools(List.of(read, failed, other)))).isEmpty();
        assertThat(item.misses(Map.of("task_knowledge_read", 2), new FakeConversation("답").tools(List.of(read, failed, read))))
            .containsExactly("TOOL_MAX_CALLS:task_knowledge_read:3/2");
    }


    @Test
    @DisplayName("부르지 않아도 통과하므로 이 항목만으로는 문항이 되지 않고, 상한은 1 이상이다")
    void needsAnotherExpectation() {
        assertThat(item.enough()).isFalse();
        assertThat(item.problem(Map.of("task_knowledge_read", 0))).isNotNull();
        assertThat(item.problem(Map.of("task_knowledge_read", 1))).isNull();
    }
}
