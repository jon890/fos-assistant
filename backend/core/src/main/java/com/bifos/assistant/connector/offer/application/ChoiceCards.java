package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.offer.domain.ChoiceConsent;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.offer.domain.LastChoice.Listing;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.ConsentState;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.shared.contract.common.ChoiceCombination;
import com.bifos.assistant.shared.contract.common.ChoiceConditions;
import com.bifos.assistant.shared.contract.common.ChoiceConsentState;
import com.bifos.assistant.shared.contract.common.ChoiceConsentView;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.shared.contract.common.ChoicePriceChange;
import com.bifos.assistant.shared.contract.common.ChoiceReward;
import com.bifos.assistant.shared.contract.common.ChoiceShowtimeChange;
import com.bifos.assistant.shared.contract.common.ChoiceStage;
import com.bifos.assistant.shared.contract.common.LastChoiceView;
import com.bifos.assistant.shared.contract.common.OfferCandidate;
import com.bifos.assistant.shared.contract.common.OfferComparison;
import com.bifos.assistant.shared.contract.common.OfferRecommendation;
import com.bifos.assistant.shared.contract.common.PurchaseCardChoice;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 카드 원문은 고정하고 조회와 선택은 별도 열에 봉인한다. 목록과 작업 재개에는 각자 필요한 값만 보낸다. */
@Component
@RequiredArgsConstructor
class ChoiceCards {
    /** 금액을 모르는 회차를 고른 답을 비서에게 넘기는 글이다. 새 카드의 승인을 받기 전에는 결제로 이어지지 않는다. */
    private static final String UNPRICED_PICKED = "사람이 이 회차를 골랐다. 결제 승인이 아니다. 일을 처음부터 다시 시작하거나 회차를 다시 묻지 않는다. 자리를 잡거나 결제하지 않고 이 회차의 빈자리와 금액을 읽는다. "
        + "purchase_candidates 에 이 회차를 후보로, 금액을 priceKrw 로, 좌석을 옵션으로, 수량을 세는 말을 quantityUnit 으로 다시 넣어 새 카드를 띄우고 사람의 승인을 기다린다. "
        + "그대로인 회차는 title, slotGroup, slotLabel 을 받은 값 그대로 넣고 없던 상영관만 뒤에 붙인다. "
        + "상영관 없이 골랐는데 같은 시각에 둘 이상이거나, 고른 상영관이 매진이고 같은 시각의 다른 상영관이 남았으면 대신 고르지 않고 모두 후보로 넣는다. 매진은 available=false 로, 모르는 금액은 priceKrw 를 비운다. "
        + "고른 회차가 다른 시각으로 옮겨졌거나 없어졌으면 읽지 못한 것이 아니다. 같은 영화, 극장, 날짜에서 지금 파는 회차를 실제 시각과 금액으로 넣어 새 카드를 띄우고, 어느 회차로 할지 ask_user 로 묻지 않는다. "
        + "넣을 회차가 하나도 없거나 읽지 못했으면 받은 offerId, revision, lookupId 로 purchase_preview_report 에 ready=false 와 failureReason 을 보고한다. 로그인 카드를 띄웠으면 보고하지 않고 로그인을 기다린다.";
    /** 합계나 결제수단을 다 읽지 못한 채 승인받은 구매를 비서에게 넘길 때 덧붙이는 글이다. */
    private static final String PARTLY_READ = "unread 는 승인할 때 모르던 값이다. 화면에서 보여도 금액이 고른 금액보다 크지 않으면 다시 묻지 않는다. "
        + "앞에서 멈춘 구매 단추를 이제 누른다. ";
    /** 합계를 다 읽지 못한 채 주문서 준비만 맡은 비서에게 덧붙이는 글이다. 구매를 승인받은 것이 아니라 바로 결제될 수 있는 단추는 누르지 않는다. */
    private static final String PREPARE_PARTLY_READ = " unread 는 카드에서 모르던 값이다. 누르면 바로 결제될 수 있거나 알 수 없는 단추는 누르지 않는다. "
        + "그 단추로만 주문서를 열 수 있으면 읽은 금액과, 누르면 바로 결제될 수 있어 주문서를 열지 못했다는 것을 알리고, 상품 화면에서 직접 주문하거나 결제까지 맡기려면 사 달라고 다시 부탁하면 된다고 알린 뒤 끝낸다.";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final TextCipher cipher;
    private final ApplicationEventPublisher events;


    /** @param consents 같은 하위 작업의 앞 카드에서 한 소식 받기 동의. 카드를 새로 만들어도 지우지 않는다 */
    LastChoice initialize(ProductOffer row, Listing listing, List<ChoiceConsent> consents) {
        var snapshot = cipher.seal(row.userId(), ProductOffers.aad(row), JSON.writeValueAsString(listing)).orElseThrow(CheckoutDrafts::unavailable);
        row.seal(snapshot.content(), snapshot.keyId());
        var choice = LastChoice.open(row.expiresAt()).withConsents(consents);
        save(row, choice);
        return choice;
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
        var sealed = seal(row, choice);
        row.sealCheckoutDraft(sealed.content(), sealed.keyId());
        ProductOfferIntakeService.publishAfterCommit(events, row);
    }


    /** 결제에 쓰지 않은 카드를 거둔다. 사용자가 다시 찾기를 누른 것이 아니라 누른 시각은 적지 않는다. 동의 기록은 남아 다음 카드가 이어받는다. */
    void release(ProductOffer row) {
        row.retry("{}");
        ProductOfferIntakeService.publishAfterCommit(events, row);
    }


    /** 닫힌 카드에도 쓴다. 동의 기록만 바꾼 선택을 받는다. */
    void saveConsents(ProductOffer row, LastChoice choice) {
        var sealed = seal(row, choice);
        row.sealChoiceConsents(sealed.content(), sealed.keyId());
        ProductOfferIntakeService.publishAfterCommit(events, row);
    }


    private SealedText seal(ProductOffer row, LastChoice choice) {
        return cipher.seal(row.userId(), CheckoutDrafts.aad(row), JSON.writeValueAsString(choice)).orElseThrow(CheckoutDrafts::unavailable);
    }


    LastChoiceView view(ProductOffer row, Listing listing, Instant now) {
        var choice = read(row);
        ChoiceStage stage = stage(row, choice, now);
        var selected = choice.selection();
        var terms = choice.terms();
        // 이전 코드가 확인하지 못한 금액을 계산해 저장한 미승인 카드도 금액을 숨긴다.
        var price = choice.intent() == null && terms != null && !choice.priceRead(listing) ? null : choice.current();
        var change = choice.change();
        boolean open = row.openAt(now);
        boolean confirm = stage == ChoiceStage.PRICE;
        return new LastChoiceView(stage, choice.revision(), choice.expiresAt(), ChoiceIntent.valueOf(listing.scope()),
            listing.candidates().stream().map(candidate -> JSON.convertValue(candidate, OfferCandidate.class)).toList(),
            listing.recommendation() == null ? null : JSON.convertValue(listing.recommendation(), OfferRecommendation.class),
            listing.comparisons().isEmpty() ? null : listing.comparisons().stream().map(comparison -> JSON.convertValue(comparison, OfferComparison.class)).toList(),
            selected == null ? listing.quantity() : selected.quantity(), listing.budgetKrw(), selected == null ? null : selected.candidateId(),
            selected == null ? List.of() : selected.optionIds(), open && choice.lookupId() != null,
            terms == null ? null : conditions(terms, price != null),
            selected == null ? 0L : points(selected, price), selected == null ? null : selected.cardId(), price == null ? null : price.orderTotalKrw(), charge(listing, choice, price),
            change == null ? null : new ChoicePriceChange(change.before().orderTotalKrw(), change.before().chargeKrw(), change.after().orderTotalKrw(), change.after().chargeKrw(),
                change.totalUnread() ? true : null),
            open || row.awaitingCheckout() && now.isBefore(row.expiresAt()) && now.isBefore(choice.expiresAt()), open && choice.selectable(listing), confirm, stage != ChoiceStage.CLOSED && row.actionId() == null, stage == ChoiceStage.EXPIRED && row.actionId() == null,
            listing.quantity(), choice.intent() == null ? null : true, consents(choice), listing.closedNote(), listing.quantityUnit(),
            choice.movedShowtime(listing).map(moved -> new ChoiceShowtimeChange(listing.picked().shown(), moved.shown())).orElse(null));
    }


    /** 금액을 숨기는 카드에는 그 합계로 확인한 적립과 기본값, 조합의 합계도 보내지 않는다. */
    private static ChoiceConditions conditions(LastChoice.Terms terms, boolean priced) {
        var preferred = priced ? terms.preferred() : null;
        return new ChoiceConditions(terms.shippingKrw(), terms.discountKrw(), terms.destination(), terms.pointsSupported(), terms.balanceKrw(), terms.usableKrw(),
            terms.cardsSupported(), terms.cards().stream().map(card -> new PurchaseCardChoice(card.id(), card.label())).toList(), terms.ready() && priced,
            terms.failureReason(),
            !priced || terms.rewards().isEmpty() ? null : terms.rewards().stream().map(reward -> JSON.convertValue(reward, ChoiceReward.class)).toList(),
            !priced || terms.combinations().isEmpty() ? null
                : terms.combinations().stream().map(row -> JSON.convertValue(row, ChoiceCombination.class)).toList(),
            preferred == null ? null : preferred.reason(), preferred == null || !preferred.leaveCardEmpty() ? null : true,
            preferred == null ? null : preferred.refusedPointsKrw(), preferred == null ? null : preferred.cardChanged());
    }


    /** 이미 소식을 받던 판매처는 새로 동의한 것이 아니라 보내지 않는다. */
    private static List<ChoiceConsentView> consents(LastChoice choice) {
        var shown = choice.consents().stream().filter(consent -> consent.state() != ConsentState.ALREADY)
            .map(consent -> new ChoiceConsentView(consent.id(), consent.store(), consent.coupon(), ChoiceConsentState.valueOf(consent.state().name()))).toList();
        return shown.isEmpty() ? null : shown;
    }


    private static long points(LastChoice.Selection item, LastChoice.Price price) {
        return price == null ? item.pointsKrw() : item.pointsFor(price.orderTotalKrw());
    }


    /** 구매를 맡기기 전에는 고른 카드와 포인트의 합계를 읽었을 때만 청구액을 보낸다. 다 읽지 못한 조건이면 읽은 금액이 승인할 금액이다. */
    private static Long charge(Listing listing, LastChoice choice, LastChoice.Price price) {
        if (price == null || choice.intent() != null || !"BUY".equals(listing.scope()) || !choice.terms().ready()) {
            return price == null ? null : price.chargeKrw();
        }
        long points = points(choice.selection(), price);
        return choice.terms().combinationOf(choice.selection().cardId(), points).map(LastChoice.Combination::orderTotalKrw)
            .map(total -> total - points).orElse(null);
    }


    static ChoiceStage stage(ProductOffer row, LastChoice choice, Instant now) {
        if (row.status() == OfferStatus.EXPIRED) {
            return ChoiceStage.EXPIRED;
        }
        if (row.status() != OfferStatus.OPEN && !row.awaitingCheckout() && !choice.reopening()) {
            return ChoiceStage.CLOSED;
        }
        // 이미 받은 거절은 기한이 지나도 남는다. 기한을 먼저 보면 이어 가는 비서에게 거절이 전해지지 않는다
        if (choice.change() != null && choice.change().declined()) {
            return ChoiceStage.DECLINED;
        }
        if (!now.isBefore(choice.expiresAt())) {
            return ChoiceStage.EXPIRED;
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


    /** 사람이 오른 금액을 거절한 카드인가. 거절해도 카드는 고른 상태로 남으며, 기한이 지난 뒤에도 거절한 카드다. */
    static boolean priceDeclined(ProductOffer row, LastChoice choice) {
        return row.status() == OfferStatus.CHOSEN && choice.change() != null && choice.change().declined();
    }


    /** 결제까지 맡긴 마지막 선택을 누른 시각이다. 그런 선택이 아니면 비어 있다. 시각을 남기지 않은 카드는 가장 이른 때로 두어 모든 질문이 그 뒤에 올라온 것이 된다. */
    static Optional<Instant> purchaseChosenAt(ProductOffer row, LastChoice choice) {
        return purchaseChosen(row, choice) ? Optional.of(Objects.requireNonNullElse(choice.chosenAt(), Instant.EPOCH)) : Optional.empty();
    }


    /** 사람이 결제까지 맡기는 마지막 선택을 마쳤는가. 주문서 준비만 맡긴 선택과 조건 조회는 아니다. */
    static boolean purchaseChosen(ProductOffer row, LastChoice choice) {
        return row.bindingId() == null && choice.lookupId() == null && "BUY".equals(choice.intent());
    }


    /** 기한과 사람의 응답 대기는 재개 입력을 만들기 전에 stage에서 확인한다. */
    private static String purchaseStart(ProductOffer row, LastChoice choice) {
        if (choice.reopening() && row.status() == OfferStatus.CHOSEN && row.actionId() != null && choice.approvedAt() != null
            && choice.orderCheck() != null && choice.orderCheck().absent()) {
            return "주문 내역과 결제 내역에 이 주문이 없음을 확인했다. 이번 실행에서는 현재 화면을 먼저 읽고 기존 승인으로 같은 주문서를 다시 준비한다. "
                + "승인한 주문과 조건이 같은지 확인한다. 진행할 수 없으면 제출하지 말고 막힌 이유를 agent_report로 보고한다. ";
        }
        return "사람이 마지막 선택을 마쳤다. ";
    }


    String resume(ProductOffer row, LastChoice choice) {
        var item = choice.selection();
        var listing = listing(row);
        var candidate = listing.candidate(item.candidateId());
        var data = JSON.createObjectNode();
        data.put("offerId", row.publicId().toString()).put("revision", choice.revision()).put("quantity", item.quantity())
            .put("title", candidate.title()).put("store", candidate.store()).put("url", candidate.url()).put("pointsKrw", points(item, choice.price()));
        data.set("options", JSON.valueToTree(choice.selectedOptions(listing)));
        if (candidate.showtime().isPresent()) {
            data.put("slotGroup", candidate.slotGroup()).put("slotLabel", candidate.slotLabel());
        }
        String instruction;
        if (choice.lookupId() != null) {
            data.put("lookupId", choice.lookupId().toString());
            if (Boolean.TRUE.equals(candidate.noShipping())) {
                data.put("noShipping", true);
            }
            if (choice.asked() != null) {
                data.put("card", choice.asked().label());
            }
            var unsettled = choice.consents().stream().filter(consent -> consent.state().unsettled()).toList();
            if (!unsettled.isEmpty()) {
                var consents = data.putArray("consents");
                unsettled.forEach(consent -> consents.addObject().put("consentId", consent.id().toString()).put("store", consent.store())
                    .put("coupon", consent.coupon()).put("state", consent.state().name()));
            }
            boolean buying = "BUY".equals(listing.scope());
            instruction = "결제나 포인트 사용 없이 이 구성의 조건만 읽고 purchase_preview_report로 보고한다. "
                + "읽지 못한 값은 주문서나 옵션 창을 여는 단추를 눌러 읽는다. 누르면 바로 결제될 수 있거나 알 수 없으면 "
                + (buying ? "구매 승인부터 받고, 승인받으면 누른다. " : "누르지 않고 읽은 금액과 수량만 보고한다. ")
                + "이 판매처에 광고 알림 동의만으로 받는 쿠폰이 있으면 도구 설명의 consent 순서대로 먼저 받는다. consents에 있는 동의는 화면에 단추가 남아 있어도 다시 시도하거나 누르지 않고, 결과만 확인해 그 번호로 갱신한다. "
                + "실제 주문 수량을 읽고, 확인한 옵션을 받은 options 이름에 대응시켜 보고한다. "
                + "선택과 일치하는지 확인하고 맞지 않으면 바로잡아 다시 읽는다. 실제 할인 전 상품 합계와 포인트 차감 전 주문 합계를 모두 읽어 후보 가격에서 할인 금액을 두 번 빼지 않는다. 읽지 못한 금액은 비우고 ready=false와 failureReason으로 보고한다. 로그인 카드를 띄웠으면 조건을 보고하지 않고 로그인을 기다린다."
                + (buying ? " 보고하기 전에 이번 요청과 기억에서 결제 카드 순서와 포인트 선호를 찾아 도구 설명대로 preferred를 정하고, 읽은 적립은 rewards로 보낸다. 카드나 포인트를 대화로 묻지 않는다. "
                    + "카드와 포인트마다 다른 할인과 합계는 도구 설명대로 combinations로 보낸다. 입력에 card가 있거나 pointsKrw가 0보다 크면 사람이 그 조합의 합계를 물은 것이니 그 카드와 포인트로 읽은 줄을 꼭 넣는다." : "");
            if (!candidate.priced()) {
                if (listing.quantityUnit() != null) {
                    data.put("quantityUnit", listing.quantityUnit());
                }
                instruction = UNPRICED_PICKED;
            }
        } else {
            data.put("intent", choice.intent()).put("orderTotalKrw", choice.price().orderTotalKrw()).put("chargeKrw", choice.price().chargeKrw());
            choice.terms().cards().stream().filter(card -> card.id().equals(item.cardId())).findFirst().ifPresent(card -> data.put("card", card.label()));
            data.put("destination", choice.terms().destination());
            // 다 읽지 못한 채 승인받은 카드다. 무엇을 몰랐는지는 비서가 보고한 까닭으로 알린다
            boolean partly = !choice.terms().ready();
            if (partly) {
                data.put("unread", Objects.requireNonNullElse(choice.terms().failureReason(), ""));
            }
            instruction = purchaseChosen(row, choice)
                ? purchaseStart(row, choice) + "상품과 판매처, 옵션, 수량, 배송지, 카드와 포인트를 주문서와 비교한다. "
                    + "표기가 달라도 같은 주문이면 진행한다. 명백히 다른 상품이나 옵션이면 제출하지 말고 사람에게 다시 묻는다. "
                    + "submission의 quantity는 실제 주문 수량, options는 화면 표기, matchedOptions는 실제 확인한 옵션을 받은 options 이름에 대응시킨 목록이다. "
                    + "선택한 조건에 맞추고 포인트는 새 합계까지만 쓴다. 금액이 바뀌면 알린다. 주문 합계나 청구액이 고른 금액보다 오르면 서버가 제출하지 않고 사람에게 다시 묻는다. 그때는 다시 누르지 않고 답을 기다린다. "
                    + (partly ? PARTLY_READ : "")
                    + "구매, 주문, 결제 단추는 바로 결제되는지 몰라도 browser_page_act에 purchase=true와 방금 읽은 submission을 넣어 한 번만 누른다. "
                    + "결과가 purchase_continues면 주문서나 옵션 창만 열린 것이다. 그때만 이어서 누른다. "
                    + "화면에서 인증 없는 즉시 결제로 판단할 때만 humanConfirms=false로 보낸다. 인증에서 확정하면 true, 모르면 생략한다. 일반 준비 동작으로는 결제를 제출하지 않는다."
                : "사람이 마지막 선택을 마쳤다. 같은 주문서만 준비한다. 주문하거나 결제를 제출하지 않는다." + (partly ? PREPARE_PARTLY_READ : "");
        }
        return instruction + "\n" + ExternalData.wrap(JSON.writeValueAsString(data));
    }
}
