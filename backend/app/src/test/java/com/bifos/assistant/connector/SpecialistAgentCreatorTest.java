package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.SpecialistAgentCreator;
import com.bifos.assistant.connector.connection.application.dto.ConnectionAttachment;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.SoulDocument;
import com.bifos.assistant.hermes.application.port.ConnectorProfileRejected;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.application.port.HermesDashboardClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 독립 기능 플러그인의 전문 에이전트를 만들고, 실패하면 거두는지 본다(docs/features/agent/agent-team/flow.md 의 「전문 에이전트 만들기」).
 * 쓰던 에이전트에 다시 붙이는 것과 겹친 요청은 {@code ConnectionAttachmentsTest} 가 본다.
 *
 * <p>에이전트 만들기, 성격 쓰기, 붙이기는 실제 빈이다. 대시보드, 커넥터, 스킬, 도구 목록 경로만 대역이다.
 */
@BackendIntegrationTest
class SpecialistAgentCreatorTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Map<String, String> VALUES = Map.of("token", "demo_ok_0123456789");
    private static final String SHELL = "demo-shell";
    /** 에이전트용 스킬이 셸 env 를 요구하는 플러그인이다(ADR-20261201 / specialist-sandbox). */
    private static final ConnectorManifest SHELL_MANIFEST = new ConnectorManifest(
        SHELL,
        "셸 메모",
        "",
        List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)),
        "list_scopes",
        "shell",
        2,
        List.of(new ConnectorTool("list_scopes", "READ", "none", null, null)),
        List.of(),
        ConnectorAppearance.NONE, false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null,
        null, true);

    @Autowired
    SpecialistAgentCreator creator;

    @Autowired
    ConnectorConnectionService connectionService;

    @Autowired
    McpToolService mcpTools;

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

    private final List<String> createdProfiles = new ArrayList<>();


    @BeforeEach
    void setUp() {
        when(connector.readCatalog()).thenReturn(List.of(SHELL_MANIFEST));
        when(connector.call(anyString(), anyString(), anyMap()))
            .thenReturn(CallResult.success(MAPPER.readTree("{\"ok\":true}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString()))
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
    @DisplayName("만들면 소개가 채워진 비공개 에이전트에 그 연결이 붙고 성격 틀을 쓴다")
    void createsPrivateAgentWithIntroductionPersonaAndBinding() {
        CurrentUser owner = member();
        connect(owner);

        Agent stored = made(creator.createIfUnbound(owner, SHELL));

        assertThat(stored.name()).isEqualTo("셸 메모 담당");
        assertThat(stored.description()).isEqualTo("셸 메모 일을 맡아요");
        assertThat(stored.icon()).isEqualTo("🤖");
        assertThat(stored.visibility()).isEqualTo(AgentVisibility.PRIVATE);
        assertThat(stored.ownerUserId()).isEqualTo(owner.id());
        assertThat(bindingsOf(stored)).hasSize(1);
        verify(dashboard).putSoul(
            stored.hermesProfile(),
            "너는 「셸 메모 담당」이다. 「셸 메모」 일만 맡는 전문 에이전트다.\n셸 메모 일을 맡아요\n"
                + "이 서비스의 도구와 함께 붙은 스킬로 일하고, 맡은 일이 이 서비스 밖이면 할 수 없다고 짧게 답한다.");
    }


    @Test
    @DisplayName("만든 에이전트가 agent_list 에 그 서비스와 함께 보인다")
    void agentListShowsSpecialist() {
        CurrentUser owner = member();
        connect(owner);

        Agent stored = made(creator.createIfUnbound(owner, SHELL));

        jdbc.update("UPDATE agent_connector_binding SET status = 'READY'");
        String listed = text(mcpTools.listAgents(
            new McpCaller(owner, mock(AgentExecution.class), mock(McpCallContext.class))));
        assertThat(listed)
            .contains("\"code\":\"" + stored.code() + "\",\"name\":\"셸 메모 담당\",\"description\":\"셸 메모 일을 맡아요\","
                + "\"connectors\":[\"셸 메모\"]");
    }


    @Test
    @DisplayName("성격 쓰기가 실패하면 새 에이전트를 지우고 profile 을 거두며 붙이지 않는다")
    void personaFailureDeletesNewAgent() {
        CurrentUser owner = member();
        connect(owner);
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down")).when(dashboard).putSoul(anyString(), anyString());

        assertThat(creator.createIfUnbound(owner, SHELL)).isEqualTo(ConnectionAttachment.failed(ErrorCode.HERMES_UNAVAILABLE.name()));

        // 같은 컨텍스트의 다른 검사가 남긴 에이전트와 섞이지 않게 이 주인의 것만 본다.
        Agent made = agents.findAll().stream().filter(agent -> owner.id().equals(agent.ownerUserId())).findFirst().orElseThrow();
        assertThat(made.isDeleted()).isTrue();
        verify(dashboard).deleteProfile(made.hermesProfile());
        verify(connector, never()).bindConnector(eq(made.hermesProfile()), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("붙이기가 거절되면 새 에이전트를 지우고 그 까닭을 돌려준다")
    void bindFailureDeletesNewAgent() {
        CurrentUser owner = member();
        connect(owner);
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString())).thenThrow(new ConnectorProfileRejected());

        assertThat(creator.createIfUnbound(owner, SHELL))
            .isEqualTo(ConnectionAttachment.failed(ErrorCode.CONNECTOR_PROFILE_NOT_READY.name()));

        assertThat(agents.countByOwnerUserIdAndDeletedAtIsNull(owner.id())).isZero();
        assertThat(bindings.findAll()).isEmpty();
    }


    @Test
    @DisplayName("준비 안 된 연결과 에이전트 수 상한은 아무것도 만들지 않는다")
    void refusalsBeforeCreatingLeaveNothing() {
        CurrentUser owner = member();
        assertThat(creator.createIfUnbound(owner, SHELL)).isEqualTo(ConnectionAttachment.skipped(ConnectionAttachment.NOT_READY));
        connect(owner);
        for (int i = 0; i < 5; i++) {
            plainAgent(owner, "에이전트 " + i);
        }

        assertThat(creator.createIfUnbound(owner, SHELL)).isEqualTo(ConnectionAttachment.failed(ErrorCode.AGENT_LIMIT_REACHED.name()));

        verifyNoInteractions(dashboard);
        assertThat(agents.countByOwnerUserIdAndDeletedAtIsNull(owner.id())).isEqualTo(5);
    }


    @Test
    @DisplayName("붙이기 전에 셸, 파일, 코드 실행을 실행 공간 안에서 켠다")
    void enablesSandboxToolsetsBeforeBinding() {
        CurrentUser owner = member();
        connect(owner);

        String profile = made(creator.createIfUnbound(owner, SHELL)).hermesProfile();

        InOrder order = inOrder(toolsets, connector);
        order.verify(toolsets).writeApiServerInSandbox(
            eq(profile), argThat(list -> list.containsAll(List.of("terminal", "file", "code_execution"))), nullable(String.class));
        order.verify(connector).bindConnector(eq(profile), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("실행 공간 정책이 받지 않거나(409) 쓰기가 실패하면 셸 없이 만들어 붙인다")
    void shellRefusalOrFailureStillCreatesAndBinds() {
        for (RuntimeException failure : List.of(
            new ApiException(ErrorCode.AGENT_SANDBOX_UNAVAILABLE, "unlisted profile"),
            new IllegalStateException("dashboard down"))) {
            CurrentUser owner = member();
            connect(owner);
            doThrow(failure).when(toolsets).writeApiServerInSandbox(anyString(), anyList(), nullable(String.class));

            Agent stored = made(creator.createIfUnbound(owner, SHELL));

            assertThat(bindingsOf(stored)).as(failure.getClass().getSimpleName()).hasSize(1);
            verify(toolsets, never()).writeApiServer(
                eq(stored.hermesProfile()), argThat(list -> list.contains("terminal")), any());
        }
    }


    private Agent made(ConnectionAttachment result) {
        assertThat(result.status()).as(result.reason()).isEqualTo(ConnectionAttachment.Status.ATTACHED);
        return agents.findByCode(result.agentCode()).orElseThrow();
    }


    private void connect(CurrentUser owner) {
        connectionService.register(owner, SHELL, VALUES);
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


    @SuppressWarnings("unchecked")
    private static String text(Map<String, Object> result) {
        List<Map<String, Object>> content = (List<Map<String, Object>>)result.get("content");
        return (String)content.get(0).get("text");
    }
}
