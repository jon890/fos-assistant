package com.bifos.assistant.connector.secret.application;

import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.port.ConnectorRelayProbe;
import com.bifos.assistant.connector.connection.infra.ConnectorRelayTokens;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.secret.application.dto.SecretMigrationCounts;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorField;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorRemote;
import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient.Exported;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient.Purged;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient.Source;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.connector.connection.domain.ConnectionAuth;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets.OAuthGrant;
import com.bifos.assistant.connector.oauth.application.ConnectorOAuthTokens;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient.ExportedOAuth;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 배포 때 옮기기를 대시보드 대역으로 본다(docs/features/platform/user-secret-store/design.md 의 「배포 때 옮기기」, 스펙 REQ5).
 *
 * <p>보관 파일, 옛 사본, 풀 수 없는 파일, 원격 바인딩(칸 있음, 칸 없음, 원격 선언 없음), 카탈로그 밖 연결, 닿지 못한 대시보드, 지우기 전에 멈춘
 * 주기를 차례로 본다. 다시 돌리면 바뀌는 것이 없어야 한다.
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@OverrideProperties("assistant.browser.gateway-base-url=http://cp.example.test/internal/browser-gateway")
class ConnectorSecretMigrationTest {
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    private static final String VALUES_URL = "http://cp.example.test/internal/connector-values";
    private static final String LOCAL = "demo-notes";
    private static final String REMOTE = "remote-notes";
    private static final String FIELDLESS = "fieldless-local";
    private static final String FIELDLESS_REMOTE = "fieldless-remote";
    private static final String UNDECLARED_REMOTE = "undeclared-remote";
    private static final String GONE = "gone-plugin";
    private static final String RELAY_TOOLS = "{\"initialize\":{},\"tools\":[]}";
    private static final String SECRET = "synthetic-vault-value-01";
    private static final String REFRESH = "synthetic-refresh-value-01";

    @Autowired
    ConnectorSecretMigration migration;

    @Autowired
    ConnectorSecretStore secrets;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    HermesConnectorSecretsClient dashboard;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    ConnectorOAuthTokens tokens;

    @Autowired
    ConnectorRelayProbe relayProbe;

    @Autowired
    ConnectorRelayTokens relays;

    @Autowired
    PlatformTransactionManager transactionManager;


    @BeforeEach
    void setUp() {
        // 옮기기는 DB 의 모든 연결을 대상으로 고른다. 같은 컨텍스트의 다른 테스트가 남긴 연결이 수에 섞이지 않게 먼저 비운다.
        bindings.deleteAll();
        connections.deleteAll();
        reset(dashboard, relayProbe);
        when(connector.readCatalog()).thenReturn(List.of(
            manifest(LOCAL, ConnectorManifest.TRANSPORT_LOCAL), manifest(REMOTE, ConnectorManifest.TRANSPORT_REMOTE),
            fieldless(FIELDLESS, ConnectorManifest.TRANSPORT_LOCAL), fieldless(FIELDLESS_REMOTE, ConnectorManifest.TRANSPORT_REMOTE),
            undeclaredRemote()));
        when(dashboard.purge(anyString(), anyString(), anyString(), anyList(), anyBoolean())).thenReturn(List.of());
    }


    @AfterEach
    void tearDown() {
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("보관 파일의 값을 감싸 쓰고 대조한 뒤 지우게 하고, 정의를 바꾼 바인딩은 재시작 대기이며 다시 돌리면 바뀌는 것이 없다")
    void vaultValuesMoveOnceAndBindingWaitsForRestart(CapturedOutput output) {
        ConnectorConnection connection = legacyConnection(user(), LOCAL);
        Agent agent = agent(connection.userId());
        bind(agent, connection);
        when(dashboard.export(connection.vault(), LOCAL, List.of(agent.hermesProfile())))
            .thenReturn(new Exported(Source.VAULT, Map.of("token", SECRET)));
        when(dashboard.purge(connection.vault(), LOCAL, VALUES_URL, List.of(agent.hermesProfile()), true))
            .thenReturn(List.of(new Purged(agent.hermesProfile(), true)));

        SecretMigrationCounts first = migration.runOnce();
        SecretMigrationCounts second = migration.runOnce();

        assertThat(first).isEqualTo(new SecretMigrationCounts(1, 0, 0, 0, 0, 0, 1, 1));
        assertThat(second).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0, 0));
        // 로컬 연결은 마지막 목록이 비어도 원격 옮기기 후보로 다시 뽑히지 않는다.
        verify(relayProbe, never()).snapshot(anyString(), any(), anyMap());
        ConnectorConnection moved = connections.findById(connection.id()).orElseThrow();
        assertThat(moved.vaultStored()).isFalse();
        assertThat(moved.relayTools()).isNull();
        assertThat(secrets.open(moved)).contains(Map.of("token", SECRET));
        assertThat(bindings.findByConnectionId(connection.id())).singleElement()
            .satisfies(binding -> assertThat(binding.restartRequired()).isTrue());
        assertThat(output.getOut()).contains("연결 값 옮기기: 옮김 1, 이미 옮김 0, 대조 실패 0, 남음 0, 건너뜀 0, 카탈로그 없음 0, 지운 파일 1, 정의 바꿈 1")
            .contains("gateway 재시작이 필요하다").doesNotContain(SECRET);
    }


    @Test
    @DisplayName("칸 없는 로컬 플러그인의 옛 연결도 export 없이 빈 값을 감싸고 중계 정의로 바꾸게 하며, 정의를 바꾼 바인딩은 재시작 대기다")
    void fieldlessLocalConnectionMovesToRelayDefinition() {
        ConnectorConnection connection = legacyConnection(user(), FIELDLESS);
        Agent agent = agent(connection.userId());
        bind(agent, connection);
        when(dashboard.purge(connection.vault(), FIELDLESS, VALUES_URL, List.of(agent.hermesProfile()), true))
            .thenReturn(List.of(new Purged(agent.hermesProfile(), true)));

        SecretMigrationCounts first = migration.runOnce();
        SecretMigrationCounts second = migration.runOnce();

        assertThat(first).isEqualTo(new SecretMigrationCounts(1, 0, 0, 0, 0, 0, 1, 1));
        assertThat(second).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0, 0));
        verify(dashboard, never()).export(anyString(), anyString(), anyList());
        ConnectorConnection moved = connections.findById(connection.id()).orElseThrow();
        assertThat(moved.vaultStored()).isFalse();
        assertThat(moved.valuesInBody()).isTrue();
        assertThat(secrets.open(moved)).contains(Map.of());
        assertThat(moved.status()).isEqualTo(ConnectionStatus.READY);
        assertThat(bindings.findByConnectionId(connection.id())).singleElement()
            .satisfies(binding -> assertThat(binding.restartRequired()).isTrue());
    }


    @Test
    @DisplayName("옛 정의에서 자동 반영이 실패한 바인딩은 재시작 대기로 둘 때 실패 표시를 지워 재시작 감지와 운영 재시작 작업이 센다")
    void restartWaitClearsStaleApplyFailure() {
        ConnectorConnection connection = legacyConnection(user(), FIELDLESS);
        Agent agent = agent(connection.userId());
        ConnectorBinding failed = ConnectorBinding.pending(agent, connection, "demo", NOW);
        failed.markApplyFailed(NOW);
        failed.adminNotified(NOW);
        bindings.save(failed);
        when(dashboard.purge(connection.vault(), FIELDLESS, VALUES_URL, List.of(agent.hermesProfile()), true))
            .thenReturn(List.of(new Purged(agent.hermesProfile(), true)));

        assertThat(migration.runOnce().moved()).isEqualTo(1);

        assertThat(bindings.findByConnectionId(connection.id())).singleElement().satisfies(waiting -> {
            assertThat(waiting.restartRequired()).isTrue();
            assertThat(waiting.applyFailedAt()).isNull();
            assertThat(waiting.adminNotifiedAt()).isNull();
            assertThat(waiting.waitingSince()).isEqualTo(waiting.restartRequiredSince()).isAfter(NOW);
        });
        assertThat(bindings.findRestartWaitingOwners()).singleElement()
            .satisfies(owner -> assertThat(owner.userId()).isEqualTo(connection.userId()));
        assertThat(bindings.findRestartWaiting(Instant.now())).singleElement()
            .satisfies(due -> assertThat(due.agentId()).isEqualTo(agent.id()));
    }


    @Test
    @DisplayName("칸 없는 원격 플러그인의 옛 연결은 빈 값을 감싸고 보관 파일만 지우게 한다")
    void fieldlessRemoteConnectionDeletesVaultOnly() {
        ConnectorConnection connection = legacyConnection(user(), FIELDLESS_REMOTE);
        when(connector.deleteVault(connection.vault())).thenReturn(true);

        SecretMigrationCounts counts = migration.runOnce();

        assertThat(counts).isEqualTo(new SecretMigrationCounts(1, 0, 0, 0, 0, 0, 1, 0));
        // 칸 없는 원격 연결은 중계로 바꾸지 않아, 마지막 목록이 비어도 다시 뽑히지 않는다.
        assertThat(migration.runOnce()).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0, 0));
        verify(dashboard, never()).export(anyString(), anyString(), anyList());
        verify(dashboard, never()).purge(anyString(), anyString(), anyString(), anyList(), anyBoolean());
        verify(dashboard, never()).purgeRemote(anyString(), anyString(), anyMap(), anyList());
        verify(relayProbe, never()).snapshot(anyString(), any(), anyMap());
        ConnectorConnection moved = connections.findById(connection.id()).orElseThrow();
        assertThat(moved.vaultStored()).isFalse();
        assertThat(moved.relayTools()).isNull();
        assertThat(secrets.open(moved)).contains(Map.of());
    }


    @Test
    @DisplayName("풀 수 없는 파일과 옮길 값이 없는 연결은 다시 연결 필요로 두고 지우지 않으며, 다음 주기에 옮겨지면 READY 로 돌아온다")
    void unreadableConnectionWaitsForReconnectAndRecovers() {
        ConnectorConnection connection = legacyConnection(user(), LOCAL);
        when(dashboard.export(connection.vault(), LOCAL, List.of())).thenReturn(new Exported(Source.UNREADABLE, null));

        SecretMigrationCounts failed = migration.runOnce();

        assertThat(failed.mismatch()).isEqualTo(1);
        assertThat(failed.remaining()).isEqualTo(1);
        ConnectorConnection waiting = connections.findById(connection.id()).orElseThrow();
        assertThat(waiting.status()).isEqualTo(ConnectionStatus.PENDING);
        assertThat(waiting.fields().auth().reconnectRequired()).isTrue();
        assertThat(waiting.vaultStored()).isTrue();
        verify(dashboard, never()).purge(anyString(), anyString(), anyString(), anyList(), anyBoolean());

        when(dashboard.export(connection.vault(), LOCAL, List.of())).thenReturn(new Exported(Source.ENV, Map.of("token", SECRET)));
        SecretMigrationCounts recovered = migration.runOnce();

        assertThat(recovered.moved()).isEqualTo(1);
        ConnectorConnection ready = connections.findById(connection.id()).orElseThrow();
        assertThat(ready.status()).isEqualTo(ConnectionStatus.READY);
        assertThat(ready.fields().auth().reconnectRequired()).isFalse();
    }


    @Test
    @DisplayName("대시보드에 닿지 못하거나 지우기가 실패한 주기는 남기고, 다음 주기가 이미 쓴 암호문과 대조한 뒤 지우기부터 다시 한다")
    void unreachableAndFailedPurgeAreRetried() {
        ConnectorConnection connection = legacyConnection(user(), LOCAL);
        when(dashboard.export(connection.vault(), LOCAL, List.of())).thenThrow(DashboardCallFailed.emptyBody());

        assertThat(migration.runOnce().skipped()).isEqualTo(1);

        reset(dashboard);
        when(dashboard.export(connection.vault(), LOCAL, List.of())).thenReturn(new Exported(Source.VAULT, Map.of("token", SECRET)));
        when(dashboard.purge(anyString(), anyString(), anyString(), anyList(), anyBoolean())).thenThrow(DashboardCallFailed.emptyBody());
        SecretMigrationCounts purgeFailed = migration.runOnce();
        assertThat(purgeFailed.remaining()).isEqualTo(1);
        assertThat(connections.findById(connection.id()).orElseThrow().vaultStored()).isTrue();

        reset(dashboard);
        when(dashboard.export(connection.vault(), LOCAL, List.of())).thenReturn(new Exported(Source.NONE, null));
        when(dashboard.purge(connection.vault(), LOCAL, VALUES_URL, List.of(), true)).thenReturn(List.of());
        SecretMigrationCounts resumed = migration.runOnce();

        assertThat(resumed.already()).isEqualTo(1);
        assertThat(resumed.remaining()).isZero();
        assertThat(connections.findById(connection.id()).orElseThrow().vaultStored()).isFalse();
    }


    @Test
    @DisplayName("옮기기 전에 다시 등록해 암호문이 이미 있으면 낡은 보관 파일 값과 다르더라도 암호문을 두고 Hermes 쪽만 지운다")
    void existingSealedValuesWinOverStaleVault() {
        ConnectorConnection connection = legacyConnection(user(), LOCAL);
        secretsInTransaction(connection, Map.of("token", "synthetic-newer-value-02"));
        when(dashboard.export(connection.vault(), LOCAL, List.of())).thenReturn(new Exported(Source.VAULT, Map.of("token", SECRET)));

        SecretMigrationCounts counts = migration.runOnce();

        assertThat(counts.already()).isEqualTo(1);
        assertThat(counts.mismatch()).isZero();
        ConnectorConnection kept = connections.findById(connection.id()).orElseThrow();
        assertThat(secrets.open(kept)).contains(Map.of("token", "synthetic-newer-value-02"));
        assertThat(kept.fields().auth().reconnectRequired()).isFalse();
        verify(dashboard).purge(connection.vault(), LOCAL, VALUES_URL, List.of(), true);
    }


    @Test
    @DisplayName("옮기는 사이 붙은 바인딩은 완료 전에 다시 읽어 그 profile 까지 정의를 바꾼 뒤 끝낸다")
    void bindingAddedDuringMigrationIsRedefinedBeforeFinishing() {
        ConnectorConnection connection = legacyConnection(user(), LOCAL);
        Agent first = agent(connection.userId());
        bind(first, connection);
        Agent late = agent(connection.userId());
        List<String> both = Stream.of(first.hermesProfile(), late.hermesProfile()).sorted().toList();
        when(dashboard.export(connection.vault(), LOCAL, List.of(first.hermesProfile())))
            .thenReturn(new Exported(Source.VAULT, Map.of("token", SECRET)));
        when(dashboard.purge(connection.vault(), LOCAL, VALUES_URL, List.of(first.hermesProfile()), true)).thenAnswer(invocation -> {
            bind(late, connection);
            return List.of(new Purged(first.hermesProfile(), true));
        });
        when(dashboard.purge(connection.vault(), LOCAL, VALUES_URL, both, true))
            .thenReturn(List.of(new Purged(first.hermesProfile(), false), new Purged(late.hermesProfile(), true)));

        SecretMigrationCounts counts = migration.runOnce();

        assertThat(counts.moved()).isEqualTo(1);
        assertThat(counts.remaining()).isZero();
        verify(dashboard).purge(connection.vault(), LOCAL, VALUES_URL, both, true);
        assertThat(connections.findById(connection.id()).orElseThrow().vaultStored()).isFalse();
        assertThat(bindings.findByConnectionId(connection.id())).allSatisfy(binding -> assertThat(binding.restartRequired()).isTrue());
    }


    @Test
    @DisplayName("purge 가 정의를 바꾼 뒤 응답만 잃으면, 다음 주기는 바꿀 것이 없다는 답을 받아도 바인딩을 재시작 대기로 두고 끝낸다")
    void lostPurgeResponseStillLeavesRestartWait() {
        ConnectorConnection connection = legacyConnection(user(), LOCAL);
        Agent agent = agent(connection.userId());
        bind(agent, connection);
        List<String> profiles = List.of(agent.hermesProfile());
        when(dashboard.export(connection.vault(), LOCAL, profiles)).thenReturn(new Exported(Source.VAULT, Map.of("token", SECRET)));
        when(dashboard.purge(connection.vault(), LOCAL, VALUES_URL, profiles, true)).thenThrow(DashboardCallFailed.emptyBody());

        assertThat(migration.runOnce().remaining()).isEqualTo(1);
        assertThat(bindings.findByConnectionId(connection.id())).singleElement()
            .satisfies(binding -> assertThat(binding.restartRequired()).isFalse());

        reset(dashboard);
        when(dashboard.export(connection.vault(), LOCAL, profiles)).thenReturn(new Exported(Source.NONE, null));
        when(dashboard.purge(connection.vault(), LOCAL, VALUES_URL, profiles, true)).thenReturn(List.of(new Purged(agent.hermesProfile(), false)));
        SecretMigrationCounts resumed = migration.runOnce();

        assertThat(resumed.already()).isEqualTo(1);
        assertThat(resumed.redefined()).isEqualTo(1);
        assertThat(connections.findById(connection.id()).orElseThrow().vaultStored()).isFalse();
        assertThat(bindings.findByConnectionId(connection.id())).singleElement()
            .satisfies(binding -> assertThat(binding.restartRequired()).isTrue());
    }


    @Test
    @DisplayName("재시작 대기로 둘 때 옮기기 전에 시작한 설치 시도를 버려, 늦게 온 응답이 대기를 지우지 못한다")
    void restartWaitDiscardsInstallAttemptStartedBeforePurge() {
        ConnectorConnection connection = legacyConnection(user(), LOCAL);
        Agent agent = agent(connection.userId());
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "demo", NOW);
        UUID inFlight = UUID.randomUUID();
        binding.beginInstall(inFlight, NOW);
        bindings.save(binding);
        List<String> profiles = List.of(agent.hermesProfile());
        when(dashboard.export(connection.vault(), LOCAL, profiles)).thenReturn(new Exported(Source.VAULT, Map.of("token", SECRET)));
        when(dashboard.purge(connection.vault(), LOCAL, VALUES_URL, profiles, true)).thenReturn(List.of(new Purged(agent.hermesProfile(), true)));

        assertThat(migration.runOnce().moved()).isEqualTo(1);

        assertThat(bindings.findByConnectionId(connection.id())).singleElement().satisfies(waiting -> {
            assertThat(waiting.restartRequired()).isTrue();
            assertThat(waiting.installAttemptId()).isNull();
            assertThat(waiting.consumeInstall(inFlight)).isFalse();
        });
    }


    @Test
    @DisplayName("카탈로그가 원격 선언을 내지 않은 칸 있는 원격 연결은 중계로 바꾸지 않고 보관 파일만 지운 뒤 다시 뽑히지 않는다")
    void undeclaredRemoteConnectionDeletesOnlyTheVault() {
        ConnectorConnection connection = legacyConnection(user(), UNDECLARED_REMOTE);
        when(dashboard.export(connection.vault(), UNDECLARED_REMOTE, List.of())).thenReturn(new Exported(Source.VAULT, Map.of("token", SECRET)));
        when(connector.deleteVault(connection.vault())).thenReturn(true);

        SecretMigrationCounts first = migration.runOnce();
        SecretMigrationCounts second = migration.runOnce();

        assertThat(first).isEqualTo(new SecretMigrationCounts(1, 0, 0, 0, 0, 0, 1, 0));
        assertThat(second).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0, 0));
        assertThat(connections.findById(connection.id()).orElseThrow().vaultStored()).isFalse();
        verify(dashboard, never()).purgeRemote(anyString(), anyString(), anyMap(), anyList());
        verify(relayProbe, never()).snapshot(anyString(), any(), anyMap());
    }


    @Test
    @DisplayName("사본에서 옮겨 암호문은 있고 Hermes 쪽 값 표시가 없는 칸 있는 원격 연결을 다시 뽑아 마지막 목록을 쓰고 profile 마다 다른 중계 주소로 바꾸며, 다시 돌리면 아무것도 부르지 않는다")
    void copiedRemoteConnectionIsRelayedOnce(CapturedOutput output) {
        ConnectorConnection connection = copiedRemoteConnection(user());
        Agent first = agent(connection.userId());
        Agent second = agent(connection.userId());
        ConnectorBinding firstBinding = bind(first, connection);
        ConnectorBinding secondBinding = bind(second, connection);
        List<String> profiles = Stream.of(first.hermesProfile(), second.hermesProfile()).sorted().toList();
        Map<String, String> relayUrls = Map.of(first.hermesProfile(), relayUrl(firstBinding), second.hermesProfile(), relayUrl(secondBinding));
        when(dashboard.export(connection.vault(), REMOTE, profiles)).thenReturn(new Exported(Source.ENV, Map.of("token", SECRET)));
        when(relayProbe.snapshot(eq(REMOTE), any(), eq(Map.of("token", SECRET)))).thenReturn(Optional.of(RELAY_TOOLS));
        when(dashboard.purgeRemote(connection.vault(), REMOTE, relayUrls, profiles))
            .thenReturn(List.of(new Purged(first.hermesProfile(), true), new Purged(second.hermesProfile(), true)));

        SecretMigrationCounts once = migration.runOnce();
        SecretMigrationCounts again = migration.runOnce();

        assertThat(once).isEqualTo(new SecretMigrationCounts(0, 1, 0, 0, 0, 0, 1, 2));
        assertThat(again).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0, 0));
        assertThat(relayUrls.get(first.hermesProfile())).isNotEqualTo(relayUrls.get(second.hermesProfile()));
        verify(relayProbe).snapshot(eq(REMOTE), any(), anyMap());
        verify(dashboard).purgeRemote(connection.vault(), REMOTE, relayUrls, profiles);
        verify(connector, never()).deleteVault(anyString());
        ConnectorConnection relayed = connections.findById(connection.id()).orElseThrow();
        assertThat(relayed.relayTools()).isEqualTo(RELAY_TOOLS);
        assertThat(relayed.vaultStored()).isFalse();
        assertThat(secrets.open(relayed)).contains(Map.of("token", SECRET));
        assertThat(bindings.findByConnectionId(connection.id())).hasSize(2).allSatisfy(binding -> {
            assertThat(binding.restartRequired()).isTrue();
            assertThat(binding.applyFailedAt()).isNull();
        });
        assertThat(output.getOut()).contains("gateway 재시작이 필요하다").doesNotContain(SECRET)
            .doesNotContain(relayUrls.get(first.hermesProfile())).doesNotContain("remote.example.test");
    }


    @Test
    @DisplayName("보관 파일도 암호문도 없이 사본만 있는 칸 있는 원격 연결은 사본 값을 감싸 쓰고 같은 순서로 중계로 바꾼다")
    void envOnlyRemoteConnectionMovesAndIsRelayed() {
        ConnectorConnection connection = legacyConnection(user(), REMOTE);
        Agent agent = agent(connection.userId());
        ConnectorBinding binding = bind(agent, connection);
        List<String> profiles = List.of(agent.hermesProfile());
        when(dashboard.export(connection.vault(), REMOTE, profiles)).thenReturn(new Exported(Source.ENV, Map.of("token", SECRET)));
        when(relayProbe.snapshot(eq(REMOTE), any(), eq(Map.of("token", SECRET)))).thenReturn(Optional.of(RELAY_TOOLS));
        when(dashboard.purgeRemote(connection.vault(), REMOTE, Map.of(agent.hermesProfile(), relayUrl(binding)), profiles))
            .thenReturn(List.of(new Purged(agent.hermesProfile(), true)));

        assertThat(migration.runOnce()).isEqualTo(new SecretMigrationCounts(1, 0, 0, 0, 0, 0, 1, 1));

        ConnectorConnection relayed = connections.findById(connection.id()).orElseThrow();
        assertThat(secrets.open(relayed)).contains(Map.of("token", SECRET));
        assertThat(relayed.relayTools()).isEqualTo(RELAY_TOOLS);
        assertThat(relayed.vaultStored()).isFalse();
        assertThat(bindings.findByConnectionId(connection.id())).singleElement()
            .satisfies(waiting -> assertThat(waiting.restartRequired()).isTrue());
        assertThat(migration.runOnce()).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0, 0));
    }


    @Test
    @DisplayName("원격 서버 목록을 받지 못하면 purge 하지 않고 건너뛰어 옛 정의와 사본으로 두며, 다음 주기에 다시 한다")
    void failedSnapshotSkipsPurgeUntilNextCycle() {
        ConnectorConnection connection = copiedRemoteConnection(user());
        Agent agent = agent(connection.userId());
        ConnectorBinding binding = bind(agent, connection);
        List<String> profiles = List.of(agent.hermesProfile());
        when(dashboard.export(connection.vault(), REMOTE, profiles)).thenReturn(new Exported(Source.ENV, Map.of("token", SECRET)));
        when(relayProbe.snapshot(anyString(), any(), anyMap())).thenReturn(Optional.empty());

        SecretMigrationCounts failed = migration.runOnce();

        assertThat(failed).isEqualTo(new SecretMigrationCounts(0, 0, 0, 1, 1, 0, 0, 0));
        verify(dashboard, never()).purgeRemote(anyString(), anyString(), anyMap(), anyList());
        ConnectorConnection waiting = connections.findById(connection.id()).orElseThrow();
        assertThat(waiting.relayTools()).isNull();
        assertThat(waiting.fields().auth().reconnectRequired()).isFalse();
        assertThat(bindings.findByConnectionId(connection.id())).singleElement()
            .satisfies(kept -> assertThat(kept.restartRequired()).isFalse());

        when(relayProbe.snapshot(anyString(), any(), anyMap())).thenReturn(Optional.of(RELAY_TOOLS));
        when(dashboard.purgeRemote(connection.vault(), REMOTE, Map.of(agent.hermesProfile(), relayUrl(binding)), profiles))
            .thenReturn(List.of(new Purged(agent.hermesProfile(), true)));

        assertThat(migration.runOnce().already()).isEqualTo(1);
        assertThat(connections.findById(connection.id()).orElseThrow().relayTools()).isEqualTo(RELAY_TOOLS);
    }


    @Test
    @DisplayName("원격 purge 가 실패한 연결과 옮기기 전에 확인이 마지막 목록을 쓴 연결은 다음 주기에 다시 뽑히고 목록을 다시 받지 않는다")
    void relayToolsWrittenBeforePurgeKeepTheConnectionCandidate() {
        ConnectorConnection failing = copiedRemoteConnection(user());
        Agent failingAgent = agent(failing.userId());
        ConnectorBinding failingBinding = bind(failingAgent, failing);
        ConnectorConnection verified = copiedRemoteConnection(user());
        Agent verifiedAgent = agent(verified.userId());
        ConnectorBinding verifiedBinding = bind(verifiedAgent, verified);
        // 사용자가 옮기기 전에 연결 다시 확인을 눌러 마지막 목록이 먼저 쓰였다.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ConnectorConnection current = connections.findById(verified.id()).orElseThrow();
            current.recordRelayTools(RELAY_TOOLS);
            connections.save(current);
        });
        List<String> failingProfiles = List.of(failingAgent.hermesProfile());
        List<String> verifiedProfiles = List.of(verifiedAgent.hermesProfile());
        when(dashboard.export(failing.vault(), REMOTE, failingProfiles)).thenReturn(new Exported(Source.ENV, Map.of("token", SECRET)));
        when(dashboard.export(verified.vault(), REMOTE, verifiedProfiles)).thenReturn(new Exported(Source.ENV, Map.of("token", SECRET)));
        when(relayProbe.snapshot(anyString(), any(), anyMap())).thenReturn(Optional.of(RELAY_TOOLS));
        Map<String, String> failingUrls = Map.of(failingAgent.hermesProfile(), relayUrl(failingBinding));
        when(dashboard.purgeRemote(failing.vault(), REMOTE, failingUrls, failingProfiles)).thenThrow(DashboardCallFailed.emptyBody());
        when(dashboard.purgeRemote(verified.vault(), REMOTE, Map.of(verifiedAgent.hermesProfile(), relayUrl(verifiedBinding)), verifiedProfiles))
            .thenReturn(List.of(new Purged(verifiedAgent.hermesProfile(), true)));

        SecretMigrationCounts first = migration.runOnce();

        assertThat(first.already()).isEqualTo(1);
        assertThat(first.remaining()).isEqualTo(1);
        assertThat(connections.findById(verified.id()).orElseThrow().vaultStored()).isFalse();
        ConnectorConnection left = connections.findById(failing.id()).orElseThrow();
        assertThat(left.relayTools()).isEqualTo(RELAY_TOOLS);
        assertThat(left.vaultStored()).isTrue();
        assertThat(connections.findMigrationCandidates(ConnectionStatus.DISCONNECTED)).containsExactly(failing.id());

        reset(dashboard);
        when(dashboard.export(failing.vault(), REMOTE, failingProfiles)).thenReturn(new Exported(Source.ENV, Map.of("token", SECRET)));
        when(dashboard.purgeRemote(failing.vault(), REMOTE, failingUrls, failingProfiles))
            .thenReturn(List.of(new Purged(failingAgent.hermesProfile(), false)));
        SecretMigrationCounts resumed = migration.runOnce();

        assertThat(resumed).isEqualTo(new SecretMigrationCounts(0, 1, 0, 0, 0, 0, 1, 1));
        // 마지막 목록은 첫 주기에 실패한 연결 하나만 받았다. 확인이 쓴 연결과 다시 뽑힌 연결은 받지 않는다.
        verify(relayProbe).snapshot(anyString(), any(), anyMap());
        assertThat(connections.findById(failing.id()).orElseThrow().vaultStored()).isFalse();
        assertThat(bindings.findByConnectionId(failing.id())).singleElement()
            .satisfies(binding -> assertThat(binding.restartRequired()).isTrue());
    }


    @Test
    @DisplayName("원격 연결을 옮기는 사이 붙은 바인딩은 완료 전에 다시 읽어 그 profile 까지 중계 정의로 바꾼다")
    void remoteBindingAddedDuringMigrationIsRelayedBeforeFinishing() {
        ConnectorConnection connection = copiedRemoteConnection(user());
        Agent first = agent(connection.userId());
        ConnectorBinding firstBinding = bind(first, connection);
        Agent late = agent(connection.userId());
        List<String> both = Stream.of(first.hermesProfile(), late.hermesProfile()).sorted().toList();
        ConnectorBinding[] lateBinding = new ConnectorBinding[1];
        when(dashboard.export(connection.vault(), REMOTE, List.of(first.hermesProfile())))
            .thenReturn(new Exported(Source.ENV, Map.of("token", SECRET)));
        when(relayProbe.snapshot(anyString(), any(), anyMap())).thenReturn(Optional.of(RELAY_TOOLS));
        when(dashboard.purgeRemote(connection.vault(), REMOTE, Map.of(first.hermesProfile(), relayUrl(firstBinding)), List.of(first.hermesProfile())))
            .thenAnswer(invocation -> {
                lateBinding[0] = bind(late, connection);
                return List.of(new Purged(first.hermesProfile(), true));
            });
        when(dashboard.purgeRemote(eq(connection.vault()), eq(REMOTE), anyMap(), eq(both)))
            .thenReturn(List.of(new Purged(first.hermesProfile(), false), new Purged(late.hermesProfile(), true)));

        SecretMigrationCounts counts = migration.runOnce();

        assertThat(counts.already()).isEqualTo(1);
        assertThat(counts.remaining()).isZero();
        verify(dashboard).purgeRemote(connection.vault(), REMOTE,
            Map.of(first.hermesProfile(), relayUrl(firstBinding), late.hermesProfile(), relayUrl(lateBinding[0])), both);
        assertThat(connections.findById(connection.id()).orElseThrow().vaultStored()).isFalse();
        assertThat(bindings.findByConnectionId(connection.id())).allSatisfy(binding -> assertThat(binding.restartRequired()).isTrue());
    }


    @Test
    @DisplayName("카탈로그에서 빠진 플러그인의 연결은 건너뛰고 카탈로그 없음으로 따로 세며, 마지막 목록만 빈 연결은 원격인지 몰라 세지 않는다")
    void connectionsOutsideTheCatalogAreCountedSeparately(CapturedOutput output) {
        ConnectorConnection stale = legacyConnection(user(), GONE);
        ConnectorConnection copied = copiedConnection(user(), GONE);

        SecretMigrationCounts counts = migration.runOnce();

        assertThat(counts).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 1, 0, 0));
        verify(dashboard, never()).export(anyString(), anyString(), anyList());
        assertThat(connections.findById(stale.id()).orElseThrow().vaultStored()).isTrue();
        assertThat(connections.findById(copied.id()).orElseThrow().relayTools()).isNull();
        assertThat(output.getOut()).contains("남음 0, 건너뜀 0, 카탈로그 없음 1,");
    }


    @Test
    @DisplayName("카탈로그를 읽지 못한 주기는 마지막 목록만 빈 연결까지 건너뜀으로 세고 줄에 카탈로그 못 읽음을 붙여, 남음 0 으로 읽히지 않는다")
    void unreadableCatalogIsMarkedInTheLog(CapturedOutput output) {
        copiedRemoteConnection(user());
        when(connector.readCatalog()).thenThrow(new IllegalStateException("catalog down"));

        SecretMigrationCounts counts = migration.runOnce();

        assertThat(counts).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 1, 0, 0, 0));
        verify(dashboard, never()).export(anyString(), anyString(), anyList());
        assertThat(output.getOut()).contains("남음 0, 건너뜀 1, 카탈로그 없음 0, 지운 파일 0, 정의 바꿈 0, 카탈로그 못 읽음");
    }


    @Test
    @DisplayName("기동 때는 대상이 없어도 남음 0 과 카탈로그 없음 0 을 담은 수를 남기고, 예약 주기는 대상이 없으면 남기지 않는다")
    void startupAlwaysLogsTheCounts(CapturedOutput output) {
        // 이 테스트가 컨텍스트를 처음 띄웠으면 그 기동의 줄이 앞에 있다. 그 뒤의 출력만 본다.
        int before = output.getOut().length();
        migration.runScheduled();
        assertThat(output.getOut().substring(before)).doesNotContain("연결 값 옮기기: 옮김");

        migration.runAtStartup();

        assertThat(output.getOut().substring(before))
            .contains("연결 값 옮기기: 옮김 0, 이미 옮김 0, 대조 실패 0, 남음 0, 건너뜀 0, 카탈로그 없음 0, 지운 파일 0, 정의 바꿈 0");
    }


    @Test
    @DisplayName("칸 값만 옮긴 단추 연결은 OAuth 파일의 refresh token 을 암호문에 더해 쓰고, 대시보드가 바꿀 정의가 없다고 하면 재시작 대기로 두지 않는다")
    void buttonConnectionGetsRefreshTokenFromTheOAuthFile() {
        ConnectorConnection connection = buttonConnection(user());
        secretsInTransaction(connection, Map.of("token", SECRET));
        Agent agent = agent(connection.userId());
        bind(agent, connection);
        List<String> profiles = List.of(agent.hermesProfile());
        when(dashboard.export(connection.vault(), LOCAL, profiles))
            .thenReturn(new Exported(Source.NONE, null, new ExportedOAuth("github", REFRESH, List.of("repo"))));
        when(dashboard.purge(connection.vault(), LOCAL, VALUES_URL, profiles, true)).thenReturn(List.of(new Purged(agent.hermesProfile(), false)));

        SecretMigrationCounts first = migration.runOnce();
        SecretMigrationCounts second = migration.runOnce();

        assertThat(first.moved()).isEqualTo(1);
        assertThat(first.remaining()).isZero();
        assertThat(second).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0, 0));
        ConnectorConnection moved = connections.findById(connection.id()).orElseThrow();
        assertThat(moved.vaultStored()).isFalse();
        assertThat(moved.fields().auth().reconnectRequired()).isFalse();
        ConnectionSecrets sealed = secrets.openSecrets(moved).orElseThrow();
        assertThat(sealed.values()).isEqualTo(Map.of("token", SECRET));
        assertThat(sealed.oauth()).isEqualTo(new OAuthGrant("github", REFRESH, List.of("repo")));
        assertThat(bindings.findByConnectionId(connection.id())).singleElement()
            .satisfies(binding -> assertThat(binding.restartRequired()).isFalse());
    }


    @Test
    @DisplayName("암호문에도 OAuth 파일에도 refresh token 이 없는 단추 연결은 다시 연결 필요로 두고 지우지 않는다")
    void buttonConnectionWithoutRefreshTokenWaitsForReconnect() {
        ConnectorConnection connection = buttonConnection(user());
        secretsInTransaction(connection, Map.of("token", SECRET));
        when(dashboard.export(connection.vault(), LOCAL, List.of())).thenReturn(new Exported(Source.NONE, null));

        SecretMigrationCounts counts = migration.runOnce();

        assertThat(counts.mismatch()).isEqualTo(1);
        assertThat(counts.remaining()).isEqualTo(1);
        ConnectorConnection waiting = connections.findById(connection.id()).orElseThrow();
        assertThat(waiting.fields().auth().reconnectRequired()).isTrue();
        assertThat(waiting.vaultStored()).isTrue();
        verify(dashboard, never()).purge(anyString(), anyString(), anyString(), anyList(), anyBoolean());
    }


    @Test
    @DisplayName("단추 연결을 옮기는 동안 그 연결의 토큰 갱신 잠금을 쥐어, 같은 연결의 갱신은 옮기기가 끝난 뒤에 돈다")
    void buttonMigrationHoldsTheRefreshLock() throws Exception {
        ConnectorConnection connection = buttonConnection(user());
        AtomicBoolean refreshed = new AtomicBoolean();
        AtomicBoolean refreshedDuringExport = new AtomicBoolean(true);
        Thread[] refresh = new Thread[1];
        when(dashboard.export(connection.vault(), LOCAL, List.of())).thenAnswer(call -> {
            refresh[0] = Thread.ofPlatform().start(() -> tokens.underRefreshLock(connection.id(), () -> {
                refreshed.set(true);
                return null;
            }));
            // 잠금이 없으면 다른 스레드가 곧 들어온다. 기다려도 들어오지 못했으면 옮기기가 잠금을 쥐고 있다.
            refresh[0].join(Duration.ofMillis(300));
            refreshedDuringExport.set(refreshed.get());
            return new Exported(Source.VAULT, Map.of("token", SECRET), new ExportedOAuth("github", REFRESH, List.of()));
        });

        assertThat(migration.runOnce().moved()).isEqualTo(1);
        refresh[0].join(Duration.ofSeconds(10));

        assertThat(refreshedDuringExport).as("옮기는 동안에는 갱신이 잠금을 얻지 못한다").isFalse();
        assertThat(refreshed).as("옮기기가 끝나면 갱신이 돈다").isTrue();
    }


    private ConnectorConnection buttonConnection(AppUser owner) {
        ConnectorConnection connection = ConnectorConnection.pending(owner.id(), LOCAL, NOW);
        connection.connected(new ConnectionFields(Map.of(), Map.of(), new ConnectionAuth("github", false)), NOW);
        return connections.save(connection);
    }


    private void secretsInTransaction(ConnectorConnection connection, Map<String, String> values) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> secrets.seal(connection, values));
    }


    private static ConnectorManifest manifest(String id, String transport) {
        return new ConnectorManifest(
            id, "검사용", "", List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)), "list_scopes", "demo",
            1, List.of(), List.of(), null, false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null, null, false,
            transport, ConnectorManifest.TRANSPORT_REMOTE.equals(transport) ? new ConnectorRemote("https://remote.example.test/mcp",
                List.of(new ConnectorRemote.Header("Authorization", "Bearer ", "token"))) : null);
    }


    /** 칸은 있지만 카탈로그가 원격 주소와 헤더 틀을 내지 않은 원격 플러그인이다. 중계로 바꾸지 않는다. */
    private static ConnectorManifest undeclaredRemote() {
        return new ConnectorManifest(
            UNDECLARED_REMOTE, "검사용", "", List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)), "list_scopes",
            "demo", 1, List.of(), List.of(), null, false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null,
            null, false, ConnectorManifest.TRANSPORT_REMOTE);
    }


    /** 칸도 단추 연결도 선언하지 않은 플러그인이다(네이버 쇼핑). */
    private static ConnectorManifest fieldless(String id, String transport) {
        return new ConnectorManifest(
            id, "검사용", "", List.of(), "list_scopes", "demo",
            1, List.of(), List.of(), null, false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null, null, false,
            transport);
    }


    /** 이 변경 전에 보관 파일에 값을 둔 READY 연결이다. */
    private ConnectorConnection legacyConnection(AppUser owner, String connectorId) {
        ConnectorConnection connection = ConnectorConnection.pending(owner.id(), connectorId, NOW);
        connection.connected(ConnectionFields.empty(), NOW);
        return connections.save(connection);
    }


    /** PR2 Control Plane 이 원격 사본에서 옮긴 칸 있는 원격 연결이다. 암호문이 있고 Hermes 쪽 값 표시와 마지막 목록이 없다. */
    private ConnectorConnection copiedRemoteConnection(AppUser owner) {
        return copiedConnection(owner, REMOTE);
    }


    private ConnectorConnection copiedConnection(AppUser owner, String connectorId) {
        ConnectorConnection connection = ConnectorConnection.pending(owner.id(), connectorId, NOW);
        connection.connected(ConnectionFields.empty(), NOW, false);
        ConnectorConnection saved = connections.save(connection);
        secretsInTransaction(saved, Map.of("token", SECRET));
        return saved;
    }


    private String relayUrl(ConnectorBinding binding) {
        return relays.relayUrl(binding.id()).orElseThrow();
    }


    private ConnectorBinding bind(Agent agent, ConnectorConnection connection) {
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "demo", NOW);
        binding.ready(NOW);
        return bindings.save(binding);
    }


    private Agent agent(Long ownerId) {
        String code = "migrate-" + UUID.randomUUID().toString().substring(0, 12);
        return agents.save(Agent.of(code, code, "profile-" + code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, ownerId));
    }


    private AppUser user() {
        String suffix = UUID.randomUUID().toString();
        return users.save(AppUser.of("migrate-" + suffix + "@example.com", suffix, 1L, UserRole.MEMBER));
    }
}
