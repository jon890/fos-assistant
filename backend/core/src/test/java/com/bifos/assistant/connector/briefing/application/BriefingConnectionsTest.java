package com.bifos.assistant.connector.briefing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.ConnectorVerifier;
import com.bifos.assistant.connector.connection.application.dto.ConnectionUsed;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.json.JsonMapper;

class BriefingConnectionsTest {
    private static final Instant REVISION = Instant.parse("2026-12-25T00:00:00Z");

    private final ConnectorVerifier verifier = mock(ConnectorVerifier.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ConnectorConnection connection = mock(ConnectorConnection.class);
    private final ConnectorManifest manifest = mock(ConnectorManifest.class);
    private final BriefingConnections connections = new BriefingConnections(
        mock(ConnectorConnectionRepository.class), mock(ConnectorBindingRepository.class), verifier, mock(ConnectorManifests.class), events);
    private final CallResult lines = CallResult.success(JsonMapper.builder().build().readTree("{\"lines\":[]}"));


    @BeforeEach
    void setUp() {
        when(connection.id()).thenReturn(7L);
        when(connection.updatedAt()).thenReturn(REVISION);
    }


    @Test
    @DisplayName("브리핑의 줄 도구가 성공하면 그 연결을 썼다고 알린다")
    void successfulBriefingIsUse() {
        when(verifier.briefing(connection, manifest)).thenReturn(lines);

        assertThat(connections.call(connection, manifest)).isSameAs(lines);

        verify(events).publishEvent(new ConnectionUsed(7L, REVISION));
    }


    @Test
    @DisplayName("브리핑의 줄 도구가 실패하면 사용으로 알리지 않는다")
    void failedBriefingIsNotUse() {
        when(verifier.briefing(connection, manifest)).thenReturn(CallResult.failure(ConnectorCallError.UNAVAILABLE));

        assertThat(connections.call(connection, manifest).ok()).isFalse();

        verifyNoInteractions(events);
    }


    @Test
    @DisplayName("브리핑의 줄 도구가 연결이 거절돼 사람에게 넘기면 사용으로 알리지 않는다")
    void handedOffBriefingIsNotUse() {
        CallResult stopped = CallResult.success(JsonMapper.builder().build().readTree(
            "{\"status\":\"HUMAN_ACTION_REQUIRED\",\"handoff\":{\"code\":\"TOKEN_REJECTED\",\"need\":\"connection\"}}"));
        when(verifier.briefing(connection, manifest)).thenReturn(stopped);

        assertThat(connections.call(connection, manifest)).isSameAs(stopped);

        verifyNoInteractions(events);
    }


    @Test
    @DisplayName("사용을 알리지 못해도 받은 브리핑 줄은 그대로 쓴다")
    void publishingFailureKeepsLines() {
        when(verifier.briefing(connection, manifest)).thenReturn(lines);
        doThrow(new IllegalStateException("listener")).when(events).publishEvent(any(Object.class));

        assertThat(connections.call(connection, manifest)).isSameAs(lines);
    }
}
