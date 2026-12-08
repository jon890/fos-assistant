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


    /**
     * 사람이 판매처 단추로 고른 카드다. 카드 번호가 없으면 그 대화에서 가장 최근에 고른 카드다.
     *
     * @param subtaskId 부른 실행의 하위 작업. 그 하위 작업의 실행이 띄운 카드만 돌려준다. null 이면 하위 작업이 아닌 실행이 띄운 카드만이다. 한 대화에 여러 일의
     * 카드가 살아 있어도 다른 일의 고르기를 잡지 않는다
     */
    Optional<Selected> find(Long userId, Long conversationId, UUID offerId, Long subtaskId, Instant now);


    boolean attach(Long userId, Selected selected, Long actionId, Instant now);


    Set<UUID> startedActions(Long userId, Long conversationId);


    record Selected(UUID publicId, Long conversationId, Long bindingId, Long actionId, String choice, Instant expiresAt) {
    }
}
