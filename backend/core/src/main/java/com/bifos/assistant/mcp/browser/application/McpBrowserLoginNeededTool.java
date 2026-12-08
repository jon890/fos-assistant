package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비서가 읽은 화면에 로그인이 필요하다고 알리는 MCP 도구다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서의 로그인 알림」, 스펙 REQ25,
 * 설계 DECISION43).
 *
 * <p>서버는 그 탭이 이 실행이 볼 수 있는 탭 목록에 있고 최상위 화면이 {@code https} 인지만 보고, 그 화면의 첫 판단({@link LoginPages#screen})이 로그인 화면이
 * 아니라고 하면 카드를 내지 않는다. 같은 실행과 탭으로 이미 띄운 카드가 있으면 판단 없이 그 카드를 가리킨다. 그 밖에는 저장한 로그인으로 다시 로그인해 보고,
 * 안 되면 대화에 로그인 카드를 띄운다({@link BrowserLoginRequests#requestLogin}). 판단이 실패해도 카드를 띄운다. 비서가 이미 로그인이 필요하다고 봤고, 카드가
 * 자기 판단을 다시 해 칸을 찾지 못하면 「화면에서 직접 할게요」 를 보인다(스펙 DECISION76). 결과에 화면 글을 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpBrowserLoginNeededTool {
    public static final String NAME = "browser_login_needed";
    /** 카드를 띄웠을 때 결과의 {@code status} 다. */
    public static final String LOGIN_REQUIRED = "login_required";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_TAB_ID = 64;
    private static final String WAIT = "사용자가 카드에서 로그인을 마치면 이어 가라는 메시지가 온다. 그 전에는 이 탭을 다시 읽거나 조작하지 않는다. 끝났다고 말하지 않는다. "
        + "로그인 칸, 2단계 인증, 동의, 오류 글처럼 화면에서 본 근거를 한 문장 덧붙여 카드에서 로그인해 달라고 알린다.";
    private static final String ASK_USER = "사용자에게 「내 브라우저」 에서 로그인해 달라고 알린다.";
    private final BrowserAgentControl control;
    private final BrowserToolAccess access;
    private final BrowserTabControl tabs;
    private final LoginPages pages;
    private final BrowserLoginRequests requests;
    private final BrowserToolSites toolSites;


    /** 인자는 {@code tab_id} 하나다. 다른 키가 있거나 모양이 틀리면 빈 값이고 인자 오류다. */
    public static Optional<String> tabOf(JsonNode arguments) {
        if (arguments == null || arguments.size() != 1) {
            return Optional.empty();
        }
        JsonNode tab = arguments.get("tab_id");
        return tab == null || !tab.isString() || tab.asString().isBlank() || tab.asString().length() > MAX_TAB_ID ? Optional.empty()
            : Optional.of(tab.asString().strip());
    }


    public Map<String, Object> notify(McpCaller caller, String tabId) {
        if (caller.originExecution().conversationId() == null) {
            return failure("no_conversation", "카드를 보일 대화가 없는 실행이라 로그인 카드를 띄우지 않았다. " + ASK_USER);
        }
        AgentControlStatus status = control.status(caller.user());
        if (!status.allowed()) {
            return McpToolService.jsonFailure(access.refusal(caller, status), ToolFailureText.askUser(status.name().toLowerCase(Locale.ROOT)));
        }
        Optional<Map<String, Object>> notYourTurn = access.turn(caller);
        if (notYourTurn.isPresent()) {
            return notYourTurn.get();
        }
        try {
            return notifyListed(caller, tabId);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                return McpToolService.jsonFailure(Map.of("status", "human_held", "message", "사용자가 「직접 할게요」 로 브라우저를 쓰는 중이다. 카드를 띄우지 않았다."),
                    ToolFailureText.askUser("human_held"));
            }
            log.warn("browser login needed failed executionId={} kind={}", caller.executionId(), ex.code());
            return unavailable();
        } catch (RuntimeException ex) {
            log.warn("browser login needed failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return unavailable();
        }
    }


    private Map<String, Object> notifyListed(McpCaller caller, String tabId) {
        // 이미 띄운 카드가 지키는 탭은 목록에 없으므로 목록보다 먼저 같은 실행과 탭의 줄을 본다
        Optional<String> existing = requests.existing(caller.user(), caller.originExecution().id(), tabId);
        if (existing.isPresent()) {
            return answer(existing.get(), "");
        }
        BrowserTabs found = tabs.list(caller.user().id(), caller.browserTabScope());
        if (!found.running()) {
            return failure("browser_stopped", "「내 브라우저」 가 꺼져 있어 그 탭이 없다. 카드를 띄우지 않았다.");
        }
        if (found.tabs().stream().noneMatch(tab -> tab.id().equals(tabId))) {
            return McpToolService.jsonFailure(Map.of("status", "unknown_tab", "message", "지금 목록에 없는 탭이다. 다른 작업이 쓰는 탭일 수 있다. 카드를 띄우지 않았다."),
                ToolFailureText.alternative("unknown_tab", "browser_tabs 로 목록을 다시 읽고 그 tab_id 로 다시 부른다"));
        }
        LoginScreenCheck screen = pages.screen(caller.user().id(), caller.originExecution().id(), caller.originExecution().treeRootId(), tabId, true);
        if (!screen.site().isEmpty()) {
            toolSites.record(caller.executionId(), caller.context().toolCallId(), screen.site());
        }
        if (screen.verdict() == ScreenVerdict.BLOCKED) {
            return failure("blocked_site", "관리자가 막은 사이트이거나 공개 웹 주소가 아니라 로그인 카드를 띄우지 않았다. " + ASK_USER);
        }
        if (screen.verdict() == ScreenVerdict.UNREADABLE) {
            return unavailable();
        }
        if (screen.verdict() == ScreenVerdict.NOT_HTTPS) {
            return failure("not_https", "https 가 아닌 화면이라 로그인 카드를 띄우지 않았다. " + ASK_USER);
        }
        if (screen.verdict() == ScreenVerdict.NOT_LOGIN) {
            return McpToolService.success(JSON.writeValueAsString(Map.of("status", "not_login", "message",
                "로그인 화면이 아니라서 카드를 띄우지 않았다. browser_page_read 로 화면을 다시 읽고 이어 간다.")));
        }
        String status = request(caller, tabId);
        if (status.isEmpty()) {
            // 같은 실행과 탭의 호출이 겹쳐 줄의 유일 제약에 걸렸을 수 있다. 다시 부르면 앞 호출이 적은 줄을 본다
            status = request(caller, tabId);
        }
        return answer(status, screen.site());
    }


    private String request(McpCaller caller, String tabId) {
        try {
            return requests.requestLogin(caller.user(), caller.originExecution().id(), tabId);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                throw ex;
            }
            log.warn("browser login card request failed executionId={} kind={}", caller.executionId(), ex.code());
            return "";
        } catch (RuntimeException ex) {
            log.warn("browser login card request failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return "";
        }
    }


    private static Map<String, Object> answer(String status, String site) {
        Map<String, Object> body = new LinkedHashMap<>();
        switch (status) {
            case BrowserLoginRequests.RELOGGED -> {
                body.put("status", "relogged");
                body.put("message", "저장한 로그인으로 다시 로그인했다. 같은 탭을 browser_page_read 로 다시 읽고 이어 간다.");
            }
            case BrowserLoginRequests.REFRESHED -> {
                body.put("status", "refreshed");
                body.put("message", "탭을 새로 고쳤다. 같은 탭을 browser_page_read 로 다시 읽어 로그인됐는지 보고 이어 간다.");
            }
            case BrowserLoginRequests.REQUESTED -> {
                body.put("status", LOGIN_REQUIRED);
                body.put("message", "대화에 로그인 카드를 띄웠다. " + WAIT);
            }
            default -> {
                String why = BrowserLoginRequests.CLOSED.equals(status) ? "이 실행에서 띄운 로그인 카드가 이미 닫혔다"
                    : BrowserLoginRequests.NO_CONVERSATION.equals(status) ? "카드를 보일 대화가 없는 실행이다" : "로그인 카드를 띄우지 못했다";
                return failure(LOGIN_REQUIRED, why + ". " + ASK_USER);
            }
        }
        if (!site.isEmpty()) {
            body.put("site", site);
        }
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    private static Map<String, Object> failure(String status, String message) {
        return McpToolService.jsonFailure(Map.of("status", status, "message", message), ToolFailureText.askUser(status));
    }


    private static Map<String, Object> unavailable() {
        return McpToolService.jsonFailure(Map.of("status", "unavailable", "message", "지금 그 탭의 화면을 보지 못했다. 카드를 띄우지 않았다."),
            ToolFailureText.alternative("unavailable", "잠시 뒤 한 번 더 부르고, 또 실패하면 사용자에게 「내 브라우저」 에서 로그인해 달라고 알린다"));
    }


    public Map<String, Object> definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("properties", Map.of("tab_id", Map.of("type", "string", "minLength", 1, "maxLength", MAX_TAB_ID)));
        schema.put("required", List.of("tab_id"));
        return Map.of("name", NAME, "description",
            "「내 브라우저」 에서 읽은 화면이 로그인을 요구하면(로그인 칸이 있는 화면, 간편 로그인 단추만 있는 화면 포함) 그 tab_id 로 부른다. "
                + "간편 로그인 단추를 누르거나 비밀번호 칸에 쓰지 않고 이 도구로 알린다. 서버가 그 화면을 다시 보고 로그인 화면이면 저장한 로그인으로 다시 로그인하거나 "
                + "대화에 로그인 카드를 띄운다(login_required). 다시 로그인했으면(relogged, refreshed) 같은 탭을 다시 읽고 이어 간다. "
                + "로그인 화면이 아니면 not_login 이고 카드를 띄우지 않는다. 카드가 떴으면 사용자가 카드에서 로그인할 때까지 그 탭을 다루지 않는다. "
                + "isError 면 message 의 까닭을 알린다.",
            "inputSchema", schema);
    }
}
