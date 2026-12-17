package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.application.port.AgentConnectorNames;
import com.bifos.assistant.agent.application.port.AgentConnectorNames.ReadyConnector;
import com.bifos.assistant.agent.application.port.ProfileSkillFiles;
import com.bifos.assistant.agent.application.port.ReservedProfileNames;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentIntroduction;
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
    @DisplayName("플러그인이 모두 빠진 전문 에이전트만 쓸 수 없다고 보고, 기본 비서와 올린 스킬이 남은 에이전트는 아니다")
    void marksOnlySpecialistsWithNothingLeft() {
        Agent train = agent(1L, "train");
        Agent primary = agent(2L, "dad");
        Agent skilled = agent(3L, "skilled");
        when(connectorNames.readyConnectors(anyCollection())).thenReturn(Map.of());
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


    @Test
    @DisplayName("위임 판단에서 예전 기본 소개만 플러그인 설명으로 읽고 직접 고친 소개와 기본 비서의 소개는 보존한다")
    void replacesOnlyLegacySpecialistDescriptionForDelegation() {
        Agent specialist = agent(1L, "old");
        Agent custom = agent(2L, "custom");
        Agent primary = agent(3L, "primary");
        Agent multiple = agent(4L, "multiple");
        ReadyConnector notes = new ReadyConnector("메모", "메모 일을 맡아요", "메모 검색과 일별 정리를 맡아요");
        specialist.changeIntroduction(AgentIntroduction.of("메모 담당", notes.legacyDescription(), null, null));
        custom.changeIntroduction(AgentIntroduction.of("내 메모", "회의 기록을 챙겨요", null, null));
        primary.changeIntroduction(AgentIntroduction.of("비서", notes.legacyDescription(), null, null));
        multiple.changeIntroduction(AgentIntroduction.of("여러 일 담당", notes.legacyDescription(), null, null));
        when(connectorNames.readyConnectors(anyCollection())).thenReturn(Map.of(
            specialist.id(), List.of(notes), custom.id(), List.of(notes), primary.id(), List.of(notes),
            multiple.id(), List.of(notes, new ReadyConnector("일정", "일정 일을 맡아요", "일정을 정리해요"))));
        when(reservedProfiles.reservedByPerson("primary")).thenReturn(true);

        Map<Long, AgentCapabilities> read = reader.read(List.of(specialist, custom, primary, multiple));

        assertThat(read.get(specialist.id()).delegationDescription(specialist.description())).isEqualTo(notes.defaultDescription());
        assertThat(specialist.description()).isEqualTo(notes.legacyDescription());
        assertThat(read.get(custom.id()).delegationDescription(custom.description())).isEqualTo(custom.description());
        assertThat(read.get(primary.id()).delegationDescription(primary.description())).isEqualTo(primary.description());
        assertThat(read.get(multiple.id()).delegationDescription(multiple.description())).isEqualTo(multiple.description());
    }
}
