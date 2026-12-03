package com.bifos.assistant.connector.secret.application;

import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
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
 * <p>보관 파일, 옛 사본, 풀 수 없는 파일, 원격 바인딩, 닿지 못한 대시보드, 지우기 전에 멈춘 주기를 차례로 본다. 다시 돌리면 바뀌는 것이 없어야 한다.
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
    PlatformTransactionManager transactionManager;


    @BeforeEach
    void setUp() {
        // 옮기기는 DB 의 모든 연결을 대상으로 고른다. 같은 컨텍스트의 다른 테스트가 남긴 연결이 수에 섞이지 않게 먼저 비운다.
        bindings.deleteAll();
        connections.deleteAll();
        reset(dashboard);
        when(connector.readCatalog()).thenReturn(List.of(
            manifest(LOCAL, ConnectorManifest.TRANSPORT_LOCAL), manifest(REMOTE, ConnectorManifest.TRANSPORT_REMOTE),
            fieldless(FIELDLESS, ConnectorManifest.TRANSPORT_LOCAL), fieldless(FIELDLESS_REMOTE, ConnectorManifest.TRANSPORT_REMOTE)));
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

        assertThat(first).isEqualTo(new SecretMigrationCounts(1, 0, 0, 0, 0, 1, 1));
        assertThat(second).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0));
        ConnectorConnection moved = connections.findById(connection.id()).orElseThrow();
        assertThat(moved.vaultStored()).isFalse();
        assertThat(secrets.open(moved)).contains(Map.of("token", SECRET));
        assertThat(bindings.findByConnectionId(connection.id())).singleElement()
            .satisfies(binding -> assertThat(binding.restartRequired()).isTrue());
        assertThat(output.getOut()).contains("연결 값 옮기기: 옮김 1, 이미 옮김 0, 대조 실패 0, 남음 0, 건너뜀 0, 지운 파일 1, 정의 바꿈 1")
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

        assertThat(first).isEqualTo(new SecretMigrationCounts(1, 0, 0, 0, 0, 1, 1));
        assertThat(second).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0));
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

        assertThat(counts).isEqualTo(new SecretMigrationCounts(1, 0, 0, 0, 0, 1, 0));
        verify(dashboard, never()).export(anyString(), anyString(), anyList());
        verify(dashboard, never()).purge(anyString(), anyString(), anyString(), anyList(), anyBoolean());
        ConnectorConnection moved = connections.findById(connection.id()).orElseThrow();
        assertThat(moved.vaultStored()).isFalse();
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
    @DisplayName("칸 있는 원격 연결은 대조한 뒤 보관 파일만 지우고, 사본은 중계로 바꾸는 다음 단계가 지우도록 옮기기 대상으로 남긴다")
    void remoteConnectionDeletesOnlyTheVaultAndStaysPending() {
        ConnectorConnection connection = legacyConnection(user(), REMOTE);
        when(dashboard.export(connection.vault(), REMOTE, List.of())).thenReturn(new Exported(Source.VAULT, Map.of("token", SECRET)));
        when(connector.deleteVault(connection.vault())).thenReturn(true);

        SecretMigrationCounts counts = migration.runOnce();

        assertThat(counts).isEqualTo(new SecretMigrationCounts(0, 0, 0, 1, 1, 1, 0));
        assertThat(secrets.open(connections.findById(connection.id()).orElseThrow())).contains(Map.of("token", SECRET));
        assertThat(connections.findById(connection.id()).orElseThrow().vaultStored()).isTrue();
        assertThat(connections.findMigrationCandidates(ConnectionStatus.DISCONNECTED)).contains(connection.id());
        verify(connector).deleteVault(connection.vault());
        verify(dashboard, never()).purge(eq(connection.vault()), anyString(), anyString(), anyList(), anyBoolean());
        verify(dashboard, never()).purgeRemote(anyString(), anyString(), anyMap(), anyList());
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
        assertThat(second).isEqualTo(new SecretMigrationCounts(0, 0, 0, 0, 0, 0, 0));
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


    private void bind(Agent agent, ConnectorConnection connection) {
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "demo", NOW);
        binding.ready(NOW);
        bindings.save(binding);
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
