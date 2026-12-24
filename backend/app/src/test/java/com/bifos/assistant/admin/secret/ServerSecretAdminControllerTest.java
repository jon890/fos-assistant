package com.bifos.assistant.admin.secret;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.admin.secret.presentation.ServerSecretAdminController;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.notification.infra.VapidKeys;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 관리자 「서버 비밀값」 경로의 권한과 응답 모양, 원문이 응답에 없는지를 HTTP 경계에서 본다(서버 비밀값 스펙 REQ1-REQ3). */
@BackendIntegrationTest
class ServerSecretAdminControllerTest {

    /** 이제 읽지 않는 옛 중계 서명 비밀의 줄 이름이다. */
    private static final String OLD_GATEWAY_SECRET = "browser_gateway";

    @Autowired
    ServerSecretAdminController controller;

    @Autowired
    ServerSecrets secrets;

    @Autowired
    VapidKeys vapidKeys;

    @Autowired
    AppUserRepository users;

    private MockMvc mvc;
    private CurrentUser admin;
    private CurrentUser member;


    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("admin"))
            .build();
        admin = user(UserRole.ADMIN, "관리자");
        member = user(UserRole.MEMBER, "아이");
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("MEMBER 역할은 서버 비밀값 상태를 읽지 못하고 403 이다")
    void forbidsMember() throws Exception {
        signIn(member);

        mvc.perform(get("/api/v1/admin/secrets")).andExpect(status().isForbidden());
    }


    @Test
    @DisplayName("옛 중계 서명 비밀이 남은 환경에서도 상태 응답에 그 비밀이 없고 만들기와 지우기 경로는 404 이며 저장된 값은 그대로다")
    void leavesOldGatewaySecretUntouched() throws Exception {
        String old = "old-gateway-secret-0123456789abcdef";
        secrets.write(OLD_GATEWAY_SECRET, old, Map.of(), admin.id());
        signIn(admin);

        mvc.perform(get("/api/v1/admin/secrets"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.storeAvailable").value(true))
            .andExpect(jsonPath("$.vapid").exists())
            .andExpect(jsonPath("$.browserGateway").doesNotExist());
        // 없앤 경로는 계약에 없으므로 계약 대조 없이 부른다.
        MockMvc removed = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
        removed.perform(post("/api/v1/admin/secrets/browser-gateway/regenerate")).andExpect(status().isNotFound());
        removed.perform(delete("/api/v1/admin/secrets/browser-gateway")).andExpect(status().isNotFound());

        assertThat(secrets.read(OLD_GATEWAY_SECRET)).contains(old);
    }


    @Test
    @DisplayName("MEMBER 역할은 VAPID 만들기와 지우기도 403 이고 키가 그대로다")
    void forbidsMemberOnVapid() throws Exception {
        String before = vapidKeys.publicKeyBase64Url();
        signIn(member);

        mvc.perform(post("/api/v1/admin/secrets/vapid/regenerate")).andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/admin/secrets/vapid")).andExpect(status().isForbidden());

        assertThat(vapidKeys.publicKeyBase64Url()).isEqualTo(before);
    }


    @Test
    @DisplayName("VAPID 를 지우면 꺼짐이 보이고 연락처 없이 만들면 관리자 이메일이 연락처가 되며 응답에 비밀 키가 없다")
    void vapidDefaultsToAdminEmail() throws Exception {
        signIn(admin);
        mvc.perform(delete("/api/v1/admin/secrets/vapid"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.vapid.set").value(false))
            .andExpect(jsonPath("$.vapid.publicKey").doesNotExist());

        String created = mvc.perform(post("/api/v1/admin/secrets/vapid/regenerate"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.vapid.set").value(true))
            .andExpect(jsonPath("$.vapid.subject").value("mailto:" + admin.email()))
            .andExpect(jsonPath("$.vapid.updatedBy.name").value("관리자"))
            .andExpect(jsonPath("$.vapid.deviceCount").value(0))
            .andReturn().getResponse().getContentAsString();
        String sealed = secrets.read(VapidKeys.SECRET_NAME).orElseThrow();
        String overview = mvc.perform(get("/api/v1/admin/secrets"))
            .andExpect(jsonPath("$.vapid.publicKey").value(vapidKeys.publicKeyBase64Url()))
            .andReturn().getResponse().getContentAsString();

        assertThat(created).doesNotContain(sealed).doesNotContain("privateKey");
        assertThat(overview).doesNotContain(sealed).doesNotContain("privateKey");
    }


    @Test
    @DisplayName("연락처가 주소 모양이 아니면 400 이고 키가 그대로다")
    void rejectsBadVapidSubject() throws Exception {
        String before = vapidKeys.publicKeyBase64Url();
        signIn(admin);

        mvc.perform(post("/api/v1/admin/secrets/vapid/regenerate")
            .contentType("application/json").content("{\"subject\":\"not-an-address\"}"))
            .andExpect(status().isBadRequest());

        assertThat(vapidKeys.publicKeyBase64Url()).isEqualTo(before);
    }


    private CurrentUser user(UserRole role, String name) {
        AppUser saved = users.save(AppUser.of("secret-" + UUID.randomUUID() + "@example.com", name, 1L, role));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
