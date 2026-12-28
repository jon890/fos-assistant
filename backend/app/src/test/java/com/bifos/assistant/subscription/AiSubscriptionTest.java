package com.bifos.assistant.subscription;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentials;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesModelProviderCredentialClient;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.user.application.port.UserPurgeParticipant;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.subscription.application.service.CredentialOwnerNotices;
import com.bifos.assistant.subscription.application.support.AgentCredentialLocks;
import com.bifos.assistant.subscription.application.service.ProviderCredentialReflector;
import com.bifos.assistant.subscription.application.service.ProviderCredentialService;
import com.bifos.assistant.subscription.application.service.SubscriptionLoginService;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.config.SubscriptionProperties;
import com.bifos.assistant.subscription.infra.repository.ProviderCredentialRepository;
import com.bifos.assistant.subscription.presentation.AiSubscriptionController;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 설정 「AI 구독」 경로로 개인 구독 토큰을 넣고 지운다(Claude 구독 스펙 REQ2, REQ3, REQ13).
 *
 * <p>선언과 그룹 설정은 대역으로 정하고, 저장과 암호화는 실제 빈으로 한다. 합성 토큰이 데이터베이스와 응답, 로그 어디에도 없어야 한다.
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class AiSubscriptionTest {

    private static final String PROVIDER = "personal-sub";
    private static final String TOKEN = "sk-ant-oat01-" + "Zq7SyntheticTokenForTestOnly_xyz";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T01:00:00Z"), ZoneOffset.UTC);

    @Autowired
    ModelSettingStore modelSettings;

    @Autowired
    ProviderCredentialStore store;

    @Autowired
    CredentialOwnerNotices ownerNotices;

    @Autowired
    OwnedTextCipher cipher;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    List<UserPurgeParticipant> purgeParticipants;

    @Autowired
    PersonalCredentials personalCredentials;

    @Autowired
    ProviderCredentialRepository credentialRows;

    @Autowired
    HermesModelProviderCredentialClient profileWriter;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ModelOptionsService modelOptions;

    @Autowired
    AgentCredentialLocks locks;

    @Autowired
    BackgroundTasks backgroundTasks;

    private final ModelProviderDeclarations declarations = mock(ModelProviderDeclarations.class);
    private final ModelSettingStore settings = mock(ModelSettingStore.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private MockMvc mvc;
    private Long userId;


    @BeforeEach
    void setUp() {
        String email = "sub-" + UUID.randomUUID() + "@example.com";
        userId = users.save(AppUser.of(email, "구독", 1L, UserRole.MEMBER)).id();
        when(currentUser.require()).thenReturn(new CurrentUser(userId, email, "구독", 1L, UserRole.MEMBER));
        declare(true);
        offer(true);
        mvc = mvcWith(cipher);
    }


    @AfterEach
    void tearDown() {
        users.deleteById(userId);
    }


    @Test
    @DisplayName("켠 범주에 맞는 토큰을 넣으면 입력됨, 앞부분, 넣은 날만 보이고 원문은 데이터베이스와 응답, 로그 어디에도 없다")
    void savesSealedToken(CapturedOutput output) throws Exception {
        MockHttpServletResponse saved = save(TOKEN);
        JsonNode row = body(saved, 200);
        assertThat(row.path("provider").asString()).isEqualTo(PROVIDER);
        assertThat(row.path("offered").asBoolean()).isTrue();
        assertThat(row.path("notices")).hasSize(1);
        assertThat(row.path("credential").path("state").asString()).isEqualTo("ACTIVE");
        assertThat(row.path("credential").path("prefix").asString()).isEqualTo("sk-a");
        assertThat(row.path("credential").path("savedAt").asString()).isEqualTo("2026-12-02T01:00:00Z");

        MockHttpServletResponse listed = mvc.perform(get("/api/v1/ai-subscriptions")).andReturn().getResponse();
        assertThat(body(listed, 200)).hasSize(1);

        assertThat(columnsContaining(TOKEN)).isEmpty();
        assertThat(columnsContaining(TOKEN.substring(13))).isEmpty();
        assertThat(saved.getContentAsString(StandardCharsets.UTF_8)).doesNotContain(TOKEN.substring(4));
        assertThat(listed.getContentAsString(StandardCharsets.UTF_8)).doesNotContain(TOKEN.substring(4));
        assertThat(output.getAll()).doesNotContain(TOKEN.substring(4));
        assertThat(storedJson()).contains("\"sealed\"").contains("\"revision\"");
        assertThat(personalCredentials.usable(userId, PROVIDER)).isTrue();
    }


    @Test
    @DisplayName("형식이 맞지 않는 값은 SUBSCRIPTION_TOKEN_FORMAT 이고 칸이 비어 있다")
    void rejectsMalformedToken(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = save("not-a-token-but-long-enough");

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains("SUBSCRIPTION_TOKEN_FORMAT");
        assertThat(storedJson()).isNull();
        assertThat(output.getAll()).doesNotContain("not-a-token-but-long-enough");
    }


    @Test
    @DisplayName("KEK 가 없는 서버에서는 SUBSCRIPTION_TOKEN_UNSTORABLE 이고 칸이 비어 있다")
    void refusesWithoutKek() throws Exception {
        OwnedTextCipher off = mock(OwnedTextCipher.class);
        when(off.enabled()).thenReturn(false);
        mvc = mvcWith(off);

        MockHttpServletResponse response = save(TOKEN);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains("SUBSCRIPTION_TOKEN_UNSTORABLE");
        assertThat(storedJson()).isNull();
    }


    @Test
    @DisplayName("데이터 key 를 풀지 못하면 평문으로 내리지 않고 SUBSCRIPTION_TOKEN_UNSTORABLE 이다")
    void refusesWhenDataKeyIsBroken() throws Exception {
        OwnedTextCipher broken = mock(OwnedTextCipher.class);
        when(broken.enabled()).thenReturn(true);
        when(broken.seal(any(), anyString(), anyString())).thenThrow(new IllegalStateException("broken"));
        mvc = mvcWith(broken);

        assertThat(save(TOKEN).getStatus()).isEqualTo(503);
        assertThat(storedJson()).isNull();
    }


    @Test
    @DisplayName("켜지 않은 범주는 목록에 없고 넣기는 SUBSCRIPTION_NOT_OFFERED 다")
    void hidesWhenNotOffered() throws Exception {
        offer(false);

        assertThat(body(mvc.perform(get("/api/v1/ai-subscriptions")).andReturn().getResponse(), 200)).isEmpty();
        MockHttpServletResponse response = save(TOKEN);
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains("SUBSCRIPTION_NOT_OFFERED");
    }


    @Test
    @DisplayName("켰다가 끄면 남은 토큰은 지우기만 되는 줄로 남고 지우면 칸이 빈다")
    void keepsDeleteOnlyRowAfterDisabling() throws Exception {
        assertThat(save(TOKEN).getStatus()).isEqualTo(200);
        offer(false);

        JsonNode rows = body(mvc.perform(get("/api/v1/ai-subscriptions")).andReturn().getResponse(), 200);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).path("offered").asBoolean()).isFalse();
        assertThat(rows.get(0).path("credential").path("state").asString()).isEqualTo("ACTIVE");
        assertThat(save(TOKEN).getStatus()).isEqualTo(409);

        assertThat(mvc.perform(delete("/api/v1/ai-subscriptions/" + PROVIDER)).andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(storedJson()).isNull();
        assertThat(body(mvc.perform(get("/api/v1/ai-subscriptions")).andReturn().getResponse(), 200)).isEmpty();
        assertThat(personalCredentials.usable(userId, PROVIDER)).isFalse();
    }


    @Test
    @DisplayName("평가 전용 사용자도 같은 경로로 토큰을 넣고 지우며 원문은 응답과 로그에 없다")
    void evaluationUserSavesAndDeletes(CapturedOutput output) throws Exception {
        transactions.executeWithoutResult(status -> users.markEvaluation(userId, CLOCK.instant()));

        MockHttpServletResponse saved = save(TOKEN);

        assertThat(saved.getStatus()).isEqualTo(200);
        assertThat(saved.getContentAsString(StandardCharsets.UTF_8)).doesNotContain(TOKEN.substring(4));
        assertThat(output.getAll()).doesNotContain(TOKEN.substring(4));
        assertThat(personalCredentials.usable(userId, PROVIDER)).isTrue();
        assertThat(mvc.perform(delete("/api/v1/ai-subscriptions/" + PROVIDER)).andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(personalCredentials.usable(userId, PROVIDER)).isFalse();
        assertThat(storedJson()).isNull();
    }


    @Test
    @DisplayName("선언이 사라져도 남은 토큰은 이름 없이 지우기만 되는 줄로 보인다")
    void keepsRowWhenDeclarationIsGone() throws Exception {
        assertThat(save(TOKEN).getStatus()).isEqualTo(200);
        when(declarations.current()).thenReturn(Optional.of(List.of()));
        when(declarations.find(PROVIDER)).thenReturn(Optional.empty());

        JsonNode rows = body(mvc.perform(get("/api/v1/ai-subscriptions")).andReturn().getResponse(), 200);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).path("name").isNull()).isTrue();
        assertThat(rows.get(0).path("offered").asBoolean()).isFalse();
    }


    @Test
    @DisplayName("다시 넣으면 그 항목만 바뀌고 번호가 새로 정해진다")
    void replacesOnlyThatItem() throws Exception {
        assertThat(save(TOKEN).getStatus()).isEqualTo(200);
        String first = store.read(userId).find(PROVIDER).orElseThrow().revision();
        assertThat(save(TOKEN + "2").getStatus()).isEqualTo(200);

        assertThat(store.read(userId).items()).hasSize(1);
        assertThat(store.read(userId).find(PROVIDER).orElseThrow().revision()).isNotEqualTo(first);
    }


    @Test
    @DisplayName("거절됨 토큰은 쓸 수 있는 항목이면서 거절됨으로 읽히고, 다시 넣으면 거절됨이 풀린다")
    void readsRejectedCredential() throws Exception {
        assertThat(save(TOKEN).getStatus()).isEqualTo(200);
        assertThat(personalCredentials.rejectedOrExpired(userId, PROVIDER, OptionalInt.empty())).isFalse();

        String revision = store.read(userId).find(PROVIDER).orElseThrow().revision();
        store.markRejected(userId, PROVIDER, revision, ownerNotices.rejected("거절", NoticeBody.sentence("거절됐어요.", "거절됐어.")));

        assertThat(personalCredentials.rejectedOrExpired(userId, PROVIDER, OptionalInt.empty())).isTrue();
        assertThat(personalCredentials.usable(userId, PROVIDER)).isTrue();
        assertThat(save(TOKEN + "2").getStatus()).isEqualTo(200);
        assertThat(personalCredentials.rejectedOrExpired(userId, PROVIDER, OptionalInt.empty())).isFalse();
    }


    @Test
    @DisplayName("사용자 정리 참여자가 토큰 칸을 비운다")
    void purgeClearsCredentials() throws Exception {
        assertThat(save(TOKEN).getStatus()).isEqualTo(200);
        UserPurgeParticipant participant = purgeParticipants.stream()
            .filter(it -> it.getClass().getSimpleName().startsWith("ProviderCredentialUserPurge"))
            .findFirst()
            .orElseThrow();

        transactions.executeWithoutResult(status -> participant.purgeUser(userId));

        assertThat(storedJson()).isNull();
    }


    private MockMvc mvcWith(OwnedTextCipher used) {
        ProviderCredentialReflector reflector = new ProviderCredentialReflector(store, credentialRows, declarations, profileWriter,
            agents, executions, modelOptions, used, locks, backgroundTasks, new SubscriptionProperties(false, Duration.ZERO), modelSettings);
        ProviderCredentialService service = new ProviderCredentialService(store, declarations, settings, used, CLOCK, reflector);
        return MockMvcBuilders.standaloneSetup(new AiSubscriptionController(currentUser, service, mock(SubscriptionLoginService.class)))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("admin"))
            .build();
    }


    private void declare(boolean withCredential) {
        ModelProviderDeclaration declaration = new ModelProviderDeclaration(
            PROVIDER, "개인 구독", "개인 구독 이름", "personal-sub-provider",
            List.of(new ModelProviderDeclaration.Model("m1", "M1", List.of("low"))),
            List.of(), true,
            withCredential
                ? new ModelProviderDeclaration.Credential("^sk-ant-oat01-[A-Za-z0-9_-]{20,}$", 365, 30, "만드는 방법", List.of("안내"))
                : null);
        when(declarations.current()).thenReturn(Optional.of(List.of(declaration)));
        when(declarations.find(PROVIDER)).thenReturn(Optional.of(declaration));
    }


    private void offer(boolean enabled) {
        List<ModelSetting.Stop> tiers = new ArrayList<>(ModelSetting.emptyTiers());
        tiers.set(0, new ModelSetting.Stop(ModelTier.values()[0], null, "m1", "low"));
        ModelSetting setting = new ModelSetting(ModelSetting.emptyTiers(), null, ModelSetting.empty().hidden(), null,
            Map.of(PROVIDER, new ModelSetting.PersonalCategory(enabled, tiers)));
        when(settings.read()).thenReturn(setting);
    }


    private MockHttpServletResponse save(String value) throws Exception {
        return mvc.perform(put("/api/v1/ai-subscriptions/" + PROVIDER)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("value", value)))).andReturn().getResponse();
    }


    private String storedJson() {
        return jdbc.queryForObject("SELECT provider_credentials FROM app_user WHERE id = ?", String.class, userId);
    }


    private JsonNode body(MockHttpServletResponse response, int status) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }


    /** 모든 테이블의 문자열 칸에서 그 글을 품은 칸을 찾는다. */
    private List<String> columnsContaining(String value) {
        List<Map<String, Object>> columns = jdbc.queryForList("""
            SELECT TABLE_NAME, COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS
            WHERE TABLE_SCHEMA = SCHEMA()
              AND DATA_TYPE IN ('CHARACTER VARYING', 'CHARACTER', 'CHARACTER LARGE OBJECT', 'JSON')
            """);
        assertThat(columns).isNotEmpty();
        List<String> found = new ArrayList<>();
        for (Map<String, Object> column : columns) {
            String table = (String)column.get("TABLE_NAME");
            String name = (String)column.get("COLUMN_NAME");
            Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + table + "\" WHERE CAST(\"" + name + "\" AS VARCHAR) LIKE ?",
                Integer.class, "%" + value + "%");
            if (count != null && count > 0) {
                found.add(table + "." + name);
            }
        }
        return found;
    }
}
