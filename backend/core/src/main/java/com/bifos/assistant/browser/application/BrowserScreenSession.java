package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.port.BrowserScreenSink;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserRemoteScreen;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PluginTab;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import tools.jackson.databind.JsonNode;

/** 한 화면의 붙음, 입력 수락과 차지 전환은 같은 잠금에서 정한다. 소켓 쓰기와 SSE 쓰기는 대기열에 넘긴다. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Accessors(fluent = true)
final class BrowserScreenSession {
    static final String REPLACED = "replaced";
    static final String STOPPED = "stopped";
    static final String TIMEOUT = "timeout";

    @Getter(AccessLevel.PACKAGE)
    private final Long browserId;
    @Getter(AccessLevel.PACKAGE)
    private final Long userId;
    private final BrowserRemoteScreen remote;
    private final BrowserCurrentScreen currentScreen;
    private final BrowserUsageHandle usage;
    private final BrowserScreenSink sink;
    private final BrowserAgentTabs agentTabs;
    private final ScheduledExecutorService scheduler;
    private final Consumer<BrowserScreenSession> ended;
    private final BrowserScreenHold hold;
    private final BackgroundTasks background;
    private final BooleanSupplier returning;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final List<ScheduledFuture<?>> tasks = new ArrayList<>();
    private final CompletableFuture<Void> attached = new CompletableFuture<>();
    private final Set<Long> pending = new HashSet<>();
    private BrowserScreenOutput output;
    private BrowserRemoteScreen.Channel channel;
    private List<PluginTab> plugins;
    private String targetId;
    private String startUrl;
    private long generation;
    private long sequence;
    private boolean accepted;
    private boolean claimed;
    private int transitions;
    private BrowserScreenInput deferredSize;
    private Map<String, Object> shown;


    boolean closed() {
        return closed.get();
    }


    void start(Target target, String url, Duration timeout, Duration interval, Duration heartbeat) {
        output = new BrowserScreenOutput(sink, background, () -> close(null));
        sink.onClose(() -> close(null));
        require(!closed());
        List<PluginTab> initial = currentScreen.pluginTabs(browserId);
        BrowserRemoteScreen.Channel opened = remote.connect(target, this::receive, () -> close(null));
        synchronized (this) {
            if (closed()) {
                opened.close(null);
                throw unavailable();
            }
            channel = opened;
            plugins = initial;
            startUrl = url;
            send(Map.of("type", "open", "deadlineMs", timeout.toMillis(), "pluginTabs", plugins));
        }
        attached.orTimeout(5, TimeUnit.SECONDS).join();
        hold.send(output);
        synchronized (this) {
            if (closed()) {
                throw unavailable();
            }
            tasks.add(scheduler.schedule(() -> close(TIMEOUT), timeout.toMillis(), TimeUnit.MILLISECONDS));
            tasks.add(repeat(this::refresh, interval));
            tasks.add(repeat(() -> {
                if (!sink.ping()) {
                    close(null);
                }
            }, heartbeat));
        }
    }


    private ScheduledFuture<?> repeat(Runnable work, Duration delay) {
        return scheduler.scheduleWithFixedDelay(() -> {
            try {
                work.run();
            } catch (RuntimeException ex) {
                close(null);
            }
        }, delay.toMillis(), delay.toMillis(), TimeUnit.MILLISECONDS);
    }


    private void refresh() {
        List<PluginTab> next = currentScreen.pluginTabs(browserId);
        synchronized (this) {
            if (closed()) {
                return;
            }
            if (!plugins.equals(next)) {
                plugins = next;
                send(Map.of("type", "tabs", "pluginTabs", plugins));
            }
            updateClaim(false);
            restoreSize();
        }
        hold.send(output);
    }


    private void receive(JsonNode message) {
        String reason;
        synchronized (this) {
            if (closed()) {
                return;
            }
            String type = text(message, "type");
            if (!accepted) {
                require("accepted".equals(type));
                accepted = true;
                return;
            }
            if (!"closed".equals(type)) {
                handle(type, message);
                return;
            }
            reason = text(message, "reason");
            require(Set.of(TIMEOUT, STOPPED, REPLACED).contains(reason));
        }
        close(reason);
    }


    private void handle(String type, JsonNode message) {
        if ("ack".equals(type)) {
            require(Set.of("done", "discarded", "failed").contains(text(message, "result")));
            require(pending.remove(number(message, "seq")));
            notifyAll();
            return;
        }
        long next = number(message, "generation");
        if ("attached".equals(type)) {
            require(next > generation);
            generation = next;
            targetId = text(message, "tabId");
            require(targetId.matches("[a-zA-Z0-9]{1,128}"));
            updateClaim(true);
            output.attached();
            shown = null;
            screen(message);
            if (startUrl != null) {
                if (transitions == 0 && !returning.getAsBoolean() && !claimed && !hold.blocksInput()) {
                    submit(Map.of("type", "navigate", "url", startUrl));
                }
                startUrl = null;
            }
            attached.complete(null);
            return;
        }
        require(generation > 0 && next <= generation);
        if (next != generation) {
            return;
        }
        switch (type) {
            case "screen" -> screen(message);
            case "frame" -> {
                restoreSize();
                output.offer("frame", Map.of("data", text(message, "data"),
                    "width", Math.toIntExact(number(message, "width")), "height", Math.toIntExact(number(message, "height"))));
            }
            case "dialog" -> {
                boolean dialog = flag(message, "open");
                output.offer("dialog", dialog ? Map.of("open", true, "type", text(message, "kind"),
                    "message", PageReadScript.clip(text(message, "message"), 500)) : Map.of("open", false));
            }
            default -> throw unavailable();
        }
    }


    private void screen(JsonNode message) {
        require(targetId.equals(text(message, "tabId")));
        Map<String, Object> view = BrowserScreenTabs.screen(
            new CdpTarget(targetId, text(message, "title"), text(message, "url")), flag(message, "popup"));
        if (!view.equals(shown)) {
            output.offer("screen", view);
            shown = view;
        }
    }


    private static String text(JsonNode message, String name) {
        require(message.path(name).isString());
        return message.path(name).asString();
    }


    private static long number(JsonNode message, String name) {
        JsonNode value = message.path(name);
        require(value.isIntegralNumber() && value.canConvertToLong() && value.asLong() > 0);
        return value.asLong();
    }


    private static boolean flag(JsonNode message, String name) {
        require(message.path(name).isBoolean());
        return message.path(name).asBoolean();
    }


    private static void require(boolean valid) {
        if (!valid) {
            throw unavailable();
        }
    }


    private static ApiException unavailable() {
        return new ApiException(ErrorCode.BROWSER_START_FAILED, "browser screen unavailable");
    }


    void input(BrowserScreenInput input) {
        boolean resize = input.kind() == BrowserScreenInput.Kind.RESIZE;
        synchronized (this) {
            if (closed() || generation == 0) {
                throw new ApiException(ErrorCode.BROWSER_SCREEN_CLOSED, "browser screen is closed");
            }
            updateClaim(false);
            if (resize) {
                deferredSize = input;
                restoreSize();
                return;
            }
            if (transitions > 0 || returning.getAsBoolean() || claimed || hold.blocksInput()) {
                return;
            }
            submit(input.message());
        }
        hold.humanInput();
    }


    private void submit(Map<String, ?> input) {
        if (pending.size() >= 128) {
            close(null);
            throw unavailable();
        }
        pending.add(++sequence);
        send(Map.of("type", "input", "generation", generation, "seq", sequence, "input", input));
    }


    private void send(Map<String, ?> message) {
        try {
            channel.send(message);
        } catch (RuntimeException ex) {
            close(null);
            throw unavailable();
        }
    }


    synchronized void updateClaim(boolean force) {
        if (closed() || generation == 0) {
            return;
        }
        boolean next = agentTabs.held(browserId, targetId);
        if (force || next != claimed) {
            claimed = next;
            send(Map.of("type", "claim", "generation", generation, "claimed", next));
            if (!force) {
                restoreSize();
            }
        }
    }


    /** 서비스는 차지 중인 탭의 크기를 기억하지 않는다. 놓은 뒤 마지막 크기만 현재 세대에 적용한다. */
    private void restoreSize() {
        if (deferredSize != null && !claimed && transitions == 0 && !returning.getAsBoolean()) {
            BrowserScreenInput size = deferredSize;
            deferredSize = null;
            submit(size.message());
        }
    }


    /** 확인 창 응답이 앞 입력보다 먼저 끝날 수 있어, 마지막 순번 하나로 완료를 판정하지 않는다. */
    synchronized void awaitInputs() {
        transitions++;
        try {
            updateClaim(false);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
            while (!pending.isEmpty() && !closed()) {
                // 잠금 전에 확인하고도 새 입력이 들어왔으면, 로그인 시작을 막지 않고 이번 차례를 거절한다.
                require(!BrowserLoginHold.inScreenAccess(userId));
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    throw unavailable();
                }
                TimeUnit.NANOSECONDS.timedWait(this, left);
            }
            require(pending.isEmpty());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } finally {
            transitions--;
        }
    }


    void close(String reason) {
        BrowserRemoteScreen.Channel current;
        synchronized (this) {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            tasks.forEach(task -> task.cancel(false));
            current = channel;
            channel = null;
            attached.completeExceptionally(unavailable());
            notifyAll();
            if (output != null) {
                output.stop();
            }
        }
        try {
            if (current != null) {
                current.close(reason);
            }
            if (reason != null && generation > 0) {
                sink.trySend("closed", Map.of("reason", reason));
            }
        } finally {
            try {
                sink.complete();
            } finally {
                usage.close();
                ended.accept(this);
            }
        }
    }
}
