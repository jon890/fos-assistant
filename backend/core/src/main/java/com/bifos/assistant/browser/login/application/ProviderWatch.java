package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.dto.LoginWatchEvent;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * 간편 로그인 단추를 누른 뒤의 사건을 모은다(docs/features/browser/in-chat-login/design.md 의 「PR7 고른 단추와 새 탭, 팝업」). 브라우저 서비스의
 * {@code login.watch} 를 {@code provider} 로 열어, 로그인 창이 연 새 탭과 팝업, 그 탭들이 1초 안에 닫혔는지, 로그인 창의 최상위 문서가 사이트와 다른 등록
 * 도메인으로 옮겨 갔는지를 본다. 사건은 구독 스레드에서 오고, 읽기는 기다리는 스레드가 한다. 주소와 화면 글은 기록하지 않는다.
 */
@Slf4j
final class ProviderWatch implements AutoCloseable {

    /** 이보다 빨리 닫힌 팝업은 계정 세션으로 곧바로 돌아온 계정 단계로 본다. */
    static final Duration QUICK_CLOSE = Duration.ofSeconds(1);

    private final String site;
    private final LongSupplier nanos;
    /** 로그인 창이 연 탭과 생긴 때다. */
    private final Map<String, Long> created = new ConcurrentHashMap<>();
    private volatile boolean accountStep;
    private volatile boolean lost;
    private Runnable stop;


    ProviderWatch(String site, LongSupplier nanos) {
        this.site = site;
        this.nanos = nanos;
    }


    /**
     * 그 로그인 창의 감지를 연다. 단추를 누르는 쪽은 서비스가 구독을 받았고 연결이 살아 있는지 먼저 본다.
     */
    static ProviderWatch open(BrowserLoginLink service, Target target, String loginTab, String site, LongSupplier nanos) {
        ProviderWatch watch = new ProviderWatch(site, nanos);
        try {
            watch.stop = service.watch(target, loginTab, "provider", null, watch::event, () -> watch.lost = true);
        } catch (RuntimeException ex) {
            log.warn("provider login watch failed cause={}", FailureCause.trace(ex));
        }
        return watch;
    }


    boolean ready() {
        return stop != null && !lost;
    }


    /** 서비스가 보낸 사건 하나다. 새 탭, 닫힘, 로그인 창의 최상위 이동만 본다. */
    void event(JsonNode event) {
        LoginWatchEvent type = LoginWatchEvent.of(event);
        switch (type) {
            case POPUP -> created.putIfAbsent(event.path("id").asString(""), nanos.getAsLong());
            case DESTROYED -> {
                Long at = created.get(event.path("id").asString(""));
                if (at != null && nanos.getAsLong() - at < QUICK_CLOSE.toNanos()) {
                    accountStep = true;
                }
            }
            case NAVIGATED, DOCUMENT_REQUEST -> {
                String host = type == LoginWatchEvent.DOCUMENT_REQUEST ? event.path("host").asString("") : WebHosts.host(event.path("url").asString(""));
                if (host != null && !host.isBlank() && !LoginSites.belongs(host, site)) {
                    accountStep = true;
                }
            }
            default -> {
            }
        }
    }


    /** 로그인 창이 연 탭이다. */
    Set<String> created() {
        created.remove("");
        return Set.copyOf(created.keySet());
    }


    /** 계정 단계를 거쳤는가. 따라가기가 팝업이 다른 등록 도메인으로 간 것을 보았을 때도 적는다. */
    boolean accountStep() {
        return accountStep;
    }


    void accountStep(boolean seen) {
        accountStep |= seen;
    }


    @Override
    public void close() {
        if (stop != null) {
            stop.run();
        }
    }
}
