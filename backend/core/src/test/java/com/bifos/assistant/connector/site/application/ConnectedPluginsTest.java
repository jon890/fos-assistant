package com.bifos.assistant.connector.site.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.ConnectorAttachRetries;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.site.application.dto.ConnectorReadiness;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 붙은 에이전트가 여럿일 때 어느 바인딩으로 플러그인을 쓸 수 있는지 정하는가를 본다. */
class ConnectedPluginsTest {

    private static final Instant NOW = Instant.parse("2026-12-03T00:00:00Z");
    private static final Consumer<ConnectorBinding> READY = binding -> binding.ready(NOW);
    private static final Consumer<ConnectorBinding> PREPARING = binding -> binding.scheduleApply(NOW.plusSeconds(60));
    private static final Consumer<ConnectorBinding> FAILED = binding -> binding.markApplyFailed(NOW);
    /** 설치 호출이 실패해 아무도 이어 보내지 않는다. */
    private static final Consumer<ConnectorBinding> STALLED = binding -> {
    };
    private final ConnectorConnectionRepository connections = mock(ConnectorConnectionRepository.class);
    private final ConnectorBindingRepository bindings = mock(ConnectorBindingRepository.class);
    private final ConnectorAttachRetries retries = mock(ConnectorAttachRetries.class);
    private final ConnectedPlugins plugins = new ConnectedPlugins(connections, bindings, retries, Clock.fixed(NOW, ZoneOffset.UTC));
    private final ConnectorConnection connection = mock(ConnectorConnection.class);


    private ConnectorBinding bound(Long agentId, Consumer<ConnectorBinding> state) {
        Agent agent = mock(Agent.class);
        when(agent.id()).thenReturn(agentId);
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "gmail", NOW);
        state.accept(binding);
        return binding;
    }


    /** 에이전트 1번이 쓰려던 플러그인의 준비 상태다. */
    private ConnectorReadiness readiness(ConnectorBinding... bound) {
        return readiness(ConnectionStatus.READY, bound);
    }


    private ConnectorReadiness readiness(ConnectionStatus status, ConnectorBinding... bound) {
        when(connection.status()).thenReturn(status);
        when(connection.id()).thenReturn(9L);
        when(connections.findByUserIdAndConnectorId(7L, "gmail")).thenReturn(Optional.of(connection));
        when(bindings.findByConnectionId(9L)).thenReturn(List.of(bound));
        return plugins.readinessOf(7L, "gmail", 1L);
    }


    @Test
    @DisplayName("카드를 띄운 에이전트에 붙어 있으면 다른 에이전트가 이미 쓸 수 있어도 그 에이전트의 준비를 기다린다")
    void ownBindingDecides() {
        assertThat(readiness(bound(1L, PREPARING), bound(2L, READY))).isEqualTo(ConnectorReadiness.PREPARING);
        assertThat(readiness(bound(1L, READY), bound(2L, PREPARING))).isEqualTo(ConnectorReadiness.USABLE);
    }


    @Test
    @DisplayName("전문 에이전트에만 붙었으면 그 가운데 하나라도 쓸 수 있을 때 쓸 수 있고, 준비 중인 것이 남았으면 기다린다")
    void specialistBindingsDecideTogether() {
        assertThat(readiness(bound(2L, FAILED), bound(3L, READY))).isEqualTo(ConnectorReadiness.USABLE);
        assertThat(readiness(bound(2L, FAILED), bound(3L, PREPARING))).isEqualTo(ConnectorReadiness.PREPARING);
    }


    @Test
    @DisplayName("실패 표시가 있거나 설치가 멈춰 이어 보낼 작업이 없으면 실패다")
    void failedAndStalled() {
        assertThat(readiness(bound(1L, FAILED))).isEqualTo(ConnectorReadiness.FAILED);
        assertThat(readiness(bound(1L, STALLED))).isEqualTo(ConnectorReadiness.FAILED);
    }


    @Test
    @DisplayName("연결은 됐는데 붙은 곳이 없으면 아직 붙지 않은 것이고, 서버가 붙이기를 그만뒀으면 실패다")
    void connectedWithoutBinding() {
        assertThat(readiness()).isEqualTo(ConnectorReadiness.UNATTACHED);

        when(retries.gaveUp(7L, "gmail")).thenReturn(true);
        assertThat(readiness()).isEqualTo(ConnectorReadiness.FAILED);
    }


    @Test
    @DisplayName("사용자가 연결을 끊었을 때만 없어진 것이다")
    void disconnectedIsGone() {
        assertThat(readiness(ConnectionStatus.DISCONNECTED)).isEqualTo(ConnectorReadiness.GONE);
    }


    @Test
    @DisplayName("에이전트에 붙어 있어도 연결 확인이 실패해 연결이 준비 안 됨이면 쓸 수 있다고 보지 않는다. 다른 에이전트에만 붙었을 때도 같다")
    void unverifiedConnectionIsNotUsable() {
        assertThat(readiness(ConnectionStatus.PENDING, bound(1L, READY))).isEqualTo(ConnectorReadiness.UNVERIFIED);
        assertThat(readiness(ConnectionStatus.PENDING, bound(2L, READY))).isEqualTo(ConnectorReadiness.UNVERIFIED);
        assertThat(readiness(ConnectionStatus.PENDING, bound(1L, PREPARING))).isEqualTo(ConnectorReadiness.PREPARING);
    }


    @Test
    @DisplayName("첫 설치가 실패했어도 서버가 다시 붙일 예정이면 실패로 알리지 않고 기다린다")
    void scheduledRetryIsPreparing() {
        ConnectorBinding stalled = bound(1L, STALLED);
        when(retries.scheduled(stalled, NOW)).thenReturn(true);

        assertThat(readiness(stalled)).isEqualTo(ConnectorReadiness.PREPARING);
    }
}
