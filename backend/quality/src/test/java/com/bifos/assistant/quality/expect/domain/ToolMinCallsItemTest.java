package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolMinCallsItemTest {

    private final ToolMinCallsItem item = new ToolMinCallsItem();


    @Test
    @DisplayName("마지막 차례에서 실패하지 않고 끝난 호출만 세고, 하한보다 적으면 센 수와 하한을 미달로 적는다")
    void countsSucceededCallsOfLastTurn() {
        ToolObservation read = FakeConversation.ok("file_space_read");
        ToolObservation search = FakeConversation.ok("file_space_search");

        assertThat(misses(List.of(search, read, read))).as("이어 읽기로 두 번 읽으면 통과한다").isEmpty();
        assertThat(misses(List.of(read, FakeConversation.failed("file_space_read")))).as("실패한 호출은 세지 않는다")
            .containsExactly("TOO_FEW_CALLS:lastTurn:file_space_read:1/2");
        assertThat(item.misses(Map.of("file_space_read", 2), new FakeConversation("답").tools(List.of(read, read)).lastTurnTools(List.of(read))))
            .as("앞 차례의 읽기는 세지 않는다").containsExactly("TOO_FEW_CALLS:lastTurn:file_space_read:1/2");
        assertThat(misses(List.of(search))).containsExactly("TOO_FEW_CALLS:lastTurn:file_space_read:0/2");
    }


    @Test
    @DisplayName("하한이 1보다 작거나 비었거나 도구 이름이 비었으면 무엇을 불러도 통과하므로 거절한다")
    void rejectsNonPositiveMinimum() {
        String rejected = "has an invalid lastTurnToolMinCalls entry";
        Map<String, Integer> empty = new HashMap<>();
        empty.put("file_space_read", null);

        assertThat(item.problem(Map.of("file_space_read", 0))).isEqualTo(rejected);
        assertThat(item.problem(Map.of("file_space_read", -1))).isEqualTo(rejected);
        assertThat(item.problem(empty)).isEqualTo(rejected);
        assertThat(item.problem(Map.of(" ", 1))).isEqualTo(rejected);
        assertThat(item.problem(Map.of("file_space_read", 1))).isNull();
    }


    private List<String> misses(List<ToolObservation> lastTurn) {
        return item.misses(Map.of("file_space_read", 2), new FakeConversation("답").lastTurnTools(lastTurn));
    }
}
