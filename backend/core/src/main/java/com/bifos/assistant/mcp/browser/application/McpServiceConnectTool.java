package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.BrowserNavigationException;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.ServiceConnectRequest;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices.Reason;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.mcp.domain.BrowserToolText;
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
 * 대화에서 「○○ 연결해 줘」 를 받은 비서가 그 사이트의 공식 웹 주소로 연결을 청하는 MCP 도구다(docs/features/connectors/chat-service-connection/design.md 의
 * 「PR2 연결 도구」 전반).
 *
 * <p>플러그인이 맡는 사이트면 브라우저를 열지 않고 그 플러그인으로 보낸다. 아니면 그 실행의 탭으로 열고, 로그인 화면이면 대화에 로그인 카드를 띄운다.
 * 인자에는 값이 없고 아이디와 비밀번호는 로그인 카드로만 간다. 실패 글에 주소를 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpServiceConnectTool {
    public static final String NAME = McpToolName.SERVICE_CONNECT.wire();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_CONNECTOR_ID = 64;
    private static final String NOT_DONE = "연결했다고 말하지 않는다.";
    private final ConnectorSiteOwners owners;
    private final ServiceConnectRequests requests;
    private final BrowserAgentControl control;
    private final BrowserToolAccess access;
    private final BriefingBrowserScope scope;
    private final BrowserToolSites toolSites;
    private final BrowserRunFrames runFrames;
    private final McpBrowserRetries retries;
    private final McpBrowserTabDefinitions resources;
    private final BrowserShownCodes shownCodes;


    /**
     * 인자는 {@code url} 이나 {@code connector_id} 하나와 {@code then}(선택, 불리언)이다. 둘 다 있거나 둘 다 없거나 다른 키가 있거나 모양이 틀리면 빈 값이고 인자
     * 오류다.
     */
    public static Optional<ServiceConnectRequest> requestOf(JsonNode arguments) {
        JsonNode url = arguments.get("url");
        JsonNode connector = arguments.get("connector_id");
        JsonNode then = arguments.get("then");
        boolean onlyKnown = arguments.propertyNames().stream()
            .allMatch(name -> "url".equals(name) || "connector_id".equals(name) || "then".equals(name));
        if (!onlyKnown || then != null && !then.isBoolean() || url == null == (connector == null)) {
            return Optional.empty();
        }
        boolean thenValue = then != null && then.asBoolean();
        if (url != null) {
            return !url.isString() || url.asString().isBlank() || url.asString().length() > McpBrowserTabTools.MAX_URL ? Optional.empty()
                : Optional.of(new ServiceConnectRequest(url.asString().strip(), thenValue));
        }
        return !connector.isString() || connector.asString().isBlank() || connector.asString().length() > MAX_CONNECTOR_ID ? Optional.empty()
            : Optional.of(ServiceConnectRequest.ofConnector(connector.asString().strip(), thenValue));
    }


    /** 브리핑의 웹 서비스를 읽기만 하는 실행은 카드를 띄우는 연결을 받지 않는다(briefing-personalization 설계 「브리핑 트리의 브라우저 경계」). */
    private Optional<Map<String, Object>> scopeRefusal(McpCaller caller) {
        BrowserScopeAccess judged = scope.access(caller);
        if (judged.refusal() != null) {
            return Optional.of(judged.refusal());
        }
        if (!judged.scoped()) {
            return Optional.empty();
        }
        return Optional.of(McpToolService.jsonFailure(Map.of("status", "read_only", "message", "브리핑의 웹 서비스를 읽기만 하는 일이라 서비스 연결을 시작하지 않았다."),
            ToolFailureText.alternative("read_only", "연결 없이 읽을 수 있는 것만 읽는다")));
    }


    public Map<String, Object> connect(McpCaller caller, ServiceConnectRequest request) {
        Optional<Map<String, Object>> outOfScope = scopeRefusal(caller);
        if (outOfScope.isPresent()) {
            return outOfScope.get();
        }
        if (request.connectorId() != null) {
            return byConnector(caller, request.connectorId(), request.then());
        }
        try {
            BrowserTabControl.requireWebAddress(request.url());
        } catch (IllegalArgumentException ex) {
            return invalidUrl();
        }
        Optional<Map<String, Object>> oauth = LoginBoundary.oauth(request.url(), resources);
        if (oauth.isPresent()) {
            // 제공자의 승인 주소를 직접 열면 남은 제공자 세션으로 로그인이 끝난다(in-chat-login 설계 「PR9 비서 도구 거절」 의 탭 열기)
            return oauth.get();
        }
        Optional<SiteOwner> owner;
        try {
            owner = owners.owner(caller.user(), request.url());
        } catch (RuntimeException ex) {
            log.warn("service connect owner lookup failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return unavailable();
        }
        if (owner.filter(SiteOwner::isOwnService).isPresent()) {
            return BrowserOwnedSites.ownService(resources);
        }
        if (owner.isPresent()) {
            return byConnector(caller, owner.get().connectorId(), request.then());
        }
        AgentControlStatus status = control.status(caller.user());
        if (!status.allowed()) {
            return McpToolService.jsonFailure(access.refusal(caller, status), ToolFailureText.askUser(status.name().toLowerCase(Locale.ROOT)));
        }
        // 주소로 여는 연결은 사용자 브라우저에 탭을 연다. 다른 도구처럼 사용자마다 한 건씩 쓰는 차례를 청한다(multi-task-card 「브라우저 차례(PR3)」)
        Optional<Map<String, Object>> notYourTurn = access.turn(caller);
        if (notYourTurn.isPresent()) {
            return notYourTurn.get();
        }
        Optional<Map<String, Object>> stopped = retries.browserStopped(caller);
        if (stopped.isPresent()) {
            return stopped.get();
        }
        if (!retries.awaitRetry(caller)) {
            return unavailable();
        }
        Map<String, Object> body;
        try {
            body = requests.connect(caller.user(), caller.originExecution().id(), request.url(), request.then(), access.canStart(caller),
                (tab, site) -> shownCodes.read(caller, tab, site));
        } catch (BrowserNavigationException ex) {
            if ("site_refused".equals(ex.code()) || "site_refused_screen".equals(ex.code())) {
                return McpToolService.jsonFailure(
                    Map.of("status", "site_refused", "message", resources.text(BrowserToolText.SITE_REFUSED_MESSAGE)),
                    ToolFailureText.askUser("site_refused"));
            }
            return unavailable();
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_CAPACITY) {
                var result = retries.retry(caller, "browser_capacity", "capacity", resources.text(BrowserToolText.BROWSER_CAPACITY_MESSAGE),
                    "잠시 기다렸다가 같은 서비스 연결을 한 번만 다시 요청한다", true);
                if (Boolean.TRUE.equals(result.get("isError"))) {
                    access.post(caller, Reason.BROWSER_CAPACITY);
                }
                return result;
            }
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                return access.humanHeld(caller, "서비스 연결을 마치지 못했다");
            }
            log.warn("service connect failed executionId={} kind={}", caller.executionId(), ex.code());
            return unavailable();
        } catch (RuntimeException ex) {
            log.warn("service connect failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return unavailable();
        }
        record(caller, body);
        return answer(body);
    }


    /** 탭을 열었으면 도구 줄의 사이트와 브라우저 카드의 탭으로 적는다. 열지 않은 호출은 사이트가 없어 브라우저 활동으로 세지 않는다. */
    private void record(McpCaller caller, Map<String, Object> body) {
        Object tab = body.get("tab_id");
        Object site = body.get("site");
        if (tab instanceof String tabId && site instanceof String siteName && !siteName.isEmpty()) {
            toolSites.record(caller.executionId(), caller.context().toolCallId(), siteName);
            runFrames.record(caller.browserKey(), caller.originExecution().treeRootId(), tabId, siteName);
        }
    }


    /** 플러그인 번호로 연결 칸 카드를 청한다. 브라우저를 열지 않으므로 스위치를 보지 않는다(스펙 DECISION60). */
    private Map<String, Object> byConnector(McpCaller caller, String connectorId, boolean then) {
        Map<String, Object> body;
        try {
            body = requests.connectPlugin(caller.user(), caller.originExecution().id(), connectorId, then);
        } catch (RuntimeException ex) {
            log.warn("service connect plugin failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return unavailable();
        }
        return answer(body);
    }


    private static Map<String, Object> answer(Map<String, Object> body) {
        String status = String.valueOf(body.get("status"));
        Map<String, Object> shown = new LinkedHashMap<>(body);
        shown.remove("tab_id");
        switch (status) {
            case BrowserLoginRequests.SITE_CHANGE_PENDING -> {
                shown.put("message", "대화에 사이트를 바꿀지 고르는 카드를 띄웠다. 사용자가 고를 때까지 연결이나 로그인을 다시 요청하지 않는다. " + NOT_DONE);
                return McpToolService.success(JSON.writeValueAsString(shown));
            }
            case ServiceConnectRequests.LOGIN_REQUESTED -> {
                shown.put("message", "대화에 로그인 카드를 띄웠다. " + (body.containsKey("code") ? BrowserShownCodes.TELL : "") + "사용자가 카드에서 로그인을 마치면 연결이 끝나고, 함께 부탁한 일이 있으면 이어 가라는 메시지가 온다. "
                    + "그 전에는 이 화면을 다시 읽거나 조작하지 않는다. 카드에서 로그인해 달라고 알리고 " + NOT_DONE);
                return McpToolService.success(JSON.writeValueAsString(shown));
            }
            case BrowserLoginRequests.SAVED_LOGIN -> {
                shown.put("message", "로그인 화면을 열었고 카드는 띄우지 않았다. " + BrowserLoginRequests.USE_SAVED
                    + " 로그인된 화면을 읽을 때 login_result 를 signed_in 으로 알리면 연결이 끝난다. 함께 부탁한 일이 있으면 그 화면에서 이어 가고, 없으면 짧게 맡길 일을 물어본다. "
                    + NOT_DONE);
                return McpToolService.success(JSON.writeValueAsString(shown));
            }
            case ServiceConnectRequests.NOT_LOGIN_PAGE -> {
                shown.put("message", "연 화면이 로그인 화면이 아니다. browser_page_read 로 지금 화면을 읽고, 이미 로그인돼 있으면 그렇다고 알린다. "
                    + "로그인 단추나 공식 로그인 주소를 찾으면 그 로그인 주소로 이 도구를 다시 부른다. 로그인을 확인하지 못했으면 " + NOT_DONE);
                return McpToolService.success(JSON.writeValueAsString(shown));
            }
            case ServiceConnectRequests.SCREEN_UNJUDGED -> {
                shown.put("message", "화면을 열었지만 로그인 화면인지 판단하지 못했다. browser_page_read 로 지금 화면을 읽고, 로그인 화면이면 browser_login_needed 를 바로 불러 로그인 카드를 띄운다. "
                    + "이미 로그인된 화면이면 로그인 주소를 열지 않고, 이미 로그인돼 있다고 알린 뒤 함께 부탁한 일을 그 화면에서 이어 간다. "
                    + "둘 다 아니면 로그인 단추나 공식 로그인 주소를 찾아 그 로그인 주소로 이 도구를 한 번만 다시 부르고, 또 판단하지 못하면 사용자에게 알린다. "
                    + (body.containsKey("code") ? BrowserShownCodes.TELL + "코드를 알리기 전에 로그인 카드부터 띄운다. " : "")
                    + "로그인을 확인하지 못했으면 " + NOT_DONE);
                return McpToolService.success(JSON.writeValueAsString(shown));
            }
            case ServiceConnectRequests.CONNECTION_REQUESTED -> {
                shown.put("message", "대화에 「" + body.get("title") + "」 연결 카드를 띄웠다. 사용자가 카드에서 연결을 마치면 연결이 끝나고, 함께 부탁한 일이 있으면 "
                    + "이어 가라는 메시지가 온다. 그 전에는 카드에서 연결해 달라고 알리고 " + NOT_DONE);
                return McpToolService.success(JSON.writeValueAsString(shown));
            }
            case ServiceConnectRequests.ALREADY_CONNECTED -> {
                shown.put("message", "「" + body.get("title") + "」 은 이미 연결돼 있다. 대화에 알림 줄을 남겼다. 그 플러그인 도구로 바로 일을 한다.");
                return McpToolService.success(JSON.writeValueAsString(shown));
            }
            case ServiceConnectRequests.PLUGIN_SITE -> {
                shown.put("message", "옮겨 간 주소는 " + body.get("title") + " 플러그인이 맡아 열었던 화면을 닫았다. link 로 연결을 안내한다. " + NOT_DONE);
                return McpToolService.success(JSON.writeValueAsString(shown));
            }
            default -> {
                shown.put("message", failureMessage(status));
                return McpToolService.jsonFailure(shown, next(status));
            }
        }
    }


    private static String failureMessage(String status) {
        return switch (status) {
            case ServiceConnectRequests.CLOSED -> "이 실행에서 띄운 연결 카드가 이미 닫혔다. " + NOT_DONE;
            case ServiceConnectRequests.NO_CONVERSATION -> "카드를 보일 대화가 없는 실행이라 연결하지 않았다.";
            case ServiceConnectRequests.BROWSER_STOPPED -> "브라우저가 꺼져 열지 못했다. 이 도구를 다시 부르면 브라우저가 켜진다.";
            case ServiceConnectRequests.UNKNOWN_CONNECTOR -> "그 번호의 플러그인이 없다. connector_list 로 번호를 확인한다.";
            case ServiceConnectRequests.OWN_SERVICE -> "옮겨 간 주소가 이 서비스의 화면이라 열었던 화면을 닫았다.";
            case ServiceConnectRequests.INVALID_URL -> "옮겨 간 주소가 공개 웹 주소가 아니라 열었던 화면을 닫았다.";
            default -> "지금 연결하지 못했다. " + NOT_DONE;
        };
    }


    private static ToolFailureText next(String status) {
        return ServiceConnectRequests.UNAVAILABLE.equals(status) || ServiceConnectRequests.BROWSER_STOPPED.equals(status)
            ? ToolFailureText.alternative(status, "잠시 뒤 한 번 더 부르고, 또 실패하면 사용자에게 알린다")
            : ToolFailureText.askUser(status);
    }


    private static Map<String, Object> invalidUrl() {
        return McpToolService.jsonFailure(Map.of("status", ServiceConnectRequests.INVALID_URL, "message",
            "http 나 https 의 공개 웹 주소만 연결할 수 있다. 그 서비스의 공식 웹 주소를 모르면 사용자에게 주소를 묻는다."),
            ToolFailureText.askUser(ServiceConnectRequests.INVALID_URL));
    }


    private static Map<String, Object> unavailable() {
        return McpToolService.jsonFailure(Map.of("status", ServiceConnectRequests.UNAVAILABLE, "message", "지금 연결을 시작하지 못했다. " + NOT_DONE),
            ToolFailureText.alternative(ServiceConnectRequests.UNAVAILABLE, "잠시 뒤 한 번 더 부르고, 또 실패하면 사용자에게 알린다"));
    }


    public Map<String, Object> definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("properties", Map.of(
            "url", Map.of("type", "string", "minLength", 1, "maxLength", McpBrowserTabTools.MAX_URL),
            "connector_id", Map.of("type", "string", "minLength", 1, "maxLength", MAX_CONNECTOR_ID),
            "then", Map.of("type", "boolean")));
        schema.put("oneOf", List.of(Map.of("required", List.of("url")), Map.of("required", List.of("connector_id"))));
        return Map.of("name", NAME, "description",
            "사용자가 서비스를 연결해 달라고 하면 이 도구로 연결을 시작한다. connector_list 에 있는 플러그인은 그 번호(connector_id)로 부르면 대화에 연결 카드를 띄운다"
                + "(이미 연결돼 있으면 카드 없이 알린다). 목록에 없는 서비스(「TimeTree 연결해 줘」)는 작업 지식에 로그인 화면까지 가는 길이 없을 때만 공식 웹 주소(url)로 부른다. 길이 있으면 브라우저 도구로 끝까지 가서 browser_login_needed 를 부른다. url 과 connector_id 는 하나만 준다. "
                + "연결과 함께 부탁한 일이 있거나(「연결하고 일정 보여 줘」) 앞 대화와 기억, 작업 지식으로 하려는 일이 분명하면 then 을 true 로 준다. 요청한 업체의 주소인지 확인한다. 어느 매장인지 모르거나 공용 앱 주소만 찾았으면 부르지 않고 그 매장의 주소를 먼저 묻는다. "
                + "주소를 플러그인이 맡는 사이트면 브라우저를 열지 않고 그 플러그인의 연결 카드를 띄운다(connection_requested). 아니면 「내 브라우저」 화면에서 열어 로그인 화면이면 "
                + "대화에 로그인 카드를 띄운다(login_requested). site_change_pending 이면 사용자가 사이트를 고를 때까지 기다린다. not_login_page 면 지금 화면을 읽어 로그인 주소로 다시 부른다. "
                + "screen_unjudged 면 지금 화면을 읽고 로그인 화면이면 browser_login_needed 를 바로 부르고, 이미 로그인된 화면이면 그 화면에서 일을 이어 간다. "
                + "saved_login 이면 카드 없이 저장한 로그인으로 직접 로그인한다. 아이디와 비밀번호를 묻거나 인자로 넣지 않는다. 카드가 떴으면 연결했다고 말하지 않는다. "
                + "isError 면 message 의 까닭을 알리고 link 가 있으면 그대로 마크다운 링크로 붙인다.",
            "inputSchema", schema);
    }
}
