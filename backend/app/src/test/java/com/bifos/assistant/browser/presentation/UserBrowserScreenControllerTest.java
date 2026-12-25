package com.bifos.assistant.browser.presentation;

import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.application.BrowserScreenCardClose;
import com.bifos.assistant.browser.application.dto.ScreenCard;
import com.bifos.assistant.browser.application.port.BrowserScreenCards;
import com.bifos.assistant.browser.application.UserBrowserLogout;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.domain.BrowserUse;
import java.time.Instant;
import java.util.UUID;
import static org.mockito.Mockito.when;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import java.util.Map;
import com.bifos.assistant.browser.application.FakeRemoteScreen;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.TestBrowserOwners;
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
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.shared.web.SseShutdown;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 로그인 화면 경로가 HTTP 경계에서 돌려주는 상태 코드를 본다. 계약은 {@code docs/features/browser/user-browser/flow.md} 의 「로그인 화면」 이다.
 *
 * <p>요청자는 인증 필터가 채우는 것과 같은 보안 문맥으로 넣는다. 서비스는 실제 DB 와 대역 proxy, 대역 화면 서비스 로 돈다.
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class UserBrowserScreenControllerTest {

    private static final CurrentUser OWNER = new CurrentUser(311L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private static final UUID CARD = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    /** 화면에 친 비밀번호를 흉내 내는 합성 값이다. 어느 로그와 응답에도 이 값이 나오면 안 된다. */
    private static final String SECRET = "pw-SYNTH-7f3a9c";
    private static final CurrentUser OTHER = new CurrentUser(312L, "other@example.com", "남", 1L, UserRole.ADMIN);

    @Autowired
    UserBrowserRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    private final FakeRemoteScreen remote = new FakeRemoteScreen();
    private BrowserScreens screens;
    private final BrowserScreenCards cards = mock(BrowserScreenCards.class);
    private UserBrowserRevival revival;


    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM user_browser");
        signIn(OWNER);
    }


    @AfterEach
    void tearDown() {
        if (screens != null) {
            screens.close();
        }
        jdbc.update("DELETE FROM user_browser");
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("화면 스트림은 지금 화면, 주인, 프레임, 확인 창과 닫힘을 계약대로 보내고 옛 tabs 와 hold 사건은 보내지 않으며 입력은 204 다")
    void opensScreenAndAcceptsInput() throws Exception {
        MockMvc mvc = mvc(true);
        startBrowser();

        MvcResult opened = mvc.perform(get("/api/v1/browser/screen").param("handoffId", CARD.toString()))
            .andExpect(request().asyncStarted())
            .andReturn();
        input(mvc, "{\"type\":\"text\",\"text\":\"안녕\"}")
            .andExpect(status().isNoContent())
            .andExpect(matchesContract("browser"));
        input(mvc, "{\"type\":\"scroll\",\"action\":\"bottom\",\"text\":\"alert('secret-value')\"}")
            .andExpect(status().isNoContent())
            .andExpect(matchesContract("browser"));

        remote.frame(1, "jpeg");
        remote.emit(Map.of("type", "dialog", "generation", 1, "open", true, "kind", "alert", "message", "확인"));
        remote.emit(Map.of("type", "dialog", "generation", 1, "open", false));
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (System.nanoTime() < deadline) {
            String body = opened.getResponse().getContentAsString();
            if (body.contains("event:frame") && body.contains("event:dialog")) {
                break;
            }
            Thread.sleep(10);
        }
        screens.close();
        assertThat(opened.getResponse().getContentAsString())
            .contains("event:screen", "event:owner", "event:frame", "event:dialog", "event:closed")
            .doesNotContain("event:tabs", "event:hold");
        matchesContract("browser").match(opened);
        assertThat(remote.inputs("navigate")).as("화면을 열 때 주소를 옮기지 않는다").isEmpty();
        assertThat(remote.inputs("text").getFirst().path("text").asString()).isEqualTo("안녕");
        assertThat(remote.inputs("scroll").getFirst().path("action").asString()).isEqualTo("bottom");
        assertThat(remote.inputs("scroll").getFirst().has("text")).isFalse();
    }


    @Test
    @DisplayName("글자 입력이 받아들여져도 서비스가 거절해도 입력한 글자가 로그에 남지 않는다")
    void keepsTypedTextOutOfLogs(CapturedOutput output) throws Exception {
        MockMvc mvc = mvc(true);
        startBrowser();
        mvc.perform(get("/api/v1/browser/screen").param("handoffId", CARD.toString()))
            .andExpect(request().asyncStarted());
        Logger logger = (Logger)LoggerFactory.getLogger("com.bifos.assistant");
        Level before = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        try {
            input(mvc, "{\"type\":\"text\",\"text\":\"" + SECRET + "\"}").andExpect(status().isNoContent());
            remote.rejectInput = true;
            input(mvc, "{\"type\":\"text\",\"text\":\"" + SECRET + "\"}").andExpect(status().isNoContent());
            input(mvc, "{\"type\":\"navigate\",\"url\":\"https://example.com/?q=" + SECRET + "\"}")
                .andExpect(status().isNoContent());
        } finally {
            logger.setLevel(before);
        }

        assertThat(remote.inputs("text")).hasSize(2);
        assertThat(output.getAll()).doesNotContain(SECRET);
    }


    @Test
    @DisplayName("거절한 입력의 글자도 응답과 로그에 남지 않는다")
    void keepsRejectedInputOutOfLogs(CapturedOutput output) throws Exception {
        MockMvc mvc = mvc(true);
        Logger logger = (Logger)LoggerFactory.getLogger("com.bifos.assistant");
        Level before = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        try {
            String[] bodies = {
                "{\"type\":\"text\",\"text\":\"" + SECRET + "\"}",
                "{\"type\":\"text\",\"text\":\"" + SECRET + "\"",
                "{\"type\":\"" + SECRET + "\",\"text\":\"" + SECRET + "\"}",
                "{\"type\":\"text\",\"text\":\"" + SECRET.repeat(100) + "\"}",
                "{\"type\":\"text\",\"text\":" + SECRET + "}",
            };
            for (String body : bodies) {
                String response = input(mvc, body).andReturn().getResponse().getContentAsString();
                assertThat(response).doesNotContain(SECRET);
            }
        } finally {
            logger.setLevel(before);
        }

        assertThat(output.getAll()).doesNotContain(SECRET);
    }


    @Test
    @DisplayName("모양이 틀린 입력과 옛 탭 고르기(tab) 입력은 값을 싣지 않은 400 이다")
    void rejectsMalformedInput() throws Exception {
        MockMvc mvc = mvc(true);
        String longText = "가".repeat(501);
        String[] bodies = {
            "{\"type\":\"mouse\",\"action\":\"down\",\"x\":1.5,\"y\":0.5}",
            "{\"type\":\"mouse\",\"action\":\"down\",\"x\":0.5,\"y\":0.5,\"button\":\"right\"}",
            "{\"type\":\"wheel\",\"x\":0.5,\"y\":0.5,\"deltaY\":5000}",
            "{\"type\":\"text\",\"text\":\"" + longText + "\"}",
            "{\"type\":\"text\",\"text\":\"\"}",
            "{\"type\":\"navigate\",\"url\":\"javascript:alert('secret-value')\"}",
            "{\"type\":\"key\",\"key\":\"F5\"}",
            "{\"type\":\"tab\",\"id\":\"../browser\"}",
            // 옛 웹의 탭 고르기 입력은 이제 모르는 종류다
            "{\"type\":\"tab\",\"id\":\"T1\"}",
            "{\"type\":\"resize\",\"width\":100,\"height\":800}",
            "{\"type\":\"evaluate\",\"text\":\"secret-value\"}",
            "{\"type\":\"scroll\",\"action\":\"secret-value\"}",
            "{\"type\":\"scroll\"}",
            "{\"type\":\"dialog\",\"action\":\"secret-value\"}",
            "{\"type\":\"dialog\"}",
            "{\"type\":\"touch\"}",
            "{\"type\":\"text\",\"text\":secret-value}",
            "{\"type\":\"mouse\",\"action\":\"down\",\"x\":\"secret-value\",\"y\":0.5}",
            "",
        };
        for (String body : bodies) {
            MvcResult result = input(mvc, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(matchesContract("browser"))
                .andReturn();
            assertThat(result.getResponse().getContentAsString())
                .doesNotContain("secret-value")
                .doesNotContain(longText);
        }
    }


    @Test
    @DisplayName("본문이 8KB 를 넘으면 값을 싣지 않은 400 이다")
    void rejectsOversizedInput() throws Exception {
        String body = "{\"type\":\"text\",\"text\":\"secret-value\"" + " ".repeat(8 * 1024) + "}";

        MvcResult result = input(mvc(true), body)
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(matchesContract("browser"))
            .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain("secret-value");
    }


    @Test
    @DisplayName("SSE 만 받는 요청도 기능 꺼짐과 열 수 없는 카드는 JSON 본문의 code 로 받는다")
    void returnsJsonErrorsToEventStreamRequests() throws Exception {
        mvc(false)
            .perform(get("/api/v1/browser/screen").param("handoffId", CARD.toString()).accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("BROWSER_DISABLED"))
            .andExpect(matchesContract("browser"));
        screens.close();

        mvc(true)
            .perform(get("/api/v1/browser/screen").param("handoffId", CARD.toString()).accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BROWSER_SCREEN_CLOSED"))
            .andExpect(matchesContract("browser"));
    }


    @Test
    @DisplayName("열린 화면이 없으면 입력은 409 BROWSER_SCREEN_CLOSED 다")
    void rejectsInputWithoutScreen() throws Exception {
        input(mvc(true), "{\"type\":\"reload\"}")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BROWSER_SCREEN_CLOSED"))
            .andExpect(matchesContract("browser"));
    }


    @Test
    @DisplayName("기능이 꺼져 있으면 화면 열기와 입력 모두 503 이다")
    void rejectsWhenDisabled() throws Exception {
        MockMvc mvc = mvc(false);

        mvc.perform(get("/api/v1/browser/screen").param("handoffId", CARD.toString()))
            .andExpect(status().isServiceUnavailable())
            .andExpect(matchesContract("browser"));
        input(mvc, "{\"type\":\"reload\"}")
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("BROWSER_DISABLED"))
            .andExpect(matchesContract("browser"));
    }


    @Test
    @DisplayName("입력은 요청자의 화면에만 닿고 남의 화면에는 닿지 않는다")
    void doesNotReachOthersScreen() throws Exception {
        MockMvc mvc = mvc(true);
        startBrowser();
        mvc.perform(get("/api/v1/browser/screen").param("handoffId", CARD.toString())).andExpect(request().asyncStarted());

        signIn(OTHER);
        input(mvc, "{\"type\":\"reload\"}")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BROWSER_SCREEN_CLOSED"))
            .andExpect(matchesContract("browser"));

        assertThat(remote.inputs("reload")).isEmpty();
    }


    @Test
    @DisplayName("남의 카드이거나 없는 카드이면 화면을 열지 않고 409 BROWSER_SCREEN_CLOSED 다")
    void rejectsCardsThatAreNotMine() throws Exception {
        MockMvc mvc = mvc(true);
        startBrowser();

        openScreen(mvc, UUID.randomUUID()).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BROWSER_SCREEN_CLOSED"))
            .andExpect(matchesContract("browser"));
        signIn(OTHER);
        openScreen(mvc, CARD).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BROWSER_SCREEN_CLOSED"))
            .andExpect(matchesContract("browser"));

        assertThat(remote.connected).isNull();
    }


    @Test
    @DisplayName("카드를 띄운 뒤 브라우저가 꺼졌거나 다시 켜졌으면 새로 켜지 않고 409 BROWSER_SCREEN_CLOSED 다")
    void rejectsCardsOfStoppedBrowser() throws Exception {
        MockMvc mvc = mvc(true);
        Long id = UserBrowserServiceTestFactory.seat(repository, OWNER.id());
        card(Instant.now());

        openScreen(mvc, CARD).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BROWSER_SCREEN_CLOSED"))
            .andExpect(matchesContract("browser"));
        assertThat(repository.findById(id).orElseThrow().status()).isEqualTo(UserBrowserStatus.STOPPED);

        revival.ensureUsable(browser(OWNER.id()), BrowserUse.AUTOMATION);
        card(Instant.now().minus(Duration.ofMinutes(5)));
        openScreen(mvc, CARD).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BROWSER_SCREEN_CLOSED"))
            .andExpect(matchesContract("browser"));
        assertThat(remote.connected).isNull();
    }


    @Test
    @DisplayName("카드 번호가 없으면 화면도 입력도 400 이다")
    void requiresCard() throws Exception {
        MockMvc mvc = mvc(true);

        mvc.perform(get("/api/v1/browser/screen")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/browser/screen/input").contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"reload\"}"))
            .andExpect(status().isBadRequest());
    }


    @Test
    @DisplayName("카드 번호로 연 화면은 같은 카드 번호의 입력만 받고, 다른 카드의 입력은 닫힌 화면으로 답한다")
    void acceptsInputOnlyFromItsCard() throws Exception {
        MockMvc mvc = mvc(true);
        startBrowser();
        openScreen(mvc, CARD).andExpect(request().asyncStarted());

        cardInput(mvc, UUID.randomUUID()).andExpect(status().isConflict()).andExpect(matchesContract("browser"));
        assertThat(remote.inputs("reload")).isEmpty();

        cardInput(mvc, CARD).andExpect(status().isNoContent()).andExpect(matchesContract("browser"));
        assertThat(remote.inputs("reload")).hasSize(1);
    }


    @Test
    @DisplayName("한 사용자의 두 일이 카드를 띄웠으면 한 카드의 입력은 그 카드의 화면을 열기 전에는 다른 일의 화면으로 가지 않는다")
    void inputNeverReachesOtherWork() throws Exception {
        MockMvc mvc = mvc(true);
        startBrowser();
        UUID other = UUID.randomUUID();
        when(cards.find(OWNER.id(), other)).thenReturn(Optional.of(new ScreenCard(browser(OWNER.id(), "turn:2"), Instant.now().plusSeconds(1))));
        openScreen(mvc, CARD).andExpect(request().asyncStarted());

        cardInput(mvc, other).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BROWSER_SCREEN_CLOSED"));

        assertThat(remote.inputs("reload")).isEmpty();
    }


    @Test
    @DisplayName("화면을 연 뒤 카드가 끝나면 열린 화면이 남아 있어도 다음 입력을 브라우저로 보내지 않는다")
    void rejectsInputAfterCardEnds() throws Exception {
        MockMvc mvc = mvc(true);
        startBrowser();
        openScreen(mvc, CARD).andExpect(request().asyncStarted());
        cardInput(mvc, CARD).andExpect(status().isNoContent());

        when(cards.find(OWNER.id(), CARD)).thenReturn(Optional.empty());

        cardInput(mvc, CARD).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BROWSER_SCREEN_CLOSED"))
            .andExpect(matchesContract("browser"));
        assertThat(remote.inputs("reload")).as("카드가 열려 있을 때의 입력 하나뿐이다").hasSize(1);
    }


    @Test
    @DisplayName("카드가 끝나면 이미 열린 화면을 닫고, 아직 열린 카드의 화면은 그대로 둔다")
    void closesOpenScreenWhenCardEnds() throws Exception {
        MockMvc mvc = mvc(true);
        startBrowser();
        MvcResult opened = openScreen(mvc, CARD).andExpect(request().asyncStarted()).andReturn();
        BrowserScreenCardClose close = new BrowserScreenCardClose(screens, cards);

        close.onOwnerChanged(new BrowserOwnerChanged(browser(OWNER.id())));
        cardInput(mvc, CARD).andExpect(status().isNoContent());

        when(cards.find(OWNER.id(), CARD)).thenReturn(Optional.empty());
        close.onOwnerChanged(new BrowserOwnerChanged(browser(OWNER.id())));

        assertThat(opened.getResponse().getContentAsString()).contains("event:closed");
    }


    private static ResultActions cardInput(MockMvc mvc, UUID card) throws Exception {
        return mvc.perform(post("/api/v1/browser/screen/input").param("handoffId", card.toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"type\":\"reload\"}"));
    }


    private static ResultActions openScreen(MockMvc mvc, UUID card) throws Exception {
        return mvc.perform(get("/api/v1/browser/screen").param("handoffId", card.toString()));
    }


    /** 자리를 배정해 브라우저를 켜고, 그 뒤에 띄운 카드가 그 화면을 가리키게 한다. */
    private void startBrowser() {
        UserBrowserServiceTestFactory.seat(repository, OWNER.id());
        revival.ensureUsable(browser(OWNER.id()), BrowserUse.AUTOMATION);
        card(Instant.now().plusSeconds(1));
    }


    private void card(Instant openedAt) {
        when(cards.find(OWNER.id(), CARD)).thenReturn(Optional.of(new ScreenCard(browser(OWNER.id()), openedAt)));
    }


    private ResultActions input(MockMvc mvc, String body) throws Exception {
        return mvc.perform(post("/api/v1/browser/screen/input").param("handoffId", CARD.toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
    }


    private MockMvc mvc(boolean enabled) {
        screens = new BrowserScreens(remote, new VirtualThreadBackgroundTasks(), new BrowserUsage(), new BrowserAgentTabs(), TestBrowserOwners.human(), LiveProperties.fixed(BrowserProperties.class, properties(enabled)));
        BrowserRuntime runtime = runtime();
        UserBrowserService service = UserBrowserServiceTestFactory.create(
            repository,
            runtime,
            profiles(),
            address -> true,
            LiveProperties.fixed(BrowserProperties.class, properties(enabled)),
            Clock.systemUTC(),
            screens);
        revival = UserBrowserServiceTestFactory.revival(service, repository, runtime);
        return MockMvcBuilders.standaloneSetup(new UserBrowserController(
            service, mock(UserBrowserLogout.class), new CurrentUserProvider(), mock(BrowserAgentControl.class), new SseShutdown(), revival, TestBrowserOwners.nobody(), cards))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }


    /** 컨테이너를 늘 켜진 것으로 보는 대역 proxy 다. */
    private static BrowserRuntime runtime() {
        return new BrowserRuntime() {
            @Override
            public String create(String profileKey) {
                return "c1";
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
                // 대역은 지운 것으로 본다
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
}
