package com.bifos.assistant.connector.connection.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConnectorBindingLookupTest {

    @Test
    @DisplayName("기본 비서와 다른 사용자의 담당, 여러 연결을 맡는 담당은 플러그인 전용 요령을 받지 않는다")
    void requiresManagedPrivateAgentAndSingleMatchingConnection() {
        var bindings = mock(ConnectorBindingRepository.class);
        var lookup = new ConnectorBindingLookup(bindings, null, null);
        var binding = mock(ConnectorBinding.class);
        var agent = mock(Agent.class);
        var connection = mock(ConnectorConnection.class);
        when(bindings.findByAgentId(8L)).thenReturn(List.of(binding));
        when(binding.agent()).thenReturn(agent);
        when(binding.connection()).thenReturn(connection);
        when(agent.visibility()).thenReturn(AgentVisibility.PRIVATE);
        when(agent.ownerUserId()).thenReturn(7L);
        when(connection.userId()).thenReturn(7L);
        when(connection.connectorId()).thenReturn("store");

        assertThat(lookup.dedicatedTo(7L, 8L, "store")).isFalse();
        when(agent.profileManaged()).thenReturn(true);
        assertThat(lookup.dedicatedTo(7L, 8L, "store")).isTrue();
        assertThat(lookup.dedicatedTo(7L, 8L, "other")).isFalse();
        assertThat(lookup.dedicatedTo(9L, 8L, "store")).isFalse();
        when(bindings.findByAgentId(8L)).thenReturn(List.of(binding, mock(ConnectorBinding.class)));
        assertThat(lookup.dedicatedTo(7L, 8L, "store")).isFalse();
    }
}
