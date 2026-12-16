package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.shared.error.FailureCause;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * 간편 로그인 단추를 누른 뒤의 CDP 사건을 모은다(docs/features/browser/in-chat-login/design.md 의 「PR7 고른 단추와 새 탭, 팝업」). 로그인 탭이 연
 * 새 탭과 팝업({@code openerId}), 그 탭들이 1초 안에 닫혔는지, 로그인 탭과 팝업의 최상위 문서 요청이 사이트와 다른 등록 도메인을 거쳤는지를 본다.
 * 사건은 CDP 처리기 스레드에서 오고, 읽기는 기다리는 스레드가 한다. 주소와 화면 글은 기록하지 않는다.
 */
@Slf4j
final class ProviderWatch implements AutoCloseable {

    /** 이보다 빨리 닫힌 팝업은 계정 세션으로 곧바로 돌아온 계정 단계로 본다. */
    static final Duration QUICK_CLOSE = Duration.ofSeconds(1);

    private final String loginTab;
    private final String site;
    private final Set<String> existing;
    private final LongSupplier nanos;
    /** 로그인 탭이 연 탭과 생긴 때다. */
    private final Map<String, Long> created = new ConcurrentHashMap<>();
    private final Map<String, CdpConnection> listening = new ConcurrentHashMap<>();
    private volatile boolean accountStep;


    /**
     * @param existing 사건 연결을 열기 전에 있던 탭이다. 사건을 켤 때 함께 오는 이 탭들의 사건은 뺀다
     */
    ProviderWatch(String loginTab, String site, Set<String> existing, LongSupplier nanos) {
        this.loginTab = loginTab;
        this.site = site;
        this.existing = Set.copyOf(existing);
        this.nanos = nanos;
    }


    /** 브라우저 수준 연결의 사건이다. */
    void target(CdpEvent event) {
        JsonNode params = event.params();
        if ("Target.targetCreated".equals(event.method())) {
            JsonNode info = params.path("targetInfo");
            String id = info.path("targetId").asString("");
            if ("page".equals(info.path("type").asString("")) && loginTab.equals(info.path("openerId").asString("")) && !existing.contains(id)) {
                created.putIfAbsent(id, nanos.getAsLong());
            }
        } else if ("Target.targetDestroyed".equals(event.method())) {
            Long at = created.get(params.path("targetId").asString(""));
            if (at != null && nanos.getAsLong() - at < QUICK_CLOSE.toNanos()) {
                accountStep = true;
            }
        }
    }


    /** 그 탭의 최상위 문서 요청을 듣는다. 이미 듣고 있거나 붙지 못하면 아무것도 하지 않는다. */
    void listen(CdpConnector connector, URI cdp, String tab) {
        if (listening.containsKey(tab)) {
            return;
        }
        AtomicReference<String> frame = new AtomicReference<>();
        try {
            CdpConnection connection = connector.connect(cdp, tab, event -> document(frame.get(), event), () -> {
            });
            listening.put(tab, connection);
            frame.set(connection.send("Page.getFrameTree", Map.of()).join().path("frameTree").path("frame").path("id").asString(""));
            connection.send("Network.enable", Map.of()).join();
        } catch (RuntimeException ex) {
            log.debug("provider login network watch failed cause={}", FailureCause.trace(ex));
        }
    }


    /** 끼워진 화면이 아닌 최상위 문서 요청과 그 redirect 가 사이트와 다른 등록 도메인이면 계정 단계로 적는다. */
    private void document(String frame, CdpEvent event) {
        JsonNode params = event.params();
        if (!"Network.requestWillBeSent".equals(event.method()) || !"Document".equals(params.path("type").asString(""))
            || frame == null || frame.isEmpty() || !frame.equals(params.path("frameId").asString(""))) {
            return;
        }
        String host = WebHosts.host(params.path("request").path("url").asString(""));
        if (host != null && !host.isBlank() && !LoginSites.belongs(host, site)) {
            accountStep = true;
        }
    }


    /** 로그인 탭이 연 탭이다. */
    Set<String> created() {
        return Set.copyOf(created.keySet());
    }


    boolean accountStep() {
        return accountStep;
    }


    @Override
    public void close() {
        listening.values().forEach(CdpConnection::close);
        listening.clear();
    }
}
