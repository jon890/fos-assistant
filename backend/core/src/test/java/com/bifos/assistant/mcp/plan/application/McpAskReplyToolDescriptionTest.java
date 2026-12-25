package com.bifos.assistant.mcp.plan.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 대화로 받은 답을 넘기는 도구의 글이 받은 답을 붙들어 두지 않게 하는지 본다(docs/features/agent/delegated-ask/design.md 의 「대화로 답하기」).
 *
 * <p>비서가 실제로 답을 넘기고 되묻지 않는지는 품질 묶음 {@code delegated-ask} 의 {@code chat-answer-resumes-work} 와 {@code partial-answer-resumes-work} 가 본다.
 */
class McpAskReplyToolDescriptionTest {

    @Test
    @DisplayName("답하지 않은 질문이 남아도 되묻지 않고 받은 답을 바로 넘기며, 남은 질문에는 답하지 않았다고 적게 안내한다")
    void forwardsWithoutAskingTheRest() {
        String description = String.valueOf(McpAskReplyTool.definition().get("description"));

        assertThat(description)
            .contains("답하지 않은 질문이 있어도 받은 답을 바로 넘긴다", "「사용자가 답하지 않음」", "값을 지어내지 않고 사용자에게 되묻지도 않는다")
            .doesNotContain("그것만 묻는다");
    }


    @Test
    @DisplayName("답을 넘긴 뒤의 결과 글은 마지막 답에서 남은 질문을 다시 묻지 않게 안내한다")
    void doesNotAskAgainAfterForwarding() {
        assertThat(McpAskReplyTool.ANSWERED).contains("사용자에게 다시 묻지 않는다", "맡은 에이전트가 정하거나 결과와 함께 알린다");
    }
}
