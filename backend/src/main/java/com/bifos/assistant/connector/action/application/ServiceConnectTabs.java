package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 사이트 연결이 열었지만 로그인 화면이 아니었던 탭이다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」 의 3). 비서가 그 탭에서
 * 로그인 화면으로 옮긴 뒤 브라우저 도구의 로그인 신호가 나면, 같은 사용자와 실행의 그 탭이 저장한 {@code then} 을 이어받아 연결 카드를 적는다.
 *
 * <p>JVM 메모리에 상한 있게 둔다. 같은 실행 번호여야 쓰므로 실행이 끝난 뒤의 항목은 쓰이지 않고 새 항목에 밀려난다. 쓰면 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ServiceConnectTabs {

    /** 기억할 탭 수의 상한이다. */
    static final int MAX = 256;
    private final Map<String, Remembered> tabs = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Remembered> eldest) {
            return size() > MAX;
        }
    };
    private final LoginPages pages;
    private final ConnectorSiteOwners owners;
    private final BrowserSiteBlocks siteBlocks;


    /** 연결한 사이트와 이어 할 일이 있는가다. */
    public record Remembered(String site, boolean then) {
    }


    public void remember(Long userId, Long originExecutionId, String tabId, String site, boolean then) {
        synchronized (tabs) {
            tabs.put(key(userId, originExecutionId, tabId), new Remembered(site, then));
        }
    }


    public void forget(Long userId, Long originExecutionId, String tabId) {
        synchronized (tabs) {
            tabs.remove(key(userId, originExecutionId, tabId));
        }
    }


    /**
     * 그 실행의 연결 탭이면 기억을 꺼내 지운다. 그 탭의 지금 주소가 공개 웹 주소이고 관리자가 막지 않았으며 플러그인이 맡지 않을 때만 준다. 아니면 지우고
     * 빈 값이다. CDP 를 부르므로 트랜잭션 밖에서 부른다.
     */
    public Optional<Remembered> take(CurrentUser user, Long originExecutionId, String tabId) {
        Remembered found;
        synchronized (tabs) {
            found = tabs.remove(key(user.id(), originExecutionId, tabId));
        }
        if (found == null) {
            return Optional.empty();
        }
        Optional<LoginPage> page = pages.read(user.id(), tabId);
        return page.filter(now -> allowed(user, now.url())).map(now -> found);
    }


    /** 공개 웹 주소이고 관리자가 막지 않았으며 플러그인이 맡지 않는 주소인가. 카탈로그를 읽지 못하면 거짓이다. */
    boolean allowed(CurrentUser user, String url) {
        try {
            BrowserTabControl.requireWebAddress(url);
            return !siteBlocks.forUser(user.id()).test(url) && owners.owner(user, url).isEmpty();
        } catch (IllegalArgumentException ex) {
            return false;
        } catch (RuntimeException ex) {
            log.warn("service connect tab check failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    private static String key(Long userId, Long originExecutionId, String tabId) {
        return userId + ":" + originExecutionId + ":" + tabId;
    }
}
