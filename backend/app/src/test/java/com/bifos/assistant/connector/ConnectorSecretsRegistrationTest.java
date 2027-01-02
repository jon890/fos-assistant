package com.bifos.assistant.connector;

import org.springframework.test.util.ReflectionTestUtils;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.domain.ConnectorTransport;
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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.reset;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.secret.application.ConnectorBindingValues;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.RelayTools;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import org.mockito.ArgumentCaptor;
import com.bifos.assistant.connector.connection.application.port.ConnectorRelayProbe;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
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
    /** 칸도 단추도 없이 도구만 선언한 원격 플러그인이다. */
    private static final String OPEN_REMOTE = "open-remote";
    private static final String BARE_REMOTE = "bare-remote";
    private static final String UNDECLARED_REMOTE = "undeclared-remote";
    private static final String GUARDED_REMOTE = "guarded-remote";
    private static final String SNAPSHOT = "{\"v\":1,\"initialize\":{},\"tools\":{\"tools\":[]}}";
    private static final ConnectorRemote REMOTE_SERVER = new ConnectorRemote("https://remote.example.test/mcp",
        List.of(new ConnectorRemote.Header("Authorization", "Bearer ", "token")));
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

    @Autowired
    ConnectorRelayProbe relayProbe;

    @Autowired
    ConnectorManifests manifests;

    @Autowired
    ConnectorBindingService bindingService;


    @BeforeEach
    void setUp() {
        when(connector.readCatalog()).thenReturn(List.of(
            manifest(DEMO, "demo", ConnectorTransport.LOCAL),
            remoteManifest(REMOTE, "remote", true), remoteManifest(BARE_REMOTE, "bare", false),
            new ConnectorManifest(UNDECLARED_REMOTE, "검사용", "", List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null,
                null)), "list_scopes", "undeclared", 1, List.of(), List.of(), null, false, false, null, null, null, null, null, null, null,
                null, List.of(), List.of(), null, null, false, ConnectorTransport.REMOTE),
            new ConnectorManifest(GUARDED_REMOTE, "검사용", "", List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null,
                null)), "read", "guarded", 2, List.of(new ConnectorTool("search", "READ", "none", null, null),
                    new ConnectorTool("read", "READ", "none", null, null)),
                List.of(), null, false, false, null, null, null, null, null, null,
                null, null, List.of(), List.of(), null, null, false, ConnectorTransport.REMOTE, REMOTE_SERVER),
            new ConnectorManifest(OPEN_REMOTE, "검사용", "", List.of(), null, "open", 2,
                List.of(new ConnectorTool("search", "READ", "none", null, null)), List.of(), null, false, false, null, null, null, null, null,
                null, null, null, List.of(), List.of(), null, null, false, ConnectorTransport.REMOTE,
                new ConnectorRemote("https://remote.example.test/mcp", List.of(), true)),
            manifest(LEGACY, "legacy", null)));
        reset(relayProbe);
        when(relayProbe.snapshot(manifestOf(REMOTE), anyMap(), isNull())).thenReturn(Optional.of(SNAPSHOT));
        when(relayProbe.snapshot(manifestOf(GUARDED_REMOTE), anyMap(), isNull())).thenReturn(Optional.of(SNAPSHOT));
        when(relayProbe.snapshot(manifestOf(OPEN_REMOTE), anyMap(), isNull())).thenReturn(Optional.of(SNAPSHOT));
        when(connector.call(anyString(), anyString(), anyMap())).thenReturn(CallResult.success(MAPPER.readTree("{}")));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(MAPPER.readTree("{}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(new InstallResult(false, false));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), isNull(), anyBoolean(),
            any(BindValues.class))).thenReturn(new InstallResult(false, false));
        when(connector.unbindConnector(anyString(), anyString(), nullable(String.class))).thenReturn(new InstallResult(false, false));
        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of("list_scopes")));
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
        verify(connector, timeout(5000)).bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), isNull(),
            eq(false), eq(new BindValues(VALUES_URL, null)));
    }


    @Test
    @DisplayName("값 받기 주소로 붙은 바인딩은 값을 바꿔 다시 설치해도 바뀐 것이 없다는 답이면 그 자리에서 확인해 READY 로 남는다")
    void replacingValuesKeepsUnchangedLocalBindingReady() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));
        Agent agent = agent(user);
        long bindingId = readyBinding(agent, stored(user, DEMO), "demo");

        service.register(user, DEMO, Map.of("token", NEW_TOKEN));

        ConnectorBinding binding = bindings.findById(bindingId).orElseThrow();
        assertThat(binding.status()).isEqualTo(BindingStatus.READY);
        assertThat(binding.restartRequired()).isFalse();
        verify(connector).probe(agent.hermesProfile(), "demo");
    }


    @Test
    @DisplayName("재시작 대기인 바인딩은 값을 바꿔 다시 설치해 바뀐 것이 없다는 답을 받아도 확인하지 않고 재시작 대기로 남는다")
    void replacingValuesKeepsRestartWait() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));
        Agent agent = agent(user);
        ConnectorBinding waiting = ConnectorBinding.pending(agent, stored(user, DEMO), "demo", NOW);
        waiting.installed(true, NOW);
        long bindingId = bindings.save(waiting).id();

        service.register(user, DEMO, Map.of("token", NEW_TOKEN));

        ConnectorBinding binding = bindings.findById(bindingId).orElseThrow();
        assertThat(binding.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(binding.restartRequired()).isTrue();
        verify(connector, never()).probe(agent.hermesProfile(), "demo");
    }


    @Test
    @DisplayName("반영 예정이 남은 바인딩은 값을 바꿔 다시 설치해 바뀐 것이 없다는 답을 받아도 확인하지 않고 그 예정을 둔다")
    void replacingValuesKeepsScheduledApply() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));
        Agent agent = agent(user);
        Instant due = Instant.parse("2099-01-01T00:00:00Z");
        ConnectorBinding scheduled = ConnectorBinding.pending(agent, stored(user, DEMO), "demo", NOW);
        scheduled.installed(false, NOW);
        scheduled.scheduleApply(due);
        long bindingId = bindings.save(scheduled).id();

        service.register(user, DEMO, Map.of("token", NEW_TOKEN));

        ConnectorBinding binding = bindings.findById(bindingId).orElseThrow();
        assertThat(binding.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(binding.applyDueAt()).isEqualTo(due);
        verify(connector, never()).probe(agent.hermesProfile(), "demo");
    }


    @Test
    @DisplayName("보관 파일에만 값을 쓴 옛 연결을 다시 등록하면 암호문 칸에 쓰고 붙은 바인딩을 값 받기 주소로 다시 설치한다")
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
        assertThat(stored(user, DEMO).valuesInBody()).isTrue();
        verify(connector, timeout(5000)).bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString(), isNull(),
            eq(false), eq(new BindValues(VALUES_URL, null)));
        verify(connector, never()).bindConnector(eq(agent.hermesProfile()), eq(DEMO), anyString(), anyString());
    }


    @Test
    @DisplayName("칸 있는 원격 플러그인의 등록은 마지막 목록을 쓰고, 붙은 바인딩은 값 대신 그 바인딩의 중계 주소로 설치한다")
    void remoteBindingUsesRelayUrl() {
        CurrentUser user = user();
        service.register(user, REMOTE, Map.of("token", TOKEN));
        Agent agent = agent(user);
        long bindingId = readyBinding(agent, stored(user, REMOTE), "remote");

        service.register(user, REMOTE, Map.of("token", NEW_TOKEN));

        assertThat(RelayTools.sameContent(stored(user, REMOTE).relayTools(), SNAPSHOT)).isTrue();
        verify(relayProbe).snapshot(manifestOf(REMOTE), eq(Map.of("token", NEW_TOKEN)), isNull());
        ArgumentCaptor<BindValues> bound = ArgumentCaptor.forClass(BindValues.class);
        verify(connector, timeout(5000)).bindConnector(eq(agent.hermesProfile()), eq(REMOTE), anyString(), anyString(), isNull(),
            eq(false), bound.capture());
        assertThat(bound.getValue().values()).isNull();
        assertThat(bound.getValue().relayUrl()).matches("http://cp\\.example\\.test/internal/connector-relay/r" + bindingId + "\\.[A-Za-z0-9_-]{43}");
    }


    @Test
    @DisplayName("마지막 목록이 없는 옛 원격 연결에 붙이는 바인딩은 연결 확인이나 다시 등록이 목록을 쓸 때까지 값으로 설치한다")
    void remoteWithoutLastListKeepsValueInstall() {
        CurrentUser user = user();
        service.register(user, REMOTE, Map.of("token", TOKEN));
        jdbc.update("UPDATE connector_connection SET relay_tools = NULL WHERE id = ?", stored(user, REMOTE).id());
        Agent agent = agent(user);

        bindingService.bind(user, agent.code(), REMOTE);

        verify(connector, timeout(5000)).bindConnector(eq(agent.hermesProfile()), eq(REMOTE), anyString(), anyString(), isNull(),
            eq(false), eq(new BindValues(null, Map.of("token", TOKEN))));
    }


    @Test
    @DisplayName("칸도 도구 선언도 없는 원격 플러그인은 중계하지 않아 마지막 목록을 받지 않고 빈 값으로 설치한다")
    void fieldlessRemoteIsNotRelayed() {
        CurrentUser user = user();
        service.register(user, BARE_REMOTE, Map.of());
        Agent agent = agent(user);
        readyBinding(agent, stored(user, BARE_REMOTE), "bare");

        service.register(user, BARE_REMOTE, Map.of());

        assertThat(stored(user, BARE_REMOTE).relayTools()).isNull();
        verify(relayProbe, never()).snapshot(manifestOf(BARE_REMOTE), anyMap(), isNull());
        verify(connector, timeout(5000)).bindConnector(eq(agent.hermesProfile()), eq(BARE_REMOTE), anyString(), anyString(),
            isNull(), eq(false), eq(new BindValues(null, Map.of())));
    }


    @Test
    @DisplayName("칸 없이 도구를 선언한 원격 플러그인은 서버의 도구 목록을 받아 연결되고 중계 주소로 설치한다")
    void fieldlessRemoteWithToolsConnectsByListing() {
        CurrentUser user = user();

        service.register(user, OPEN_REMOTE, Map.of());
        Agent agent = agent(user);
        readyBinding(agent, stored(user, OPEN_REMOTE), "open");
        service.register(user, OPEN_REMOTE, Map.of());

        assertThat(stored(user, OPEN_REMOTE).status()).isEqualTo(ConnectionStatus.READY);
        assertThat(stored(user, OPEN_REMOTE).relayTools()).isNotNull();
        verify(connector, never()).call(eq(OPEN_REMOTE), nullable(String.class), anyMap());
        verify(connector, timeout(5000)).bindConnector(eq(agent.hermesProfile()), eq(OPEN_REMOTE), anyString(), anyString(), isNull(),
            eq(false), argThat(values -> values != null && values.relayUrl() != null && values.values() == null));
    }


    @Test
    @DisplayName("칸 없는 원격 서버가 답하지 않으면 연결이 실패하고, 연결된 뒤의 확인이 실패하면 준비 중이 된다")
    void fieldlessRemoteFailsWhenTheServerDoesNotAnswer() {
        CurrentUser user = user();
        when(relayProbe.snapshot(manifestOf(OPEN_REMOTE), anyMap(), isNull())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.register(user, OPEN_REMOTE, Map.of())).isInstanceOf(ApiException.class);
        assertThat(connections.findByUserIdAndConnectorId(user.id(), OPEN_REMOTE)).isEmpty();

        when(relayProbe.snapshot(manifestOf(OPEN_REMOTE), anyMap(), isNull())).thenReturn(Optional.of(SNAPSHOT));
        service.register(user, OPEN_REMOTE, Map.of());
        when(relayProbe.snapshot(manifestOf(OPEN_REMOTE), anyMap(), isNull())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.check(user, OPEN_REMOTE)).isInstanceOf(ApiException.class);
        assertThat(stored(user, OPEN_REMOTE).status()).isEqualTo(ConnectionStatus.PENDING);
    }


    @Test
    @DisplayName("카탈로그가 원격 선언을 내지 않은 칸 있는 원격 플러그인은 중계하지 않아 등록과 확인이 원격 서버에 붙지 않고 값으로 설치한다")
    void remoteWithoutDeclarationIsNotRelayed() {
        CurrentUser user = user();
        service.register(user, UNDECLARED_REMOTE, Map.of("token", TOKEN));
        Agent agent = agent(user);
        readyBinding(agent, stored(user, UNDECLARED_REMOTE), "undeclared");

        service.check(user, UNDECLARED_REMOTE);

        assertThat(stored(user, UNDECLARED_REMOTE).status()).isEqualTo(ConnectionStatus.READY);
        assertThat(stored(user, UNDECLARED_REMOTE).relayTools()).isNull();
        verify(relayProbe, never()).snapshot(manifestOf(UNDECLARED_REMOTE), anyMap(), isNull());
        verify(connector, timeout(5000)).bindConnector(eq(agent.hermesProfile()), eq(UNDECLARED_REMOTE), anyString(), anyString(), isNull(), eq(false), eq(new BindValues(null, Map.of("token", TOKEN))));
    }


    @Test
    @DisplayName("원격 서버에 값과 함께 붙지 못하면 등록이 실패하고 암호문을 쓰지 않는다")
    void remoteRegistrationFailsWithoutSnapshot() {
        CurrentUser user = user();
        when(relayProbe.snapshot(manifestOf(REMOTE), anyMap(), isNull())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.register(user, REMOTE, Map.of("token", TOKEN))).isInstanceOfSatisfying(
            ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONNECTOR_UNAVAILABLE));

        assertThat(connections.findByUserIdAndConnectorId(user.id(), REMOTE)).isEmpty();
    }


    @Test
    @DisplayName("원격 연결의 확인은 마지막 목록을 새로 받아 쓰고, 받지 못하면 확인 실패다")
    void remoteCheckRefreshesSnapshot() {
        CurrentUser user = user();
        service.register(user, REMOTE, Map.of("token", TOKEN));
        String refreshed = "{\"v\":1,\"initialize\":{},\"tools\":{\"tools\":[{\"name\":\"search\"}]}}";
        when(relayProbe.snapshot(manifestOf(REMOTE), anyMap(), isNull())).thenReturn(Optional.of(refreshed));

        service.check(user, REMOTE);

        assertThat(RelayTools.sameContent(stored(user, REMOTE).relayTools(), refreshed)).isTrue();
        when(relayProbe.snapshot(manifestOf(REMOTE), anyMap(), isNull())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.check(user, REMOTE)).isInstanceOf(ApiException.class);
        assertThat(RelayTools.sameContent(stored(user, REMOTE).relayTools(), refreshed)).isTrue();
    }


    @Test
    @DisplayName("마지막 목록이 비어 있는 연결도 확인하면 받은 목록을 처음 쓴다")
    void checkStoresTheFirstList() {
        CurrentUser user = user();
        service.register(user, REMOTE, Map.of("token", TOKEN));
        jdbc.update("UPDATE connector_connection SET relay_tools = NULL WHERE id = ?", stored(user, REMOTE).id());

        service.check(user, REMOTE);

        assertThat(RelayTools.sameContent(stored(user, REMOTE).relayTools(), SNAPSHOT)).isTrue();
    }


    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    @DisplayName("연결 확인이나 다시 등록이 목록을 받는 사이 중계가 저장했으면, 어느 쪽 목록이 새것이든 두 목록에서 모두 열린 도구만 남는다")
    void overlappingRelayListKeepsWhatBothOpen(boolean again, boolean relayIsOlder) {
        CurrentUser user = user();
        service.register(user, GUARDED_REMOTE, Map.of("token", TOKEN));
        long id = stored(user, GUARDED_REMOTE).id();
        String older = relayTools(true);
        String newer = relayTools(false);
        when(relayProbe.snapshot(manifestOf(GUARDED_REMOTE), anyMap(), isNull())).thenAnswer(call -> {
            jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE id = ?", relayIsOlder ? older : newer, id);
            return Optional.of(relayIsOlder ? newer : older);
        }).thenReturn(Optional.of(older));

        if (again) {
            service.register(user, GUARDED_REMOTE, Map.of("token", NEW_TOKEN));
        } else {
            service.check(user, GUARDED_REMOTE);
        }

        assertThat(stored(user, GUARDED_REMOTE).status()).isEqualTo(ConnectionStatus.READY);
        assertThat(openTools(stored(user, GUARDED_REMOTE))).containsExactly("read");
        service.check(user, GUARDED_REMOTE);
        assertThat(openTools(stored(user, GUARDED_REMOTE))).containsExactly("search", "read");
        service.disconnect(user, GUARDED_REMOTE);
        assertThat(stored(user, GUARDED_REMOTE).relayTools()).isNull();
    }


    private static String relayTools(boolean searchMarked) {
        return "{\"v\":1,\"initialize\":{},\"tools\":{\"tools\":[{\"name\":\"search\",\"annotations\":{\"readOnlyHint\":" + searchMarked
            + "}},{\"name\":\"read\",\"annotations\":{\"readOnlyHint\":true}}]}}";
    }


    private List<String> openTools(ConnectorConnection connection) {
        ConnectorManifest manifest = manifests.find(GUARDED_REMOTE).orElseThrow();
        JsonNode tools = MAPPER.readTree(connection.relayTools()).path("tools");
        return manifest.tools().stream().map(ConnectorTool::name).filter(name -> RelayTools.callable(manifest, tools, name)).toList();
    }


    @Test
    @DisplayName("카탈로그가 방식을 알려 주지 않아도 보관 파일에 쓰지 않고 암호문 칸에 쓴다")
    void unknownTransportStillSeals() {
        CurrentUser user = user();

        service.register(user, LEGACY, Map.of("token", TOKEN));

        assertThat(stored(user, LEGACY).vaultStored()).isFalse();
        assertThat(secrets.open(stored(user, LEGACY))).contains(Map.of("token", TOKEN));
    }


    @Test
    @DisplayName("연결 확인은 암호문의 값을 본문에 넣어 확인 도구를 부르고, 해제는 두 칸을 비운다")
    void checkUsesSealedValuesAndDisconnectClearsThem() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));

        service.check(user, DEMO);
        service.disconnect(user, DEMO);

        verify(connector).call(DEMO, "list_scopes", Map.of("token", TOKEN), null);
        Map<String, Object> row = jdbc.queryForMap(
            "SELECT secrets_sealed, secrets_key_id FROM connector_connection WHERE id = ?", stored(user, DEMO).id());
        assertThat(row.values()).containsOnlyNulls();
    }


    @Test
    @DisplayName("실행 밖 호출은 그 profile 에 붙은 연결의 값을 받고, 암호문이 없는 옛 연결은 값 없이 보낸다")
    void outOfRunCallsGetBoundValues() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));
        Agent agent = agent(user);
        readyBinding(agent, stored(user, DEMO), "demo");

        Optional<ConnectorRequestValues> found = requestValues.forBinding(agent.hermesProfile(), DEMO);

        assertThat(found).hasValueSatisfying(values -> {
            assertThat(values.values()).isEqualTo(Map.of("token", TOKEN));
            assertThat(values.oauthTokenUrl()).isNull();
            assertThat(values.revision()).as("값을 푼 연결의 개정").isEqualTo(stored(user, DEMO).updatedAt());
            assertThat(values.toString()).doesNotContain(TOKEN);
        });
        // 값을 풀기 전에 값 없는 작업 기록이 남는다(ADR-20261203 / work-log)
        Map<String, Object> logged = jdbc.queryForMap("SELECT * FROM work_log WHERE user_id = ? ORDER BY id LIMIT 1", user.id());
        assertThat(logged.get("kind")).isEqualTo("SECRET");
        assertThat(logged.get("summary")).isEqualTo("플러그인 호출에 연결 값을 넣었다");
        assertThat(logged.get("execution_id")).isNull();
        assertThat(logged.get("raw_sealed")).isNull();
        assertThat(logged.get("result")).isEqualTo("DONE");
        assertThat(requestValues.forBinding("no-such-profile", DEMO)).isEmpty();
        jdbc.update("UPDATE connector_connection SET secrets_sealed = NULL, secrets_key_id = NULL, vault_stored = TRUE WHERE id = ?",
            stored(user, DEMO).id());
        assertThat(requestValues.forBinding(agent.hermesProfile(), DEMO)).isEmpty();
    }


    @Test
    @DisplayName("암호문이 없는 연결의 확인은 보관 파일로 확인하지 않고 다시 등록하라고 답한다")
    void checkWithoutSealedValuesAsksToRegisterAgain() {
        CurrentUser user = user();
        service.register(user, DEMO, Map.of("token", TOKEN));
        jdbc.update("UPDATE connector_connection SET secrets_sealed = NULL, secrets_key_id = NULL, vault_stored = TRUE WHERE id = ?",
            stored(user, DEMO).id());
        clearInvocations(connector);

        assertThatThrownBy(() -> service.check(user, DEMO)).isInstanceOfSatisfying(
            ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONNECTOR_NOT_CONNECTED));

        verify(connector, never()).call(anyString(), anyString(), anyMap(), nullable(String.class));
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
        verify(connector, never()).call(anyString(), anyString(), anyMap());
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


    private static ConnectorManifest manifest(String id, String server, ConnectorTransport transport) {
        return new ConnectorManifest(
            id, "검사용", "", List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)), "list_scopes", server, 1,
            List.of(), List.of(), null, false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null, null, false, transport);
    }


    private static ConnectorManifest manifestOf(String id) {
        return argThat(manifest -> manifest != null && id.equals(manifest.id()));
    }


    private static ConnectorManifest remoteManifest(String id, String server, boolean withField) {
        return new ConnectorManifest(
            id, "검사용", "", withField ? List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)) : List.of(),
            "list_scopes", server, 1, List.of(), List.of(), null, false, false, null, null, null, null, null, null, null, null, List.of(),
            List.of(), null, null, false, ConnectorTransport.REMOTE, withField ? REMOTE_SERVER : null);
    }


    private long readyBinding(Agent agent, ConnectorConnection connection, String server) {
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, server, NOW);
        binding.installed(false, NOW);
        binding.ready(NOW);
        return bindings.save(binding).id();
    }


    private ConnectorConnection stored(CurrentUser user, String connectorId) {
        return connections.findByUserIdAndConnectorId(user.id(), connectorId).orElseThrow();
    }


    private Agent agent(CurrentUser owner) {
        String code = "secret-" + UUID.randomUUID().toString().substring(0, 12);
        return agents.save(Agent.of(code, code, "profile-" + code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, owner.id()));
    }


    private CurrentUser user() {
        String suffix = UUID.randomUUID().toString();
        AppUser saved = users.save(AppUser.of("secret-" + suffix + "@example.com", suffix, 1L, UserRole.MEMBER));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }
}
