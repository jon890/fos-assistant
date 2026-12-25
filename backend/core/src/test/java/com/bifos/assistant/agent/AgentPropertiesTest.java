package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.config.AgentProperties;
import com.bifos.assistant.testsupport.ApplicationSettings;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 지운 에이전트를 정리하기까지 기다리는 기간의 기본값과 거절하는 값을 본다. */
class AgentPropertiesTest {

    @Test
    @DisplayName("application.yml 의 기다리는 기간은 양수다")
    void defaultsPurgeAfterToPositive() {
        assertThat(ApplicationSettings.of(AgentProperties.class).purgeAfter()).isPositive();
    }


    @Test
    @DisplayName("기다리는 기간이 0 이면 기동을 막는다")
    void rejectsZeroPurgeAfter() {
        assertThatThrownBy(() -> new AgentProperties(5, Duration.ZERO, true))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("assistant.agents.purge-after must be positive");
    }
}
