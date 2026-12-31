package com.bifos.assistant.chat.modelchoice;

import static com.bifos.assistant.hermes.application.dto.ReasoningCapability.Support.SUPPORTED;
import static com.bifos.assistant.hermes.application.dto.ReasoningCapability.Support.UNKNOWN;
import static com.bifos.assistant.hermes.application.dto.ReasoningCapability.Support.UNSUPPORTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.modelchoice.application.GroupModelCatalogService;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelVisibilityService;
import com.bifos.assistant.chat.modelchoice.application.dto.CatalogRefresh;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelCatalog;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelCatalog.ExcludedModel;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelCatalog.ExclusionReason;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelCatalog.UnauthenticatedProvider;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog.Provider;
import com.bifos.assistant.hermes.application.dto.ReasoningCapability;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 그룹 목록이 켜진 에이전트 profile 목록의 교집합이고 숨길 모델의 후보가 합집합인지 본다.
 *
 * <p>에이전트 판정과 profile 목록 캐시는 실제 서비스가 하게 하고 저장소와 Hermes 만 대역으로 둔다.
 */
class GroupModelCatalogServiceTest {

    private final HermesModelClient hermes = mock(HermesModelClient.class);
    private final AgentRepository agentRepository = mock(AgentRepository.class);
    private final ModelVisibilityService visibility = mock(ModelVisibilityService.class);
    private final List<Agent> agents = new ArrayList<>();
    private final ModelProviderDeclarations declarations = mock(ModelProviderDeclarations.class);

    private GroupModelCatalogService service;


    @BeforeEach
    void setUp() {
        when(visibility.hidden()).thenReturn(HiddenModels.none());
        when(agentRepository.findByEnabledTrueOrderByCodeAsc()).thenReturn(agents);
        AgentService agentService = new AgentService(agentRepository);
        ModelOptionsService options = new ModelOptionsService(
            hermes, visibility, Duration.ofMinutes(10));
        service = new GroupModelCatalogService(agentService, options, declarations);
    }


    private void agentOf(String code, String profile) {
        agents.add(Agent.of(
            code,
            code,
            profile,
            "http://agent-runtime.test/p/" + profile,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            1L));
    }


    private void catalogOf(String profile, Provider... providers) {
        when(hermes.readCatalog("http://agent-runtime.test/p/" + profile, profile))
            .thenReturn(new HermesModelCatalog(null, null, List.of(providers)));
    }


    private static Provider provider(String slug, String... models) {
        return new Provider(slug, slug + " 이름", List.of(models), Map.of());
    }


    @Test
    @DisplayName("모든 profile 에 있는 provider 와 모델만 첫 profile 의 차례대로 남긴다")
    void keepsOnlyProvidersAndModelsEveryProfileOffersInFirstProfileOrder() {
        agentOf("dad", "dad-profile");
        agentOf("kid", "kid-profile");
        catalogOf("dad-profile", provider("openai-codex", "b", "a", "c"), provider("anthropic", "x"));
        catalogOf("kid-profile", provider("openai-codex", "a", "b"), provider("openrouter", "x"));

        GroupModelCatalog catalog = service.catalog();

        assertThat(catalog.providers()).extracting(Provider::slug).containsExactly("openai-codex");
        assertThat(catalog.providers().getFirst().name()).isEqualTo("openai-codex 이름");
        assertThat(catalog.providers().getFirst().models()).containsExactly("b", "a");
        assertThat(catalog.reasoningEfforts()).isEqualTo(ModelChoice.REASONING_EFFORTS);
    }


    @Test
    @DisplayName("공용 목록에서 provider 선언의 개인 구독 provider 만 빼고 Anthropic 직접 호출은 남긴다")
    void dropsPersonalSubscriptionProvidersOnly() {
        agentOf("dad", "dad-profile");
        catalogOf("dad-profile",
            provider("openai-codex", "a"), provider("claude-subscription", "sonnet"), provider("anthropic", "claude-x"));
        when(declarations.personalProviders()).thenReturn(Set.of("claude-subscription"));

        GroupModelCatalog catalog = service.catalog();

        assertThat(catalog.providers()).extracting(Provider::slug).containsExactly("openai-codex", "anthropic");
        assertThat(catalog.offers("anthropic", "claude-x")).isTrue();
        assertThat(service.hideCandidates().providers()).extracting(Provider::slug).contains("claude-subscription");
    }


    @Test
    @DisplayName("관리자 진단은 합집합과 교집합의 차이, 숨김, 개인 구독을 구별하고 고를 수 있는 모델은 바꾸지 않는다")
    void distinguishesExcludedModelsAndUnauthenticatedProfiles() {
        agentOf("dad", "dad-profile");
        agentOf("kid", "kid-profile");
        agentOf("other", "kid-profile");
        when(visibility.hidden()).thenReturn(new HiddenModels(List.of(new HiddenModels.Entry("openai-codex", "hidden"))));
        when(declarations.personalProviders()).thenReturn(Set.of("personal"));
        catalogOf("dad-profile", provider("openai-codex", "common", "only-one", "hidden"), provider("personal", "own"));
        when(hermes.readCatalog("http://agent-runtime.test/p/kid-profile", "kid-profile"))
            .thenReturn(new HermesModelCatalog(null, null, List.of(provider("openai-codex", "common", "hidden")),
                List.of("personal")));

        GroupModelCatalog catalog = service.catalogWithDiagnostics();

        assertThat(catalog.providers()).isEqualTo(service.catalog().providers());
        assertThat(catalog.diagnostics().profileCount()).isEqualTo(2);
        assertThat(catalog.diagnostics().cacheReadProfiles()).isEqualTo(2);
        assertThat(catalog.diagnostics().excludedModels()).containsExactly(
            new ExcludedModel("openai-codex", "only-one", ExclusionReason.NOT_IN_ALL_PROFILES, 1),
            new ExcludedModel("openai-codex", "hidden", ExclusionReason.HIDDEN, 2),
            new ExcludedModel("personal", "own", ExclusionReason.PERSONAL_CATEGORY, 1));
        assertThat(catalog.diagnostics().unauthenticatedProviders())
            .containsExactly(new UnauthenticatedProvider("personal", 1));
        verify(hermes, times(1)).readCatalog("http://agent-runtime.test/p/kid-profile", "kid-profile");
    }


    @Test
    @DisplayName("새로 읽기 실패 뒤 이전 목록과 다시 읽기 응답을 구별하며 목록이 늘어날 때도 교집합을 유지한다")
    void reportsRefreshReplyAndStaleSeparately() {
        agentOf("dad", "dad-profile");
        agentOf("kid", "kid-profile");
        catalogOf("dad-profile", provider("openai-codex", "common"));
        catalogOf("kid-profile", provider("openai-codex", "common"));
        assertThat(service.catalogWithDiagnostics().diagnostics().cacheReadProfiles()).isEqualTo(2);
        when(hermes.readCatalog("http://agent-runtime.test/p/dad-profile", "dad-profile", true))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        refreshedCatalogOf("kid-profile", provider("openai-codex", "common", "new"));

        assertThat(service.refreshAll().status()).isEqualTo(CatalogRefresh.Status.FAILED);
        GroupModelCatalog catalog = service.catalogWithDiagnostics();

        assertThat(catalog.providers().getFirst().models()).containsExactly("common");
        assertThat(catalog.diagnostics().cacheReadProfiles()).isZero();
        assertThat(catalog.diagnostics().refreshReplyProfiles()).isEqualTo(1);
        assertThat(catalog.diagnostics().staleProfiles()).isEqualTo(1);
        assertThat(catalog.diagnostics().excludedModels())
            .containsExactly(new ExcludedModel("openai-codex", "new", ExclusionReason.NOT_IN_ALL_PROFILES, 1));
    }


    private void refreshedCatalogOf(String profile, Provider... providers) {
        when(hermes.readCatalog("http://agent-runtime.test/p/" + profile, profile, true))
            .thenReturn(new HermesModelCatalog(null, null, List.of(providers)));
    }


    @Test
    @DisplayName("Hermes 가 다시 읽기에만 주는 새 모델은 전체 다시 읽기 전에는 그룹 목록에 없고 뒤에는 있다")
    void refreshAllBringsModelsOnlyRefreshReveals() {
        agentOf("dad", "dad-profile");
        agentOf("kid", "kid-profile");
        catalogOf("dad-profile", provider("openai-codex", "old"));
        catalogOf("kid-profile", provider("openai-codex", "old"));
        refreshedCatalogOf("dad-profile", provider("openai-codex", "old", "new"));
        refreshedCatalogOf("kid-profile", provider("openai-codex", "old", "new"));
        assertThat(service.catalog().providers().getFirst().models()).containsExactly("old");

        CatalogRefresh result = service.refreshAll();

        assertThat(result.status()).isEqualTo(CatalogRefresh.Status.REFRESHED);
        assertThat(result.refreshedAt()).isNotNull();
        assertThat(service.catalog().providers().getFirst().models()).containsExactly("old", "new");
    }


    @Test
    @DisplayName("한 profile 이 다시 읽기에 실패해도 나머지를 끝까지 읽어 새 목록을 들고 결과는 FAILED 다")
    void refreshAllKeepsGoingAfterOneProfileFails() {
        agentOf("dad", "dad-profile");
        agentOf("kid", "kid-profile");
        catalogOf("dad-profile", provider("openai-codex", "old"));
        catalogOf("kid-profile", provider("openai-codex", "old"));
        when(hermes.readCatalog("http://agent-runtime.test/p/dad-profile", "dad-profile", true))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        refreshedCatalogOf("kid-profile", provider("openai-codex", "old", "new"));

        CatalogRefresh result = service.refreshAll();

        assertThat(result).isEqualTo(new CatalogRefresh(CatalogRefresh.Status.FAILED, null));
        verify(hermes, times(1)).readCatalog("http://agent-runtime.test/p/kid-profile", "kid-profile", true);
        // 교집합이라 그룹 목록은 그대로지만, 성공한 profile 은 새 목록을 들고 있어 숨길 후보(합집합)에 새 모델이 보인다.
        assertThat(service.catalog().providers().getFirst().models()).containsExactly("old");
        assertThat(service.hideCandidates().providers().getFirst().models()).containsExactly("old", "new");
    }


    @Test
    @DisplayName("바로 다시 부른 전체 다시 읽기는 Hermes 를 부르지 않고 REUSED 다")
    void refreshAllRightAgainIsReused() {
        agentOf("dad", "dad-profile");
        refreshedCatalogOf("dad-profile", provider("openai-codex", "a"));
        CatalogRefresh first = service.refreshAll();

        CatalogRefresh second = service.refreshAll();

        assertThat(second).isEqualTo(new CatalogRefresh(CatalogRefresh.Status.REUSED, first.refreshedAt()));
        verify(hermes, times(1)).readCatalog("http://agent-runtime.test/p/dad-profile", "dad-profile", true);
    }


    @Test
    @DisplayName("켜진 에이전트가 없으면 물을 profile 이 없어 REFRESHED 와 null 시각이다")
    void refreshAllWithoutAgentsIsRefreshedWithoutTime() {
        assertThat(service.refreshAll()).isEqualTo(new CatalogRefresh(CatalogRefresh.Status.REFRESHED, null));
    }


    @Test
    @DisplayName("같은 profile 을 가리키는 에이전트는 한 번만 읽는다")
    void readsSharedProfileOnlyOnce() {
        agentOf("dad", "shared-profile");
        agentOf("mom", "shared-profile");
        catalogOf("shared-profile", provider("openai-codex", "a"));

        assertThat(service.catalog().providers()).hasSize(1);
        verify(hermes, times(1)).readCatalog(eq("http://agent-runtime.test/p/shared-profile"), eq("shared-profile"));
    }


    @Test
    @DisplayName("profile 마다 밝힌 reasoning 지원이 다르면 그 칸은 모름으로 둔다")
    void marksReasoningUnknownWhenProfilesDisagree() {
        agentOf("dad", "dad-profile");
        agentOf("kid", "kid-profile");
        catalogOf("dad-profile", new Provider("openai-codex", "ChatGPT", List.of("a"), Map.of(
            "a", new ReasoningCapability(SUPPORTED, SUPPORTED))));
        catalogOf("kid-profile", new Provider("openai-codex", "ChatGPT", List.of("a"), Map.of(
            "a", new ReasoningCapability(SUPPORTED, UNSUPPORTED))));

        ReasoningCapability capability = service.catalog().providers().getFirst().reasoning().get("a");

        assertThat(capability).isEqualTo(new ReasoningCapability(SUPPORTED, UNKNOWN));
    }


    @Test
    @DisplayName("그룹이 숨긴 모델은 그룹 목록에도 없다")
    void leavesOutHiddenModels() {
        when(visibility.hidden()).thenReturn(new HiddenModels(List.of(new HiddenModels.Entry("openai-codex", "a"))));
        agentOf("dad", "dad-profile");
        catalogOf("dad-profile", provider("openai-codex", "a", "b"));

        assertThat(service.catalog().providers().getFirst().models()).containsExactly("b");
    }


    @Test
    @DisplayName("켜진 에이전트가 없으면 빈 목록이다")
    void returnsEmptyListWithoutEnabledAgents() {
        assertThat(service.catalog().providers()).isEmpty();
    }


    @Test
    @DisplayName("한 profile 이라도 목록을 한 번도 읽지 못했으면 읽기 실패를 그대로 올린다")
    void propagatesFailureWhenAnyProfileWasNeverRead() {
        agentOf("dad", "dad-profile");
        agentOf("kid", "kid-profile");
        catalogOf("dad-profile", provider("openai-codex", "a"));
        when(hermes.readCatalog("http://agent-runtime.test/p/kid-profile", "kid-profile"))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        assertThatThrownBy(() -> service.catalog())
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
    }


    @Test
    @DisplayName("숨길 모델의 후보는 어느 profile 에든 있는 provider 와 모델을 첫 profile 의 차례 뒤에 붙여 모두 담는다")
    void hideCandidatesAreTheUnionOfEveryProfile() {
        agentOf("dad", "dad-profile");
        agentOf("kid", "kid-profile");
        catalogOf("dad-profile", provider("openai-codex", "b", "a"), provider("anthropic", "x"));
        catalogOf("kid-profile", provider("openai-codex", "a", "c"), provider("openrouter", "y"));

        GroupModelCatalog candidates = service.hideCandidates();

        assertThat(candidates.providers()).extracting(Provider::slug).containsExactly("openai-codex", "anthropic", "openrouter");
        assertThat(candidates.providers().getFirst().models()).containsExactly("b", "a", "c");
        assertThat(candidates.reasoningEfforts()).isEqualTo(ModelChoice.REASONING_EFFORTS);
        // 같은 profile 들의 교집합이면 한 profile 에만 있는 모델은 숨길 방법이 없다
        assertThat(service.catalog().providers().getFirst().models()).containsExactly("a");
    }


    @Test
    @DisplayName("숨길 모델의 후보에는 이미 숨긴 모델도 남아 풀 수 있다")
    void hideCandidatesKeepAlreadyHiddenModels() {
        when(visibility.hidden()).thenReturn(new HiddenModels(List.of(new HiddenModels.Entry("openai-codex", "a"))));
        agentOf("dad", "dad-profile");
        catalogOf("dad-profile", provider("openai-codex", "a", "b"), provider("anthropic", "x"));

        GroupModelCatalog candidates = service.hideCandidates();

        assertThat(candidates.providers().getFirst().models()).containsExactly("a", "b");
        assertThat(service.catalog().providers().getFirst().models()).containsExactly("b");
    }


    @Test
    @DisplayName("profile 마다 밝힌 reasoning 지원이 다르면 후보의 그 칸은 모름이고 한 profile 에만 있는 모델은 그 profile 의 값이다")
    void hideCandidatesMergeReasoningSupport() {
        agentOf("dad", "dad-profile");
        agentOf("kid", "kid-profile");
        catalogOf("dad-profile", new Provider("openai-codex", "ChatGPT", List.of("a", "only-dad"), Map.of(
            "a", new ReasoningCapability(SUPPORTED, SUPPORTED),
            "only-dad", new ReasoningCapability(SUPPORTED, SUPPORTED))));
        catalogOf("kid-profile", new Provider("openai-codex", "ChatGPT", List.of("a"), Map.of(
            "a", new ReasoningCapability(SUPPORTED, UNSUPPORTED))));

        Provider merged = service.hideCandidates().providers().getFirst();

        assertThat(merged.reasoning().get("a")).isEqualTo(new ReasoningCapability(SUPPORTED, UNKNOWN));
        assertThat(merged.reasoning().get("only-dad")).isEqualTo(new ReasoningCapability(SUPPORTED, SUPPORTED));
    }


    @Test
    @DisplayName("숨길 모델의 후보도 한 profile 이라도 목록을 한 번도 읽지 못했으면 읽기 실패를 그대로 올린다")
    void hideCandidatesPropagateFailureWhenAnyProfileWasNeverRead() {
        agentOf("dad", "dad-profile");
        agentOf("kid", "kid-profile");
        catalogOf("dad-profile", provider("openai-codex", "a"));
        when(hermes.readCatalog("http://agent-runtime.test/p/kid-profile", "kid-profile"))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        assertThatThrownBy(() -> service.hideCandidates())
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
    }
}
