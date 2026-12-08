package com.bifos.assistant.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorAppearance;
import com.bifos.assistant.hermes.application.dto.ConnectorField;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.ConnectorUseCase;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usecase.application.UseCases;
import com.bifos.assistant.usecase.application.dto.UseCaseBoard;
import com.bifos.assistant.usecase.application.dto.UseCaseCard;
import com.bifos.assistant.usecase.presentation.UseCaseController;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사용 사례 탭의 위·아래 묶음을 본다(docs/features/chat/single-chat-ui/design.md 의 「사용 사례(PR1, PR2)」, spec REQ5).
 *
 * <p>연결과 바인딩, 에이전트는 실제 빈이다. 대시보드 카탈로그와 설치 경로만 대역이다.
 */
@BackendIntegrationTest
class UseCaseControllerTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Map<String, String> VALUES = Map.of("token", "demo_ok_0123456789");
    private static final String MAIL = "demo-mail";
    private static final String SHOP = "demo-shop";
    private static final String TRIAL = "demo-trial";

    @Autowired
    UseCases useCases;

    @Autowired
    ConnectorConnectionService connectionService;

    @Autowired
    ConnectorBindingService bindingService;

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
    HermesSkillClient skills;

    @Autowired
    TestPrimaryAgents primaries;


    @BeforeEach
    void setUp() {
        when(connector.readCatalog()).thenReturn(List.of(manifest(MAIL, "검사용 메일"), manifest(SHOP, "검사용 쇼핑")));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(MAPPER.readTree("{\"ok\":true}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, false));
        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of("list_scopes")));
        when(skills.list(anyString())).thenReturn(List.of());
    }


    @AfterEach
    void tearDown() {
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("연결이 없으면 위에는 플러그인이 필요 없는 사례만, 아래에 플러그인마다의 사례가 있다")
    void withoutConnectionsOnlyGeneralCasesAreAvailable() {
        UseCaseBoard board = useCases.board(member());

        assertThat(board.available()).isEqualTo(useCases.general());
        assertThat(board.available()).isNotEmpty().allSatisfy(card -> assertThat(card.connectorId()).isNull());
        assertThat(board.connectable()).extracting(UseCaseCard::connectorId, UseCaseCard::id)
            .containsExactly(
                tuple(MAIL, "first"),
                tuple(MAIL, "second"),
                tuple(SHOP, "first"),
                tuple(SHOP, "second"));
        assertThat(board.connectable().get(0).connectorTitle()).isEqualTo("검사용 메일");
        assertThat(board.connectable().get(0).prompt()).isEqualTo("검사용 메일 로 첫째 일을 해 줘");
    }


    @Test
    @DisplayName("전문 에이전트에 지금 쓸 수 있게 붙은 연결의 사례는 위에 있다")
    void specialistBoundConnectionIsAvailable() {
        CurrentUser owner = member();
        Agent specialist = plainAgent(owner, "메일 담당");
        connectionService.register(owner, MAIL, VALUES);
        bindingService.bind(owner, specialist.code(), MAIL);
        markBindingsReady(specialist);

        UseCaseBoard board = useCases.board(owner);

        assertThat(connectorsOf(board.available())).containsExactly(MAIL);
        assertThat(connectorsOf(board.connectable())).containsOnly(SHOP);
    }


    @Test
    @DisplayName("실험 플러그인의 사례는 연결 여부와 관계없이 두 묶음 모두에 없고, 플러그인이 필요 없는 사례는 남는다")
    void experimentalConnectorCasesAreLeftOut() {
        when(connector.readCatalog()).thenReturn(List.of(
            manifest(MAIL, "검사용 메일"), manifest(SHOP, "검사용 쇼핑"), manifest(TRIAL, "검사용 실험", "experimental")));
        CurrentUser owner = member();

        UseCaseBoard before = useCases.board(owner);
        assertThat(before.available()).isEqualTo(useCases.general());
        assertThat(connectorsOf(before.connectable())).containsOnly(MAIL, SHOP);

        Agent specialist = plainAgent(owner, "실험 담당");
        connectionService.register(owner, TRIAL, VALUES);
        bindingService.bind(owner, specialist.code(), TRIAL);
        markBindingsReady(specialist);

        UseCaseBoard after = useCases.board(owner);
        assertThat(after.available()).isEqualTo(useCases.general());
        assertThat(connectorsOf(after.connectable())).containsOnly(MAIL, SHOP);
    }


    @Test
    @DisplayName("기본 비서에만 지금 쓸 수 있게 붙은 연결의 사례는 위에 있고, 반영 중이거나 끊기면 아래에 있다(spec DECISION48)")
    void primaryOnlyReadyConnectionIsAvailable() {
        CurrentUser owner = member();
        Agent primary = primaries.make(owner, plainAgent(owner, "비서"));
        connectionService.register(owner, MAIL, VALUES);
        bindingService.bind(owner, primary.code(), MAIL);

        assertThat(connectorsOf(useCases.board(owner).available())).isEmpty();

        markBindingsReady(primary);
        UseCaseBoard board = useCases.board(owner);
        assertThat(connectorsOf(board.available())).containsExactly(MAIL);
        assertThat(connectorsOf(board.connectable())).containsOnly(SHOP);

        jdbc.update("UPDATE agent_connector_binding SET restart_required = TRUE WHERE agent_id = ?", primary.id());
        assertThat(connectorsOf(useCases.board(owner).available())).isEmpty();

        markBindingsReady(primary);
        jdbc.update("UPDATE connector_connection SET status = 'PENDING' WHERE user_id = ?", owner.id());
        assertThat(connectorsOf(useCases.board(owner).available())).isEmpty();
        assertThat(connectorsOf(useCases.board(owner).connectable())).contains(MAIL);
    }


    @Test
    @DisplayName("다시 연결이 필요하거나, 붙은 에이전트가 꺼졌거나, 바인딩이 반영 중이면 아래에 있다")
    void notUsableNowIsConnectable() {
        CurrentUser owner = member();
        Agent specialist = plainAgent(owner, "메일 담당");
        connectionService.register(owner, MAIL, VALUES);
        bindingService.bind(owner, specialist.code(), MAIL);

        markBindingsReady(specialist);
        jdbc.update("UPDATE connector_connection SET status = 'PENDING' WHERE user_id = ?", owner.id());
        assertThat(connectorsOf(useCases.board(owner).available())).isEmpty();

        jdbc.update("UPDATE connector_connection SET status = 'READY' WHERE user_id = ?", owner.id());
        jdbc.update("UPDATE agent_connector_binding SET status = 'PENDING' WHERE agent_id = ?", specialist.id());
        assertThat(connectorsOf(useCases.board(owner).available())).isEmpty();

        jdbc.update("UPDATE agent_connector_binding SET status = 'READY', restart_required = TRUE WHERE agent_id = ?", specialist.id());
        assertThat(connectorsOf(useCases.board(owner).available())).isEmpty();

        jdbc.update("UPDATE agent_connector_binding SET restart_required = FALSE WHERE agent_id = ?", specialist.id());
        assertThat(connectorsOf(useCases.board(owner).available())).containsExactly(MAIL);

        jdbc.update("UPDATE agent SET enabled = FALSE WHERE id = ?", specialist.id());
        assertThat(connectorsOf(useCases.board(owner).available())).isEmpty();
        assertThat(connectorsOf(useCases.board(owner).connectable())).contains(MAIL);
    }


    @Test
    @DisplayName("카탈로그를 읽지 못하면 플러그인이 필요 없는 사례만 위에 두고 아래는 비운다")
    void unreadableCatalogKeepsGeneralCases() {
        when(connector.readCatalog()).thenThrow(new IllegalStateException("dashboard down"));

        UseCaseBoard board = useCases.board(member());

        assertThat(board.available()).isEqualTo(useCases.general());
        assertThat(board.connectable()).isEmpty();
    }


    @Test
    @DisplayName("HTTP 로 읽으면 두 묶음이 카드 칸과 단계와 함께 오고, 로그인하지 않으면 거절한다")
    void httpReturnsBoardAndNeedsSignIn() throws Exception {
        CurrentUser owner = member();
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new UseCaseController(useCases, currentUser))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
        when(currentUser.require()).thenReturn(owner);

        mvc.perform(get("/api/v1/use-cases"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.available[0].connectorId").doesNotExist())
            .andExpect(jsonPath("$.available[0].title").value(useCases.general().get(0).title()))
            .andExpect(jsonPath("$.available[0].prompt").value(useCases.general().get(0).prompt()))
            .andExpect(jsonPath("$.connectable[0].connectorId").value(MAIL))
            .andExpect(jsonPath("$.connectable[0].connectorTitle").value("검사용 메일"))
            .andExpect(jsonPath("$.connectable[0].id").value("first"))
            .andExpect(jsonPath("$.connectable[0].description").value("첫째 설명"))
            .andExpect(jsonPath("$.connectable[0].category").value("mail"))
            .andExpect(jsonPath("$.connectable[0].icon").value("inbox"))
            .andExpect(jsonPath("$.connectable[1].category").doesNotExist())
            // 단계는 늘 배열이다. 선언하지 않은 사례는 빈 배열이다(맡길 일 설계 「템플릿 선언의 단계」)
            .andExpect(jsonPath("$.connectable[0].steps[0]").value("메일 고르기"))
            .andExpect(jsonPath("$.connectable[0].steps[1]").value("정리하기"))
            .andExpect(jsonPath("$.connectable[1].steps").isEmpty())
            .andExpect(jsonPath("$.available[0].steps[0]").value(useCases.general().get(0).steps().get(0)))
            .andExpect(jsonPath("$.available[0].category").value(useCases.general().get(0).category()))
            .andExpect(jsonPath("$.available[0].icon").value(useCases.general().get(0).icon()));

        when(currentUser.require()).thenThrow(new ApiException(ErrorCode.UNAUTHENTICATED, "sign in"));
        mvc.perform(get("/api/v1/use-cases")).andExpect(status().isUnauthorized());
    }


    private static ConnectorManifest manifest(String id, String title) {
        return manifest(id, title, "stable");
    }


    private static ConnectorManifest manifest(String id, String title, String tier) {
        return new ConnectorManifest(
            id, title, "", List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)),
            "list_scopes", id.replace("-", ""), 2, List.of(new ConnectorTool("list_scopes", "READ", "none", null, null)),
            List.of(), new ConnectorAppearance(null, null, null, null, null, tier), false, false, null, null, null, null,
            null, null, null, null,
            List.of(
                new ConnectorUseCase("first", "첫째", title + " 로 첫째 일을 해 줘", "첫째 설명", "mail", "inbox",
                    List.of("메일 고르기", "정리하기")),
                new ConnectorUseCase("second", "둘째", title + " 로 둘째 일을 해 줘", null, null, null)));
    }


    /** 반영 확인이 끝난 바인딩으로 둔다. 대역 대시보드의 설치는 반영 대기로 끝난다. */
    private void markBindingsReady(Agent agent) {
        jdbc.update("UPDATE agent_connector_binding SET status = 'READY', restart_required = FALSE WHERE agent_id = ?", agent.id());
    }


    private static List<String> connectorsOf(List<UseCaseCard> cards) {
        return cards.stream().map(UseCaseCard::connectorId).filter(Objects::nonNull).distinct().toList();
    }


    /** 사람이 등록한 profile 을 쓰는 에이전트다. */
    private Agent plainAgent(CurrentUser owner, String name) {
        String code = "uc-" + UUID.randomUUID().toString().substring(0, 13);
        return agents.save(Agent.of(
            code, name, "profile-" + code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id()));
    }


    private CurrentUser member() {
        String suffix = UUID.randomUUID().toString();
        AppUser saved = users.save(AppUser.of("usecase-" + suffix + "@example.com", suffix, 1L, UserRole.MEMBER));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }
}
