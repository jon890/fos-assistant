package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.application.dto.LoginSiteDisplay;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCardState.Provider;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 로그인 카드가 처음 고른 공개 표시를 그 카드에 붙인다. */
@Service
@RequiredArgsConstructor
public class HandoffLoginDisplays {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration MEMORY_TIME = Duration.ofMinutes(10);

    private final ConnectorActionRepository actions;
    private final LoginSiteDisplays displays;
    private final TransactionTemplate transactions;
    private final BrowserLogins logins;
    private final Clock clock;
    private final Map<CardKey, Snapshot> fallback = new ConcurrentHashMap<>();


    public LoginCardState decorate(Long userId, UUID handoffId, LoginCardState state) {
        if (state.site() == null || state.site().isBlank()) {
            return state;
        }
        Provider provider = state.provider();
        String providerSite = provider == null ? null : provider.site();
        Snapshot snapshot = choose(userId, handoffId, state.site(), providerSite);
        if (providerSite != null) {
            LoginSiteDisplay shown = snapshot.providers().get(providerSite);
            if (shown != null) {
                provider = new Provider(providerSite, shown.name(), provider.name(), shown.faviconDataUri());
            }
        }
        return state.withDisplay(snapshot.display().name(), snapshot.display().faviconDataUri(), provider);
    }


    private Snapshot choose(Long userId, UUID handoffId, String site, String providerSite) {
        var key = new CardKey(userId, handoffId, site);
        try {
            return actions.findByPublicId(handoffId)
                .filter(action -> Objects.equals(action.userId(), userId))
                .filter(action -> action.handoff() != null && action.handoff().need() == HandoffNeed.LOGIN)
                .map(action -> choose(action, key, providerSite))
                .orElseGet(() -> current(null, site, providerSite));
        } catch (DataAccessException | JacksonException unavailable) {
            return fallback.compute(key, (ignored, cached) -> current(cached, site, providerSite));
        }
    }


    private Snapshot choose(ConnectorAction action, CardKey key, String providerSite) {
        String site = key.site();
        String stored = action.loginSiteDisplay();
        Snapshot previous = read(stored, site);
        if (previous != null && (providerSite == null || previous.providers().containsKey(providerSite))) {
            fallback.remove(key);
            return previous;
        }
        if (action.handoff().closedAt() != null || action.bodyErasedAt() != null) {
            fallback.remove(key);
            return current(previous, site, providerSite);
        }
        Snapshot cached = fallback.get(key);
        if (cached == null && (previous == null || providerSite != null)) {
            logins.awaitSiteDisplay(action.userId(), action.publicId(), providerSite == null ? site : providerSite);
        }
        Snapshot chosen = current(previous == null ? cached : previous, site, providerSite);
        String value = JSON.writeValueAsString(chosen);
        Integer updated;
        try {
            updated = transactions.execute(status -> actions.rememberLoginSiteDisplay(action.id(), action.userId(), HandoffNeed.LOGIN, action.handoff().at(), stored, value));
        } catch (DataAccessException unavailable) {
            Snapshot first = fallback.putIfAbsent(key, chosen);
            return first == null ? chosen : first;
        }
        fallback.remove(key);
        if (Integer.valueOf(0).equals(updated)) {
            Snapshot winner = actions.findById(action.id())
                .map(ConnectorAction::loginSiteDisplay)
                .map(result -> read(result, site))
                .orElse(chosen);
            return current(winner, site, providerSite);
        }
        return chosen;
    }


    private Snapshot current(Snapshot previous, String site, String providerSite) {
        var providers = new HashMap<String, LoginSiteDisplay>();
        if (previous != null) {
            providers.putAll(previous.providers());
        }
        if (providerSite != null) {
            providers.computeIfAbsent(providerSite, displays::forSite);
        }
        return new Snapshot(site, previous == null ? displays.forSite(site) : previous.display(), providers,
            previous == null ? clock.instant() : previous.selectedAt());
    }


    private static Snapshot read(String stored, String site) {
        if (stored == null) {
            return null;
        }
        Snapshot result = JSON.readValue(stored, Snapshot.class);
        return site.equals(result.site()) ? result : null;
    }


    @Scheduled(fixedDelayString = "PT1M")
    void forgetFallbacks() {
        Instant cutoff = clock.instant().minus(MEMORY_TIME);
        fallback.values().removeIf(saved -> saved.selectedAt().isBefore(cutoff));
    }


    private record CardKey(Long owner, UUID id, String site) {
    }

    private record Snapshot(String site, LoginSiteDisplay display, Map<String, LoginSiteDisplay> providers, Instant selectedAt) {
        Snapshot {
            providers = providers == null ? Map.of() : Map.copyOf(providers);
        }
    }
}
