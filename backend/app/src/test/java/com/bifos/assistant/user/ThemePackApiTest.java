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
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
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

/** 고른 테마 팩을 계정에 저장하는 API 를 실제 DB 와 보안 필터로 본다(docs/features/platform/ui-redesign/design.md 「저장 API(2단계)」). */
@BackendIntegrationTest
class ThemePackApiTest {

    private static final String ME = "/api/v1/me";
    private static final String THEME_PACK = "/api/v1/me/theme-pack";

    @Autowired
    WebApplicationContext context;

    @Autowired
    AppUserRepository users;

    private MockMvc mvc;
    private AppUser mom;
    private AppUser dad;


    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).alwaysExpect(matchesContract("platform")).build();
        mom = users.save(AppUser.of("theme-" + UUID.randomUUID() + "@example.com", "엄마", 1L, UserRole.ADMIN));
        dad = users.save(AppUser.of("theme-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.MEMBER));
    }


    @AfterEach
    void tearDown() {
        users.deleteById(mom.id());
        users.deleteById(dad.id());
    }


    @Test
    @DisplayName("고른 적이 없는 사용자의 내 정보에는 팩 이름이 null 로 온다")
    void unsetPackIsNull() throws Exception {
        mvc.perform(get(ME).with(as(mom))).andExpect(status().isOk())
            .andExpect(jsonPath("$.themePack").hasJsonPath())
            .andExpect(jsonPath("$.themePack").isEmpty());
    }


    @Test
    @DisplayName("고른 팩은 저장돼 내 정보에 보이고, 다시 고르면 나중 값이 남는다")
    void storesChosenPack() throws Exception {
        choose(mom, "{\"themePack\":\"apricot\"}").andExpect(status().isOk()).andExpect(jsonPath("$.themePack").value("apricot"));
        assertPack(mom, "apricot");

        choose(mom, "{\"themePack\":\"large-text\",\"onlyIfUnset\":false}").andExpect(jsonPath("$.themePack").value("large-text"));
        assertPack(mom, "large-text");
    }


    @Test
    @DisplayName("한 사람이 팩을 골라도 관리자를 포함한 다른 가족의 팩은 바뀌지 않는다")
    void doesNotTouchOtherUsers() throws Exception {
        choose(dad, "{\"themePack\":\"apricot\"}").andExpect(status().isOk());
        mvc.perform(get(ME).with(as(mom))).andExpect(jsonPath("$.themePack").isEmpty());

        choose(mom, "{\"themePack\":\"large-text\"}").andExpect(status().isOk());
        assertPack(dad, "apricot");
        assertPack(mom, "large-text");
    }


    @Test
    @DisplayName("본문과 쿼리에 다른 사용자의 번호를 넣어도 요청자의 팩만 바뀐다")
    void ignoresUserInRequest() throws Exception {
        choose(dad, "{\"themePack\":\"water-glass\"}").andExpect(status().isOk());

        mvc.perform(put(THEME_PACK).queryParam("userId", dad.id().toString()).with(as(mom)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"themePack\":\"apricot\",\"userId\":%d,\"id\":%d}".formatted(dad.id(), dad.id())))
            .andExpect(status().isOk());

        assertPack(dad, "water-glass");
        assertPack(mom, "apricot");
    }


    @Test
    @DisplayName("로그인하지 않으면 팩을 읽지도 바꾸지도 못한다")
    void rejectsAnonymous() throws Exception {
        mvc.perform(get(ME)).andExpect(status().isUnauthorized());
        int refused = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
            .perform(put(THEME_PACK).contentType(MediaType.APPLICATION_JSON).content("{\"themePack\":\"apricot\"}"))
            .andReturn().getResponse().getStatus();
        assertThat(refused).isIn(401, 403);
    }


    @Test
    @DisplayName("비어 있을 때만 저장하라고 하면 처음 한 번만 쓰고, 그 뒤에는 저장돼 있던 팩을 돌려준다")
    void onlyIfUnsetKeepsStoredPack() throws Exception {
        choose(mom, "{\"themePack\":\"apricot\",\"onlyIfUnset\":true}").andExpect(jsonPath("$.themePack").value("apricot"));
        choose(mom, "{\"themePack\":\"large-text\",\"onlyIfUnset\":true}").andExpect(status().isOk())
            .andExpect(jsonPath("$.themePack").value("apricot"));
        assertPack(mom, "apricot");
    }


    @Test
    @DisplayName("두 기기가 함께 비어 있을 때만 저장해도 두 응답과 저장된 팩이 모두 같다")
    void onlyIfUnsetRace() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService devices = Executors.newFixedThreadPool(2)) {
            List<Future<String>> answers = Stream.of("apricot", "large-text").map(pack -> devices.submit(() -> {
                start.await();
                return choose(mom, "{\"themePack\":\"" + pack + "\",\"onlyIfUnset\":true}").andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            })).toList();
            start.countDown();
            String first = answers.get(0).get(10, TimeUnit.SECONDS);
            assertThat(answers.get(1).get(10, TimeUnit.SECONDS)).isEqualTo(first);
            mvc.perform(get(ME).with(as(mom))).andExpect(result -> assertThat(first).contains(
                "\"" + JsonPath.read(result.getResponse().getContentAsString(), "$.themePack") + "\""));
        }
    }


    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"themePack\":null}", "{\"themePack\":\"\"}", "{\"themePack\":\"Apricot\"}", "{\"themePack\":\"살구\"}",
        "{\"themePack\":\"a b\"}", "{\"themePack\":\"apricot\\n\"}", "{\"themePack\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\"}"})
    @DisplayName("팩 이름이 없거나 꼴이 틀리면 거절하고 저장하지 않는다")
    void rejectsMalformedName(String body) throws Exception {
        choose(mom, body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get(ME).with(as(mom))).andExpect(jsonPath("$.themePack").isEmpty());
    }


    @Test
    @DisplayName("서버가 모르는 팩 이름도 꼴이 맞으면 32자까지 저장한다")
    void storesUnknownName() throws Exception {
        String name = "new-pack-2-" + "a".repeat(21);
        choose(mom, "{\"themePack\":\"" + name + "\"}").andExpect(status().isOk());
        assertPack(mom, name);
    }


    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("인증을 지난 뒤 사용자가 지워졌으면 저장했다고 답하지 않고 거절한다")
    void rejectsDeletedUser(boolean onlyIfUnset) throws Exception {
        users.deleteById(dad.id());

        choose(dad, "{\"themePack\":\"apricot\",\"onlyIfUnset\":%s}".formatted(onlyIfUnset)).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }


    @Test
    @DisplayName("먼저 읽어 둔 사용자를 나중에 저장해도 고른 팩을 덮지 않는다")
    void staleUserSaveKeepsPack() throws Exception {
        AppUser stale = users.findById(mom.id()).orElseThrow();
        choose(mom, "{\"themePack\":\"apricot\"}").andExpect(status().isOk());

        stale.rename("새 이름");
        users.save(stale);

        assertPack(mom, "apricot");
    }


    private ResultActions choose(AppUser user, String body) throws Exception {
        return mvc.perform(put(THEME_PACK).with(as(user)).contentType(MediaType.APPLICATION_JSON).content(body));
    }


    private void assertPack(AppUser user, String pack) throws Exception {
        mvc.perform(get(ME).with(as(user))).andExpect(status().isOk()).andExpect(jsonPath("$.themePack").value(pack));
    }


    private static RequestPostProcessor as(AppUser user) {
        CurrentUser principal = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        return SecurityMockMvcRequestPostProcessors.authentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }
}
