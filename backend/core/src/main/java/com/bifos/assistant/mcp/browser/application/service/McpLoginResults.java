package com.bifos.assistant.mcp.browser.application.service;

import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.service.SavedValueFills;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.SavedLoginHint;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.domain.LoginResult;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** 직접 값을 넣은 일에서 비서가 본 로그인 결과를 저장값의 사이트에 돌려준다. */
@Service
@RequiredArgsConstructor
public class McpLoginResults {
    private static final int MAX_PENDING = 512;

    private final SavedValueFills fills;
    private final SavedLogins saved;
    private final Map<BrowserKey, Pending> pending = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<BrowserKey, Pending> eldest) {
            return size() > MAX_PENDING;
        }
    };


    private record Pending(String tab, String filledSite, @Nullable String seenSite, @Nullable Long seenBy) {
    }


    /** @param briefing 저장한 값을 스스로 넣는 아침 브리핑의 루트인가. 사용자가 없는 다른 실행에는 알리지 않는다 */
    public Optional<SavedLoginHint> hint(McpCaller caller, String documentUrl, boolean briefing) {
        if (!briefing && (caller.fromUnattendedWork() || caller.originExecution().conversationId() == null)) {
            return Optional.empty();
        }
        BrowserKey key = caller.browserKey();
        return LoginSites.urlSite(documentUrl).flatMap(site -> saved.hint(key.userId(), site, key.work())
            .map(hint -> fills.usernameOnly(key.userId(), key.work(), site) ? hint.withoutNeededHuman() : hint));
    }


    public synchronized void submitted(McpCaller caller, ScreenRead screen) {
        LoginSites.urlSite(screen.documentUrl()).ifPresent(site -> {
            pending.remove(caller.browserKey());
            pending.put(caller.browserKey(), new Pending(screen.tabId(), site, null, null));
        });
    }


    public synchronized void viewed(McpCaller caller, ScreenRead screen) {
        pending.computeIfPresent(caller.browserKey(), (key, before) -> {
            if (!Objects.equals(before.tab(), screen.tabId())) {
                return before;
            }
            return new Pending(before.tab(), before.filledSite(), LoginSites.urlSite(screen.documentUrl()).orElse(null), caller.executionId());
        });
    }


    public synchronized void opened(McpCaller caller, String url) {
        pending.computeIfPresent(caller.browserKey(), (key, before) -> LoginSites.urlSite(url).filter(site -> site.equals(before.filledSite()) || site.equals(before.seenSite())).isPresent() ? before : null);
    }


    public void report(McpCaller caller, @Nullable LoginResult result) {
        if (result == null) {
            return;
        }
        BrowserKey key = caller.browserKey();
        Pending done;
        synchronized (this) {
            done = pending.get(key);
            if (done == null || done.seenSite() == null || !Objects.equals(done.seenBy(), caller.executionId())
                || result == LoginResult.REJECTED && !done.filledSite().equals(done.seenSite())) {
                return;
            }
            pending.remove(key);
        }
        if (result == LoginResult.SIGNED_IN) {
            fills.signedIn(key.userId(), key.work(), done.filledSite());
        } else {
            fills.rejected(key.userId(), key.work(), done.filledSite());
        }
    }


    /** 같은 일에서 그 사이트에 값을 냈다가 사람에게 부탁한 사실을 기억한다. */
    public void requestedPerson(McpCaller caller, String site) {
        BrowserKey key = caller.browserKey();
        fills.needsPerson(key.userId(), key.work(), site);
    }
}
