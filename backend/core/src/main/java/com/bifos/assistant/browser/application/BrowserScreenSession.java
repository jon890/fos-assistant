package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.dto.BrowserWindowSnapshot;
import com.bifos.assistant.browser.application.port.BrowserScreenSink;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/** 로그인 화면 하나다. CDP 연결, 받는 쪽, 사용 핸들을 하나씩 쥔다. 계약은 {@code docs/features/browser/user-browser/flow.md} 의 「로그인 화면」 이다. */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Accessors(fluent = true)
public class BrowserScreenSession {

    /** screencast 인자다. 프레임 하나가 수백 KB 다. */
    static final Map<String, Object> SCREENCAST = Map.of("format", "jpeg", "quality", 60, "maxWidth", 1600, "maxHeight", 2000);

    /** 사람 폭을 보낸 탭을 에이전트가 쥐면 이 크기로 바꾼다. 지우면 플러그인이 먼저 건 크기까지 지워져 플러그인 탭 크기(FHD)와 같게 둔다. */
    static final Map<String, Object> AGENT_METRICS = Map.of("width", 1920, "height", 1080, "deviceScaleFactor", 1, "mobile", false);
    static final String REPLACED = "replaced";
    static final String STOPPED = "stopped";
    static final String TIMEOUT = "timeout";
    /** 프레임 없이 연이어 끊긴 연결을 다시 잇는 상한이다. */
    static final int MAX_RECONNECTS = 3;

    @Getter(AccessLevel.PACKAGE)
    private final Long browserId;

    @Getter(AccessLevel.PACKAGE)
    private final Long userId;

    private final URI cdp;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserCurrentScreen currentScreen;
    private final BrowserUsageHandle usage;
    private final BrowserScreenSink sink;
    private final BrowserAgentTabs agentTabs;
    private final ScheduledExecutorService scheduler;
    private final Consumer<BrowserScreenSession> ended;
    private final BrowserScreenHold hold;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final List<ScheduledFuture<?>> tasks = new ArrayList<>();
    private final Object lock = new Object();

    // 아래 상태는 lock 으로 지킨다. 탭을 옮길 때마다 세대가 오른다
    private CdpConnection connection;
    private String targetId;
    private long generation;
    private boolean mouseDown;
    private List<CdpTarget> tabs = List.of();
    /** 마지막 탭 확인에서 에이전트가 쥔 탭이다. 입력 차단은 이 값이 아니라 입력마다 {@link BrowserAgentTabs} 를 본다. */
    private Set<String> agent = Set.of();
    /** 마지막으로 보낸 {@code screen} 사건이다. 같으면 다시 보내지 않는다. */
    private Map<String, Object> shownScreen;
    // 프레임 없이 연이어 다시 이은 횟수, 마지막 resize 인자, 마지막 프레임의 화면 크기(CSS 픽셀)다
    private int reconnects;
    private volatile Map<String, Object> metrics;
    private volatile Viewport viewport;
    /** 화면에 확인 창을 보이고 있는가. 탭을 옮길 때 거둘지 정한다. */
    private volatile boolean dialogShown;
    private ScheduledFuture<?> resizeTask;


    boolean closed() {
        return closed.get();
    }


    /** 지금 탭(없으면 새 빈 탭)에 붙어 screencast 를 시작한다. 주인이 입력을 막거나 Control Plane 이 첫 탭을 쥐었으면 시작 주소로 가지 않는다. 실패는 런타임 예외다. */
    void start(String url, Duration timeout, Duration tabInterval, Duration heartbeat) {
        var screen = currentScreen.snapshot(browserId, cdp);
        List<CdpTarget> pages = screen.pages();
        String first = screen.current().id();
        Set<String> held = agentTabs.agentTabs(browserId, cdp, pages);
        synchronized (lock) {
            tabs = pages;
            agent = held;
        }
        attach(first, hold.blocksInput() || held.contains(first) ? null : url);
        sink.onClose(() -> close(null));
        sendTabs();
        sendScreen(screen);
        if (!hold.send(sink)) {
            close(null);
        }
        long interval = tabInterval.toMillis();
        schedule(scheduler.schedule(() -> close(TIMEOUT), timeout.toMillis(), TimeUnit.MILLISECONDS));
        schedule(scheduler.scheduleWithFixedDelay(this::pollTabs, interval, interval, TimeUnit.MILLISECONDS));
        schedule(scheduler.scheduleWithFixedDelay(
            this::heartbeat, heartbeat.toMillis(), heartbeat.toMillis(), TimeUnit.MILLISECONDS));
    }


    /** 입력 하나를 CDP 명령으로 보내고 결과는 기다리지 않는다. 화면이 이미 닫혔으면 {@code BROWSER_SCREEN_CLOSED} 다. */
    void input(BrowserScreenInput input) {
        if (closed.get()) {
            throw new ApiException(ErrorCode.BROWSER_SCREEN_CLOSED, "browser screen is closed");
        }
        CdpConnection current;
        String target;
        synchronized (lock) {
            current = connection;
            target = targetId;
        }
        if (input.kind() == BrowserScreenInput.Kind.TAB || current == null) {
            return;
        }
        // 비서나 승인한 실행이 쓰는 동안과 Control Plane 이 로그인 칸을 채우는 탭은 보기 전용이다. 탭 옮기기와 화면 크기만 받는다
        boolean viewOnly = input.kind() != BrowserScreenInput.Kind.RESIZE;
        if (viewOnly && (hold.blocksInput() || agentTabs.held(browserId, target))) {
            return;
        }
        if (viewOnly) {
            hold.humanInput();
        }
        switch (input.kind()) {
            case MOUSE -> mouse(current, input);
            case WHEEL -> wheel(current, input);
            // 사용자가 스크립트를 정하지 못한다. 페이지 처음과 끝에 쓰는 고정 식만 실행한다.
            case SCROLL -> command(current, "Runtime.evaluate", BrowserScreenInputParams.scroll(input.action()));
            // 특수 키를 누르고 뗀다. 글자를 만드는 Enter 와 Space 는 text 를 싣는다
            case KEY -> BrowserScreenInputParams.key(input.key()).forEach(params -> command(current, "Input.dispatchKeyEvent", params));
            case TEXT -> command(current, "Input.insertText", Map.of("text", input.text()));
            case NAVIGATE -> command(current, "Page.navigate", Map.of("url", input.url()));
            case BACK -> BrowserScreenInputParams.back(current, ex -> logFailure("Page.navigateToHistoryEntry", ex));
            case RELOAD -> command(current, "Page.reload", Map.of());
            case RESIZE -> resize(input);
            // 사람이 고른 답을 그 탭의 확인 창에 넘긴다. 창이 없으면 CDP 가 실패로 답하고 그 실패는 이름만 남긴다.
            case DIALOG ->
                command(current, "Page.handleJavaScriptDialog", Map.of("accept", "accept".equals(input.action())));
        }
    }


    /** 한 번만 닫는다. 예약한 일, 연결, 받는 쪽, 사용 핸들을 닫고 등록부에서 뺀다. 받는 쪽이 먼저 끊겼으면 {@code reason} 을 비운다. */
    void close(String reason) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        CdpConnection current;
        synchronized (lock) {
            tasks.forEach(task -> task.cancel(false));
            tasks.clear();
            if (resizeTask != null) {
                resizeTask.cancel(false);
            }
            current = connection;
            connection = null;
            generation++;
        }
        if (reason != null) {
            sink.trySend("closed", Map.of("reason", reason));
        }
        sink.complete();
        if (current != null) {
            current.close();
        }
        usage.close();
        ended.accept(this);
    }


    /** 150ms 안에 겹친 크기 변경은 마지막 것만 현재 탭에 적용한다. */
    private void resize(BrowserScreenInput input) {
        synchronized (lock) {
            if (closed.get()) {
                return;
            }
            metrics = Map.of("width", input.width(), "height", input.height(), "deviceScaleFactor", 1, "mobile", false);
            if (resizeTask != null) {
                resizeTask.cancel(false);
            }
            resizeTask = scheduler.schedule(
                () -> {
                    synchronized (lock) {
                        if (!closed.get() && connection != null && !agentTabs.held(browserId, targetId)) {
                            command(connection, "Emulation.setDeviceMetricsOverride", metrics);
                        }
                        resizeTask = null;
                    }
                },
                150,
                TimeUnit.MILLISECONDS);
        }
    }


    /** 그 탭에 붙는다. 앞의 연결은 닫는다. 세대가 바뀐 뒤의 사건과 명령 실패는 버린다. */
    private void attach(String id, String url) {
        long attached;
        CdpConnection previous;
        synchronized (lock) {
            if (resizeTask != null) {
                resizeTask.cancel(false);
            }
            resizeTask = null;
            attached = ++generation;
            previous = connection;
            connection = null;
            targetId = id;
            mouseDown = false;
            viewport = null;
        }
        if (previous != null) {
            previous.close();
        }
        // 앞 탭의 확인 창은 그 탭에 남는다. 화면에서는 거두고, 새 탭에 창이 있으면 Page.enable 뒤 다시 온다.
        if (dialogShown) {
            dialogShown = false;
            sink.trySend("dialog", BrowserScreenDialog.CLOSED);
        }
        CdpConnection opened = connector.connect(cdp, id, event -> onEvent(attached, event), () -> onConnectionLost(attached));
        synchronized (lock) {
            if (closed.get() || attached != generation) {
                opened.close();
                return;
            }
            connection = opened;
        }
        try {
            opened.send("Page.enable", Map.of());
            // 사람 화면의 폭이 에이전트가 읽는 페이지 배치를 바꾸지 않게 쥔 탭에는 보내지 않는다. metrics 는 한 번 정해지면 비지 않는다
            if (metrics != null && !agentTabs.held(browserId, id)) {
                command(opened, "Emulation.setDeviceMetricsOverride", metrics);
            }
            if (url != null) {
                opened.send("Page.navigate", Map.of("url", url));
            }
            opened.send("Page.startScreencast", SCREENCAST).join();
        } catch (RuntimeException ex) {
            synchronized (lock) {
                if (attached == generation) {
                    throw ex;
                }
            }
        }
    }


    private void onEvent(long attached, CdpEvent event) {
        // 확인 창은 사람이 고를 때까지 탭을 막는다(#702). 모양은 BrowserScreenDialog 가 갖는다.
        boolean dialog = BrowserScreenDialog.handles(event);
        if (!dialog && !"Page.screencastFrame".equals(event.method())) {
            return;
        }
        CdpConnection current;
        synchronized (lock) {
            if (attached != generation) {
                return;
            }
            current = connection;
            reconnects = dialog ? reconnects : 0;
        }
        if (dialog) {
            dialogShown = BrowserScreenDialog.opening(event);
            if (!sink.send("dialog", BrowserScreenDialog.view(event))) {
                close(null);
            }
            return;
        }
        JsonNode params = event.params();
        JsonNode metadata = params.path("metadata");
        int width = (int)Math.round(metadata.path("deviceWidth").asDouble());
        int height = (int)Math.round(metadata.path("deviceHeight").asDouble());
        if (width > 0 && height > 0) {
            viewport = new Viewport(width, height);
        }
        if (!sink.send("frame", Map.of("data", params.path("data").asString(""), "width", width, "height", height))) {
            close(null);
            return;
        }
        if (current != null) {
            command(
                current,
                "Page.screencastFrameAck",
                Map.of("sessionId", params.path("sessionId").asInt()));
        }
    }


    /** 붙은 탭의 연결이 끊겼다. 남은 탭으로 옮기고, 탭이 없거나 재연결 상한을 넘으면 화면을 닫는다. */
    private void onConnectionLost(long attached) {
        boolean exhausted;
        synchronized (lock) {
            if (attached != generation || closed.get()) {
                return;
            }
            exhausted = ++reconnects > MAX_RECONNECTS;
        }
        if (exhausted) {
            log.debug("browser screen reconnect limit reached id={}", browserId);
            close(STOPPED);
            return;
        }
        try {
            scheduler.execute(() -> guard("tab recovery", () -> {
                var screen = currentScreen.snapshot(browserId, cdp);
                synchronized (lock) {
                    tabs = screen.pages();
                }
                attach(screen.current().id(), null);
                sendTabs();
                sendScreen(screen);
            }));
        } catch (RejectedExecutionException ex) {
            close(STOPPED);
        }
    }


    /** 탭 목록과 주인을 본다. 바뀌면 알리고, 따라갈 새 탭이나 붙은 탭이 사라졌으면 옮기고, 붙은 탭을 쥐면 FHD 로 바꾸고 놓으면 사람 화면 크기를 다시 보낸다. */
    void pollTabs() {
        guard("tab check", () -> {
            var screen = currentScreen.snapshot(browserId, cdp);
            List<CdpTarget> pages = screen.pages();
            Set<String> held = agentTabs.agentTabs(browserId, cdp, pages);
            List<CdpTarget> before;
            Set<String> heldBefore;
            String current;
            CdpConnection attached;
            synchronized (lock) {
                before = tabs;
                heldBefore = agent;
                current = targetId;
                attached = connection;
                tabs = pages;
                agent = held;
            }
            String next = screen.current().id().equals(current) ? null : screen.current().id();
            if (next != null) {
                moveTo(next);
            } else if (attached != null && metrics != null && heldBefore.contains(current) && !held.contains(current)) {
                command(attached, "Emulation.setDeviceMetricsOverride", metrics);
            } else if (attached != null && metrics != null && !heldBefore.contains(current) && held.contains(current)) {
                command(attached, "Emulation.setDeviceMetricsOverride", AGENT_METRICS);
            }
            if (!hold.send(sink)) {
                close(null);
            }
            if (next != null || !pages.equals(before) || !held.equals(heldBefore) || hold.ownerMoved()) {
                sendTabs();
            }
            sendScreen(screen);
        });
    }


    /** 받는 쪽이 끊겼으면 {@code closed} 없이 닫는다. */
    private void heartbeat() {
        if (!closed.get() && !sink.ping()) {
            close(null);
        }
    }


    private void moveTo(String id) {
        try {
            targets.activate(cdp, id);
        } catch (RuntimeException ex) {
            // 앞으로 가져오지 못해도 screencast 는 그 탭에서 돈다
            log.debug("browser screen tab activate failed id={}", browserId);
        }
        attach(id, null);
    }


    /** 옛 웹을 위해 탭 목록을 알린다. 새 웹은 {@code screen} 사건을 쓴다. 받는 쪽이 끊겼으면 화면을 닫는다. */
    private void sendTabs() {
        List<Map<String, Object>> views;
        synchronized (lock) {
            views = hold.tabViews(tabs, targetId);
        }
        if (!sink.send("tabs", views)) {
            close(null);
        }
    }


    /** 지금 화면의 제목, 주소, 딸린 창 여부를 알린다. 앞서 보낸 것과 같으면 보내지 않는다. 받는 쪽이 끊겼으면 화면을 닫는다. */
    private void sendScreen(BrowserWindowSnapshot screen) {
        Map<String, Object> view = Map.of("title", Objects.requireNonNullElse(screen.current().title(), ""), "url",
            Objects.requireNonNullElse(screen.current().url(), ""), "attached", screen.attached());
        synchronized (lock) {
            if (view.equals(shownScreen)) {
                return;
            }
            shownScreen = view;
        }
        if (!sink.send("screen", view)) {
            close(null);
        }
    }


    /** 닫히지 않았으면 탭을 다루는 일을 돌린다. 실패하면 오류 종류만 남기고 {@code stopped} 로 닫는다. */
    private void guard(String step, Runnable work) {
        if (closed.get()) {
            return;
        }
        try {
            work.run();
        } catch (RuntimeException ex) {
            String error = ex.getClass().getSimpleName();
            log.debug("browser screen {} failed id={} error={}", step, browserId, error);
            close(STOPPED);
        }
    }


    private void mouse(CdpConnection current, BrowserScreenInput input) {
        Map<String, Object> params = point(input);
        if (params == null) {
            return;
        }
        boolean pressed;
        synchronized (lock) {
            mouseDown = "down".equals(input.action()) || (mouseDown && !"up".equals(input.action()));
            pressed = mouseDown;
        }
        command(current, "Input.dispatchMouseEvent", BrowserScreenInputParams.mouse(params, input.action(), pressed));
    }


    private void wheel(CdpConnection current, BrowserScreenInput input) {
        Map<String, Object> params = point(input);
        if (params != null) {
            params.putAll(Map.of("type", "mouseWheel", "deltaX", 0, "deltaY", input.deltaY()));
            command(current, "Input.dispatchMouseEvent", params);
        }
    }


    /** 비율 좌표를 마지막 프레임의 CSS 픽셀로 바꾼 인자다. 프레임이 아직 없으면 {@code null} 이다. */
    private Map<String, Object> point(BrowserScreenInput input) {
        Viewport size = viewport;
        return size == null ? null : BrowserScreenInputParams.point(input, size.width(), size.height());
    }


    /** 결과를 기다리지 않고 보낸다. 실패는 명령 이름만 남긴다. */
    private void command(CdpConnection current, String method, Map<String, Object> params) {
        current.send(method, params).exceptionally(ex -> logFailure(method, ex));
    }


    private JsonNode logFailure(String method, Throwable ex) {
        log.debug("browser screen command failed id={} method={} kind={}", browserId, method, BrowserScreenInputParams.failureKind(ex));
        return null;
    }


    private void schedule(ScheduledFuture<?> task) {
        synchronized (lock) {
            if (closed.get()) {
                task.cancel(false);
                return;
            }
            tasks.add(task);
        }
    }


    /** 마지막 프레임의 화면 크기다. */
    private record Viewport(int width, int height) {
    }
}
