package com.bifos.assistant.connector.approval.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** 판매처 단추가 남긴 승인을 읽고, 시작한 실행과 같은 트랜잭션에서 카드에 잇는다. */
public interface OfferApprovals {
    default Optional<String> preparePurchase(CurrentUser user, AgentExecution caller, UUID offerId, String stuck, boolean end) {
        return Optional.empty();
    }


    default Optional<String> suggestPurchase(CurrentUser user, AgentExecution caller, UUID offerId, String pointsMode, UUID card) {
        return Optional.empty();
    }


    Optional<Selected> find(Long userId, Long conversationId, UUID offerId, Instant now);


    boolean attach(Long userId, Selected selected, Long actionId, Instant now);


    Set<UUID> startedActions(Long userId, Long conversationId);


    record Selected(UUID publicId, Long conversationId, Long bindingId, Long actionId, String choice, Instant expiresAt) {
    }
}
