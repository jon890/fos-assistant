package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.LoginForm;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    private final BrowserTabControl tabs;
    private final CdpConnector connector;
    private final BrowserSiteBlocks sites;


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
            Predicate<String> blocked = sites.loginForUser(userId);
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
            log.warn("login submit watch failed kind={}", ex.getClass().getSimpleName());
            if (connection != null) {
                connection.close();
            }
            return () -> {
            };
        }
    }


    /**
     * 감지 식이 보낸 값을 바이트로 읽어 넘긴다. 첫 줄은 제출한 문서의 주소다. 로그인 호스트의 {@code https} 최상위에서 제출했고 로그인을 막는 사이트가
     * 아닐 때만 넘긴다. 외부 로그인으로 옮겨 간 다른 호스트의 값은 이 사이트의 값이 아니다(설계 DECISION20). 그 밖의 사건은 버린다. 값은 로그에 남기지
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
        byte[] payload = raw.substring(line + 1).getBytes(StandardCharsets.UTF_8);
        try {
            onSubmit.accept(LoginValues.read(payload));
        } catch (RuntimeException ex) {
            log.debug("login submit payload ignored kind={}", ex.getClass().getSimpleName());
        } finally {
            Arrays.fill(payload, (byte)0);
        }
    }
}
