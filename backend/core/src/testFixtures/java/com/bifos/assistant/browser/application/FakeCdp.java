package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 메모리에서 탭과 CDP 연결을 흉내 내는 대역이다. 보낸 명령과 붙은 탭을 검사가 본다. */
public final class FakeCdp implements CdpTargets, CdpConnector {

    private static final JsonMapper JSON = JsonMapper.builder().build();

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

    private volatile CompletableFuture<JsonNode> heldScreencast;

    /** 탭마다 붙은 연결이다. 한 탭에 여러 연결이 붙을 수 있다. */
    private final Map<String, List<Connection>> connections = new ConcurrentHashMap<>();


    /** 보낸 명령 하나다. */
    public record Sent(String targetId, String method, Map<String, Object> params) {
    }


    @Override
    public List<CdpTarget> list(URI cdp) {
        if (failList) {
            throw new IllegalStateException("cdp list failed");
        }
        return List.copyOf(pages);
    }


    @Override
    public CdpTarget create(URI cdp, String url) {
        CdpTarget created = new CdpTarget("NEW" + pages.size(), "", url);
        pages.add(created);
        return created;
    }


    @Override
    public void activate(URI cdp, String id) {
        activated.add(id);
    }


    @Override
    public void close(URI cdp, String id) {
        if (unclosable.contains(id)) {
            throw new IllegalStateException("cdp close failed");
        }
        if (!pages.removeIf(page -> page.id().equals(id))) {
            throw new IllegalStateException("cdp close returned status 404");
        }
        closed.add(id);
    }


    @Override
    public CdpConnection connect(URI cdp, String targetId, Consumer<CdpEvent> events, Runnable closed) {
        if (failConnect) {
            throw new IllegalStateException("cdp connect failed");
        }
        Connection connection = new Connection(targetId, events, closed);
        connections.computeIfAbsent(targetId, id -> new CopyOnWriteArrayList<>()).add(connection);
        attached.add(targetId);
        return connection;
    }


    /** 브라우저 수준 연결은 {@link #BROWSER} 번호의 연결로 흉내 낸다. 사건은 {@link #event} 에 그 번호를 주어 보낸다. */
    @Override
    public CdpConnection connectBrowser(URI cdp, Consumer<CdpEvent> events, Runnable closed) {
        return connect(cdp, BROWSER, events, closed);
    }


    @Override
    public Map<String, String> openers(URI cdp) {
        openerLookups.incrementAndGet();
        if (failOpeners) {
            throw new IllegalStateException("cdp openers failed");
        }
        return Map.copyOf(openers);
    }


    /** 그 탭이 screencast 프레임 하나를 보낸다. */
    public void frame(String targetId, int width, int height, int sessionId) {
        JsonNode params = JSON.readTree("{\"data\":\"AAAA\",\"sessionId\":" + sessionId
            + ",\"metadata\":{\"deviceWidth\":" + width + ",\"deviceHeight\":" + height + "}}");
        last(targetId).events.accept(new CdpEvent("Page.screencastFrame", params));
    }


    /** 그 탭이 CDP 사건 하나를 보낸다. {@code params} 는 JSON 글이다. 그 탭에 열린 연결마다 보내고, 없으면 버린다. */
    public void event(String targetId, String method, String params) {
        for (Connection connection : connections.getOrDefault(targetId, List.of())) {
            if (connection.open) {
                connection.events.accept(new CdpEvent(method, JSON.readTree(params)));
            }
        }
    }


    /** 그 탭에 지금 열린 연결이 있는가. */
    public boolean connected(String targetId) {
        return connections.getOrDefault(targetId, List.of()).stream().anyMatch(connection -> connection.open);
    }


    /** 그 탭에 마지막으로 붙은 연결이다. 없으면 null 이다. */
    private Connection last(String targetId) {
        List<Connection> attachedTo = connections.get(targetId);
        return attachedTo == null || attachedTo.isEmpty() ? null : attachedTo.getLast();
    }


    /** 그 탭의 연결이 상대 쪽에서 끊긴다. */
    public void drop(String targetId) {
        Connection connection = last(targetId);
        connection.open = false;
        connection.closed.run();
    }


    /** 그 탭의 연결을 이쪽이 닫았는가. */
    public boolean closedByUs(String targetId) {
        Connection connection = last(targetId);
        return connection != null && connection.closedByUs;
    }


    /** 붙잡은 {@code Page.startScreencast} 가 있는가. */
    public boolean screencastHeld() {
        return heldScreencast != null;
    }


    /** 붙잡은 {@code Page.startScreencast} 를 연결이 닫힌 것처럼 실패로 끝낸다. */
    public void releaseScreencast() {
        heldScreencast.completeExceptionally(new IllegalStateException("cdp connection is closed"));
    }


    /** 그 메서드로 보낸 명령이다. */
    public List<Sent> sent(String method) {
        return sent.stream().filter(command -> command.method().equals(method)).toList();
    }


    /** 보낸 명령 이름을 차례대로 돌려준다. */
    public List<String> methods() {
        return sent.stream().map(Sent::method).toList();
    }


    private final class Connection implements CdpConnection {

        private final String targetId;
        private final Consumer<CdpEvent> events;
        private final Runnable closed;
        private volatile boolean open = true;
        private volatile boolean closedByUs;


        private Connection(String targetId, Consumer<CdpEvent> events, Runnable closed) {
            this.targetId = targetId;
            this.events = events;
            this.closed = closed;
        }


        @Override
        public CompletableFuture<JsonNode> send(String method, Map<String, Object> params) {
            if (!open) {
                return CompletableFuture.failedFuture(new IllegalStateException("cdp connection is closed"));
            }
            sent.add(new Sent(targetId, method, params));
            onSend.run();
            if (method.equals(failMethod)) {
                return CompletableFuture.failedFuture(new IllegalStateException("cdp rejected " + params));
            }
            if ("Page.startScreencast".equals(method) && targetId.equals(holdScreencast)) {
                holdScreencast = null;
                heldScreencast = new CompletableFuture<>();
                return heldScreencast;
            }
            if ("Page.getNavigationHistory".equals(method)) {
                return CompletableFuture.completedFuture(
                    JSON.readTree(responses.getOrDefault(method, "{\"currentIndex\":1,\"entries\":[{\"id\":11},{\"id\":12}]}")));
            }
            // 사진 뒤 문서 주소 확인이다. 정하지 않으면 읽기 식 답과 같은 문서에 있다
            String response = "Runtime.evaluate".equals(method) && "location.href".equals(params.get("expression"))
                ? responses.getOrDefault("location.href", "{\"result\":{\"value\":\"https://mail.example.com/inbox\"}}")
                : responses.get(method);
            return CompletableFuture.completedFuture(response == null ? JSON.createObjectNode() : JSON.readTree(response));
        }


        @Override
        public boolean open() {
            return open;
        }


        @Override
        public void close() {
            open = false;
            closedByUs = true;
        }
    }
}
