package com.bifos.assistant.user;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** 고른 비서 아바타 팩을 계정에 저장하는 API 를 실제 DB 와 보안 필터로 본다(docs/features/chat/assistant-avatars/design.md 「저장」). */
@BackendIntegrationTest
class AvatarPackApiTest {

    private static final String ME = "/api/v1/me";
    private static final String AVATAR_PACK = "/api/v1/me/avatar-pack";

    @Autowired
    WebApplicationContext context;

    @Autowired
    AppUserRepository users;

    private MockMvc mvc;
    private AppUser first;
    private AppUser second;


    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).alwaysExpect(matchesContract("platform")).build();
        first = users.save(AppUser.of("avatar-" + UUID.randomUUID() + "@example.com", "사용자 하나", 1L, UserRole.ADMIN));
        second = users.save(AppUser.of("avatar-" + UUID.randomUUID() + "@example.com", "사용자 둘", 1L, UserRole.MEMBER));
    }


    @AfterEach
    void tearDown() {
        users.deleteById(first.id());
        users.deleteById(second.id());
    }


    @Test
    @DisplayName("고른 적이 없는 사용자의 내 정보에는 팩 이름이 null 로 온다")
    void unsetPackIsNull() throws Exception {
        mvc.perform(get(ME).with(as(first))).andExpect(status().isOk())
            .andExpect(jsonPath("$.avatarPack").hasJsonPath())
            .andExpect(jsonPath("$.avatarPack").isEmpty());
    }


    @Test
    @DisplayName("고른 팩은 저장돼 내 정보에 보이고, 다시 고르면 나중 값이 남는다")
    void storesChosenPack() throws Exception {
        choose(first, "{\"avatarPack\":\"jelly\"}").andExpect(status().isOk()).andExpect(jsonPath("$.avatarPack").value("jelly"));
        assertPack(first, "jelly");

        choose(first, "{\"avatarPack\":\"second-pack\"}").andExpect(jsonPath("$.avatarPack").value("second-pack"));
        assertPack(first, "second-pack");
    }


    @Test
    @DisplayName("한 사람이 팩을 골라도 관리자를 포함한 다른 가족의 팩은 바뀌지 않는다")
    void doesNotTouchOtherUsers() throws Exception {
        choose(second, "{\"avatarPack\":\"jelly\"}").andExpect(status().isOk());
        mvc.perform(get(ME).with(as(first))).andExpect(jsonPath("$.avatarPack").isEmpty());

        choose(first, "{\"avatarPack\":\"second-pack\"}").andExpect(status().isOk());
        assertPack(second, "jelly");
        assertPack(first, "second-pack");
    }


    @Test
    @DisplayName("본문과 쿼리에 다른 사용자의 번호를 넣어도 요청자의 팩만 바뀐다")
    void ignoresUserInRequest() throws Exception {
        choose(second, "{\"avatarPack\":\"third-pack\"}").andExpect(status().isOk());

        mvc.perform(put(AVATAR_PACK).queryParam("userId", second.id().toString()).with(as(first)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"avatarPack\":\"jelly\",\"userId\":%d,\"id\":%d}".formatted(second.id(), second.id())))
            .andExpect(status().isOk());

        assertPack(second, "third-pack");
        assertPack(first, "jelly");
    }


    @Test
    @DisplayName("로그인하지 않으면 팩을 읽지도 바꾸지도 못한다")
    void rejectsAnonymous() throws Exception {
        mvc.perform(get(ME)).andExpect(status().isUnauthorized());
        int refused = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
            .perform(put(AVATAR_PACK).contentType(MediaType.APPLICATION_JSON).content("{\"avatarPack\":\"jelly\"}"))
            .andReturn().getResponse().getStatus();
        assertThat(refused).isIn(401, 403);
    }


    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"avatarPack\":null}", "{\"avatarPack\":\"\"}", "{\"avatarPack\":\"Jelly\"}", "{\"avatarPack\":\"살구\"}",
        "{\"avatarPack\":\"a b\"}", "{\"avatarPack\":\"jelly\\n\"}", "{\"avatarPack\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\"}"})
    @DisplayName("팩 이름이 없거나 꼴이 틀리면 거절하고 저장하지 않는다")
    void rejectsMalformedName(String body) throws Exception {
        choose(first, body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get(ME).with(as(first))).andExpect(jsonPath("$.avatarPack").isEmpty());
    }


    @Test
    @DisplayName("서버가 모르는 팩 이름도 꼴이 맞으면 32자까지 저장한다")
    void storesUnknownName() throws Exception {
        String name = "new-pack-2-" + "a".repeat(21);
        choose(first, "{\"avatarPack\":\"" + name + "\"}").andExpect(status().isOk());
        assertPack(first, name);
    }


    @Test
    @DisplayName("인증을 지난 뒤 사용자가 지워졌으면 저장했다고 답하지 않고 거절한다")
    void rejectsDeletedUser() throws Exception {
        users.deleteById(second.id());

        choose(second, "{\"avatarPack\":\"jelly\"}").andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }


    @Test
    @DisplayName("비서 모습을 골라도 저장된 테마 팩은 그대로다")
    void keepsThemePack() throws Exception {
        mvc.perform(put("/api/v1/me/theme-pack").with(as(first)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"themePack\":\"apricot\"}")).andExpect(status().isOk());

        choose(first, "{\"avatarPack\":\"jelly\"}").andExpect(status().isOk());

        mvc.perform(get(ME).with(as(first))).andExpect(jsonPath("$.themePack").value("apricot"))
            .andExpect(jsonPath("$.avatarPack").value("jelly"));
    }


    @Test
    @DisplayName("먼저 읽어 둔 사용자를 나중에 저장해도 고른 팩을 덮지 않는다")
    void staleUserSaveKeepsPack() throws Exception {
        AppUser stale = users.findById(first.id()).orElseThrow();
        choose(first, "{\"avatarPack\":\"jelly\"}").andExpect(status().isOk());

        stale.rename("새 이름");
        users.save(stale);

        assertPack(first, "jelly");
    }


    private ResultActions choose(AppUser user, String body) throws Exception {
        return mvc.perform(put(AVATAR_PACK).with(as(user)).contentType(MediaType.APPLICATION_JSON).content(body));
    }


    private void assertPack(AppUser user, String pack) throws Exception {
        mvc.perform(get(ME).with(as(user))).andExpect(status().isOk()).andExpect(jsonPath("$.avatarPack").value(pack));
    }


    private static RequestPostProcessor as(AppUser user) {
        CurrentUser principal = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        return SecurityMockMvcRequestPostProcessors.authentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }
}
