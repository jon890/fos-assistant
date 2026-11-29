package com.bifos.assistant.agent.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AgentRuntimeTargetTest {

    private final Agent agent = Agent.of(
        "target-agent",
        "대상 비서",
        "current-profile",
        "http://runtime.test/p/current-profile",
        CostMode.SUBSCRIPTION,
        CredentialScope.SHARED_HOUSEHOLD,
        AgentVisibility.PRIVATE,
        1L);


    @Test
    @DisplayName("새 실행의 대상은 에이전트의 지금 주소와 profile 이다")
    void targetsCurrentProfile() {
        assertThat(agent.runtimeTarget()).isEqualTo(
            new RuntimeTarget(RuntimeKind.HERMES, "http://runtime.test/p/current-profile", "current-profile"));
    }


    @Test
    @DisplayName("이미 보낸 실행의 대상은 저장된 격리 단위다")
    void targetsStoredUnit() {
        assertThat(agent.runtimeTargetOf(RuntimeKind.HERMES, "stored-profile")).isEqualTo(
            new RuntimeTarget(RuntimeKind.HERMES, "http://runtime.test/p/current-profile", "stored-profile"));
    }


    @Test
    @DisplayName("Hermes 가 아닌 런타임의 대상은 주소가 없고 격리 단위가 주인마다 다르다")
    void targetsOwnerUnitOnOtherRuntime() {
        agent.changeRuntime(RuntimeKind.ZEROCLAW);
        Agent other = Agent.of(
            "other", "남", "other-profile", "http://runtime.test/p/other-profile", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, 2L);
        other.changeRuntime(RuntimeKind.ZEROCLAW);

        assertThat(agent.runtimeTarget()).isEqualTo(new RuntimeTarget(RuntimeKind.ZEROCLAW, null, "user-1"));
        assertThat(other.runtimeTarget().unit()).isNotEqualTo(agent.runtimeTarget().unit());
    }


    @Test
    @DisplayName("런타임을 바꾼 뒤에도 이미 보낸 실행의 대상은 저장된 런타임이다")
    void targetsStoredRuntimeAfterChange() {
        agent.changeRuntime(RuntimeKind.ZEROCLAW);

        assertThat(agent.runtimeTargetOf(RuntimeKind.HERMES, "stored-profile")).isEqualTo(
            new RuntimeTarget(RuntimeKind.HERMES, "http://runtime.test/p/current-profile", "stored-profile"));
        assertThat(agent.runtimeTargetOf(RuntimeKind.ZEROCLAW, "user-1").location()).isNull();
    }
}
