package com.bifos.assistant.browser.presentation;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import java.time.Instant;
import java.util.UUID;
import com.bifos.assistant.browser.application.dto.ScreenCard;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.application.UserBrowserLogout;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.port.BrowserScreenCards;
import com.bifos.assistant.browser.application.port.BrowserPayments;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.domain.BrowserUse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.assertj.core.api.Assertions.assertThat;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.application.FakeRemoteScreen;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import com.bifos.assistant.browser.application.TestBrowserOwners;
import org.springframework.http.MediaType;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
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
import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.BrowserUsage;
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

    private final List<String> containers = new ArrayList<>();
    private final BrowserPayments payments = mock(BrowserPayments.class);
    private final BrowserOwnership owners = TestBrowserOwners.nobody();
    private final BrowserScreenCards cards = mock(BrowserScreenCards.class);
    private UserBrowserRevival revival;


    @BeforeEach
    void setUp() {
        jdbc.update("INSERT INTO app_user (id, email, display_name, group_id, role, created_at) VALUES (?, ?, ?, ?, 'MEMBER', CURRENT_TIMESTAMP)",
            MEMBER.id(), MEMBER.email(), "아이", MEMBER.groupId());
        jdbc.update("DELETE FROM user_browser");
        jdbc.update("DELETE FROM group_setting WHERE setting_key = 'BROWSER_AGENT_CONTROL'");
        containers.clear();
        signIn(MEMBER);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM app_user WHERE id = ?", MEMBER.id());
        jdbc.update("DELETE FROM user_browser");
        jdbc.update("DELETE FROM group_setting WHERE setting_key = 'BROWSER_AGENT_CONTROL'");
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("브라우저를 쓴 적이 있는지와 유휴 시간을 돌려주고, 모든 사이트에서 로그아웃하면 모든 자리를 비운다")
    void showsUseAndLogsOut() throws Exception {
        MockMvc mvc = mvc(true);

        mvc.perform(get("/api/v1/browser"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(true))
            .andExpect(jsonPath("$.exists").value(false))
            .andExpect(jsonPath("$.idleTimeoutSeconds").value(600))
            .andExpect(matchesContract("browser"));
        startBrowser();
        UserBrowserServiceTestFactory.seat(repository, browser(MEMBER.id(), "turn:2"), 2);
        mvc.perform(get("/api/v1/browser"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.exists").value(true))
            .andExpect(matchesContract("browser"));

        mvc.perform(delete("/api/v1/browser")).andExpect(status().isNoContent())
            .andExpect(matchesContract("browser"));

        assertThat(repository.findByUserIdOrderBySeatNoAsc(MEMBER.id())).allSatisfy(seat -> {
            assertThat(seat.key()).isEmpty();
            assertThat(seat.status()).isEqualTo(UserBrowserStatus.STOPPED);
        });
        assertThat(containers).isEmpty();
    }


    @Test
    @DisplayName("구매를 제출하거나 결제 인증을 기다리는 동안에는 로그아웃을 409 로 거절하고 어느 브라우저도 끄지 않는다")
    void refusesLogoutWhilePaying() throws Exception {
        MockMvc mvc = mvc(true);
        startBrowser();
        when(payments.paying(MEMBER.id())).thenReturn(true);

        mvc.perform(delete("/api/v1/browser"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value(ErrorCode.BROWSER_APPROVAL_RUNNING.name()))
            .andExpect(matchesContract("browser"));

        assertThat(repository.find(browser(MEMBER.id())).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("기능이 꺼져 있으면 GET 은 200 으로 enabled 만 주고 쓰기는 503 이다")
    void answersDisabledFeature() throws Exception {
        MockMvc mvc = mvc(false);

        mvc.perform(get("/api/v1/browser"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(false))
            .andExpect(jsonPath("$.exists").doesNotExist())
            .andExpect(matchesContract("browser"));
        mvc.perform(delete("/api/v1/browser"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value(ErrorCode.BROWSER_DISABLED.name()))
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
        mvc.perform(get("/api/v1/browser")).andExpect(status().isOk())
            .andExpect(jsonPath("$.agentControl.enabled").value(true))
            .andExpect(jsonPath("$.agentControl.adminAllowed").value(true))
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
        Long id = startBrowser();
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


    @Test
    @DisplayName("카드의 화면을 열면 카드 종류와 상관없이 그 카드를 띄운 일의 브라우저를 사람이 쓰기 시작했다고 먼저 남긴다")
    void openingScreenMarksHumanActivity() throws Exception {
        MockMvc mvc = mvc(true);
        UUID handoffId = openCard();

        mvc.perform(get("/api/v1/browser/screen").param("handoffId", handoffId.toString())).andExpect(status().isOk());

        verify(owners).screenOpened(browser(MEMBER.id()));
    }


    @Test
    @DisplayName("연결이 끊겨 웹이 스스로 다시 이은 화면은 사람이 연 것으로 세지 않아 비서의 차례를 빼앗지 않는다")
    void reconnectingScreenIsNotHumanActivity() throws Exception {
        MockMvc mvc = mvc(true);
        UUID handoffId = openCard();

        mvc.perform(get("/api/v1/browser/screen").param("handoffId", handoffId.toString()).param("reconnect", "true")).andExpect(status().isOk());

        verify(owners, never()).screenOpened(any());
    }


    /** 켜진 브라우저의 화면을 가리키는 카드를 띄운다. */
    private UUID openCard() {
        startBrowser();
        UUID handoffId = UUID.randomUUID();
        when(cards.find(MEMBER.id(), handoffId)).thenReturn(Optional.of(new ScreenCard(browser(MEMBER.id()), Instant.now().plusSeconds(1))));
        return handoffId;
    }


    /** 그 일에 자리를 배정하고 브라우저를 켠 뒤 그 번호를 돌려준다. */
    private Long startBrowser() {
        Long id = UserBrowserServiceTestFactory.seat(repository, MEMBER.id());
        revival.ensureUsable(browser(MEMBER.id()), BrowserUse.AUTOMATION);
        return id;
    }


    private MockMvc mvc(boolean enabled) {
        BrowserRuntime runtime = runtime();
        UserBrowserService service = UserBrowserServiceTestFactory.create(
            repository,
            runtime,
            profiles(),
            address -> true,
            LiveProperties.fixed(BrowserProperties.class, properties(enabled)),
            Clock.systemUTC(),
            new BrowserScreens(new FakeRemoteScreen(), new VirtualThreadBackgroundTasks(), new BrowserUsage(),
                new BrowserAgentTabs(), TestBrowserOwners.nobody(),
                LiveProperties.fixed(BrowserProperties.class, properties(enabled))));
        revival = UserBrowserServiceTestFactory.revival(service, repository, runtime);
        CurrentUserProvider currentUser = new CurrentUserProvider();
        UserDisplayNameService names = mock(UserDisplayNameService.class);
        when(names.find(MEMBER.id())).thenReturn("아이");
        BrowserAgentControl control = new BrowserAgentControl(service, users, groupSettings, Clock.systemUTC(), transactions);
        return MockMvcBuilders.standaloneSetup(
            new UserBrowserController(
                service,
                new UserBrowserLogout(repository, service, profiles(), turns(), payments),
                currentUser,
                control,
                new SseShutdown(),
                revival,
                owners,
                cards),
            new UserBrowserAdminController(service, names, currentUser, control))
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
            public Optional<String> image(String containerId) {
                return Optional.empty();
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
            null, Duration.ofSeconds(10), 4, null);
    }


    /** 로그아웃하는 일을 바로 부르는 차례 줄이다. 줄의 규칙은 {@code BrowserTurnsTest} 가 본다. */
    private static BrowserTurns turns() {
        BrowserTurns turns = mock(BrowserTurns.class);
        doAnswer(call -> {
            call.getArgument(1, Runnable.class).run();
            return null;
        }).when(turns).withoutSeats(any(), any());
        return turns;
    }
}
