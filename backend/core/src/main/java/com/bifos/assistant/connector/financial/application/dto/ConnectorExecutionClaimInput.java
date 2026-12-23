package com.bifos.assistant.connector.financial.application.dto;

import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

/** strict 소비 함수를 통과한 요청이다. 출력과 로그에 원문을 노출하지 않는다. */
public record ConnectorExecutionClaimInput(
    String ticket, String tool, String argsSha256, Map<String, String> scope, @JsonInclude(JsonInclude.Include.NON_NULL) PurchasePaymentEvidence evidence) {
    public ConnectorExecutionClaimInput {
        scope = Map.copyOf(scope);
    }


    public ConnectorExecutionClaimInput(String ticket, String tool, String argsSha256, Map<String, String> scope) {
        this(ticket, tool, argsSha256, scope, null);
    }


    @Override
    public String toString() {
        return "ConnectorExecutionClaimInput[redacted]";
    }
}
