package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.modelchoice.application.SharedQuotaGate;
import com.bifos.assistant.chat.modelchoice.application.SharedQuotaReader;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuota;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.PersonalAccountChoice;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.pricing.domain.ExecutionCost;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
import com.bifos.assistant.usage.quota.domain.type.DailyQuotaStatus;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 모델 단계 응답이 오늘 공용 사용량을 남은 비율과 다 썼을 때 할 일로만 알리고, 어느 역할에게도 금액을 주지 않는 것을 확인한다. */
@BackendIntegrationTest
class ModelTierSharedQuotaTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));

    /** 서비스 시간대(KST)의 2026-12-10 낮과 다음 0시다. */
    private static final Instant NOON = Instant.parse("2026-12-10T03:00:00Z");
    private static final Instant NEXT_MIDNIGHT = Instant.parse("2026-12-10T15:00:00Z");

    @Autowired
    WebApplicationContext context;

    @Autowired
    TestClock clock;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    NotificationRepository notifications;

    private final JsonMapper json = JsonMapper.builder().build();
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        clock.set(NOON);
        mvc = MockMvcBuilders.webAppContextSetup(context)
            .apply(springSecurity())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
    }


    @AfterEach
    void tearDown() {
        clock.reset();
    }


    @ParameterizedTest(name = "50달러 가운데 {0} 마이크로달러를 쓰면 {1}% 남고 상태는 {2}")
    @DisplayName("오늘 쓴 공용 금액에 따라 남은 비율과 상태, 다음 0시를 준다")
    @CsvSource({
        "19000000, 62, AVAILABLE",
        "39999999, 21, AVAILABLE",
        "40000000, 20, LOW",
        "49999999, 1, LOW",
        "50000000, 0, EXHAUSTED"
    })
    void reportsRemaining(long usedMicros, int percent, String status) throws Exception {
        AppUser user = userWithAgent(UserRole.MEMBER);
        spend(user, usedMicros);

        JsonNode quota = tiers(user, user.displayName()).path("sharedQuota");

        assertThat(quota.path("remainingPercent").asInt()).isEqualTo(percent);
        assertThat(quota.path("status").asString()).isEqualTo(status);
        assertThat(Instant.parse(quota.path("resetsAt").asString())).isEqualTo(NEXT_MIDNIGHT);
        assertThat(quota.path("whenExhausted").isNull()).as("다 썼을 때만 있다").isEqualTo(!"EXHAUSTED".equals(status));
    }


    @Test
    @DisplayName("다 쓴 사용자는 자기 구독을 쓸 수 있는 에이전트에서 그 범주로 이어 가고, 쓸 수 없는 에이전트에서는 멈추며, 읽기만으로는 실행도 알림도 생기지 않는다")
    void reportsFallbackOfTheAgent() throws Exception {
        AppUser user = userWithAgent(UserRole.MEMBER);
        Agent other = agent("other-" + user.displayName(), user.id());
        spend(user, 50_000_000L);

        JsonNode none = tiers(user, user.displayName()).path("sharedQuota").path("whenExhausted");

        assertThat(none.path("action").asString()).as("연결한 구독이 없다").isEqualTo("STOP");
        assertThat(none.path("category").isNull()).isTrue();

        CurrentUser current = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        PersonalAccountChoice account = new PersonalAccountChoice(context, current, agents.findByCode(user.displayName()).orElseThrow());
        HermesModelCatalog sharedOnly = new HermesModelCatalog(PersonalAccountChoice.SHARED_PROVIDER, "shared-model", List.of(
            new HermesModelCatalog.Provider(PersonalAccountChoice.SHARED_PROVIDER, "공용", List.of("shared-model"), Map.of())));
        doReturn(sharedOnly).when(context.getBean(HermesModelClient.class)).readCatalog(anyString(), eq(other.hermesProfile()));
        try {
            long executionsBefore = executions.count();
            JsonNode body = tiers(user, user.displayName());
            JsonNode own = body.path("sharedQuota").path("whenExhausted");

            assertThat(own.path("action").asString()).isEqualTo("SWITCH");
            assertThat(own.path("category").asString()).isEqualTo(PersonalAccountChoice.CATEGORY);
            assertThat(body.path("categories").findValuesAsString("id")).contains(PersonalAccountChoice.CATEGORY);
            assertThat(tiers(user, other.code()).path("sharedQuota").path("whenExhausted").path("action").asString())
                .as("구독의 provider 가 없는 profile 의 에이전트에서는 멈춘다").isEqualTo("STOP");
            assertThat(executions.count()).isEqualTo(executionsBefore);
            assertThat(notifications.findByUserIdOrderByCreatedAtDescIdDesc(user.id(), PageRequest.of(0, 10))).isEmpty();
        } finally {
            account.clear();
        }
    }


    @ParameterizedTest(name = "{0} 역할")
    @DisplayName("관리자와 가족 모두 단계 응답에서 쓴 금액과 한도를 받지 않는다")
    @EnumSource(UserRole.class)
    void hidesMoneyFromEveryRole(UserRole role) throws Exception {
        AppUser user = userWithAgent(role);
        spend(user, 19_000_000L);

        JsonNode body = tiers(user, user.displayName());

        assertThat(body.path("sharedQuota").propertyNames())
            .containsExactlyInAnyOrder("remainingPercent", "status", "resetsAt", "whenExhausted");
        assertThat(body.toString()).doesNotContainIgnoringCase("micros").doesNotContainIgnoringCase("cost")
            .doesNotContain("19000000").doesNotContain("50000000");
    }


    @Test
    @DisplayName("오늘 공용 사용량을 읽지 못하면 오류로 끝내지 않고 그 칸만 비운다")
    void leavesQuotaEmptyWhenUnreadable() {
        DailyQuotaService unavailable = mock(DailyQuotaService.class);
        when(unavailable.today(anyCollection())).thenThrow(new DataAccessResourceFailureException("unavailable"));

        assertThat(new SharedQuotaReader(unavailable, null)
            .read(new CurrentUser(1L, "member@example.com", "사용자", 1L, UserRole.MEMBER), null))
                .isNull();
    }


    @Test
    @DisplayName("다 썼는데 할 일을 판정하다 데이터베이스를 읽지 못하면 남은 비율은 주고 할 일만 비운다")
    void leavesOnlyFallbackEmptyWhenJudgementFails() {
        DailyQuotaService quotas = mock(DailyQuotaService.class);
        when(quotas.today(anyCollection())).thenReturn(Map.of(1L, new DailyQuota(1L, 1L, true, 0L, NEXT_MIDNIGHT)));
        SharedQuotaGate gate = mock(SharedQuotaGate.class);
        when(gate.fallback(any(), any())).thenThrow(new DataAccessResourceFailureException("unavailable"));

        SharedQuota read = new SharedQuotaReader(quotas, gate)
            .read(new CurrentUser(1L, "member@example.com", "사용자", 1L, UserRole.MEMBER), null);

        assertThat(read).isEqualTo(new SharedQuota(0, DailyQuotaStatus.EXHAUSTED, NEXT_MIDNIGHT, null));
    }


    private JsonNode tiers(AppUser user, String agentCode) throws Exception {
        String jwt = Jwts.builder()
            .subject(user.email())
            .expiration(Date.from(Instant.now().plusSeconds(60)))
            .signWith(KEY)
            .compact();
        return json.readTree(mvc.perform(get("/api/v1/chat/model-tiers")
            .param("agentCode", agentCode)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }


    private AppUser userWithAgent(UserRole role) {
        String name = "tier-quota-" + UUID.randomUUID().toString().substring(0, 8);
        AppUser user = users.save(AppUser.of(name + "@example.com", name, 1L, role));
        primaries.make(user, agent(name, user.id()));
        return user;
    }


    private Agent agent(String name, Long ownerUserId) {
        return agents.save(Agent.of(
            name, name, name, "http://agent-runtime.test/p/" + name, CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, ownerUserId));
    }


    private void spend(AppUser user, long micros) {
        executions.save(AgentExecution.builder()
            .userId(user.id())
            .agentId(1L)
            .profileName("tier-quota-test")
            .costMode(CostMode.SUBSCRIPTION)
            .quotaScope(QuotaScope.SHARED)
            .startedAt(NOON)
            .status(ExecutionStatus.SUCCEEDED)
            .hermesRunId("run-" + UUID.randomUUID())
            .cost(new ExecutionCost(micros, null, "USD", "models.dev@2026-12-01"))
            .build());
    }
}
