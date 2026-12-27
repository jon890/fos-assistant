package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.dto.LeftTabUrls;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import java.util.List;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 플러그인이 사람에게 넘기며 남긴 탭을 본다. 화면 넘기기의 「다 했어요」 가 이어 가기 전에 그 탭이 아직 있는지 묻고, 같은 플러그인의 다음
 * 호출이 카드를 닫으면 그 탭을 닫는다({@code docs/features/chat/mobile-default-chat/design.md} 의 「단추 닫기 API」, 「플러그인 성공으로 닫기」).
 *
 * <p>브라우저를 켜지 않는다. 다시 켜진 브라우저에는 그때의 탭이 없다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserLeftTabs {

    private final UserBrowserRepository browsers;
    private final BrowserRuntime runtime;
    private final BrowserWindowLink targets;
    private final BrowserTabControl control;


    /**
     * 그 탭이 없어진 것이 확실한가. 브라우저가 {@code since} 뒤에 다시 켜졌거나 꺼졌거나, 탭 목록에 그 탭이 없으면 참이다.
     *
     * <p>서비스 기준 주소를 모르거나 탭 목록을 읽지 못하면 판정할 수 없어 거짓이다. 잘못 이어 가도 플러그인이 같은 화면에서 다시 넘긴다(설계
     * DECISION5).
     */
    public boolean gone(BrowserKey browserKey, String tab, Instant since) {
        Optional<UserBrowser> found = browsers.findByUserId(browserKey.userId());
        if (found.isEmpty() || !runningSince(found.get(), since)) {
            return true;
        }
        try {
            Optional<Target> endpoint = found.flatMap(this::target);
            return endpoint.isPresent() && targets.windows(endpoint.get()).stream().noneMatch(target -> target.id().equals(tab));
        } catch (RuntimeException ex) {
            log.warn("남긴 탭을 확인하지 못했다 userId={} kind={}", browserKey.userId(), ex.getClass().getSimpleName());
            return false;
        }
    }


    /**
     * 그 탭의 지금 주소다. 넘기기 카드의 글에 어느 사이트의 일인지 적을 때 쓴다. 브라우저가 {@code since} 뒤에 다시 켜졌거나 꺼졌거나, 탭이 없거나, 탭 목록을
     * 읽지 못하면 빈 값이다.
     */
    public Optional<String> url(BrowserKey browserKey, String tab, Instant since) {
        return urls(browserKey).flatMap(found -> found.url(tab, since));
    }


    /**
     * 그 사용자 브라우저의 탭 주소를 한 번에 읽는다. 넘기기 목록 응답이 넘기기마다 탭 목록을 다시 읽지 않게 한다(docs/features/browser/handoff-screen/
     * design.md 의 「서버의 비서 글(3번)」 4). 브라우저가 켜져 있지 않거나, 서비스 기준 주소를 모르거나, 탭 목록을 읽지 못하면 빈 값이다.
     */
    public Optional<LeftTabUrls> urls(BrowserKey browserKey) {
        try {
            Optional<UserBrowser> found = browsers.findByUserId(browserKey.userId())
                .filter(browser -> browser.status() == UserBrowserStatus.RUNNING && browser.screenSince() != null);
            Optional<Target> endpoint = found.flatMap(this::target);
            if (endpoint.isEmpty()) {
                return Optional.empty();
            }
            Map<String, String> byTab = new HashMap<>();
            targets.windows(endpoint.get()).stream().filter(target -> target.url() != null).forEach(target -> byTab.putIfAbsent(target.id(), target.url()));
            return Optional.of(new LeftTabUrls(found.get().screenSince(), byTab));
        } catch (RuntimeException ex) {
            log.warn("남긴 탭의 주소를 읽지 못했다 userId={} kind={}", browserKey.userId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /**
     * 그 탭을 닫는다. 브라우저가 {@code since} 전부터 켜져 있을 때만 닫는다. 마지막 창은 남긴다. 실패는 로그만 남긴다. 남은 탭은 사람이 닫는다.
     */
    public void close(BrowserKey browserKey, String tab, Instant since) {
        try {
            Optional<UserBrowser> found = browsers.findByUserId(browserKey.userId()).filter(browser -> runningSince(browser, since));
            Optional<Target> endpoint = found.flatMap(this::target);
            if (endpoint.isPresent()) {
                List<BrowserWindow> pages = targets.windows(endpoint.get());
                if (pages.size() <= 1 || control.blocked(browserKey, new RunningBrowser(found.orElseThrow(), endpoint.get().cdp()), pages).contains(tab)) {
                    return;
                }

                pages.stream().filter(page -> page.id().equals(tab)).findFirst()
                    .ifPresent(page -> targets.close(endpoint.get(), tab, BrowserTabControl.urlHash(page.url())));
            }
        } catch (RuntimeException ex) {
            log.warn("남긴 탭을 닫지 못했다 userId={} kind={}", browserKey.userId(), ex.getClass().getSimpleName());
        }
    }


    private Optional<Target> target(UserBrowser browser) {
        return Optional.ofNullable(browser.containerId()).flatMap(id -> runtime.cdpAddress(id).map(address -> new Target(id, address)));
    }


    private static boolean runningSince(UserBrowser browser, Instant since) {
        return browser.status() == UserBrowserStatus.RUNNING && browser.screenSince() != null && !browser.screenSince().isAfter(since);
    }
}
