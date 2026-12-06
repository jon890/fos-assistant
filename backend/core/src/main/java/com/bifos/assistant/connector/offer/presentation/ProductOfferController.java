package com.bifos.assistant.connector.offer.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.connector.offer.application.dto.OfferView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ErrorResponse;
import com.bifos.assistant.shared.web.OpensRun;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
    public OfferView choose(@PathVariable UUID offerId, @RequestBody OfferChoice choice) {
        return offers.choose(currentUser.require(), offerId, choice);
    }


    /** 취소는 turn 을 열지 않는다. */
    @PostMapping("/product-offers/{offerId}/cancel")
    public OfferView cancel(@PathVariable UUID offerId) {
        return offers.cancel(currentUser.require(), offerId);
    }


    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadableRequest() {
        return ResponseEntity.badRequest()
            .body(new ErrorResponse(ErrorCode.VALIDATION_FAILED.name(), "invalid product offer request"));
    }
}
