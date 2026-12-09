package com.bifos.assistant.browser.presentation;

import com.bifos.assistant.browser.application.BrowserCurrentScreen;
import com.bifos.assistant.browser.application.TestBrowserOwners;
import com.bifos.assistant.browser.lock.application.BrowserHandovers;
import com.bifos.assistant.shared.error.ApiException;
import org.springframework.http.MediaType;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import com.bifos.assistant.admin.browser.presentation.UserBrowserAdminController;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeCdp;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.UserBrowserServiceTestFactory;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.RuntimeContainer;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.shared.web.SseShutdown;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.application.GroupSettingStore;
import com.bifos.assistant.user.application.UserDisplayNameService;
import java.net.URI;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 내 브라우저 경로와 관리자 경로가 HTTP 경계에서 돌려주는 상태 코드와 응답 모양을 본다. 계약은 {@code docs/features/browser/user-browser/flow.md} 의
 * 「API(사용자 브라우저)」 다.
 *
 * <p>요청자는 인증 필터가 채우는 것과 같은 보안 문맥으로 넣는다. 서비스는 실제 DB 와 대역 proxy 로 돈다.
 */
@BackendIntegrationTest
class UserBrowserControllerTest {

    // 다른 테스트가 남긴 자동 번호 사용자와 겹치지 않게 큰 번호를 쓴다
    private static final CurrentUser MEMBER = new CurrentUser(930_301L, "kid@example.com", "아이", 1L, UserRole.MEMBER);
    private static final CurrentUser ADMIN = new CurrentUser(302L, "dad@example.com", "아빠", 1L, UserRole.ADMIN);

    @Autowired
    UserBrowserRepository repository;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    GroupSettingStore groupSettings;

    @Autowired
    BrowserSiteBlocks siteBlocks;

    private final List<String> containers = new ArrayList<>();


    @BeforeEach
    void setUp() {
        jdbc.update("INSERT INTO app_user (id, email, display_name, group_id, role, created_at) VALUES (?, ?, ?, ?, 'MEMBER', CURRENT_TIMESTAMP)",
            MEMBER.id(), MEMBER.email(), "아이", MEMBER.groupId());
        jdbc.update("DELETE FROM user_browser");
        jdbc.update("DELETE FROM group_setting WHERE setting_key IN ('BROWSER_AGENT_CONTROL', 'BROWSER_BLOCKED_SITES')");
        containers.clear();
        signIn(MEMBER);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM app_user WHERE id = ?", MEMBER.id());
        jdbc.update("DELETE FROM user_browser");
        jdbc.update("DELETE FROM group_setting WHERE setting_key IN ('BROWSER_AGENT_CONTROL', 'BROWSER_BLOCKED_SITES')");
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("만들고 켜고 끄고 지우는 동안 상태와 유휴 시간을 돌려준다")
    void createsStartsStopsAndDeletes() throws Exception {
        MockMvc mvc = mvc(true);

        mvc.perform(get("/api/v1/browser"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(true))
            .andExpect(jsonPath("$.exists").value(false))
            .andExpect(jsonPath("$.idleTimeoutSeconds").value(600))
            .andExpect(matchesContract("browser"));
        mvc.perform(post("/api/v1/browser"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.exists").value(true))
            .andExpect(jsonPath("$.status").value("STOPPED"))
            .andExpect(jsonPath("$.lastError").isEmpty())
            .andExpect(matchesContract("browser"));
        mvc.perform(post("/api/v1/browser"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value(ErrorCode.BROWSER_EXISTS.name()))
            .andExpect(matchesContract("browser"));
        mvc.perform(post("/api/v1/browser/start"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("RUNNING"))
            .andExpect(jsonPath("$.startedAt").isNotEmpty())
            .andExpect(jsonPath("$.lastActiveAt").isNotEmpty())
            .andExpect(matchesContract("browser"));
        mvc.perform(get("/api/v1/browser"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("RUNNING"))
            .andExpect(matchesContract("browser"));
        mvc.perform(post("/api/v1/browser/stop"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("STOPPED"))
            .andExpect(matchesContract("browser"));
        mvc.perform(delete("/api/v1/browser")).andExpect(status().isNoContent())
            .andExpect(matchesContract("browser"));
        mvc.perform(get("/api/v1/browser")).andExpect(jsonPath("$.exists").value(false))
            .andExpect(matchesContract("browser"));
        mvc.perform(post("/api/v1/browser/start"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value(ErrorCode.BROWSER_NOT_FOUND.name()))
            .andExpect(matchesContract("browser"));
    }


    @Test
    @DisplayName("직접 할게요는 대화 번호를 넘겨 잠그고, 돌려주기는 멈춘 일의 카드 번호를 함께 넘길 수 있다. 승인한 실행 중이면 409, 대화 번호 모양이 틀리면 400 이다")
    void takesOverAndGivesBack() throws Exception {
        MockMvc mvc = mvc(true);

        mvc.perform(post("/api/v1/browser/takeover").contentType(MediaType.APPLICATION_JSON)
            .content("{\"conversationId\":\"conv-1\"}")).andExpect(status().isNoContent())
            .andExpect(matchesContract("browser"));
        verify(holds).takeOver(MEMBER.id(), "conv-1");
        mvc.perform(post("/api/v1/browser/takeover")).andExpect(status().isNoContent())
            .andExpect(matchesContract("browser"));
        verify(holds).takeOver(MEMBER.id(), null);
        mvc.perform(post("/api/v1/browser/give-back")).andExpect(status().isNoContent())
            .andExpect(matchesContract("browser"));
        verify(holds).giveBack(MEMBER.id(), null);
        UUID card = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
        mvc.perform(post("/api/v1/browser/give-back").contentType(MediaType.APPLICATION_JSON)
            .content("{\"handoffId\":\"" + card + "\"}")).andExpect(status().isNoContent())
            .andExpect(matchesContract("browser"));
        verify(holds).giveBack(MEMBER.id(), card);

        mvc.perform(post("/api/v1/browser/takeover").contentType(MediaType.APPLICATION_JSON)
            .content("{\"conversationId\":\"../x\"}")).andExpect(status().isBadRequest())
            .andExpect(matchesContract("browser"));
        doThrow(new ApiException(ErrorCode.BROWSER_APPROVAL_RUNNING, "running")).when(holds).takeOver(MEMBER.id(), "conv-2");
        mvc.perform(post("/api/v1/browser/takeover").contentType(MediaType.APPLICATION_JSON)
            .content("{\"conversationId\":\"conv-2\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BROWSER_APPROVAL_RUNNING"))
            .andExpect(matchesContract("browser"));
        mvc(false).perform(post("/api/v1/browser/give-back")).andExpect(status().isServiceUnavailable())
            .andExpect(matchesContract("browser"));
    }


    @Test
    @DisplayName("기능이 꺼져 있으면 GET 은 200 으로 enabled 만 주고 쓰기는 503 이다")
    void answersDisabledFeature() throws Exception {
        MockMvc mvc = mvc(false);

        mvc.perform(get("/api/v1/browser"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(false))
            .andExpect(jsonPath("$.exists").doesNotExist())
            .andExpect(jsonPath("$.status").doesNotExist())
            .andExpect(matchesContract("browser"));
        mvc.perform(post("/api/v1/browser"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value(ErrorCode.BROWSER_DISABLED.name()))
            .andExpect(matchesContract("browser"));
        mvc.perform(post("/api/v1/browser/start")).andExpect(status().isServiceUnavailable())
            .andExpect(matchesContract("browser"));
    }


    @Test
    @DisplayName("에이전트 조작 스위치는 처음에 켜져 있고 사용자가 켜고 끈다. 관리자가 끄면 켜기는 409 이고 끄기는 되며, 사용자가 켜 둔 값은 남는다")
    void togglesAgentControl() throws Exception {
        MockMvc mvc = mvc(true);
        mvc.perform(put("/api/v1/browser/agent-control").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.exists").value(false))
            .andExpect(jsonPath("$.agentControl.enabled").value(true))
            .andExpect(matchesContract("browser"));
        mvc.perform(post("/api/v1/browser")).andExpect(status().isOk())
            .andExpect(jsonPath("$.agentControl.enabled").value(true))
            .andExpect(jsonPath("$.agentControl.adminAllowed").value(true))
            .andExpect(jsonPath("$.owner.owner").value("NONE"))
            .andExpect(jsonPath("$.owner.human").doesNotExist())
            .andExpect(matchesContract("browser"));

        mvc.perform(put("/api/v1/browser/agent-control").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.agentControl.enabled").value(true))
            .andExpect(matchesContract("browser"));
        mvc.perform(put("/api/v1/browser/agent-control").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(matchesContract("browser"));

        signIn(ADMIN);
        mvc.perform(get("/api/v1/admin/browsers/agent-control")).andExpect(matchesContract("admin")).andExpect(jsonPath("$.enabled").value(true));
        mvc.perform(put("/api/v1/admin/browsers/agent-control").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(false));

        signIn(MEMBER);
        mvc.perform(get("/api/v1/browser"))
            .andExpect(jsonPath("$.agentControl.enabled").value(true))
            .andExpect(jsonPath("$.agentControl.adminAllowed").value(false))
            .andExpect(matchesContract("browser"));
        mvc.perform(put("/api/v1/browser/agent-control").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.agentControl.enabled").value(false))
            .andExpect(matchesContract("browser"));
        mvc.perform(put("/api/v1/browser/agent-control").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value(ErrorCode.BROWSER_AGENT_CONTROL_OFF.name()))
            .andExpect(matchesContract("browser"));
    }


    @Test
    @DisplayName("관리자가 더한 막는 사이트는 호스트로 바꿔 저장하고, 맞지 않는 항목이 있으면 아무것도 바꾸지 않는다")
    void letsAdminReplaceBlockedSites() throws Exception {
        MockMvc mvc = mvc(true);
        signIn(ADMIN);

        mvc.perform(get("/api/v1/admin/browsers/blocked-sites"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.defaults").isEmpty())
            .andExpect(jsonPath("$.sites.length()").value(0))
            .andExpect(jsonPath("$.readable").value(true));
        mvc.perform(put("/api/v1/admin/browsers/blocked-sites").contentType(MediaType.APPLICATION_JSON)
            .content("{\"sites\":[\"https://Shop.Example.com/cart?x=1\",\"*.games.example\",\"shop.example.com\"]}"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sites.length()").value(2))
            .andExpect(jsonPath("$.sites[0]").value("games.example"))
            .andExpect(jsonPath("$.sites[1]").value("shop.example.com"));
        mvc.perform(put("/api/v1/admin/browsers/blocked-sites").contentType(MediaType.APPLICATION_JSON)
            .content("{\"sites\":[\"ok.example\",\"localhost\"]}"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(ErrorCode.BROWSER_BLOCKED_SITE_INVALID.name()));
        mvc.perform(get("/api/v1/admin/browsers/blocked-sites")).andExpect(matchesContract("admin")).andExpect(jsonPath("$.sites.length()").value(2));
        groupSettings.write(ADMIN.groupId(), "BROWSER_BLOCKED_SITES", "{\"version\":9}");
        mvc.perform(get("/api/v1/admin/browsers/blocked-sites"))
            .andExpect(matchesContract("admin"))
            .andExpect(jsonPath("$.readable").value(false))
            .andExpect(jsonPath("$.sites.length()").value(0));

        signIn(MEMBER);
        mvc.perform(get("/api/v1/admin/browsers/blocked-sites")).andExpect(matchesContract("admin")).andExpect(status().isForbidden());
    }


    @Test
    @DisplayName("일반 사용자는 관리자 경로에서 403 이다")
    void forbidsAdminPathsToMember() throws Exception {
        MockMvc mvc = mvc(true);

        mvc.perform(get("/api/v1/admin/browsers"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.name()));
        mvc.perform(post("/api/v1/admin/browsers/1/stop")).andExpect(matchesContract("admin")).andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/admin/browsers/1")).andExpect(matchesContract("admin")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/browsers/agent-control")).andExpect(matchesContract("admin")).andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/admin/browsers/agent-control").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isForbidden());
    }


    @Test
    @DisplayName("관리자는 모든 브라우저를 사용자 이름과 함께 보고 번호로 끄고 지운다")
    void letsAdminListStopAndDelete() throws Exception {
        MockMvc mvc = mvc(true);
        mvc.perform(post("/api/v1/browser"));
        mvc.perform(post("/api/v1/browser/start"));
        Long id = repository.findByUserId(MEMBER.id()).orElseThrow().id();
        signIn(ADMIN);

        mvc.perform(get("/api/v1/admin/browsers"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(id))
            .andExpect(jsonPath("$[0].userId").value(MEMBER.id()))
            .andExpect(jsonPath("$[0].userName").value("아이"))
            .andExpect(jsonPath("$[0].status").value("RUNNING"))
            .andExpect(jsonPath("$[0].containerId").doesNotExist())
            .andExpect(jsonPath("$[0].profileKey").doesNotExist());
        mvc.perform(post("/api/v1/admin/browsers/" + id + "/stop"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("STOPPED"));
        mvc.perform(delete("/api/v1/admin/browsers/" + id)).andExpect(matchesContract("admin")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/admin/browsers"))
            .andExpect(matchesContract("admin"))
            .andExpect(jsonPath("$.length()").value(0));
    }


    private final BrowserHandovers holds = mock(BrowserHandovers.class);


    private MockMvc mvc(boolean enabled) {
        BrowserRuntime runtime = runtime();
        UserBrowserService service = UserBrowserServiceTestFactory.create(
            repository,
            runtime,
            profiles(),
            address -> true,
            LiveProperties.fixed(BrowserProperties.class, properties(enabled)),
            Clock.systemUTC(),
            new BrowserScreens(
                new FakeCdp(),
                new FakeCdp(),
                new BrowserUsage(),
                new BrowserAgentTabs(new FakeCdp(), Clock.systemUTC()), TestBrowserOwners.nobody(),
                LiveProperties.fixed(BrowserProperties.class, properties(enabled)), new BrowserCurrentScreen(new FakeCdp(), new FakeCdp())));
        CurrentUserProvider currentUser = new CurrentUserProvider();
        UserDisplayNameService names = mock(UserDisplayNameService.class);
        when(names.find(MEMBER.id())).thenReturn("아이");
        BrowserAgentControl control = new BrowserAgentControl(service, users, groupSettings, Clock.systemUTC(), transactions);
        return MockMvcBuilders.standaloneSetup(
            new UserBrowserController(
                service,
                currentUser,
                holds,
                control,
                new SseShutdown(),
                UserBrowserServiceTestFactory.revival(service, repository, runtime, mock(BrowserHumanHold.class)),
                TestBrowserOwners.nobody()),
            new UserBrowserAdminController(service, names, currentUser, control, siteBlocks))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }


    /** 만든 컨테이너 번호만 기억하는 대역 proxy 다. 켜기와 끄기의 순서는 서비스 검사가 본다. */
    private BrowserRuntime runtime() {
        return new BrowserRuntime() {
            @Override
            public String create(String profileKey) {
                containers.add("c" + containers.size());
                return containers.get(containers.size() - 1);
            }


            @Override
            public void start(String containerId) {
                // 대역은 켜진 것으로 본다
            }


            @Override
            public void stop(String containerId) {
                // 대역은 멈춘 것으로 본다
            }


            @Override
            public void remove(String containerId) {
                containers.remove(containerId);
            }


            @Override
            public Optional<URI> cdpAddress(String containerId) {
                return Optional.of(URI.create("http://192.0.2.10:9999"));
            }


            @Override
            public OptionalInt exitCode(String containerId) {
                return OptionalInt.empty();
            }


            @Override
            public List<RuntimeContainer> list() {
                return List.of();
            }
        };
    }


    private static BrowserProfileStore profiles() {
        return new NoopBrowserProfileStore() {
            @Override
            public void ensure(String profileKey) {
                // 검사는 디렉터리를 만들지 않는다
            }


            @Override
            public void delete(String profileKey) {
                // 검사는 디렉터리를 만들지 않는다
            }
        };
    }


    private static BrowserProperties properties(boolean enabled) {
        return new BrowserProperties(
            enabled,
            "https://browser-proxy.example.test",
            "example/browser:test",
            "example-browser",
            9999,
            "build/unused",
            "/example/browser-profiles",
            "/example/profile",
            512,
            1.0,
            256,
            128,
            2,
            Duration.ofMinutes(10),
            Duration.ofMillis(100),
            Duration.ofMinutes(30),
            Duration.ofMinutes(30),
            null,
            null, null);
    }
}
