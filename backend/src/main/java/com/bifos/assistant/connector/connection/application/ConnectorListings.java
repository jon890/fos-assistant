package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.mcp.application.port.ConnectorListing;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * {@code connector_list} 가 돌려줄 플러그인 목록을 연결 화면의 카탈로그에서 만든다(스펙 service-concepts REQ5, DECISION22).
 *
 * <p>설명, 입력 칸, 도구 목록, 다른 에이전트의 바인딩은 넣지 않는다. 카탈로그에서 빠진 내 연결(쓸 수 없는 항목)도 넣지 않는다.
 * 링크는 그 서비스의 연결 화면이고 에이전트 번호를 붙이지 않는다. 연결을 마치면 전문 에이전트가 저절로 붙는다
 * (docs/features/chat/single-chat-ui/spec.md 의 DECISION54).
 */
@Service
@RequiredArgsConstructor
public class ConnectorListings implements ConnectorListing {
    static final String NONE = "none";
    static final String READY = "ready";
    static final String PENDING = "pending";

    private final ConnectorConnectionService connections;
    private final AgentService agents;


    @Override
    public List<Map<String, Object>> list(CurrentUser user, Long agentId) {
        Optional<Agent> agent = agentId == null ? Optional.empty() : agents.findById(agentId);
        String agentCode = agent.map(Agent::code).orElse(null);
        return connections.catalog(user).stream()
            .filter(ConnectorSummary::available)
            .map(summary -> item(summary, agentCode))
            .toList();
    }


    private static Map<String, Object> item(ConnectorSummary summary, String agentCode) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", summary.id());
        item.put("title", summary.title());
        item.put("connected", summary.myStatus() == ConnectionStatus.READY);
        item.put("thisAgent", bindingState(summary.bindings(), agentCode));
        item.put("link", "/connections/" + summary.id());
        return item;
    }


    /** 연결 화면의 「붙음」 과 「붙이는 중」 과 같은 나눔이다. 반영을 기다리는 바인딩은 아직 쓸 수 없다. */
    static String bindingState(List<BoundAgentSummary> bindings, String agentCode) {
        if (agentCode == null) {
            return NONE;
        }
        return bindings.stream()
            .filter(binding -> Objects.equals(binding.agentCode(), agentCode))
            .findFirst()
            .map(binding -> binding.status() == BindingStatus.READY && !binding.restartRequired() ? READY : PENDING)
            .orElse(NONE);
    }
}
