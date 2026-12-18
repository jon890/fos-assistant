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
import java.util.HashMap;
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
    private static final int FRAME_PULL_VERSION = 1;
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
    /** 순번별로 확인 창을 열 수 있는 사람 입력의 세대를 기억한다. 크기와 확인 창 응답은 세대 0으로 구분한다. */
    private final Map<Long, Long> pending = new HashMap<>();
    private boolean dialogOpen;
    private BrowserScreenOutput output;
    private BrowserRemoteScreen.Channel channel;
    private List<PluginTab> plugins;
    private String targetId;
    /** 옛 이미지가 팝업이라고만 알려 주고 부모 목록을 주지 않으면 null 이다. */
    private List<String> openerTabIds = List.of();
    private String startUrl;
    private long generation;
    private long sequence;
    private boolean accepted;
    private boolean framePull;
    private boolean framePending;
    private boolean claimed;
    private int transitions;
    private BrowserScreenInput deferredSize;
    private Map<String, Object> shown;


    boolean closed() {
        return closed.get();
    }


    void start(Target target, String url, Duration timeout, Duration interval, Duration heartbeat) {
        output = new BrowserScreenOutput(sink, background, () -> close(null), this::nextFrame);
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
            send(Map.of("type", "open", "deadlineMs", timeout.toMillis(), "pluginTabs", plugins, "framePull", FRAME_PULL_VERSION));
        }
        attached.orTimeout(5, TimeUnit.SECONDS).join();
        hold.send(output, canAnswerDialog());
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
        hold.send(output, canAnswerDialog());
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
                if (message.has("framePull")) {
                    require(number(message, "framePull") == FRAME_PULL_VERSION);
                    framePull = true;
                }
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
            require(pending.remove(number(message, "seq")) != null);
            notifyAll();
            return;
        }
        long next = number(message, "generation");
        if ("attached".equals(type)) {
            require(next > generation);
            generation = next;
            dialogOpen = false;
            targetId = text(message, "tabId");
            require(targetId.matches("[a-zA-Z0-9]{1,128}"));
            boolean discarded = output.attached();
            shown = null;
            screen(message, true);
            if (discarded) {
                nextFrame();
            }
            if (startUrl != null) {
                if (transitions == 0 && !returning.getAsBoolean() && !claimed && !hold.blocksInput()) {
                    submit(Map.of("type", "navigate", "url", startUrl), true);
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
            case "screen" -> screen(message, false);
            case "frame" -> {
                require(!framePending);
                framePending = framePull;
                restoreSize();
                output.offer("frame", Map.of("data", text(message, "data"),
                    "width", Math.toIntExact(number(message, "width")), "height", Math.toIntExact(number(message, "height"))));
            }
            case "dialog" -> {
                // 브라우저 시작 프로세스가 창이 뜨기 전부터 감시하며, 이미 열린 창도 붙은 세대에 전달한다.
                // 사람 입력보다 먼저 도착한 창도 그리되, 창에 대한 응답은 사람의 입력에서만 보낸다.
                dialogOpen = flag(message, "open");
                output.offer("dialog", dialogOpen ? Map.of("open", true, "type", text(message, "kind"),
                    "message", PageReadScript.clip(text(message, "message"), 500)) : Map.of("open", false));
            }
            default -> throw unavailable();
        }
    }


    /** 연결 전체에서 한 장만 쓰므로 탭이 바뀌어도 쓰는 중인 그림이 끝나야 다음 장을 받는다. */
    private synchronized void nextFrame() {
        if (!closed() && framePending) {
            framePending = false;
            send(Map.of("type", "nextFrame"));
        }
    }


    private void screen(JsonNode message, boolean first) {
        require(targetId.equals(text(message, "tabId")));
        boolean popup = flag(message, "popup");
        openerTabIds = openers(message.path("openerTabIds"), popup);
        updateClaim(first);
        Map<String, Object> view = BrowserScreenTabs.screen(
            new CdpTarget(targetId, text(message, "title"), text(message, "url")), popup);
        if (!view.equals(shown)) {
            output.offer("screen", view);
            shown = view;
        }
    }


    private static List<String> openers(JsonNode ids, boolean popup) {
        if (ids.isMissingNode()) {
            return popup ? null : List.of();
        }
        require(ids.isArray() && popup == !ids.isEmpty());
        List<String> parents = new ArrayList<>();
        for (JsonNode id : ids) {
            require(id.isString() && id.asString().matches("[a-zA-Z0-9]{1,128}"));
            parents.add(id.asString());
        }
        return parents;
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
        if (!resize && hold.rejectInput()) {
            return;
        }
        try {
            accept(input, resize);
        } finally {
            if (!resize) {
                hold.finishInput();
            }
        }
    }


    /** 로그인 카드 만료 처리는 입력을 보내고 마지막 사람 활동 시각을 기록할 때까지 기다린다. */
    private void accept(BrowserScreenInput input, boolean resize) {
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
            if (returning.getAsBoolean() || claimed) {
                return;
            }
            boolean answer = input.kind() == BrowserScreenInput.Kind.DIALOG;
            if (transitions > 0 || hold.blocksInput()) {
                // 카드가 닫히거나 만료돼도 바로 앞 사람 입력을 끝낼 답만 받는다. 새 사람 활동으로 세지 않는다.
                if (answer && canAnswerDialog()) {
                    submit(input.message(), false);
                }
                return;
            }
            submit(input.message(), !answer);
        }
        hold.humanInput();
    }


    private synchronized boolean canAnswerDialog() {
        return dialogOpen && !claimed && pending.containsValue(generation);
    }


    private void submit(Map<String, ?> input, boolean mayOpenDialog) {
        if (pending.size() >= 128) {
            close(null);
            throw unavailable();
        }
        pending.put(++sequence, mayOpenDialog ? generation : 0L);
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
        boolean next = agentTabs.heldForScreen(browserId, targetId, openerTabIds);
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
            submit(size.message(), false);
        }
    }


    /** 확인 창 응답이 앞 입력보다 먼저 끝날 수 있어, 마지막 순번 하나로 완료를 판정하지 않는다. */
    synchronized void awaitInputs(boolean givingBack) {
        transitions++;
        try {
            updateClaim(false);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
            while (!pending.isEmpty() && !closed()) {
                // 잠금 전에 확인하고도 새 입력이 들어왔으면, 로그인 시작을 막지 않고 이번 차례를 거절한다.
                require(!BrowserLoginHold.inScreenAccess(userId));
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    throw givingBack ? giveBackTimeout() : unavailable();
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


    private ApiException giveBackTimeout() {
        if (canAnswerDialog()) {
            return new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "사이트 확인 창에 먼저 답한 뒤 다시 돌려주세요.");
        }
        return new ApiException(ErrorCode.BROWSER_BUSY, "화면 입력이 아직 끝나지 않았어요. 잠시 뒤 다시 시도해 주세요.");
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
