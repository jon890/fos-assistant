package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.browser.simpleauth.application.HeldIdentities;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로그인 화면에서 서버가 지키는 경계다(docs/features/browser/assistant-login/design.md 의 「서버에 남긴 것」). 로그인 화면이라는 까닭으로 비서의 누르기를 막지 않는다.
 * 사람이 쓰는 카드의 탭을 건드리지 않고, 승인 요청 주소를 주소로 열지 않으며, 일반 화면으로 확인하지 못한 문서의 입력값을 주지 않는다.
 */
@Service
@RequiredArgsConstructor
public class LoginBoundary {

    /** 로그인 카드가 기다리는 탭이거나 승인 요청 주소라 하지 않은 결과의 {@code status} 다. */
    public static final String LOGIN_SCREEN = "login_screen";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final LoginPages pages;
    private final BrowserLoginRequests requests;
    private final BrowserTabControl tabs;
    private final McpBrowserTabDefinitions resources;
    private final HeldIdentities identities;


    /** 화면에 넣은 본인 정보와 같은 글을 도구 결과의 글에서 가린다. 넣은 적이 없으면 그대로다. */
    public Map<String, Object> withoutIdentity(McpCaller caller, Map<String, Object> result) {
        Optional<UnaryOperator<String>> mask = identities.mask(caller.user().id());
        if (mask.isEmpty() || !(result.get("content") instanceof List<?> content)) {
            return result;
        }
        Map<String, Object> masked = new LinkedHashMap<>(result);
        masked.put("content", content.stream().map(each -> each instanceof Map<?, ?> part && part.get("text") instanceof String text
            ? Map.of("type", "text", "text", masked(text, mask.get())) : each).toList());
        return masked;
    }


    /** 글 안의 JSON 은 값마다 가린다. 통째로 가리면 칸의 경계에 걸친 글이 JSON 을 깨뜨린다. */
    private static String masked(String text, UnaryOperator<String> mask) {
        int from = text.indexOf('{');
        int to = text.lastIndexOf('}') + 1;
        if (from >= 0 && to > from) {
            try {
                Object body = masked(JSON.readValue(text.substring(from, to), Object.class), mask);
                return mask.apply(text.substring(0, from)) + JSON.writeValueAsString(body) + mask.apply(text.substring(to));
            } catch (JacksonException ex) {
                return mask.apply(text);
            }
        }
        return mask.apply(text);
    }


    private static Object masked(Object value, UnaryOperator<String> mask) {
        return switch (value) {
            case Map<?, ?> map -> {
                Map<Object, Object> copied = new LinkedHashMap<>();
                map.forEach((key, each) -> copied.put(key, masked(each, mask)));
                yield copied;
            }
            case List<?> list -> list.stream().map(each -> masked(each, mask)).toList();
            case String text -> mask.apply(text);
            case null, default -> value;
        };
    }


    /** 로그인 카드가 그 탭에서 사람을 기다리면 그 결과다. 아니면 빈 값이다. */
    public Optional<Map<String, Object>> heldByCard(McpCaller caller, String tabId) {
        return requests.waiting(caller.user().id(), tabId) ? Optional.of(refuse(resources, BrowserToolText.LOGIN_CARD_WAITING_MESSAGE, BrowserToolText.LOGIN_CARD_WAITING_NEXT)) : Optional.empty();
    }


    /** 입력값은 읽은 그 문서를 일반 화면으로 확인했을 때만 모델에 보낸다. */
    public Set<String> readableFields(McpCaller caller, ScreenRead screen) {
        String tabId = screen.tabId();
        if (tabId == null || requests.waiting(caller.user().id(), tabId) || !listed(caller, tabId)) {
            return Set.of();
        }
        return pages.readableFields(caller.browserKey(), caller.originExecution().id(), caller.originExecution().treeRootId(), screen);
    }


    /** 그 탭이 그 실행의 탭 목록에 있는가. 목록을 읽지 못하면 거짓이다. */
    private boolean listed(McpCaller caller, String tabId) {
        try {
            BrowserTabs found = tabs.list(caller.browserKey(), caller.browserTabScope());
            return found.running() && found.tabs().stream().anyMatch(tab -> tab.id().equals(tabId));
        } catch (RuntimeException ex) {
            return false;
        }
    }


    /** 그 주소가 OAuth 승인 요청이면 열지 않는 결과다. 아니면 빈 값이다. 화면의 단추나 링크를 눌러 가는 것은 막지 않는다. */
    public static Optional<Map<String, Object>> oauth(String url, McpBrowserTabDefinitions resources) {
        return OAuthRequests.authorize(url) ? Optional.of(refuse(resources, BrowserToolText.LOGIN_SCREEN_OAUTH_MESSAGE, BrowserToolText.LOGIN_SCREEN_OAUTH_NEXT)) : Optional.empty();
    }


    private static Map<String, Object> refuse(McpBrowserTabDefinitions resources, BrowserToolText message, BrowserToolText next) {
        return McpToolService.jsonFailure(Map.of("status", LOGIN_SCREEN, "message", resources.text(message)), ToolFailureText.alternative(LOGIN_SCREEN, resources.text(next)));
    }
}
