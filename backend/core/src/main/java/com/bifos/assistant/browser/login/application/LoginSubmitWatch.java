package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.shared.error.FailureCause;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 원격 화면으로 사람이 로그인하는 로그인 탭의 제출 감지다(docs/features/browser/in-chat-login/design.md 의 「PR2 저장」 의 원격 화면 예외). 값은 바이트로만
 * 넘기고 로그와 예외 메시지에 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginSubmitWatch {

    /** 제출 감지를 거는 격리 공간의 이름이다. 바인딩은 이 이름의 공간에만 열린다. */
    private static final String WATCH_WORLD = "fos-login-watch";
    /** 받은 확인 창 글의 상한이다. 원격 화면의 창 글과 같다. */
    static final int MAX_DIALOG = 500;
    /** 제출 감지 값에서 유지 선택의 켜짐 줄 머리다. 뒤에 {@code 1} 이나 {@code 0} 이 온다. */
    private static final String KEEP_LINE = "keep:";

    private final BrowserTabControl tabs;
    private final CdpConnector connector;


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
            Predicate<String> blocked = BrowserTabControl::nonPublicAddress;
            connection = connector.connect(running.get().cdp(), tab.tab(), event -> submitted(event, tab.loginHost(), blocked, onSubmit), () -> {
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
            connection.send("Runtime.evaluate", Map.of("expression", LoginFormScript.WATCH, "returnByValue", true, "contextId", context)).join();
            return connection::close;
        } catch (RuntimeException ex) {
            log.warn("login submit watch failed cause={}", FailureCause.trace(ex));
            if (connection != null) {
                connection.close();
            }
            return () -> {
            };
        }
    }


    /**
     * 누르기 동안 로그인 탭의 브라우저 확인 창을 받는다(설계 「오류 창의 글을 모은다」 2, DECISION86). {@code alert} 은 그 글(500자)을 진행 기록에 두고
     * 확인으로 닫는다. 답이 하나뿐이라 사람의 선택을 대신하지 않는다. {@code confirm}, {@code prompt}, {@code beforeunload} 는 닫지 않고 떠 있다고만
     * 적는다. {@code onOpen} 은 닫지 않은 창이 뜨거나 닫힐 때 그 여부를 받는다. 돌려준 것을 부르면 받기를 멈춘다. 걸지 못하면 아무것도 하지 않는 것을
     * 돌려준다. 던지지 않는다. 창 글은 로그에 남기지 않는다.
     */
    Runnable dialogs(Long userId, LoginTab tab, LoginEntry entry, Consumer<Boolean> onOpen) {
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return () -> {
            };
        }
        AtomicReference<CdpConnection> held = new AtomicReference<>();
        CdpConnection connection = null;
        try {
            connection = connector.connect(running.get().cdp(), tab.tab(), event -> dialog(event, entry, held.get(), onOpen), () -> {
            });
            held.set(connection);
            connection.send("Page.enable", Map.of()).join();
            CdpConnection opened = connection;
            return () -> {
                onOpen.accept(false);
                opened.close();
            };
        } catch (RuntimeException ex) {
            log.warn("login dialog watch failed cause={}", FailureCause.trace(ex));
            if (connection != null) {
                connection.close();
            }
            return () -> {
            };
        }
    }


    /** 확인 창 사건 하나를 진행 기록에 적는다. 서버가 유지 선택을 누르는 중이면 적지도 닫지도 않는다. 사건 스레드에서 돌므로 CDP 응답을 기다리지 않는다. */
    static void dialog(CdpEvent event, LoginEntry entry, CdpConnection connection, Consumer<Boolean> onOpen) {
        if (entry.keeping) {
            // 서버가 유지 선택을 누르는 중에 뜬 창은 그 누르기가 받아 닫는다(login-keep 설계 「유지 누르기의 확인 창」)
            return;
        }
        if ("Page.javascriptDialogClosed".equals(event.method())) {
            entry.dialogOpen = false;
            onOpen.accept(false);
            return;
        }
        if (!"Page.javascriptDialogOpening".equals(event.method())) {
            return;
        }
        String type = event.params().path("type").asString("");
        if (!"alert".equals(type)) {
            entry.dialogOpen = true;
            onOpen.accept(true);
            log.info("login tab dialog left open kind={}", type);
            return;
        }
        String message = event.params().path("message").asString("").strip();
        if (!message.isEmpty()) {
            entry.dialogPresses = entry.presses;
            entry.dialogOrigin = Double.NaN;
            entry.dialogText = message.length() > MAX_DIALOG ? message.substring(0, MAX_DIALOG) : message;
        }
        if (connection != null) {
            connection.send("Page.handleJavaScriptDialog", Map.of("accept", true));
        }
        log.info("login tab alert accepted");
    }


    /**
     * 감지 식이 보낸 값을 바이트로 읽어 넘긴다. 첫 줄은 제출한 문서의 주소다. 로그인 호스트의 {@code https} 최상위에서 제출했고 공개 웹 주소일
     * 때만 넘긴다. 외부 로그인으로 옮겨 간 다른 호스트의 값은 이 사이트의 값이 아니다(설계 DECISION20). 그 밖의 사건은 버린다. 값은 로그에 남기지
     * 않는다.
     */
    private static void submitted(CdpEvent event, String loginHost, Predicate<String> blocked, Consumer<LoginValues> onSubmit) {
        if (!"Runtime.bindingCalled".equals(event.method()) || !LoginFormScript.BINDING.equals(event.params().path("name").asString(""))) {
            return;
        }
        String raw = event.params().path("payload").asString("");
        int line = raw.indexOf('\n');
        String url = line < 0 ? "" : raw.substring(0, line);
        LoginForm at = new LoginForm(url, 0, false, List.of());
        if (!at.https() || !at.host().equals(loginHost) || blocked.test(url)) {
            return;
        }
        // 서버가 켜 둔 유지 선택이 있으면 주소 다음 줄이 제출할 때의 켜짐이다(login-keep 설계의 「원격 화면」)
        String rest = raw.substring(line + 1);
        Boolean keep = null;
        if (rest.startsWith(KEEP_LINE) && rest.length() > KEEP_LINE.length() + 1 && rest.charAt(KEEP_LINE.length() + 1) == '\n') {
            keep = rest.charAt(KEEP_LINE.length()) == '1';
            rest = rest.substring(KEEP_LINE.length() + 2);
        }
        byte[] payload = rest.getBytes(StandardCharsets.UTF_8);
        try {
            onSubmit.accept(LoginValues.read(payload).withKeep(keep));
        } catch (RuntimeException ex) {
            log.debug("login submit payload ignored cause={}", FailureCause.trace(ex));
        } finally {
            Arrays.fill(payload, (byte)0);
        }
    }
}
