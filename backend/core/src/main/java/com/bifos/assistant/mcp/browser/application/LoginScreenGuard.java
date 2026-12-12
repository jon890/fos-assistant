package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    private static final String NEXT = "browser_login_needed 로 현재 화면이 로그인 화면이라고 알린다";
    private static final String LOGIN_MESSAGE = "로그인 화면이라 누르거나 글자를 넣지 않았다. 간편 로그인 단추를 누르거나 비밀번호 칸에 쓰지 않는다. "
        + "browser_login_needed 로 현재 화면이 로그인 화면이라고 알린다.";
    /**
     * 간편인증 카드 도구가 켜져 있으면 로그인 거절에 덧붙인다. 로그인 화면에서는 간편인증 탭과 인증 앱 단추도 누를 수 없어, 이 안내가 없으면 비서가 간편인증
     * 화면에서 알림 도구로만 가거나 멈춘다(chat-service-connection 설계 「PR8 간편인증 카드」).
     */
    private static final String SIMPLE_AUTH_MESSAGE = "간편인증(민간 인증서 포함)으로 로그인할 화면이면 browser_login_needed 대신 "
        + "browser_simple_auth_request 를 부른다. 탭이나 앱 단추를 더 누르지 말고 이미 읽은 화면의 요소 번호로 인증 앱 선택지, 본인 정보 칸, 인증 요청 단추를 "
        + "적는다. 간편인증 화면을 여는 탭이나 단추는 entry 에 적는다. 로그인 방식을 고르는 화면처럼 본인 정보 칸이 아직 없으면 간편인증 항목을 entry 에만 적어 "
        + "부른다. 서버가 화면에서 직접 하는 카드를 띄운다.";
    private static final String CHECK_MESSAGE = "이 화면이 로그인 화면인지 확인하지 못해 하지 않았다. 잠시 뒤 다시 하고, 로그인 화면이면 browser_login_needed 로 "
        + "알린다.";
    private static final String LIMIT_MESSAGE = "이 실행에서 화면이 로그인 화면인지 확인할 수 있는 횟수를 다 써서 처음 보는 화면은 조작하지 않았다. 다시 해도 같다. "
        + "로그인 화면이면 browser_login_needed 로 알리고, 아니면 사용자에게 그 화면에서 직접 해 달라고 알린다.";
    private static final String OAUTH_MESSAGE = "로그인 제공자의 승인 주소라 열거나 옮겨 가지 않았다. 승인 주소를 직접 열지 않는다. 로그인이 필요한 화면이면 "
        + "browser_login_needed 로 현재 화면이 로그인 화면이라고 알린다.";

    private final LoginPages pages;
    private final BrowserLoginRequests requests;
    private final BrowserTabControl tabs;
    private final SavedLoginProperties properties;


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
        if (requests.waiting(caller.user().id(), tabId)) {
            return Optional.of(loginRefusal());
        }
        Optional<Boolean> listed = listed(caller, tabId);
        if (listed.isEmpty()) {
            return Optional.of(refuse(CHECK_FAILED, CHECK_MESSAGE));
        }
        if (!listed.get()) {
            // 이 실행이 볼 수 없는 탭(다른 작업, 지킬 탭, 닫힌 탭)은 화면을 판단에 보내지 않는다. 도구가 그 까닭을 알린다
            return Optional.empty();
        }
        ScreenVerdict verdict = pages.screen(caller.user().id(), caller.originExecution().id(), caller.originExecution().treeRootId(), tabId, false, refs)
            .verdict();
        return switch (verdict) {
            case NOT_LOGIN -> Optional.empty();
            case LOGIN -> Optional.of(loginRefusal());
            case BLOCKED -> Optional.empty();
            case UNREADABLE -> Optional.of(refuse(CHECK_FAILED, CHECK_MESSAGE));
            case LIMIT -> Optional.of(refuse(CHECK_LIMIT, LIMIT_MESSAGE));
            case FAILED, NOT_HTTPS -> Optional.of(refuse(CHECK_FAILED, CHECK_MESSAGE));
        };
    }


    /**
     * 그 탭이 그 실행의 탭 목록에 있는가. 없으면(꺼진 브라우저, 닫힌 탭, 다른 작업의 탭, 지킬 탭) 화면을 판단에 보내지 않고, 도구가 조작하지 못하고 그 까닭을
     * 그대로 알리게 거절하지 않는다. 목록을 읽지 못하면 빈 값이고 부르는 쪽이 판단 없이 거절한다. 막은 사이트는 판단 입구가 보내지 않는다.
     */
    private Optional<Boolean> listed(McpCaller caller, String tabId) {
        try {
            BrowserTabs found = tabs.list(caller.user().id(), caller.browserTabScope());
            return Optional.of(found.running() && found.tabs().stream().anyMatch(tab -> tab.id().equals(tabId)));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }


    /** 로그인 화면이라 거절한 결과다. 간편인증 카드 도구가 켜져 있으면 간편인증 화면에서 그 도구로 가는 길을 함께 알린다. */
    private Map<String, Object> loginRefusal() {
        if (!properties.simpleAuthEnabled()) {
            return refuse(LOGIN_SCREEN, LOGIN_MESSAGE);
        }
        return McpToolService.jsonFailure(Map.of("status", LOGIN_SCREEN, "message", LOGIN_MESSAGE + " " + SIMPLE_AUTH_MESSAGE),
            ToolFailureText.alternative(LOGIN_SCREEN, "간편인증 화면이면 browser_simple_auth_request 로, 아니면 " + NEXT));
    }


    /** 그 주소가 OAuth 승인 요청이면 열지 않는 결과다. 아니면 빈 값이다. */
    public static Optional<Map<String, Object>> oauth(String url) {
        return OAuthRequests.authorize(url) ? Optional.of(oauthRefusal()) : Optional.empty();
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
    public static Map<String, Object> oauthRefusal() {
        return refuse(LOGIN_SCREEN, OAUTH_MESSAGE);
    }


    private static Map<String, Object> refuse(String status, String message) {
        return McpToolService.jsonFailure(Map.of("status", status, "message", message), ToolFailureText.alternative(status, NEXT));
    }
}
