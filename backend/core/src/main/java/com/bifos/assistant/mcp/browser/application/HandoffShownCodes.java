package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.browser.application.dto.ShownCode;
import com.bifos.assistant.shared.error.ApiException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 화면을 사람에게 넘기기 전에 사이트가 앱에 넣으라고 띄운 코드가 있는지 본다. 비서가 로그인 알림 대신 화면 넘기기를 골라도 사용자가 코드를 받게 한다. 코드가 있으면 넘기는
 * 대신 로그인 카드를 띄우고, 로그인 화면이 아니면 넘기기의 답에 코드를 함께 준다.
 */
@Component
@RequiredArgsConstructor
public class HandoffShownCodes {
    /** 로그인 알림이 그 화면을 맡지 않았다는 답이다. 이때만 화면을 그대로 넘긴다. */
    private static final Set<String> NOT_TAKEN = Set.of("not_login", BrowserLoginRequests.NOT_OPENED);
    /** 사람이나 다른 일 때문에 멈췄다는 답이다. 화면을 넘기지 않고 그 답을 그대로 준다. */
    private static final Set<String> STOPPED = Set.of(BrowserToolAccess.HUMAN_HELD, BrowserToolAccess.NOT_YOUR_TURN, BrowserToolAccess.GIVEN_BACK, "login_busy");
    /** 저장한 로그인으로 들어갔거나 화면을 새로 고쳐, 앞서 읽은 코드가 쓸모없어진 답이다. */
    private static final Set<String> CODE_GONE = Set.of("relogged", "refreshed");
    private static final JsonMapper JSON = JsonMapper.shared();
    private final BrowserShownCodes shownCodes;
    private final McpBrowserLoginNeededTool logins;


    /**
     * 넘길 탭에 뜬 코드와, 넘기는 대신 띄운 로그인 카드의 결과다.
     *
     * @param message 사람이 그 화면에서 할 일 한 문장. 없으면 null
     * @param userAsked 사용자가 화면을 넘겨 달라고 했는가. 그때는 카드로 바꾸지 않고 코드만 읽는다
     */
    public ShownCode before(McpCaller caller, String tabId, String message, boolean userAsked) {
        Optional<String> code = code(caller, tabId);
        if (code.isEmpty() || userAsked) {
            return new ShownCode(code, Optional.empty());
        }
        Map<String, Object> login = logins.notify(caller, message, null);
        String status = McpBrowserLoginNeededTool.status(login);
        if (Boolean.TRUE.equals(login.get("isError"))) {
            return new ShownCode(code, STOPPED.contains(status) ? Optional.of(login) : Optional.empty());
        }
        if (NOT_TAKEN.contains(status)) {
            return new ShownCode(code, Optional.empty());
        }
        return new ShownCode(code, Optional.of(CODE_GONE.contains(status) ? login : withCode(login, code.get())));
    }


    /** 이미 띄운 카드를 가리키거나 다른 사이트의 카드를 먼저 고르게 하는 답에는 코드가 없다. 먼저 읽은 코드를 더해 사용자가 코드를 받게 한다. */
    private static Map<String, Object> withCode(Map<String, Object> login, String code) {
        ObjectNode body = (ObjectNode)McpBrowserLoginNeededTool.body(login);
        if (body.hasNonNull("code")) {
            return login;
        }
        body.put("code", code);
        body.put("message", BrowserShownCodes.TELL + body.path("message").asString(""));
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /** 그 사이 사람이 화면을 가져갔으면 코드 없이 넘긴다. 넘기기가 그 카드를 가리킨다. */
    private Optional<String> code(McpCaller caller, String tabId) {
        try {
            return shownCodes.read(caller, tabId);
        } catch (ApiException ex) {
            return Optional.empty();
        }
    }
}
