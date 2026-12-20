package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.BrowserWindowLink;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** 메모리에서 탭과 CDP 연결을 흉내 내는 대역이다. 보낸 명령과 붙은 탭을 검사가 본다. */
public final class FakeCdp implements BrowserWindowLink {

    /** 브라우저 수준 연결의 번호다. */
    public static final String BROWSER = "BROWSER";

    /** 탭 목록이 돌려줄 탭이다. */
    public final List<CdpTarget> pages = new CopyOnWriteArrayList<>();
    /** 보낸 명령이다. 연결이 닫힌 뒤에 보낸 것은 담지 않는다. */
    public final List<Sent> sent = new CopyOnWriteArrayList<>();
    /** 붙은 탭 번호다. 붙은 차례대로 담는다. */
    public final List<String> attached = new CopyOnWriteArrayList<>();
    /** 앞으로 가져온 탭 번호다. */
    public final List<String> activated = new CopyOnWriteArrayList<>();
    /** 닫은 탭 번호다. 닫으면 {@link #pages} 에서도 뺀다. */
    public final List<String> closed = new CopyOnWriteArrayList<>();

    /** 닫기 요청을 받아도 닫히지 않는 탭 번호다. 닫기 실패를 흉내 낸다. */
    public final Set<String> unclosable = ConcurrentHashMap.newKeySet();

    /** 연 탭 표다. {@link #openers(URI)} 가 돌려준다. */
    public final Map<String, String> openers = new ConcurrentHashMap<>();
    /** 연 탭을 읽은 횟수다. */
    public final AtomicInteger openerLookups = new AtomicInteger();

    /** 명령 이름마다 돌려줄 {@code result} JSON 글이다. 없으면 빈 객체다. */
    public final Map<String, String> responses = new ConcurrentHashMap<>();
    /** 명령을 보낼 때마다 부른다. 그 사이 탭이 바뀌는 경우를 흉내 낸다. */
    public volatile Runnable onSend = () -> {
    };

    public volatile boolean failConnect;
    public volatile boolean failOpeners;
    public volatile boolean failList;
    /** 이 메서드의 명령은 인자를 메시지에 담은 예외로 실패한다. 예외 메시지가 로그로 새는지 보는 검사가 쓴다. */
    public volatile String failMethod;
    /** 이 탭의 다음 {@code Page.startScreencast} 응답을 {@link #releaseScreencast()} 까지 붙잡는다. */
    public volatile String holdScreencast;


    public record Sent(String targetId, String method, Map<String, Object> params) {
    }


    public List<CdpTarget> list(URI cdp) {
        if (failList || failOpeners) {
            throw new IllegalStateException("cdp list failed");
        }
        return List.copyOf(pages);
    }


    public CdpTarget create(URI cdp, String url) {
        CdpTarget created = new CdpTarget("NEW" + pages.size(), "", url);
        pages.add(created);
        return created;
    }


    public void activate(URI cdp, String id) {
        activated.add(id);
    }


    public void close(URI cdp, String id) {
        if (unclosable.contains(id)) {
            throw new IllegalStateException("cdp close failed");
        }
        if (!pages.removeIf(page -> page.id().equals(id))) {
            throw new IllegalStateException("cdp close returned status 404");
        }
        closed.add(id);
    }


    public final List<String> blanked = new CopyOnWriteArrayList<>();


    @Override
    public List<CdpTarget> windows(com.bifos.assistant.browser.domain.BrowserScreenLink.Target target) {
        return list(target.cdp()).stream().map(page -> new CdpTarget(page.id(), page.title(), page.url(), openers.getOrDefault(page.id(), page.openerTabId()))).toList();
    }


    @Override
    public boolean close(com.bifos.assistant.browser.domain.BrowserScreenLink.Target target, String id, String urlHash) {
        close(target.cdp(), id);
        return true;
    }


    @Override
    public void blank(com.bifos.assistant.browser.domain.BrowserScreenLink.Target target) {
        if (!pages.isEmpty()) {
            String id = pages.getFirst().id();
            blanked.add(id);
            pages.set(0, new CdpTarget(id, "", "about:blank"));
        }
    }


    @Override
    public byte[] frame(com.bifos.assistant.browser.domain.BrowserScreenLink.Target target, String id) {
        return new byte[] {1};
    }


    public List<Sent> sent(String method) {
        return sent.stream().filter(command -> command.method().equals(method)).toList();
    }


    /** 보낸 명령 이름을 차례대로 돌려준다. */
    public List<String> methods() {
        return sent.stream().map(Sent::method).toList();
    }

}
