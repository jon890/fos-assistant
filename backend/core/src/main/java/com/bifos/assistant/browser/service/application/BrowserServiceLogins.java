package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserRemoteScreen;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Map;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 화면의 값이나 서비스의 오류 본문을 실패 사유에 싣지 않는다. */
@Component
@RequiredArgsConstructor
public class BrowserServiceLogins implements BrowserLoginLink {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration DEADLINE = Duration.ofSeconds(10);
    private static final Duration DISPLAY_DEADLINE = Duration.ofMillis(750);
    private final BrowserServiceClient client;


    @Override
    public JsonNode call(Target target, Action action, String caller, Map<String, ?> request) {
        if (!BrowserScreenLink.LOGIN.equals(caller) && !(action == Action.READ && "work".equals(request.get("purpose"))
            && (BrowserScreenLink.SYSTEM.equals(caller) || BrowserScreenLink.TOOL.equals(caller)))) {
            throw new IllegalArgumentException("invalid login caller");
        }
        ServiceOperation operation = ServiceOperation.valueOf("LOGIN_" + action.name());
        if (operation == ServiceOperation.LOGIN_SITE_DISPLAY
            && !client.supports(target, operation, DISPLAY_DEADLINE)) {
            return JSON.createObjectNode();
        }
        return invoke(target, operation, caller, request);
    }


    @Override
    public JsonNode fillPicked(Target target, Map<String, ?> request) {
        Map<String, Object> body = new HashMap<>(request);
        BrowserServiceScreens.by(target, body);
        return invoke(target, ServiceOperation.SECRET_FILL, BrowserScreenLink.LOGIN, body);
    }


    @Override
    public Runnable watch(Target target, String tabId, String mode, String host, Consumer<JsonNode> receive, Runnable lost) {
        String subscription = UUID.randomUUID().toString();
        Map<String, Object> open = new HashMap<>(Map.of("type", "open", "tabId", tabId, "mode", mode,
            "subscription", subscription, "deadlineMs", Duration.ofMinutes(10).toMillis()));
        if (host != null) {
            open.put("host", host);
        }
        CompletableFuture<Boolean> accepted = new CompletableFuture<>();
        AtomicBoolean closed = new AtomicBoolean();
        BrowserRemoteScreen.Connection connection = client.connect(ServiceOperation.LOGIN_WATCH, BrowserScreenLink.LOGIN, target, event -> {
            synchronized (closed) {
                if (closed.get()) {
                    return;
                }
                if (!tabId.equals(event.path("tabId").asString("")) || !subscription.equals(event.path("subscription").asString(""))) {
                    throw new IllegalStateException("invalid login subscription");
                }
                if ("accepted".equals(event.path("type").asString(""))) {
                    if (!accepted.complete(true)) {
                        throw new IllegalStateException("duplicate login acceptance");
                    }
                } else if (accepted.getNow(false)) {
                    receive.accept(event);
                } else {
                    throw new IllegalStateException("login subscription not accepted");
                }
            }
        }, () -> {
            if (closed.compareAndSet(false, true)) {
                accepted.complete(false);
                lost.run();
            }
        });
        BrowserRemoteScreen.Channel channel = switch (connection) {
            case BrowserRemoteScreen.Connected connected -> connected.channel();
            case BrowserRemoteScreen.Unsupported unsupported -> throw new IllegalStateException("login watch unsupported");
            case BrowserRemoteScreen.Unreachable unreachable -> throw new IllegalStateException("login watch unreachable kind=" + unreachable.kind());
        };
        Runnable stop = () -> {
            synchronized (closed) {
                if (closed.compareAndSet(false, true)) {
                    channel.close(null);
                }
            }
        };
        try {
            channel.send(open);
            if (!accepted.completeOnTimeout(false, 5, TimeUnit.SECONDS).join() || closed.get()) {
                throw new IllegalStateException("login subscription failed");
            }
            return stop;
        } catch (RuntimeException ex) {
            stop.run();
            throw ex;
        }
    }


    @Override
    public void clearCookies(Target target, List<String> domains) {
        JsonNode result = invoke(target, ServiceOperation.COOKIES_CLEAR, BrowserScreenLink.SYSTEM, Map.of("domains", domains));
        if (!result.path("cleared").isBoolean() || !result.path("cleared").asBoolean()) {
            throw new IllegalStateException("cookie clear failed");
        }
    }


    private JsonNode invoke(Target target, ServiceOperation operation, String caller, Map<String, ?> request) {
        byte[] bytes = JSON.writeValueAsBytes(request);
        try {
            Duration deadline = operation == ServiceOperation.LOGIN_SITE_DISPLAY ? DISPLAY_DEADLINE : DEADLINE;
            ServiceReply reply = client.call(operation, target.browser(), deadline, operation.retryable(), caller, bytes);
            if (reply instanceof ServiceReply.Ok ok) {
                return ok.result();
            }
            if (reply instanceof ServiceReply.Failed failed) {
                throw new BrowserLoginLink.Refused(failed.code());
            }
            throw new IllegalStateException("login operation failed");
        } finally {
            Arrays.fill(bytes, (byte)0);
        }
    }
}
