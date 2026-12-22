package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.offer.domain.LastChoice.Listing;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.shared.contract.common.ChoiceConditions;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.shared.contract.common.ChoicePriceChange;
import com.bifos.assistant.shared.contract.common.ChoiceStage;
import com.bifos.assistant.shared.contract.common.LastChoiceView;
import com.bifos.assistant.shared.contract.common.OfferCandidate;
import com.bifos.assistant.shared.contract.common.OfferComparison;
import com.bifos.assistant.shared.contract.common.OfferRecommendation;
import com.bifos.assistant.shared.contract.common.PurchaseCardChoice;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 카드 원문은 고정하고 조회와 선택은 별도 열에 봉인한다. 목록과 작업 재개에는 각자 필요한 값만 보낸다. */
@Component
@RequiredArgsConstructor
class ChoiceCards {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final TextCipher cipher;
    private final ApplicationEventPublisher events;


    void initialize(ProductOffer row, Listing listing) {
        var snapshot = cipher.seal(row.userId(), ProductOffers.aad(row), JSON.writeValueAsString(listing)).orElseThrow(CheckoutDrafts::unavailable);
        row.seal(snapshot.content(), snapshot.keyId());
        save(row, LastChoice.open(row.expiresAt()));
    }


    Listing listing(ProductOffer row) {
        return cipher.open(row.snapshotKeyId(), row.userId(), ProductOffers.aad(row), row.sealedSnapshot())
            .map(text -> JSON.readValue(text, Listing.class)).orElseThrow(CheckoutDrafts::unavailable);
    }


    LastChoice read(ProductOffer row) {
        try {
            return cipher.open(row.checkoutDraftKeyId(), row.userId(), CheckoutDrafts.aad(row), row.sealedCheckoutDraft())
                .map(text -> JSON.readValue(text, LastChoice.class)).orElseThrow(CheckoutDrafts::unavailable);
        } catch (RuntimeException ex) {
            throw CheckoutDrafts.unavailable();
        }
    }


    void save(ProductOffer row, LastChoice choice) {
        var sealed = cipher.seal(row.userId(), CheckoutDrafts.aad(row), JSON.writeValueAsString(choice)).orElseThrow(CheckoutDrafts::unavailable);
        row.sealCheckoutDraft(sealed.content(), sealed.keyId());
        ProductOfferIntakeService.publishAfterCommit(events, row);
    }


    LastChoiceView view(ProductOffer row, Listing listing, Instant now) {
        var choice = read(row);
        ChoiceStage stage = stage(row, choice, now);
        var selected = choice.selection();
        var terms = choice.terms();
        // 이전 코드가 확인하지 못한 금액을 계산해 저장한 미승인 카드도 금액을 숨긴다.
        var price = choice.intent() == null && terms != null
            && (!terms.completeTotal() || !choice.matchesConfiguration(listing, terms.quantity(), terms.options())) ? null : choice.price();
        var change = choice.change();
        boolean open = row.openAt(now);
        boolean confirm = stage == ChoiceStage.PRICE;
        return new LastChoiceView(stage, choice.revision(), choice.expiresAt(), ChoiceIntent.valueOf(listing.scope()),
            listing.candidates().stream().map(candidate -> JSON.convertValue(candidate, OfferCandidate.class)).toList(),
            listing.recommendation() == null ? null : JSON.convertValue(listing.recommendation(), OfferRecommendation.class),
            listing.comparisons().isEmpty() ? null : listing.comparisons().stream().map(comparison -> JSON.convertValue(comparison, OfferComparison.class)).toList(),
            selected == null ? listing.quantity() : selected.quantity(), listing.budgetKrw(), selected == null ? null : selected.candidateId(),
            selected == null ? List.of() : selected.optionIds(), open && choice.lookupId() != null,
            terms == null ? null : new ChoiceConditions(terms.shippingKrw(), terms.discountKrw(), terms.destination(), terms.pointsSupported(),
                terms.balanceKrw(), terms.usableKrw(), terms.cardsSupported(), terms.cards().stream().map(card -> new PurchaseCardChoice(card.id(), card.label())).toList(), terms.ready() && price != null, terms.failureReason()),
            selected == null ? 0L : points(selected, price), selected == null ? null : selected.cardId(), price == null ? null : price.orderTotalKrw(), price == null ? null : price.chargeKrw(),
            change == null ? null : new ChoicePriceChange(change.before().orderTotalKrw(), change.before().chargeKrw(), change.after().orderTotalKrw(), change.after().chargeKrw()),
            open || row.awaitingCheckout() && now.isBefore(row.expiresAt()) && now.isBefore(choice.expiresAt()), open && choice.selectable(listing), confirm, stage != ChoiceStage.CLOSED && row.actionId() == null, stage == ChoiceStage.EXPIRED && row.actionId() == null);
    }


    private static long points(LastChoice.Selection item, LastChoice.Price price) {
        return price == null ? item.pointsKrw() : item.pointsFor(price.orderTotalKrw());
    }


    static ChoiceStage stage(ProductOffer row, LastChoice choice, Instant now) {
        if (row.status() == OfferStatus.EXPIRED) {
            return ChoiceStage.EXPIRED;
        }
        if (row.status() != OfferStatus.OPEN && !row.awaitingCheckout() && !choice.reopening()) {
            return ChoiceStage.CLOSED;
        }
        if (!now.isBefore(choice.expiresAt())) {
            return ChoiceStage.EXPIRED;
        }
        if (choice.change() != null && choice.change().declined()) {
            return ChoiceStage.DECLINED;
        }
        if (choice.change() != null && choice.change().pending()) {
            return ChoiceStage.PRICE;
        }
        if (choice.intent() != null) {
            return ChoiceStage.CHOSEN;
        }
        if (choice.lookupId() != null) {
            return ChoiceStage.READING;
        }
        if (choice.terms() != null) {
            return ChoiceStage.READY;
        }
        return choice.selection() == null ? ChoiceStage.CANDIDATES : ChoiceStage.OPTIONS;
    }


    String resume(ProductOffer row, LastChoice choice) {
        var item = choice.selection();
        var listing = listing(row);
        var candidate = listing.candidate(item.candidateId());
        var data = JSON.createObjectNode();
        data.put("offerId", row.publicId().toString()).put("revision", choice.revision()).put("quantity", item.quantity())
            .put("title", candidate.title()).put("store", candidate.store()).put("url", candidate.url()).put("pointsKrw", points(item, choice.price()));
        data.set("options", JSON.valueToTree(choice.selectedOptions(listing)));
        String instruction;
        if (choice.lookupId() != null) {
            data.put("lookupId", choice.lookupId().toString());
            instruction = "결제나 포인트 사용 없이 이 구성의 조건만 읽고 purchase_preview_report로 보고한다. 실제 주문 수량을 읽고, 확인한 옵션을 받은 options 이름에 대응시켜 보고한다. "
                + "선택과 일치하는지 확인하고 맞지 않으면 바로잡아 다시 읽는다. 실제 할인 전 상품 합계와 포인트 차감 전 주문 합계를 모두 읽어 후보 가격에서 할인 금액을 두 번 빼지 않는다. 읽지 못한 금액은 비우고 ready=false와 failureReason으로 보고한다.";
        } else {
            data.put("intent", choice.intent()).put("orderTotalKrw", choice.price().orderTotalKrw()).put("chargeKrw", choice.price().chargeKrw());
            choice.terms().cards().stream().filter(card -> card.id().equals(item.cardId())).findFirst().ifPresent(card -> data.put("card", card.label()));
            data.put("destination", choice.terms().destination());
            instruction = row.bindingId() == null && "BUY".equals(choice.intent())
                ? "사람이 마지막 선택을 마쳤다. 상품과 판매처, 옵션, 수량, 배송지, 카드와 포인트를 주문서와 비교한다. "
                    + "표기가 달라도 같은 주문이면 진행한다. 명백히 다른 상품이나 옵션이면 제출하지 말고 사람에게 다시 묻는다. "
                    + "submission의 quantity는 실제 주문 수량, options는 화면 표기, matchedOptions는 실제 확인한 옵션을 받은 options 이름에 대응시킨 목록이다. "
                    + "선택한 조건에 맞추고 포인트는 새 합계까지만 쓴다. 금액이 바뀌면 알린다. "
                    + "browser_page_act에 purchase=true와 방금 읽은 submission을 넣어 한 번만 누른다. "
                    + "화면에서 인증 없는 즉시 결제로 판단할 때만 humanConfirms=false로 보낸다. 인증에서 확정하면 true, 모르면 생략한다. 일반 준비 동작으로는 결제를 제출하지 않는다."
                : "사람이 마지막 선택을 마쳤다. 같은 주문서만 준비한다. 주문하거나 결제를 제출하지 않는다.";
        }
        return instruction + "\n" + ExternalData.wrap(JSON.writeValueAsString(data));
    }
}
