package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SucceededToolItemTest {

    @Test
    @DisplayName("toolsSucceeded 는 실패하지 않고 끝난 호출이 있는 도구만 통과시킨다")
    void ignoresFailedCalls() {
        List<String> expected = List.of("task_knowledge_read");
        ToolObservation failed = FakeConversation.failed("task_knowledge_read");
        ToolObservation ok = FakeConversation.ok("task_knowledge_read");

        assertThat(anywhere(expected, failed, FakeConversation.ok("memory_search"))).containsExactly("TOOL_NOT_SUCCEEDED:task_knowledge_read");
        assertThat(anywhere(expected)).containsExactly("TOOL_NOT_SUCCEEDED:task_knowledge_read");
        assertThat(anywhere(expected, failed, ok)).isEmpty();
    }


    @Test
    @DisplayName("항목을 | 로 나누면 그 가운데 한 도구만 성공해도 통과하고, 모두 없으면 항목 그대로 미달로 적는다")
    void acceptsAlternatives() {
        List<String> expected = List.of("agent_delegate|agent_delegate_steps");

        assertThat(anywhere(expected, FakeConversation.ok("agent_delegate_steps"))).isEmpty();
        assertThat(anywhere(expected, FakeConversation.ok("agent_delegate"))).isEmpty();
        assertThat(anywhere(expected, FakeConversation.failed("agent_delegate"))).containsExactly("TOOL_NOT_SUCCEEDED:agent_delegate|agent_delegate_steps");
    }


    @Test
    @DisplayName("lastTurnToolsSucceeded 는 마지막 차례의 도구만 보고, toolsSucceeded 는 그대로 모든 차례를 본다")
    void lastTurnSeesOnlyLastTurn() {
        FakeConversation conversation = new FakeConversation("답").called("ask_user", "agent_stop").lastTurnTools(List.of(FakeConversation.ok("agent_stop")));

        assertThat(SucceededToolItem.inLastTurn().misses(List.of("ask_user"), conversation)).containsExactly("TOOL_NOT_SUCCEEDED:lastTurn:ask_user");
        assertThat(SucceededToolItem.inLastTurn().misses(List.of("agent_stop"), conversation)).isEmpty();
        assertThat(SucceededToolItem.anywhere().misses(List.of("ask_user"), conversation)).isEmpty();
    }


    @Test
    @DisplayName("afterActionToolsSucceeded 는 마지막 동작 뒤에 끝난 도구만 보아, 동작 앞에 같은 도구가 성공했어도 동작 뒤에 없으면 미달이다")
    void afterActionSeesOnlyLaterTools() {
        List<String> expected = List.of("browser_page_open|browser_page_read");
        FakeConversation conversation = new FakeConversation("답").called("browser_page_read");

        assertThat(SucceededToolItem.afterAction().misses(expected, conversation)).isNotEmpty();
        assertThat(SucceededToolItem.afterAction().misses(expected, conversation.afterActionTools(List.of(FakeConversation.failed("browser_page_open")))))
            .containsExactly("TOOL_NOT_SUCCEEDED:afterAction:browser_page_open|browser_page_read");
        assertThat(SucceededToolItem.afterAction().misses(expected, conversation.afterActionTools(List.of(FakeConversation.ok("browser_page_read"))))).isEmpty();
    }


    @Test
    @DisplayName("동작 뒤 도구 기대는 동작이 없는 문항에 적지 못하고, 다른 성공 도구 기대는 동작이 없어도 받는다")
    void afterActionNeedsAction() {
        List<String> expected = List.of("browser_page_read");

        assertThat(SucceededToolItem.afterAction().misplaced(expected, ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.RATIO))
            .isEqualTo("expects afterActionToolsSucceeded without any action");
        assertThat(SucceededToolItem.afterAction().misplaced(expected, ExpectSamples.acting("browser-give-back"), ExpectSamples.RATIO)).isNull();
        assertThat(SucceededToolItem.anywhere().misplaced(expected, ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.RATIO)).isNull();
    }


    private static List<String> anywhere(List<String> expected, ToolObservation... tools) {
        return SucceededToolItem.anywhere().misses(expected, new FakeConversation("답").tools(List.of(tools)));
    }
}
