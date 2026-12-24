package com.bifos.assistant.connector.connection.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 저장한 값의 사본이 에이전트 설정에 남는 연결을 가린다(docs/features/connectors/connection-explain/spec.md 의 REQ3). */
class ConnectionSecretCopiesTest {
    private static final CurrentUser OWNER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final String DEMO = "demo-notes";
    private static final List<ConnectorField> KEY = List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null));
    private static final ConnectorRemote SERVER = new ConnectorRemote(
        "https://remote.example.test/mcp", List.of(new ConnectorRemote.Header("Authorization", "Bearer ", "token")));

    private final ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
    private final ConnectorConnectionRepository connections = mock(ConnectorConnectionRepository.class);
    private final ConnectionSecretCopies copies = new ConnectionSecretCopies(catalog, connections);


    @Test
    @DisplayName("로컬 플러그인과 값이 없는 원격 플러그인은 사본이 없고, 중계하지 못하는 원격 플러그인은 사본이 남는다")
    void onlyRemoteThatCannotRelayCopies() {
        declare(ConnectorManifest.TRANSPORT_LOCAL, KEY, null);
        assertThat(copies.copied(OWNER, DEMO)).as("로컬").isFalse();
        declare(ConnectorManifest.TRANSPORT_REMOTE, List.of(), null);
        assertThat(copies.copied(OWNER, DEMO)).as("값 없는 원격").isFalse();
        declare(ConnectorManifest.TRANSPORT_REMOTE, KEY, null);
        assertThat(copies.copied(OWNER, DEMO)).as("중계하지 못하는 원격").isTrue();
    }


    @Test
    @DisplayName("중계하는 원격 플러그인은 사본이 없지만 중계 목록을 받기 전에 저장한 연결은 다시 등록할 때까지 사본이 남는다")
    void relayedCopiesOnlyUntilRelayToolsRecorded() {
        declare(ConnectorManifest.TRANSPORT_REMOTE, KEY, SERVER);
        assertThat(copies.copied(OWNER, DEMO)).as("연결하기 전").isFalse();

        Instant now = Instant.parse("2026-12-24T00:00:00Z");
        ConnectorConnection stored = ConnectorConnection.pending(OWNER.id(), DEMO, now);
        stored.connected(new ConnectionFields(Map.of(), Map.of()), now, true);
        when(connections.findByUserIdAndConnectorId(OWNER.id(), DEMO)).thenReturn(Optional.of(stored));
        assertThat(copies.copied(OWNER, DEMO)).as("중계 목록이 없는 옛 연결").isTrue();

        stored.recordRelayTools("[]");
        assertThat(copies.copied(OWNER, DEMO)).as("중계 목록을 받은 연결").isFalse();
    }


    @Test
    @DisplayName("플러그인 선언을 알 수 없으면 사본이 있다고 답한다")
    void unknownDeclarationCountsAsCopied() {
        when(catalog.find(DEMO)).thenReturn(Optional.empty()).thenThrow(new IllegalStateException("dashboard down"));

        assertThat(copies.copied(OWNER, DEMO)).as("카탈로그에 없음").isTrue();
        assertThat(copies.copied(OWNER, DEMO)).as("읽지 못함").isTrue();
    }


    private void declare(String transport, List<ConnectorField> fields, ConnectorRemote remote) {
        when(catalog.find(DEMO)).thenReturn(Optional.of(new ConnectorManifest(
            DEMO, "검사용 메모", "", fields, "check", "demo", 2, List.of(), List.of(), ConnectorAppearance.NONE,
            false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null, null, false, transport, remote)));
    }
}
