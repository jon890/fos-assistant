package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.application.port.AgentConnectorNames;
import com.bifos.assistant.agent.application.port.ProfileSkillFiles;
import com.bifos.assistant.agent.application.port.ReservedProfileNames;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 플러그인이 없어진 에이전트의 판정에서 기본 비서와 스킬이 남은 에이전트를 빼는지 본다(docs/features/agent/agent-team/flow.md 「플러그인이 없어진 에이전트」).
 *
 * <p>카탈로그와 바인딩을 맞춰 보는 쪽은 {@link AgentIntroductionApiTest} 가 실제 저장소로 본다.
 */
class AgentCapabilitiesReaderTest {

    private final AgentConnectorNames connectorNames = mock(AgentConnectorNames.class);
    private final ProfileSkillFiles skillFiles = mock(ProfileSkillFiles.class);
    private final ReservedProfileNames reservedProfiles = mock(ReservedProfileNames.class);
    private final AgentCapabilitiesReader reader = new AgentCapabilitiesReader(connectorNames, skillFiles, reservedProfiles);


    private static Agent agent(long id, String code) {
        Agent agent = Agent.of(
            code, code, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, 1L);
        ReflectionTestUtils.setField(agent, "id", id);
        return agent;
    }


    @Test
    @DisplayName("사용자가 직접 뗀 연결은 뗀 에이전트에만 싣고 그 에이전트를 플러그인이 없어진 것으로 보지 않는다")
    void carriesDetachedConnectorsOnlyOnTheirAgent() {
        Agent shop = agent(1L, "shop");
        Agent plain = agent(2L, "plain");
        when(connectorNames.detachedConnectorNames(Map.of(1L, 1L, 2L, 1L))).thenReturn(Map.of(1L, List.of("예시 쇼핑")));

        Map<Long, AgentCapabilities> read = reader.read(List.of(shop, plain));

        assertThat(read.get(1L)).isEqualTo(new AgentCapabilities(List.of(), List.of(), false, List.of("예시 쇼핑")));
        assertThat(read.get(2L).detachedConnectors()).isEmpty();
    }


    @Test
    @DisplayName("플러그인이 모두 빠진 전문 에이전트만 쓸 수 없다고 보고, 기본 비서와 올린 스킬이 남은 에이전트는 아니다")
    void marksOnlySpecialistsWithNothingLeft() {
        Agent train = agent(1L, "train");
        Agent primary = agent(2L, "dad");
        Agent skilled = agent(3L, "skilled");
        when(connectorNames.readyConnectorNames(anyCollection())).thenReturn(Map.of());
        when(connectorNames.onlyRemovedConnectors(anyCollection())).thenReturn(Set.of(1L, 2L, 3L));
        when(skillFiles.uploadedNames("train")).thenReturn(List.of());
        when(skillFiles.uploadedNames("dad")).thenReturn(List.of());
        when(skillFiles.uploadedNames("skilled")).thenReturn(List.of("meal-plan"));
        when(reservedProfiles.reservedByPerson("dad")).thenReturn(true);

        Map<Long, AgentCapabilities> read = reader.read(List.of(train, primary, skilled));

        assertThat(read.get(train.id()).connectorRemoved()).isTrue();
        assertThat(read.get(primary.id()).connectorRemoved()).as("기본 비서").isFalse();
        assertThat(read.get(skilled.id()).connectorRemoved()).as("올린 스킬이 남음").isFalse();
    }
}
