package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 비서가 탭마다 마지막으로 일하던 화면의 주소다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 비서가 화면 열기로 연 주소와, 누르기 직전에
 * 읽은 화면의 주소를 적는다. 로그인을 시작할 때 이 주소를 로그인 탭에 기억해 두고, 로그인이 끝나면 멈춘 탭을 이 주소로 돌린다. 탐색 기록이나 로그인 주소에서
 * 돌아갈 주소를 짐작하지 않으려는 것이다. 주소는 메모리에만 두고 로그에 넣지 않는다. Control Plane 이 다시 뜨면 잊는다.
 */
@Component
public class BrowserWorkPages {

    /** 기억하는 탭의 상한이다. 넘으면 가장 오래 쓰지 않은 탭부터 잊는다. */
    private static final int MAX_TABS = 500;

    private final Map<String, String> pages = tabMap();
    /** 로그인을 마쳤지만 작업 주소로 돌아가지 못한 탭과, 그때 탭에 남은 화면의 주소다. {@code pages} 를 잡고만 고친다. */
    private final Map<String, String> notReturned = tabMap();


    /** 비서가 그 탭에서 이 주소의 화면으로 일했다. {@code https} 공개 웹 주소만 적는다. 돌아가지 못했다는 표시는 어느 주소로 일했든 지운다. */
    public void visit(BrowserKey browserKey, String tab, String url) {
        if (tab == null || url == null) {
            return;
        }
        boolean remembered = url.regionMatches(true, 0, "https://", 0, 8) && !BrowserTabControl.nonPublicAddress(url);
        synchronized (pages) {
            notReturned.remove(key(browserKey, tab));
            if (remembered) {
                pages.put(key(browserKey, tab), url);
            }
        }
    }


    /** 로그인을 마쳤지만 그 탭이 작업 주소로 돌아가지 못하고 다른 화면({@code url})에 남았다. 보통 로그인 화면이다. 비서가 그 탭에서 화면을 다시 열면 지운다. */
    public void notReturned(BrowserKey browserKey, String tab, String url) {
        if (tab == null || url == null) {
            return;
        }
        synchronized (pages) {
            notReturned.put(key(browserKey, tab), url);
        }
    }


    /** 그 탭의 지금 화면({@code url})이 로그인을 마친 뒤 작업 주소로 돌아가지 못하고 남은 화면인가. 다른 화면으로 옮겨 갔으면 거짓이다. */
    public boolean leftOnLogin(BrowserKey browserKey, String tab, String url) {
        if (tab == null || url == null) {
            return false;
        }
        synchronized (pages) {
            return url.equals(notReturned.get(key(browserKey, tab)));
        }
    }


    /** 그 탭에서 비서가 마지막으로 일하던 주소다. 적은 것이 없으면 빈 값이다. */
    public Optional<String> last(BrowserKey browserKey, String tab) {
        if (tab == null) {
            return Optional.empty();
        }
        synchronized (pages) {
            return Optional.ofNullable(pages.get(key(browserKey, tab)));
        }
    }


    /** 그 탭의 기억을 지운다. */
    public void forget(BrowserKey browserKey, String tab) {
        if (tab == null) {
            return;
        }
        synchronized (pages) {
            pages.remove(key(browserKey, tab));
            notReturned.remove(key(browserKey, tab));
        }
    }


    private static Map<String, String> tabMap() {
        return new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > MAX_TABS;
            }
        };
    }


    private static String key(BrowserKey browserKey, String tab) {
        return browserKey.userId() + "\n" + tab;
    }
}
