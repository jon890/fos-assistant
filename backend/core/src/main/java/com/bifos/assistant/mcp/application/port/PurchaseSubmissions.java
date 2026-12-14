package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 주문서와 선택은 모델이 비교한다. 서버가 보고받은 조건과 시도를 먼저 기록한 호출만 주문을 전송한다. */
public interface PurchaseSubmissions {
    record Order(UUID offerId, long revision, String product, String store, List<String> options, int quantity,
        long pointsKrw, String card, String destination, long orderTotalKrw, long chargeKrw, Boolean humanConfirms) {
        public Order {
            options = List.copyOf(options);
            if (offerId == null || revision < 1 || product == null || store == null || quantity < 1 || pointsKrw < 0
                || chargeKrw < 0 || orderTotalKrw < chargeKrw) {
                throw new IllegalArgumentException("invalid order");
            }
            pointsKrw = Math.min(pointsKrw, orderTotalKrw);
        }
    }

    record Claim(Long rootId, UUID attempt) {
    }


    Optional<Claim> claim(AgentExecution caller, Bound bound, Order order);


    void notSent(AgentExecution caller, Claim claim);


    void sent(AgentExecution caller, Claim claim, String verificationTab);
}
