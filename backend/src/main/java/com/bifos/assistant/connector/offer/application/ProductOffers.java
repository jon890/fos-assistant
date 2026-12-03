package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.action.application.ConnectorActionRoots;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorFinancialIntake;
import com.bifos.assistant.connector.approval.application.dto.OfferCheckout;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.connector.offer.application.dto.OfferView;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 상품 고르기 카드의 조회, 고르기, 취소다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」).
 *
 * <p>누구의 카드인지는 로그인에서만 정한다. 남의 카드는 없는 카드와 같은 응답이다. 카드 상태는 줄을 잠그고 {@code OPEN} 에서 한 번만
 * 바꾼다. 고르기는 그 판매처로 지금 주문서 준비를 불러 승인 카드를 연다. 준비가 실패하면 카드를 다시 열어 다시 고를 수 있게 한다.
 */
@Service
@RequiredArgsConstructor
public class ProductOffers {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ProductOfferRepository offers;
    private final ConversationAccess conversations;
    private final ConnectorActionRepository actions;
    private final ConnectorActionRoots roots;
    private final ConnectorFinancialIntake checkouts;
    private final TextCipher cipher;
    private final ApplicationEventPublisher events;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    /**
     * 그 대화의 카드를 만든 차례로 읽는다. 원문을 풀지 못한 카드는 빠진다.
     *
     * @param conversationId 주인인 것을 이미 확인한 대화의 번호
     */
    public List<OfferView> list(CurrentUser user, Long conversationId) {
        var read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        return read.execute(status -> {
            var found = offers.findByConversationIdAndUserIdOrderByIdAsc(conversationId, user.id());
            Map<Long, Long> rootOf = roots.ofExecutions(found.stream().map(ProductOffer::originExecutionId).toList());
            Map<Long, UUID> actionOf = actions.findAllById(found.stream().map(ProductOffer::actionId).filter(id -> id != null).toList())
                .stream().collect(Collectors.toMap(ConnectorAction::id, ConnectorAction::publicId));
            Instant now = clock.instant();
            return found.stream()
                .flatMap(offer -> snapshot(offer).map(snapshot -> view(offer, snapshot, now, rootOf.get(offer.originExecutionId()),
                    actionOf.get(offer.actionId()))).stream())
                .toList();
        });
    }


    /**
     * 판매처를 고른다. 금액은 서버가 카드 원문으로 다시 계산해 {@code choice} 에 적고, 그 판매처의 주문서 승인 카드를 연다.
     * 트랜잭션 밖에서 부른다.
     */
    public OfferView choose(CurrentUser user, UUID offerId, OfferChoice choice) {
        var tx = new TransactionTemplate(transactionManager);
        ProductOffer chosen = tx.execute(status -> {
            var offer = locked(user, offerId);
            Instant now = clock.instant();
            if (offer.status() == OfferStatus.OPEN && !offer.openAt(now)) {
                offer.expire();
                ProductOfferIntakeService.publishAfterCommit(events, offer);
                return null;
            }
            // 앞 고르기가 승인 카드를 열기 전에 끊긴 카드다. 새로 고른 값이 아니라 적어 둔 값으로 같은 승인 줄을 다시 연다.
            // 승인 줄의 중복 키가 카드 번호라 앞 고르기가 이미 만든 줄이 있으면 그 줄을 받는다.
            if (offer.awaitingCheckout()) {
                return offer;
            }
            requireOpen(offer, now);
            JsonNode snapshot = snapshot(offer).orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_OFFER_NOT_FOUND, "product offer unreadable"));
            JsonNode sellers = snapshot.get("sellers");
            if (choice.seller() < 0 || choice.seller() >= sellers.size()) {
                throw invalidChoice();
            }
            JsonNode seller = sellers.get(choice.seller());
            var priced = OfferSnapshot.price(seller, choice.options(), choice.quantity());
            if (priced == null) {
                throw invalidChoice();
            }
            ObjectNode written = JSON.createObjectNode()
                .put("seller", choice.seller())
                .put("store", seller.get("store").stringValue())
                .put("url", seller.get("url").stringValue())
                .put("quantity", choice.quantity())
                .put("total_krw", priced.totalKrw())
                // 고르기 시도마다 다른 표식이다. HTTP 를 기다리는 동안 다른 시도가 카드를 되돌리거나 새로 고르면, 늦게 끝난 시도는
                // 지금 적힌 시도가 자기 것일 때만 카드를 확정하거나 되돌린다.
                .put("attempt", UUID.randomUUID().toString());
            written.putArray("options").addAll(priced.labels().stream().map(JSON.getNodeFactory()::textNode).toList());
            offer.choose(JSON.writeValueAsString(written));
            ProductOfferIntakeService.publishAfterCommit(events, offer);
            return offer;
        });
        if (chosen == null) {
            throw new ApiException(ErrorCode.PRODUCT_OFFER_NOT_OPEN, "product offer expired");
        }
        JsonNode written = JSON.readTree(chosen.choice());
        Optional<OfferCheckout> checkout = checkouts.open(chosen.publicId(), chosen.originExecutionId(), chosen.bindingId(),
            written.get("url").stringValue(),
            written.get("options").valueStream().map(JsonNode::stringValue).toList(), written.get("quantity").intValue());
        tx.executeWithoutResult(status -> {
            var offer = locked(user, offerId);
            boolean current = offer.awaitingCheckout() && chosen.choice().equals(offer.choice());
            if (checkout.isPresent() && current) {
                offer.attach(checkout.get().actionId());
            } else if (checkout.isEmpty() && current) {
                offer.reopen();
            }
            ProductOfferIntakeService.publishAfterCommit(events, offer);
        });
        if (checkout.isEmpty()) {
            throw new ApiException(ErrorCode.PRODUCT_OFFER_PREPARE_FAILED, "product offer checkout unavailable");
        }
        return viewOf(user, offerId);
    }


    /** 카드를 취소한다. 승인 줄과 turn 을 만들지 않는다. */
    public OfferView cancel(CurrentUser user, UUID offerId) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var offer = locked(user, offerId);
            requireOpen(offer, clock.instant());
            offer.cancel();
            ProductOfferIntakeService.publishAfterCommit(events, offer);
        });
        return viewOf(user, offerId);
    }


    static String aad(ProductOffer offer) {
        return "product_offer:" + offer.id() + ":column:snapshot:user:" + offer.userId();
    }


    private OfferView viewOf(CurrentUser user, UUID offerId) {
        var read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        return read.execute(status -> {
            var offer = offers.findByPublicIdAndUserId(offerId, user.id()).orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_OFFER_NOT_FOUND, "product offer not found"));
            UUID action = offer.actionId() == null ? null : actions.findById(offer.actionId()).map(ConnectorAction::publicId).orElse(null);
            return view(offer, snapshot(offer).orElseThrow(), clock.instant(),
                roots.ofExecutions(List.of(offer.originExecutionId())).get(offer.originExecutionId()), action);
        });
    }


    /**
     * 카드 줄을 잠그고 읽는다. 카드가 뜬 대화가 지워졌으면 없는 카드와 같다. 대화 줄을 공유 잠금으로 함께 읽어 대화 삭제와 차례를 맞춘다.
     */
    private ProductOffer locked(CurrentUser user, UUID offerId) {
        var offer = offers.findByPublicIdAndUserIdForUpdate(offerId, user.id())
            .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_OFFER_NOT_FOUND, "product offer not found"));
        try {
            conversations.requireOwnForShare(user, offer.conversationId());
        } catch (ApiException ex) {
            throw new ApiException(ErrorCode.PRODUCT_OFFER_NOT_FOUND, "product offer not found");
        }
        return offer;
    }


    private static void requireOpen(ProductOffer offer, Instant now) {
        if (!offer.openAt(now)) {
            throw new ApiException(ErrorCode.PRODUCT_OFFER_NOT_OPEN, "product offer not open");
        }
    }


    private static ApiException invalidChoice() {
        return new ApiException(ErrorCode.PRODUCT_OFFER_INVALID_CHOICE, "product offer choice unavailable");
    }


    private Optional<JsonNode> snapshot(ProductOffer offer) {
        try {
            return cipher.open(offer.snapshotKeyId(), offer.userId(), aad(offer), offer.sealedSnapshot()).map(JSON::readTree);
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }


    private static OfferView view(ProductOffer offer, JsonNode snapshot, Instant now, Long root, UUID action) {
        return new OfferView(offer.publicId(), offer.statusAt(now).name(), offer.expiresAt(), root, snapshot,
            offer.choice() == null ? null : JSON.readTree(offer.choice()), action);
    }
}
