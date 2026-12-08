package com.bifos.assistant.admin.instruction;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.admin.instruction.presentation.SharedInstructionAdminController;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 관리자 공통 지침 경로의 권한, 모르는 열쇠, 요청 검사, 응답 모양을 HTTP 경계에서 본다(설계 「관리자 API」). */
@BackendIntegrationTest
class SharedInstructionAdminControllerTest {

    /** 다른 테스트가 쓰지 않는 그룹 번호에서 시작한다. */
    private static final AtomicLong NEXT_GROUP = new AtomicLong(7_415_000_000L);

    @Autowired
    SharedInstructionAdminController controller;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mvc;
    private Long groupId;
    private CurrentUser admin;
    private CurrentUser member;


    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("admin"))
            .build();
        groupId = NEXT_GROUP.incrementAndGet();
        admin = user(UserRole.ADMIN, "관리자");
        member = user(UserRole.MEMBER, "아이");
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        jdbc.update("DELETE FROM group_setting WHERE group_id = ?", groupId);
        jdbc.update("DELETE FROM app_user WHERE group_id = ?", groupId);
    }


    @Test
    @DisplayName("MEMBER 는 403, 모르는 열쇠는 404, revision 이 빠진 저장은 400 이다")
    void rejectsMemberUnknownKeyAndMissingRevision() throws Exception {
        signIn(member);
        mvc.perform(get("/api/v1/admin/shared-instructions")).andExpect(status().isForbidden());

        signIn(admin);
        mvc.perform(get("/api/v1/admin/shared-instructions/NO_SUCH"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("SHARED_INSTRUCTION_UNKNOWN"));
        mvc.perform(put("/api/v1/admin/shared-instructions/SERVICE_CONCEPTS")
            .contentType("application/json").content("{\"body\":\"고친 글\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/shared-instructions/SERVICE_CONCEPTS"))
            .andExpect(jsonPath("$.revision").value(0));
    }


    @Test
    @DisplayName("목록 줄에는 versions 칸이 없고 한 절과 저장 응답에는 새것부터의 versions 가 있다")
    void listOmitsVersionsAndDetailHasThem() throws Exception {
        signIn(admin);
        mvc.perform(put("/api/v1/admin/shared-instructions/SERVICE_CONCEPTS")
            .contentType("application/json").content("{\"body\":\"고친 글\",\"revision\":0}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("MODIFIED"))
            .andExpect(jsonPath("$.versions[0].revision").value(1))
            .andExpect(jsonPath("$.versions[0].savedByName").value("관리자"));

        String serviceSection = "$[" + InstructionSectionKey.SERVICE_CONCEPTS.ordinal() + "]";
        mvc.perform(get("/api/v1/admin/shared-instructions"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(InstructionSectionKey.values().length))
            .andExpect(jsonPath(serviceSection + ".key").value("SERVICE_CONCEPTS"))
            .andExpect(jsonPath(serviceSection + ".body").value("고친 글"))
            .andExpect(jsonPath(serviceSection + ".lastSavedByName").value("관리자"))
            .andExpect(jsonPath(serviceSection + ".scopes.length()").value(3))
            .andExpect(jsonPath(serviceSection + ".qualityBundles[0]").value("service-concepts"))
            .andExpect(jsonPath(serviceSection + ".versions").doesNotExist())
            .andExpect(jsonPath(serviceSection + ".baseDefault").doesNotExist());
        mvc.perform(put("/api/v1/admin/shared-instructions/SERVICE_CONCEPTS")
            .contentType("application/json").content("{\"body\":\"늦은 글\",\"revision\":0}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SHARED_INSTRUCTION_CONFLICT"));
    }


    @Test
    @DisplayName("미리보기는 preview 를 열쇠로 읽지 않고 글과 글자 수를 주며 모르는 범위는 400, MEMBER 는 403 이다")
    void previewShape() throws Exception {
        signIn(admin);
        String text = mvc.perform(get("/api/v1/admin/shared-instructions/preview").param("scope", "PROACTIVE"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.text").value(startsWith("# 답변 형식")))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        int chars = JsonPath.read(text, "$.chars");
        String body = JsonPath.read(text, "$.text");
        assertThat(chars).isEqualTo(body.length());
        mvc.perform(get("/api/v1/admin/shared-instructions/preview").param("scope", "NOPE"))
            .andExpect(status().isBadRequest());

        signIn(member);
        mvc.perform(get("/api/v1/admin/shared-instructions/preview").param("scope", "CONVERSATION"))
            .andExpect(status().isForbidden());
    }


    @Test
    @DisplayName("이력 복원과 기본값 채택은 새 버전과 기본값 상태를 계약대로 돌려준다")
    void restoreAndAdoptReturnSection() throws Exception {
        signIn(admin);
        String path = "/api/v1/admin/shared-instructions/SERVICE_CONCEPTS";

        mvc.perform(put(path).contentType("application/json").content("{\"body\":\"첫 글\",\"revision\":0}"))
            .andExpect(status().isOk());
        mvc.perform(post(path + "/restore").contentType("application/json").content("{\"toRevision\":null,\"revision\":1}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("DEFAULT"))
            .andExpect(jsonPath("$.versions[0].revision").value(2));

        mvc.perform(put(path).contentType("application/json").content("{\"body\":\"다시 고친 글\",\"revision\":2}"))
            .andExpect(status().isOk());
        mvc.perform(post(path + "/default-change").contentType("application/json").content("{\"action\":\"ADOPT\",\"revision\":3}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("DEFAULT"))
            .andExpect(jsonPath("$.versions[0].revision").value(4));
    }


    private CurrentUser user(UserRole role, String name) {
        AppUser saved = users.save(AppUser.of("instruction-" + groupId + "-" + role + "@example.com", name, groupId, role));
        return new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
