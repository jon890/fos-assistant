package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.SavedValueFills;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.port.LoginProgress;
import com.bifos.assistant.mcp.browser.domain.LoginResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 비서가 화면에서 읽은 로그인의 결과를 받는다(docs/features/browser/assistant-login/design.md 의 "값 넣기 도구"). 로그인됐는지는 비서가 판단하고, 서버는 저장한
 * 값의 상태와 기다리던 일에 그 결과를 적는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpLoginResults {

    private final SavedValueFills fills;
    private final SavedLogins saved;
    private final LoginProgress progress;
    private final BrowserTabControl tabs;
    private final BriefingBrowserScope scope;


    /** 앞 화면에서 읽은 결과를 적는다. 도구가 화면을 바꾸기 전에 부른다. 던지지 않는다. */
    public void report(McpCaller caller, String result) {
        if (result == null) {
            return;
        }
        try {
            Optional<String> work = progress.workOf(caller.originExecution());
            Long userId = caller.user().id();
            if (LoginResult.REJECTED.code().equals(result)) {
                work.ifPresent(id -> fills.rejected(userId, id));
                return;
            }
            List<String> filled = work.map(id -> fills.signedIn(userId, id)).orElse(List.of());
            scope.signedIn(caller);
            tabs.current(caller.browserKey()).ifPresent(page -> LoginSites.urlSite(page.url())
                .ifPresent(site -> progress.signedIn(caller.user(), caller.originExecution(), page.id(), site, !filled.isEmpty())));
        } catch (RuntimeException ex) {
            log.warn("login result failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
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
                progress.workOf(caller.originExecution()).ifPresent(work -> fills.needsPerson(caller.user().id(), work));
            }
        } catch (RuntimeException ex) {
            log.warn("login asked record failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        }
        return answer;
    }


    /** 읽은 화면의 사이트에 저장한 로그인이나 기억한 간편 로그인이 있으면 읽기 결과의 {@code login} 칸이다. 값과 아이디는 없다. 던지지 않는다. */
    public Optional<Map<String, Object>> hint(McpCaller caller, String url) {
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
}
