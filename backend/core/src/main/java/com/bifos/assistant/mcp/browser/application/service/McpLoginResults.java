package com.bifos.assistant.mcp.browser.application.service;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.service.SavedValueFills;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BriefingBrowserScope;
import com.bifos.assistant.mcp.browser.application.McpBrowserLoginNeededTool;
import com.bifos.assistant.mcp.browser.application.port.EarlierLoginCards;
import com.bifos.assistant.mcp.browser.application.port.LoginProgress;
import com.bifos.assistant.mcp.browser.application.support.LoginTrail;
import com.bifos.assistant.mcp.browser.domain.LoginResult;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Component;

/**
 * 비서가 화면에서 읽은 로그인의 결과를 받는다(docs/features/browser/assistant-login/design.md 의 "값 넣기 도구"). 로그인됐는지는 비서가 판단하고, 서버는 저장한
 * 값의 상태와 기다리던 일에 그 결과를 적는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpLoginResults {

    private static final String NOT_FILLED = "이 일이 이 사이트에 저장한 값을 넣은 기록이 없어 login_result 를 저장한 로그인에 적지 않았다. 하던 일은 그대로 이어 간다.";
    private static final String NOT_WRITTEN = "login_result 를 적지 못했다. 다음 화면 도구를 부를 때 한 번 더 알린다.";

    private static final int MAX_NOTICES = 512;

    private final SavedValueFills fills;
    private final SavedLogins saved;
    private final LoginProgress progress;
    private final BrowserTabControl tabs;
    private final BriefingBrowserScope scope;
    private final LoginTrail trail;
    private final EarlierLoginCards cards;

    /** 결과를 적지 못한 까닭이다. 그 실행이 다음에 읽는 화면과 함께 알린다. */
    private final Map<Long, String> notices = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, String> eldest) {
            return size() > MAX_NOTICES;
        }
    });


    /** 앞 화면에서 읽은 결과를 적는다. 도구가 화면을 바꾸거나 값을 새로 넣기 전에 부른다. 던지지 않는다. */
    public void report(McpCaller caller, String result) {
        if (result == null) {
            return;
        }
        Long userId = caller.user().id();
        try {
            Optional<CdpTarget> page = tabs.current(caller.browserKey());
            Optional<String> site = page.flatMap(each -> LoginSites.urlSite(each.url()));
            Optional<String> work = progress.workOf(caller.originExecution());
            boolean signedIn = LoginResult.SIGNED_IN.code().equals(result);
            boolean written = work.isPresent() && site.isPresent()
                && (signedIn ? signedIn(userId, work.get(), site.get()) : written(() -> fills.rejected(userId, work.get(), site.get())));
            log.info("login result executionId={} result={} matched={}", caller.executionId(), result, written);
            if (!written) {
                notices.put(caller.executionId(), NOT_FILLED);
            }
            if (signedIn) {
                scope.signedIn(caller);
                // 어느 값이 맞았는지 몰라 저장한 값에 적지 않았어도, 값을 넣은 뒤의 로그인이면 기다리는 곳에 알린다
                boolean filled = work.isPresent() && site.isPresent() && trail.settled(userId, work.get(), site.get()) || written;
                site.ifPresent(each -> progress.signedIn(caller.user(), caller.originExecution(), page.get().id(), each, filled));
                site.ifPresent(each -> cards.signedIn(caller.originExecution(), each));
                work.flatMap(each -> trail.filled(userId, each)).ifPresent(each -> cards.signedIn(caller.originExecution(), each));
            }
        } catch (RuntimeException ex) {
            log.warn("login result failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            notices.put(caller.executionId(), NOT_WRITTEN);
        }
    }


    /** 로그인된 화면의 사이트와, 그 화면까지 이어 온 로그인에서 값을 넣은 사이트에 함께 적는다. 제공자 창에 넣었거나 로그인 뒤 다른 도메인으로 옮겨 가면 둘이 다르다. */
    private boolean signedIn(Long userId, String work, String site) {
        Optional<String> filled = trail.filled(userId, work).filter(each -> !LoginSites.key(each).equals(LoginSites.key(site)));
        boolean here = written(() -> fills.signedIn(userId, work, site));
        boolean there = filled.isPresent() && written(() -> fills.signedIn(userId, work, filled.get()));
        return here || there;
    }


    /** 다른 요청과 겹쳐 적지 못했으면 한 번 더 적는다. */
    private static boolean written(BooleanSupplier write) {
        try {
            return write.getAsBoolean();
        } catch (ConcurrencyFailureException ex) {
            return write.getAsBoolean();
        }
    }


    /** 앞에 알린 결과를 적지 못했으면 그 까닭이다. 한 번만 준다. */
    public Optional<String> notice(McpCaller caller) {
        return Optional.ofNullable(notices.remove(caller.executionId()));
    }


    /** 비서가 주소를 새로 연다. 값을 넣은 사이트가 아니면 그 값의 결과를 이 화면에서 읽지 않는다. 던지지 않는다. */
    public void opened(McpCaller caller, String url) {
        trace(caller, url, trail::opened);
    }


    /** 그 화면에 저장한 값을 넣었다. 던지지 않는다. */
    public void filled(McpCaller caller, String url) {
        trace(caller, url, trail::filled);
    }


    private void trace(McpCaller caller, String url, Step step) {
        try {
            progress.workOf(caller.originExecution()).ifPresent(work -> LoginSites.urlSite(url).ifPresent(site -> step.on(caller.user().id(), work, site)));
        } catch (RuntimeException ex) {
            log.warn("login trail failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        }
    }


    /**
     * 사람에게 로그인을 부탁한 답이면, 이 일이 저장한 비밀번호를 넣고도 끝내지 못했다고 적는다. 다음에 그 사이트의 로그인 화면을 읽을 때 알린다. 던지지 않는다.
     *
     * @return 받은 답 그대로
     */
    public Map<String, Object> asked(McpCaller caller, Map<String, Object> answer) {
        try {
            if (McpBrowserLoginNeededTool.LOGIN_REQUIRED.equals(McpBrowserLoginNeededTool.status(answer))) {
                progress.workOf(caller.originExecution()).ifPresent(work -> tabs.current(caller.browserKey()).flatMap(page -> LoginSites.urlSite(page.url()))
                    .ifPresent(site -> written(() -> fills.needsPerson(caller.user().id(), work, site))));
            }
        } catch (RuntimeException ex) {
            log.warn("login asked record failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        }
        return answer;
    }


    /** 읽은 화면의 사이트에 저장한 로그인이나 기억한 간편 로그인이 있으면 읽기 결과의 {@code login} 칸이다. 값과 아이디는 없다. 던지지 않는다. */
    public Optional<Map<String, Object>> hint(McpCaller caller, String url) {
        trace(caller, url, trail::seen);
        try {
            return LoginSites.urlSite(url).flatMap(site -> saved.hint(caller.user().id(), site, progress.workOf(caller.originExecution()).orElse(null)))
                .map(hint -> {
                    Map<String, Object> login = new LinkedHashMap<>();
                    if (hint.status() != null) {
                        login.put("saved_password", hint.status().name().toLowerCase(Locale.ROOT));
                        login.put("attempts_left", hint.attemptsLeft());
                    }
                    if (hint.method() != null) {
                        login.put("method", hint.method());
                    }
                    if (hint.neededHuman()) {
                        login.put("needed_person_last_time", true);
                    }
                    return login;
                });
        } catch (RuntimeException ex) {
            log.warn("login hint failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    @FunctionalInterface
    private interface Step {

        void on(Long userId, String work, String site);
    }
}
