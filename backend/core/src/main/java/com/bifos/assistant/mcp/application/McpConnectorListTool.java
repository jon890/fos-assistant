package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.ConnectorListing;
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
    public static final String NAME = "connector_list";
    static final ToolFailureText FAILED = ToolFailureText.alternative(
        "플러그인 목록을 읽지 못했다. 연결했다고 말하지 않는다.",
        "다른 방법이 없으니 /connections 링크로 외부 서비스 연결 화면을 안내하고 잠시 뒤 다시 해 달라고 알린다");
    private static final String CATALOG_SCOPE =
        "이 목록은 지금 지원하는 플러그인만 담는다. 목록에 없는 플러그인은 지금 쓸 수 없다고 안내한다. "
            + "이전 연결 기록은 별개이며, 사용자가 이전에 연결했다고 하면 /connections 에서 기록을 확인하도록 안내한다.";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorListing listing;


    public Map<String, Object> list(McpCaller caller) {
        try {
            String catalog = JSON.writeValueAsString(listing.list(caller.user(), caller.originExecution().agentId()));
            return Map.of("isError", false, "content", List.of(
                Map.of("type", "text", "text", catalog), Map.of("type", "text", "text", CATALOG_SCOPE)));
        } catch (RuntimeException ex) {
            log.warn("connector list failed executionId={} reason={}", caller.executionId(), ex.getClass().getSimpleName());
            return McpToolService.failure(FAILED);
        }
    }


    public Map<String, Object> definition() {
        Map<String, Object> schema = new LinkedHashMap<>(
            Map.of("type", "object", "additionalProperties", false, "properties", Map.of(), "required", List.of()));
        return Map.of("name", NAME, "description",
            "사용자가 외부 서비스 연결을 부탁했을 때(「구글 캘린더 연결해 줘」) 부른다. 플러그인마다 id, title, connected(내 계정이 연결됐는가), "
                + "thisAgent(이 에이전트에 붙은 상태: none 안 붙음, ready 지금 쓸 수 있음, pending 반영을 기다림), link(연결 화면 주소)를 준다. "
                + CATALOG_SCOPE + " "
                + "목록에 있는 서비스는 service_connect 를 그 id(connector_id)로 불러 대화에 연결 카드를 띄운다(이미 연결돼 있으면 카드 없이 알려 준다). 카드가 뜨지 않으면 link 를 그대로 마크다운 링크로 붙인다. 에이전트는 연결하지 못하므로 연결했다고 말하지 않는다. "
                + "사용자가 목록에 없는 서비스의 연결을 부탁했고 사이트를 특정할 수 있으면 service_connect 를 그 공식 웹 주소로 부르고, 주소를 확실히 모르면 사용자에게 묻는다. 브라우저를 쓸 수 없으면 결과의 까닭과 링크를 알리고, 링크가 없으면 /connections 를 붙인다.",
            "inputSchema", schema);
    }
}
