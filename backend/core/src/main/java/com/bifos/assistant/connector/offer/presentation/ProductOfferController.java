package com.bifos.assistant.connector.offer.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.common.ErrorResponse;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.shared.contract.common.PurchasePointsMode;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.web.OpensRun;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.connector.offer.domain.LastChoice.Selection;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * 상품 고르기 카드의 조회와 고르기, 취소다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」).
 *
 * <p>누구의 카드인지는 로그인에서만 정한다. 남의 카드와 남의 대화는 없는 것과 같은 응답이다.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ProductOfferController {
    private final ProductOffers offers;
    private final ConversationAccess conversations;
    private final CurrentUserProvider currentUser;


    /** 주소의 번호는 대화의 공개 식별자다. 주인의 대화가 아니면 다른 대화 경로와 같은 응답이다. */
    @GetMapping("/chat/conversations/{conversationId}/product-offers")
    public List<OfferView> list(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        return offers.list(user, conversations.requireOwnId(user, conversationId));
    }


    /** 본문에 금액을 받지 않는다. 서버가 카드 원문으로 다시 계산한다. */
    @OpensRun
    @PostMapping("/product-offers/{offerId}/choose")
    public OfferView choose(@PathVariable UUID offerId, @RequestBody OfferChoice choice,
        @RequestHeader(name = "X-Fos-Purchase-Approval", required = false) String purchaseApproval) {
        var user = currentUser.require();
        return "1".equals(purchaseApproval) ? offers.choose(user, offerId, choice, true) : offers.choose(user, offerId, choice);
    }


    @OpensRun
    @PostMapping("/product-offers/{offerId}/preview")
    public OfferView preview(@PathVariable UUID offerId, @RequestBody JsonNode body) {
        return offers.preview(currentUser.require(), offerId, revision(body), selection(body, false));
    }


    @OpensRun
    @PostMapping("/product-offers/{offerId}/commit-choice")
    public OfferView commitChoice(@PathVariable UUID offerId, @RequestBody JsonNode body) {
        var user = currentUser.require();
        var intent = body.path("intent");
        if (!intent.isString() || !Set.of("PREPARE", "BUY").contains(intent.stringValue())) {
            throw invalidPurchaseDecision();
        }
        return offers.commitChoice(user, offerId, revision(body), selection(body, true), ChoiceIntent.valueOf(intent.stringValue()));
    }


    @OpensRun
    @PostMapping("/product-offers/{offerId}/confirm-price")
    public OfferView confirmPrice(@PathVariable UUID offerId, @RequestBody JsonNode body) {
        var user = currentUser.require();
        if (!body.isObject() || body.size() != 2 || !body.path("accept").isBoolean()) {
            throw invalidPurchaseDecision();
        }
        return offers.confirmPrice(user, offerId, revision(body), body.get("accept").booleanValue());
    }


    private static long revision(JsonNode body) {
        var revision = body.path("revision");
        if (!revision.isIntegralNumber() || !revision.canConvertToLong() || revision.longValue() < 1) {
            throw invalidPurchaseDecision();
        }
        return revision.longValue();
    }


    private static Selection selection(JsonNode body, boolean committing) {
        var quantity = body.path("quantity");
        var points = body.path("pointsKrw");
        var card = body.path("cardId");
        if (!body.isObject() || !Set.of("revision", "candidateId", "optionIds", "quantity", "pointsKrw", "cardId", "intent").containsAll(body.propertyNames())
            || body.has("intent") != committing || !body.path("candidateId").isString() || !body.path("optionIds").isArray()
            || !quantity.isIntegralNumber() || !quantity.canConvertToInt() || !points.isIntegralNumber() || !points.canConvertToLong()
            || !card.isMissingNode() && (!card.isString() || card.stringValue().length() != 36)) {
            throw invalidPurchaseDecision();
        }
        List<String> ids = new ArrayList<>();
        for (var option : body.get("optionIds")) {
            if (!option.isString()) {
                throw invalidPurchaseDecision();
            }
            ids.add(option.stringValue());
        }
        try {
            return new Selection(body.get("candidateId").stringValue(), ids, quantity.intValue(), points.longValue(),
                card.isMissingNode() ? null : UUID.fromString(card.stringValue()));
        } catch (IllegalArgumentException ex) {
            throw invalidPurchaseDecision();
        }
    }


    @OpensRun
    @PostMapping("/product-offers/{offerId}/purchase-approval")
    public OfferView decidePurchase(@PathVariable UUID offerId, @RequestBody JsonNode body) {
        return offers.decidePurchase(currentUser.require(), offerId, purchaseDecision(body));
    }


    private static PurchaseApprovalDecision purchaseDecision(JsonNode body) {
        if (body == null || !body.isObject() || !Set.of("revision", "decision", "pointsMode", "cardId").containsAll(body.propertyNames())) {
            throw invalidPurchaseDecision();
        }
        var revision = body.path("revision");
        var decision = body.path("decision");
        var points = body.path("pointsMode");
        var card = body.path("cardId");
        if (!revision.isIntegralNumber() || !revision.canConvertToLong() || revision.longValue() < 1 || !decision.isString()
            || !points.isMissingNode() && !points.isString()
            || !card.isMissingNode() && !card.isNull() && (!card.isString() || card.stringValue().length() != 36)) {
            throw invalidPurchaseDecision();
        }
        try {
            return new PurchaseApprovalDecision(revision.longValue(), PurchaseApprovalDecision.Decision.valueOf(decision.stringValue()),
                points.isMissingNode() ? null : PurchasePointsMode.valueOf(points.stringValue()),
                card.isString() ? UUID.fromString(card.stringValue()) : null);
        } catch (IllegalArgumentException ex) {
            throw invalidPurchaseDecision();
        }
    }


    private static ApiException invalidPurchaseDecision() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "invalid purchase approval request");
    }


    /** 취소는 turn 을 열지 않는다. */
    @PostMapping("/product-offers/{offerId}/cancel")
    public OfferView cancel(@PathVariable UUID offerId) {
        return offers.cancel(currentUser.require(), offerId);
    }


    /** 시간이 지난 하위 작업 카드의 다시 찾기다. turn 을 열지 않는다. 그 하위 작업이 사용자 메시지 없이 다시 실행된다. */
    @PostMapping("/product-offers/{offerId}/retry")
    public OfferView retry(@PathVariable UUID offerId) {
        return offers.retry(currentUser.require(), offerId);
    }


    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadableRequest() {
        return ResponseEntity.badRequest()
            .body(ErrorCode.VALIDATION_FAILED.response("invalid product offer request"));
    }
}
