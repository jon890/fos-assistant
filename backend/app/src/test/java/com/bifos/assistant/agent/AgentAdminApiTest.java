package com.bifos.assistant.agent;

import com.bifos.assistant.testsupport.TestAgentProfileChanges;
import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.AgentRegistrationService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.application.port.ReservedProfileNames;
import java.util.Map;
import com.bifos.assistant.agent.application.AgentRuntimeSetting;
import com.bifos.assistant.quality.application.EvaluationUserService;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.admin.agent.application.AgentAdminService;
import com.bifos.assistant.admin.agent.presentation.AgentAdminController;
import com.bifos.assistant.agent.application.AgentEndpointProbe;
import com.bifos.assistant.agent.application.AgentDefaultToolsets;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.agent.presentation.AgentDtos.AgentView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.user.application.UserIds;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 관리자 에이전트 HTTP 를 실제 역할 판정으로 본다. 「먼저 살펴보기에 쓰기 도구 허용」 칸은 스펙 open-agent-tools 가 없앴으므로 응답에 없어야 한다.
 *
 * <p>요청자는 보안 문맥에 넣고 {@link CurrentUserProvider} 는 실제 것을 쓴다. 저장소는 대역이고 모든 값은 합성이다.
 */
class AgentAdminApiTest {

    private static final String PATH = "/api/v1/admin/agents/career";
    private static final String COLLECTION_PATH = "/api/v1/admin/agents";
    private static final String CREATE_BODY = """
            {"code":"manual","name":"수동 등록","hermesProfile":"fixture",
             "apiBaseUrl":"http://agent-runtime.test/p/fixture","costMode":"SUBSCRIPTION",
             "credentialScope":"SHARED_HOUSEHOLD","ownerEmail":"admin@example.com"}
            """;
    private static final CurrentUser ADMIN = new CurrentUser(1L, "admin@example.com", "관리자", 1L, UserRole.ADMIN);
    private static final CurrentUser MEMBER = new CurrentUser(2L, "member@example.com", "사용자", 1L, UserRole.MEMBER);

    private final AgentRepository agents = mock(AgentRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final ReservedProfileNames reservedProfileNames = mock(ReservedProfileNames.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AgentAdminController(
        new AgentAdminService(
            new AgentRegistrationService(
                agents,
                mock(AgentEndpointProbe.class),
                new AgentRuntimeSetting(new AgentRuntimes(List.of())),
                mock(AgentDefaultToolsets.class),
                TestAgentProfileChanges.passthrough(),
                new UserIds(users),
                mock(AgentCapabilitiesReader.class),
                new PrimaryAgents(agents, reservedProfileNames)),
            mock(EvaluationUserService.class)),
        new CurrentUserProvider()))
        .setControllerAdvice(new GlobalExceptionHandler())
        .alwaysExpect(matchesContract("admin"))
        .build();

    private Agent agent;


    @BeforeEach
    void setUp() {
        agent = Agent.of(
            "career",
            "커리어",
            "career",
            "http://agent-runtime.test/p/career",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            ADMIN.id());
        when(agents.findByCodeForUpdate("career")).thenAnswer(call -> Optional.of(agent));
        ReflectionTestUtils.setField(agent, "id", 11L);
        AppUser admin = mock(AppUser.class);
        when(admin.id()).thenReturn(ADMIN.id());
        when(users.findByEmail(ADMIN.email())).thenReturn(Optional.of(admin));
        when(agents.save(any(Agent.class))).thenAnswer(call -> {
            Agent saved = call.getArgument(0);
            if (saved.id() == null) {
                ReflectionTestUtils.setField(saved, "id", 12L);
            }
            return saved;
        });
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("관리자 수정 응답에는 먼저 살펴보기 쓰기 허용 칸이 없다")
    void adminViewHasNoWritesField() throws Exception {
        signIn(ADMIN);

        send("{\"enabled\":true}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.proactiveCheckWritesAllowed").doesNotExist());
    }


    @Test
    @DisplayName("수정 응답은 주인의 허용 목록 profile 을 가리키는 에이전트를 주인의 기본 비서로 알린다")
    void updateResponseTellsOwnersPrimary() throws Exception {
        signIn(ADMIN);
        when(reservedProfileNames.profilesOfUsers(any())).thenReturn(Map.of(ADMIN.id(), "career"));

        send("{\"enabled\":true}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.primary").value(true));

        when(reservedProfileNames.profilesOfUsers(any())).thenReturn(Map.of(ADMIN.id(), "other"));
        send("{\"enabled\":true}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.primary").value(false));
    }


    @ParameterizedTest
    @ValueSource(strings = {"create", "list", "update"})
    @DisplayName("관리 등록·목록·수정 HTTP 는 MEMBER 를 403으로 거절하고 저장소를 부르지 않는다")
    void rejectsMemberAcrossAdminRoutes(String method) throws Exception {
        signIn(MEMBER);
        adminRequest(method)
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(agents);
    }


    @ParameterizedTest
    @ValueSource(strings = {"create", "list", "update"})
    @DisplayName("관리 등록·목록·수정 HTTP 는 비로그인을 401로 거절하고 저장소를 부르지 않는다")
    void rejectsAnonymousAcrossAdminRoutes(String method) throws Exception {
        SecurityContextHolder.clearContext();
        adminRequest(method)
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        verifyNoInteractions(agents);
    }


    @Test
    @DisplayName("관리 등록·목록 HTTP 는 기존 요청 JSON 과 응답 필드·enum 문자열을 유지한다")
    void preservesCreateAndListWireContract() throws Exception {
        signIn(ADMIN);
        mvc.perform(post(COLLECTION_PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .content(CREATE_BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("manual"))
            .andExpect(jsonPath("$.name").value("수동 등록"))
            .andExpect(jsonPath("$.hermesProfile").value("fixture"))
            .andExpect(jsonPath("$.apiBaseUrl").value("http://agent-runtime.test/p/fixture"))
            .andExpect(jsonPath("$.costMode").value("SUBSCRIPTION"))
            .andExpect(jsonPath("$.credentialScope").value("SHARED_HOUSEHOLD"))
            .andExpect(jsonPath("$.ownerUserId").value(1))
            .andExpect(jsonPath("$.visibility").doesNotExist())
            .andExpect(jsonPath("$.enabled").value(true))
            .andExpect(jsonPath("$.proactiveCheckWritesAllowed").doesNotExist())
            .andExpect(jsonPath("$.primary").value(false));
        when(agents.findAll()).thenReturn(List.of(agent));
        // 주인(관리자)의 허용 목록 기본 profile 이 이 에이전트의 profile 이면 주인의 기본 비서다.
        when(reservedProfileNames.profilesOfUsers(any())).thenReturn(Map.of(ADMIN.id(), "career"));
        mvc.perform(get(COLLECTION_PATH))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].code").value("career"))
            .andExpect(jsonPath("$[0].primary").value(true));
    }


    @Test
    @DisplayName("관리 등록 요청의 잘못된 코드 형식은 400이고 저장하지 않는다")
    void preservesCreateValidation() throws Exception {
        signIn(ADMIN);
        mvc.perform(post(COLLECTION_PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .content(CREATE_BODY.replace("manual", "INVALID")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(agents);
    }


    @Test
    @DisplayName("주인 메일이 없는 관리 등록 요청은 400이고 저장하지 않는다")
    void requiresOwnerOnCreate() throws Exception {
        signIn(ADMIN);
        mvc.perform(post(COLLECTION_PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .content(CREATE_BODY.replace("admin@example.com", "")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(agents);
    }


    @Test
    @DisplayName("사용자에게 가는 에이전트 응답에는 쓰기 허용 칸이 없다")
    void userAgentViewHasNoWritesField() {
        List<String> names = Arrays.stream(AgentView.class.getRecordComponents())
            .map(RecordComponent::getName)
            .toList();

        assertThat(names).doesNotContain("proactiveCheckWritesAllowed");
    }


    private ResultActions send(String body) throws Exception {
        return mvc.perform(patch(PATH).contentType(MediaType.APPLICATION_JSON).content(body));
    }


    private ResultActions adminRequest(String method) throws Exception {
        return switch (method) {
            case "create" ->
                mvc.perform(post(COLLECTION_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(CREATE_BODY));
            case "list" -> mvc.perform(get(COLLECTION_PATH));
            case "update" -> send("{\"enabled\":true}");
            default -> throw new IllegalArgumentException(method);
        };
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
