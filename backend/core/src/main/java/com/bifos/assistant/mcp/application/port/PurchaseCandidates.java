package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import tools.jackson.databind.JsonNode;

/** 후보 제시와 조회 결과 보고만 받는다. 사용자의 선택과 금액 확인은 웹에서만 처리한다. */
public interface PurchaseCandidates {
    String OFFER = McpToolName.PURCHASE_CANDIDATES.wire();
    String REPORT = McpToolName.PURCHASE_PREVIEW_REPORT.wire();


    String receive(AgentExecution caller, JsonNode candidates);


    String report(AgentExecution caller, JsonNode conditions);
}
