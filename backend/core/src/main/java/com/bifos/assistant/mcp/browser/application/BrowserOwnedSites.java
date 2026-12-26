package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.Map;
import com.bifos.assistant.browser.domain.OwnedSite;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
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
    private final RunRetryBudget retries = new RunRetryBudget();
    private static final String STATUS = ServiceConnectRequests.PLUGIN_SITE;
    private final ConnectorSiteOwners owners;
    private final ServiceConnectRequests requests;
    private final McpBrowserTabDefinitions resources;


    /** 그 주소를 플러그인이 맡으면 도구 결과를, 맡지 않으면 빈 값을 준다. */
    public Optional<Map<String, Object>> refusal(McpCaller caller, String url) {
        Optional<SiteOwner> owner;
        try {
            owner = owners.owner(caller.user(), url);
        } catch (RuntimeException ex) {
            log.warn("browser owned site lookup failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.of(unavailable());
        }
        return owner.map(found -> answer(caller, found));
    }


    /**
     * 브라우저 서비스에 보낼 맡는 사이트 목록이다. 구하지 못하면 빈 값이고 부르는 쪽은 서비스에 보내지 않고 {@link #listUnavailable()} 로 끝낸다.
     */
    public Optional<List<OwnedSite>> sites(McpCaller caller) {
        try {
            return Optional.of(owners.sites());
        } catch (RuntimeException ex) {
            log.warn("browser owned site list failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    public Map<String, Object> listUnavailable() {
        return unavailable();
    }


    /**
     * 서비스가 지금 화면을 플러그인이 맡는 사이트로 거절했을 때의 도구 결과다. 그 플러그인을 카탈로그에서 다시 찾아 요청자의 연결 상태로 안내를 만든다. 찾지 못하면 내용을 주지
     * 않고 확인하지 못했다고 답한다.
     */
    public Map<String, Object> refusalFor(McpCaller caller, String connectorId) {
        Optional<SiteOwner> owner;
        try {
            owner = owners.byId(caller.user(), connectorId);
        } catch (RuntimeException ex) {
            log.warn("browser owned site lookup failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return unavailable();
        }
        return owner.map(found -> answer(caller, found)).orElseGet(this::unavailable);
    }


    /**
     * 읽은 결과가 플러그인이 맡는 사이트의 것이면 거절을 채우고 참이다. 나중에 조회한 탭 주소가 아니라 읽기가 실행된 문서의 사이트로 판정한다. 사이트를 알 수 없거나
     * 맡는지 확인하지 못하면 결과를 버린다.
     */
    public boolean refuseRead(McpCaller caller, PageRead read, Map<String, Object> failure) {
        String site = read.site();
        if (site == null || site.isBlank()) {
            failure.putAll(unavailable());
            return true;
        }
        Optional<Map<String, Object>> owned = refusal(caller, "https://" + site + "/");
        owned.ifPresent(failure::putAll);
        return owned.isPresent();
    }


    private Map<String, Object> unavailable() {
        return McpToolService.jsonFailure(Map.of("status", "unavailable", "message", resources.text(BrowserToolText.PLUGIN_SITE_UNAVAILABLE_MESSAGE)),
            ToolFailureText.alternative("unavailable", resources.text(BrowserToolText.UNAVAILABLE_NEXT)));
    }


    /** 누르기가 링크 목적지를 판정할 때 쓴다. 맡는지 알 수 없으면 맡는 것으로 본다. */
    public Predicate<String> owns(McpCaller caller) {
        return url -> {
            try {
                return owners.owner(caller.user(), url).isPresent();
            } catch (RuntimeException ex) {
                return true;
            }
        };
    }


    private Map<String, Object> answer(McpCaller caller, SiteOwner owner) {
        if (owner.isOwnService()) {
            return ownService(resources);
        }
        return owner.connected() ? connected(owner) : needsConnection(caller, owner);
    }


    /** 이 서비스의 화면을 거절하는 글이다. 연결할 플러그인이 아니므로 카드를 띄우지 않는다. */
    static Map<String, Object> ownService(McpBrowserTabDefinitions resources) {
        return McpToolService.jsonFailure(
            Map.of("status", ServiceConnectRequests.OWN_SERVICE, "message", resources.text(BrowserToolText.OWN_SERVICE_MESSAGE)),
            ToolFailureText.alternative(ServiceConnectRequests.OWN_SERVICE, resources.text(BrowserToolText.OWN_SERVICE_NEXT)));
    }


    private Map<String, Object> connected(SiteOwner owner) {
        Map<String, Object> body = body(owner, true);
        body.put("message", resources.text(BrowserToolText.PLUGIN_SITE_CONNECTED_MESSAGE, owner.title()));
        return McpToolService.jsonFailure(body, ToolFailureText.alternative(STATUS, resources.text(BrowserToolText.PLUGIN_SITE_CONNECTED_NEXT, owner.title())));
    }


    private Map<String, Object> needsConnection(McpCaller caller, SiteOwner owner) {
        Map<String, Object> body = body(owner, false);
        String card;
        try {
            card = String.valueOf(requests.connectPlugin(caller.user(), caller.originExecution().id(), owner.connectorId(), true).get("status"));
        } catch (RuntimeException ex) {
            log.warn("browser owned site card failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            card = McpToolService.temporaryFailure(ex) ? ServiceConnectRequests.UNAVAILABLE : "";
        }
        if (ServiceConnectRequests.UNAVAILABLE.equals(card)) {
            boolean retry = retries.take(caller.executionId(), "connection_card");
            String message = retry ? "플러그인 연결 카드를 요청하지 못했다."
                : resources.text(BrowserToolText.PLUGIN_SITE_CARD_FAILED_MESSAGE, owner.title());
            ToolFailureText next = retry
                ? ToolFailureText.alternative(STATUS, "service_connect 의 connector_id 에 connector 값을 넣어 한 번만 다시 요청한다. 브라우저로 직접 열지 않는다")
                : ToolFailureText.askUser(STATUS);
            return McpToolService.retryResult(body, retry, "connection_card", message, next);
        }
        boolean shown = ServiceConnectRequests.CONNECTION_REQUESTED.equals(card);
        body.put("message", resources.text(shown ? BrowserToolText.PLUGIN_SITE_CARD_SHOWN_MESSAGE : BrowserToolText.PLUGIN_SITE_CARD_FAILED_MESSAGE, owner.title()));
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
