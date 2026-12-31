package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.chat.modelchoice.application.dto.CatalogRefresh;
import com.bifos.assistant.chat.modelchoice.application.dto.CatalogSnapshot;
import com.bifos.assistant.chat.modelchoice.application.dto.CatalogSnapshot.ReadState;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelOptions;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.ReasoningCapability;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 대화가 고를 수 있는 모델 목록을 Hermes 에 물어 돌려준다.
 *
 * <p>목록은 저장하지 않고 같은 에이전트와 주인, profile, API 주소의 범위에서만 메모리에 {@code ttl} 동안 들고 있는다. 이 목록은 실행 직전의 숨김
 * 판정에도 쓰인다. 시간이 지나 다시 읽다가 실패하면 실패의 종류와 관계없이 들고 있던 옛 목록을 돌려주고,
 * 다음 다시 읽기를 {@link #RETRY_DELAY} 만큼 미룬다. 그 범위의 목록을 한 번도 읽지 못했다면 읽기의
 * 예외가 그대로 나간다. Hermes 가 답하지 않을 때는 {@code HERMES_UNAVAILABLE} 이다. 동시에 여러 요청이 와도
 * Hermes 를 한 번만 부르도록 막지 않는다. 가족 몇 명이 쓰는 규모라 같은 조회가 겹쳐도 비용이 작다.
 *
 * <p>Hermes 는 Codex 의 실제 목록을 읽지 못하면 고정된 대체 목록을 같은 모양으로 돌려준다. 그 목록을 받으면
 * 최근에 추가된 모델이 빠져 있고, 응답만으로는 대체 목록인지 알 수 없다. 목록에 없는 모델을 만난 쪽이
 * {@link #refreshedOptionsForAgent} 로 캐시를 건너뛰고 한 번 더 읽는다.
 */
@Service
@Slf4j
public class ModelOptionsService {

    /**
     * 다시 읽기가 실패한 뒤 다음 다시 읽기까지 기다리는 시간이다.
     *
     * <p>미루지 않으면 Hermes 가 답하지 않는 동안 실행마다 목록 읽기의 timeout 까지 기다린다. 길게 잡으면 Hermes 가
     * 돌아온 뒤에도 옛 목록으로 판정하는 시간이 늘어나므로 1분으로 둔다.
     */
    private static final Duration RETRY_DELAY = Duration.ofMinutes(1);

    /**
     * 캐시를 건너뛰는 다시 읽기를 같은 profile 에 허용하는 최소 간격이다.
     *
     * <p>목록에 없는 모델을 가리키는 요청이 몰릴 때 Hermes 의 목록 조회(timeout 10초)가 요청마다 일어나지 않게 한다.
     */
    public static final Duration MIN_REFRESH_INTERVAL = Duration.ofSeconds(30);

    private final HermesModelClient hermes;
    private final ModelVisibilityService visibility;
    private final Duration ttl;
    private final Clock clock;
    private final Map<String, ScopedCatalog> scopes = new ConcurrentHashMap<>();


    /** profile 이름이 같아도 다른 에이전트, 주인, API 주소의 목록을 섞지 않는다. 이 값은 응답과 로그에 넣지 않는다. */
    private record CatalogScope(Long agentId, Long ownerId, String profile, String apiBaseUrl) {

        static CatalogScope of(Agent agent) {
            return new CatalogScope(agent.id(), agent.ownerUserId(), agent.hermesProfile(), agent.apiBaseUrl());
        }
    }

    /**
     * 한 profile 에 마지막으로 요청한 범위다. 요청이 들고 온 에이전트 정보로 구분하며 현재 DB 행 또는 실제 계정의 재검증은 아니다.
     * 범위가 바뀌거나 Control Plane 이 자격 증명의 반영을 알려 무효화하면 새 객체로 교체한다.
     */
    private static final class ScopedCatalog {
        private final CatalogScope scope;
        private Cached cached;
        private RefreshState refresh;


        private ScopedCatalog(CatalogScope scope) {
            this.scope = scope;
        }
    }


    private ScopedCatalog scoped(Agent agent) {
        CatalogScope scope = CatalogScope.of(agent);
        return scopes.compute(scope.profile(), (profile, previous) -> previous != null && previous.scope.equals(scope) ? previous : new ScopedCatalog(scope));
    }


    private boolean current(ScopedCatalog scoped) {
        return scopes.get(scoped.scope.profile()) == scoped;
    }


    private void requireCurrent(ScopedCatalog scoped) {
        if (!current(scoped)) {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "model catalog scope changed");
        }
    }


    /** 다음에 다시 읽을 시각과 마지막으로 읽은 목록이다. */
    private record Cached(Instant rereadAt, HermesModelCatalog catalog, ReadState state) {
    }

    /**
     * profile 하나의 다시 읽기 상태다.
     *
     * @param attemptedAt 마지막으로 Hermes 에 다시 묻기 시작한 시각. 최소 간격을 이 시각부터 센다
     * @param succeededAt 마지막으로 다시 읽는 데 성공한 시각. 없으면 null 이다
     * @param failed 마지막으로 끝난 시도가 실패였는가
     * @param inFlight 마지막 시도가 아직 Hermes 의 답을 기다리는가. 성패는 호출이 끝나야 적는다
     */
    private record RefreshState(Instant attemptedAt, Instant succeededAt, boolean failed, boolean inFlight) {
    }


    @Autowired
    public ModelOptionsService(
        HermesModelClient hermes,
        ModelVisibilityService visibility,
        @Value("${assistant.chat.model-options-ttl}") Duration ttl) {
        this(hermes, visibility, ttl, Clock.systemUTC());
    }


    public ModelOptionsService(
        HermesModelClient hermes,
        ModelVisibilityService visibility,
        Duration ttl,
        Clock clock) {
        this.hermes = hermes;
        this.visibility = visibility;
        this.ttl = ttl;
        this.clock = clock;
    }


    /**
     * 이미 권한을 확인한 에이전트의 profile 모델 목록을 읽는다.
     *
     * <p>관리자가 숨긴 provider 와 모델은 뺀다. 기본 모델은 profile 의 값이다.
     */
    public ModelOptions optionsForAgent(Agent agent) {
        return optionsOf(catalogFor(agent), visibility.hidden());
    }


    /**
     * 캐시를 건너뛰고 profile 의 목록을 다시 읽어 숨김을 적용해 돌려준다. Hermes 에는 {@code refresh=true} 를 실어
     * 그쪽 디스크 캐시도 건너뛴다.
     *
     * <p>같은 profile 의 마지막 다시 읽기가 {@link #MIN_REFRESH_INTERVAL} 안이면 Hermes 를 부르지 않고 들고 있는
     * 목록을 돌려준다. 다시 읽다 실패하면 들고 있던 목록을 돌려준다. 이 실패는 판정을 막지 않고 목록 불일치의
     * 원인도 아니므로 호출한 쪽은 원래 목록으로 판정한 것과 같은 결과를 받는다.
     */
    public ModelOptions refreshedOptionsForAgent(Agent agent) {
        ScopedCatalog scoped = scoped(agent);
        refresh(scoped);
        return optionsOf(cachedFor(scoped).catalog(), visibility.hidden());
    }


    /**
     * 캐시를 건너뛰고 profile 의 목록을 Hermes 에 다시 묻고 그 결과를 돌려준다. 목록은 돌려주지 않는다.
     *
     * <p>예외를 내지 않는다. 그 profile 의 목록을 한 번도 읽지 못했어도 실패로 답한다. 그룹의 profile 을 차례로 다시
     * 읽는 쪽이 한 profile 의 실패에서 멈추지 않게 한다.
     *
     * <p>마지막 시도가 {@link #MIN_REFRESH_INTERVAL} 안이면 Hermes 를 부르지 않는다. 그 시도가 실패로 끝났으면
     * 실패로, 성공했거나 아직 답을 기다리는 중이면 새로 묻지 않은 것으로 답한다. 실패를 새로 묻지 않은 것으로 답하면
     * 부른 쪽이 옛 목록을 방금 읽은 것으로 안다.
     */
    public CatalogRefresh refresh(Agent agent) {
        return refresh(scoped(agent));
    }


    private CatalogRefresh refresh(ScopedCatalog scoped) {
        Instant now = clock.instant();
        RefreshState requested;
        Cached previous;
        synchronized (scoped) {
            if (!current(scoped)) {
                return new CatalogRefresh(CatalogRefresh.Status.FAILED, null);
            }
            RefreshState before = scoped.refresh;
            if (before != null && now.isBefore(before.attemptedAt().plus(MIN_REFRESH_INTERVAL))) {
                boolean failed = !before.inFlight() && before.failed();
                return new CatalogRefresh(
                    failed ? CatalogRefresh.Status.FAILED : CatalogRefresh.Status.REUSED, before.succeededAt());
            }
            Instant lastSuccess = before == null ? null : before.succeededAt();
            previous = scoped.cached;
            requested = new RefreshState(now, lastSuccess, false, true);
            scoped.refresh = requested;
        }
        try {
            HermesModelCatalog fresh = hermes.readCatalog(scoped.scope.apiBaseUrl(), scoped.scope.profile(), true);
            synchronized (scoped) {
                if (!current(scoped) || scoped.refresh != requested) {
                    return new CatalogRefresh(CatalogRefresh.Status.FAILED, null);
                }
                scoped.cached = new Cached(now.plus(ttl), fresh, ReadState.REFRESH_REPLY);
                scoped.refresh = new RefreshState(now, now, false, false);
            }
            return new CatalogRefresh(CatalogRefresh.Status.REFRESHED, now);
        } catch (ApiException ex) {
            log.warn("모델 목록을 건너뛰고 다시 읽지 못했다 code={}", ex.code());
            synchronized (scoped) {
                if (!current(scoped) || scoped.refresh != requested) {
                    return new CatalogRefresh(CatalogRefresh.Status.FAILED, null);
                }
                if (previous != null && scoped.cached == previous) {
                    scoped.cached = new Cached(previous.rereadAt(), previous.catalog(), ReadState.STALE);
                }
                scoped.refresh = new RefreshState(now, requested.succeededAt(), true, false);
            }
            return new CatalogRefresh(CatalogRefresh.Status.FAILED, requested.succeededAt());
        }
    }


    /**
     * 그 profile 의 목록 캐시와 다시 읽기 간격을 버리고 바로 다시 읽는다. profile 에 provider 를 새로 설치하는 등 목록이 바뀐 것을 안 쪽이 부른다.
     * 예외를 내지 않는다. 다시 읽다 실패하면 캐시가 비어 있어 다음 읽기가 Hermes 에 다시 묻는다.
     */
    public CatalogRefresh invalidate(Agent agent) {
        CatalogScope scope = CatalogScope.of(agent);
        ScopedCatalog fresh = new ScopedCatalog(scope);
        scopes.put(scope.profile(), fresh);
        return refresh(fresh);
    }


    /**
     * 숨김을 적용하지 않은 목록을 읽는다. 관리자가 무엇을 숨길지 고르는 화면이 쓴다.
     */
    public ModelOptions unfilteredForAgent(Agent agent) {
        return optionsOf(catalogFor(agent), HiddenModels.none());
    }


    /** 그 profile 의 기본 provider 와 모델을 들고 있는 목록에서 읽는다. Hermes 가 주지 않은 값은 null 이다. */
    public ModelChoice profileDefaultOf(Agent agent) {
        HermesModelCatalog catalog = catalogFor(agent);
        return ModelChoice.stored(catalog.defaultProvider(), catalog.defaultModel(), null);
    }


    /** 관리자 목록의 원인을 확인할 때만 숨김 전 목록과 인증 상태를 함께 읽는다. */
    public CatalogSnapshot snapshotForAgent(Agent agent) {
        Cached read = cachedFor(agent);
        return new CatalogSnapshot(optionsOf(read.catalog(), visibility.hidden()), optionsOf(read.catalog(), HiddenModels.none()),
            read.catalog().unauthenticatedProviders(), read.state());
    }


    private HermesModelCatalog catalogFor(Agent agent) {
        return cachedFor(agent).catalog();
    }


    private Cached cachedFor(Agent agent) {
        return cachedFor(scoped(agent));
    }


    private Cached cachedFor(ScopedCatalog scoped) {
        Instant now = clock.instant();
        Cached cached;
        synchronized (scoped) {
            requireCurrent(scoped);
            cached = scoped.cached;
            if (cached != null && now.isBefore(cached.rereadAt())) {
                return cached;
            }
        }
        try {
            HermesModelCatalog fresh = hermes.readCatalog(scoped.scope.apiBaseUrl(), scoped.scope.profile());
            synchronized (scoped) {
                requireCurrent(scoped);
                // 먼저 끝난 같은 범위의 조회 또는 명시적 새로 읽기를 늦은 응답으로 덮지 않는다.
                if (scoped.cached != null && scoped.cached != cached && scoped.cached.state() != ReadState.STALE) {
                    return scoped.cached;
                }
                scoped.cached = new Cached(now.plus(ttl), fresh, ReadState.CACHE_READ);
                return scoped.cached;
            }
        } catch (ApiException ex) {
            synchronized (scoped) {
                requireCurrent(scoped);
                if (scoped.cached != null && scoped.cached != cached) {
                    return scoped.cached;
                }
                if (cached == null) {
                    throw ex;
                }
                log.warn("모델 목록을 다시 읽지 못해 들고 있던 목록을 돌려준다 code={}", ex.code());
                // 같은 범위의 목록만 그대로 두고 다시 읽을 시각을 미룬다.
                scoped.cached = new Cached(now.plus(RETRY_DELAY), cached.catalog(), ReadState.STALE);
                return scoped.cached;
            }
        }
    }


    private static ModelOptions optionsOf(HermesModelCatalog catalog, HiddenModels hidden) {
        List<HermesModelCatalog.Provider> providers = new ArrayList<>();
        for (HermesModelCatalog.Provider provider : catalog.providers()) {
            HermesModelCatalog.Provider visible = withoutHidden(provider, hidden);
            if (visible != null) {
                providers.add(visible);
            }
        }
        String defaultProvider = catalog.defaultProvider();
        String defaultModel = catalog.defaultModel();
        // 기본 provider 를 맨 앞에 둔다. 나머지는 Hermes 가 준 차례를 지킨다.
        providers.sort((left, right) -> Boolean.compare(
            !Objects.equals(left.slug(), defaultProvider), !Objects.equals(right.slug(), defaultProvider)));
        // Hermes 가 기본 provider 를 주지 않으면 모델 이름만으로 본다. 없는 값과 견주면 쓸 수 있는 기본 모델도 거짓이 된다.
        boolean available = defaultModel == null
            || providers.stream()
                .anyMatch(provider -> (defaultProvider == null || provider.slug().equals(defaultProvider))
                    && provider.models().contains(defaultModel));
        return new ModelOptions(
            defaultProvider,
            defaultModel,
            available,
            List.copyOf(providers),
            ModelChoice.REASONING_EFFORTS);
    }


    /** 숨긴 모델을 뺀 provider 다. provider 전체를 숨겼거나 남는 모델이 없으면 null 이다. */
    private static HermesModelCatalog.Provider withoutHidden(
        HermesModelCatalog.Provider provider, HiddenModels hidden) {
        if (hidden.hidesProvider(provider.slug())) {
            return null;
        }
        List<String> models = provider.models().stream()
            .filter(model -> !hidden.hides(provider.slug(), model))
            .toList();
        if (models.isEmpty()) {
            return null;
        }
        // 숨긴 모델의 항목은 표에서 뺀다. 남은 모델의 항목만 그대로 옮긴다.
        Map<String, ReasoningCapability> reasoning = new LinkedHashMap<>();
        for (String model : models) {
            ReasoningCapability capability = provider.reasoning().get(model);
            if (capability != null) {
                reasoning.put(model, capability);
            }
        }
        return new HermesModelCatalog.Provider(
            provider.slug(), provider.name(), models, Collections.unmodifiableMap(reasoning));
    }
}
