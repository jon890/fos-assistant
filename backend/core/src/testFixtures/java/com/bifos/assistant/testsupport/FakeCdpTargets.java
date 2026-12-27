package com.bifos.assistant.testsupport;

import tools.jackson.databind.JsonNode;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import java.util.function.Function;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** 통합 검사에서 창 목록과 열린 창 관계, 닫기와 비우기를 흉내 낸다. */
public final class FakeCdpTargets implements BrowserWindowLink {

    /** 열린 탭이다. 검사가 직접 넣고 뺀다. */
    public final List<BrowserWindow> pages = new CopyOnWriteArrayList<>();
    /** CDP 가 보고한 자식 탭과 부모 탭이다. */
    public final Map<String, String> openedBy = new ConcurrentHashMap<>();
    /** 닫은 탭 번호다. */
    public final List<String> closed = new CopyOnWriteArrayList<>();
    /** 연 주소다. */
    public final List<String> created = new CopyOnWriteArrayList<>();
    /** 탭 연결로 보낸 명령 이름이다. */
    public final List<String> sent = new CopyOnWriteArrayList<>();
    /** 읽기 식의 {@code Runtime.evaluate} 답(JSON 글)이다. */
    public volatile String pageRead;
    /** 브라우저 서비스의 로그인 판정 식 답이다. 없으면 읽기 식과 같은 {@link #pageRead} 다. */
    public volatile String loginForm;
    /** 로그인 화면을 읽는 도중에 한 번 돌 일이다. */
    public volatile Runnable onLoginRead;
    /** 비서가 고른 칸에 저장한 값을 넣는 요청을 받아 서비스의 상태 글자를 답한다. 없으면 화면이 바뀐 것으로 거절한다. */
    public volatile Function<JsonNode, String> onSavedValueFill;
    /** 로그인 화면 요약 식의 답(JSON 글)이다. 없으면 {@link #pageRead} 의 주소로 빈 요약을 만든다. */
    public volatile String loginScreen;
    /** 주소 이동 뒤 실제 도착한 곳이다. 비어 있으면 요청한 주소에 도착한다. */
    public volatile String navigationDestination;


    public List<BrowserWindow> list(URI cdp) {
        return new ArrayList<>(pages);
    }


    public BrowserWindow create(URI cdp, String url) {
        BrowserWindow tab = new BrowserWindow("NEW" + (created.size() + 1), "", url);
        created.add(url);
        pages.add(tab);
        return tab;
    }


    public void activate(URI cdp, String id) {
        // 앞으로 가져오기는 탭 목록을 바꾸지 않는다
    }


    public void close(URI cdp, String id) {
        if (!pages.removeIf(page -> page.id().equals(id))) {
            throw new IllegalStateException("cdp close returned status 404");
        }
        closed.add(id);
    }


    public final List<String> blanked = new CopyOnWriteArrayList<>();


    @Override
    public List<BrowserWindow> windows(Target target) {
        return list(target.cdp()).stream().map(page -> new BrowserWindow(page.id(), page.title(), page.url(), openedBy.getOrDefault(page.id(), page.openerTabId()))).toList();
    }


    @Override
    public boolean close(Target target, String id, String urlHash) {
        close(target.cdp(), id);
        return true;
    }


    @Override
    public void blank(Target target) {
        if (!pages.isEmpty()) {
            String id = pages.getFirst().id();
            blanked.add(id);
            pages.set(0, new BrowserWindow(id, "", "about:blank"));
        }
    }


    @Override
    public byte[] frame(Target target, String id) {
        return new byte[] {1};
    }


    public void reset() {
        navigationDestination = null;
        pages.clear();
        blanked.clear();
        openedBy.clear();
        closed.clear();
        created.clear();
        sent.clear();
        pageRead = null;
        loginForm = null;
        onLoginRead = null;
        onSavedValueFill = null;
        loginScreen = null;
    }
}
