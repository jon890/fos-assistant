package com.bifos.assistant.connector;

import org.springframework.test.util.ReflectionTestUtils;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.secret.application.ConnectorBindingValues;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorField;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorRequestValues;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.BindValues;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 등록, 확인, 해제, 설치, 실행 밖 호출이 연결 값을 암호문 칸에서 다루는지 본다(docs/features/platform/user-secret-store/design.md 의 「값 보관」,
 * 「등록과 해제」, 「Control Plane 이 부르는 경로」). 대시보드는 대역이다.
 */
@BackendIntegrationTest
@OverrideProperties("assistant.browser.gateway-base-url=http://cp.example.test/internal/browser-gateway")
class ConnectorSecretsRegistrationTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    private static final String VALUES_URL = "http://cp.example.test/internal/connector-values";
    private static final String DEMO = "demo-notes";
    private static final String REMOTE = "remote-notes";
    private static final String LEGACY = "legacy-notes";
    private static final String TOKEN = "synthetic-token-0001";
    private static final String NEW_TOKEN = "synthetic-token-0002";

    @Autowired
    ConnectorConnectionService service;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    ConnectorSecretStore secrets;

    @Autowired
    ConnectorBindingValues requestValues;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HermesConnectorClient connector;


    @BeforeEach
    void setUp() {
        when(connector.readCatalog()).thenReturn(List.of(
            manifest(DEMO, "demo", ConnectorManifest.TRANSPORT_LOCAL),
            manifest(REMOTE, "remote", ConnectorManifest.TRANSPORT_REMOTE),
            manifest(LEGACY, "legacy", null)));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class))).thenReturn(CallResult.success(MAPPER.readTree("{}")));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class), nullable(String.class)))
            .thenReturn(CallResult.success(MAPPER.readTree("{}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class), isNull(), anyBoolean(),
            any(BindValues.class))).thenReturn(new InstallResult(false, false));
        when(connector.unbindConnector(anyString(), anyString(), nullable(String.class))).thenReturn(new InstallResult(false, false));
        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of("list_scopes")));
    }


    @AfterEach
    void tearDown() {
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("로컬 플러그인의 등록은 값을 원문이 아닌 암호문 칸에 쓰고 보관 파일을 쓰지 않는다")
    void registrationSealsValuesWithoutVault() {
        CurrentUser user = user();

        service.register(user, DEMO, Map.of("token", TOKEN));

        ConnectorConnection stored = stored(user, DEMO);
        String sealed = jdbc.queryForObject("SELECT secrets_sealed FROM connector_connection WHERE id = ?", String.class, stored.id());
        assertThat(sealed).isNotBlank().doesNotContain(TOKEN);
        assertThat(secrets.open(stored)).contains(Map.of("token", TOKEN));
        assertThat(stored.vaultStored()).isFalse();
        assertThat(jdbc.queryForObject("SELECT fields FROM connector_connection WHERE id = ?", String.class, stored.id()))
            .doesNotContain(TOKEN);
        verify(connector, never()).putVault(anyString(), anyString(), anyMap());
    }


    @Test
    @DisplayName("값을 바꾸면 암호문이 바뀌고, 붙은 로컬 바인딩은 값 대신 값 받기 주소로 설치한다")
    void replacingValuesReinstallsLocalBindingWithValuesUrl() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));
        Agent agent = agent(user);
        readyBinding(agent, stored(user, DEMO), "demo");

        service.register(user, DEMO, Map.of("token", NEW_TOKEN));

        assertThat(secrets.open(stored(user, DEMO))).contains(Map.of("token", NEW_TOKEN));
        verify(connector, timeout(5000)).bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), isNull(), isNull(),
            eq(false), eq(new BindValues(VALUES_URL, null)));
    }


    @Test
    @DisplayName("아직 옮기지 않은 연결을 다시 등록하면 붙은 바인딩을 값 받기 주소로 다시 설치하고, 남은 보관 파일은 옮기기 대상으로 둔다")
    void reregisteringLegacyConnectionReinstallsWithValuesUrl() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));
        long id = stored(user, DEMO).id();
        jdbc.update("UPDATE connector_connection SET secrets_sealed = NULL, secrets_key_id = NULL, vault_stored = TRUE WHERE id = ?", id);
        Agent agent = agent(user);
        readyBinding(agent, stored(user, DEMO), "demo");

        service.register(user, DEMO, Map.of("token", NEW_TOKEN));

        assertThat(secrets.open(stored(user, DEMO))).contains(Map.of("token", NEW_TOKEN));
        assertThat(stored(user, DEMO).vaultStored()).isTrue();
        assertThat(connections.findMigrationCandidates(ConnectionStatus.DISCONNECTED)).contains(id);
        verify(connector, timeout(5000)).bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), isNull(), isNull(),
            eq(false), eq(new BindValues(VALUES_URL, null)));
        verify(connector, never()).bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), nullable(String.class));
    }


    @Test
    @DisplayName("원격 플러그인의 바인딩은 푼 값을 설치 본문에 넣는다")
    void remoteBindingCarriesValues() {
        CurrentUser user = user();
        service.register(user, REMOTE, Map.of("token", TOKEN));
        Agent agent = agent(user);
        readyBinding(agent, stored(user, REMOTE), "remote");

        service.register(user, REMOTE, Map.of("token", NEW_TOKEN));

        verify(connector, timeout(5000)).bindConnector(eq(agent.hermesProfile()), eq(REMOTE), anyString(), anyString(), isNull(), isNull(),
            eq(false), eq(new BindValues(null, Map.of("token", NEW_TOKEN))));
    }


    @Test
    @DisplayName("카탈로그가 방식을 알려 주지 않는 옛 대시보드면 암호문 없이 지금처럼 보관 파일에만 쓰고 보관 파일로 설치한다")
    void legacyDashboardKeepsVault() {
        CurrentUser user = user();

        service.register(user, LEGACY, Map.of("token", TOKEN));

        verify(connector).putVault(stored(user, LEGACY).vault(), LEGACY, Map.of("token", TOKEN));
        assertThat(stored(user, LEGACY).vaultStored()).isTrue();
        assertThat(secrets.open(stored(user, LEGACY))).isEmpty();
        assertThat(requestValues.forBinding("p", LEGACY)).isEmpty();
    }


    @Test
    @DisplayName("연결 확인은 암호문의 값을 본문에 넣어 확인 도구를 부르고, 해제는 두 칸을 비운다")
    void checkUsesSealedValuesAndDisconnectClearsThem() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));

        service.check(user, DEMO);
        service.disconnect(user, DEMO);

        verify(connector).call(DEMO, "list_scopes", Map.of("token", TOKEN), null, null);
        Map<String, Object> row = jdbc.queryForMap(
            "SELECT secrets_sealed, secrets_key_id FROM connector_connection WHERE id = ?", stored(user, DEMO).id());
        assertThat(row.values()).containsOnlyNulls();
    }


    @Test
    @DisplayName("실행 밖 호출은 그 profile 에 붙은 연결의 값을 받고, 옮기기 전 연결은 값 없이 보낸다")
    void outOfRunCallsGetBoundValues() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));
        Agent agent = agent(user);
        readyBinding(agent, stored(user, DEMO), "demo");

        Optional<ConnectorRequestValues> found = requestValues.forBinding(agent.hermesProfile(), DEMO);

        assertThat(found).hasValueSatisfying(values -> {
            assertThat(values.values()).isEqualTo(Map.of("token", TOKEN));
            assertThat(values.oauthTokenUrl()).isNull();
            assertThat(values.toString()).doesNotContain(TOKEN);
        });
        assertThat(requestValues.forBinding("no-such-profile", DEMO)).isEmpty();
    }


    @Test
    @DisplayName("KEK 를 쓸 수 없으면 확인 도구를 부르기 전에 SECRET_STORE_UNAVAILABLE 로 끝나고 연결 줄을 만들지 않는다")
    void unavailableKeyRefusesRegistrationBeforeVerifying() {
        CurrentUser user = user();
        OwnedTextCipher disabled = mock(OwnedTextCipher.class);
        when(disabled.enabled()).thenReturn(false);
        Object original = ReflectionTestUtils.getField(service, "secrets");
        ReflectionTestUtils.setField(service, "secrets", new ConnectorSecretStore(disabled, connections));
        try {
            assertThatThrownBy(() -> service.register(user, DEMO, Map.of("token", TOKEN))).isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SECRET_STORE_UNAVAILABLE));
        } finally {
            ReflectionTestUtils.setField(service, "secrets", original);
        }

        assertThat(connections.findByUserIdAndConnectorId(user.id(), DEMO)).isEmpty();
        verify(connector, never()).call(anyString(), anyString(), anyMap(), nullable(String.class));
        verify(connector, never()).putVault(anyString(), anyString(), anyMap());
    }


    @Test
    @DisplayName("오래된 엔티티를 저장해도 전용 update 로 쓴 암호문을 덮지 않는다")
    void staleEntitySaveKeepsSealedValues() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));
        ConnectorConnection stale = stored(user, DEMO);
        service.register(user, DEMO, Map.of("token", NEW_TOKEN));

        stale.recordUndeclaredTools(3);
        connections.save(stale);

        assertThat(secrets.open(stored(user, DEMO))).contains(Map.of("token", NEW_TOKEN));
    }


    private static ConnectorManifest manifest(String id, String server, String transport) {
        return new ConnectorManifest(
            id, "검사용", "", List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)), "list_scopes", server, 1,
            List.of(), List.of(), null, false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null, null, false, transport);
    }


    private void readyBinding(Agent agent, ConnectorConnection connection, String server) {
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, server, NOW);
        binding.installed(false, NOW);
        binding.ready(NOW);
        bindings.save(binding);
    }


    private ConnectorConnection stored(CurrentUser user, String connectorId) {
        return connections.findByUserIdAndConnectorId(user.id(), connectorId).orElseThrow();
    }


    private Agent agent(CurrentUser owner) {
        String code = "secret-" + UUID.randomUUID().toString().substring(0, 12);
        return agents.save(Agent.of(code, code, "profile-" + code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id()));
    }


    private CurrentUser user() {
        String suffix = UUID.randomUUID().toString();
        AppUser saved = users.save(AppUser.of("secret-" + suffix + "@example.com", suffix, 1L, UserRole.MEMBER));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }
}
