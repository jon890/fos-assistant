package com.bifos.assistant.mcp.tool.suggestion.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.suggestion.application.dto.TaskSuggestionCheckArguments;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.application.dto.SuggestReview;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.SuggestionProblem;
import com.bifos.assistant.proactive.check.domain.type.SuggestionDropReason;
import com.bifos.assistant.proactive.check.suggest.application.TaskSuggestReceiver;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** {@code task_suggestion_check} 가 초안의 검사 결과를 카드 순서와 칸으로 알리는지 본다. 값은 합성이다. */
class McpTaskSuggestionCheckToolTest {

    private final ProactiveCheckGuard guard = mock(ProactiveCheckGuard.class);
    private final TaskSuggestReceiver receiver = mock(TaskSuggestReceiver.class);
    private final McpTaskSuggestionCheckTool tool = new McpTaskSuggestionCheckTool(guard, receiver);
    private final AgentExecution execution = mock(AgentExecution.class);


    @Test
    @DisplayName("카드마다 받는지와 고칠 칸, 까닭을 보낸 순서로 돌려준다")
    void tellsFieldsToFix() {
        ProactiveCheck check = mock(ProactiveCheck.class);
        when(guard.checkOf(execution)).thenReturn(Optional.of(check));
        when(receiver.review(check, "[{},{}]")).thenReturn(Optional.of(new SuggestReview(List.of(List.of(),
            List.of(new SuggestionProblem(SuggestionDropReason.TITLE, "title", "지금 52자다. 40자까지 받는다."))))));

        McpToolResult result = tool.call(caller(), arguments("[{}, {}]"));

        assertThat(result.error()).isFalse();
        assertThat(result.text()).isEqualTo("{\"cards\":[{\"card\":1,\"accepted\":true,\"problems\":[]},"
            + "{\"card\":2,\"accepted\":false,\"problems\":[{\"field\":\"title\",\"problem\":\"지금 52자다. 40자까지 받는다.\"}]}]}");
    }


    @Test
    @DisplayName("살펴보기 밖이나 제안이 아닌 살펴보기에서 부르면 검사하지 않고 실패로 답한다")
    void failsOutsideSuggestionRun() {
        when(guard.checkOf(execution)).thenReturn(Optional.empty());
        assertThat(tool.call(caller(), arguments("[]")).error()).isTrue();

        ProactiveCheck other = mock(ProactiveCheck.class);
        when(guard.checkOf(execution)).thenReturn(Optional.of(other));
        when(receiver.review(other, "[]")).thenReturn(Optional.empty());
        assertThat(tool.call(caller(), arguments("[]")).error()).isTrue();
    }


    @Test
    @DisplayName("cards 가 배열이 아니면 인자 오류다")
    void rejectsNonArray() {
        assertThatThrownBy(() -> arguments("{\"cards\": []}")).isInstanceOf(McpArgumentsRejected.class);
    }


    @Test
    @DisplayName("설명은 제안을 고르는 실행에서만 부르고 카드를 저장하지 않는다고 알린다")
    void definitionTellsWhenToCall() {
        McpToolDefinition definition = TestToolCatalogs.definition(TestToolCatalogs.registryOf(tool), McpToolName.TASK_SUGGESTION_CHECK);

        assertThat(definition.description()).contains("맡길 일 제안을 고르는 실행에서", "카드를 저장하지 않는다");
        assertThat(definition.inputSchema().properties()).containsOnlyKeys("cards");
    }


    private static TaskSuggestionCheckArguments arguments(String cards) {
        return new TaskSuggestionCheckArguments(JsonMapper.builder().build().readTree(cards));
    }


    private McpCaller caller() {
        return new McpCaller(new CurrentUser(1L, "user@example.com", "user", 10L, UserRole.MEMBER), execution, new McpCallContext("root", "session", "call"));
    }
}
