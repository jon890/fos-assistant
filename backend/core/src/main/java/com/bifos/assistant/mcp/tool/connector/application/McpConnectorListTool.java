package com.bifos.assistant.mcp.tool.connector.application;

import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectorListing;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import com.bifos.assistant.shared.util.ToolFailureText;

/**
 * 사용자가 외부 서비스 연결을 부탁했을 때 플러그인 목록과 연결 화면 링크를 주는 읽기 도구다(스펙 service-concepts REQ5).
 *
 * <p>목록을 읽다 실패해도 turn 을 막지 않는다. 실패 결과로 「읽지 못했다」 와 안내할 주소를 돌려준다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpConnectorListTool {
    private final RunRetryBudget retries = new RunRetryBudget();
    public static final String NAME = "connector_list";
    static final ToolFailureText FAILED = ToolFailureText.alternative(
        "플러그인 목록을 읽지 못했다. 연결했다고 말하지 않는다.",
        "다른 방법이 없으니 /connections 링크로 외부 서비스 연결 화면을 안내하고 잠시 뒤 다시 해 달라고 알린다");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorListing listing;


    public Map<String, Object> list(McpCaller caller) {
        try {
            return McpToolService.success(JSON.writeValueAsString(listing.list(caller.user(), caller.originExecution().agentId())));
        } catch (RuntimeException ex) {
            log.warn("connector list failed executionId={} reason={}", caller.executionId(), ex.getClass().getSimpleName());
            if (McpToolService.temporaryFailure(ex)) {
                return McpToolService.retryFailure(retries, caller, "unavailable", "connector_list", "플러그인 목록을 읽지 못했다. 연결했다고 말하지 않는다.",
                    "목록을 한 번만 다시 읽고 또 실패하면 /connections 화면을 안내한다");
            }
            return McpToolService.failure(FAILED);
        }
    }


    public McpToolDeclaration declaration() {
        Map<String, Object> schema = new LinkedHashMap<>(
            Map.of("type", "object", "additionalProperties", false, "properties", Map.of(), "required", List.of()));
        return new McpToolDeclaration(NAME, "List plugins and their connection status when the user wants to connect one.",
            "사용자가 외부 서비스 연결을 부탁했을 때(「구글 캘린더 연결해 줘」) 부른다. 플러그인마다 id, title, connected(내 계정이 연결됐는가), "
                + "thisAgent(이 에이전트에 붙은 상태), reason(멈췄거나 붙지 않았거나 다른 에이전트에서 준비하는 까닭. 있을 때만), readyInMinutes(pending 이 늦어도 끝나기까지 남은 분. 모르면 빠진다), link(연결 화면 주소. 사용자가 직접 뗀 기능이면 다시 붙이는 에이전트 화면 주소)를 준다. "
                + "thisAgent 가 ready 면 지금 쓸 수 있다. pending 이면 서버가 붙이거나 반영하는 중이라 아직 쓸 수 없다. stopped 면 기다려도 붙지 않으므로 몇 분이라고 말하지 않고 reason 의 까닭과 link 를 알린다. none 이면 이 에이전트에 붙지 않았고 저절로 붙지도 않는다. reason 이 있으면 그 까닭과 거기 적힌 방법을 알리고 link 를 붙인다. "
                + "이 목록은 현재 제공하는 플러그인만 담는다. 예전 연결을 확인하려는 사용자에게는 /connections 에서 연결 기록을 찾도록 안내한다. "
                + "목록에 있는 서비스는 service_connect 를 그 id(connector_id)로 불러 대화에 연결 카드를 띄운다(이미 연결돼 있으면 카드 없이 알려 준다). 카드가 뜨지 않으면 link 를 그대로 마크다운 링크로 붙인다. 에이전트는 연결하지 못하므로 연결했다고 말하지 않는다. "
                + "사이트 연결을 부탁하면 그 서비스가 목록에 없어도 이어 간다. 사용자가 말한 업체나 서비스의 공식 웹 주소를 확인했을 때 service_connect 를 부른다. 어느 동네 매장인지 모르거나 같은 이름의 공용 앱만 찾았으면 먼저 해당 매장의 공식 주소를 묻는다. 브라우저를 쓸 수 없으면 결과의 까닭과 링크를 알리고, 링크가 없으면 /connections 를 붙인다.",
            schema,
            McpToolRule.RETRYABLE);
    }
}
