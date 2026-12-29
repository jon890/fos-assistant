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
import java.util.function.Predicate;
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


    /** @param opener 값을 넣은 새 창을 연 탭. 그 창이 닫히면 이 탭에서 이어 본다. 새 창이 아니거나 그 뒤에 비서가 주소를 열었으면 null 이다 */
    private record Pending(String tab, @Nullable String opener, String filledSite, @Nullable String seenSite, @Nullable Long seenBy) {
    }


    /** @param briefing 저장한 값을 스스로 넣는 아침 브리핑의 루트인가. 사용자가 없는 다른 실행에는 알리지 않는다 */
    public Optional<SavedLoginHint> hint(McpCaller caller, String documentUrl, boolean briefing) {
        if (!briefing && (caller.fromUnattendedWork() || caller.originExecution().conversationId() == null)) {
            return Optional.empty();
        }
        BrowserKey key = caller.browserKey();
        return LoginSites.urlSite(documentUrl).flatMap(site -> saved.hint(key.userId(), site, key.work())
            .map(hint -> fills.markedHere(key.userId(), key.work(), site) ? hint.withoutNeededHuman() : hint));
    }


    /** 그 화면에 값을 넣었다. 결과는 이 뒤에 읽은 화면으로만 받는다. */
    public synchronized void filled(McpCaller caller, ScreenRead screen, @Nullable String opener) {
        LoginSites.urlSite(screen.documentUrl()).ifPresent(site -> {
            pending.remove(caller.browserKey());
            pending.put(caller.browserKey(), new Pending(screen.tabId(), opener, site, null, null));
        });
    }


    /** @param closed 그 탭이 닫혔는가. 브라우저에 묻으므로 값을 넣은 새 창을 연 탭으로 돌아왔을 때만, 잠금 밖에서 부른다 */
    public void viewed(McpCaller caller, ScreenRead screen, Predicate<String> closed) {
        Pending waited;
        synchronized (this) {
            waited = pending.get(caller.browserKey());
        }
        boolean returned = waited != null && !Objects.equals(waited.tab(), screen.tabId()) && Objects.equals(waited.opener(), screen.tabId())
            && closed.test(waited.tab());
        synchronized (this) {
            pending.computeIfPresent(caller.browserKey(), (key, now) -> {
                if (Objects.equals(now.tab(), screen.tabId()) || returned && now.equals(waited)) {
                    return new Pending(screen.tabId(), returned ? null : now.opener(), now.filledSite(),
                        LoginSites.urlSite(screen.documentUrl()).orElse(null), caller.executionId());
                }
                // 새 창이 열린 채 다른 탭을 읽었다. 앞서 본 새 창의 화면으로 이 탭의 알림을 받지 않는다
                return now.opener() == null ? now : new Pending(now.tab(), now.opener(), now.filledSite(), null, null);
            });
        }
    }


    public synchronized void opened(McpCaller caller, String url) {
        pending.computeIfPresent(caller.browserKey(), (key, before) -> LoginSites.urlSite(url).filter(site -> site.equals(before.filledSite()) || site.equals(before.seenSite())).isPresent()
            ? new Pending(before.tab(), null, before.filledSite(), before.seenSite(), before.seenBy()) : null);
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
