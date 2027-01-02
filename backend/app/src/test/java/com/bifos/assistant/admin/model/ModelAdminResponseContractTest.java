package com.bifos.assistant.admin.model;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.admin.model.application.GroupModelSettingService;
import com.bifos.assistant.admin.model.application.dto.AddedModelChange;
import com.bifos.assistant.admin.model.presentation.ModelAdminController;
import com.bifos.assistant.chat.modelchoice.application.GroupModelCatalogService;
import com.bifos.assistant.chat.modelchoice.application.ModelVisibilityService;
import com.bifos.assistant.chat.modelchoice.application.dto.CatalogRefresh;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelCatalog;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSource;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.usage.pricing.application.CostEstimator;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ModelAdminResponseContractTest {

    private static final CurrentUser MEMBER = new CurrentUser(1L, "kid@example.com", "아이", 10L, UserRole.MEMBER);
    private static final CurrentUser ADMIN = new CurrentUser(2L, "dad@example.com", "아빠", 10L, UserRole.ADMIN);
    private static final String CATALOG = "/api/v1/admin/model-catalog";
    private static final String HIDDEN = "/api/v1/admin/model-hidden";
    private static final String ADDED_MODELS = "/api/v1/admin/model-tiers/personal/personal/added-models";

    private final GroupModelCatalogService groupCatalog = mock(GroupModelCatalogService.class);
    private final ModelVisibilityService visibility = mock(ModelVisibilityService.class);
    private final GroupModelSettingService groupSettings = mock(GroupModelSettingService.class);
    private final CostEstimator costs = mock(CostEstimator.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ModelAdminController(
        new CurrentUserProvider(),
        visibility,
        groupSettings,
        groupCatalog,
        costs))
        .setControllerAdvice(new GlobalExceptionHandler())
        .alwaysExpect(matchesContract("admin"))
        .build();


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }


    @Test
    @DisplayName("MEMBER 역할의 다시 읽기는 403 이고 Hermes 에 묻는 서비스를 부르지 않는다")
    void forbidsMemberBeforeAskingHermes() throws Exception {
        signIn(MEMBER);

        mvc.perform(post(CATALOG + "/refresh"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(get(CATALOG))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(groupCatalog);
    }


    @Test
    @DisplayName("관리자는 다시 읽은 결과와 마지막으로 다시 읽은 시각을 받는다")
    void adminGetsStatusAndRefreshedAt() throws Exception {
        signIn(ADMIN);
        when(groupCatalog.refreshAll())
            .thenReturn(new CatalogRefresh(CatalogRefresh.Status.REUSED, Instant.parse("2026-01-01T00:00:00Z")));

        mvc.perform(post(CATALOG + "/refresh"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REUSED"))
            .andExpect(jsonPath("$.refreshedAt").value("2026-01-01T00:00:00Z"));
    }


    @Test
    @DisplayName("다시 읽지 못해도 200 으로 FAILED 를 답하고 성공한 적이 없으면 시각이 null 이다")
    void failureIsAnsweredAsStatusNotError() throws Exception {
        signIn(ADMIN);
        when(groupCatalog.refreshAll()).thenReturn(new CatalogRefresh(CatalogRefresh.Status.FAILED, null));

        mvc.perform(post(CATALOG + "/refresh"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.refreshedAt").value(nullValue()));
    }


    @Test
    @DisplayName("관리자 모델 목록은 provider 마다 가격을 모르는 모델을 알리고, 가격표를 읽지 못했으면 null 이다")
    void listsUnpricedModels() throws Exception {
        signIn(ADMIN);
        var priced = new HermesModelCatalog.Provider("example", "Example", List.of("model-a", "model-b"), Map.of());
        var unknown = new HermesModelCatalog.Provider("other", "Other", List.of("model-c"), Map.of());
        when(groupCatalog.catalogWithDiagnostics()).thenReturn(new GroupModelCatalog(List.of(priced, unknown), List.of("low")));
        when(costs.unpricedModels("example", List.of("model-a", "model-b"))).thenReturn(Optional.of(List.of("model-b")));
        when(costs.unpricedModels("other", List.of("model-c"))).thenReturn(Optional.empty());

        mvc.perform(get(CATALOG))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.catalog.providers[0].unpricedModels[0]").value("model-b"))
            .andExpect(jsonPath("$.catalog.providers[0].unpricedModels.length()").value(1))
            .andExpect(jsonPath("$.catalog.providers[1].unpricedModels").value(nullValue()));
    }


    @Test
    @DisplayName("관리자는 그룹 카탈로그와 숨김 후보에서 모델별 reasoning 지원을 받는다")
    void readsCatalogAndHiddenCandidates() throws Exception {
        signIn(ADMIN);
        var provider = new HermesModelCatalog.Provider("example", "Example", List.of("model-a"), Map.of());
        var catalog = new GroupModelCatalog(List.of(provider), List.of("low"));
        when(groupCatalog.catalogWithDiagnostics()).thenReturn(catalog);
        when(groupCatalog.hideCandidates()).thenReturn(catalog);

        mvc.perform(get(CATALOG))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.catalog.providers[0].reasoning['model-a'].support").value("UNKNOWN"));
        mvc.perform(get(HIDDEN + "/candidates"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.catalog.providers[0].reasoning['model-a'].support").value("UNKNOWN"))
            .andExpect(jsonPath("$.catalog.providers[0].reasoningCapable").doesNotExist());
    }


    @Test
    @DisplayName("관리자 모델 목록 진단은 제외 사유와 집계만 전달한다")
    void returnsCatalogDiagnostics() throws Exception {
        signIn(ADMIN);
        var diagnostics = new GroupModelCatalog.Diagnostics(2, 1, 0, 1,
            List.of(new GroupModelCatalog.ExcludedModel("example", "new-model",
                GroupModelCatalog.ExclusionReason.NOT_IN_ALL_PROFILES, 1)),
            List.of(new GroupModelCatalog.UnauthenticatedProvider("example", 1)));
        when(groupCatalog.catalogWithDiagnostics()).thenReturn(new GroupModelCatalog(List.of(), List.of("low"), diagnostics));

        mvc.perform(get(CATALOG))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.catalog.diagnostics.profileCount").value(2))
            .andExpect(jsonPath("$.catalog.diagnostics.staleProfiles").value(1))
            .andExpect(jsonPath("$.catalog.diagnostics.excludedModels[0].reason").value("NOT_IN_ALL_PROFILES"))
            .andExpect(jsonPath("$.catalog.diagnostics.excludedModels[0].offeringProfiles").value(1))
            .andExpect(jsonPath("$.catalog.diagnostics.unauthenticatedProviders[0].profileCount").value(1))
            .andExpect(jsonPath("$.catalog.diagnostics.profiles").doesNotExist());
    }


    @Test
    @DisplayName("카탈로그와 숨김 후보를 읽지 못하면 200 응답에 catalog null 을 담는다")
    void returnsNullCatalogWhenUnavailable() throws Exception {
        signIn(ADMIN);
        var unavailable = new ApiException(ErrorCode.HERMES_UNAVAILABLE, "목록을 읽지 못했다");
        when(groupCatalog.catalogWithDiagnostics()).thenThrow(unavailable);
        when(groupCatalog.hideCandidates()).thenThrow(unavailable);

        mvc.perform(get(CATALOG)).andExpect(status().isOk()).andExpect(jsonPath("$.catalog").value(nullValue()));
        mvc.perform(get(HIDDEN + "/candidates"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.catalog").value(nullValue()));
    }


    @Test
    @DisplayName("provider 전체를 숨기면 조회에는 model null 이 오고 저장에서 model 을 생략해도 204 로 답한다")
    void readsAndReplacesHiddenModels() throws Exception {
        signIn(ADMIN);
        var provider = new HiddenModels.Entry("example", null);
        when(visibility.hidden()).thenReturn(new HiddenModels(List.of(provider)));

        mvc.perform(get(HIDDEN))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.entries[0].model").value(nullValue()));
        mvc.perform(put(HIDDEN)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"entries\":[{\"provider\":\"example\"}]}"))
            .andExpect(status().isNoContent())
            .andExpect(content().string(""));

        verify(visibility).save(ADMIN, List.of(provider));
    }


    @Test
    @DisplayName("그룹 단계 조회는 비어 있는 공용 단계와 개인 구독 범주의 모델을 함께 돌려준다")
    void readsGroupTiersAndPersonalModels() throws Exception {
        signIn(ADMIN);
        var emptyTier = new ModelTierOptions.Tier(ModelTier.INSTANT, "Instant", null, null, null);
        var model = new GroupModelTiers.Model("model-a", "Model A", List.of(), ModelSource.LISTED);
        var personal = new GroupModelTiers.PersonalCategoryView(
            "personal", "개인 구독", true, true, false,
            List.of(new ModelTierOptions.Tier(ModelTier.INSTANT, "Instant", null, "model-a", "Model A", null)),
            List.of(model), List.of("example"), false, null,
            Arrays.stream(ModelProviderDeclaration.ModelOmission.values())
                .map(reason -> new ModelProviderDeclaration.OmittedModel("model-" + reason, reason)).toList(),
            List.of("model-b"));
        when(groupSettings.read(ADMIN))
            .thenReturn(new GroupModelTiers(List.of(emptyTier), ModelTier.INSTANT, "personal", null, null, true, List.of(personal)));

        mvc.perform(get("/api/v1/admin/model-tiers"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tiers[0].provider").value(nullValue()))
            .andExpect(jsonPath("$.groupDefaultCategory").value("personal"))
            .andExpect(jsonPath("$.personal[0].models[0].id").value("model-a"))
            .andExpect(jsonPath("$.personal[0].models[0].source").value("LISTED"))
            .andExpect(jsonPath("$.personal[0].omittedModels[0].reason").value("NO_IMAGE_INPUT"))
            .andExpect(jsonPath("$.personal[0].tiers[0].modelLabel").value("Model A"))
            .andExpect(jsonPath("$.personal[0].runtimeVersion").value(nullValue()));
    }


    @Test
    @DisplayName("이름 하나를 추가하고 지우는 요청은 204 로 답하고 그 이름만 넘긴다")
    void changesOneAddedModel() throws Exception {
        signIn(ADMIN);

        for (AddedModelChange change : AddedModelChange.values()) {
            mvc.perform(patch(ADDED_MODELS)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"change\":\"" + change + "\",\"model\":\"model-b\"}"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
            verify(groupSettings).changeAddedModel(ADMIN, "personal", change, "model-b");
        }
    }


    @Test
    @DisplayName("바꾸는 방법이나 이름이 없는 요청은 400, 관리자가 아닌 요청은 403 이고 설정을 바꾸지 않는다")
    void rejectsInvalidAddedModelChange() throws Exception {
        signIn(ADMIN);
        for (String body : List.of("{}", "{\"change\":\"ADD\",\"model\":\" \"}", "{\"model\":\"model-b\"}", "{\"change\":\"SET\",\"model\":\"model-b\"}")) {
            mvc.perform(patch(ADDED_MODELS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }

        signIn(MEMBER);
        mvc.perform(patch(ADDED_MODELS)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"change\":\"ADD\",\"model\":\"model-b\"}"))
            .andExpect(status().isForbidden());

        verifyNoInteractions(groupSettings);
    }
}
