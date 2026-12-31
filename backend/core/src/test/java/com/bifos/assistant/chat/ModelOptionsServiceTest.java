package com.bifos.assistant.chat;

import static com.bifos.assistant.hermes.application.dto.ReasoningCapability.Support.SUPPORTED;
import static com.bifos.assistant.hermes.application.dto.ReasoningCapability.Support.UNKNOWN;
import static com.bifos.assistant.hermes.application.dto.ReasoningCapability.Support.UNSUPPORTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.modelchoice.application.dto.CatalogRefresh;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelOptions;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelVisibilityService;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog.Provider;
import com.bifos.assistant.hermes.application.dto.ReasoningCapability;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 모델 목록을 profile 마다 들고 있는 것과, 들고 있던 목록으로 Hermes 실패를 넘기는 것을 본다.
 *
 * <p>에이전트는 저장소 대역에서 code 로 꺼내 넘긴다. 권한 확인은 부르는 쪽이 끝낸 뒤다.
 */
class ModelOptionsServiceTest {

    private static final Duration TTL = Duration.ofMinutes(10);

    private final CurrentUser dad = new CurrentUser(1L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final HermesModelClient hermes = mock(HermesModelClient.class);
    private final AgentRepository agentRepository = mock(AgentRepository.class);
    private final ModelVisibilityService visibility = mock(ModelVisibilityService.class);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));

    private ModelOptionsService service;


    @BeforeEach
    void setUp() {
        when(visibility.hidden()).thenReturn(HiddenModels.none());
        service = new ModelOptionsService(hermes, visibility, TTL, clock);
        agentOf("dad", "dad-profile", true);
        agentOf("kid", "kid-profile", true);
    }


    private static HermesModelCatalog catalog(String defaultProvider, Provider... providers) {
        return new HermesModelCatalog(defaultProvider, "example-model", List.of(providers));
    }


    private static Provider provider(String slug, String... models) {
        return new Provider(slug, slug, List.of(models), Map.of());
    }


    private ModelOptions options(String code) {
        return service.optionsForAgent(agentRepository.findByCode(code).orElseThrow());
    }


    private void agentOf(String code, String profile, boolean enabled) {
        Agent agent = Agent.of(
            code,
            code,
            profile,
            "http://agent-runtime.test/p/" + profile,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            dad.id());
        agent.changeEnabled(enabled);
        when(agentRepository.findByCode(code)).thenReturn(Optional.of(agent));
    }


    @Test
    @DisplayName("같은 profile 을 두 번 물으면 Hermes 를 한 번만 부른다")
    void callsHermesOnlyOnceForSameProfileAskedTwice() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")));

        ModelOptions first = options("dad");
        ModelOptions second = options("dad");

        assertThat(second).isEqualTo(first);
        assertThat(first.defaultProvider()).isEqualTo("openai-codex");
        assertThat(first.defaultModel()).isEqualTo("example-model");
        assertThat(first.providers()).extracting(Provider::models).containsExactly(List.of("a"));
        verify(hermes, times(1)).readCatalog("http://agent-runtime.test/p/dad-profile", "dad-profile");
    }


    @Test
    @DisplayName("들고 있는 시간이 지나기 직전까지는 들고 있고 지나면 다시 부른다")
    void holdsUntilJustBeforeExpiryAndCallsAgainAfter() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "old")))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "new")));

        options("dad");
        clock.advance(TTL.minusSeconds(1));
        assertThat(options("dad").providers().get(0).models()).containsExactly("old");
        verify(hermes, times(1)).readCatalog(anyString(), anyString());

        clock.advance(Duration.ofSeconds(1));
        assertThat(options("dad").providers().get(0).models()).containsExactly("new");
        verify(hermes, times(2)).readCatalog(anyString(), anyString());
    }


    @Test
    @DisplayName("다시 읽다 Hermes 가 실패하면 들고 있던 목록을 돌려주고 1분 동안은 Hermes 를 부르지 않다가 1분이 지나면 다시 읽는다")
    void returnsHeldListWithoutCallingHermesForOneMinuteAfterFailedRereadThenRereads() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "old")))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "new")));
        options("dad");

        clock.advance(TTL);
        ModelOptions stale = options("dad");
        clock.advance(Duration.ofSeconds(59));
        ModelOptions withinDelay = options("dad");

        assertThat(stale.providers().get(0).models()).containsExactly("old");
        assertThat(withinDelay.providers().get(0).models()).containsExactly("old");
        verify(hermes, times(2)).readCatalog(anyString(), anyString());

        clock.advance(Duration.ofSeconds(1));
        ModelOptions recovered = options("dad");

        assertThat(recovered.providers().get(0).models()).containsExactly("new");
        verify(hermes, times(3)).readCatalog(anyString(), anyString());
    }


    @Test
    @DisplayName("다시 읽기는 들고 있는 시간이 남았어도 Hermes 를 불러 새 목록으로 바꾼다")
    void refreshBypassesCacheAndReplacesHeldCatalog() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "substitute")));
        when(hermes.readCatalog(anyString(), anyString(), eq(true)))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "substitute", "real")));
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        options("dad");

        ModelOptions refreshed = service.refreshedOptionsForAgent(agent);

        assertThat(refreshed.providers().get(0).models()).containsExactly("substitute", "real");
        assertThat(options("dad").providers().get(0).models()).containsExactly("substitute", "real");
        verify(hermes, times(1)).readCatalog(anyString(), anyString(), eq(true));
        verify(hermes, times(1)).readCatalog(anyString(), anyString());
    }


    @Test
    @DisplayName("다시 읽기는 같은 profile 에 30초 안에 몰려도 Hermes 를 한 번만 부르고 30초가 지나면 다시 읽는다")
    void refreshIsLimitedToOncePerInterval() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")));
        when(hermes.readCatalog(anyString(), anyString(), eq(true)))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")));
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        options("dad");

        service.refreshedOptionsForAgent(agent);
        clock.advance(ModelOptionsService.MIN_REFRESH_INTERVAL.minusSeconds(1));
        service.refreshedOptionsForAgent(agent);
        verify(hermes, times(1)).readCatalog(anyString(), anyString(), eq(true));

        clock.advance(Duration.ofSeconds(1));
        service.refreshedOptionsForAgent(agent);
        verify(hermes, times(2)).readCatalog(anyString(), anyString(), eq(true));
    }


    @Test
    @DisplayName("다시 읽기가 다른 profile 의 간격에 막히지 않는다")
    void refreshIntervalIsPerProfile() {
        when(hermes.readCatalog(anyString(), anyString(), eq(true)))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")));
        Agent dadAgent = agentRepository.findByCode("dad").orElseThrow();
        Agent kidAgent = agentRepository.findByCode("kid").orElseThrow();

        service.refreshedOptionsForAgent(dadAgent);
        service.refreshedOptionsForAgent(kidAgent);

        verify(hermes, times(1)).readCatalog("http://agent-runtime.test/p/dad-profile", "dad-profile", true);
        verify(hermes, times(1)).readCatalog("http://agent-runtime.test/p/kid-profile", "kid-profile", true);
    }


    @Test
    @DisplayName("다시 읽다 Hermes 가 실패하면 들고 있던 목록을 돌려준다")
    void refreshFailureReturnsHeldCatalog() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "old")));
        when(hermes.readCatalog(anyString(), anyString(), eq(true)))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        options("dad");

        ModelOptions refreshed = service.refreshedOptionsForAgent(agent);

        assertThat(refreshed.providers().get(0).models()).containsExactly("old");
    }


    @Test
    @DisplayName("결과를 묻는 다시 읽기는 새로 읽으면 REFRESHED 와 그 시각을, 30초 안에는 Hermes 를 부르지 않고 REUSED 와 앞 시각을 답한다")
    void refreshReportsRefreshedThenReusedWithinInterval() {
        when(hermes.readCatalog(anyString(), anyString(), eq(true)))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")));
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        Instant first = clock.instant();

        CatalogRefresh refreshed = service.refresh(agent);
        clock.advance(ModelOptionsService.MIN_REFRESH_INTERVAL.minusSeconds(1));
        CatalogRefresh reused = service.refresh(agent);

        assertThat(refreshed).isEqualTo(new CatalogRefresh(CatalogRefresh.Status.REFRESHED, first));
        assertThat(reused).isEqualTo(new CatalogRefresh(CatalogRefresh.Status.REUSED, first));
        verify(hermes, times(1)).readCatalog(anyString(), anyString(), eq(true));
    }


    @Test
    @DisplayName("무효화는 다시 읽기 간격 안이어도 Hermes 를 다시 불러 새 목록으로 바꾼다")
    void invalidateRereadsWithinInterval() {
        when(hermes.readCatalog(anyString(), anyString(), eq(true)))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a"), provider("personal-sub", "m1")));
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        service.refresh(agent);
        clock.advance(Duration.ofSeconds(1));

        CatalogRefresh result = service.invalidate(agent);

        assertThat(result.status()).isEqualTo(CatalogRefresh.Status.REFRESHED);
        verify(hermes, times(2)).readCatalog(anyString(), anyString(), eq(true));
        assertThat(service.unfilteredForAgent(agent).providers()).extracting(Provider::slug).contains("personal-sub");
    }


    @Test
    @DisplayName("한 번도 읽지 못한 profile 의 다시 읽기가 실패해도 예외 없이 FAILED 와 null 시각을 답한다")
    void refreshOfNeverReadProfileFailsWithoutThrowing() {
        when(hermes.readCatalog(anyString(), anyString(), eq(true)))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        Agent agent = agentRepository.findByCode("dad").orElseThrow();

        CatalogRefresh result = service.refresh(agent);

        assertThat(result).isEqualTo(new CatalogRefresh(CatalogRefresh.Status.FAILED, null));
    }


    @Test
    @DisplayName("실패한 직후 30초 안의 다시 읽기는 Hermes 를 부르지 않고 FAILED 를 답하며 앞서 성공한 시각을 지킨다")
    void refreshRightAfterFailureStaysFailedAndKeepsLastSuccess() {
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        when(hermes.readCatalog(anyString(), anyString(), eq(true)))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")));
        Instant succeeded = clock.instant();
        service.refresh(agent);
        clock.advance(ModelOptionsService.MIN_REFRESH_INTERVAL);
        when(hermes.readCatalog(anyString(), anyString(), eq(true)))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        CatalogRefresh failed = service.refresh(agent);
        clock.advance(Duration.ofSeconds(5));
        CatalogRefresh again = service.refresh(agent);

        assertThat(failed).isEqualTo(new CatalogRefresh(CatalogRefresh.Status.FAILED, succeeded));
        assertThat(again).isEqualTo(new CatalogRefresh(CatalogRefresh.Status.FAILED, succeeded));
        verify(hermes, times(2)).readCatalog(anyString(), anyString(), eq(true));
    }


    @Test
    @DisplayName("앞 시도가 Hermes 의 답을 기다리는 동안 온 다시 읽기는 앞서 실패했더라도 REUSED 다")
    void refreshDuringInFlightAttemptIsReused() {
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        when(hermes.readCatalog(anyString(), anyString(), eq(true)))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        service.refresh(agent);
        clock.advance(ModelOptionsService.MIN_REFRESH_INTERVAL);
        CatalogRefresh[] during = new CatalogRefresh[1];
        // 앞 stub 이 예외를 던지므로 when(...) 으로 다시 걸면 거는 순간 예외가 난다.
        doAnswer(invocation -> {
            // Hermes 가 아직 답하지 않은 순간에 다른 요청이 들어온 것을 흉내 낸다.
            during[0] = service.refresh(agent);
            return catalog("openai-codex", provider("openai-codex", "a"));
        }).when(hermes).readCatalog(anyString(), anyString(), eq(true));

        CatalogRefresh outer = service.refresh(agent);

        assertThat(during[0]).isEqualTo(new CatalogRefresh(CatalogRefresh.Status.REUSED, null));
        assertThat(outer.status()).isEqualTo(CatalogRefresh.Status.REFRESHED);
    }


    @Test
    @DisplayName("profile 기본값은 들고 있는 목록에서 읽어 Hermes 를 다시 부르지 않는다")
    void readsProfileDefaultFromHeldCatalog() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")));
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        options("dad");

        ModelChoice profileDefault = service.profileDefaultOf(agent);

        assertThat(profileDefault).isEqualTo(ModelChoice.stored("openai-codex", "example-model", null));
        verify(hermes, times(1)).readCatalog(anyString(), anyString());
    }


    @Test
    @DisplayName("profile 기본값을 다시 읽다 Hermes 가 실패하면 들고 있던 값을 돌려준다")
    void returnsHeldProfileDefaultWhenRereadFails() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        service.profileDefaultOf(agent);

        clock.advance(TTL);

        assertThat(service.profileDefaultOf(agent))
            .isEqualTo(ModelChoice.stored("openai-codex", "example-model", null));
        verify(hermes, times(2)).readCatalog(anyString(), anyString());
    }


    @Test
    @DisplayName("profile 기본값을 한 번도 읽지 못했으면 HERMES UNAVAILABLE 을 삼키지 않는다")
    void profileDefaultThrowsHermesUnavailableWhenNeverRead() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        Agent agent = agentRepository.findByCode("dad").orElseThrow();

        assertThatThrownBy(() -> service.profileDefaultOf(agent))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
    }


    @Test
    @DisplayName("처음 읽다 실패하면 HERMES UNAVAILABLE 이고 실패를 들고 있지 않는다")
    void firstReadFailureIsHermesUnavailableAndFailureIsNotHeld() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")));

        assertThatThrownBy(() -> options("dad"))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
        assertThat(options("dad").providers()).hasSize(1);
    }


    @Test
    @DisplayName("다시 읽다 Hermes 가 답하지 않는 것과 다른 까닭으로 실패해도 들고 있던 목록을 돌려준다")
    void returnsHeldListWhenRereadFailsWithOtherErrorCode() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")))
            .thenThrow(new ApiException(ErrorCode.HERMES_PROFILE_KEY_MISSING, "no key"));
        options("dad");

        clock.advance(TTL);

        assertThat(options("dad").providers().get(0).models()).containsExactly("a");
        verify(hermes, times(2)).readCatalog(anyString(), anyString());
    }


    @Test
    @DisplayName("한 번도 읽지 못한 profile 은 Hermes 가 답하지 않는 것과 다른 까닭의 예외도 그대로 올린다")
    void rethrowsOtherErrorCodeWhenNeverRead() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenThrow(new ApiException(ErrorCode.HERMES_PROFILE_KEY_MISSING, "no key"));

        assertThatThrownBy(() -> options("dad"))
            .isInstanceOfSatisfying(
                ApiException.class,
                ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_PROFILE_KEY_MISSING));
    }


    @Test
    @DisplayName("profile 이 다르면 따로 부른다")
    void callsSeparatelyForDifferentProfile() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "a")));

        options("dad");
        options("kid");

        verify(hermes).readCatalog("http://agent-runtime.test/p/dad-profile", "dad-profile");
        verify(hermes).readCatalog("http://agent-runtime.test/p/kid-profile", "kid-profile");
    }


    @Test
    @DisplayName("기본 provider 를 맨 앞에 두고 나머지는 Hermes 가 준 차례를 지킨다")
    void putsDefaultProviderFirstAndKeepsHermesOrderForRest() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog(
                "openai-codex", provider("alpha", "a"), provider("openai-codex", "b"), provider("beta", "c")));

        ModelOptions options = options("dad");

        assertThat(options.providers()).extracting(Provider::slug).containsExactly("openai-codex", "alpha", "beta");
    }


    @Test
    @DisplayName("기본 provider 가 목록에 없으면 Hermes 가 준 차례 그대로다")
    void keepsHermesOrderWhenDefaultProviderNotInList() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog(null, provider("alpha", "a"), provider("beta", "b")));

        assertThat(options("dad").providers())
            .extracting(Provider::slug)
            .containsExactly("alpha", "beta");
    }


    @Test
    @DisplayName("Hermes 가 밝히지 않은 모델은 참으로 채우지 않고 UNKNOWN 으로 읽는다")
    void leavesUnstatedModelsUnknownInsteadOfTrue() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog(
                "openai-codex",
                new Provider(
                    "openai-codex",
                    "OpenAI Codex",
                    List.of("example-model", "example-model-mini", "example-model-new"),
                    Map.of(
                        "example-model", new ReasoningCapability(SUPPORTED, UNKNOWN),
                        "example-model-mini", new ReasoningCapability(UNSUPPORTED, UNKNOWN)))));

        Provider provider = options("dad").providers().get(0);

        assertThat(provider.reasoning())
            .isEqualTo(Map.of(
                "example-model", new ReasoningCapability(SUPPORTED, UNKNOWN),
                "example-model-mini", new ReasoningCapability(UNSUPPORTED, UNKNOWN)));
        assertThat(provider.reasoning().getOrDefault("example-model-new", ReasoningCapability.UNKNOWN_ALL))
            .isEqualTo(ReasoningCapability.UNKNOWN_ALL);
    }


    @Test
    @DisplayName("숨긴 모델의 reasoning 항목은 표에서 빠진다")
    void dropsReasoningEntriesOfHiddenModels() {
        when(visibility.hidden())
            .thenReturn(new HiddenModels(List.of(new HiddenModels.Entry("openai-codex", "example-model-mini"))));
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(catalog(
                "openai-codex",
                new Provider(
                    "openai-codex",
                    "OpenAI Codex",
                    List.of("example-model", "example-model-mini"),
                    Map.of(
                        "example-model", new ReasoningCapability(SUPPORTED, SUPPORTED),
                        "example-model-mini", new ReasoningCapability(UNSUPPORTED, UNKNOWN)))));

        Provider provider = options("dad").providers().get(0);

        assertThat(provider.models()).containsExactly("example-model");
        assertThat(provider.reasoning()).containsOnlyKeys("example-model");
    }


    @Test
    @DisplayName("none 은 끄기 지원이 SUPPORTED 이고 reasoning 이 UNSUPPORTED 가 아닌 모델에서만 고를 수 있다")
    void allowsNoneOnlyWhereDisableIsSupported() {
        when(hermes.readCatalog(anyString(), anyString()))
            .thenReturn(new HermesModelCatalog(
                "p",
                "can-off",
                List.of(new Provider(
                    "p",
                    "p",
                    List.of("can-off", "cannot-off", "unsaid-off", "no-reasoning", "unknown-reasoning"),
                    Map.of(
                        "can-off", new ReasoningCapability(SUPPORTED, SUPPORTED),
                        "cannot-off", new ReasoningCapability(SUPPORTED, UNSUPPORTED),
                        "unsaid-off", new ReasoningCapability(SUPPORTED, UNKNOWN),
                        "no-reasoning", new ReasoningCapability(UNSUPPORTED, SUPPORTED),
                        "unknown-reasoning", new ReasoningCapability(UNKNOWN, SUPPORTED))))));

        ModelOptions options = options("dad");

        assertThat(options.allowsEffort("p", "can-off", "none"))
            .as("disable SUPPORTED")
            .isTrue();
        assertThat(options.allowsEffort("p", "cannot-off", "none"))
            .as("disable UNSUPPORTED")
            .isFalse();
        assertThat(options.allowsEffort("p", "unsaid-off", "none"))
            .as("disable UNKNOWN")
            .isFalse();
        assertThat(options.allowsEffort("p", "no-reasoning", "none"))
            .as("support UNSUPPORTED")
            .isFalse();
        assertThat(options.allowsEffort("p", "unknown-reasoning", "none"))
            .as("support UNKNOWN")
            .isTrue();
        assertThat(options.allowsEffort("p", "missing", "none")).as("목록에 없는 모델").isFalse();
        assertThat(options.allowsEffort("other", "can-off", "none"))
            .as("다른 provider")
            .isFalse();
        assertThat(options.allowsEffort(null, null, "none")).as("기본 모델").isTrue();
        assertThat(options.allowsEffort("p", "cannot-off", "low"))
            .as("none 이 아닌 effort")
            .isTrue();
    }


    @Test
    @DisplayName("모델을 비운 none 은 기본 모델이 없으면 고를 수 없다")
    void rejectsNoneWithoutAnyModel() {
        ModelOptions options = new ModelOptions(
            null,
            null,
            List.of(new Provider(
                "p",
                "p",
                List.of("can-off"),
                Map.of("can-off", new ReasoningCapability(SUPPORTED, SUPPORTED)))),
            ModelChoice.REASONING_EFFORTS);

        assertThat(options.allowsEffort(null, null, "none")).isFalse();
        assertThat(options.allowsEffort(null, "can-off", "none"))
            .as("provider 를 비우면 그 모델을 가진 provider")
            .isTrue();
    }


    @Test
    @DisplayName("reasoningEfforts 는 대화가 고를 수 있는 effort 와 같다")
    void reasoningEffortsEqualEffortsConversationCanChoose() {
        when(hermes.readCatalog(anyString(), anyString())).thenReturn(catalog("openai-codex"));

        assertThat(options("dad").reasoningEfforts()).isEqualTo(ModelChoice.REASONING_EFFORTS);
    }


    @Test
    @DisplayName("같은 profile 의 API 주소를 바꾸면 옛 목록 없이 읽고 돌아와도 옛 캐시를 다시 쓰지 않는다")
    void changedRouteDiscardsPreviousScope() {
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        String first = agent.apiBaseUrl();
        String second = "http://other-runtime.test/p/dad-profile";
        when(hermes.readCatalog(first, agent.hermesProfile()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "old-route")))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "fresh-on-return")));
        when(hermes.readCatalog(second, agent.hermesProfile()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "new-route")));
        assertThat(service.optionsForAgent(agent).providers().getFirst().models()).containsExactly("old-route");

        agent.changeApiBaseUrl(second);
        assertThat(service.optionsForAgent(agent).providers().getFirst().models()).containsExactly("new-route");
        agent.changeApiBaseUrl(first);
        assertThat(service.optionsForAgent(agent).providers().getFirst().models()).containsExactly("fresh-on-return");
        verify(hermes, times(2)).readCatalog(first, agent.hermesProfile());
        verify(hermes).readCatalog(second, agent.hermesProfile());
    }


    @Test
    @DisplayName("같은 profile 과 주소라도 다른 주인의 실패는 앞선 주인의 목록으로 넘기지 않는다")
    void ownerChangeDoesNotUseHeldCatalog() {
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        Agent other = Agent.of("other", "other", agent.hermesProfile(), agent.apiBaseUrl(),
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, 2L);
        when(hermes.readCatalog(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "private-catalog")))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        service.optionsForAgent(agent);

        assertThatThrownBy(() -> service.optionsForAgent(other))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
        verify(hermes, times(2)).readCatalog(agent.apiBaseUrl(), agent.hermesProfile());
    }


    @Test
    @DisplayName("같은 주인과 profile, 주소라도 다른 에이전트의 목록은 새로 읽는다")
    void agentIdentityChangeDoesNotUseHeldCatalog() {
        Agent first = mock(Agent.class);
        Agent second = mock(Agent.class);
        for (Agent agent : List.of(first, second)) {
            when(agent.ownerUserId()).thenReturn(1L);
            when(agent.hermesProfile()).thenReturn("same-profile");
            when(agent.apiBaseUrl()).thenReturn("http://agent-runtime.test/p/same-profile");
        }
        when(first.id()).thenReturn(9L);
        when(second.id()).thenReturn(10L);
        when(hermes.readCatalog(first.apiBaseUrl(), first.hermesProfile()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "old-agent")))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "new-agent")));
        service.optionsForAgent(first);

        assertThat(service.optionsForAgent(second).providers().getFirst().models()).containsExactly("new-agent");
        verify(hermes, times(2)).readCatalog(first.apiBaseUrl(), first.hermesProfile());
    }


    @Test
    @DisplayName("옛 주소의 새로고침이 늦게 끝나도 새 주소의 목록과 다시 읽기를 덮지 않는다")
    void inFlightRefreshOfOldRouteDoesNotReplaceNewScope() {
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        String first = agent.apiBaseUrl();
        String second = "http://other-runtime.test/p/dad-profile";
        when(hermes.readCatalog(second, agent.hermesProfile(), true))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "new-route")));
        when(hermes.readCatalog(first, agent.hermesProfile(), true)).thenAnswer(call -> {
            agent.changeApiBaseUrl(second);
            assertThat(service.refresh(agent).status()).isEqualTo(CatalogRefresh.Status.REFRESHED);
            return catalog("openai-codex", provider("openai-codex", "old-route-late"));
        });

        assertThat(service.refresh(agent)).isEqualTo(new CatalogRefresh(CatalogRefresh.Status.FAILED, null));
        assertThat(service.optionsForAgent(agent).providers().getFirst().models()).containsExactly("new-route");
        assertThat(service.refresh(agent).status()).isEqualTo(CatalogRefresh.Status.REUSED);
        verify(hermes).readCatalog(second, agent.hermesProfile(), true);
    }


    @Test
    @DisplayName("자격 증명 반영 뒤 새 범위가 열리면 이전 진행 중 읽기는 새 범위를 덮지 않고 옛 목록도 돌려주지 않는다")
    void invalidationDuringOrdinaryReadDiscardsOldResult() {
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        when(hermes.readCatalog(agent.apiBaseUrl(), agent.hermesProfile(), true))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "after-credential-change")));
        when(hermes.readCatalog(agent.apiBaseUrl(), agent.hermesProfile())).thenAnswer(call -> {
            assertThat(service.invalidate(agent).status()).isEqualTo(CatalogRefresh.Status.REFRESHED);
            return catalog("openai-codex", provider("openai-codex", "before-credential-change"));
        });

        assertThatThrownBy(() -> service.optionsForAgent(agent))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
        assertThat(service.optionsForAgent(agent).providers().getFirst().models()).containsExactly("after-credential-change");
    }


    @Test
    @DisplayName("일반 목록 읽기가 늦게 끝나도 같은 범위의 먼저 끝난 명시적 새로고침을 덮지 않는다")
    void lateOrdinaryReadDoesNotOverwriteRefresh() {
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        when(hermes.readCatalog(agent.apiBaseUrl(), agent.hermesProfile(), true))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "refresh")));
        when(hermes.readCatalog(agent.apiBaseUrl(), agent.hermesProfile())).thenAnswer(call -> {
            assertThat(service.refresh(agent).status()).isEqualTo(CatalogRefresh.Status.REFRESHED);
            return catalog("openai-codex", provider("openai-codex", "old"));
        });

        assertThat(service.optionsForAgent(agent).providers().getFirst().models()).containsExactly("refresh");
    }


    @Test
    @DisplayName("같은 범위에서 새로고침이 실패해 옛 목록으로 표시한 동안 일반 읽기가 성공하면 새 목록을 보인다")
    void successfulOrdinaryReadCanReplaceConcurrentStaleCatalog() {
        Agent agent = agentRepository.findByCode("dad").orElseThrow();
        when(hermes.readCatalog(agent.apiBaseUrl(), agent.hermesProfile()))
            .thenReturn(catalog("openai-codex", provider("openai-codex", "initial")));
        service.optionsForAgent(agent);
        clock.advance(TTL);
        when(hermes.readCatalog(agent.apiBaseUrl(), agent.hermesProfile(), true))
            .thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        when(hermes.readCatalog(agent.apiBaseUrl(), agent.hermesProfile())).thenAnswer(call -> {
            assertThat(service.refresh(agent).status()).isEqualTo(CatalogRefresh.Status.FAILED);
            return catalog("openai-codex", provider("openai-codex", "fresh"));
        });

        assertThat(service.optionsForAgent(agent).providers().getFirst().models()).containsExactly("fresh");
    }


    /** 시각을 손으로 옮기는 시계다. */
    private static final class MutableClock extends Clock {
        private Instant now;


        MutableClock(Instant now) {
            this.now = now;
        }


        void advance(Duration duration) {
            now = now.plus(duration);
        }


        @Override
        public Instant instant() {
            return now;
        }


        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }


        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
