package com.bifos.assistant.admin.secret;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.admin.secret.presentation.ConnectorOAuthAppAdminController;
import com.bifos.assistant.connector.connection.presentation.ConnectorConnectionController;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration.AppScope;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ConnectorOAuthAppAdminControllerTest {
    private static final String APPS = "/api/v1/admin/secrets/connector-oauth/apps";
    private static final String SETTINGS = "https://accounts.example.test/settings";
    private static final String CLIENT_SECRET = "client-secret-for-test-123";
    private static final String AGENT_SECRET = "agent-secret-for-test-456";

    @Autowired
    ConnectorOAuthAppAdminController controller;

    @Autowired
    ConnectorConnectionController connections;

    @Autowired
    HermesConnectorClient hermes;

    @Autowired
    ServerSecrets secrets;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(controller, connections).setControllerAdvice(new GlobalExceptionHandler()).build();
        when(hermes.readCatalog()).thenReturn(List.of(
            manifest("demo-notes", "github", AppScope.PLUGIN),
            manifest("demo-tasks", "github", AppScope.PLUGIN),
            manifest("demo-mail", "google", AppScope.SHARED),
            manifest("demo-calendar", "google", AppScope.SHARED)));
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("비관리자 요청은 거절하고 목록에 없는 앱은 만들지 않는다")
    void rejectsNonAdminAndUndeclaredApps() throws Exception {
        signIn(UserRole.MEMBER);
        mvc.perform(get(APPS)).andExpect(matchesContract("admin")).andExpect(status().isForbidden());
        mvc.perform(save("demo-notes", "demo-app")).andExpect(matchesContract("admin")).andExpect(status().isForbidden());
        mvc.perform(delete(APPS + "/demo-notes")).andExpect(matchesContract("admin")).andExpect(status().isForbidden());

        signIn(UserRole.ADMIN);
        mvc.perform(save("unknown", "demo-app")).andExpect(matchesContract("admin")).andExpect(status().isNotFound());
        mvc.perform(save("demo-notes", null)).andExpect(matchesContract("admin")).andExpect(status().isBadRequest());
        assertThat(secrets.find("oauth_app:github:demo-notes")).isEmpty();
        assertThat(secrets.find("oauth_app:github:unknown")).isEmpty();
    }


    @Test
    @DisplayName("카탈로그에서 빠진 플러그인의 기존 앱은 비울 수 있다")
    void clearsStoredAppAfterPluginIsRemoved() throws Exception {
        signIn(UserRole.ADMIN);
        when(hermes.readCatalog()).thenReturn(List.of(manifest("demo-obsolete", "github", AppScope.PLUGIN)));
        mvc.perform(save("demo-obsolete", "demo-app")).andExpect(matchesContract("admin")).andExpect(status().isOk());

        when(hermes.readCatalog()).thenReturn(List.of());
        mvc.perform(save("demo-obsolete", "demo-app")).andExpect(matchesContract("admin")).andExpect(status().isNotFound());
        mvc.perform(delete(APPS + "/demo-obsolete")).andExpect(matchesContract("admin")).andExpect(status().isNoContent());
        mvc.perform(delete(APPS + "/demo-missing")).andExpect(matchesContract("admin")).andExpect(status().isNotFound());

        assertThat(secrets.find("oauth_app:github:demo-obsolete")).hasValueSatisfying(row -> {
            assertThat(row.set()).isFalse();
            assertThat(row.meta()).isEmpty();
        });
        assertThat(secrets.find("oauth_app:github:demo-missing")).isEmpty();
    }


    @Test
    @DisplayName("앱은 선언 범위대로 저장하고 관리자 응답에는 비밀 앞부분만 보인다")
    void storesEncryptedAppCredentialsAndUsesDeclaredScope() throws Exception {
        signIn(UserRole.ADMIN);
        mvc.perform(get(APPS))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.storeAvailable").value(true))
            .andExpect(jsonPath("$.apps.length()").value(3))
            .andExpect(jsonPath("$.apps[0].set").value(false));
        String saved = mvc.perform(save("demo-notes", "demo-app"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.set").value(true))
            .andExpect(jsonPath("$.prefix").value("clie"))
            .andExpect(jsonPath("$.clientId").value("example-client"))
            .andExpect(jsonPath("$.appSlug").value("demo-app"))
            .andExpect(jsonPath("$.updatedBy.name").value("검사 사용자"))
            .andReturn().getResponse().getContentAsString();
        assertThat(saved).doesNotContain(CLIENT_SECRET);

        mvc.perform(save("demo-calendar", null)).andExpect(matchesContract("admin")).andExpect(status().isOk());
        assertThat(secrets.read("oauth_app:github:demo-notes")).contains(CLIENT_SECRET);
        assertThat(secrets.read("oauth_app:google")).contains(CLIENT_SECRET);
        assertThat(secrets.find("oauth_app:github:demo-tasks")).isEmpty();
        String ciphertext = jdbc.queryForObject(
            "select sealed_value from server_secret where name = ?", String.class, "oauth_app:github:demo-notes");
        assertThat(ciphertext).startsWith("v1.").doesNotContain(CLIENT_SECRET);

        String listed = mvc.perform(get(APPS))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.apps[1].set").value(false))
            .andExpect(jsonPath("$.apps[2].connectorId").value("demo-mail"))
            .andExpect(jsonPath("$.apps[2].set").value(true))
            .andReturn().getResponse().getContentAsString();
        assertThat(listed).doesNotContain(CLIENT_SECRET);

        mvc.perform(delete(APPS + "/demo-mail")).andExpect(matchesContract("admin")).andExpect(status().isNoContent());
        assertThat(secrets.read("oauth_app:google")).isEmpty();
        assertThat(secrets.find("oauth_app:google").orElseThrow().meta()).isEmpty();
        assertThat(secrets.read("oauth_app:github:demo-notes")).contains(CLIENT_SECRET);

        signIn(UserRole.MEMBER);
        mvc.perform(get("/api/v1/connectors"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].oauth.ready").value(false))
            .andExpect(jsonPath("$[0].fields[0].key").value("token"));
    }


    @Test
    @DisplayName("같은 서비스의 전용 앱은 줄과 저장이 따로이고 줄마다 그 앱을 쓰는 플러그인의 이름을 싣는다")
    void keepsTheDedicatedAppApartAndListsItsPlugins() throws Exception {
        signIn(UserRole.ADMIN);
        when(hermes.readCatalog()).thenReturn(List.of(
            manifest("demo-notes", "github", AppScope.PLUGIN),
            manifest("demo-mail", "google", AppScope.SHARED),
            manifest("demo-drive", "google-agent", AppScope.SHARED),
            manifest("demo-calendar", "google", AppScope.SHARED),
            manifest("demo-sheets", "google-agent", AppScope.SHARED)));
        mvc.perform(save("demo-mail", null, "old-client", CLIENT_SECRET)).andExpect(status().isOk());
        String before = sealed("oauth_app:google");

        mvc.perform(save("demo-sheets", null, "agent-client", AGENT_SECRET))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.provider").value("google-agent"))
            .andExpect(jsonPath("$.clientId").value("agent-client"))
            .andExpect(jsonPath("$.connectorTitles", contains("demo-drive", "demo-sheets")));

        assertThat(sealed("oauth_app:google")).as("먼저 등록한 앱의 암호문").isEqualTo(before);
        assertThat(secrets.read("oauth_app:google")).contains(CLIENT_SECRET);
        assertThat(secrets.read("oauth_app:google-agent")).contains(AGENT_SECRET);
        mvc.perform(get(APPS))
            .andExpect(matchesContract("admin"))
            .andExpect(jsonPath("$.apps.length()").value(3))
            .andExpect(jsonPath("$.apps[0].connectorTitles", contains("demo-notes")))
            .andExpect(jsonPath("$.apps[1].connectorTitles", contains("demo-mail", "demo-calendar")))
            .andExpect(jsonPath("$.apps[1].clientId").value("old-client"))
            .andExpect(jsonPath("$.apps[2].connectorTitles", contains("demo-drive", "demo-sheets")))
            .andExpect(jsonPath("$.apps[2].clientId").value("agent-client"));

        mvc.perform(delete(APPS + "/demo-drive")).andExpect(matchesContract("admin")).andExpect(status().isNoContent());
        assertThat(secrets.read("oauth_app:google-agent")).isEmpty();
        assertThat(sealed("oauth_app:google")).isEqualTo(before);
    }


    @Test
    @DisplayName("다른 공유 앱 줄에 있는 client ID 는 어느 줄에도 거절해 앞 값을 그대로 두고, 같은 줄의 다시 저장과 비운 줄의 값은 받는다")
    void rejectsTheClientIdOfAnotherSharedApp() throws Exception {
        signIn(UserRole.ADMIN);
        when(hermes.readCatalog()).thenReturn(List.of(
            manifest("demo-mail", "google", AppScope.SHARED), manifest("demo-sheets", "google-agent", AppScope.SHARED)));
        mvc.perform(save("demo-mail", null, "old-client", CLIENT_SECRET)).andExpect(status().isOk());

        mvc.perform(save("demo-sheets", null, "old-client", AGENT_SECRET))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(secrets.read("oauth_app:google-agent")).isEmpty();

        mvc.perform(save("demo-sheets", null, "agent-client", AGENT_SECRET)).andExpect(status().isOk());
        String before = sealed("oauth_app:google");
        mvc.perform(save("demo-mail", null, "agent-client", CLIENT_SECRET)).andExpect(status().isBadRequest());
        assertThat(sealed("oauth_app:google")).as("거절한 줄의 암호문").isEqualTo(before);

        mvc.perform(save("demo-mail", null, "old-client", CLIENT_SECRET)).andExpect(status().isOk());
        mvc.perform(delete(APPS + "/demo-mail")).andExpect(status().isNoContent());
        mvc.perform(save("demo-sheets", null, "old-client", AGENT_SECRET)).andExpect(status().isOk());
    }


    @Test
    @DisplayName("전용 앱의 비밀값은 저장과 목록, 거절과 카탈로그 실패의 응답, 로그 어디에도 나오지 않는다")
    void neverExposesTheDedicatedAppSecret(CapturedOutput output) throws Exception {
        signIn(UserRole.ADMIN);
        when(hermes.readCatalog()).thenReturn(List.of(manifest("demo-sheets", "google-agent", AppScope.SHARED)));
        List<String> answers = new ArrayList<>();
        answers.add(body(save("demo-sheets", null, "agent-client", AGENT_SECRET)));
        answers.add(body(get(APPS)));
        answers.add(body(save("demo-sheets", null, "", AGENT_SECRET)));
        answers.add(body(save("unknown", null, "agent-client", AGENT_SECRET)));
        when(hermes.readCatalog()).thenThrow(new IllegalStateException("boom"));
        answers.add(body(save("demo-sheets", null, "agent-client", AGENT_SECRET)));
        answers.add(body(get(APPS)));

        assertThat(answers).allSatisfy(answer -> assertThat(answer).isNotBlank().doesNotContain(AGENT_SECRET));
        assertThat(output.getAll()).doesNotContain(AGENT_SECRET);
    }


    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getContentAsString();
    }


    private String sealed(String name) {
        return jdbc.queryForObject("select sealed_value from server_secret where name = ?", String.class, name);
    }


    private void signIn(UserRole role) {
        AppUser user = users.save(AppUser.of("oauth-" + UUID.randomUUID() + "@example.test", "검사 사용자", 1L, role));
        CurrentUser principal = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }


    private static MockHttpServletRequestBuilder save(String connector, String slug) {
        return save(connector, slug, "example-client", CLIENT_SECRET);
    }


    private static MockHttpServletRequestBuilder save(String connector, String slug, String clientId, String clientSecret) {
        String slugValue = slug == null ? "null" : "\"" + slug + "\"";
        return put(APPS + "/" + connector).contentType(MediaType.APPLICATION_JSON).content("""
            {"clientId":"%s","clientSecret":"%s","appSlug":%s}
            """.formatted(clientId, clientSecret, slugValue));
    }


    private static ConnectorManifest manifest(String id, String provider, AppScope scope) {
        List<ConnectorField> fields = List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null));
        return new ConnectorManifest(
            id, id, "", fields, "verify", "demo", 1, List.of(), List.of(),
            ConnectorAppearance.NONE, false, false, null, null, null, null, null, null, null,
            new ConnectorOAuthDeclaration(provider, scope, List.of("token"), SETTINGS, null));
    }
}
