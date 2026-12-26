package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 로그인 화면에서 비서의 화면 조작을 거절한다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서 도구 거절」, 스펙 REQ31, 설계 DECISION44).
 *
 * <p>화면 조작 도구는 승인 카드 없이 바로 도는 길이라 이 거절이 마지막 경계다. 열린 로그인 넘기기의 멈춘 탭은 판단 없이 거절하고, 그 밖의 탭은 그 화면의
 * 첫 판단({@link LoginPages#screen})이 로그인 화면이라 하면 거절한다. 판단이 실패하거나 상한에 닿았거나 화면을 읽지 못하면 조작하지 않는 쪽으로 실패한다.
 * OAuth 승인 요청 주소는 열지도 옮겨 가지도 않는다. 거절은 도구 결과의 실패라 그 도구 호출의 실행 사건에 남는다.
 */
@Service
@RequiredArgsConstructor
public class LoginScreenGuard {

    /** 로그인 화면이라 거절한 결과의 {@code status} 다. */
    public static final String LOGIN_SCREEN = "login_screen";
    /** 로그인 화면인지 확인하지 못해 거절한 결과의 {@code status} 다. */
    public static final String CHECK_FAILED = "login_check_failed";
    /** 한 실행의 판단 상한에 닿아 거절한 결과의 {@code status} 다. */
    public static final String CHECK_LIMIT = "login_check_limit";


    /** 비서가 화면에 하려는 조작이다. 로그인 화면에서 무엇까지 받을지 정한다. */
    public enum Touch {
        /** 글자 넣기, 고르기, 여러 단계, 사람에게 넘기기. 로그인 화면이면 거절한다. */
        CHANGE,
        /** 요소 하나를 누르기만 한다. 로그인 화면이면 판단이 고른 방법 탭과 안내 창 닫기만 받는다. */
        PRESS,
        /** 앱에 넣을 코드가 보이는 화면({@code PageRead.codeClickable})에서 누르기만 한다. */
        CODE_PRESS
    }

    /**
     * 조작하기 전에 본 결과다.
     *
     * @param refused 거절한 도구 결과. 조작해도 되면 null 이다
     * @param login 조작을 받은 로그인 화면인가
     */
    public record Decision(Map<String, Object> refused, boolean login) {
        private static final Decision PASSED = new Decision(null, false);
        private static final Decision LOGIN_PRESS = new Decision(null, true);


        /** 거절한 도구 결과다. 조작해도 되면 빈 값이다. */
        public Optional<Map<String, Object>> refusal() {
            return Optional.ofNullable(refused);
        }
    }


    private final LoginPages pages;
    private final BrowserLoginRequests requests;
    private final BrowserTabControl tabs;
    private final SavedLoginProperties properties;
    private final McpBrowserTabDefinitions resources;


    /** 입력값은 읽은 그 문서를 일반 화면으로 확인했을 때만 모델에 보낸다. */
    public Set<String> readableFields(McpCaller caller, ScreenRead screen) {
        String tabId = screen.tabId();
        if (tabId == null || requests.waiting(caller.user().id(), tabId) || !listed(caller, tabId).orElse(false)) {
            return Set.of();
        }
        return pages.readableFields(caller.browserKey(), caller.originExecution().id(), caller.originExecution().treeRootId(), screen);
    }


    /**
     * 그 탭을 조작하기 전의 거절이다. 조작해도 되면 빈 값이다. 판단 실행이 Hermes 를 기다리므로 트랜잭션 밖에서 부른다.
     *
     * @throws com.bifos.assistant.shared.error.ApiException 사람이 「직접 할게요」 로 브라우저를 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public Optional<Map<String, Object>> refusal(McpCaller caller, String tabId) {
        return refusal(caller, tabId, List.of());
    }


    /**
     * {@link #refusal(McpCaller, String)} 와 같고, 조작이 누르거나 글자를 넣으려는 요소({@code refs}, 읽기 결과의 요소 번호)를 판단 입력에 꼭 담는다. 링크가
     * 많은 화면의 레이어 팝업 안 간편 로그인 단추가 판단 입력에서 빠져 로그인 화면을 놓치지 않게 한다.
     *
     * @throws com.bifos.assistant.shared.error.ApiException 사람이 「직접 할게요」 로 브라우저를 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public Optional<Map<String, Object>> refusal(McpCaller caller, String tabId, List<String> refs) {
        return check(caller, tabId, refs, Touch.CHANGE).refusal();
    }


    /**
     * {@link #refusal(McpCaller, String, List)} 와 같은 순서로 보되, 누르기 가운데 로그인 화면에서도 받는 것이 있다(사용자 결정 2026-12-26, 스펙 REQ31).
     * 코드가 보이는 화면에서는 승인 뒤의 "확인" 이나 새 코드 단추를 받는다. 그 밖의 로그인 화면에서는 판단이 고른 요소만 받는다. 앱 코드나 QR 을 여는 방법 탭과
     * 화면을 가린 안내 창의 닫기다. 열린 로그인 카드가 기다리는 탭은 모두 거절한다.
     *
     * @throws com.bifos.assistant.shared.error.ApiException 사람이 「직접 할게요」 로 브라우저를 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public Decision check(McpCaller caller, String tabId, List<String> refs, Touch touch) {
        if (requests.waiting(caller.user().id(), tabId)) {
            return new Decision(loginRefusal(), false);
        }
        if (touch == Touch.CODE_PRESS) {
            return Decision.LOGIN_PRESS;
        }
        Optional<Boolean> listed = listed(caller, tabId);
        if (listed.isEmpty()) {
            return new Decision(refuse(resources, CHECK_FAILED, resources.text(BrowserToolText.LOGIN_CHECK_FAILED_MESSAGE)), false);
        }
        if (!listed.get()) {
            // 이 실행이 볼 수 없는 탭(다른 작업, 지킬 탭, 닫힌 탭)은 화면을 판단에 보내지 않는다. 도구가 그 까닭을 알린다
            return Decision.PASSED;
        }
        LoginScreenCheck seen = pages.screen(caller.browserKey(), caller.originExecution().id(), caller.originExecution().treeRootId(), tabId, false, refs);
        return switch (seen.verdict()) {
            case NOT_LOGIN, BLOCKED -> Decision.PASSED;
            case LOGIN -> touch == Touch.PRESS && seen.wayPress() ? Decision.LOGIN_PRESS : new Decision(loginRefusal(), false);
            case LIMIT -> new Decision(refuse(resources, CHECK_LIMIT, resources.text(BrowserToolText.LOGIN_CHECK_LIMIT_MESSAGE)), false);
            // 오류 페이지와 열지 않은 로그인 화면은 비서가 로그인을 요청한 물음에만 답하는 값이라 여기로 오지 않는다
            case UNREADABLE, FAILED, NOT_HTTPS, PAGE_ERROR, NOT_OPENED ->
                new Decision(refuse(resources, CHECK_FAILED, resources.text(BrowserToolText.LOGIN_CHECK_FAILED_MESSAGE)), false);
        };
    }


    /**
     * 그 탭이 그 실행의 탭 목록에 있는가. 없으면(꺼진 브라우저, 닫힌 탭, 다른 작업의 탭, 지킬 탭) 화면을 판단에 보내지 않고, 도구가 조작하지 못하고 그 까닭을
     * 그대로 알리게 거절하지 않는다. 목록을 읽지 못하면 빈 값이고 부르는 쪽이 판단 없이 거절한다. 막은 사이트는 판단 입구가 보내지 않는다.
     */
    private Optional<Boolean> listed(McpCaller caller, String tabId) {
        try {
            BrowserTabs found = tabs.list(caller.browserKey(), caller.browserTabScope());
            return Optional.of(found.running() && found.tabs().stream().anyMatch(tab -> tab.id().equals(tabId)));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }


    /** 로그인 화면이라 거절한 결과다. 간편인증 카드 도구가 켜져 있으면 간편인증 화면에서 그 도구로 가는 길을 함께 알린다. */
    private Map<String, Object> loginRefusal() {
        if (!properties.simpleAuthEnabled()) {
            return refuse(resources, LOGIN_SCREEN, resources.text(BrowserToolText.LOGIN_SCREEN_MESSAGE));
        }
        return McpToolService.jsonFailure(Map.of("status", LOGIN_SCREEN, "message", resources.text(BrowserToolText.LOGIN_SCREEN_SIMPLE_AUTH_MESSAGE)),
            ToolFailureText.alternative(LOGIN_SCREEN, resources.text(BrowserToolText.LOGIN_SCREEN_SIMPLE_AUTH_NEXT)));
    }


    /** 그 주소가 OAuth 승인 요청이면 열지 않는 결과다. 아니면 빈 값이다. */
    public static Optional<Map<String, Object>> oauth(String url, McpBrowserTabDefinitions resources) {
        return OAuthRequests.authorize(url) ? Optional.of(oauthRefusal(resources)) : Optional.empty();
    }


    /** OAuth 승인 요청 주소면 참이고 {@code seen} 에 표시를 남기는 술어다. 누르기가 링크 목적지를 볼 때 맡는 사이트처럼 멈추게 한다. */
    public static Predicate<String> authorizeMarking(AtomicBoolean seen) {
        return url -> {
            boolean found = OAuthRequests.authorize(url);
            if (found) {
                seen.set(true);
            }
            return found;
        };
    }


    /** OAuth 승인 요청 주소라 열거나 옮겨 가지 않았다는 결과다. */
    public static Map<String, Object> oauthRefusal(McpBrowserTabDefinitions resources) {
        return refuse(resources, LOGIN_SCREEN, resources.text(BrowserToolText.LOGIN_SCREEN_OAUTH_MESSAGE));
    }


    private static Map<String, Object> refuse(McpBrowserTabDefinitions resources, String status, String message) {
        return McpToolService.jsonFailure(Map.of("status", status, "message", message), ToolFailureText.alternative(status, resources.text(BrowserToolText.LOGIN_SCREEN_NEXT)));
    }
}
