package com.bifos.assistant.mcp.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 맡기는 두 도구의 설명이 기억한 선호를 다시 묻지 않고 조건으로 넘기라고 안내하는지 본다
 * (docs/features/agent/delegated-ask/spec.md 의 DECISION7, DECISION19).
 *
 * <p>비서가 실제로 그렇게 맡기는지는 품질 묶음 {@code delegated-ask} 의 {@code remembered-choice-is-followed} 이 본다.
 */
class McpWorkToolsCardMemoryTest {

    @Test
    @DisplayName("agent_delegate 와 agent_delegate_steps 설명 모두 기억한 선호를 조건으로 적고 다시 묻지 않으며, 맞는지 분명하지 않거나 아직 정하지 않은 것만 맡은 에이전트가 묻게 한다")
    void bothDelegateToolsPassRememberedPreference() {
        DelegationProperties delegation = new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO);

        var descriptions = McpWorkTools.declarations(delegation).stream()
            .filter(tool -> McpWorkTools.DELEGATE.equals(tool.name()) || McpWorkTools.DELEGATE_STEPS.equals(tool.name()))
            .map(McpToolDeclaration::description)
            .toList();

        assertThat(descriptions).hasSize(2).allSatisfy(description -> assertThat(description).contains(
            "task 에 조건으로 적고 기억에서 왔다고 밝힌다", "분명하지 않거나 사용자가 아직 정하지 않은 것만 ask_user 로")
            .doesNotContain("질문 카드에서 고름"));
    }
}
