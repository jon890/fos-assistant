package com.bifos.assistant.connector.connection.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.proactive.check.application.port.CheckPlugins.Attached;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConnectorBindingLookupTest {
    private final ConnectorBindingRepository bindings = mock(ConnectorBindingRepository.class);
    private final ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
    private final ConnectorBindingLookup lookup = new ConnectorBindingLookup(bindings, mock(ConnectorConnectionRepository.class), catalog);


    @Test
    @DisplayName("에이전트에 붙은 플러그인의 id 와 카탈로그의 이름을 id 순으로 주고, 카탈로그에 없으면 id 를 이름으로 준다")
    void listsAttachedPlugins() {
        ConnectorManifest notes = mock(ConnectorManifest.class);
        when(notes.title()).thenReturn("메모");
        List<ConnectorBinding> attached = List.of(binding("removed"), binding("notes"));
        when(bindings.findByAgentId(2L)).thenReturn(attached);
        when(catalog.find("notes")).thenReturn(Optional.of(notes));
        when(catalog.find("removed")).thenReturn(Optional.empty());

        assertThat(lookup.attachedTo(2L)).containsExactly(new Attached("notes", "메모"), new Attached("removed", "removed"));
        assertThat(lookup.attachedTo(3L)).isEmpty();
    }


    @Test
    @DisplayName("카탈로그를 읽지 못해도 실패하지 않고 id 를 이름으로 준다")
    void survivesUnreadableCatalog() {
        List<ConnectorBinding> attached = List.of(binding("notes"));
        when(bindings.findByAgentId(2L)).thenReturn(attached);
        when(catalog.find("notes")).thenThrow(new IllegalStateException("catalog down"));

        assertThat(lookup.attachedTo(2L)).containsExactly(new Attached("notes", "notes"));
    }


    private static ConnectorBinding binding(String connectorId) {
        ConnectorConnection connection = mock(ConnectorConnection.class);
        when(connection.connectorId()).thenReturn(connectorId);
        ConnectorBinding binding = mock(ConnectorBinding.class);
        when(binding.connection()).thenReturn(connection);
        return binding;
    }
}
