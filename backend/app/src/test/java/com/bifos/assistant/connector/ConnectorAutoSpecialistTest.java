package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.SpecialistAgentCreator;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorAppearance;
import com.bifos.assistant.hermes.application.dto.ConnectorField;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.SoulDocument;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.application.port.HermesDashboardClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.connector.connection.application.dto.AutoSpecialistResult;
import com.bifos.assistant.connector.connection.application.dto.AutoSpecialistResult.Status;
import com.bifos.assistant.usecase.application.UseCases;
import com.bifos.assistant.usecase.application.dto.UseCaseCard;
import com.bifos.assistant.hermes.application.dto.ConnectorUseCase;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 연결을 마친 뒤 붙은 곳이 없을 때만 「<서비스> 담당」 을 만들어 붙이는지 본다(docs/features/chat/single-chat-ui/design.md 의 「사용 사례(PR1, PR2)」).
 *
 * <p>에이전트 만들기, 성격 쓰기, 붙이기는 실제 빈이다. 대시보드, 커넥터, 스킬, 도구 목록 경로만 대역이다.
 */
@BackendIntegrationTest
class ConnectorAutoSpecialistTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String DEMO = "demo-notes";
    private static final String SINGLE = "demo-single";
    private static final Map<String, String> VALUES = Map.of("token", "demo_ok_0123456789");
    private static final ConnectorManifest DEMO_MANIFEST = new ConnectorManifest(
        DEMO,
        "검사용 메모",
        "메모 검색과 일별 정리를 맡아요",
        List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)),
        "list_scopes",
        "demo",
        2,
        List.of(new ConnectorTool("list_scopes", "READ", "none", null, null)),
        List.of());
    private static final ConnectorManifest SINGLE_MANIFEST = new ConnectorManifest(
        SINGLE,
        "하나에만 붙는 메모",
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
    private static final String SHELL = "demo-shell";
    /** 에이전트용 스킬이 셸 env 를 요구하는 플러그인이다(ADR-20261201 / specialist-sandbox). */
    private static final ConnectorManifest SHELL_MANIFEST = new ConnectorManifest(
        SHELL, "셸 메모", "", DEMO_MANIFEST.fields(), "list_scopes", "shell", 2, DEMO_MANIFEST.tools(), List.of(),
        ConnectorAppearance.NONE, false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null,
        null, true);
    @Autowired
    SpecialistAgentCreator specialists;

    @Autowired
    UseCases useCases;

    @Autowired
    ConnectorBindingService bindingService;

    @Autowired
    ConnectorConnectionService connectionService;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    HermesDashboardClient dashboard;

    @Autowired
    HermesSkillClient skills;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    HermesProfileKeyStore keyStore;

    @Autowired
    TestPrimaryAgents primaries;

    private final List<String> createdProfiles = new ArrayList<>();


    @BeforeEach
    void setUp() {
        when(connector.readCatalog()).thenReturn(List.of(DEMO_MANIFEST, SINGLE_MANIFEST, SHELL_MANIFEST));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(MAPPER.readTree("{\"ok\":true}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        when(connector.unbindConnector(anyString(), anyString(), anyString())).thenReturn(new InstallResult(false, false));
        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of("list_scopes")));
        when(skills.list(anyString())).thenReturn(List.of());
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "skills", "todo"));
        when(dashboard.readSoul(anyString())).thenReturn(new SoulDocument("기본 성격", true));
    }


    @AfterEach
    void tearDown() {
        agents.findAll().stream()
            .filter(Agent::profileManaged)
            .map(Agent::hermesProfile)
            .forEach(createdProfiles::add);
        createdProfiles.forEach(keyStore::delete);
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("붙은 곳이 없는 준비된 연결이면 플러그인 설명을 소개로 써 비공개 담당을 만들어 붙인다")
    void createsSpecialistWhenNothingIsBound() {
        CurrentUser owner = member();
        connect(owner, DEMO);

        AutoSpecialistResult result = specialists.createIfUnbound(owner, DEMO);

        assertThat(result.status()).isEqualTo(Status.ATTACHED);
        assertThat(result.agentName()).isEqualTo("검사용 메모 담당");
        Agent made = agents.findByCode(result.agentCode()).orElseThrow();
        assertThat(made.description()).isEqualTo(DEMO_MANIFEST.description());
        assertThat(made.icon()).isEqualTo("🤖");
        assertThat(made.visibility()).isEqualTo(AgentVisibility.PRIVATE);
        assertThat(made.ownerUserId()).isEqualTo(owner.id());
        assertThat(bindingsOf(made)).hasSize(1);
    }


    @Test
    @DisplayName("셸이 필요한 플러그인이면 처음 연결의 자동 만들기도 붙이기 전에 셸을 켠다")
    void autoCreateEnablesShellForShellPlugin() {
        CurrentUser owner = member();
        connect(owner, SHELL);

        AutoSpecialistResult result = specialists.createIfUnbound(owner, SHELL);

        assertThat(result.status()).isEqualTo(Status.ATTACHED);
        Agent made = agents.findByCode(result.agentCode()).orElseThrow();
        verify(toolsets).writeApiServerInSandbox(
            eq(made.hermesProfile()), argThat(list -> list.contains("terminal")), nullable(String.class));
        assertThat(bindingsOf(made)).hasSize(1);
    }


    @Test
    @DisplayName("이미 전문 에이전트에 붙었거나 기본 비서에만 붙었으면 건너뛰고 에이전트를 만들지 않는다")
    void skipsWhenAlreadyBound() {
        CurrentUser owner = member();
        Agent specialist = plainAgent(owner, "메모 담당");
        connect(owner, DEMO);
        bindingService.bind(owner, specialist.code(), DEMO);
        Agent primary = primaries.make(owner, plainAgent(owner, "비서"));
        connect(owner, SINGLE);
        bindingService.bind(owner, primary.code(), SINGLE);

        assertThat(specialists.createIfUnbound(owner, DEMO))
            .isEqualTo(AutoSpecialistResult.skipped(AutoSpecialistResult.ALREADY_BOUND));
        assertThat(specialists.createIfUnbound(owner, SINGLE))
            .isEqualTo(AutoSpecialistResult.skipped(AutoSpecialistResult.ALREADY_BOUND));
        assertThat(agents.countByOwnerUserIdAndDeletedAtIsNull(owner.id())).isEqualTo(2);
    }


    @Test
    @DisplayName("연결이 준비되지 않았으면 건너뛰고, 에이전트 수 상한이면 연결을 그대로 두고 실패로 알린다")
    void skipsNotReadyAndReportsLimit() {
        CurrentUser owner = member();
        assertThat(specialists.createIfUnbound(owner, DEMO))
            .isEqualTo(AutoSpecialistResult.skipped(AutoSpecialistResult.NOT_READY));
        connect(owner, DEMO);
        for (int i = 0; i < 5; i++) {
            plainAgent(owner, "에이전트 " + i);
        }

        assertThat(specialists.createIfUnbound(owner, DEMO))
            .isEqualTo(AutoSpecialistResult.failed(ErrorCode.AGENT_LIMIT_REACHED.name()));
        assertThat(connectionService.read(owner, DEMO).status())
            .isEqualTo(ConnectionStatus.READY);
        assertThat(agents.countByOwnerUserIdAndDeletedAtIsNull(owner.id())).isEqualTo(5);
    }


    @Test
    @DisplayName("같은 연결로 두 요청이 함께 와도 전문 에이전트는 하나만 생긴다")
    void concurrentCallsMakeOneSpecialist() throws Exception {
        CurrentUser owner = member();
        connect(owner, DEMO);
        CountDownLatch start = new CountDownLatch(1);

        CompletableFuture<AutoSpecialistResult> first = CompletableFuture.supplyAsync(() -> await(start, owner));
        CompletableFuture<AutoSpecialistResult> second = CompletableFuture.supplyAsync(() -> await(start, owner));
        start.countDown();

        assertThat(List.of(first.get(30, TimeUnit.SECONDS).status(), second.get(30, TimeUnit.SECONDS).status()))
            .containsExactlyInAnyOrder(Status.ATTACHED, Status.SKIPPED);
        assertThat(agents.countByOwnerUserIdAndDeletedAtIsNull(owner.id())).isEqualTo(1);
    }


    @Test
    @DisplayName("붙인 바인딩이 준비되면 그 플러그인의 사례가 사용 사례의 위 묶음으로 올라간다(spec REQ5)")
    void attachedConnectorCasesMoveToAvailable() {
        when(connector.readCatalog()).thenReturn(List.of(withUseCase(DEMO_MANIFEST), SINGLE_MANIFEST));
        CurrentUser owner = member();
        connect(owner, DEMO);
        assertThat(useCases.board(owner).connectable()).extracting(UseCaseCard::connectorId).contains(DEMO);

        AutoSpecialistResult result = specialists.createIfUnbound(owner, DEMO);
        Agent made = agents.findByCode(result.agentCode()).orElseThrow();
        jdbc.update("UPDATE agent_connector_binding SET status = 'READY', restart_required = FALSE WHERE agent_id = ?", made.id());

        assertThat(useCases.board(owner).available()).extracting(UseCaseCard::connectorId).contains(DEMO);
        assertThat(useCases.board(owner).connectable()).extracting(UseCaseCard::connectorId).doesNotContain(DEMO);
    }


    private AutoSpecialistResult await(CountDownLatch start, CurrentUser owner) {
        try {
            start.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
        return specialists.createIfUnbound(owner, DEMO);
    }


    private static ConnectorManifest withUseCase(ConnectorManifest manifest) {
        return new ConnectorManifest(
            manifest.id(), manifest.title(), manifest.description(), manifest.fields(), manifest.verifyTool(),
            // 사용 사례 탭은 안정 플러그인의 사례만 담는다(connector-tiers 설계).
            manifest.mcpServer(), manifest.schema(), manifest.tools(), manifest.skills(),
            new ConnectorAppearance(null, null, null, null, null, "stable"),
            manifest.singleBinding(), manifest.ownerBrowser(), manifest.ownerBrowserLoginUrl(), null, null, null, null, null,
            null, null, List.of(new ConnectorUseCase("notes", "메모 정리", "오늘 메모를 정리해 줘", null, null, null)));
    }


    private void connect(CurrentUser owner, String connectorId) {
        connectionService.register(owner, connectorId, VALUES);
    }


    private List<ConnectorBinding> bindingsOf(Agent agent) {
        return bindings.findByAgentId(agent.id());
    }


    /** 사람이 등록한 profile 을 쓰는 에이전트다. 지우기가 profile 을 거두지 않는다. */
    private Agent plainAgent(CurrentUser owner, String name) {
        String code = "sp-" + UUID.randomUUID().toString().substring(0, 13);
        return agents.save(Agent.of(
            code,
            name,
            "profile-" + code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id()));
    }


    private CurrentUser member() {
        String suffix = UUID.randomUUID().toString();
        AppUser saved = users.save(AppUser.of("specialist-" + suffix + "@example.com", suffix, 1L, UserRole.MEMBER));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }

}
