package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 같은 사이트의 카드 로그인이 끝나기를 기다리는 탭이다(docs/features/browser/in-chat-login/design.md 의 「PR1 에이전트 도구의 로그인 신호」).
 * 열린 카드를 다른 탭이 이어받으면 그 탭은 카드의 멈춘 탭이 아니라서, 로그인을 마친 뒤 따로 새로 고쳐야 옛 로그인 화면을 다시 읽지 않는다.
 *
 * <p>탭마다 기다리기 시작한 때의 주소를 두고, 로그인을 마쳤을 때 그 주소에 그대로 있는 탭만 새로 고친다. 그사이 사람이 다른 화면으로 갔으면
 * 입력을 지우지 않게 둔다. 기록은 JVM 메모리에 두고 {@link BrowserLogins#LIFETIME} 이 지나면 다음 기록 때 뺀다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginWaits {

    private final BrowserLoginDriver driver;
    private final Clock clock;
    /** 브라우저와 사이트가 열쇠이고, 값은 탭 번호마다 기다리기 시작한 때의 주소다. */
    private final Map<String, Map<String, Waiting>> waits = new ConcurrentHashMap<>();


    /** 그 탭이 그 사이트의 카드 로그인을 기다린다. 탭의 지금 주소를 읽지 못하면 두지 않는다. 던지지 않는다. */
    public void waitOn(BrowserKey browserKey, String site, String tab) {
        prune();
        try {
            driver.inspect(browserKey, tab).map(LoginForm::url).filter(Objects::nonNull).ifPresent(url -> waits
                .computeIfAbsent(key(browserKey, site), ignored -> new ConcurrentHashMap<>()).put(tab, new Waiting(url, clock.instant())));
        } catch (RuntimeException ex) {
            log.warn("login wait record failed cause={}", FailureCause.trace(ex));
        }
    }


    /** 그 사이트의 카드 로그인을 마쳤다. 기다리던 탭 가운데 {@code done} 이 아니고 주소가 그대로인 탭을 새로 고친 뒤 기록을 뺀다. 던지지 않는다. */
    void reload(BrowserKey browserKey, String site, String done) {
        Map<String, Waiting> tabs = waits.remove(key(browserKey, site));
        if (tabs == null) {
            return;
        }
        tabs.forEach((tab, waiting) -> {
            if (!tab.equals(done)) {
                reloadAt(browserKey, tab, waiting.url());
            }
        });
    }


    /** 탭이 {@code url} 에 그대로 있을 때만 새로 고친다. 탭이 없어졌거나 주소가 바뀌었으면 아무것도 하지 않는다. 던지지 않는다. */
    void reloadAt(BrowserKey browserKey, String tab, String url) {
        try {
            if (driver.inspect(browserKey, tab).filter(form -> url.equals(form.url())).isPresent()) {
                driver.reload(browserKey, tab);
            }
        } catch (RuntimeException ex) {
            log.warn("card login stuck tab reload failed cause={}", FailureCause.trace(ex));
        }
    }


    /** 지금 시각이다. 로그인 카드가 받은 표시의 수명을 잴 때 쓴다. */
    Instant now() {
        return clock.instant();
    }


    private void prune() {
        Instant cutoff = clock.instant().minus(BrowserLogins.LIFETIME);
        waits.values().forEach(tabs -> tabs.values().removeIf(waiting -> waiting.at().isBefore(cutoff)));
        waits.values().removeIf(Map::isEmpty);
    }


    private static String key(BrowserKey browserKey, String site) {
        return browserKey.userId() + ":" + browserKey.work() + ":" + site;
    }


    private record Waiting(String url, Instant at) {
    }
}
