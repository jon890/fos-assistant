package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.hermes.domain.ConnectorTransport;
import com.bifos.assistant.connector.connection.domain.ConnectionAuth;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets.OAuthGrant;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.RelayTools;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.application.port.ConnectorRelayProbe;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.connection.presentation.ConnectorConnectionController;
import com.bifos.assistant.connector.oauth.application.service.ConnectorOAuthApps;
import com.bifos.assistant.connector.oauth.application.support.ConnectorOAuthSigner;
import com.bifos.assistant.connector.oauth.application.service.ConnectorOAuthTokens;
import com.bifos.assistant.connector.oauth.presentation.ConnectorOAuthController;
import com.bifos.assistant.connector.oauth.presentation.ConnectorTokenController;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Authorization;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Exchange;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Grant;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Mode;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Token;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration.AppScope;
import com.bifos.assistant.hermes.application.port.ConnectorOAuthFlowConflict;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorOAuthClient;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorsResponseContract;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 단추 연결의 시작과 돌아오기를 대시보드 대역으로 확인한다(스펙 REQ3, REQ4, REQ5, REQ9, REQ11). */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@OverrideProperties("assistant.browser.gateway-base-url=http://cp.example.test/internal/browser-gateway")
class ConnectorOAuthFlowTest {
    private static final String TOKEN_BASE = "http://cp.example.test";
    private static final String CONNECTOR = "demo-notes";
    private static final String PLAIN = "demo-plain";
    private static final String REDIRECT = "https://web.example.test/connections/oauth/callback";
    private static final String CLIENT_SECRET = "client-secret-for-test-123";
    private static final String ACCESS_TOKEN = "access-token-for-test-1";
    private static final String CODE = "code-for-test-1";
    private static final String REFRESH_TOKEN = "refresh-token-for-test-1";
    private static final String LEGACY = "demo-legacy";
    private static final String LOGIN = "https://accounts.example.test/login";
    private static final String INSTALL = "https://accounts.example.test/apps/demo-app/installations/new";
    /** 같은 GitHub App 을 함께 쓰는 다른 플러그인(운영의 커리어 플러그인 자리)이다. */
    private static final String SIBLING = "demo-career";
    private static final String REMOTE = "remote-files";
    private static final ConnectorRemote REMOTE_SERVER = new ConnectorRemote("https://remote.example.test/mcp", List.of());
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ConnectorOAuthController controller;

    @Autowired
    ConnectorConnectionController connectionController;

    @Autowired
    ConnectorTokenController tokenController;

    @Autowired
    ConnectorOAuthApps apps;

    @Autowired
    ConnectorOAuthTokens tokens;

    @Autowired
    ConnectorOAuthSigner signer;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorSecretStore secrets;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    AppUserRepository users;

    @Autowired
    HermesConnectorClient hermes;

    @Autowired
    HermesConnectorOAuthClient oauth;

    @Autowired
    ConnectorRelayProbe relayProbe;

    @Autowired
    TestClock clock;

    private MockMvc mvc;
    private AppUser owner;
    private AppUser admin;


    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(controller, connectionController, tokenController)
            .setControllerAdvice(new GlobalExceptionHandler()).alwaysExpect(ConnectorsResponseContract.matches())
            .alwaysExpect(InternalResponseContract.matches()).build();
        when(hermes.readCatalog()).thenReturn(List.of(
            manifest(CONNECTOR, true, ConnectorTransport.LOCAL), manifest(PLAIN, false, ConnectorTransport.LOCAL),
            manifest(LEGACY, true, null)));
        when(hermes.call(eq(CONNECTOR), eq("verify"), any(), any())).thenReturn(CallResult.success(JSON.createObjectNode()));
        when(oauth.authorizeUrl(any())).thenReturn(LOGIN);
        when(oauth.exchangeStateless(any())).thenReturn(granted());
        // 다른 검사가 남긴 관리자와 섞이지 않게 검사마다 그룹을 따로 쓴다.
        long group = 800_000L + Math.floorMod(UUID.randomUUID().getLeastSignificantBits(), 90_000L);
        admin = user(UserRole.ADMIN, group);
        owner = user(UserRole.MEMBER, group);
        apps.save(CONNECTOR, "example-client", CLIENT_SECRET, "demo-app", admin.id());
        signIn(owner);
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        clock.reset();
    }


    @Test
    @DisplayName("MEMBER 역할 사용자가 단추로 연결하면 교환과 확인 뒤 refresh token 을 암호문에 쓰고 대시보드 begin, commit 은 없다")
    void memberConnectsThroughButton(CapturedOutput output) throws Exception {
        mvc.perform(get("/api/v1/connectors")).andExpect(status().isOk()).andExpect(jsonPath("$[0].oauth.ready").value(true));

        String startBody = mvc.perform(start(CONNECTOR, REDIRECT, "{\"repo\":\"me/notes\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.authorizeUrl").value(LOGIN))
            .andReturn().getResponse().getContentAsString();
        ConnectorConnection reserved = connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR).orElseThrow();
        assertThat(reserved.status()).as("끝나기 전에는 연결로 보이지 않는다").isEqualTo(ConnectionStatus.DISCONNECTED);
        Authorization sent = authorization();
        assertThat(sent.mode()).as("GitHub App 도 허락 화면으로 먼저 보낸다").isEqualTo(Mode.AUTHORIZE);
        assertThat(sent.appSlug()).isEqualTo("demo-app");
        assertThat(sent.clientId()).isEqualTo("example-client");
        assertThat(sent.redirectUri()).isEqualTo(REDIRECT);
        assertThat(sent.codeChallenge()).as("허락 화면에는 challenge 를 넣는다").isNotBlank();
        assertThat(sent.state()).startsWith("v1." + owner.id() + "." + CONNECTOR + ".");

        String completeBody = mvc.perform(complete(sent.state(), CODE, null, null))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.outcome").value("CONNECTED"))
            .andExpect(jsonPath("$.connectorId").value(CONNECTOR))
            .andReturn().getResponse().getContentAsString();

        ArgumentCaptor<Exchange> exchange = ArgumentCaptor.forClass(Exchange.class);
        InOrder order = inOrder(oauth, hermes);
        order.verify(oauth).exchangeStateless(exchange.capture());
        String nonce = exchange.getValue().nonce();
        String pendingUrl = TOKEN_BASE + "/internal/connector-token/p" + reserved.id() + "." + nonce + ".";
        assertThat(exchange.getValue().tokenUrl()).startsWith(pendingUrl);
        order.verify(hermes).call(CONNECTOR, "verify", Map.of("repo", "me/notes"), exchange.getValue().tokenUrl());
        assertThat(exchange.getValue().code()).isEqualTo(CODE);
        assertThat(nonce).isNotBlank();
        assertThat(ConnectorOAuthSigner.pkceChallenge(exchange.getValue().codeVerifier())).isEqualTo(sent.codeChallenge());
        assertThat(exchange.getValue().redirectUri()).isEqualTo(REDIRECT);
        assertThat(exchange.getValue().credentials().clientSecret()).isEqualTo(CLIENT_SECRET);
        verify(oauth, never()).discard(any(), any(), any(), any(), any());
        ConnectionSecrets sealed = secrets.openSecrets(reserved.id(), owner.id()).orElseThrow();
        assertThat(sealed.values()).isEqualTo(Map.of("repo", "me/notes"));
        assertThat(sealed.oauth()).isEqualTo(new OAuthGrant("github", "example-client", REFRESH_TOKEN, List.of("repo")));
        String currentUrl = signer.currentUrl(reserved.id()).orElseThrow();

        String view = mvc.perform(get("/api/v1/connections/" + CONNECTOR))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.auth.method").value("oauth"))
            .andExpect(jsonPath("$.auth.provider").value("github"))
            .andExpect(jsonPath("$.auth.reconnectRequired").value(false))
            .andExpect(jsonPath("$.values.repo").value("me/notes"))
            .andExpect(jsonPath("$.secretPrefixes.token").doesNotExist())
            .andReturn().getResponse().getContentAsString();
        tokens.opened(reserved.id());
        mvc.perform(get(currentUrl.substring(TOKEN_BASE.length())))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.access_token").value(ACCESS_TOKEN));
        verify(oauth, never()).refresh(any(), any(), any(), any());

        assertThat(startBody + completeBody + view).doesNotContain(ACCESS_TOKEN, CLIENT_SECRET, CODE, REFRESH_TOKEN);
        assertThat(output.getAll()).doesNotContain(ACCESS_TOKEN, CLIENT_SECRET, CODE, REFRESH_TOKEN);
        mvc.perform(complete(sent.state(), CODE, null, null))
            .andExpect(jsonPath("$.outcome").value("INVALID_STATE"))
            .andExpect(jsonPath("$.connectorId").isEmpty());
        verify(oauth, times(1)).exchangeStateless(any());
    }


    @Test
    @DisplayName("위조했거나 만료됐거나 다른 사용자가 시작한 상태 값은 받지 않고 주인의 흐름은 남는다")
    void rejectsForgedExpiredAndForeignStates() throws Exception {
        String state = started("{\"repo\":\"me/notes\"}");
        String forged = state.substring(0, state.length() - 64) + "0".repeat(64);
        mvc.perform(complete(forged, CODE, null, null)).andExpect(jsonPath("$.outcome").value("INVALID_STATE"));
        mvc.perform(complete("not-a-state", CODE, null, null)).andExpect(jsonPath("$.outcome").value("INVALID_STATE"));
        mvc.perform(complete(null, CODE, null, null)).andExpect(jsonPath("$.outcome").value("INVALID_STATE"));

        signIn(user(UserRole.MEMBER, owner.groupId()));
        mvc.perform(complete(state, CODE, null, null)).andExpect(jsonPath("$.outcome").value("INVALID_STATE"));
        verify(oauth, never()).exchangeStateless(any());
        verify(oauth, never()).discard(any(), any(), any(), any(), any());

        signIn(owner);
        clock.set(clock.instant().plus(ConnectorOAuthSigner.STATE_TTL));
        mvc.perform(complete(state, CODE, null, null)).andExpect(jsonPath("$.outcome").value("INVALID_STATE"));
        verify(oauth, never()).exchangeStateless(any());
        clock.reset();

        mvc.perform(complete(state, CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));
    }


    @Test
    @DisplayName("서비스 화면에서 거절하면 아무것도 저장하지 않고 대기 파일을 지운다")
    void deniedStoresNothing() throws Exception {
        String state = started("{\"repo\":\"me/notes\"}");

        mvc.perform(complete(state, null, "access_denied", null))
            .andExpect(jsonPath("$.outcome").value("DENIED"))
            .andExpect(jsonPath("$.connectorId").value(CONNECTOR));

        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR).orElseThrow();
        assertThat(connection.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        verify(oauth).discard(eq(connection.vault()), eq(CONNECTOR), anyString(), any(), isNull());
        verify(oauth, never()).exchangeStateless(any());
        mvc.perform(get("/api/v1/connectors")).andExpect(jsonPath("$[0].myStatus").value("DISCONNECTED"));
        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), null, null, null)).andExpect(jsonPath("$.outcome").value("DENIED"));
    }


    @Test
    @DisplayName("교환이 실패하면 까닭을 구분해 답하고 앱 거절은 관리자에게 알린다")
    void exchangeFailuresAreToldApart() throws Exception {
        when(oauth.exchangeStateless(any())).thenReturn(Grant.failed(Outcome.SCOPE_DENIED));
        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("SCOPE_DENIED"));
        when(oauth.exchangeStateless(any())).thenReturn(Grant.failed(Outcome.GRANT_REVOKED));
        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("DENIED"));
        when(oauth.exchangeStateless(any())).thenReturn(Grant.failed(Outcome.UNAVAILABLE));
        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("UNAVAILABLE"));
        when(oauth.exchangeStateless(any())).thenThrow(new IllegalStateException("boom " + CLIENT_SECRET));
        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("UNAVAILABLE"));
        assertThat(notificationsOf(admin)).isEmpty();
        verify(oauth, times(4)).discard(any(), eq(CONNECTOR), anyString(), any(), isNull());

        Mockito.reset(oauth);
        when(oauth.authorizeUrl(any())).thenReturn(LOGIN);
        when(oauth.exchangeStateless(any())).thenReturn(Grant.failed(Outcome.APP_REJECTED));
        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("APP_REJECTED"));
        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("APP_REJECTED"));
        List<Notification> sent = notificationsOf(admin);
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst().kind()).isEqualTo(NotificationKind.CONNECTOR_OAUTH_APP_REJECTED);
        assertThat(notificationsOf(owner)).isEmpty();

        when(oauth.exchangeStateless(any())).thenThrow(new ConnectorOAuthFlowConflict());
        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("SUPERSEDED"));
        verify(oauth, times(2)).discard(any(), any(), any(), any(), any());
        assertThat(connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR).orElseThrow().status())
            .isEqualTo(ConnectionStatus.DISCONNECTED);
    }


    @Test
    @DisplayName("확인 도구가 실패하면 저장하지 않고 받은 토큰을 취소하며 까닭을 답한다")
    void verifyFailureDiscardsTheToken() throws Exception {
        when(hermes.call(eq(CONNECTOR), eq("verify"), any(), any()))
            .thenReturn(CallResult.failure(ConnectorCallError.CREDENTIAL_REJECTED));
        String state = started("{\"repo\":\"me/notes\"}");

        mvc.perform(complete(state, CODE, null, null))
            .andExpect(jsonPath("$.outcome").value("VERIFY_FAILED"))
            .andExpect(jsonPath("$.reason").value("CONNECTOR_CREDENTIAL_REJECTED"));

        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR).orElseThrow();
        assertThat(connection.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        String nonce = exchangedNonce();
        verify(oauth).discard(eq(connection.vault()), eq(CONNECTOR), eq(nonce), any(), eq(ACCESS_TOKEN));
        assertThat(tokens.pending(connection.id(), nonce)).isEmpty();
        assertThat(tokens.current(connection.id())).isEmpty();
        assertThat(secrets.openSecrets(connection.id(), owner.id())).isEmpty();
    }


    @Test
    @DisplayName("GitHub App 이 이미 설치된 계정은 허락 화면에서 돌아오면 설치 화면을 거치지 않고 바로 연결된다")
    void alreadyInstalledAccountConnectsWithoutInstallScreen() throws Exception {
        String state = started("{\"repo\":\"me/notes\"}");

        mvc.perform(complete(state, CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));

        ArgumentCaptor<Authorization> sent = ArgumentCaptor.forClass(Authorization.class);
        verify(oauth, times(1)).authorizeUrl(sent.capture());
        assertThat(sent.getValue().mode()).isEqualTo(Mode.AUTHORIZE);
        verify(oauth, never()).discard(any(), any(), any(), any(), any());
        assertThat(connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR).orElseThrow().status()).isEqualTo(ConnectionStatus.READY);
    }


    @Test
    @DisplayName("GitHub App 이 설치되지 않은 계정은 허락 뒤 설치 화면으로 한 번 보내고, 설치하고 돌아오면 연결된다. 같은 App 을 쓰는 다른 플러그인 연결은 그대로다")
    void notInstalledAccountGoesThroughInstallScreenAndKeepsSiblingConnection() throws Exception {
        ConnectorConnection sibling = siblingConnected();
        String state = started("{\"repo\":\"me/notes\"}");
        when(oauth.exchangeStateless(any())).thenReturn(granted(false), granted(true));
        when(oauth.authorizeUrl(any())).thenReturn(INSTALL);

        mvc.perform(complete(state, CODE, null, null))
            .andExpect(jsonPath("$.outcome").value("REAUTHORIZE"))
            .andExpect(jsonPath("$.authorizeUrl").value(INSTALL));

        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR).orElseThrow();
        assertThat(connection.status()).as("설치 전에는 연결로 보이지 않는다").isEqualTo(ConnectionStatus.DISCONNECTED);
        String nonce = exchangedNonce();
        // 받은 access token 하나만 취소한다. App 허락(grant) 취소는 같은 App 의 다른 연결까지 끊으므로 부르지 않는다.
        verify(oauth).discard(eq(connection.vault()), eq(CONNECTOR), eq(nonce), any(), eq(ACCESS_TOKEN));
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());
        assertThat(tokens.pending(connection.id(), nonce)).isEmpty();
        Authorization install = authorization();
        assertThat(install.mode()).isEqualTo(Mode.INSTALL);
        assertThat(install.appSlug()).isEqualTo("demo-app");
        assertThat(install.codeChallenge()).as("설치 화면은 challenge 를 받지 않는다").isNull();
        assertThat(install.state()).isNotEqualTo(state);
        mvc.perform(complete(state, CODE, null, null)).andExpect(jsonPath("$.outcome").value("INVALID_STATE"));

        // 설치를 마치면 GitHub 이 「설치 때 사용자 인증 요청」 으로 코드와 setup_action=install 을 주며 돌아온다.
        mvc.perform(complete(install.state(), CODE, null, "install")).andExpect(jsonPath("$.outcome").value("CONNECTED"));

        ArgumentCaptor<Exchange> exchanges = ArgumentCaptor.forClass(Exchange.class);
        verify(oauth, times(2)).exchangeStateless(exchanges.capture());
        assertThat(exchanges.getAllValues().getLast().nonce()).as("같은 대기 상태를 이어 쓴다").isEqualTo(nonce);
        assertThat(exchanges.getAllValues().getLast().codeVerifier()).isNull();
        assertThat(connections.findById(connection.id()).orElseThrow().status()).isEqualTo(ConnectionStatus.READY);
        ConnectorConnection keptSibling = connections.findById(sibling.id()).orElseThrow();
        assertThat(keptSibling.status()).isEqualTo(ConnectionStatus.READY);
        assertThat(keptSibling.fields()).isEqualTo(sibling.fields());
        assertThat(secrets.openSecrets(sibling.id(), owner.id()).orElseThrow().oauth()).isNotNull();
        verify(oauth, never()).discard(eq(sibling.vault()), any(), any(), any(), any());
        verify(oauth, never()).revoke(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("설치 화면에서 돌아왔는데도 설치가 보이지 않으면 설치 화면을 다시 돌지 않고 연결한다")
    void installScreenIsShownOnlyOnce() throws Exception {
        String state = started("{\"repo\":\"me/notes\"}");
        when(oauth.exchangeStateless(any())).thenReturn(granted(false));

        mvc.perform(complete(state, CODE, null, null)).andExpect(jsonPath("$.outcome").value("REAUTHORIZE"));
        mvc.perform(complete(authorization().state(), CODE, null, "install")).andExpect(jsonPath("$.outcome").value("CONNECTED"));

        verify(oauth, times(2)).authorizeUrl(any());
    }


    @Test
    @DisplayName("설치 화면과 허락 화면을 오가며 상태 값을 새로 받아도 시작에서 10분이 지나면 만료로 끝난다")
    void reauthorizeDoesNotExtendTheFlowExpiry() throws Exception {
        String state = started("{\"repo\":\"me/notes\"}");
        when(oauth.exchangeStateless(any())).thenReturn(granted(false));
        mvc.perform(complete(state, CODE, null, null)).andExpect(jsonPath("$.outcome").value("REAUTHORIZE"));

        clock.set(clock.instant().plus(ConnectorOAuthSigner.STATE_TTL.dividedBy(2)));
        mvc.perform(complete(authorization().state(), null, null, "update")).andExpect(jsonPath("$.outcome").value("REAUTHORIZE"));
        String renewed = authorization().state();
        clock.set(clock.instant().plus(ConnectorOAuthSigner.STATE_TTL.dividedBy(2)).plusSeconds(1));

        mvc.perform(complete(renewed, CODE, null, null))
            .andExpect(jsonPath("$.outcome").value("INVALID_STATE"))
            .andExpect(jsonPath("$.connectorId").isEmpty());
        verify(oauth, times(1)).exchangeStateless(any());
        assertThat(connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR).orElseThrow().status())
            .isEqualTo(ConnectionStatus.DISCONNECTED);
    }


    @Test
    @DisplayName("설치 여부를 주지 않는 옛 Hermes 의 교환 답은 설치된 것으로 보고 지금처럼 연결한다")
    void unknownInstallationConnectsAsBefore() throws Exception {
        when(oauth.exchangeStateless(any())).thenReturn(new Grant(
            new Token(Outcome.OK, ACCESS_TOKEN, clock.instant().plus(Duration.ofHours(8))), REFRESH_TOKEN, List.of("repo")));

        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));

        verify(oauth, times(1)).authorizeUrl(any());
        verify(oauth, never()).discard(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("설치 화면에서 거절하고 돌아오면 지금처럼 거절로 끝나고 아무것도 저장하지 않는다")
    void deniedOnInstallScreenStoresNothing() throws Exception {
        String state = started("{\"repo\":\"me/notes\"}");
        when(oauth.exchangeStateless(any())).thenReturn(granted(false));
        mvc.perform(complete(state, CODE, null, null)).andExpect(jsonPath("$.outcome").value("REAUTHORIZE"));

        mvc.perform(complete(authorization().state(), null, "access_denied", null)).andExpect(jsonPath("$.outcome").value("DENIED"));

        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR).orElseThrow();
        assertThat(connection.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        assertThat(secrets.openSecrets(connection.id(), owner.id())).isEmpty();
        verify(oauth, times(1)).exchangeStateless(any());
    }


    @Test
    @DisplayName("이미 설치된 앱이라 코드 없이 돌아오면 PKCE 를 넣은 허락 화면으로 한 번 더 보낸다")
    void installedAppIsSentToAuthorizeWithPkce() throws Exception {
        String state = started("{\"repo\":\"me/notes\"}");
        when(oauth.authorizeUrl(any())).thenReturn(LOGIN + "/authorize");

        mvc.perform(complete(state, null, null, "update"))
            .andExpect(jsonPath("$.outcome").value("REAUTHORIZE"))
            .andExpect(jsonPath("$.authorizeUrl").value(LOGIN + "/authorize"));

        ArgumentCaptor<Authorization> sent = ArgumentCaptor.forClass(Authorization.class);
        verify(oauth, times(2)).authorizeUrl(sent.capture());
        Authorization again = sent.getAllValues().get(1);
        assertThat(again.mode()).isEqualTo(Mode.AUTHORIZE);
        assertThat(again.codeChallenge()).isNotBlank();
        assertThat(again.state()).isNotEqualTo(state);

        mvc.perform(complete(again.state(), CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));
        ArgumentCaptor<Exchange> exchange = ArgumentCaptor.forClass(Exchange.class);
        verify(oauth).exchangeStateless(exchange.capture());
        assertThat(ConnectorOAuthSigner.pkceChallenge(exchange.getValue().codeVerifier())).isEqualTo(again.codeChallenge());
    }


    @Test
    @DisplayName("같은 연결로 흐름 둘을 시작하면 나중 흐름이 이기고 앞 흐름은 SUPERSEDED 로 기존 연결을 그대로 둔다")
    void laterFlowWinsAndEarlierFlowIsSuperseded() throws Exception {
        ConnectorConnection manual = manualConnection();
        String earlier = started("{\"repo\":\"me/earlier\"}");
        String later = started("{\"repo\":\"me/later\"}");

        mvc.perform(complete(earlier, CODE, null, null)).andExpect(jsonPath("$.outcome").value("SUPERSEDED"));
        ConnectorConnection kept = connections.findById(manual.id()).orElseThrow();
        assertThat(kept.status()).isEqualTo(ConnectionStatus.READY);
        assertThat(kept.fields()).isEqualTo(manual.fields());
        assertThat(tokens.current(manual.id())).isEmpty();
        assertThat(secrets.openSecrets(manual.id(), owner.id())).isEmpty();

        mvc.perform(complete(later, CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));
        assertThat(connections.findById(manual.id()).orElseThrow().fields().values()).containsEntry("repo", "me/later");
        assertThat(secrets.openSecrets(manual.id(), owner.id()).orElseThrow().oauth()).isNotNull();
        // 끝난 흐름은 다시 받지 않는다.
        mvc.perform(complete(earlier, CODE, null, null)).andExpect(jsonPath("$.outcome").value("INVALID_STATE"));
    }


    @Test
    @DisplayName("붙여 넣은 연결에서 단추로 다시 연결하면 방식이 바뀌고 다시 붙여 넣으면 통로가 닫힌다")
    void switchesBetweenManualAndButton() throws Exception {
        ConnectorConnection manual = manualConnection();

        mvc.perform(complete(started("{\"repo\":\"me/other\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));
        ConnectorConnection switched = connections.findById(manual.id()).orElseThrow();
        assertThat(switched.fields().auth()).isEqualTo(new ConnectionAuth("github", false));
        assertThat(switched.fields().secretPrefixes()).doesNotContainKey("token");
        assertThat(switched.fields().values()).containsEntry("repo", "me/other");
        String mark = signer.currentUrl(manual.id()).orElseThrow().substring(TOKEN_BASE.length());
        tokens.opened(manual.id());
        mvc.perform(get(mark)).andExpect(status().isOk());

        when(hermes.call(eq(CONNECTOR), eq("verify"), any())).thenReturn(CallResult.success(JSON.createObjectNode()));
        mvc.perform(post("/api/v1/connections/" + CONNECTOR).contentType(MediaType.APPLICATION_JSON)
            .content("{\"values\":{\"repo\":\"me/notes\",\"token\":\"demo_token_0123456789\"}}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.auth.method").value("manual"))
            .andExpect(jsonPath("$.secretPrefixes.token").value("demo"));
        assertThat(tokens.current(manual.id())).isEmpty();
        assertThat(secrets.openSecrets(manual.id(), owner.id()).orElseThrow().oauth()).as("붙여 넣으면 refresh token 이 남지 않는다").isNull();
        mvc.perform(get(mark)).andExpect(status().isNotFound());
        verify(oauth, never()).refresh(any(), any(), any(), any());
    }


    @Test
    @DisplayName("다시 연결 필요인 연결을 단추로 다시 연결하면 쓸 수 있게 되고 끊김 알림이 읽음이 된다")
    void reconnectClearsTheFlagAndTheNotification() throws Exception {
        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));
        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR).orElseThrow();
        when(oauth.refresh(eq(connection.vault()), eq(CONNECTOR), any(), eq(REFRESH_TOKEN))).thenReturn(Grant.failed(Outcome.GRANT_REVOKED));
        tokens.refresh(connection.id(), null);
        assertThat(notificationsOf(owner)).hasSize(1).allMatch(Notification::unread);
        mvc.perform(get("/api/v1/connections/" + CONNECTOR))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.auth.reconnectRequired").value(true));

        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));

        mvc.perform(get("/api/v1/connections/" + CONNECTOR))
            .andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.auth.reconnectRequired").value(false));
        assertThat(notificationsOf(owner)).hasSize(1).noneMatch(Notification::unread);
        assertThat(tokens.current(connection.id())).isPresent();
    }


    @Test
    @DisplayName("단추 연결의 확인은 본 자리 토큰으로 확인 도구를 부르고 해제하면 통로가 닫히며 끊김 알림이 읽음이 된다")
    void checkUsesCurrentTokenAndDisconnectClosesThePassage() throws Exception {
        mvc.perform(complete(started("{\"repo\":\"me/notes\"}"), CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));
        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR).orElseThrow();
        String mark = signer.currentUrl(connection.id()).orElseThrow().substring(TOKEN_BASE.length());
        when(oauth.refresh(eq(connection.vault()), eq(CONNECTOR), any(), eq(REFRESH_TOKEN))).thenReturn(new Grant(
            new Token(Outcome.OK, "access-token-after-check", clock.instant().plusSeconds(3600)), REFRESH_TOKEN, List.of()));

        mvc.perform(post("/api/v1/connections/" + CONNECTOR + "/check"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.auth.method").value("oauth"));
        // 연결할 때의 확인은 대기 표식, 다시 확인은 실행 밖 호출 표식 주소를 넣는다.
        ArgumentCaptor<String> checkedUrl = ArgumentCaptor.forClass(String.class);
        verify(hermes, times(2)).call(eq(CONNECTOR), eq("verify"), eq(Map.of("repo", "me/notes")), checkedUrl.capture());
        assertThat(checkedUrl.getAllValues().getLast()).startsWith(TOKEN_BASE + "/internal/connector-token/d" + connection.id() + ".");

        when(oauth.refresh(eq(connection.vault()), eq(CONNECTOR), any(), eq(REFRESH_TOKEN))).thenReturn(Grant.failed(Outcome.GRANT_REVOKED));
        tokens.refresh(connection.id(), null);
        assertThat(notificationsOf(owner)).hasSize(1).allMatch(Notification::unread);

        mvc.perform(delete("/api/v1/connections/" + CONNECTOR))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("DISCONNECTED"))
            .andExpect(jsonPath("$.auth.method").value("manual"));
        verify(oauth).revoke(eq(connection.vault()), eq(CONNECTOR), any(), isNull(), eq(REFRESH_TOKEN));
        assertThat(secrets.openSecrets(connection.id(), owner.id())).isEmpty();
        assertThat(tokens.current(connection.id())).isEmpty();
        assertThat(notificationsOf(owner)).hasSize(1).noneMatch(Notification::unread);
        mvc.perform(get(mark)).andExpect(status().isNotFound());
    }


    @Test
    @DisplayName("앱 값이 없으면 단추를 내지 않고 시작을 409 로 거절하며 틀린 입력은 시작하지 않는다")
    void startRequiresConfiguredAppAndValidInput() throws Exception {
        mvc.perform(start(CONNECTOR, REDIRECT, "{\"repo\":\"me/notes\",\"token\":\"demo_token_0123456789\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(start(CONNECTOR, REDIRECT, "{}")).andExpect(status().isBadRequest());
        mvc.perform(start(CONNECTOR, "javascript:alert(1)", "{\"repo\":\"me/notes\"}")).andExpect(status().isBadRequest());
        mvc.perform(start(CONNECTOR, "/connections/oauth/callback", "{\"repo\":\"me/notes\"}")).andExpect(status().isBadRequest());
        mvc.perform(start(PLAIN, REDIRECT, "{\"repo\":\"me/notes\"}")).andExpect(status().isNotFound());
        mvc.perform(start("demo-unknown", REDIRECT, "{}")).andExpect(status().isNotFound());

        apps.clear(CONNECTOR, admin.id());
        mvc.perform(get("/api/v1/connectors")).andExpect(jsonPath("$[0].oauth.ready").value(false));
        mvc.perform(start(CONNECTOR, REDIRECT, "{\"repo\":\"me/notes\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONNECTOR_OAUTH_NOT_CONFIGURED"));

        verify(oauth, never()).authorizeUrl(any());
        assertThat(connections.findByUserIdAndConnectorId(owner.id(), CONNECTOR)).isEmpty();

        // 로컬인지 원격인지 알려 주지 않는 옛 대시보드는 파일 없는 흐름을 몰라 시작하지 않는다.
        apps.save(LEGACY, "example-client", CLIENT_SECRET, "demo-app", admin.id());
        mvc.perform(start(LEGACY, REDIRECT, "{\"repo\":\"me/notes\"}"))
            .andExpect(jsonPath("$.code").value("CONNECTOR_UNAVAILABLE"));
        verify(oauth, never()).authorizeUrl(any());
    }


    @Test
    @DisplayName("칸 없는 원격 플러그인을 단추로 연결하면 방금 받은 토큰으로 마지막 목록을 받아 함께 저장하고, 직접 등록은 거절한다")
    void remoteConnectorStoresTheListReadWithTheNewToken(CapturedOutput output) throws Exception {
        remoteCatalog();
        when(relayProbe.snapshot(any(), eq(Map.of()), eq(ACCESS_TOKEN))).thenReturn(Optional.of("{\"v\":1}"));
        mvc.perform(post("/api/v1/connections/" + REMOTE).contentType(MediaType.APPLICATION_JSON).content("{\"values\":{}}"))
            .andExpect(status().isBadRequest());

        mvc.perform(start(REMOTE, REDIRECT, "{}")).andExpect(status().isOk());
        mvc.perform(complete(authorization().state(), CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));

        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), REMOTE).orElseThrow();
        assertThat(connection.status()).isEqualTo(ConnectionStatus.READY);
        assertThat(RelayTools.sameContent(connection.relayTools(), "{\"v\":1}")).isTrue();
        assertThat(output.getAll()).doesNotContain(ACCESS_TOKEN, REFRESH_TOKEN);
    }


    @Test
    @DisplayName("다시 연결하며 목록을 받는 사이 중계가 새 목록을 썼으면 두 목록에서 모두 열린 도구만 남긴다")
    void reconnectMergesTheListTheRelayWroteMeanwhile() throws Exception {
        remoteCatalog();
        String received = relayTools("verify", "write");
        when(relayProbe.snapshot(any(), any(), any())).thenReturn(Optional.of(received)).thenAnswer(call -> {
            jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE connector_id = ?", relayTools("verify"), REMOTE);
            return Optional.of(received);
        });
        for (int round = 0; round < 2; round++) {
            mvc.perform(start(REMOTE, REDIRECT, "{}")).andExpect(status().isOk());
            mvc.perform(complete(authorization().state(), CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));
        }

        String stored = connections.findByUserIdAndConnectorId(owner.id(), REMOTE).orElseThrow().relayTools();
        assertThat(JSON.readTree(stored).path("tools").path("tools").findValuesAsString("name")).containsExactly("verify");
    }


    private static String relayTools(String... names) {
        return "{\"v\":1,\"initialize\":{},\"tools\":{\"tools\":[" + Stream.of(names)
            .map(name -> "{\"name\":\"" + name + "\",\"annotations\":{\"readOnlyHint\":true}}").collect(Collectors.joining(",")) + "]}}";
    }


    @Test
    @DisplayName("원격 플러그인의 목록을 받지 못하면 연결을 저장하지 않고 받은 토큰을 취소한다")
    void remoteConnectorWithoutAListIsNotStored() throws Exception {
        remoteCatalog();
        when(relayProbe.snapshot(any(), any(), any())).thenReturn(Optional.empty());

        mvc.perform(start(REMOTE, REDIRECT, "{}")).andExpect(status().isOk());
        mvc.perform(complete(authorization().state(), CODE, null, null))
            .andExpect(jsonPath("$.outcome").value("VERIFY_FAILED"))
            .andExpect(jsonPath("$.reason").value("CONNECTOR_UNAVAILABLE"));

        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), REMOTE).orElseThrow();
        assertThat(connection.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        String nonce = exchangedNonce();
        verify(oauth).discard(eq(connection.vault()), eq(REMOTE), eq(nonce), any(), eq(ACCESS_TOKEN));
        assertThat(tokens.current(connection.id())).isEmpty();
    }


    @Test
    @DisplayName("확인 도구를 선언하지 않은 전용 Google 앱 플러그인은 토큰과 도구 목록을 받으면 연결되고, 다시 확인도 새 토큰으로 목록을 받아 끝난다")
    void remoteConnectorWithoutVerifyToolConnectsWithTheList(CapturedOutput output) throws Exception {
        remoteCatalog(null, "google-agent");
        when(relayProbe.snapshot(any(), eq(Map.of()), eq(ACCESS_TOKEN))).thenReturn(Optional.of(relayTools("write")));
        mvc.perform(start(REMOTE, REDIRECT, "{}")).andExpect(status().isOk());
        assertThat(authorization().clientId()).isEqualTo("example-client");
        mvc.perform(complete(authorization().state(), CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));

        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), REMOTE).orElseThrow();
        assertThat(connection.status()).isEqualTo(ConnectionStatus.READY);
        assertThat(connection.fields().auth()).isEqualTo(new ConnectionAuth("google-agent", false));
        assertThat(JSON.readTree(connection.relayTools()).path("tools").path("tools").findValuesAsString("name")).containsExactly("write");

        when(oauth.refresh(eq(connection.vault()), eq(REMOTE), any(), eq(REFRESH_TOKEN))).thenReturn(granted());
        mvc.perform(post("/api/v1/connections/" + REMOTE + "/check")).andExpect(jsonPath("$.status").value("READY"));
        verify(relayProbe, times(2)).snapshot(any(), eq(Map.of()), eq(ACCESS_TOKEN));
        verify(hermes, never()).call(any(), any(), any(), any());
        assertThat(output.getAll()).doesNotContain(ACCESS_TOKEN, REFRESH_TOKEN, CLIENT_SECRET);
    }


    @Test
    @DisplayName("확인 도구를 선언하지 않은 플러그인은 토큰을 받았어도 도구 목록을 받지 못하면 연결하지 않고 받은 토큰을 취소한다")
    void remoteConnectorWithoutVerifyToolNeedsTheList() throws Exception {
        remoteCatalog(null, "google-agent");
        when(relayProbe.snapshot(any(), any(), any())).thenReturn(Optional.empty());

        mvc.perform(start(REMOTE, REDIRECT, "{}")).andExpect(status().isOk());
        String answer = mvc.perform(complete(authorization().state(), CODE, null, null))
            .andExpect(jsonPath("$.outcome").value("VERIFY_FAILED"))
            .andExpect(jsonPath("$.reason").value("CONNECTOR_UNAVAILABLE"))
            .andReturn().getResponse().getContentAsString();

        assertThat(answer).doesNotContain(ACCESS_TOKEN, REFRESH_TOKEN, CLIENT_SECRET);
        ConnectorConnection connection = connections.findByUserIdAndConnectorId(owner.id(), REMOTE).orElseThrow();
        assertThat(connection.status()).isEqualTo(ConnectionStatus.DISCONNECTED);
        String nonce = exchangedNonce();
        verify(oauth).discard(eq(connection.vault()), eq(REMOTE), eq(nonce), any(), eq(ACCESS_TOKEN));
        assertThat(tokens.current(connection.id())).isEmpty();
    }


    /** 칸 없이 단추로만 연결하는 원격 플러그인 하나를 카탈로그로 낸다. */
    private void remoteCatalog() {
        remoteCatalog("verify", "google");
    }


    private void remoteCatalog(String verifyTool, String provider) {
        when(hermes.readCatalog()).thenReturn(List.of(new ConnectorManifest(
            REMOTE, "원격 파일", "", List.of(), verifyTool, "remote", 2,
            List.of(new ConnectorTool("verify", "READ", "none", null, null), new ConnectorTool("write", "WRITE", "none", null, null)), List.of(), ConnectorAppearance.NONE, false, false,
            null, null, null, null, null, null, null,
            new ConnectorOAuthDeclaration(provider, AppScope.SHARED, List.of(), "https://accounts.example.test/settings", null),
            List.of(), List.of(), null, null, false, ConnectorTransport.REMOTE, REMOTE_SERVER)));
        when(hermes.call(eq(REMOTE), eq("verify"), any(), any())).thenReturn(CallResult.success(JSON.createObjectNode()));
        apps.save(REMOTE, "example-client", CLIENT_SECRET, null, admin.id());
    }


    /** 흐름 하나를 시작하고 서비스로 보낸 상태 값을 돌려준다. */
    private String started(String values) throws Exception {
        mvc.perform(start(CONNECTOR, REDIRECT, values)).andExpect(status().isOk());
        return authorization().state();
    }


    private Grant granted() {
        return granted(true);
    }


    /** 교환 성공 답이다. {@code installed} 는 대시보드가 받은 토큰으로 본 GitHub App 설치 여부다. */
    private Grant granted(boolean installed) {
        return new Grant(
            new Token(Outcome.OK, ACCESS_TOKEN, clock.instant().plus(Duration.ofHours(8))), REFRESH_TOKEN, List.of("repo"), installed);
    }


    /** 같은 GitHub App 으로 단추 연결을 마친 다른 플러그인 연결이다. 그 뒤의 호출 기록은 지운다. */
    private ConnectorConnection siblingConnected() throws Exception {
        when(hermes.readCatalog()).thenReturn(List.of(
            manifest(CONNECTOR, true, ConnectorTransport.LOCAL), manifest(PLAIN, false, ConnectorTransport.LOCAL),
            manifest(LEGACY, true, null), manifest(SIBLING, true, ConnectorTransport.LOCAL)));
        when(hermes.call(eq(SIBLING), eq("verify"), any(), any())).thenReturn(CallResult.success(JSON.createObjectNode()));
        apps.save(SIBLING, "example-client", CLIENT_SECRET, "demo-app", admin.id());
        mvc.perform(start(SIBLING, REDIRECT, "{\"repo\":\"me/career\"}")).andExpect(status().isOk());
        mvc.perform(complete(authorization().state(), CODE, null, null)).andExpect(jsonPath("$.outcome").value("CONNECTED"));
        ConnectorConnection sibling = connections.findByUserIdAndConnectorId(owner.id(), SIBLING).orElseThrow();
        assertThat(sibling.status()).isEqualTo(ConnectionStatus.READY);
        Mockito.clearInvocations(oauth);
        return sibling;
    }


    /** 마지막 교환에 보낸 흐름의 nonce 다. Control Plane 이 만든다. */
    private String exchangedNonce() {
        ArgumentCaptor<Exchange> sent = ArgumentCaptor.forClass(Exchange.class);
        verify(oauth, atLeastOnce()).exchangeStateless(sent.capture());
        return sent.getAllValues().getLast().nonce();
    }


    private Authorization authorization() {
        ArgumentCaptor<Authorization> sent = ArgumentCaptor.forClass(Authorization.class);
        verify(oauth, atLeastOnce()).authorizeUrl(sent.capture());
        return sent.getAllValues().getLast();
    }


    private ConnectorConnection manualConnection() {
        ConnectorConnection connection = ConnectorConnection.pending(owner.id(), CONNECTOR, clock.instant());
        connection.connected(new ConnectionFields(Map.of("repo", "me/notes"), Map.of("token", "demo")), clock.instant());
        return connections.save(connection);
    }


    private List<Notification> notificationsOf(AppUser user) {
        return notifications.findByUserIdOrderByCreatedAtDescIdDesc(user.id(), PageRequest.ofSize(20));
    }


    private void signIn(AppUser user) {
        CurrentUser principal = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }


    private AppUser user(UserRole role, long group) {
        return users.save(AppUser.of("oauth-flow-" + UUID.randomUUID() + "@example.test", "검사 사용자", group, role));
    }


    private static MockHttpServletRequestBuilder start(
        String connector, String redirectUri, String values) {
        return post("/api/v1/connections/" + connector + "/oauth/start").contentType(MediaType.APPLICATION_JSON)
            .content("{\"redirectUri\":\"" + redirectUri + "\",\"values\":" + values + "}");
    }


    private static MockHttpServletRequestBuilder complete(
        String state, String code, String error, String setupAction) {
        JsonNode body = JSON.createObjectNode().put("state", state).put("code", code).put("error", error).put("setupAction", setupAction);
        return post("/api/v1/connections/oauth/complete").contentType(MediaType.APPLICATION_JSON).content(body.toString());
    }


    private static ConnectorManifest manifest(String id, boolean button, ConnectorTransport transport) {
        List<ConnectorField> fields = List.of(
            new ConnectorField("repo", "DEMO_REPO", "저장소", "", false, true, null, null),
            new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null));
        return new ConnectorManifest(
            id, "데모 노트", "", fields, "verify", "demo", 1, List.of(), List.of(),
            ConnectorAppearance.NONE, false, false, null, null, null, null, null, null, null,
            button ? new ConnectorOAuthDeclaration("github", AppScope.PLUGIN, List.of("token"), "https://accounts.example.test/settings", null) : null,
            List.of(), List.of(), null, null, false, transport);
    }
}
