package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 모델이 읽은 조건은 비교에만 쓰며, 서버가 시도를 먼저 기록한 호출만 주문을 전송한다. */
public interface PurchaseSubmissions {
    record Order(UUID offerId, long revision, String product, String store, List<String> options, int quantity,
        long pointsKrw, String card, String destination, long orderTotalKrw, long chargeKrw, boolean humanConfirms) {
        public Order {
            options = List.copyOf(options);
            if (offerId == null || revision < 1 || product == null || store == null || quantity < 1 || pointsKrw < 0
                || chargeKrw < 0 || orderTotalKrw < chargeKrw || orderTotalKrw - chargeKrw != pointsKrw) {
                throw new IllegalArgumentException("invalid order");
            }
        }
    }

    record Claim(Long rootId, UUID attempt) {
    }


    Optional<Claim> claim(AgentExecution caller, Bound bound, Order order);


    void notSent(AgentExecution caller, Claim claim);


    void sent(AgentExecution caller, Claim claim, String verificationTab);
}
