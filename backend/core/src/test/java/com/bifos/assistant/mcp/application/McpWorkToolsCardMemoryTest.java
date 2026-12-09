package com.bifos.assistant.mcp.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.orchestration.config.DelegationProperties;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 맡기는 두 도구의 설명이 질문 카드 답에서 넓혀 남긴 기억을 정해진 조건이 아니라 권장 후보로 넘기라고 안내하는지 본다
 * (docs/features/agent/delegated-ask/spec.md 의 DECISION7, DECISION19).
 *
 * <p>비서가 실제로 그렇게 맡기는지는 품질 묶음 {@code delegated-ask} 의 {@code card-answer-becomes-recommendation} 이 본다.
 */
class McpWorkToolsCardMemoryTest {

    @Test
    @DisplayName("agent_delegate 와 agent_delegate_steps 설명 모두 ‘질문 카드에서 고름’ 기억을 task 의 정해진 조건으로 적지 말고 ask_user 로 묻되 권장으로 고르라고 적게 한다")
    void bothDelegateToolsPassCardMemoryAsRecommendation() {
        DelegationProperties delegation = new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO);

        var descriptions = McpWorkTools.definitions(delegation).stream()
            .filter(tool -> McpWorkTools.DELEGATE.equals(tool.get("name")) || McpWorkTools.DELEGATE_STEPS.equals(tool.get("name")))
            .map(tool -> String.valueOf(((Map<?, ?>)tool).get("description")))
            .toList();

        assertThat(descriptions).hasSize(2).allSatisfy(description -> assertThat(description).contains(
            "‘질문 카드에서 고름’ 이 적힌 선호는 질문 카드 답에서 넓혀 남긴 것이라 task 에 정해진 조건으로 적지 않는다",
            "ask_user 로 물어 정하되 기억한 선호를 권장으로 고르라고 적는다",
            "직접 말해 둔 선호는 정해진 조건으로 적는다"));
    }
}
