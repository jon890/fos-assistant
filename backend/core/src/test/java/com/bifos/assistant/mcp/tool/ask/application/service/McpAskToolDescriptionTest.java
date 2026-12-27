package com.bifos.assistant.mcp.tool.ask.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.mcp.application.TestToolCatalogs;
import com.bifos.assistant.shared.domain.type.McpToolName;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 질문 카드 도구 설명이 권장을 결정이 아니라 제안으로 알리고, 모양 거절 뒤 다시 부르게 하는지 본다(docs/features/agent/delegated-ask/design.md 의 「질문 올리기」).
 *
 * <p>맡은 에이전트가 선택지가 있는 카드를 올리고 다음 대화에서 그 선택을 따르는지는 품질 묶음 {@code delegated-ask} 의 {@code remembered-choice-is-followed} 이 본다.
 */
class McpAskToolDescriptionTest {

    @Test
    @DisplayName("맡긴 지시가 답 전에 정하지 말라고 해도 권장을 꼭 두고, 근거가 없으면 한쪽을 권장하며 그렇다고 이유에 쓰라고 안내한다")
    void recommendedIsSuggestionNotDecision() {
        String description = description();

        assertThat(description).contains(
            "선택지가 있으면 권장을 꼭 둔다",
            "맡긴 지시가 답을 받기 전에 정하지 말라고 해도 권장을 둔다",
            "고를 근거가 없으면 한쪽을 권장하고 reason 에 근거가 없어 먼저 골라 두었다고 쓴다");
    }


    @Test
    @DisplayName("한 번만 부르라는 말은 질문이 올라가는 호출에만 걸고, 모양 때문에 거절되면 고쳐 다시 부르라고 안내한다")
    void retriesAfterShapeRefusal() {
        String description = description();

        assertThat(description)
            .contains("질문이 올라가는 호출은 한 실행에 한 번이다", "모양 때문에 거절되면 적힌 칸을 고쳐 다시 부른다")
            .doesNotContain("한 실행에서 한 번만 부른다");
    }


    @Test
    @DisplayName("고를 카드를 띄웠으면 고르기와 진행 확인은 그 카드가 받으므로 카드에 보인 것을 또 묻지 말라고 안내한다")
    void doesNotRepeatCardChoice() {
        assertThat(description())
            .contains("고르기와 진행 확인은 그 카드가 받는다", "카드에 보인 것을 이 도구로 또 묻지 않고, 카드에 없는 것만 묻는다");
    }


    @Test
    @DisplayName("새로 물으면 답 없는 앞 질문이 모두 닫히므로 아직 필요한 질문을 함께 넣으라고 안내한다")
    void tellsNewAskClosesEarlierOnes() {
        assertThat(description())
            .contains("앞에 올린 답 없는 질문은 모두 닫히므로, 아직 답이 필요하면 questions 에 함께 넣는다");
    }


    /** 비서가 실제로 받는 설명이다. */
    private static String description() {
        return TestToolCatalogs.registry().definitions().stream()
            .filter(definition -> definition.name() == McpToolName.ASK_USER)
            .findFirst().orElseThrow().description();
    }
}
