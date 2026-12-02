package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 로그인 카드의 값을 사이트 로그인 칸에 넣는 운전기다(docs/features/browser/in-chat-login/design.md 의 「PR1 로그인 탭과 잠금」, 「PR1 카드 API」).
 *
 * <p>값은 멈춘 탭이 아니라 로그인 잠금 아래 Control Plane 이 새로 연 로그인 탭에만 넣는다(설계 DECISION5). 넣기 직전에 판정 식을 다시 돌려
 * {@code https} 최상위이고 로그인 호스트 그대로이며 로그인을 막는 사이트가 아닌지 본다(스펙 REQ8). 값은 바이트로 받고 CDP 글자 넣기의 인자를
 * 만들 때만 글로 바꾼다. 예외 메시지와 로그에 값, 주소, 화면 글을 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserLoginDriver {

    private static final String WORLD = "fos-login-form";
    /** 제출 감지를 거는 격리 공간의 이름이다. 바인딩은 이 이름의 공간에만 열린다. */
    private static final String WATCH_WORLD = "fos-login-watch";

    private final BrowserTabControl tabs;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserHumanHold humans;
    private final BrowserLoginHold loginHold;
    private final BrowserSiteBlocks sites;
    private final BrowserUsage usage;
    private final BrowserAgentTabs agentTabs;
    /** 기다리는 시간이다. 테스트가 줄인다. */
    private volatile Timing timing = Timing.DEFAULT;


    /** 판정 간격, 바뀐 화면이 이어져야 하는 시간({@code SETTLED} 은 따로), 제출 뒤나 탭을 연 뒤 기다리는 상한이다. */
    private record Timing(Duration poll, Duration stable, Duration settled, Duration limit) {
        static final Timing DEFAULT = new Timing(Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(15));
    }


    /** 기다리는 시간을 바꾼다. 테스트가 쓴다. */
    void timing(Duration poll, Duration stable, Duration settled, Duration limit) {
        this.timing = new Timing(poll, stable, settled, limit);
    }


    /** 그 탭을 판정 식으로 읽기만 한다. 읽지 못하면 빈 값이고, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD} 다. */
    public Optional<LoginForm> inspect(Long userId, String tab) {
        requireNotHeld(userId);
        return onTab(userId, tab, BrowserLoginDriver::read);
    }


    /**
     * 로그인 잠금을 잡고 멈춘 탭의 지금 주소로 새 로그인 탭을 연다. 캐시와 서비스 워커를 거치지 않는다. 멈춘 탭이 {@code https} 공개 주소가 아니거나
     * 로그인을 막는 사이트면 빈 값이고, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD} 다.
     */
    public Optional<LoginTab> open(Long userId, String stuckTab) {
        requireNotHeld(userId);
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return Optional.empty();
        }
        RunningBrowser browser = running.get();
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            Optional<String> url = targets.list(browser.cdp()).stream().filter(page -> page.id().equals(stuckTab)).map(CdpTarget::url).findFirst()
                .filter(each -> https(each) && !sites.loginForUser(userId).test(each));
            if (url.isEmpty()) {
                return Optional.empty();
            }
            BrowserUsageHandle hold = loginHold.hold(userId, browser.browser().id());
            String created = null;
            BrowserUsageHandle guard = null;
            try {
                created = targets.create(browser.cdp(), "about:blank").id();
                guard = loginHold.guard(userId, created);
                LoginForm form = load(browser, created, url.get());
                return Optional.of(new LoginTab(created, form.host(), releasing(hold, guard)));
            } catch (RuntimeException ex) {
                log.warn("login tab open failed kind={}", ex.getClass().getSimpleName());
                closeQuietly(browser, created);
                releasing(hold, guard).close();
                return Optional.empty();
            }
        }
    }


    /**
     * 로그인 탭의 칸에 값을 넣고 제출한 뒤 단계가 바뀔 때까지 기다린다. 판정한 단계의 카드 칸과 받은 칸이 다르거나, 넣기 직전의 탭이 로그인 호스트의
     * {@code https} 최상위가 아니거나, 로그인을 막는 사이트면 넣지 않고 지금 판정을 돌려준다. 제출한 문서가 남아 있으면 넣은 칸을 비운다. 넣고
     * 결과를 기다리는 동안은 로그인 탭을 에이전트가 쥔 탭으로 두어 원격 화면의 사람 입력을 버린다. 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD} 다.
     */
    public Judged fill(Long userId, LoginTab tab, LoginForm.Progress before, LoginValues values) {
        requireNotHeld(userId);
        BrowserUsageHandle held = tabs.running(userId).map(browser -> agentTabs.hold(browser.browser().id(), tab.tab())).orElse(() -> {
        });
        try (held) {
            return fillHeld(userId, tab, before, values);
        }
    }


    private Judged fillHeld(Long userId, LoginTab tab, LoginForm.Progress before, LoginValues values) {
        return onTab(userId, tab.tab(), connection -> {
            long context = isolatedContext(connection);
            LoginForm form = LoginFormScript.parse(evaluate(connection, context, LoginFormScript.EXPRESSION));
            LoginForm.Progress progress = progress(userId, tab.loginHost(), before.submitted(), before.submittedOrigin(), before.filled());
            LoginStep step = form.step(progress);
            List<String> fields = form.cardFields(step);
            if (fields.isEmpty() || !Set.copyOf(fields).equals(values.fields()) || !form.https()
                || !form.host().equals(tab.loginHost()) || sites.loginForUser(userId).test(form.url()) || form.count("password") > 1) {
                return new Judged(step, form, progress);
            }
            try {
                for (String field : fields) {
                    int n = form.first(field).orElseThrow().n();
                    if (!ok(evaluate(connection, context, LoginFormScript.focus(n, field)))) {
                        clear(connection, Set.copyOf(fields));
                        return new Judged(LoginStep.UNKNOWN, form, progress);
                    }
                    byte[] value = values.get(field).orElseThrow();
                    connection.send("Input.insertText", Map.of("text", new String(value, StandardCharsets.UTF_8))).join();
                }
                submit(connection, context, form.first(fields.get(fields.size() - 1)).orElseThrow().n());
            } catch (RuntimeException ex) {
                // 넣는 도중 실패하면 이미 넣은 칸을 비운다
                clear(connection, Set.copyOf(fields));
                throw ex;
            }
            LoginStep submitted = step == LoginStep.WRONG ? LoginStep.CREDENTIALS : step;
            LoginForm.Progress after = progress(userId, tab.loginHost(), Optional.of(submitted), form.timeOrigin(), new LinkedHashSet<>(fields));
            Judged judged = await(connection, after, form.timeOrigin());
            if (judged.step() != LoginStep.DONE && judged.form() != null && judged.form().timeOrigin() == form.timeOrigin()) {
                clear(connection, after.filled());
            }
            return new Judged(judged.step(), judged.form(), judged.progress(), true);
        }).orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, before));
    }


    /** 판정만 한 번 한다. 진행이 있으면 그 진행으로 단계를 정한다. 읽지 못하면 {@link LoginStep#UNKNOWN} 이다. */
    public Judged judge(Long userId, LoginTab tab, LoginForm.Progress progress) {
        Optional<LoginForm> form = inspect(userId, tab.tab());
        return form.map(read -> new Judged(read.step(progress), read, progress)).orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, progress));
    }


    /** 그 사용자의 판정에 쓸 진행이다. 로그인 호스트가 로그인을 막는 사이트인지 함께 정한다. */
    public LoginForm.Progress progress(Long userId, String loginHost, Optional<LoginStep> submitted, double origin, Set<String> filled) {
        return new LoginForm.Progress(loginHost, submitted, origin, Set.copyOf(filled), sites.loginForUser(userId).test("https://" + loginHost + "/"));
    }


    /**
     * 로그인 탭의 넣은 칸을 비우고 닫은 뒤 탭이 없어진 것을 확인했는지 돌려준다(꺼진 브라우저는 참). 던지지 않는다. 잠금은 부르는 쪽이
     * {@link LoginTab#release()} 로 놓는다.
     */
    public boolean close(Long userId, String tab, Set<String> clear) {
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return true;
        }
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            if (!clear.isEmpty()) {
                try (CdpConnection connection = connector.connect(running.get().cdp(), tab, event -> {
                }, () -> {
                })) {
                    clear(connection, clear);
                } catch (RuntimeException ex) {
                    log.debug("login tab clear failed kind={}", ex.getClass().getSimpleName());
                }
            }
            closeQuietly(running.get(), tab);
            try {
                return targets.list(running.get().cdp()).stream().noneMatch(page -> page.id().equals(tab));
            } catch (RuntimeException ex) {
                log.warn("login tab close check failed kind={}", ex.getClass().getSimpleName());
                return false;
            }
        }
    }


    /**
     * 사람이 원격 화면으로 로그인할 로그인 탭에 제출 감지를 건다(설계 「PR2 저장」 의 원격 화면 예외). 새 문서마다 격리된 공간에 감지 식을 두고
     * 같은 이름의 공간에만 바인딩을 열어, 화면을 옮겨도 다시 걸리고 페이지 스크립트는 부르지 못한다. 받은 값은 바이트로 {@code onSubmit} 에 넘기고
     * 넘긴 뒤 지운다. 돌려준 것을 부르면 감지를 멈춘다. 걸지 못하면 아무것도 하지 않는 것을 돌려준다. 던지지 않는다.
     */
    public Runnable watch(Long userId, LoginTab tab, Consumer<LoginValues> onSubmit) {
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return () -> {
            };
        }
        CdpConnection connection = null;
        try {
            connection = connector.connect(running.get().cdp(), tab.tab(), event -> submitted(event, onSubmit), () -> {
            });
            // Page 를 켜야 새 문서마다 격리 공간에 감지 식이 걸린다(실제 Chromium 에서 확인)
            connection.send("Runtime.enable", Map.of()).join();
            connection.send("Page.enable", Map.of()).join();
            connection.send("Runtime.addBinding", Map.of("name", LoginFormScript.BINDING, "executionContextName", WATCH_WORLD)).join();
            connection.send("Page.addScriptToEvaluateOnNewDocument", Map.of("source", LoginFormScript.WATCH, "worldName", WATCH_WORLD)).join();
            // 지금 문서에도 건다
            String frame = connection.send("Page.getFrameTree", Map.of()).join().path("frameTree").path("frame").path("id").asString("");
            long context = connection.send("Page.createIsolatedWorld", Map.of("frameId", frame, "worldName", WATCH_WORLD)).join()
                .path("executionContextId").asLong(0);
            evaluate(connection, context, LoginFormScript.WATCH);
            return connection::close;
        } catch (RuntimeException ex) {
            log.warn("login submit watch failed kind={}", ex.getClass().getSimpleName());
            if (connection != null) {
                connection.close();
            }
            return () -> {
            };
        }
    }


    /** 감지 식이 보낸 값을 바이트로 읽어 넘긴다. 그 밖의 사건은 버린다. 값은 로그에 남기지 않는다. */
    private static void submitted(CdpEvent event, Consumer<LoginValues> onSubmit) {
        if (!"Runtime.bindingCalled".equals(event.method()) || !LoginFormScript.BINDING.equals(event.params().path("name").asString(""))) {
            return;
        }
        byte[] payload = event.params().path("payload").asString("").getBytes(StandardCharsets.UTF_8);
        try {
            onSubmit.accept(LoginValues.read(payload));
        } catch (RuntimeException ex) {
            log.debug("login submit payload ignored kind={}", ex.getClass().getSimpleName());
        } finally {
            Arrays.fill(payload, (byte)0);
        }
    }


    /**
     * Control Plane 이 다시 뜬 뒤 지킬 진행 기록 없이 남은 로그인 탭을 닫는다(설계 「실패와 일관성」). 판정 식으로 우리가 칸에 넣은 표시가 남은 탭만
     * 닫고, 지금 로그인 잠금이 지키는 탭은 건너뛴다. 던지지 않는다.
     *
     * @return 닫은 탭 수
     */
    public int closeLeftLoginTabs(Long userId) {
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return 0;
        }
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            Set<String> guarded = loginHold.guarded(userId);
            int closed = 0;
            for (CdpTarget page : targets.list(running.get().cdp())) {
                if (!guarded.contains(page.id()) && marked(running.get(), page.id())) {
                    closeQuietly(running.get(), page.id());
                    closed++;
                }
            }
            return closed;
        } catch (RuntimeException ex) {
            log.warn("left login tab sweep failed kind={}", ex.getClass().getSimpleName());
            return 0;
        }
    }


    private boolean marked(RunningBrowser browser, String tab) {
        try (CdpConnection connection = connector.connect(browser.cdp(), tab, event -> {
        }, () -> {
        })) {
            return LoginFormScript.marked(evaluate(connection, isolatedContext(connection), LoginFormScript.EXPRESSION));
        } catch (RuntimeException ex) {
            log.debug("left login tab check failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 빈 탭에서 캐시와 서비스 워커를 끄고 그 주소로 옮긴 뒤, 판정이 1초 그대로일 때까지 기다린다. */
    private LoginForm load(RunningBrowser browser, String tab, String url) {
        try (CdpConnection connection = connector.connect(browser.cdp(), tab, event -> {
        }, () -> {
        })) {
            connection.send("Network.setCacheDisabled", Map.of("cacheDisabled", true)).join();
            connection.send("Network.setBypassServiceWorker", Map.of("bypass", true)).join();
            connection.send("Page.navigate", Map.of("url", url)).join();
            Judged judged = await(connection, LoginForm.Progress.FRESH, Double.NaN);
            if (judged.form() == null || !https(judged.form().url())) {
                throw new IllegalStateException("login tab did not load");
            }
            return judged.form();
        }
    }


    /**
     * 판정이 바뀌어 그대로 이어질 때까지 기다린다. 제출한 문서({@code origin})에서 제출한 단계가 그대로면 사이트가 처리하는 중으로 보고 더 기다린다.
     * 상한을 넘으면 {@link LoginStep#UNKNOWN} 이다.
     */
    private Judged await(CdpConnection connection, LoginForm.Progress progress, double origin) {
        Timing time = timing;
        long deadline = System.nanoTime() + time.limit().toNanos();
        Judged last = null;
        // 마지막으로 읽은 화면이다. 상한을 넘으면 이 화면으로 같은 문서인지 보고 넣은 칸을 비운다
        LoginForm seen = null;
        long since = 0;
        while (System.nanoTime() < deadline) {
            sleep(time.poll());
            LoginForm form;
            try {
                form = read(connection);
            } catch (IllegalStateException | CompletionException ex) {
                // 문서가 바뀌는 중이면 격리 공간이 사라진다. 다음 차례에 다시 읽는다
                last = null;
                continue;
            }
            seen = form;
            LoginStep step = form.step(progress);
            boolean waiting = form.timeOrigin() == origin && progress.submitted().filter(submitted -> submitted == step).isPresent();
            if (waiting || form.url().isEmpty() || form.url().startsWith("about:")) {
                last = null;
                continue;
            }
            if (last == null || last.step() != step || last.form().timeOrigin() != form.timeOrigin() || !last.form().host().equals(form.host())) {
                last = new Judged(step, form, progress);
                since = System.nanoTime();
                continue;
            }
            Duration needed = step == LoginStep.SETTLED ? time.settled() : time.stable();
            if (System.nanoTime() - since >= needed.toNanos()) {
                return new Judged(step, form, progress);
            }
        }
        return new Judged(LoginStep.UNKNOWN, seen, progress);
    }


    /** 그 칸 양식의 제출 단추 가운데를 누르고, 단추가 없으면 Enter 를 보낸다. */
    private static void submit(CdpConnection connection, long context, int n) {
        JsonNode answer = LoginFormScript.value(evaluate(connection, context, LoginFormScript.submit(n)));
        if (!answer.path("ok").asBoolean(false)) {
            throw new IllegalStateException("login submit target missing");
        }
        if (answer.path("enter").asBoolean(false)) {
            for (String type : List.of("keyDown", "keyUp")) {
                connection.send("Input.dispatchKeyEvent", Map.of("type", type, "key", "Enter", "code", "Enter", "windowsVirtualKeyCode", 13,
                    "nativeVirtualKeyCode", 13, "text", "\r")).join();
            }
            return;
        }
        double x = answer.path("x").asDouble();
        double y = answer.path("y").asDouble();
        for (String type : List.of("mousePressed", "mouseReleased")) {
            connection.send("Input.dispatchMouseEvent", Map.of("type", type, "x", x, "y", y, "button", "left", "clickCount", 1)).join();
        }
    }


    private static void clear(CdpConnection connection, Set<String> kinds) {
        try {
            evaluate(connection, isolatedContext(connection), LoginFormScript.clear(kinds));
        } catch (IllegalStateException | CompletionException ex) {
            log.debug("login form clear failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private static LoginForm read(CdpConnection connection) {
        return LoginFormScript.parse(evaluate(connection, isolatedContext(connection), LoginFormScript.EXPRESSION));
    }


    /** 그 탭에 붙어 일을 한다. 브라우저가 꺼졌거나 탭이 없으면 빈 값이다. */
    private <T> Optional<T> onTab(Long userId, String tab, Function<CdpConnection, T> work) {
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return Optional.empty();
        }
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            if (targets.list(running.get().cdp()).stream().noneMatch(page -> page.id().equals(tab))) {
                return Optional.empty();
            }
            try (CdpConnection connection = connector.connect(running.get().cdp(), tab, event -> {
            }, () -> {
            })) {
                return Optional.ofNullable(work.apply(connection));
            } catch (CompletionException | IllegalStateException ex) {
                log.warn("login tab work failed kind={}", ex.getClass().getSimpleName());
                return Optional.empty();
            }
        }
    }


    private static long isolatedContext(CdpConnection connection) {
        String frame = connection.send("Page.getFrameTree", Map.of()).join().path("frameTree").path("frame").path("id").asString("");
        long context = connection.send("Page.createIsolatedWorld", Map.of("frameId", frame, "worldName", WORLD)).join().path("executionContextId").asLong(0);
        if (frame.isEmpty() || context == 0) {
            throw new IllegalStateException("login form context missing");
        }
        return context;
    }


    private static JsonNode evaluate(CdpConnection connection, long context, String expression) {
        return connection.send("Runtime.evaluate", Map.of("expression", expression, "returnByValue", true, "contextId", context)).join();
    }


    private static boolean ok(JsonNode result) {
        return LoginFormScript.value(result).path("ok").asBoolean(false);
    }


    private static boolean https(String url) {
        try {
            BrowserTabControl.requireWebAddress(url);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        return url.regionMatches(true, 0, "https://", 0, 8);
    }


    private void closeQuietly(RunningBrowser browser, String tab) {
        if (tab == null) {
            return;
        }
        try {
            targets.close(browser.cdp(), tab);
        } catch (RuntimeException ex) {
            log.warn("login tab close failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private static BrowserUsageHandle releasing(BrowserUsageHandle hold, BrowserUsageHandle guard) {
        return () -> {
            if (guard != null) {
                guard.close();
            }
            hold.close();
        };
    }


    private void requireNotHeld(Long userId) {
        if (humans.held(userId)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
    }


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("login wait interrupted", ex);
        }
    }
}
