package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 브라우저 도구가 열거나 읽으려는 주소를 플러그인이 맡으면 거절한다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 맡는 사이트」).
 *
 * <p>연결이 있으면 그 플러그인 도구로 하라고 알리고, 연결이 없거나 쓸 수 없으면 Control Plane 이 그 플러그인의 연결 칸 카드를 {@code then} 참으로 직접 띄운다.
 * 맡는지 판정하지 못하면 열거나 읽지 않는다. 실패 글에 주소를 넣지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserOwnedSites {
    private static final String STATUS = ServiceConnectRequests.PLUGIN_SITE;
    private final ConnectorSiteOwners owners;
    private final ServiceConnectRequests requests;


    /** 그 주소를 플러그인이 맡으면 도구 결과를, 맡지 않으면 빈 값을 준다. */
    public Optional<Map<String, Object>> refusal(McpCaller caller, String url) {
        Optional<SiteOwner> owner;
        try {
            owner = owners.owner(caller.user(), url);
        } catch (RuntimeException ex) {
            log.warn("browser owned site lookup failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.of(McpToolService.jsonFailure(Map.of("status", "unavailable", "message", "맡는 사이트인지 확인하지 못해 열지 않았다."),
                ToolFailureText.alternative("unavailable", "잠시 뒤 한 번 더 부르고, 또 실패하면 사용자에게 알린다")));
        }
        return owner.map(found -> found.connected() ? connected(found) : needsConnection(caller, found));
    }


    private static Map<String, Object> connected(SiteOwner owner) {
        Map<String, Object> body = body(owner, true);
        body.put("message", "이 사이트는 " + owner.title() + " 플러그인으로 한다. 이미 연결돼 있으니 그 플러그인 도구로 일을 한다. 브라우저로 열거나 읽지 않았다.");
        return McpToolService.jsonFailure(body, ToolFailureText.alternative(STATUS, owner.title() + " 플러그인 도구로 일을 한다"));
    }


    private Map<String, Object> needsConnection(McpCaller caller, SiteOwner owner) {
        Map<String, Object> body = body(owner, false);
        String card;
        try {
            card = String.valueOf(requests.connectPlugin(caller.user(), caller.originExecution().id(), owner.connectorId(), true).get("status"));
        } catch (RuntimeException ex) {
            log.warn("browser owned site card failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            card = ServiceConnectRequests.UNAVAILABLE;
        }
        boolean shown = ServiceConnectRequests.CONNECTION_REQUESTED.equals(card);
        body.put("message", "이 사이트는 " + owner.title() + " 플러그인으로 한다. 브라우저로 열거나 읽지 않았다. "
            + (shown ? "대화에 연결 카드를 띄웠다. 사용자가 카드에서 연결하면 일을 이어 간다. 연결했다고 말하지 않는다."
                : "연결 카드를 띄우지 못했다. link 를 그대로 마크다운 링크로 붙여 그 화면에서 연결하라고 안내한다."));
        return McpToolService.jsonFailure(body, ToolFailureText.askUser(STATUS));
    }


    private static Map<String, Object> body(SiteOwner owner, boolean connected) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", STATUS);
        body.put("connector", owner.connectorId());
        body.put("title", owner.title());
        body.put("connected", connected);
        body.put("link", owner.link());
        return body;
    }
}
