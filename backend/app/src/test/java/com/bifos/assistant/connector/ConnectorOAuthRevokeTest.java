package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.ConnectionOAuthRevoke;
import com.bifos.assistant.connector.connection.application.dto.ConnectionOAuthRevoke.Status;
import com.bifos.assistant.connector.connection.application.dto.ConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOperationFailure;
import com.bifos.assistant.connector.connection.domain.ConnectionAuth;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets.OAuthGrant;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.connection.infra.SealedSecrets;
import com.bifos.assistant.connector.oauth.application.service.ConnectorOAuthApps;
import com.bifos.assistant.connector.oauth.application.service.ConnectorOAuthTokens;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Credentials;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Grant;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Token;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration.AppScope;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorOAuthClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 단추 연결을 해제할 때 서비스 쪽 허락을 취소하는지 대시보드 대역으로 확인한다(스펙 REQ8). */
@BackendIntegrationTest
@OverrideProperties("assistant.browser.gateway-base-url=http://cp.example.test/internal/browser-gateway")
class ConnectorOAuthRevokeTest {
    private static final String PLUGIN = "demo-notes";
    private static final String OTHER_PLUGIN = "demo-issues";
    private static final String SHARED = "demo-mail";
    private static final String OTHER_SHARED = "demo-calendar";
    private static final String AGENT = "demo-drive";
    private static final String OTHER_AGENT = "demo-sheets";
    private static final String SETTINGS = "https://accounts.example.test/settings";
    private static final String GITHUB_SETTINGS = "https://code.example.test/settings";
    private static final String INSTALL = "https://accounts.example.test/installations";
    private static final String ACCESS_TOKEN = "access-token-for-test-1";
    private static final String REFRESH_TOKEN = "refresh-token-for-test-1";

    @Autowired
    ConnectorConnectionService service;

    @Autowired
    ConnectorOAuthTokens tokens;

    @Autowired
    ConnectorOAuthApps apps;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    HermesConnectorClient hermes;

    @Autowired
    HermesConnectorOAuthClient oauth;

    @Autowired
    Clock clock;

    @Autowired
    ConnectorSecretStore secrets;

    @Autowired
    TransactionTemplate transactions;

    private AppUser owner;


    @BeforeEach
    void setUp() {
        when(hermes.readCatalog()).thenReturn(List.of(
            manifest(PLUGIN, new ConnectorOAuthDeclaration("github", AppScope.PLUGIN, List.of("token"), GITHUB_SETTINGS, INSTALL)),
            manifest(OTHER_PLUGIN, new ConnectorOAuthDeclaration("github", AppScope.PLUGIN, List.of("token"), GITHUB_SETTINGS, INSTALL)),
            manifest(SHARED, new ConnectorOAuthDeclaration("google", AppScope.SHARED, List.of("token"), SETTINGS, null)),
            manifest(OTHER_SHARED, new ConnectorOAuthDeclaration("google", AppScope.SHARED, List.of("token"), SETTINGS, null, "client_id")),
            manifest(AGENT, new ConnectorOAuthDeclaration("google-agent", AppScope.SHARED, List.of("token"), SETTINGS, null, "client_id")),
            manifest(OTHER_AGENT, new ConnectorOAuthDeclaration("google-agent", AppScope.SHARED, List.of("token"), SETTINGS, null, "client_id"))));
        long group = 900_000L + Math.floorMod(UUID.randomUUID().getLeastSignificantBits(), 90_000L);
        owner = user(UserRole.MEMBER, group);
        AppUser admin = user(UserRole.ADMIN, group);
        apps.save(PLUGIN, "example-client", "client-secret-for-test-123", "demo-app", admin.id());
        apps.save(SHARED, "shared-client", "shared-secret-for-test-123", null, admin.id());
        apps.save(AGENT, "agent-client", "agent-secret-for-test-123", null, admin.id());
    }


    @Test
    @DisplayName("해제는 허락을 취소하고 앱 설치 화면 주소를 답한다. 메모리에 토큰이 있어도 넘기지 않아 대시보드가 새로 받는다")
    void revokesWithoutTheMemoryToken() {
        ConnectorConnection connection = sealed(PLUGIN, "github");
        when(oauth.refresh(eq(connection.vault()), eq(PLUGIN), any(), eq(REFRESH_TOKEN))).thenReturn(new Grant(
            new Token(Outcome.OK, ACCESS_TOKEN, clock.instant().plus(Duration.ofHours(8))), REFRESH_TOKEN, List.of()));
        tokens.refresh(connection.id(), null);
        when(oauth.revoke(eq(connection.vault()), eq(PLUGIN), any(), isNull(), eq(REFRESH_TOKEN))).thenReturn(Outcome.OK);

        ConnectionSnapshot disconnected = service.disconnect(principal(), PLUGIN);

        assertThat(disconnected.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, INSTALL));
        verify(oauth).revoke(eq(connection.vault()), eq(PLUGIN), any(), isNull(), eq(REFRESH_TOKEN));
        assertThat(tokens.current(connection.id())).isEmpty();
    }


    @Test
    @DisplayName("암호문에 refresh token 이 없는 단추 연결은 대시보드를 부르지 않고 직접 거둘 설정 화면 주소와 함께 실패로 답하며 해제된다")
    void connectionWithoutRefreshTokenSkipsRevoke() {
        connection(PLUGIN, new ConnectionAuth("github", false));

        ConnectionSnapshot disconnected = service.disconnect(principal(), PLUGIN);

        assertThat(disconnected.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, GITHUB_SETTINGS, INSTALL));
        verifyNoInteractions(oauth);
    }


    @Test
    @DisplayName("refresh token 이 암호문에 있으면 그 값으로 취소하고 해제 뒤 두 칸이 비어 있다")
    void revokesWithTheSealedRefreshToken() {
        ConnectorConnection connection = connection(PLUGIN, new ConnectionAuth("github", false));
        transactions.executeWithoutResult(status -> secrets.seal(connections.findById(connection.id()).orElseThrow(), Map.of(),
            new OAuthGrant("github", "example-client", "refresh-token-for-test-1", List.of())));
        when(oauth.revoke(eq(connection.vault()), eq(PLUGIN), any(), isNull(), eq("refresh-token-for-test-1"))).thenReturn(Outcome.OK);

        ConnectionSnapshot disconnected = service.disconnect(principal(), PLUGIN);

        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, INSTALL));
        assertThat(secrets.openSecrets(connection.id(), owner.id())).isEmpty();
    }


    @Test
    @DisplayName("해제는 그 연결의 갱신 잠금을 쥔 채 취소해, 같은 연결의 갱신이 바뀐 refresh token 을 쓰기 전에 옛 값으로 취소하지 않는다")
    void disconnectHoldsTheRefreshLockWhileRevoking() throws Exception {
        ConnectorConnection connection = connection(PLUGIN, new ConnectionAuth("github", false));
        transactions.executeWithoutResult(status -> secrets.seal(connections.findById(connection.id()).orElseThrow(), Map.of(),
            new OAuthGrant("github", "example-client", "refresh-token-for-test-1", List.of())));
        AtomicBoolean refreshed = new AtomicBoolean();
        AtomicBoolean refreshedDuringRevoke = new AtomicBoolean(true);
        Thread[] refresh = new Thread[1];
        when(oauth.revoke(eq(connection.vault()), eq(PLUGIN), any(), isNull(), eq("refresh-token-for-test-1"))).thenAnswer(call -> {
            refresh[0] = Thread.ofPlatform().start(() -> tokens.underRefreshLock(connection.id(), () -> {
                refreshed.set(true);
                return null;
            }));
            // 잠금이 없으면 다른 스레드가 곧 들어온다. 기다려도 들어오지 못했으면 해제가 잠금을 쥐고 있다.
            refresh[0].join(Duration.ofMillis(300));
            refreshedDuringRevoke.set(refreshed.get());
            return Outcome.OK;
        });

        service.disconnect(principal(), PLUGIN);
        refresh[0].join(Duration.ofSeconds(10));

        assertThat(refreshedDuringRevoke).as("취소하는 동안에는 갱신이 잠금을 얻지 못한다").isFalse();
        assertThat(refreshed).as("해제가 끝나면 갱신이 잠금을 얻는다").isTrue();
    }


    @Test
    @DisplayName("서비스가 답하지 않거나 대시보드 호출이 실패해도 해제는 끝나고 직접 거둘 설정 화면 주소를 답한다")
    void failedRevokeStillDisconnects() {
        ConnectorConnection connection = sealed(PLUGIN, "github");
        when(oauth.revoke(eq(connection.vault()), eq(PLUGIN), any(), any(), any())).thenReturn(Outcome.UNAVAILABLE);

        ConnectionSnapshot disconnected = service.disconnect(principal(), PLUGIN);

        assertThat(disconnected.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, GITHUB_SETTINGS, INSTALL));
        verify(oauth).revoke(eq(connection.vault()), eq(PLUGIN), any(), isNull(), eq(REFRESH_TOKEN));

        ConnectorConnection again = sealed(SHARED, "google");
        when(oauth.revoke(eq(again.vault()), eq(SHARED), any(), any(), any())).thenThrow(new IllegalStateException("boom"));

        ConnectionSnapshot second = service.disconnect(principal(), SHARED);

        assertThat(second.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(second.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, SETTINGS, null));
    }


    @Test
    @DisplayName("공유 앱은 같은 사용자의 다른 쓸 수 있는 단추 연결이 있으면 취소하지 않고 없으면 취소한다")
    void sharedAppIsRevokedOnlyForTheLastConnection() {
        sealed(SHARED, "google");
        ConnectorConnection calendar = sealed(OTHER_SHARED, "google");
        when(oauth.revoke(any(), any(), any(), any(), any())).thenReturn(Outcome.OK);

        ConnectionSnapshot first = service.disconnect(principal(), SHARED);

        assertThat(first.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(first.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, SETTINGS, null, true));
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());

        ConnectionSnapshot last = service.disconnect(principal(), OTHER_SHARED);

        assertThat(last.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, null));
        verify(oauth).revoke(eq(calendar.vault()), eq(OTHER_SHARED), any(), isNull(), eq(REFRESH_TOKEN));
    }


    @Test
    @DisplayName("전용 앱의 연결은 같은 전용 앱을 쓰는 마지막 연결을 해제할 때만 취소하고 먼저 있던 공유 앱의 연결은 그대로 둔다")
    void dedicatedAppIsRevokedOnlyForItsLastConnection() {
        ConnectorConnection mail = sealed(SHARED, "google");
        manualGoogle(Map.of("client_id", "shared-client"));
        sealed(AGENT, "google-agent");
        ConnectorConnection sheets = sealed(OTHER_AGENT, "google-agent");
        when(oauth.revoke(any(), any(), any(), any(), any())).thenReturn(Outcome.OK);

        ConnectionSnapshot first = service.disconnect(principal(), AGENT);

        assertThat(first.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, SETTINGS, null, true));
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());

        ConnectionSnapshot last = service.disconnect(principal(), OTHER_AGENT);

        assertThat(last.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, null));
        verify(oauth).revoke(eq(sheets.vault()), eq(OTHER_AGENT), eq(new Credentials("agent-client", "agent-secret-for-test-123")),
            isNull(), eq(REFRESH_TOKEN));
        verifyNoMoreInteractions(oauth);
        ConnectorConnection kept = connections.findById(mail.id()).orElseThrow();
        assertThat(kept.status()).isEqualTo(ConnectionStatus.READY);
        assertThat(kept.fields().auth()).isEqualTo(new ConnectionAuth("google", false));
    }


    @Test
    @DisplayName("전용 앱의 연결이 남아 있어도 먼저 있던 공유 앱의 마지막 연결은 지금처럼 그 앱의 자격으로 취소한다")
    void dedicatedAppDoesNotKeepTheSharedAppAlive() {
        ConnectorConnection mail = sealed(SHARED, "google");
        ConnectorConnection drive = sealed(AGENT, "google-agent");
        when(oauth.revoke(any(), any(), any(), any(), any())).thenReturn(Outcome.OK);

        ConnectionSnapshot disconnected = service.disconnect(principal(), SHARED);

        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, null));
        verify(oauth).revoke(eq(mail.vault()), eq(SHARED), eq(new Credentials("shared-client", "shared-secret-for-test-123")),
            isNull(), eq(REFRESH_TOKEN));
        verifyNoMoreInteractions(oauth);
        assertThat(connections.findById(drive.id()).orElseThrow().status()).isEqualTo(ConnectionStatus.READY);
    }


    @Test
    @DisplayName("플러그인마다 두는 앱도 같은 사용자의 다른 쓸 수 있는 단추 연결이 같은 client ID 를 쓰면 취소하지 않고 건너뛴 까닭을 답한다")
    void pluginAppWithTheSameClientIdIsNotRevoked() {
        apps.save(OTHER_PLUGIN, "example-client", "client-secret-for-test-123", "demo-app", owner.id());
        sealed(PLUGIN, "github");
        ConnectorConnection issues = sealed(OTHER_PLUGIN, "github");
        when(oauth.revoke(any(), any(), any(), any(), any())).thenReturn(Outcome.OK);

        ConnectionSnapshot first = service.disconnect(principal(), PLUGIN);

        assertThat(first.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(first.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, GITHUB_SETTINGS, INSTALL, true));
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());

        // 남은 연결은 같은 앱을 쓰는 다른 연결이 없으므로 취소한다.
        ConnectionSnapshot last = service.disconnect(principal(), OTHER_PLUGIN);

        assertThat(last.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, INSTALL));
        verify(oauth).revoke(eq(issues.vault()), eq(OTHER_PLUGIN), any(), isNull(), eq(REFRESH_TOKEN));
    }


    @Test
    @DisplayName("다른 단추 연결의 앱 줄이 다른 client ID 이면 지금처럼 취소한다")
    void pluginAppWithAnotherClientIdIsRevoked() {
        apps.save(OTHER_PLUGIN, "another-client", "client-secret-for-test-123", "other-app", owner.id());
        sealed(OTHER_PLUGIN, "github");

        assertRevoked();
    }


    @Test
    @DisplayName("다른 단추 연결의 앱 줄을 지워도 발급 앱이 다르면 지금처럼 취소한다")
    void pluginAppWithoutAnAppRowIsRevoked() {
        apps.save(OTHER_PLUGIN, "another-client", "client-secret-for-test-123", "other-app", owner.id());
        sealed(OTHER_PLUGIN, "github");
        apps.clear(OTHER_PLUGIN, owner.id());

        assertRevoked();
    }


    @Test
    @DisplayName("같은 client ID 를 쓰는 다른 연결이 쓸 수 없는 상태이면 지금처럼 취소한다")
    void unusableConnectionDoesNotShareTheApp() {
        apps.save(OTHER_PLUGIN, "example-client", "client-secret-for-test-123", "demo-app", owner.id());
        ConnectorConnection other = sealed(OTHER_PLUGIN, "github");
        ConnectorConnection pending = connections.findById(other.id()).orElseThrow();
        pending.pending(clock.instant());
        connections.save(pending);

        assertRevoked();
    }


    @Test
    @DisplayName("같은 client ID 의 앱 줄이 있어도 다른 연결이 붙여 넣은 연결이면 지금처럼 취소한다")
    void manualConnectionDoesNotShareTheApp() {
        apps.save(OTHER_PLUGIN, "example-client", "client-secret-for-test-123", "demo-app", owner.id());
        connection(OTHER_PLUGIN, ConnectionAuth.MANUAL);

        assertRevoked();
    }


    @Test
    @DisplayName("같은 앱을 직접 입력한 다른 연결이 있으면 취소하지 않고, 그 값을 읽지 못해도 취소하지 않는다")
    void manualConnectionWithTheSameAppIsNotRevoked() {
        manualGoogle(Map.of("client_id", "shared-client"));
        assertSkipped();

        manualGoogle(Map.of());
        assertSkipped();
    }


    @Test
    @DisplayName("다른 앱을 직접 입력한 연결과 client ID 칸이 없는 다른 제공자의 직접 입력 연결은 세지 않고 취소한다")
    void manualConnectionWithAnotherAppIsRevoked() {
        manualGoogle(Map.of("client_id", "another-client"));
        connection(PLUGIN, ConnectionAuth.MANUAL);
        ConnectorConnection connection = sealed(SHARED, "google");
        when(oauth.revoke(any(), any(), any(), any(), any())).thenReturn(Outcome.OK);

        ConnectionSnapshot disconnected = service.disconnect(principal(), SHARED);

        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, null));
        verify(oauth).revoke(eq(connection.vault()), eq(SHARED), any(), isNull(), eq(REFRESH_TOKEN));
    }


    @Test
    @DisplayName("제공자 이름이 다른 직접 입력 연결이 전용 앱과 같은 client ID 를 쓰면 공유 앱 쪽을 해제해도 취소하지 않는다")
    void manualConnectionOfAnotherProviderKeepsTheDedicatedApp() {
        manualGoogle(Map.of("client_id", "agent-client"));
        ConnectorConnection manual = connections.findByUserIdAndConnectorId(owner.id(), OTHER_SHARED).orElseThrow();
        sealed(AGENT, "google-agent");

        ConnectionSnapshot disconnected = service.disconnect(principal(), AGENT);

        assertThat(disconnected.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, SETTINGS, null, true));
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());
        assertThat(connections.findById(manual.id()).orElseThrow().status()).isEqualTo(ConnectionStatus.READY);
    }


    @Test
    @DisplayName("전용 앱 플러그인에 직접 입력한 연결이 먼저 있던 공유 앱과 같은 client ID 를 써도 그 공유 앱을 취소하지 않는다")
    void manualConnectionOfTheDedicatedPluginKeepsTheSharedApp() {
        manual(owner, OTHER_AGENT, Map.of("client_id", "shared-client"));

        assertSkipped();
    }


    @Test
    @DisplayName("같은 앱을 직접 입력한 쪽을 먼저 해제하면 취소를 부르지 않고, 마지막 공유 앱 연결을 해제할 때 취소한다")
    void lastConnectionAfterTheManualOneIsRevoked() {
        manualGoogle(Map.of("client_id", "agent-client"));
        ConnectorConnection drive = sealed(AGENT, "google-agent");
        when(oauth.revoke(any(), any(), any(), any(), any())).thenReturn(Outcome.OK);

        ConnectionSnapshot first = service.disconnect(principal(), OTHER_SHARED);

        assertThat(first.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(first.oauthRevoke()).isNull();
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());

        ConnectionSnapshot last = service.disconnect(principal(), AGENT);

        assertThat(last.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, null));
        verify(oauth).revoke(eq(drive.vault()), eq(AGENT), any(), isNull(), eq(REFRESH_TOKEN));
    }


    @Test
    @DisplayName("제공자 이름이 다른 직접 입력 연결의 client ID 가 다르면 전용 앱의 마지막 연결을 지금처럼 취소한다")
    void manualConnectionOfAnotherProviderWithAnotherAppIsRevoked() {
        manualGoogle(Map.of("client_id", "another-client"));

        assertDedicatedAppRevoked();
    }


    @Test
    @DisplayName("제공자 이름이 다른 직접 입력 연결의 client ID 를 읽지 못하면 같은 앱으로 보고 취소하지 않는다")
    void unreadableManualConnectionOfAnotherProviderIsNotRevoked() {
        manual(owner, OTHER_AGENT, Map.of());

        assertSkipped();
    }


    @Test
    @DisplayName("다른 사용자가 같은 client ID 를 직접 입력한 연결은 비교하지 않고 취소한다")
    void manualConnectionOfAnotherUserIsNotCompared() {
        AppUser other = user(UserRole.MEMBER, owner.groupId());
        manual(other, OTHER_SHARED, Map.of("client_id", "agent-client"));

        assertDedicatedAppRevoked();
    }


    @Test
    @DisplayName("직접 입력한 Google 연결의 암호문이 없거나 client ID 가 비어 읽지 못해도 GitHub 연결의 허락은 취소한다")
    void unreadableManualConnectionOfAnotherServiceIsNotCompared() {
        connection(OTHER_SHARED, ConnectionAuth.MANUAL);
        manual(owner, OTHER_AGENT, Map.of());

        assertRevoked();
    }


    @Test
    @DisplayName("직접 입력한 Google 연결의 암호문이 풀리지 않으면 GitHub 의 허락은 취소하고 다른 제공자 이름의 Google 앱은 취소하지 않는다")
    void undecryptableManualConnectionProtectsOnlyTheSameService() {
        manualGoogle(Map.of("client_id", "another-client"));
        ConnectorConnection manual = connections.findByUserIdAndConnectorId(owner.id(), OTHER_SHARED).orElseThrow();
        // 다른 연결의 암호문은 이 연결의 것으로 풀리지 않는다.
        ConnectorConnection drive = sealed(AGENT, "google-agent");
        SealedSecrets foreign = connections.readSecrets(drive.id()).orElseThrow();
        transactions.executeWithoutResult(status -> connections.writeSecrets(manual.id(), foreign.getSealed(), foreign.getKeyId()));
        assertThatThrownBy(() -> secrets.open(manual)).isInstanceOf(IllegalStateException.class);

        ConnectionSnapshot disconnected = service.disconnect(principal(), AGENT);

        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, SETTINGS, null, true));
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());
        assertRevoked();
    }


    @Test
    @DisplayName("같은 앱의 두 연결을 동시에 해제하면 취소는 나중에 끝난 쪽에서 한 번만 나간다")
    void concurrentDisconnectsRevokeOnce() throws Exception {
        sealed(SHARED, "google");
        sealed(OTHER_SHARED, "google");
        when(oauth.revoke(any(), any(), any(), any(), any())).thenReturn(Outcome.OK);
        CyclicBarrier start = new CyclicBarrier(2);
        List<ConnectionOAuthRevoke> results;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<ConnectionSnapshot> mail = pool.submit(() -> disconnectTogether(start, SHARED));
            Future<ConnectionSnapshot> calendar = pool.submit(() -> disconnectTogether(start, OTHER_SHARED));
            results = List.of(mail.get(30, TimeUnit.SECONDS).oauthRevoke(), calendar.get(30, TimeUnit.SECONDS).oauthRevoke());
        }

        assertThat(results).containsExactlyInAnyOrder(
            new ConnectionOAuthRevoke(Status.FAILED, SETTINGS, null, true), new ConnectionOAuthRevoke(Status.REVOKED, null, null));
        verify(oauth).revoke(any(), any(), any(), any(), any());
    }


    private ConnectionSnapshot disconnectTogether(CyclicBarrier start, String connectorId) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        return service.disconnect(principal(), connectorId);
    }


    private void assertDedicatedAppRevoked() {
        ConnectorConnection drive = sealed(AGENT, "google-agent");
        when(oauth.revoke(any(), any(), any(), any(), any())).thenReturn(Outcome.OK);

        ConnectionSnapshot disconnected = service.disconnect(principal(), AGENT);

        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, null));
        verify(oauth).revoke(eq(drive.vault()), eq(AGENT), any(), isNull(), eq(REFRESH_TOKEN));
    }


    @Test
    @DisplayName("구글 앱을 바꾼 뒤 해제해도 옛 앱을 직접 입력한 다른 연결의 허락을 취소하지 않는다")
    void changedGoogleAppKeepsManualConnectionUsingIssuedApp() {
        manualGoogle(Map.of("client_id", "agent-client"));
        sealed(AGENT, "google-agent");
        apps.save(AGENT, "replacement-client", "replacement-secret-for-test", null, owner.id());

        ConnectionSnapshot disconnected = service.disconnect(principal(), AGENT);

        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, SETTINGS, null, true));
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("구글 앱을 바꿔도 새 앱을 쓰는 단추 연결만 남아 있으면 옛 앱의 마지막 허락을 취소한다")
    void changedGoogleAppRevokesLastGrantOfIssuedApp() {
        ConnectorConnection drive = sealed(AGENT, "google-agent");
        apps.save(AGENT, "replacement-client", "replacement-secret-for-test", null, owner.id());
        sealed(OTHER_AGENT, "google-agent");
        when(oauth.revoke(any(), any(), any(), any(), any())).thenReturn(Outcome.OK);

        ConnectionSnapshot disconnected = service.disconnect(principal(), AGENT);

        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, null));
        verify(oauth).revoke(eq(drive.vault()), eq(AGENT), any(), isNull(), eq(REFRESH_TOKEN));
    }


    private void manualGoogle(Map<String, String> values) {
        manual(owner, OTHER_SHARED, values);
    }


    /** 앱 자격을 직접 입력한 쓸 수 있는 연결이다. 앞에 만든 것이 있으면 바꾼다. */
    private void manual(AppUser user, String connectorId, Map<String, String> values) {
        connections.findByUserIdAndConnectorId(user.id(), connectorId).ifPresent(connections::delete);
        ConnectorConnection manual = connection(user, connectorId, ConnectionAuth.MANUAL);
        transactions.executeWithoutResult(status -> secrets.seal(connections.findById(manual.id()).orElseThrow(), values));
    }


    private void assertSkipped() {
        connections.findByUserIdAndConnectorId(owner.id(), SHARED).ifPresent(connections::delete);
        sealed(SHARED, "google");

        ConnectionSnapshot disconnected = service.disconnect(principal(), SHARED);

        assertThat(disconnected.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, SETTINGS, null, true));
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());
    }


    /** 첫 플러그인의 단추 연결을 해제하면 대시보드 취소를 부르고 건너뛴 까닭 없이 답한다. */
    private void assertRevoked() {
        ConnectorConnection connection = sealed(PLUGIN, "github");
        when(oauth.revoke(any(), any(), any(), any(), any())).thenReturn(Outcome.OK);

        ConnectionSnapshot disconnected = service.disconnect(principal(), PLUGIN);

        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.REVOKED, null, INSTALL));
        verify(oauth).revoke(eq(connection.vault()), eq(PLUGIN), any(), isNull(), eq(REFRESH_TOKEN));
    }


    @Test
    @DisplayName("카탈로그에서 빠진 플러그인의 단추 연결은 취소를 부르지 않고 주소 없이 실패로 답하며 해제된다")
    void removedConnectorSkipsRevoke() {
        ConnectorConnection connection = connection(PLUGIN, new ConnectionAuth("github", false));
        when(hermes.readCatalog()).thenReturn(List.of());

        ConnectionSnapshot disconnected = service.disconnect(principal(), PLUGIN);

        assertThat(disconnected.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, null, null));
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("앱 자격이 지워진 플러그인의 단추 연결은 취소를 부르지 않고 설정 화면 주소와 함께 실패로 답하며 해제된다")
    void missingAppSkipsRevoke() {
        ConnectorConnection connection = connection(PLUGIN, new ConnectionAuth("github", false));
        apps.clear(PLUGIN, owner.id());

        ConnectionSnapshot disconnected = service.disconnect(principal(), PLUGIN);

        assertThat(disconnected.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(disconnected.oauthRevoke()).isEqualTo(new ConnectionOAuthRevoke(Status.FAILED, GITHUB_SETTINGS, INSTALL));
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("바인딩을 떼지 못하면 허락을 취소하지 않고 연결은 준비 안 됨으로 남는다")
    void detachFailureDoesNotRevoke() {
        ConnectorConnection connection = connection(PLUGIN, new ConnectionAuth("github", false));
        String code = "revoke-" + UUID.randomUUID().toString().substring(0, 13);
        Agent agent = agents.save(Agent.of(
            code, code, "profile-" + code, "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, owner.id()));
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "demo", clock.instant());
        binding.installed(false, clock.instant());
        binding.ready(clock.instant());
        bindings.save(binding);
        when(hermes.unbindConnector(anyString(), anyString(), anyString())).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> service.disconnect(principal(), PLUGIN)).isInstanceOf(ConnectorOperationFailure.class);

        verify(oauth, never()).revoke(any(), any(), any(), any(), any());
        assertThat(connections.findById(connection.id()).orElseThrow().status()).isEqualTo(ConnectionStatus.PENDING);
    }


    @Test
    @DisplayName("붙여 넣은 연결의 해제는 취소를 부르지 않고 취소 결과가 없다")
    void manualConnectionHasNoRevoke() {
        connection(PLUGIN, ConnectionAuth.MANUAL);

        ConnectionSnapshot disconnected = service.disconnect(principal(), PLUGIN);

        assertThat(disconnected.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(disconnected.oauthRevoke()).isNull();
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());
    }


    private CurrentUser principal() {
        return new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
    }


    /** refresh token 을 암호문에 둔 단추 연결이다. */
    private ConnectorConnection sealed(String connectorId, String provider) {
        ConnectorManifest declared = hermes.readCatalog().stream()
            .filter(manifest -> manifest.id().equals(connectorId)).findFirst().orElseThrow();
        String clientId = apps.app(declared).orElseThrow().credentials().clientId();
        ConnectorConnection connection = connection(connectorId, new ConnectionAuth(provider, false));
        transactions.executeWithoutResult(status -> secrets.seal(connections.findById(connection.id()).orElseThrow(), Map.of(),
            new OAuthGrant(provider, clientId, REFRESH_TOKEN, List.of())));
        return connection;
    }


    private ConnectorConnection connection(String connectorId, ConnectionAuth auth) {
        return connection(owner, connectorId, auth);
    }


    private ConnectorConnection connection(AppUser user, String connectorId, ConnectionAuth auth) {
        ConnectorConnection connection = ConnectorConnection.pending(user.id(), connectorId, clock.instant());
        connection.connected(new ConnectionFields(Map.of(), Map.of(), auth), clock.instant());
        return connections.save(connection);
    }


    private AppUser user(UserRole role, long group) {
        return users.save(AppUser.of("oauth-revoke-" + UUID.randomUUID() + "@example.test", "검사 사용자", group, role));
    }


    private static ConnectorManifest manifest(String id, ConnectorOAuthDeclaration oauth) {
        List<ConnectorField> fields = List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null));
        return new ConnectorManifest(
            id, "데모 " + id, "", fields, "verify", "demo", 1, List.of(), List.of(),
            ConnectorAppearance.NONE, false, false, null, null, null, null, null, null, null, oauth);
    }
}
