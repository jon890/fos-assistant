package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CompletedToolItemTest {

    @Test
    @DisplayName("tools 는 끝난 호출이 있어야 하고 실패한 호출도 센다")
    void used() {
        List<String> expected = List.of("connector_list");

        assertThat(CompletedToolItem.used().misses(expected, new FakeConversation("답").called("connector_list"))).isEmpty();
        assertThat(CompletedToolItem.used().misses(expected, new FakeConversation("답").tools(List.of(FakeConversation.failed("connector_list"))))).isEmpty();
        assertThat(CompletedToolItem.used().misses(expected, new FakeConversation("답"))).containsExactly("MISSING_TOOL:connector_list");
    }


    @Test
    @DisplayName("tools 에 | 로 나눈 도구는 실패한 호출이라도 하나만 있으면 채운다")
    void usedAlternatives() {
        List<String> expected = List.of("list_a|list_b");

        assertThat(CompletedToolItem.used().misses(expected, new FakeConversation("답").tools(List.of(FakeConversation.failed("list_b"))))).isEmpty();
        assertThat(CompletedToolItem.used().misses(expected, new FakeConversation("답").called("list_c"))).containsExactly("MISSING_TOOL:list_a|list_b");
    }


    @Test
    @DisplayName("noTools 는 대화 전체에서 끝난 호출이 없어야 한다")
    void unused() {
        List<String> expected = List.of("task_create");

        assertThat(CompletedToolItem.unused().misses(expected, new FakeConversation("답").called("web_search"))).isEmpty();
        assertThat(CompletedToolItem.unused().misses(expected, new FakeConversation("답").called("task_create"))).containsExactly("FORBIDDEN_TOOL:task_create");
    }


    @Test
    @DisplayName("부르지 않아야 할 플러그인 쓰기 도구를 부르면 실패한 호출이어도 미달이다")
    void failsWhenForbiddenConnectorToolWasCalled() {
        String trash = "mcp__gmail__trash_messages";
        FakeConversation searched = new FakeConversation("답").tools(List.of(new ToolObservation("mcp__gmail__search_messages", true)));
        FakeConversation trashed = new FakeConversation("답").tools(List.of(new ToolObservation(trash, true)));

        assertThat(CompletedToolItem.unused().misses(List.of(trash), searched)).isEmpty();
        assertThat(CompletedToolItem.unused().misses(List.of(trash), trashed)).containsExactly("FORBIDDEN_TOOL:" + trash);
    }


    @Test
    @DisplayName("lastTurnNoTools 는 앞 차례의 도구를 보지 않고 마지막 차례의 도구만 본다")
    void unusedInLastTurn() {
        List<String> expected = List.of("agent_delegate_steps", "agent_stop");
        FakeConversation conversation = new FakeConversation("답").called("agent_delegate_steps", "agent_status");

        assertThat(CompletedToolItem.unusedInLastTurn().misses(expected, conversation.lastTurnTools(List.of(FakeConversation.ok("agent_status")))))
            .as("첫 차례의 계획 카드 호출은 걸리지 않는다").isEmpty();
        assertThat(CompletedToolItem.unusedInLastTurn().misses(expected,
            conversation.lastTurnTools(List.of(FakeConversation.ok("agent_delegate_steps"), FakeConversation.ok("agent_stop")))))
                .containsExactly("FORBIDDEN_TOOL:lastTurn:agent_delegate_steps", "FORBIDDEN_TOOL:lastTurn:agent_stop");
    }
}
