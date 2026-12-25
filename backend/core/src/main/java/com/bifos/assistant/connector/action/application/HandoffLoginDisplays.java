package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.application.dto.LoginSiteDisplay;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCardState.Provider;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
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
    private final BrowserLeftTabs tabs;
    private final CardBrowserKeys keys;
    private final Map<CardKey, Snapshot> fallback = new ConcurrentHashMap<>();


    public LoginCardState decorate(Long userId, UUID handoffId, LoginCardState state) {
        if (state.site() == null || state.site().isBlank()) {
            return state;
        }
        Provider provider = state.provider();
        String providerSite = provider == null ? null : provider.site();
        var original = new DisplayTarget(state.site(), logins.displayHost(userId, handoffId, state.site(), false));
        DisplayTarget account = providerSite == null ? null : new DisplayTarget(providerSite, logins.displayHost(userId, handoffId, providerSite, true));
        Snapshot snapshot = choose(userId, handoffId, original, account, state.step() == LoginStep.JUDGING);
        if (providerSite != null) {
            LoginSiteDisplay shown = visible(snapshot.providers().get(providerSite), snapshot.providerHosts().get(providerSite), account);
            provider = new Provider(providerSite, provider.siteName(), provider.name(), shown.faviconDataUri(),
                LoginCardState.publishedName(shown.name(), provider.siteName()));
        }
        LoginSiteDisplay shown = visible(snapshot.display(), snapshot.host(), original);
        return state.withDisplay(shown.name(), shown.faviconDataUri(), provider);
    }


    /**
     * 카드가 있는 자리의 사이트 이름이다. 첫 표시, 카드 호스트, 그 사용자의 저장한 로그인 호스트 순으로 고른다. 트랜잭션 안에서 부르므로 탭 주소는 읽지 않는다.
     */
    public String name(ConnectorAction action, String site) {
        return name(action, site, null);
    }


    /**
     * {@link #name(ConnectorAction, String)} 와 같다. {@code tabHost} 는 트랜잭션 밖에서 이미 읽은 멈춘 탭의 호스트다. 없으면 전용 탭과 인자만 본다.
     */
    public String name(ConnectorAction action, String site, String tabHost) {
        if (site == null || site.isBlank() || action == null) {
            return site;
        }
        String cardHost = cardHost(action, site, tabHost);
        String first = firstName(action, site, cardHost);
        if (first != null) {
            return first;
        }
        if (cardHost != null) {
            return displays.name(site, cardHost);
        }
        return displays.name(action.userId(), site);
    }


    private LoginSiteDisplay visible(LoginSiteDisplay stored, String storedHost, DisplayTarget current) {
        if (stored != null && (storedHost == null || current.host() == null || storedHost.equals(current.host()))) {
            return stored;
        }
        return new LoginSiteDisplay(displays.name(current.site(), current.host()), null);
    }


    private Snapshot choose(Long userId, UUID handoffId, DisplayTarget original, DisplayTarget account, boolean judging) {
        var key = new CardKey(userId, handoffId, original.site());
        try {
            return actions.findByPublicId(handoffId)
                .filter(action -> Objects.equals(action.userId(), userId))
                .filter(action -> action.handoff() != null && action.handoff().need() == HandoffNeed.LOGIN)
                .map(action -> choose(action, key, original, account, judging))
                .orElseGet(() -> current(null, original, account));
        } catch (DataAccessException | JacksonException unavailable) {
            return fallback.compute(key, (ignored, cached) -> current(cached, original, account));
        }
    }


    private Snapshot choose(ConnectorAction action, CardKey key, DisplayTarget original, DisplayTarget account, boolean judging) {
        String stored = action.loginSiteDisplay();
        Snapshot previous = read(stored, original.site());
        if (previous != null && (account == null || previous.providers().containsKey(account.site()))) {
            fallback.remove(key);
            return previous;
        }
        DisplayTarget resolved = previous == null ? withScreenHost(action, original) : original;
        if (action.handoff().closedAt() != null || action.bodyErasedAt() != null) {
            fallback.remove(key);
            return current(previous, resolved, account);
        }
        Snapshot cached = fallback.get(key);
        if (cached == null && (previous == null || account != null)) {
            logins.awaitSiteDisplay(action.userId(), action.publicId(), account == null ? resolved.host() : account.host());
        }
        Snapshot chosen = current(previous == null ? cached : previous, resolved, account);
        // 판단이 끝나기 전의 빈 그림은 카드에 고정하지 않는다. 확인이 750ms 안에 안 끝나면 그 시점의 표시를 남긴다.
        if (account == null && judging && previous == null && cached == null && !logins.displayPending(resolved.host())
            && (chosen.display() == null || chosen.display().faviconDataUri() == null)) {
            return chosen;
        }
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
                .map(result -> read(result, original.site()))
                .orElse(chosen);
            return current(winner, original, account);
        }
        return chosen;
    }


    private Snapshot current(Snapshot previous, DisplayTarget original, DisplayTarget account) {
        var providers = new HashMap<String, LoginSiteDisplay>();
        var providerHosts = new HashMap<String, String>();
        if (previous != null) {
            providers.putAll(previous.providers());
            providerHosts.putAll(previous.providerHosts());
        }
        if (account != null && !providers.containsKey(account.site())) {
            providers.put(account.site(), displays.forSite(account.site(), account.host()));
            if (account.host() != null) {
                providerHosts.put(account.site(), account.host());
            }
        }
        return new Snapshot(original.site(), previous == null ? displays.forSite(original.site(), original.host()) : previous.display(), providers,
            previous == null ? clock.instant() : previous.selectedAt(), previous == null ? original.host() : previous.host(), providerHosts);
    }


    /** 첫 표시를 고를 때의 호스트다. 전용 탭은 이미 들어 있다. 없으면 인자의 로그인 호스트, 그다음 멈춘 탭 주소다. 멈춘 탭은 이 때 한 번만 읽는다. */
    private DisplayTarget withScreenHost(ConnectorAction action, DisplayTarget target) {
        if (target.host() != null) {
            return target;
        }
        String fromArgs = ServiceConnectArgs.loginHostOf(action).filter(host -> sameSite(target.site(), host)).orElse(null);
        if (fromArgs != null) {
            return new DisplayTarget(target.site(), fromArgs);
        }
        String fromTab = stuckHost(action, target.site());
        return fromTab == null ? target : new DisplayTarget(target.site(), fromTab);
    }


    private String cardHost(ConnectorAction action, String site, String tabHost) {
        String dedicated = logins.displayHost(action.userId(), action.publicId(), site, false);
        if (sameSite(site, dedicated)) {
            return dedicated;
        }
        String fromArgs = ServiceConnectArgs.loginHostOf(action).filter(host -> sameSite(site, host)).orElse(null);
        if (fromArgs != null) {
            return fromArgs;
        }
        return sameSite(site, tabHost) ? tabHost : null;
    }


    private String stuckHost(ConnectorAction action, String site) {
        var handoff = action.handoff();
        if (handoff == null || handoff.tab() == null) {
            return null;
        }
        try {
            return tabs.url(keys.of(action), handoff.tab(), handoff.at()).map(WebHosts::host).filter(host -> sameSite(site, host)).orElse(null);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }


    private String firstName(ConnectorAction action, String site, String currentHost) {
        try {
            Snapshot snapshot = read(action.loginSiteDisplay(), site);
            if (snapshot == null || snapshot.display() == null || snapshot.display().name() == null) {
                return null;
            }
            if (snapshot.host() != null && currentHost != null && !snapshot.host().equals(currentHost)) {
                return null;
            }
            return snapshot.display().name();
        } catch (JacksonException unavailable) {
            return null;
        }
    }


    private static boolean sameSite(String site, String host) {
        return LoginSites.site(host).filter(site::equals).isPresent();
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

    private record DisplayTarget(String site, String host) {
    }

    private record Snapshot(String site, LoginSiteDisplay display, Map<String, LoginSiteDisplay> providers, Instant selectedAt,
        String host, Map<String, String> providerHosts) {
        Snapshot {
            providers = providers == null ? Map.of() : Map.copyOf(providers);
            providerHosts = providerHosts == null ? Map.of() : Map.copyOf(providerHosts);
        }
    }
}
