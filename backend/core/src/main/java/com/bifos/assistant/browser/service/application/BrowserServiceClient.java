package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.domain.BrowserRemoteScreen;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.application.dto.ServiceResponse;
import com.bifos.assistant.browser.service.application.port.BrowserServiceTransport;
import com.bifos.assistant.browser.service.application.support.BrowserActionLog;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import com.bifos.assistant.shared.concurrent.CallerLogContext;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.browser.service.domain.LoginCipher;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 브라우저 서비스를 부른다. 요청마다 그 컨테이너의 열쇠로 서명하고 응답의 서명을 확인한다
 * (docs/features/browser/browser-service/design.md 의 「인증」, 「서비스가 죽었을 때의 Control Plane」).
 *
 * <p>서명이 없거나 다른 응답은 닿지 못한 것으로 본다. 맞는 열쇠가 없는 쪽의 답({@code no_key}, {@code bad_auth})과 브라우저 망의 다른 쪽이 꾸민 답을
 * 판정에 쓰지 않기 위해서다.
 *
 * <p>서비스는 죽으면 컨테이너의 시작 스크립트가 다시 띄운다. 닿지 못했을 때 다시 보내도 되는 동작은 {@code ready} 가 답할 때까지
 * {@code assistant.browser.service-restart-wait} 까지 기다렸다가 새 서명으로 한 번 다시 보낸다. 바꾸는 동작은 다시 보내지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserServiceClient implements BrowserRemoteScreen {

    /** 켜기와 살아 있음 확인은 Control Plane 이 스스로 부른다. 부른 쪽은 서명에 들어가고 동작 로그에 남는다. */
    static final String CALLER = "system";
    /** 서비스가 다시 뜨기를 기다리며 {@code ready} 를 다시 보는 간격이다. */
    static final Duration POLL_INTERVAL = Duration.ofMillis(500);
    /** {@code ready} 한 번의 마감이다. */
    static final Duration READY_DEADLINE = Duration.ofSeconds(2);
    /** 기존 기준 포트의 다음 포트가 Chromium 의 loopback CDP 이고 그 다음 포트가 서비스다. */
    static final int PORT_OFFSET = 2;

    private static final Duration TRANSPORT_MARGIN = Duration.ofSeconds(1);
    private static final int NONCE_BYTES = 16;
    private static final int DEFAULT_PORT = 80;
    private static final byte[] NO_BODY = new byte[0];
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final BrowserServiceSecret secret;
    private final BrowserServiceTransport transport;
    private final LiveProperties<BrowserProperties> properties;
    private final Clock clock;
    /** 다시 보기 전에 쉬는 함수다. 테스트가 바꿔 끼운다. */
    Consumer<Duration> pause = BrowserServiceClient::sleep;


    /**
     * 동작 하나를 부른다.
     *
     * @param containerId 열쇠를 만들 컨테이너 번호
     * @param cdp 그 컨테이너의 기준 주소. 서비스 주소를 여기서 계산하고 기준 주소에는 연결하지 않는다
     * @param deadline 서비스가 동작을 멈출 마감
     * @param awaitRestart 닿지 못했을 때 서비스가 다시 뜨기를 기다려 한 번 다시 보낼지. 켜는 중에는 부르는 쪽이 스스로 되풀이하므로 거짓이다
     */
    public ServiceReply call(ServiceOperation operation, String containerId, URI cdp, Duration deadline, boolean awaitRestart) {
        return call(operation, containerId, cdp, deadline, awaitRestart, CALLER, NO_BODY);
    }


    /**
     * 본문이 있는 동작 하나를 부른다. 닿지 못해 다시 보낼 때는 같은 본문을 새 서명으로 보낸다.
     *
     * @param caller 부른 쪽. 서명에 들어간다
     * @param body JSON 본문
     */
    public ServiceReply call(
        ServiceOperation operation, String containerId, URI cdp, Duration deadline, boolean awaitRestart, String caller, byte[] body) {
        byte[] key = ServiceKeys.containerKey(secret.secret(), containerId);
        ServiceReply first = once(operation, key, cdp, deadline, deadline.plus(TRANSPORT_MARGIN), caller, body);
        if (!(first instanceof ServiceReply.Unreachable) || !awaitRestart || !operation.retryable()) {
            return first;
        }
        Instant until = clock.instant().plus(properties.current().serviceRestartWait());
        while (clock.instant().isBefore(until)) {
            pause.accept(POLL_INTERVAL);
            ServiceReply ready = once(ServiceOperation.READY, key, cdp, READY_DEADLINE, READY_DEADLINE.plus(TRANSPORT_MARGIN), CALLER, NO_BODY);
            if (!(ready instanceof ServiceReply.Unreachable)) {
                return operation == ServiceOperation.READY ? ready
                    : once(operation, key, cdp, deadline, deadline.plus(TRANSPORT_MARGIN), caller, body);
            }
        }
        return ServiceReply.UNREACHABLE;
    }


    /** 준비 응답으로 선택 동작만 확인한다. 이전 이미지의 기동과 사용 판정은 바꾸지 않는다. */
    boolean supports(BrowserScreenLink.Target target, ServiceOperation operation, Duration deadline) {
        if (!(call(ServiceOperation.READY, target.containerId(), target.cdp(), deadline, false) instanceof ServiceReply.Ok ok)) {
            return false;
        }
        for (JsonNode name : ok.result().path("operations")) {
            if (operation.operationName().equals(name.asString(""))) {
                return true;
            }
        }
        return false;
    }


    @Override
    public Channel connect(BrowserScreenLink.Target target, Consumer<JsonNode> receive, Runnable lost) {
        return connect(ServiceOperation.SCREEN_STREAM, BrowserScreenLink.SCREEN, target, receive, lost);
    }


    Channel connect(ServiceOperation operation, String caller, BrowserScreenLink.Target target, Consumer<JsonNode> receive, Runnable lost) {
        byte[] key = ServiceKeys.containerKey(secret.secret(), target.containerId());
        Duration deadline = Duration.ofSeconds(5);
        ServiceRequest request = signed(operation, key, target.cdp(), deadline,
            deadline, caller, NO_BODY);
        long started = System.nanoTime();
        // 닫기와 끊김, 서비스가 알린 닫힘이 겹쳐도 먼저 온 하나만 남긴다. 다른 스레드에서 끝나도 연 실행의 번호가 붙는다
        AtomicReference<Optional<String>> ended = new AtomicReference<>();
        // 로그인 감지는 수락돼야, 원격 화면은 탭에 붙어야 쓸 수 있다. 그 전에 닫히면 시간 안에 연결하지 못한 것이다
        String readyEvent = operation == ServiceOperation.LOGIN_WATCH ? "accepted" : "attached";
        AtomicBoolean ready = new AtomicBoolean();
        Runnable record = CallerLogContext.wrap(() -> ended.get().ifPresentOrElse(
            reason -> BrowserActionLog.closed(operation, caller, started, ready.get(), reason),
            () -> BrowserActionLog.lost(operation, caller, started)));
        Consumer<Optional<String>> end = reason -> {
            if (ended.compareAndSet(null, reason)) {
                record.run();
            }
        };
        Channel channel;
        try {
            channel = transport.connect(request, key, event -> {
                String type = event.path("type").asString("");
                if (readyEvent.equals(type)) {
                    ready.set(true);
                }
                if ("closed".equals(type)) {
                    end.accept(Optional.of(event.path("reason").asString("")));
                }
                receive.accept(event);
            }, () -> {
                end.accept(Optional.empty());
                lost.run();
            });
        } catch (RuntimeException ex) {
            BrowserActionLog.refused(operation, caller, started, ex);
            throw ex;
        }
        BrowserActionLog.opened(operation, caller, started);
        return new Channel() {
            @Override
            public void send(Map<String, ?> message) {
                channel.send(message);
            }


            @Override
            public void close(String reason) {
                end.accept(Optional.of(reason == null ? "stopped" : reason));
                channel.close(reason);
            }
        };
    }


    private ServiceReply once(
        ServiceOperation operation, byte[] key, URI cdp, Duration deadline, Duration timeout, String caller, byte[] body) {
        long started = System.nanoTime();
        ServiceRequest request = signed(operation, key, cdp, deadline, timeout, caller, body);
        String nonce = request.headers().get(ServiceSignature.NONCE);
        Optional<ServiceResponse> sent = transport.send(request).filter(response -> verified(operation, key, nonce, response));
        if (sent.isEmpty()) {
            BrowserActionLog.replied(operation, caller, started, ServiceReply.UNREACHABLE);
            return ServiceReply.UNREACHABLE;
        }
        ServiceResponse response = sent.get();
        boolean sealedFailure = operation.sealedBody() && response.status() != 200;
        ServiceReply reply = read(response.body(), operation.sealedBody() && !sealedFailure
            ? new LoginCipher(key, request.method(), request.uri().getPath(), caller,
                request.headers().get(ServiceSignature.TIME), request.headers().get(ServiceSignature.DEADLINE), nonce)
            : null);
        BrowserActionLog.replied(operation, caller, started, reply);
        if (sealedFailure) {
            // 마감을 넘긴 답(504)은 이미 눌렀을 수 있어 누르기 전의 거절과 나눈다. 그 밖의 원인은 부른 쪽에 알리지 않고 로그에만 남긴다
            return new ServiceReply.Failed(response.status() == 504 ? "timeout" : "login_failed", JSON.createObjectNode());
        }
        return reply;
    }


    private static boolean verified(ServiceOperation operation, byte[] key, String nonce, ServiceResponse response) {
        String expected = ServiceSignature.response(ServiceKeys.authKey(key), nonce, response.status(), response.body());
        if (ServiceSignature.matches(expected, response.signature())) {
            return true;
        }
        log.debug("browser service reply unsigned op={} status={}", operation.operationName(), response.status());
        return false;
    }


    private ServiceRequest signed(ServiceOperation operation, byte[] key, URI cdp, Duration deadline, Duration timeout,
        String caller, byte[] body) {
        String time = Long.toString(clock.millis());
        String deadlineMillis = Long.toString(deadline.toMillis());
        String nonce = nonce();
        if (operation.sealedBody()) {
            body = new LoginCipher(key, operation.method(), operation.path(), caller, time, deadlineMillis, nonce).request(body);
        }
        String signature = ServiceSignature.request(
            ServiceKeys.authKey(key), operation.method(), operation.path(), caller, time, deadlineMillis, nonce, body);
        Map<String, String> headers = Map.of(
            ServiceSignature.TIME, time,
            ServiceSignature.NONCE, nonce,
            ServiceSignature.CALLER, caller,
            ServiceSignature.DEADLINE, deadlineMillis,
            ServiceSignature.SIGNATURE, signature);
        return new ServiceRequest(address(cdp, operation), operation.method(), headers, body, timeout);
    }


    private static ServiceReply read(byte[] body, LoginCipher cipher) {
        try {
            JsonNode root = JSON.readTree(body);
            if (root.path("ok").asBoolean(false)) {
                JsonNode result = root.path("result");
                if (cipher != null) {
                    result = cipher.response(result);
                    if (!result.isObject()) {
                        return ServiceReply.UNREACHABLE;
                    }
                }
                return new ServiceReply.Ok(result);
            }
            return cipher == null ? new ServiceReply.Failed(root.path("code").asString(""), root)
                : new ServiceReply.Failed("login_failed", JSON.createObjectNode());
        } catch (JacksonException | IllegalArgumentException ex) {
            return ServiceReply.UNREACHABLE;
        }
    }


    private static URI address(URI cdp, ServiceOperation operation) {
        int relay = cdp.getPort() < 0 ? DEFAULT_PORT : cdp.getPort();
        try {
            return new URI(operation == ServiceOperation.SCREEN_STREAM || operation == ServiceOperation.LOGIN_WATCH ? "ws" : "http", null, cdp.getHost(), relay + PORT_OFFSET, operation.path(), null, null);
        } catch (URISyntaxException ex) {
            throw new IllegalStateException("browser service address is not valid", ex);
        }
    }


    private static String nonce() {
        byte[] bytes = new byte[NONCE_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the browser service", ex);
        }
    }
}
