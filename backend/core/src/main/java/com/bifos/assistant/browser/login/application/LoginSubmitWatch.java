package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.LoginWatchEvent;
import com.bifos.assistant.shared.error.FailureCause;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 원격 화면으로 사람이 로그인하는 로그인 창의 제출 감지와 카드 누르기 동안의 확인 창 받기다(docs/features/browser/in-chat-login/design.md 의 「PR2 저장」 의
 * 원격 화면 예외). 둘 다 브라우저 서비스의 {@code login.watch} 구독이다. 값은 바이트로만 넘기고 로그와 예외 메시지에 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginSubmitWatch {

    /** 받은 확인 창 글의 상한이다. 원격 화면의 창 글과 같다. */
    static final int MAX_DIALOG = 500;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserTabControl tabs;
    private final BrowserLoginLink service;


    /**
     * 사람이 원격 화면으로 로그인할 로그인 창에 제출 감지를 건다({@code human}). 서비스가 지금 문서와 이후 문서의 격리 공간에 감지 식을 걸고, 로그인 호스트의
     * {@code https} 최상위에서 사람이 제출한 아이디와 비밀번호, 표시한 유지 선택의 켜짐만 봉인한 사건으로 제출마다 넘긴다. 받는 쪽은 마지막 값만 남긴다. 받은
     * 값은 바이트로 {@code onSubmit} 에 넘기고 넘긴 뒤 지운다. 돌려준 것을 부르면 감지를 멈춘다. 걸지 못하면 아무것도 하지 않는 것을 돌려준다. 던지지 않는다.
     */
    public Runnable watch(BrowserKey browserKey, LoginTab tab, Consumer<LoginValues> onSubmit) {
        return subscribe(browserKey, tab, "human", tab.loginHost(), event -> submitted(event, tab.loginHost(), onSubmit), "login submit watch failed");
    }


    /**
     * 누르기 동안 로그인 창의 브라우저 확인 창을 받는다({@code card}, 설계 「오류 창의 글을 모은다」 2, DECISION86). 서비스가 {@code alert} 은 확인으로 닫고
     * 그 글(500자)을 넘기며, 이 받기가 진행 기록에 둔다. 답이 하나뿐이라 사람의 선택을 대신하지 않는다. 선택이 필요한 창은 서비스가 닫지 않고 떠 있다고만
     * 알린다. {@code onOpen} 은 닫지 않은 창이 떴는지를 받고, 받기를 멈출 때 거짓을 받는다. 걸지 못하면 아무것도 하지 않는 것을 돌려준다. 던지지 않는다.
     * 창 글은 로그에 남기지 않는다.
     */
    Runnable dialogs(BrowserKey browserKey, LoginTab tab, LoginEntry entry, Consumer<Boolean> onOpen) {
        Runnable stop = subscribe(browserKey, tab, "card", null, event -> dialog(event, entry, onOpen), "login dialog watch failed");
        return () -> {
            onOpen.accept(false);
            stop.run();
        };
    }


    private Runnable subscribe(BrowserKey browserKey, LoginTab tab, String mode, String host, Consumer<JsonNode> receive, String failure) {
        Optional<RunningBrowser> running = tabs.running(browserKey);
        if (running.isEmpty()) {
            return () -> {
            };
        }
        try {
            Target target = new Target(running.get().browser().containerId(), running.get().cdp());
            return service.watch(target, tab.tab(), mode, host, receive, () -> log.info("login watch lost mode={}", mode));
        } catch (RuntimeException ex) {
            log.warn("{} cause={}", failure, FailureCause.trace(ex));
            return () -> {
            };
        }
    }


    /** 확인 창 사건 하나를 진행 기록에 적는다. 서버가 유지 선택을 누르는 중이면 적지 않는다. 구독 스레드에서 돈다. */
    static void dialog(JsonNode event, LoginEntry entry, Consumer<Boolean> onOpen) {
        if (entry.keeping) {
            // 서버가 유지 선택을 누르는 중에 뜬 창은 사이트 거부 글이 아니다(login-keep 설계 「유지 누르기의 확인 창」)
            return;
        }
        LoginWatchEvent type = LoginWatchEvent.of(event);
        if (type == LoginWatchEvent.DIALOG_CLOSED) {
            entry.dialogOpen = false;
            onOpen.accept(false);
            return;
        }
        if (type == LoginWatchEvent.CHOICE) {
            entry.dialogOpen = true;
            onOpen.accept(true);
            log.info("login tab dialog left open kind=choice");
            return;
        }
        if (type != LoginWatchEvent.ALERT) {
            return;
        }
        String message = event.path("message").asString("").strip();
        if (!message.isEmpty()) {
            entry.dialogPresses = entry.presses;
            entry.dialogOrigin = Double.NaN;
            entry.dialogText = message.length() > MAX_DIALOG ? message.substring(0, MAX_DIALOG) : message;
        }
        log.info("login tab alert accepted");
    }


    /**
     * 서비스가 보낸 제출 값을 바이트로 읽어 넘긴다. 로그인 호스트에서 제출한 값만 넘긴다. 외부 로그인으로 옮겨 간 다른 호스트의 값은 이 사이트의 값이
     * 아니다(설계 DECISION20). 읽기 전용이라 값을 읽지 못한 비밀번호 칸이 있었다는 사건({@code unread})은 값 없이 알리기만 한다. 그 밖의 사건은
     * 버린다. 값은 로그에 남기지 않는다.
     */
    static void submitted(JsonNode event, String loginHost, Consumer<LoginValues> onSubmit) {
        if (!loginHost.equals(event.path("host").asString(""))) {
            return;
        }
        LoginWatchEvent type = LoginWatchEvent.of(event);
        String field = event.path("field").asString("");
        Double document = event.path("document").isNumber() ? event.path("document").asDouble() : null;
        if (type == LoginWatchEvent.UNREAD) {
            onSubmit.accept(LoginValues.unread().inDocument(document));
            return;
        }
        if (type != LoginWatchEvent.SUBMITTED || !event.path("values").isObject()) {
            return;
        }
        Boolean keep = event.path("keep").isBoolean() ? event.path("keep").asBoolean() : null;
        byte[] payload = JSON.writeValueAsBytes(event.path("values"));
        try {
            onSubmit.accept(LoginValues.read(payload).withKeep(keep).fromPasswordField(field.isEmpty() ? null : field)
                .inDocument(document));
        } catch (RuntimeException ex) {
            log.debug("login submit payload ignored cause={}", FailureCause.trace(ex));
        } finally {
            Arrays.fill(payload, (byte)0);
        }
    }
}
