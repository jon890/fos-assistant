package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentLifecycleService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserGatewayTokens;
import com.bifos.assistant.connector.connection.application.ConnectorBindingApplier;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorBrowserBindings;
import com.bifos.assistant.browser.application.GatewaySecretService;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.AdminConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionView;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionsView;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOperationFailure;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.dto.BrowserBindingReinstall;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.port.ConnectorInstallConflict;
import com.bifos.assistant.hermes.application.port.ConnectorProfileRejected;
import com.bifos.assistant.hermes.application.port.ConnectorSandboxUnavailable;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient.HermesSkill;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorAppearance;
import com.bifos.assistant.hermes.application.dto.ConnectorField;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 연결을 에이전트에 붙이고 떼는 권한과 잠금 순서, 관리자 반영 완료, 바인딩 단위의 해제를 본다(ADR-083).
 *
 * <p>테스트 클래스에 트랜잭션을 두지 않는다. 서비스의 트랜잭션과 사용자 행과 에이전트 행의 잠금이 실제로 돌아야 동시 요청의
 * 차례를 볼 수 있다. 대시보드의 커넥터, 스킬, 도구 목록 경로만 대역이다.
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@OverrideProperties({
    "assistant.browser.gateway-base-url=" + ConnectorBindingServiceTest.GATEWAY,
    "assistant.browser.gateway-secret=0123456789abcdef0123456789abcdef-binding"
})
class ConnectorBindingServiceTest {
    /** 브라우저 중계의 주소 앞부분이다. 중계를 켜야 사용자 브라우저를 쓰는 커넥터에 주소가 실린다. */
    static final String GATEWAY = "http://cp.example.test/internal/browser-gateway";

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String DEMO = "demo-notes";
    private static final String PLAIN = "demo-plain";
    private static final String SKILLED = "demo-skilled";
    private static final String BROWSER = "demo-browser";
    private static final String SINGLE = "demo-single";
    private static final String TOKEN = "demo_ok_0123456789";
    private static final Map<String, String> VALUES = Map.of("token", TOKEN);
    private static final ConnectorManifest DEMO_MANIFEST = new ConnectorManifest(
        DEMO,
        "검사용 메모",
        "",
        List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)),
        "list_scopes",
        "demo",
        2,
        List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool("write_note", "WRITE", "required", null, null)),
        List.of());
    /** 연결 하나를 에이전트 하나에만 붙이라고 선언한 커넥터다. 칸과 도구는 {@link #DEMO_MANIFEST} 와 같다. */
    private static final ConnectorManifest SINGLE_MANIFEST = new ConnectorManifest(
        SINGLE,
        "에이전트 하나에만 붙는 메모",
        "",
        DEMO_MANIFEST.fields(),
        "list_scopes",
        "single",
        2,
        DEMO_MANIFEST.tools(),
        List.of(),
        ConnectorAppearance.NONE,
        true,
        false,
        null);
    /** 입력 칸이 없는 일반 MCP 서버다. */
    private static final ConnectorManifest PLAIN_MANIFEST = new ConnectorManifest(PLAIN, "칸 없는 서버", "", List.of(), "ping", "plain", 1, List.of());
    /** 붙일 때 스킬을 하나 설치하는 커넥터다. */
    private static final ConnectorManifest SKILLED_MANIFEST = new ConnectorManifest(
        SKILLED,
        "지침 있는 서버",
        "",
        List.of(),
        "ping",
        "skilled",
        1,
        List.of(),
        List.of("demo-guide"));
    /** 사용자 브라우저를 쓰는 커넥터다(ADR-20261008 / browser-gateway-token). */
    private static final ConnectorManifest BROWSER_MANIFEST = new ConnectorManifest(
        BROWSER,
        "브라우저 메모",
        "",
        List.of(),
        "ping",
        "browser",
        1,
        List.of(),
        List.of(),
        ConnectorAppearance.NONE,
        false,
        true,
        "https://login.example.test/sign-in");
    /** 설정의 반영 예정 지연 기본값이다. gateway 의 MCP 설정 맞추기 60초 두 주기와 연결 시간이다. */
    private static final Duration APPLY_DELAY = Duration.ofSeconds(150);
    /** 이 시각 뒤의 설치는 모두 관리자가 본 뒤의 설치다. */
    private static final Instant LONG_AGO = Instant.parse("2020-01-01T00:00:00Z");

    @Autowired
    ConnectorSecretStore secretStore;

    @Autowired
    ConnectorBindingService service;

    @Autowired
    ConnectorBindingApplier applier;

    @Autowired
    ConnectorConnectionService connectionService;

    @Autowired
    AgentLifecycleService lifecycle;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    HermesSkillClient skills;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    BrowserGatewayTokens tokens;

    @Autowired
    ConnectorBrowserBindings browserBindings;

    @Autowired
    GatewaySecretService gatewaySecrets;


    @BeforeEach
    void setUp() {
        when(connector.readCatalog())
            .thenReturn(
                List.of(DEMO_MANIFEST, PLAIN_MANIFEST, SKILLED_MANIFEST, BROWSER_MANIFEST, SINGLE_MANIFEST));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(MAPPER.readTree("{\"ok\":true}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(true, false));
        when(connector.unbindConnector(anyString(), anyString(), anyString())).thenReturn(new InstallResult(false, false));
        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of("list_scopes")));
        when(skills.list(anyString())).thenReturn(List.of(new HermesSkill("hermes-help", "Hermes 기본", true)));
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web"));
    }


    @AfterEach
    void tearDown() {
        actions.deleteAll();
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("붙이면 바인딩 설치를 한 번 보내고 바인딩은 재시작 대기 PENDING 이며 skills 도구를 켜지 않는다")
    void bindInstallsOnceAndLeavesRestartPending() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        ConnectorConnection connection = connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);

        AgentConnectionView bound = service.bind(owner, agent.code(), DEMO);

        verify(connector, times(1))
            .bindConnector(agent.hermesProfile(), DEMO, connection.vault(), agent.sandboxOwner(), null);
        assertThat(bound.bound()).isTrue();
        assertThat(bound.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(bound.restartRequired()).isTrue();
        assertThat(bound.toolCount()).isEqualTo(2);
        ConnectorBinding stored = onlyBinding();
        assertThat(stored.mcpServer()).isEqualTo("demo");
        assertThat(stored.restartRequiredSince()).isNotNull();
        verify(toolsets, never()).writeApiServer(anyString(), anyList(), anyString());
        verify(skills, never()).publish(anyString(), anyList(), any(), anyString());

        assertThat(service.bind(owner, agent.code(), DEMO).status())
            .as("다시 붙이기")
            .isEqualTo(BindingStatus.PENDING);
        verify(connector, times(1))
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
    }


    @Test
    @DisplayName("붙이기 설치가 reload_pending 이면 재시작 대기가 아니고 반영 예정 시각이 지금 더하기 지연이다")
    void bindWithReloadPendingSchedulesApplyInsteadOfRestart() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));

        Instant before = Instant.now();
        AgentConnectionView bound = service.bind(owner, agent.code(), DEMO);
        Instant after = Instant.now();

        assertThat(bound.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(bound.restartRequired()).isFalse();
        ConnectorBinding stored = onlyBinding();
        assertThat(stored.restartRequired()).isFalse();
        assertThat(stored.restartRequiredSince()).isNull();
        assertThat(stored.applyDueAt())
            .isBetween(
                before.plus(APPLY_DELAY).minusMillis(1),
                after.plus(APPLY_DELAY).plusMillis(1));
        verify(connector, never()).probe(anyString(), anyString());
    }


    @Test
    @DisplayName("반영 예정 시각 전의 연결 확인은 설치를 다시 보내지 않고 바인딩을 PENDING 으로 둔다")
    void checkBeforeApplyDueDoesNotReinstall() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        service.bind(owner, agent.code(), DEMO);
        Instant due = onlyBinding().applyDueAt();
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class), nullable(String.class)))
            .thenReturn(CallResult.success(MAPPER.readTree("{\"ok\":true}")));
        clearInvocations(connector);

        connectionService.check(owner, DEMO);

        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        verify(connector, never()).probe(anyString(), anyString());
        ConnectorBinding stored = onlyBinding();
        assertThat(stored.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(stored.applyDueAt()).isEqualTo(due);
    }


    @Test
    @DisplayName("반영 예정 시각이 지나면 applyDue 가 설치를 다시 보내 probe 로 확인하고 READY 로 두며 예정을 비운다")
    void applyDueMakesBindingReadyAfterDue() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        service.bind(owner, agent.code(), DEMO);
        assertThat(applier.applyDue()).as("예정 시각 전").isZero();
        jdbc.update("UPDATE agent_connector_binding SET apply_due_at = ?", Timestamp.from(LONG_AGO));
        // gateway 가 이미 연결했으므로 다시 보낸 설치는 바뀐 것이 없다.
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        clearInvocations(connector);

        assertThat(applier.applyDue()).isEqualTo(1);

        InOrder order = inOrder(connector);
        order.verify(connector).bindConnector(anyString(), eq(DEMO), anyString(), anyString(), nullable(String.class));
        order.verify(connector).readConnector(agent.hermesProfile(), DEMO);
        order.verify(connector).probe(agent.hermesProfile(), "demo");
        ConnectorBinding stored = onlyBinding();
        assertThat(stored.status()).isEqualTo(BindingStatus.READY);
        assertThat(stored.applyDueAt()).isNull();
        assertThat(applier.applyDue()).as("다시 부르기").isZero();
    }


    @Test
    @DisplayName("예약 확인의 probe 가 실패하면 PENDING 이고 예정이 비어 다음 applyDue 가 다시 집지 않는다")
    void applyDueTriesOnceWhenProbeFails() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        service.bind(owner, agent.code(), DEMO);
        jdbc.update("UPDATE agent_connector_binding SET apply_due_at = ?", Timestamp.from(LONG_AGO));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(false, List.of()));

        assertThat(applier.applyDue()).isEqualTo(1);

        ConnectorBinding stored = onlyBinding();
        assertThat(stored.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(stored.applyDueAt()).isNull();
        clearInvocations(connector);
        assertThat(applier.applyDue()).as("다시 부르기").isZero();
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
    }


    @Test
    @DisplayName("예약 확인에서 다시 보낸 설치가 또 reload_pending 이면 probe 없이 새 예정 시각을 적고 PENDING 이다")
    void applyDueReschedulesWhenReinstallIsPendingAgain() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        service.bind(owner, agent.code(), DEMO);
        jdbc.update("UPDATE agent_connector_binding SET apply_due_at = ?", Timestamp.from(LONG_AGO));
        clearInvocations(connector);

        Instant before = Instant.now();
        assertThat(applier.applyDue()).isEqualTo(1);

        verify(connector, never()).probe(anyString(), anyString());
        ConnectorBinding stored = onlyBinding();
        assertThat(stored.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(stored.restartRequired()).isFalse();
        assertThat(stored.applyDueAt())
            .isAfterOrEqualTo(before.plus(APPLY_DELAY).minusMillis(1));
    }


    @Test
    @DisplayName("재시작 대기 바인딩은 반영 예정 시각이 지났어도 applyDue 가 집지 않는다")
    void applyDueSkipsBindingWaitingForRestart() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        jdbc.update("UPDATE agent_connector_binding SET apply_due_at = ?", Timestamp.from(LONG_AGO));
        clearInvocations(connector);

        assertThat(applier.applyDue()).isZero();

        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        ConnectorBinding stored = onlyBinding();
        assertThat(stored.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(stored.restartRequired()).isTrue();
    }


    @Test
    @DisplayName("에이전트가 지워진 바인딩은 예정이 비워지고 다시 집히지 않는다")
    void applyDueClearsScheduleOfDeletedAgentsBinding() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        service.bind(owner, agent.code(), DEMO);
        jdbc.update("UPDATE agent_connector_binding SET apply_due_at = ?", Timestamp.from(LONG_AGO));
        jdbc.update("UPDATE agent SET deleted_at = ? WHERE id = ?", Timestamp.from(Instant.now()), agent.id());
        clearInvocations(connector);

        assertThat(applier.applyDue()).as("지워진 에이전트는 대상이 아니다").isZero();

        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        verify(connector, never()).probe(anyString(), anyString());
        ConnectorBinding stored = onlyBinding();
        assertThat(stored.applyDueAt()).as("비운 예정").isNull();
        assertThat(stored.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(bindings.findApplyDue(Instant.now())).as("다시 집을 대상").isEmpty();
    }


    @Test
    @DisplayName("예약 확인에서 카탈로그를 읽지 못하면 PENDING 이고 예정이 비워진 채 남아 다시 집히지 않는다")
    void applyDueClearsScheduleWhenCatalogFails() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        service.bind(owner, agent.code(), DEMO);
        jdbc.update("UPDATE agent_connector_binding SET apply_due_at = ?", Timestamp.from(LONG_AGO));
        when(connector.readCatalog()).thenThrow(new IllegalStateException("catalog down"));
        clearInvocations(connector);

        assertThat(applier.applyDue()).isZero();

        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        ConnectorBinding stored = onlyBinding();
        assertThat(stored.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(stored.applyDueAt()).as("커밋된 비운 예정").isNull();
        assertThat(bindings.findApplyDue(Instant.now())).as("다시 집을 대상").isEmpty();
    }


    @Test
    @DisplayName("붙이기와 다시 설치는 그 에이전트 주인의 sandboxOwner 를 보내고, 다른 사용자의 에이전트에 붙이면 그 사용자의 값이다")
    void bindAndReinstallSendTheAgentOwnersSandboxOwner() {
        CurrentUser first = user(UserRole.MEMBER, 1L);
        CurrentUser second = user(UserRole.MEMBER, 2L);
        CurrentUser admin = user(UserRole.ADMIN, 2L);
        ConnectorConnection firstConnection = connect(first, DEMO, VALUES);
        ConnectorConnection secondConnection = connect(second, DEMO, VALUES);
        Agent firstAgent = agent(first, AgentVisibility.PRIVATE);
        Agent secondAgent = agent(second, AgentVisibility.PRIVATE);
        String firstOwner = "u" + first.id();
        String secondOwner = "u" + second.id();

        service.bind(first, firstAgent.code(), DEMO);
        service.bind(second, secondAgent.code(), DEMO);

        verify(connector).bindConnector(firstAgent.hermesProfile(), DEMO, firstConnection.vault(), firstOwner, null);
        verify(connector).bindConnector(secondAgent.hermesProfile(), DEMO, secondConnection.vault(), secondOwner, null);

        // 관리자 반영 완료가 설치를 다시 보낼 때도 그 에이전트 주인의 값이다. 반영 완료를 하는 관리자는 주인과 다른 사용자다.
        // user() 의 둘째 인자는 그룹이라, 관리자는 그 에이전트와 같은 그룹 2 에 두고 사용자 id 만 주인과 다르다.
        assertThat(admin.id()).isNotEqualTo(second.id());
        String adminOwner = "u" + admin.id();
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        Instant shown = shownTo(admin);
        clearInvocations(connector);
        service.confirmApplied(admin, secondAgent.code(), DEMO, shown);

        verify(connector).bindConnector(secondAgent.hermesProfile(), DEMO, secondConnection.vault(), secondOwner, null);
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), eq(firstOwner), nullable(String.class));
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), eq(adminOwner), nullable(String.class));
    }


    @Test
    @DisplayName("남의 비공개 에이전트는 AGENT_NOT_FOUND, 읽을 수 있는 남의 에이전트와 관리자는 FORBIDDEN 이다")
    void onlyOwnerManagesConnectionsOfAgent() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser other = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(other, DEMO, VALUES);
        connect(admin, DEMO, VALUES);
        Agent privateAgent = agent(owner, AgentVisibility.PRIVATE);
        Agent groupAgent = agent(owner, AgentVisibility.GROUP);

        assertCode(() -> service.bind(other, privateAgent.code(), DEMO), ErrorCode.AGENT_NOT_FOUND);
        assertCode(() -> service.unbind(other, privateAgent.code(), DEMO), ErrorCode.AGENT_NOT_FOUND);
        assertCode(() -> service.listForAgent(other, privateAgent.code()), ErrorCode.AGENT_NOT_FOUND);
        assertCode(() -> service.bind(other, groupAgent.code(), DEMO), ErrorCode.FORBIDDEN);
        assertCode(() -> service.unbind(other, groupAgent.code(), DEMO), ErrorCode.FORBIDDEN);
        assertCode(() -> service.listForAgent(other, groupAgent.code()), ErrorCode.FORBIDDEN);
        assertCode(() -> service.bind(admin, privateAgent.code(), DEMO), ErrorCode.FORBIDDEN);
        assertCode(() -> service.unbind(admin, privateAgent.code(), DEMO), ErrorCode.FORBIDDEN);
        assertCode(() -> service.listForAgent(admin, privateAgent.code()), ErrorCode.FORBIDDEN);
        assertCode(() -> service.bind(owner, "no-such-agent", DEMO), ErrorCode.AGENT_NOT_FOUND);
        assertThat(bindings.count()).isZero();
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
    }


    @Test
    @DisplayName("그룹 공개 에이전트, 옛 커넥터 에이전트, 연결되지 않은 연결은 각자의 오류 코드로 붙지 않는다")
    void refusesGroupAgentAndUnconnectedConnection() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent groupAgent = agent(owner, AgentVisibility.GROUP);
        Agent ordinary = agent(owner, AgentVisibility.PRIVATE);

        assertCode(() -> service.bind(owner, groupAgent.code(), DEMO), ErrorCode.AGENT_CONNECTIONS_REQUIRE_PRIVATE);
        assertCode(() -> service.bind(owner, ordinary.code(), PLAIN), ErrorCode.CONNECTOR_NOT_CONNECTED);
        connectionService.disconnect(owner, DEMO);
        assertCode(() -> service.bind(owner, ordinary.code(), DEMO), ErrorCode.CONNECTOR_NOT_CONNECTED);
        assertThat(bindings.count()).isZero();
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
    }


    @Test
    @DisplayName("보관 파일이 없는 옛 연결은 READY 여도 다른 에이전트에 붙지 않는다")
    void refusesConnectionWithoutVault() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        ConnectorConnection legacyConnection = ConnectorConnection.pending(owner.id(), DEMO, Instant.now());
        legacyConnection.ready(Instant.now());
        connections.save(legacyConnection);
        Agent ordinary = agent(owner, AgentVisibility.PRIVATE);

        assertCode(() -> service.bind(owner, ordinary.code(), DEMO), ErrorCode.CONNECTOR_NOT_CONNECTED);
    }


    /**
     * 공개 범위 변경이 에이전트 행 잠금을 쥔 동안 붙이기는 기다리고, 그 변경이 커밋한 그룹 공개를 보고 거절된다.
     *
     * <p>공개 범위 변경이 그룹에 공개해도 되는지 도구 목록을 읽는 자리에서 멈춘다. 그때 그 변경은 이미 에이전트 행을 잠갔다.
     */
    @Test
    @DisplayName("공개 범위 변경이 에이전트 행을 잠근 동안 붙이기는 기다렸다가 커밋된 그룹 공개를 보고 거절된다")
    void bindWaitsForVisibilityChangeAndSeesCommittedGroup() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(toolsets.readEnabled(anyString(), anyString())).thenAnswer(invocation -> {
            locked.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return List.of("web");
        });
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Agent> changing = pool.submit(() -> lifecycle.changeVisibility(owner, agent.code(), AgentVisibility.GROUP));
            assertThat(locked.await(10, TimeUnit.SECONDS))
                .as("공개 범위 변경이 잠금을 쥐었다")
                .isTrue();
            Future<AgentConnectionView> binding = pool.submit(() -> service.bind(owner, agent.code(), DEMO));
            Thread.sleep(300);
            assertThat(binding.isDone()).as("붙이기가 에이전트 행 잠금을 기다린다").isFalse();

            release.countDown();

            assertThat(changing.get(10, TimeUnit.SECONDS).visibility()).isEqualTo(AgentVisibility.GROUP);
            assertThatThrownBy(() -> binding.get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOfSatisfying(
                    ApiException.class,
                    ex -> assertThat(ex.code()).isEqualTo(ErrorCode.AGENT_CONNECTIONS_REQUIRE_PRIVATE));
            assertThat(bindings.count()).isZero();
            verify(connector, never())
                .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }


    @Test
    @DisplayName("대시보드의 409 와 401 은 새 오류 코드이고 바인딩 행이 남지 않는다")
    void dashboardConflictAndProfileRefusalLeaveNoRow() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);

        doThrow(new ConnectorInstallConflict())
            .when(connector)
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        assertCode(() -> service.bind(owner, agent.code(), DEMO), ErrorCode.CONNECTOR_BIND_CONFLICT);
        assertThat(bindings.count()).isZero();

        doThrow(new ConnectorProfileRejected())
            .when(connector)
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        assertCode(() -> service.bind(owner, agent.code(), DEMO), ErrorCode.CONNECTOR_PROFILE_NOT_READY);
        assertThat(bindings.count()).isZero();
    }


    @Test
    @DisplayName("대시보드가 409 sandbox_unavailable 로 거절하면 AGENT_SANDBOX_UNAVAILABLE 이고 바인딩 행이 남지 않는다")
    void dashboardSandboxRefusalLeavesNoRow() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        doThrow(new ConnectorSandboxUnavailable())
            .when(connector)
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));

        assertCode(() -> service.bind(owner, agent.code(), DEMO), ErrorCode.AGENT_SANDBOX_UNAVAILABLE);

        assertThat(bindings.count()).isZero();
    }


    @Test
    @DisplayName("single_binding 커넥터의 연결은 다른 에이전트에 붙어 있으면 거절하고, 같은 에이전트에 다시 붙이면 지금 상태다")
    void singleBindingRefusesSecondAgentButNotTheSameAgent() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        ConnectorConnection connection = connect(owner, SINGLE, VALUES);
        Agent first = agent(owner, AgentVisibility.PRIVATE);
        Agent second = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, first.code(), SINGLE);

        assertCode(() -> service.bind(owner, second.code(), SINGLE), ErrorCode.CONNECTOR_SINGLE_BINDING);

        verify(connector, times(1))
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        assertThat(onlyBinding().id())
            .isEqualTo(bindings.findByAgentIdAndConnectionId(first.id(), connection.id())
                .orElseThrow()
                .id());
        AgentConnectionView again = service.bind(owner, first.code(), SINGLE);
        assertThat(again.bound()).isTrue();
        assertThat(again.status()).isEqualTo(BindingStatus.PENDING);
        verify(connector, times(1))
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        assertThat(bindings.findByConnectionId(connection.id())).hasSize(1);
    }


    @Test
    @DisplayName("single_binding 커넥터의 연결을 첫째 에이전트에서 떼면 둘째 에이전트에 붙는다")
    void singleBindingAllowsSecondAgentAfterUnbind() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        ConnectorConnection connection = connect(owner, SINGLE, VALUES);
        Agent first = agent(owner, AgentVisibility.PRIVATE);
        Agent second = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, first.code(), SINGLE);

        service.unbind(owner, first.code(), SINGLE);
        AgentConnectionView bound = service.bind(owner, second.code(), SINGLE);

        assertThat(bound.bound()).isTrue();
        assertThat(onlyBinding().id())
            .isEqualTo(bindings.findByAgentIdAndConnectionId(second.id(), connection.id())
                .orElseThrow()
                .id());
        verify(connector)
            .bindConnector(second.hermesProfile(), SINGLE, connection.vault(), second.sandboxOwner(), null);
    }


    @Test
    @DisplayName("single_binding 을 선언하지 않은 커넥터의 연결은 두 에이전트에 붙는다")
    void connectorWithoutSingleBindingAttachesToTwoAgents() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        ConnectorConnection connection = connect(owner, DEMO, VALUES);
        Agent first = agent(owner, AgentVisibility.PRIVATE);
        Agent second = agent(owner, AgentVisibility.PRIVATE);

        service.bind(owner, first.code(), DEMO);
        service.bind(owner, second.code(), DEMO);

        assertThat(bindings.findByConnectionId(connection.id())).hasSize(2);
        assertThat(bindings.findByAgentIdAndConnectionId(first.id(), connection.id()))
            .isPresent();
        assertThat(bindings.findByAgentIdAndConnectionId(second.id(), connection.id()))
            .isPresent();
    }


    @Test
    @DisplayName("그 밖의 붙이기 실패는 바인딩을 PENDING 으로 남기고 연결 실패로 끝난다")
    void otherBindFailureLeavesPendingRow() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        doThrow(new IllegalStateException())
            .when(connector)
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));

        assertThatThrownBy(() -> service.bind(owner, agent.code(), DEMO)).isInstanceOf(ConnectorOperationFailure.class);

        ConnectorBinding stored = onlyBinding();
        assertThat(stored.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(stored.desiredEnabled()).isFalse();
    }


    @Test
    @DisplayName("커넥터의 스킬 이름이 그 profile 의 스킬과 겹치면 SKILL_NAME_TAKEN 이고 설치하지 않는다")
    void refusesWhenConnectorSkillNameIsTaken() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, SKILLED, Map.of());
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(skills.list(agent.hermesProfile())).thenReturn(List.of(new HermesSkill("demo-guide", "올린 스킬", true)));

        assertCode(() -> service.bind(owner, agent.code(), SKILLED), ErrorCode.SKILL_NAME_TAKEN);

        assertThat(bindings.count()).isZero();
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));

        when(skills.list(agent.hermesProfile())).thenReturn(List.of());
        assertThat(service.bind(owner, agent.code(), SKILLED).skills()).containsExactly("demo-guide");
    }


    @Test
    @DisplayName("칸이 없는 커넥터는 빈 값으로 연결되고 그 보관 파일로 붙는다")
    void connectorWithoutFieldsConnectsWithEmptyValuesAndBinds() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);

        ConnectorConnection connection = connect(owner, PLAIN, Map.of());

        verify(connector).call(PLAIN, "ping", Map.of(), null);
        assertThat(secretStore.open(connection)).contains(Map.of());
        assertThat(connection.status()).isEqualTo(ConnectionStatus.READY);
        assertThat(service.bind(owner, agent.code(), PLAIN).bound()).isTrue();
        verify(connector).bindConnector(agent.hermesProfile(), PLAIN, connection.vault(), agent.sandboxOwner(), null);
    }


    @Test
    @DisplayName("브라우저 플러그인 바인딩 전체 다시 설치는 READY 와 재시작 대기 바인딩을 모두 새 비밀의 표식으로 다시 보내고 다른 플러그인은 건드리지 않는다")
    void reinstallsEveryBrowserBindingOnly() {
        CurrentUser first = user(UserRole.MEMBER, 1L);
        CurrentUser second = user(UserRole.MEMBER, 1L);
        Agent firstAgent = agent(first, AgentVisibility.PRIVATE);
        Agent secondAgent = agent(second, AgentVisibility.PRIVATE);
        connect(first, BROWSER, Map.of());
        connect(second, BROWSER, Map.of());
        connect(first, PLAIN, Map.of());
        service.bind(first, firstAgent.code(), BROWSER);
        // 두 번째 바인딩은 재시작 없이 반영되는 설치로 붙여 READY 로 만든다.
        when(connector.bindConnector(eq(secondAgent.hermesProfile()), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        service.bind(second, secondAgent.code(), BROWSER);
        service.bind(first, firstAgent.code(), PLAIN);
        List<ConnectorBinding> browserRows = bindings.findAllById(bindings.findIdsByConnectorIdIn(Set.of(BROWSER)));
        assertThat(browserRows).extracting(ConnectorBinding::restartRequired).containsExactlyInAnyOrder(true, false);
        assertThat(browserBindings.count()).hasValue(2);
        String oldAddress = tokens.bindingAddress(browserRows.get(0).id()).orElseThrow();
        gatewaySecrets.regenerate(1L);
        String newAddress = tokens.bindingAddress(browserRows.get(0).id()).orElseThrow();
        assertThat(newAddress).isNotEqualTo(oldAddress);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(true, false));
        clearInvocations(connector);

        BrowserBindingReinstall result = browserBindings.reinstallAll();

        assertThat(result).isEqualTo(new BrowserBindingReinstall(2, 2, 0, false));
        verify(connector, times(2)).bindConnector(anyString(), eq(BROWSER), anyString(), anyString(), anyString());
        verify(connector).bindConnector(anyString(), eq(BROWSER), anyString(), anyString(), eq(newAddress));
        verify(connector, never()).bindConnector(anyString(), eq(PLAIN), anyString(), anyString(), nullable(String.class));
        assertThat(bindings.findAllById(bindings.findIdsByConnectorIdIn(Set.of(BROWSER)))).hasSize(2)
            .allSatisfy(binding -> assertThat(binding.restartRequired()).isTrue());
    }


    @Test
    @DisplayName("한 바인딩의 다시 설치가 실패해도 다음 바인딩으로 가고 실패 수에 센다")
    void reinstallContinuesAfterOneFailure() {
        CurrentUser first = user(UserRole.MEMBER, 1L);
        CurrentUser second = user(UserRole.MEMBER, 1L);
        Agent firstAgent = agent(first, AgentVisibility.PRIVATE);
        Agent secondAgent = agent(second, AgentVisibility.PRIVATE);
        connect(first, BROWSER, Map.of());
        connect(second, BROWSER, Map.of());
        service.bind(first, firstAgent.code(), BROWSER);
        service.bind(second, secondAgent.code(), BROWSER);
        when(connector.bindConnector(eq(firstAgent.hermesProfile()), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenThrow(new IllegalStateException("dashboard down"));

        BrowserBindingReinstall result = browserBindings.reinstallAll();

        assertThat(result.total()).isEqualTo(2);
        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.restartPending()).isEqualTo(1);
    }


    @Test
    @DisplayName("플러그인 목록을 읽지 못하면 다시 설치는 예외 없이 그렇다고 돌려주고 수는 비어 있다")
    void reinstallReportsUnavailableCatalog() {
        when(connector.readCatalog()).thenThrow(new IllegalStateException("catalog down"));

        assertThat(browserBindings.reinstallAll()).isEqualTo(new BrowserBindingReinstall(0, 0, 0, true));
        assertThat(browserBindings.count()).isEmpty();
    }


    @Test
    @DisplayName("사용자 브라우저를 쓰는 커넥터는 연결 등록에 호출 표식 주소를, 붙이기에 그 바인딩의 표식 주소를 싣는다")
    void browserConnectorCarriesCallAddressOnRegisterAndBindingAddressOnBind() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);

        ConnectorConnection connection = connect(owner, BROWSER, Map.of());
        service.bind(owner, agent.code(), BROWSER);

        verify(connector)
            .call(
                eq(BROWSER),
                eq("ping"),
                eq(Map.of()),
                argThat(address -> address != null && address.startsWith(GATEWAY + "/u" + owner.id() + ".")));
        ConnectorBinding binding = onlyBinding();
        String expected = tokens.bindingAddress(binding.id()).orElseThrow();
        assertThat(expected).startsWith(GATEWAY + "/b" + binding.id() + ".");
        verify(connector)
            .bindConnector(agent.hermesProfile(), BROWSER, connection.vault(), agent.sandboxOwner(), expected);
    }


    @Test
    @DisplayName("연결 확인은 확인 도구에 호출 표식 주소를 싣고, 다시 보내는 설치에 붙이기 때와 같은 바인딩 주소를 싣는다")
    void connectionCheckResendsTheSameBindingAddress() {
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class), nullable(String.class)))
            .thenReturn(CallResult.success(MAPPER.readTree("{\"ok\":true}")));
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        ConnectorConnection connection = connect(owner, BROWSER, Map.of());
        service.bind(owner, agent.code(), BROWSER);
        String expected = tokens.bindingAddress(onlyBinding().id()).orElseThrow();

        connectionService.check(owner, BROWSER);

        verify(connector)
            .call(
                eq(BROWSER),
                eq("ping"),
                anyMap(),
                argThat(address -> address != null && address.startsWith(GATEWAY + "/u" + owner.id() + ".")),
                isNull());
        verify(connector, times(2))
            .bindConnector(agent.hermesProfile(), BROWSER, connection.vault(), agent.sandboxOwner(), expected);
        verify(connector, never())
            .bindConnector(
                anyString(),
                eq(BROWSER),
                anyString(),
                anyString(),
                argThat(address -> address == null || !address.equals(expected)));
    }


    @Test
    @DisplayName("에이전트의 연결 목록은 해제하지 않은 내 연결마다 붙었는지를 주고 붙일 수 없는 까닭을 함께 준다")
    void listsConnectionsOfAgentWithBlockedReason() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        connect(owner, PLAIN, Map.of());
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), PLAIN);
        Agent groupAgent = agent(owner, AgentVisibility.GROUP);

        AgentConnectionsView listed = service.listForAgent(owner, agent.code());

        assertThat(listed.blockedReason()).isNull();
        assertThat(listed.connections())
            .extracting(AgentConnectionView::connectorId, AgentConnectionView::title, AgentConnectionView::bound)
            .containsExactly(tuple(DEMO, "검사용 메모", false), tuple(PLAIN, "칸 없는 서버", true));
        assertThat(service.listForAgent(owner, groupAgent.code()).blockedReason())
            .isEqualTo(AgentConnectionsView.AGENT_NOT_PRIVATE);
    }


    @Test
    @DisplayName("떼면 unbindConnector 를 부르고 행을 지우며 그 에이전트가 판정한 승인 줄만 끝낸다")
    void unbindRemovesRowAndRejectsOnlyThatAgentsPendingActions() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        Agent other = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        service.bind(owner, other.code(), DEMO);
        UUID mine = action(owner, agent, "PENDING");
        UUID theirs = action(owner, other, "PENDING");

        service.unbind(owner, agent.code(), DEMO);

        verify(connector).unbindConnector(agent.hermesProfile(), DEMO, agent.sandboxOwner());
        assertThat(jdbc.queryForList("SELECT agent_id FROM agent_connector_binding", Long.class))
            .containsExactly(other.id());
        assertThat(actionStatus(mine)).isEqualTo(tuple("REJECTED", "connection_changed"));
        assertThat(actionStatus(theirs)).isEqualTo(tuple("PENDING", null));

        service.unbind(owner, agent.code(), DEMO);
        verify(connector, times(1)).unbindConnector(anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("그 에이전트의 승인 실행이 돌고 있으면 CONNECTOR_ACTION_EXECUTING 이고 떼지 않는다")
    void unbindRefusesWhileExecuting() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        action(owner, agent, "EXECUTING");

        assertCode(() -> service.unbind(owner, agent.code(), DEMO), ErrorCode.CONNECTOR_ACTION_EXECUTING);

        assertThat(bindings.count()).isEqualTo(1);
        verify(connector, never()).unbindConnector(anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("관리자 반영 완료는 본 시각이 같으면 설치를 다시 보내 확인하고 READY 로 바꾼다")
    void confirmAppliedMakesBindingReady() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        Instant shown = shownTo(admin);
        // 재시작한 뒤에는 설치를 다시 보내도 바뀐 것이 없다.
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));

        AgentConnectionView confirmed = service.confirmApplied(admin, agent.code(), DEMO, shown);

        assertThat(confirmed.status()).isEqualTo(BindingStatus.READY);
        assertThat(confirmed.restartRequired()).isFalse();
        InOrder order = inOrder(connector);
        order.verify(connector).bindConnector(anyString(), eq(DEMO), anyString(), anyString(), nullable(String.class));
        order.verify(connector).readConnector(agent.hermesProfile(), DEMO);
        order.verify(connector).probe(agent.hermesProfile(), "demo");
        assertThat(onlyBinding().status()).isEqualTo(BindingStatus.READY);
    }


    @Test
    @DisplayName("관리자 목록을 읽은 뒤 다시 설치된 바인딩의 반영 완료는 CONNECTOR_RESTART_AGAIN 이고 대기가 풀리지 않는다")
    void confirmAppliedRefusesBindingReinstalledAfterAdminLooked() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        jdbc.update("UPDATE agent_connector_binding SET restart_required_since = ?", Timestamp.from(LONG_AGO));
        Instant shown = shownTo(admin);
        assertThat(shown).isEqualTo(LONG_AGO);
        // 관리자가 재시작하는 사이 사용자가 값을 바꿔 그 profile 에 설치가 다시 들어갔다.
        connectionService.register(owner, DEMO, Map.of("token", "demo_zz_0123456789"));

        assertCode(() -> service.confirmApplied(admin, agent.code(), DEMO, shown), ErrorCode.CONNECTOR_RESTART_AGAIN);

        ConnectorBinding stored = onlyBinding();
        assertThat(stored.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(stored.restartRequired()).isTrue();
        assertThat(stored.restartRequiredSince()).isAfter(LONG_AGO);
        assertCode(() -> service.confirmApplied(admin, agent.code(), DEMO, null), ErrorCode.CONNECTOR_RESTART_AGAIN);
    }


    @Test
    @DisplayName("재시작 대기 시각이 없고 관리자도 보지 못했으면 같은 값으로 보고 반영 완료를 받는다")
    void confirmAppliedTreatsTwoMissingInstantsAsSame() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        service.bind(owner, agent.code(), DEMO);
        assertThat(shownTo(admin)).isNull();

        assertThat(service.confirmApplied(admin, agent.code(), DEMO, null).status())
            .isEqualTo(BindingStatus.READY);
    }


    @Test
    @DisplayName("반영 예정 시각 전의 관리자 반영 완료는 설치를 다시 보내지 않고 READY 로 두지 않으며 CONNECTOR_APPLY_SCHEDULED 로 끝난다")
    void confirmAppliedBeforeApplyDueStaysPending() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        service.bind(owner, agent.code(), DEMO);
        Instant due = onlyBinding().applyDueAt();
        Instant shown = shownTo(admin);
        clearInvocations(connector);

        assertCode(() -> service.confirmApplied(admin, agent.code(), DEMO, shown), ErrorCode.CONNECTOR_APPLY_SCHEDULED);

        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class));
        verify(connector, never()).probe(anyString(), anyString());
        ConnectorBinding stored = onlyBinding();
        assertThat(stored.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(stored.applyDueAt()).isEqualTo(due);
    }


    @Test
    @DisplayName("반영 예정이 남은 바인딩이 값 교체로 재시작 대기가 되면 예정이 비워져 관리자 반영 완료가 READY 로 둔다")
    void restartAfterScheduledApplyClearsDueSoConfirmSucceeds() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        service.bind(owner, agent.code(), DEMO);
        assertThat(onlyBinding().applyDueAt()).isNotNull();
        // 값을 다시 등록하면 붙은 바인딩에 설치를 다시 보내고, 이미 있던 서버의 값이 바뀌어 재시작이 필요하다.
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(true, false, false));
        connect(owner, DEMO, VALUES);
        ConnectorBinding waiting = onlyBinding();
        assertThat(waiting.restartRequired()).isTrue();
        assertThat(waiting.applyDueAt()).isNull();
        Instant shown = shownTo(admin);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));

        AgentConnectionView confirmed = service.confirmApplied(admin, agent.code(), DEMO, shown);

        assertThat(confirmed.status()).isEqualTo(BindingStatus.READY);
    }


    @Test
    @DisplayName("반영 완료에서 다시 보낸 설치가 바뀐 것이 있다고 답하면 READY 가 아니고 CONNECTOR_RESTART_AGAIN 으로 끝난다")
    void confirmAppliedStaysPendingWhenReinstallNeedsRestartAgain() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        Instant shown = shownTo(admin);

        assertCode(() -> service.confirmApplied(admin, agent.code(), DEMO, shown), ErrorCode.CONNECTOR_RESTART_AGAIN);

        ConnectorBinding stored = onlyBinding();
        assertThat(stored.status()).isEqualTo(BindingStatus.PENDING);
        assertThat(stored.restartRequired()).isTrue();
        verify(connector, never()).probe(anyString(), anyString());
    }


    @Test
    @DisplayName("반영 완료에서 다시 읽은 설치가 configured 가 아니면 CONNECTOR_INSTALL_MISMATCH, probe 가 실패하면 CONNECTOR_TOOLS_UNVERIFIED 이고 PENDING 과 재시작 대기로 남는다")
    void confirmAppliedKeepsRestartWaitWhenNotConfiguredOrProbeFails() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        Instant shown = shownTo(admin);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));

        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, false, false, true, HermesConnectorClient.MODE_BIND));
        assertCode(
            () -> service.confirmApplied(admin, agent.code(), DEMO, shown), ErrorCode.CONNECTOR_INSTALL_MISMATCH);
        assertThat(onlyBinding())
            .extracting(ConnectorBinding::status, ConnectorBinding::restartRequired)
            .containsExactly(BindingStatus.PENDING, true);

        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(false, List.of()));
        assertCode(
            () -> service.confirmApplied(admin, agent.code(), DEMO, shown), ErrorCode.CONNECTOR_TOOLS_UNVERIFIED);
        assertThat(onlyBinding())
            .extracting(ConnectorBinding::status, ConnectorBinding::restartRequired)
            .containsExactly(BindingStatus.PENDING, true);
    }


    @Test
    @DisplayName("반영 완료에서 다시 읽은 설치의 policy_hook 이 거짓이면 CONNECTOR_INSTALL_MISMATCH 이고 PENDING 이며 커넥터 번호와 까닭만 로그에 남는다")
    void confirmAppliedReportsInstallMismatchWhenPolicyHookIsOff(CapturedOutput output) {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        Instant shown = shownTo(admin);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, false, HermesConnectorClient.MODE_BIND));

        assertCode(
            () -> service.confirmApplied(admin, agent.code(), DEMO, shown), ErrorCode.CONNECTOR_INSTALL_MISMATCH);

        assertThat(onlyBinding().status()).isEqualTo(BindingStatus.PENDING);
        verify(connector, never()).probe(anyString(), anyString());
        assertThat(output.getOut()).contains("connector demo-notes not applied: POLICY_HOOK_OFF");
    }


    @Test
    @DisplayName("반영 완료에서 probe 가 도구를 하나도 내지 않으면 CONNECTOR_TOOLS_UNVERIFIED 이고 PENDING 으로 커밋된다")
    void confirmAppliedReportsToolsUnverifiedWhenProbeReturnsNoTools(CapturedOutput output) {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        Instant shown = shownTo(admin);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of()));

        assertCode(
            () -> service.confirmApplied(admin, agent.code(), DEMO, shown), ErrorCode.CONNECTOR_TOOLS_UNVERIFIED);

        assertThat(onlyBinding().status()).isEqualTo(BindingStatus.PENDING);
        assertThat(output.getOut()).contains("connector demo-notes not applied: NO_TOOLS");
    }


    @Test
    @DisplayName("반영 완료에서 probe 가 실패하면 PROBE_FAILED 와 함께 단계와 까닭 분류만 로그에 남는다")
    void confirmAppliedLogsProbeFailureReason(CapturedOutput output) {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        Instant shown = shownTo(admin);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(false, List.of(), "connection_closed"));

        assertCode(
            () -> service.confirmApplied(admin, agent.code(), DEMO, shown), ErrorCode.CONNECTOR_TOOLS_UNVERIFIED);

        assertThat(onlyBinding().status()).isEqualTo(BindingStatus.PENDING);
        assertThat(output.getOut())
            .contains("connector demo-notes failed at probe: probe_failed reason=connection_closed")
            .contains("connector demo-notes not applied: PROBE_FAILED");
    }


    @Test
    @DisplayName("반영 완료에서 설치를 다시 보내다 예외가 나면 CONNECTOR_OPERATION_FAILED 이고 PENDING 으로 커밋되며 까닭 로그는 남기지 않는다")
    void confirmAppliedKeepsOperationFailedWhenReinstallThrows(CapturedOutput output) {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser admin = user(UserRole.ADMIN, 1L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);
        Instant shown = shownTo(admin);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenThrow(new IllegalStateException());

        assertCode(
            () -> service.confirmApplied(admin, agent.code(), DEMO, shown), ErrorCode.CONNECTOR_OPERATION_FAILED);

        assertThat(onlyBinding().status()).isEqualTo(BindingStatus.PENDING);
        assertThat(output.getOut()).doesNotContain("not applied");
    }


    @Test
    @DisplayName("MEMBER 는 반영 완료를 누를 수 없고, 다른 그룹의 관리자에게는 그 에이전트가 없는 것으로 답한다")
    void forbidsMemberAndHidesAgentFromOtherGroupAdminWhenConfirming() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        CurrentUser outsider = user(UserRole.ADMIN, 2L);
        connect(owner, DEMO, VALUES);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, agent.code(), DEMO);

        assertCode(() -> service.confirmApplied(owner, agent.code(), DEMO, null), ErrorCode.FORBIDDEN);
        assertCode(() -> service.confirmApplied(outsider, agent.code(), DEMO, null), ErrorCode.AGENT_NOT_FOUND);
        assertThat(onlyBinding().status()).isEqualTo(BindingStatus.PENDING);
    }


    @Test
    @DisplayName("주인 없는 에이전트의 반영 완료는 없는 에이전트와 같은 404 다")
    void answersOwnerlessAgentAsNotFoundWhenConfirming() {
        CurrentUser administrator = user(UserRole.ADMIN, 1L);
        String code = "ownerless-" + UUID.randomUUID().toString().substring(0, 13);
        agents.save(Agent.of(
            code,
            code,
            "profile-" + code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.GROUP,
            null));

        assertCode(() -> service.confirmApplied(administrator, code, DEMO, null), ErrorCode.AGENT_NOT_FOUND);
    }


    @Test
    @DisplayName("해제가 두 번째 바인딩에서 실패하면 첫 바인딩 행만 지워지고 보관 파일이 남으며, 다시 해제하면 이어서 끝난다")
    void disconnectResumesAfterFailingOnSecondBinding() {
        CurrentUser owner = user(UserRole.MEMBER, 1L);
        ConnectorConnection connection = connect(owner, DEMO, VALUES);
        Agent first = agent(owner, AgentVisibility.PRIVATE);
        Agent second = agent(owner, AgentVisibility.PRIVATE);
        service.bind(owner, first.code(), DEMO);
        service.bind(owner, second.code(), DEMO);
        List<String> unbound = new ArrayList<>();
        when(connector.unbindConnector(anyString(), eq(DEMO), anyString())).thenAnswer(invocation -> {
            unbound.add(invocation.getArgument(0));
            if (unbound.size() == 2) {
                throw new IllegalStateException();
            }
            return new InstallResult(false, false);
        });

        assertThatThrownBy(() -> connectionService.disconnect(owner, DEMO))
            .isInstanceOf(ConnectorOperationFailure.class);

        assertThat(jdbc.queryForList(
            "SELECT a.hermes_profile FROM agent_connector_binding b JOIN agent a ON a.id = b.agent_id",
            String.class))
                .containsExactly(unbound.get(1));
        verify(connector, never()).deleteVault(anyString());
        assertThat(connections.findById(connection.id()).orElseThrow().status()).isEqualTo(ConnectionStatus.PENDING);

        assertThat(connectionService.disconnect(owner, DEMO).status()).isEqualTo(ConnectionStatus.DISCONNECTED);

        assertThat(unbound).hasSize(3);
        assertThat(unbound.get(2)).isEqualTo(unbound.get(1));
        assertThat(bindings.count()).isZero();
        verify(connector, times(1)).deleteVault(connection.vault());
    }


    /** 관리자 목록이 보인 그 바인딩의 재시작 대기 시작 시각이다. */
    private Instant shownTo(CurrentUser admin) {
        List<AdminConnectionSnapshot> listed = connectionService.listForAdmin(admin);
        assertThat(listed).hasSize(1);
        return listed.get(0).restartRequiredSince();
    }


    private ConnectorConnection connect(CurrentUser owner, String connectorId, Map<String, String> values) {
        connectionService.register(owner, connectorId, values);
        return connections.findByUserIdAndConnectorId(owner.id(), connectorId).orElseThrow();
    }


    private ConnectorBinding onlyBinding() {
        List<ConnectorBinding> all = bindings.findAll();
        assertThat(all).hasSize(1);
        return all.get(0);
    }


    /** 그 에이전트의 실행이 판정한 승인 줄 한 줄을 넣는다. 대화 없는 실행의 줄이라 사건이 나가지 않는다. */
    private UUID action(CurrentUser owner, Agent agent, String status) {
        UUID publicId = UUID.randomUUID();
        byte[] bytes = ByteBuffer.allocate(16)
            .putLong(publicId.getMostSignificantBits())
            .putLong(publicId.getLeastSignificantBits())
            .array();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, hermes_tool, decision,"
                + " passed, origin_execution_id, dedupe_key, args_sha256, created_at, status)"
                + " VALUES (?, ?, ?, ?, 'mcp__demo__write_note', 'NEEDS_APPROVAL', FALSE, 1, ?, 'sha', ?, ?)",
            bytes,
            owner.id(),
            agent.id(),
            DEMO,
            publicId.toString().replace("-", ""),
            Timestamp.from(Instant.now()),
            status);
        return publicId;
    }


    private Tuple actionStatus(UUID publicId) {
        return actions.findAll().stream()
            .filter(action -> action.publicId().equals(publicId))
            .map(action -> tuple(action.status().name(), action.errorCode()))
            .findFirst()
            .orElseThrow();
    }


    private Agent agent(CurrentUser owner, AgentVisibility visibility) {
        String code = "bind-" + UUID.randomUUID().toString().substring(0, 13);
        return agents.save(Agent.of(
            code,
            code,
            "profile-" + code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            visibility,
            owner.id()));
    }


    private CurrentUser user(UserRole role, long groupId) {
        String suffix = UUID.randomUUID().toString();
        AppUser saved = users.save(AppUser.of("binding-" + suffix + "@example.com", suffix, groupId, role));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    private static void assertCode(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(expected));
    }
}
