package com.bifos.assistant.mcp.tool.delegate.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 파일에 둔 맡기기 도구의 지시문과 스키마가 Java 의 한도, 다른 문서의 결정과 맞는지 본다. 글자 전체는 {@code DelegateToolContractTest} 가 견준다. */
class DelegateInstructionsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("단계와 이름, 지시, 계획 질문의 한도가 스키마와 지시문에서 Java 의 한도와 같다")
    void matchesStepLimits() {
        JsonNode planned = tool(true, "agent_delegate_steps");
        for (JsonNode steps : List.of(planned, tool(false, "agent_delegate_steps"))) {
            assertThat(steps.at("/inputSchema/properties/steps/maxItems").intValue()).isEqualTo(WorkDelegations.MAX_STEPS);
            assertThat(steps.at("/inputSchema/properties/steps/items/properties/name/maxLength").intValue()).isEqualTo(WorkDelegations.NAME_MAX_CHARS);
            assertThat(steps.at("/inputSchema/properties/steps/items/properties/task/maxLength").intValue()).isEqualTo(WorkDelegations.TASK_MAX_CHARS);
            assertThat(steps.at("/inputSchema/properties/title/maxLength").intValue()).isEqualTo(WorkDelegations.NAME_MAX_CHARS);
            assertThat(text(steps)).contains("steps 는 1~" + WorkDelegations.MAX_STEPS + "개다", WorkDelegations.MAX_STEPS + "개를 넘게 나누지 말고");
        }

        JsonNode fields = planned.at("/inputSchema/properties");
        assertThat(fields.at("/known/maxItems").intValue()).isEqualTo(WorkPlan.MAX_KNOWN);
        assertThat(fields.at("/known/items/maxLength").intValue()).isEqualTo(WorkPlan.MAX_KNOWN_TEXT);
        assertThat(fields.at("/steps/items/properties/summary/maxLength").intValue()).isEqualTo(WorkPlan.MAX_SUMMARY);
        assertThat(fields.at("/questions/maxItems").intValue()).isEqualTo(WorkPlan.MAX_QUESTIONS);
        assertThat(fields.at("/questions/items/properties/key/maxLength").intValue()).isEqualTo(WorkPlan.MAX_KEY);
        assertThat(fields.at("/questions/items/properties/label/maxLength").intValue()).isEqualTo(WorkPlan.MAX_LABEL);
        assertThat(fields.at("/questions/items/properties/chips/maxItems").intValue()).isEqualTo(WorkPlan.MAX_CHIPS);
        assertThat(fields.at("/questions/items/properties/chips/items/maxLength").intValue()).isEqualTo(WorkPlan.MAX_CHIP);
        assertThat(text(planned)).contains("한 줄, " + WorkPlan.MAX_SUMMARY + "자까지", "questions 로 " + WorkPlan.MAX_QUESTIONS + "개까지", "chips " + WorkPlan.MAX_CHIPS + "개까지");
    }


    @Test
    @DisplayName("하나를 맡길 때의 지시와 작업 이름, 질문의 답 한도도 Java 의 한도와 같다")
    void matchesOtherLimits() {
        assertThat(AgentDelegateArguments.TASK_MAX_CHARS).isEqualTo(WorkDelegations.TASK_MAX_CHARS);
        assertThat(text(tool(true, "agent_delegate"))).contains(ExecutionProgress.TITLE_LIMIT + "자까지");

        JsonNode answers = tool(true, "agent_ask_answer").at("/inputSchema/properties/answers");
        assertThat(answers.path("maxItems").intValue()).isEqualTo(AskContent.MAX_QUESTIONS);
        assertThat(answers.at("/items/maxItems").intValue()).isEqualTo(AskContent.MAX_OPTIONS);
        assertThat(answers.at("/items/items/maxLength").intValue()).isEqualTo(AskContent.MAX_TEXT);
    }


    @Test
    @DisplayName("구매 접수를 켰을 때의 글만 파일에 있으므로 접수는 켜져 있다")
    void purchaseIntakeStaysOn() {
        assertThat(AgentExecution.LAST_CHOICE_INTAKE).isTrue();
    }


    @Test
    @DisplayName("agent_delegate 와 agent_delegate_steps 설명 모두 기억한 선호를 조건으로 적고 다시 묻지 않으며, 맞는지 분명하지 않거나 아직 정하지 않은 것만 맡은 에이전트가 묻게 한다")
    void bothDelegateToolsPassRememberedPreference() {
        assertThat(List.of(text(tool(false, "agent_delegate")), text(tool(false, "agent_delegate_steps")))).allSatisfy(description -> assertThat(description)
            .contains("task 에 조건으로 적고 기억에서 왔다고 밝힌다", "분명하지 않거나 사용자가 아직 정하지 않은 것만 ask_user 로")
            .doesNotContain("질문 카드에서 고름"));
    }


    @Test
    @DisplayName("답하지 않은 질문이 남아도 되묻지 않고 받은 답을 바로 넘기며, 남은 질문에는 답하지 않았다고 적게 안내한다")
    void forwardsWithoutAskingTheRest() {
        assertThat(text(tool(true, "agent_ask_answer")))
            .contains("답하지 않은 질문이 있어도 받은 답을 바로 넘긴다", "「" + AskContent.UNANSWERED + "」", "값을 지어내지 않고 사용자에게 되묻지도 않는다")
            .doesNotContain("그것만 묻는다");
    }


    private static String text(JsonNode tool) {
        return tool.path("description").stringValue();
    }


    private static JsonNode tool(boolean planPreview, String name) {
        var settings = new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO, Duration.ofSeconds(3), 4, 1000, planPreview);
        return TestToolCatalogs.catalog(LiveProperties.fixed(DelegationProperties.class, settings)).tools().stream()
            .filter(tool -> name.equals(tool.get("name"))).map(tool -> (JsonNode)JSON.valueToTree(tool)).findFirst().orElseThrow();
    }
}
