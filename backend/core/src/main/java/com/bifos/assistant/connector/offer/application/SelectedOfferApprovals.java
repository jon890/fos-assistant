package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.port.OfferApprovals;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
class SelectedOfferApprovals implements OfferApprovals {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ProductOfferRepository offers;
    private final ConnectorActionRepository actions;
    private final CheckoutDrafts drafts;


    @Override
    public Optional<String> preparePurchase(CurrentUser user, AgentExecution caller, UUID offerId, String stuck, boolean end) {
        if (offerId == null) {
            return Optional.empty();
        }
        return offers.findByPublicIdAndUserId(offerId, user.id())
            .filter(offer -> Objects.equals(offer.conversationId(), caller.conversationId()) && CheckoutDrafts.requested(offer))
            .map(offer -> drafts.resume(user, caller, offer, stuck, end));
    }


    @Override
    public Optional<String> suggestPurchase(CurrentUser user, AgentExecution caller, UUID offerId, String pointsMode, UUID card) {
        return offers.findByPublicIdAndUserId(offerId, user.id())
            .filter(offer -> Objects.equals(offer.conversationId(), caller.conversationId()) && CheckoutDrafts.requested(offer))
            .map(offer -> drafts.suggest(user, caller, offer.publicId(), pointsMode, card));
    }


    @Override
    public Optional<Selected> find(Long userId, Long conversationId, UUID offerId, Instant now) {
        var found = offerId == null
            ? offers.findFirstByUserIdAndConversationIdAndStatusAndActionIdIsNullAndExpiresAtAfterOrderByIdDesc(
                userId, conversationId, OfferStatus.CHOSEN, now)
            : offers.findByPublicIdAndUserId(offerId, userId).filter(offer -> conversationId.equals(offer.conversationId()));
        return found.filter(offer -> offer.status() == OfferStatus.CHOSEN).filter(SelectedOfferApprovals::directApproval)
            .map(offer -> new Selected(offer.publicId(), offer.conversationId(), offer.bindingId(), offer.actionId(),
                offer.choice(), offer.expiresAt()));
    }


    @Override
    public boolean attach(Long userId, Selected selected, Long actionId, Instant now) {
        return offers.findByPublicIdAndUserIdForUpdate(selected.publicId(), userId)
            .filter(offer -> offer.awaitingCheckout() && offer.expiresAt().isAfter(now)
                && Objects.equals(offer.conversationId(), selected.conversationId())
                && Objects.equals(offer.choice(), selected.choice()))
            .map(offer -> {
                offer.attach(actionId);
                return true;
            }).orElse(false);
    }


    @Override
    public Set<UUID> startedActions(Long userId, Long conversationId) {
        var ids = offers.findByConversationIdAndUserIdOrderByIdAsc(conversationId, userId).stream()
            .filter(offer -> offer.actionId() != null && directApproval(offer))
            .map(ProductOffer::actionId).toList();
        return ids.isEmpty() ? Set.of() : actions.findAllById(ids).stream().map(ConnectorAction::publicId).collect(Collectors.toSet());
    }


    private static boolean directApproval(ProductOffer offer) {
        return !CheckoutDrafts.requested(offer) && offer.choice() != null && JSON.readTree(offer.choice()).path("chosen_at").isString();
    }
}
