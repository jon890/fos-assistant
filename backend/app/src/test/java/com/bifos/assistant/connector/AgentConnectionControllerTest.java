package com.bifos.assistant.connector;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.ConnectionAttachments;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.presentation.AgentConnectionController;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.SkippedSkill;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

/**
 * 에이전트 상세의 연결 경로가 주인만 붙이고 떼게 하고, 응답에 설치의 내부 이름을 싣지 않는지 본다(ADR-20261204 / connector-binding).
 *
 * <p>권한은 실제 바인딩 서비스와 저장소로 판정한다. 로그인 사용자와 대시보드의 커넥터, 스킬, 도구 목록 경로만 대역이다.
 */
@BackendIntegrationTest
class AgentConnectionControllerTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String DEMO = "demo-notes";
    private static final String TOKEN = "demo_ok_0123456789";
    /** 응답에 나오면 안 되는 이름이다. 커넥터 번호와 겹치지 않게 둔다. */
    private static final String ENV_NAME = "MEMO_SECRET_ENV";

    private static final String SERVER_NAME = "memo-server-internal";
    private static final ConnectorManifest MANIFEST = new ConnectorManifest(
        DEMO,
        "검사용 메모",
        "",
        List.of(new ConnectorField("token", ENV_NAME, "토큰", "", true, true, null, null)),
        "list_scopes",
        SERVER_NAME,
        2,
        List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool("write_note", "WRITE", "required", null, null)),
        List.of());

    @Autowired
    PrimaryAgents primaryAgents;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ConnectionAttachments attachments;

    @Autowired
    ConnectorBindingService service;

    @Autowired
    ConnectorConnectionService connectionService;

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
    HermesConnectorClient connector;

    @Autowired
    HermesSkillClient skills;

    @Autowired
    HermesToolsetClient toolsets;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        when(connector.readCatalog()).thenReturn(List.of(MANIFEST));
        when(connector.call(anyString(), anyString(), anyMap()))
            .thenReturn(CallResult.success(MAPPER.readTree("{\"ok\":true}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(new InstallResult(true, false));
        when(connector.unbindConnector(anyString(), anyString(), anyString())).thenReturn(new InstallResult(false, false));
        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of("list_scopes")));
        when(skills.list(anyString())).thenReturn(List.of());
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web"));
        mvc = MockMvcBuilders.standaloneSetup(new AgentConnectionController(service, attachments, primaryAgents, currentUser))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("agent"))
            .build();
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
    @DisplayName("주인은 연결을 붙이고 떼며 응답에 env 이름과 보관 파일 이름과 서버 이름이 없다")
    void ownerBindsAndUnbindsWithoutInternalNames() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        ConnectorConnection connection = connect(owner);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        signIn(owner);
        String path = "/api/v1/agents/" + agent.code() + "/connections";

        mvc.perform(get(path))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.blockedReason").doesNotExist())
            .andExpect(jsonPath("$.connections[0].connectorId").value(DEMO))
            .andExpect(jsonPath("$.connections[0].bound").value(false))
            .andExpect(jsonPath("$.connections[0].status").doesNotExist());

        String bound = mvc.perform(put(path + "/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.connectorId").value(DEMO))
            .andExpect(jsonPath("$.title").value("검사용 메모"))
            .andExpect(jsonPath("$.connectionStatus").value("READY"))
            .andExpect(jsonPath("$.bound").value(true))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.restartRequired").value(true))
            .andExpect(jsonPath("$.toolCount").value(2))
            .andExpect(jsonPath("$.skippedSkills").isEmpty())
            .andExpect(jsonPath("$.vault").doesNotExist())
            .andReturn()
            .getResponse()
            .getContentAsString();
        String listed = mvc.perform(get(path))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.connections[0].bound").value(true))
            .andReturn()
            .getResponse()
            .getContentAsString();
        assertThat(bound + listed).doesNotContain(ENV_NAME, SERVER_NAME, connection.vault(), TOKEN);
        verify(connector).bindConnector(agent.hermesProfile(), DEMO, connection.vault(), agent.sandboxOwner());

        mvc.perform(delete(path + "/" + DEMO)).andExpect(status().isNoContent());

        verify(connector).unbindConnector(agent.hermesProfile(), DEMO, agent.sandboxOwner());
        assertThat(bindings.findByAgentId(agent.id())).isEmpty();
        mvc.perform(get(path))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.connections[0].bound").value(false));
    }


    @Test
    @DisplayName("설치가 빠진 스킬을 답하면 붙이기 응답과 연결 목록의 그 바인딩에 이름과 까닭이 있고 떼면 사라진다")
    void listsSkippedSkillsOfBinding() throws Exception {
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(new InstallResult(true, false, false, false, false, List.of(
                new SkippedSkill("demo-runner", List.of("terminal_off", "sandbox_env_missing")),
                new SkippedSkill("demo-report", List.of("name_taken")))));
        CurrentUser owner = user(UserRole.MEMBER);
        connect(owner);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        signIn(owner);
        String path = "/api/v1/agents/" + agent.code() + "/connections";

        mvc.perform(get(path))
            .andExpect(jsonPath("$.connections[0].skippedSkills").isEmpty());
        mvc.perform(put(path + "/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.skippedSkills[0].name").value("demo-runner"))
            .andExpect(jsonPath("$.skippedSkills[0].reasons[1]").value("sandbox_env_missing"));
        mvc.perform(get(path))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.connections[0].skippedSkills.length()").value(2))
            .andExpect(jsonPath("$.connections[0].skippedSkills[0].name").value("demo-runner"))
            .andExpect(jsonPath("$.connections[0].skippedSkills[0].reasons[0]").value("terminal_off"))
            .andExpect(jsonPath("$.connections[0].skippedSkills[0].reasons[1]").value("sandbox_env_missing"))
            .andExpect(jsonPath("$.connections[0].skippedSkills[1].name").value("demo-report"))
            .andExpect(jsonPath("$.connections[0].skippedSkills[1].reasons[0]").value("name_taken"));

        mvc.perform(delete(path + "/" + DEMO)).andExpect(status().isNoContent());
        mvc.perform(get(path))
            .andExpect(jsonPath("$.connections[0].bound").value(false))
            .andExpect(jsonPath("$.connections[0].skippedSkills").isEmpty());
    }


    @Test
    @DisplayName("첫 설치 호출이 실패해 멈춘 바인딩은 연결 목록이 installStalled 로 알리고 떼면 사라진다")
    void listsStalledInstallOfBinding() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        connect(owner);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        signIn(owner);
        String path = "/api/v1/agents/" + agent.code() + "/connections";
        mvc.perform(get(path)).andExpect(jsonPath("$.connections[0].installStalled").value(false));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString()))
            .thenThrow(new IllegalStateException("응답이 끊겼다"));

        assertThatThrownBy(() -> service.bind(owner, agent.code(), DEMO)).as("설치 호출이 실패한다").isInstanceOf(RuntimeException.class);
        mvc.perform(get(path))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.connections[0].bound").value(true))
            .andExpect(jsonPath("$.connections[0].status").value("PENDING"))
            .andExpect(jsonPath("$.connections[0].installStalled").value(true))
            .andExpect(jsonPath("$.connections[0].preparing").value(false));

        mvc.perform(delete(path + "/" + DEMO)).andExpect(status().isNoContent());
        mvc.perform(get(path)).andExpect(jsonPath("$.connections[0].installStalled").value(false));
    }


    @Test
    @DisplayName("남의 비공개 에이전트에 붙이면 AGENT_NOT_FOUND 다")
    void rejectsOthersPrivateAgentAsNotFound() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        CurrentUser other = user(UserRole.MEMBER);
        connect(other);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        signIn(other);

        mvc.perform(put("/api/v1/agents/" + agent.code() + "/connections/" + DEMO))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("AGENT_NOT_FOUND"));
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("읽을 수 있는 남의 그룹 공개 에이전트에 붙이면 FORBIDDEN 이다")
    void rejectsOthersReadableAgentAsForbidden() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        CurrentUser other = user(UserRole.MEMBER);
        connect(other);
        Agent agent = agent(owner, AgentVisibility.GROUP);
        signIn(other);

        mvc.perform(put("/api/v1/agents/" + agent.code() + "/connections/" + DEMO))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verify(connector, never())
            .bindConnector(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("관리자도 남의 비공개 에이전트의 연결 목록은 FORBIDDEN 이다")
    void rejectsAdminOnOthersAgentAsForbidden() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        CurrentUser admin = user(UserRole.ADMIN);
        Agent agent = agent(owner, AgentVisibility.PRIVATE);
        signIn(admin);

        mvc.perform(get("/api/v1/agents/" + agent.code() + "/connections"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }


    @Test
    @DisplayName("연결이 없는 주인의 그룹 공개 에이전트는 빈 목록과 붙일 수 없는 까닭을 준다")
    void listsNoConnectionsWithBlockedReasonForGroupAgent() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        Agent agent = agent(owner, AgentVisibility.GROUP);
        signIn(owner);

        mvc.perform(get("/api/v1/agents/" + agent.code() + "/connections"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.connections").isEmpty())
            .andExpect(jsonPath("$.blockedReason").value("AGENT_NOT_PRIVATE"));
    }


    @Test
    @DisplayName("기본 비서에는 화면에서 붙이지도 떼지도 못하고 PRIMARY_AGENT_NO_CONNECTIONS 이며, 목록의 까닭은 PRIMARY_AGENT 다")
    void refusesPrimaryAgent() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        Agent primary = primaries.make(owner, agent(owner, AgentVisibility.PRIVATE));
        connect(owner);
        signIn(owner);
        String path = "/api/v1/agents/" + primary.code() + "/connections";

        mvc.perform(put(path + "/" + DEMO))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("PRIMARY_AGENT_NO_CONNECTIONS"));
        mvc.perform(get(path))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.blockedReason").value("PRIMARY_AGENT"))
            .andExpect(jsonPath("$.connections[0].bound").value(false));
        service.bind(owner, primary.code(), DEMO);
        mvc.perform(delete(path + "/" + DEMO))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("PRIMARY_AGENT_NO_CONNECTIONS"));
        mvc.perform(get(path)).andExpect(jsonPath("$.connections[0].bound").value(true));
    }


    private void signIn(CurrentUser user) {
        when(currentUser.require()).thenReturn(user);
    }


    private ConnectorConnection connect(CurrentUser owner) {
        connectionService.register(owner, DEMO, Map.of("token", TOKEN));
        return connections.findByUserIdAndConnectorId(owner.id(), DEMO).orElseThrow();
    }


    private Agent agent(CurrentUser owner, AgentVisibility visibility) {
        String code = "conn-" + UUID.randomUUID().toString().substring(0, 13);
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


    private CurrentUser user(UserRole role) {
        String suffix = UUID.randomUUID().toString();
        AppUser saved = users.save(AppUser.of("agent-connection-" + suffix + "@example.com", suffix, 1L, role));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }
}
