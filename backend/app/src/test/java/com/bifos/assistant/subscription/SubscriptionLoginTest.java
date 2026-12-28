package com.bifos.assistant.subscription;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.hermes.application.dto.ModelProviderCredentialWrite;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.dto.ModelProviderLoginPoll;
import com.bifos.assistant.hermes.application.dto.ModelProviderLoginStart;
import com.bifos.assistant.hermes.application.dto.ModelProviderVerification;
import com.bifos.assistant.hermes.application.port.HermesModelProviderCredentialClient;
import com.bifos.assistant.hermes.application.port.HermesModelProviderLoginClient;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.subscription.application.dto.AiSubscription;
import com.bifos.assistant.subscription.application.dto.SubscriptionMethod;
import com.bifos.assistant.subscription.application.service.ProviderCredentialReflector;
import com.bifos.assistant.subscription.application.service.ProviderCredentialService;
import com.bifos.assistant.subscription.application.service.SubscriptionLoginService;
import com.bifos.assistant.subscription.application.service.SubscriptionLoginWaiter;
import com.bifos.assistant.subscription.application.support.AgentCredentialLocks;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.application.support.SubscriptionLocks;
import com.bifos.assistant.subscription.config.SubscriptionProperties;
import com.bifos.assistant.subscription.domain.PendingLogin;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import com.bifos.assistant.subscription.domain.type.LoginState;
import com.bifos.assistant.subscription.infra.repository.ProviderCredentialRepository;
import com.bifos.assistant.subscription.presentation.AiSubscriptionController;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

/**
 * 버튼으로 구독을 연결하는 흐름이다(ChatGPT 와 Grok 구독 연결 스펙 REQ2 ~ REQ7, REQ11).
 *
 * <p>회사와 대시보드 plugin 의 답은 대역이 정하고, 저장과 암호화는 실제 빈으로 한다. 뒤에서 도는 기다리기는 띄우지 않고 한 번씩 직접 묻는다.
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class SubscriptionLoginTest {

    private static final String PROVIDER = "login-sub";
    private static final String LIST = "/api/v1/ai-subscriptions";
    private static final String ROW = LIST + "/" + PROVIDER;
    private static final String ACCESS = "SyntheticAccessValueForTestOnly";
    private static final String REFRESH = "SyntheticRefreshValueForTestOnly";
    private static final String DEVICE = "SyntheticDeviceValueForTestOnly";
    private static final Instant NOW = Instant.parse("2026-12-28T01:00:00Z");
    private static final ModelProviderLoginPoll APPROVED = new ModelProviderLoginPoll(ModelProviderLoginPoll.Outcome.APPROVED, ACCESS, REFRESH, 900);

    @Autowired
    ProviderCredentialStore store;

    @Autowired
    ProviderCredentialRepository credentialRows;

    @Autowired
    OwnedTextCipher cipher;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ModelOptionsService modelOptions;

    @Autowired
    AgentCredentialLocks agentLocks;

    @Autowired
    BackgroundTasks backgroundTasks;

    @Autowired
    JdbcTemplate jdbc;

    private final TestClock clock = new TestClock();
    private final ModelProviderDeclarations declarations = mock(ModelProviderDeclarations.class);
    private final ModelSettingStore settings = mock(ModelSettingStore.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final HermesModelProviderLoginClient company = mock(HermesModelProviderLoginClient.class);
    private final HermesModelProviderCredentialClient profiles = mock(HermesModelProviderCredentialClient.class);
    /** 기다리기를 띄운 횟수다. 실제로 돌리지 않는다. */
    private final List<String> watched = new ArrayList<>();
    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Long> agentIds = new ArrayList<>();
    private final List<Long> userIds = new ArrayList<>();
    private SubscriptionLoginWaiter waiter;
    private MockMvc mvc;
    private Long userId;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        userId = user();
        when(currentUser.require()).thenReturn(new CurrentUser(userId, "login@example.com", "연결", 1L, UserRole.MEMBER));
        declare("xai-device");
        offer(true);
        AtomicInteger codes = new AtomicInteger();
        when(company.start(PROVIDER)).thenAnswer(call -> new ModelProviderLoginStart(
            ModelProviderLoginStart.Outcome.STARTED, "CODE-" + codes.incrementAndGet(), "https://company.example.test/device", 5, 900, DEVICE));
        when(company.poll(PROVIDER, DEVICE)).thenReturn(APPROVED);
        when(company.verify(PROVIDER, ACCESS, "m1")).thenReturn(ModelProviderVerification.SUCCESS);
        when(profiles.putCredential(anyString(), anyString(), anyString(), anyString()))
            .thenReturn(new ModelProviderCredentialWrite(true, false, null));
        restart();
    }


    @AfterEach
    void tearDown() {
        agentIds.forEach(agents::deleteById);
        userIds.forEach(users::deleteById);
    }


    @Test
    @DisplayName("연결을 누르면 코드가 보이고, 승인하면 연결됨으로 바뀌며, 주인의 에이전트에만 접근 토큰이 가고 토큰과 내부 값은 응답, 로그, 데이터베이스에 없다")
    void connectsAfterApproval(CapturedOutput output) throws Exception {
        Agent mine = agent(userId);
        Agent shared = agent(null);
        Agent others = agent(user());

        MockHttpServletResponse response = call(post(ROW + "/login"));
        AiSubscription started = read(response, 200, AiSubscription.class);
        assertThat(started.method()).isEqualTo(SubscriptionMethod.LOGIN);
        assertThat(started.appearance().letters()).isEqualTo("G");
        assertThat(started.login().state()).isEqualTo(LoginState.WAITING);
        assertThat(started.login().userCode()).isEqualTo("CODE-1");
        assertThat(started.login().expiresAt()).isEqualTo(NOW.plusSeconds(900));
        assertThat(started.credential()).isNull();

        assertThat(ask()).isEmpty();

        String listed = call(get(LIST)).getContentAsString(StandardCharsets.UTF_8);
        AiSubscription row = row();
        assertThat(row.login()).isNull();
        assertThat(row.credential()).isEqualTo(new AiSubscription.Credential(null, NOW, CredentialState.ACTIVE, null));
        ProviderCredential saved = saved();
        assertThat(saved.accessExpiresAt()).isEqualTo(NOW.plusSeconds(900));
        assertThat(saved.refreshedAt()).isEqualTo(NOW);
        verify(profiles).putCredential(mine.hermesProfile(), PROVIDER, ACCESS, saved.revision());
        verify(profiles, times(1)).putCredential(anyString(), anyString(), anyString(), anyString());
        verify(profiles, never()).putCredential(eq(shared.hermesProfile()), anyString(), anyString(), anyString());
        verify(profiles, never()).putCredential(eq(others.hermesProfile()), anyString(), anyString(), anyString());
        for (String secret : List.of(ACCESS, REFRESH, DEVICE)) {
            assertThat(output.getAll()).doesNotContain(secret);
            assertThat(response.getContentAsString(StandardCharsets.UTF_8)).doesNotContain(secret);
            assertThat(listed).doesNotContain(secret);
            assertThat(storedJson()).doesNotContain(secret);
        }
    }


    @Test
    @DisplayName("두 탭에서 눌러도 회사에 한 번만 묻고 같은 코드를 주며, 한쪽에서 취소하면 다른 쪽에서도 사라진다")
    void sharesOneLoginBetweenTabs() throws Exception {
        List<String> codes = new ArrayList<>();
        List<Thread> tabs = new ArrayList<>();
        for (int tab = 0; tab < 2; tab++) {
            tabs.add(backgroundTasks.start("test-tab-" + tab, () -> {
                String code = codeOf(call(post(ROW + "/login")));
                synchronized (codes) {
                    codes.add(code);
                }
            }));
        }
        for (Thread tab : tabs) {
            tab.join();
        }

        assertThat(codes).containsExactly("CODE-1", "CODE-1");
        verify(company, times(1)).start(PROVIDER);
        assertThat(watched).hasSize(1);

        assertThat(call(delete(ROW + "/login")).getStatus()).isEqualTo(204);
        assertThat(row().login()).isNull();
        assertThat(storedJson()).isNull();
    }


    @Test
    @DisplayName("취소한 뒤에는 회사에 묻지 않고, 확인하는 동안 취소하면 승인된 토큰을 저장하지 않는다")
    void dropsApprovalAfterCancel() throws Exception {
        call(post(ROW + "/login"));
        String first = login().loginId();
        call(delete(ROW + "/login"));
        assertThat(waiter.ask(userId, PROVIDER, first)).isEmpty();
        verify(company, never()).poll(anyString(), anyString());

        call(post(ROW + "/login"));
        when(company.verify(PROVIDER, ACCESS, "m1")).thenAnswer(call -> {
            store.removeLogin(userId, PROVIDER);
            return ModelProviderVerification.SUCCESS;
        });
        assertThat(ask()).isEmpty();

        assertThat(storedJson()).isNull();
        verify(profiles, never()).putCredential(anyString(), anyString(), anyString(), anyString());
    }


    @Test
    @DisplayName("코드의 시간이 지나면 회사에 묻지 않고 EXPIRED 로 끝내며 암호문을 비우고, 다시 누르면 새 코드를 준다")
    void expiresAndStartsAgain() throws Exception {
        call(post(ROW + "/login"));
        clock.advance(Duration.ofMinutes(15));

        assertThat(ask()).isEmpty();

        verify(company, never()).poll(anyString(), anyString());
        assertThat(row().login().state()).isEqualTo(LoginState.EXPIRED);
        assertThat(row().login().userCode()).isNull();
        assertThat(login().sealed()).isNull();
        assertThat(codeOf(call(post(ROW + "/login")))).isEqualTo("CODE-2");
    }


    @ParameterizedTest(name = "회사의 답 {0} 은 {1}")
    @CsvSource({"DENIED, DENIED", "EXPIRED, EXPIRED", "FAILED, FAILED"})
    @DisplayName("회사가 거절하거나 끝났다고 답하면 까닭을 남기고 더 묻지 않는다")
    void endsOnRefusal(ModelProviderLoginPoll.Outcome outcome, LoginState state) {
        call(post(ROW + "/login"));
        when(company.poll(PROVIDER, DEVICE)).thenReturn(answer(outcome));

        assertThat(ask()).isEmpty();

        assertThat(login().state()).isEqualTo(state);
        assertThat(login().sealed()).isNull();
        assertThat(store.read(userId).find(PROVIDER)).isEmpty();
    }


    @Test
    @DisplayName("아직이거나 잠깐의 장애면 같은 간격으로 다시 묻고, 천천히 물으라고 하면 간격을 5초 늘려 다시 떠도 지킨다")
    void keepsAskingAtTheGivenInterval() {
        call(post(ROW + "/login"));
        for (ModelProviderLoginPoll.Outcome outcome : List.of(
            ModelProviderLoginPoll.Outcome.PENDING, ModelProviderLoginPoll.Outcome.UNAVAILABLE)) {
            when(company.poll(PROVIDER, DEVICE)).thenReturn(answer(outcome));
            assertThat(ask()).contains(Duration.ofSeconds(5));
        }
        when(company.poll(PROVIDER, DEVICE)).thenReturn(answer(ModelProviderLoginPoll.Outcome.SLOW_DOWN));

        assertThat(ask()).contains(Duration.ofSeconds(10));

        assertThat(login().intervalSeconds()).isEqualTo(10);
        assertThat(login().state()).isEqualTo(LoginState.WAITING);
    }


    @Test
    @DisplayName("Control Plane 이 다시 떠도 기다리던 로그인을 이어서 묻고, 그 뒤의 승인으로 연결된다")
    void resumesAfterRestart() {
        call(post(ROW + "/login"));
        watched.clear();
        restart();

        waiter.resumeAll();

        assertThat(watched).containsExactly("subscription-login-" + userId + "-" + PROVIDER);
        assertThat(ask()).isEmpty();
        assertThat(saved().state()).isEqualTo(CredentialState.ACTIVE);
    }


    @Test
    @DisplayName("기동 직후 연결을 누른 뒤 이어 묻기가 돌아도 같은 로그인을 묻는 일은 하나만 띄운다")
    void watchesEachLoginOnce() {
        call(post(ROW + "/login"));

        waiter.resumeAll();
        call(post(ROW + "/login"));

        assertThat(watched).hasSize(1);
        call(delete(ROW + "/login"));
        call(post(ROW + "/login"));
        assertThat(watched).hasSize(2);
    }


    @Test
    @DisplayName("Hermes 가 다시 뜨는 동안에는 로그인이 끝나지 않고, 선언을 읽지 못하면 승인을 잃지 않게 묻지 않고 기다린다")
    void survivesHermesRestart() {
        call(post(ROW + "/login"));
        when(declarations.find(PROVIDER)).thenReturn(Optional.empty());

        assertThat(ask()).contains(Duration.ofSeconds(5));

        verify(company, never()).poll(anyString(), anyString());
        declare("xai-device");
        assertThat(ask()).isEmpty();
        assertThat(saved().state()).isEqualTo(CredentialState.ACTIVE);
    }


    @ParameterizedTest(name = "첫 확인 {0}, 둘째 확인 {1} 이면 {2}")
    @CsvSource({
        "SUCCESS, , CONNECTED",
        "QUOTA, , CONNECTED",
        "MODEL_REJECTED, , CONNECTED",
        "UNAVAILABLE, , CONNECTED",
        "UNSUPPORTED, , UNSUPPORTED",
        "AUTH, SUCCESS, CONNECTED",
        "AUTH, QUOTA, CONNECTED",
        "AUTH, MODEL_REJECTED, CONNECTED",
        "AUTH, UNSUPPORTED, UNSUPPORTED",
        "AUTH, AUTH, FAILED",
        "AUTH, UNAVAILABLE, FAILED"})
    @DisplayName("승인한 뒤 확인의 답에 따라 저장하거나 토큰을 버리고 까닭을 남긴다")
    void decidesByVerification(ModelProviderVerification first, ModelProviderVerification second, String expected) {
        call(post(ROW + "/login"));
        if (second == null) {
            when(company.verify(PROVIDER, ACCESS, "m1")).thenReturn(first);
        } else {
            when(company.verify(PROVIDER, ACCESS, "m1")).thenReturn(first, second);
        }

        assertThat(ask()).isEmpty();

        verify(company, times(second == null ? 1 : 2)).verify(PROVIDER, ACCESS, "m1");
        if ("CONNECTED".equals(expected)) {
            assertThat(saved().state()).isEqualTo(CredentialState.ACTIVE);
            assertThat(store.read(userId).logins()).isEmpty();
        } else {
            assertThat(login().state()).isEqualTo(LoginState.valueOf(expected));
            assertThat(store.read(userId).find(PROVIDER)).isEmpty();
        }
    }


    @Test
    @DisplayName("첫 확인이 토큰 거절이고 둘째 확인을 부르지도 못하면 저장하지 않고 실패로 알린다")
    void failsWhenSecondVerificationCannotBeCalled() {
        call(post(ROW + "/login"));
        when(company.verify(PROVIDER, ACCESS, "m1"))
            .thenReturn(ModelProviderVerification.AUTH)
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        assertThat(ask()).isEmpty();

        assertThat(login().state()).isEqualTo(LoginState.FAILED);
        assertThat(store.read(userId).find(PROVIDER)).isEmpty();
    }


    @Test
    @DisplayName("다시 연결하는 동안과 거절된 뒤에는 앞 연결이 그대로이고, 성공하면 새 연결로 바뀐다")
    void keepsPreviousConnectionUntilSuccess() throws Exception {
        connect();
        String previous = saved().revision();

        call(post(ROW + "/login"));
        assertThat(row().credential().state()).isEqualTo(CredentialState.ACTIVE);
        when(company.verify(PROVIDER, ACCESS, "m1")).thenReturn(ModelProviderVerification.UNSUPPORTED);
        ask();
        assertThat(saved().revision()).isEqualTo(previous);
        assertThat(row().login().state()).isEqualTo(LoginState.UNSUPPORTED);

        when(company.verify(PROVIDER, ACCESS, "m1")).thenReturn(ModelProviderVerification.SUCCESS);
        connect();
        assertThat(saved().revision()).isNotEqualTo(previous);
        assertThat(row().login()).isNull();
    }


    @Test
    @DisplayName("연결을 끊으면 기다리던 로그인도 지우고, 에이전트의 사본을 지우는 동안에는 새로 연결할 수 없다")
    void disconnectRemovesPendingLogin() throws Exception {
        agent(userId);
        connect();
        call(post(ROW + "/login"));
        doAnswer(call -> {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down");
        }).when(profiles).deleteCredential(anyString(), anyString());

        assertThat(call(delete(ROW)).getStatus()).isEqualTo(204);

        assertThat(store.read(userId).logins()).isEmpty();
        assertThat(saved().state()).isEqualTo(CredentialState.REMOVING);
        MockHttpServletResponse refused = call(post(ROW + "/login"));
        assertThat(read(refused, 409, Refused.class).code()).isEqualTo("SUBSCRIPTION_REMOVING");
    }


    @Test
    @DisplayName("관리자가 그 구독을 끄면 새로 연결할 수 없고, 기다리던 로그인은 회사에 묻지 않고 지운다")
    void removesLoginWhenAdminTurnsOff() throws Exception {
        call(post(ROW + "/login"));
        offer(false);

        assertThat(read(call(post(ROW + "/login")), 409, Refused.class).code()).isEqualTo("SUBSCRIPTION_NOT_OFFERED");
        assertThat(ask()).isEmpty();

        verify(company, never()).poll(anyString(), anyString());
        assertThat(storedJson()).isNull();
    }


    @Test
    @DisplayName("버튼으로 연결하는 구독에는 토큰을 붙여 넣을 수 없고, 토큰을 붙여 넣는 구독은 버튼으로 연결할 수 없다")
    void refusesTheOtherMethod() throws Exception {
        MockHttpServletResponse pasted = call(put(ROW).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("value", ACCESS))));
        assertThat(read(pasted, 409, Refused.class).code()).isEqualTo("SUBSCRIPTION_NOT_OFFERED");

        declare(null);
        assertThat(read(call(post(ROW + "/login")), 409, Refused.class).code()).isEqualTo("SUBSCRIPTION_NOT_OFFERED");
        verify(company, never()).start(anyString());
        assertThat(row().method()).isEqualTo(SubscriptionMethod.TOKEN);
    }


    @Test
    @DisplayName("회사에서 코드를 받지 못하면 HERMES_UNAVAILABLE 이고 기다리는 로그인을 남기지 않는다")
    void reportsWhenNoCodeIsIssued() throws Exception {
        when(company.start(PROVIDER)).thenReturn(
            new ModelProviderLoginStart(ModelProviderLoginStart.Outcome.FAILED, null, null, null, null, null));

        MockHttpServletResponse response = call(post(ROW + "/login"));

        assertThat(json.readValue(response.getContentAsString(StandardCharsets.UTF_8), Refused.class).code()).isEqualTo("HERMES_UNAVAILABLE");
        assertThat(storedJson()).isNull();
        assertThat(watched).isEmpty();
    }


    private void connect() {
        call(post(ROW + "/login"));
        assertThat(ask()).isEmpty();
    }


    private Optional<Duration> ask() {
        return waiter.ask(userId, PROVIDER, login().loginId());
    }


    private PendingLogin login() {
        return store.read(userId).findLogin(PROVIDER).orElseThrow();
    }


    private ProviderCredential saved() {
        return store.read(userId).find(PROVIDER).orElseThrow();
    }


    private AiSubscription row() throws Exception {
        return read(call(get(LIST)), 200, AiSubscription[].class)[0];
    }


    private static ModelProviderLoginPoll answer(ModelProviderLoginPoll.Outcome outcome) {
        return new ModelProviderLoginPoll(outcome, null, null, null);
    }


    /** Control Plane 을 새로 띄운 것과 같다. 메모리의 상태가 모두 비고 사용자 줄만 남는다. */
    private void restart() {
        BackgroundTasks recording = mock(BackgroundTasks.class);
        when(recording.start(anyString(), any())).thenAnswer(call -> {
            watched.add(call.getArgument(0));
            return null;
        });
        SubscriptionProperties properties = new SubscriptionProperties(false, Duration.ZERO);
        ProviderCredentialReflector reflector = new ProviderCredentialReflector(store, credentialRows, declarations, profiles,
            agents, executions, modelOptions, cipher, agentLocks, backgroundTasks, properties, settings);
        ProviderCredentialService service = new ProviderCredentialService(store, declarations, settings, cipher, clock, reflector);
        waiter = new SubscriptionLoginWaiter(
            store, credentialRows, company, declarations, settings, cipher, reflector, recording, properties, clock);
        SubscriptionLoginService logins = new SubscriptionLoginService(
            service, store, company, cipher, new SubscriptionLocks(), waiter, clock);
        mvc = MockMvcBuilders.standaloneSetup(new AiSubscriptionController(currentUser, service, logins))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("admin"))
            .build();
    }


    /** @param login 로그인 종류. null 이면 토큰을 붙여 넣는 선언이다 */
    private void declare(String login) {
        ModelProviderDeclaration declaration = new ModelProviderDeclaration(
            PROVIDER, "연결 구독", "연결 구독 이름", "login-sub-provider", List.of(), List.of(), true,
            new ModelProviderDeclaration.Credential("^[A-Za-z0-9]{20,}$", null, null, "연결 방법", List.of("안내"), login),
            null, List.of(), null, new ModelProviderDeclaration.Appearance("slate", "G"));
        when(declarations.current()).thenReturn(Optional.of(List.of(declaration)));
        when(declarations.find(PROVIDER)).thenReturn(Optional.of(declaration));
    }


    private void offer(boolean enabled) {
        List<ModelSetting.Stop> tiers = new ArrayList<>(ModelSetting.emptyTiers());
        tiers.set(1, new ModelSetting.Stop(ModelTier.values()[1], null, "m1", "low"));
        tiers.set(2, new ModelSetting.Stop(ModelTier.values()[2], null, "m2", "low"));
        when(settings.read()).thenReturn(new ModelSetting(ModelSetting.emptyTiers(), null, ModelSetting.empty().hidden(), null,
            Map.of(PROVIDER, new ModelSetting.PersonalCategory(enabled, tiers))));
    }


    private Long user() {
        Long id = users.save(AppUser.of("login-" + UUID.randomUUID() + "@example.com", "연결", 1L, UserRole.MEMBER)).id();
        userIds.add(id);
        return id;
    }


    private Agent agent(Long ownerId) {
        String code = "login-" + UUID.randomUUID().toString().substring(0, 8);
        Agent saved = agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, ownerId));
        agentIds.add(0, saved.id());
        return saved;
    }


    private MockHttpServletResponse call(MockHttpServletRequestBuilder request) {
        try {
            return mvc.perform(request).andReturn().getResponse();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }


    private String codeOf(MockHttpServletResponse response) {
        try {
            return read(response, 200, AiSubscription.class).login().userCode();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }


    private <T> T read(MockHttpServletResponse response, int status, Class<T> type) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        return json.readValue(response.getContentAsString(StandardCharsets.UTF_8), type);
    }


    /** 거절한 응답에서 보는 칸이다. */
    private record Refused(String code) {
    }


    private String storedJson() {
        return jdbc.queryForObject("SELECT provider_credentials FROM app_user WHERE id = ?", String.class, userId);
    }
}
