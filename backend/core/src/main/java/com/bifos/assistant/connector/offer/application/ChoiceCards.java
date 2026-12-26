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
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 구매 승인은 이미 받았으므로 결제 수단만 묻는다. */
    private static final String ASK_METHOD = "ask_user 로 결제 수단만 묻는다. 구매와 금액은 이미 승인받았으므로 다시 묻지 않는다. ";
    private static final String METHOD_CHOSEN = "결제 수단은 card 로 고른다. 화면에 그 수단이 없으면 다른 수단으로 바꾸지 말고 " + ASK_METHOD;
    private static final String METHOD_LATER = "사람은 결제 수단을 결제 화면에서 정하기로 했다. 결제 화면에 나온 수단을 읽고 이번 요청이나 기억에서 사용자가 정한 수단이 있으면 그것을 고른다. "
        + "없으면 사이트가 미리 골라 둔 수단을 쓰지 말고 " + ASK_METHOD + "submission 의 card 에는 실제로 고른 수단을 적는다. ";
    private static final String PAY_APP = "간편결제 앱으로 결제하면 제출하기 전에 browser_payment_identity 를 인자 없이 불러 본인 정보를 준비한다. "
        + "제출로 열린 결제 창이 휴대폰 번호나 생년월일을 물으면 그 도구에 칸과 요청 단추를 적어 부르고, 그 창의 필수 약관은 agree 에 함께 적는다. 다른 인증이 있으면 handoff=true 로 넘긴다. ";
    /** 결제하려면 어차피 필요한 약관은 구매 승인에 들어 있다(사용자 결정 2026-12-24). 무엇이 필수인지는 모델이 화면을 보고 판단한다. */
    private static final String TERMS = "이 주문을 결제하는 데 꼭 필요한 필수 약관은 묻지 않고 체크 칸을 켜고 이어 간다. 마케팅과 소식 받기, 혜택을 위한 제3자 제공 같은 선택 동의, "
        + "새 가입, 구독, 자동 결제 등록, 금액이 늘어나는 동의는 켜지 않는다. 전체 동의에 그런 것이 섞여 있으면 필수 항목만 하나씩 켠다. 켠 약관 이름은 결과에 적어 사용자에게 알린다. ";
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
        var price = choice.intent() == null && terms != null
            && (!terms.completeTotal() || !choice.matchesConfiguration(listing, terms.quantity(), terms.options())) ? null : choice.current();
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
            change == null ? null : new ChoicePriceChange(change.before().orderTotalKrw(), change.before().chargeKrw(), change.after().orderTotalKrw(), change.after().chargeKrw()),
            open || row.awaitingCheckout() && now.isBefore(row.expiresAt()) && now.isBefore(choice.expiresAt()), open && choice.selectable(listing), confirm, stage != ChoiceStage.CLOSED && row.actionId() == null, stage == ChoiceStage.EXPIRED && row.actionId() == null,
            listing.quantity(), choice.intent() == null ? null : true, consents(choice), listing.closedNote());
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
            preferred == null ? null : preferred.refusedPointsKrw());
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


    /** 구매를 맡기기 전에는 고른 카드와 포인트의 합계를 읽었을 때만 청구액을 보낸다. */
    private static Long charge(Listing listing, LastChoice choice, LastChoice.Price price) {
        if (price == null || choice.intent() != null || !"BUY".equals(listing.scope())) {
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
            instruction = "결제나 포인트 사용 없이 이 구성의 조건만 읽고 purchase_preview_report로 보고한다. "
                + "주문서를 열기 전에 purchase_preview_report 설명을 읽고, 바로 주문될 수 있거나 그런지 구분할 수 없는 단추와 링크는 누르지 않는다. "
                + "이 판매처에 광고 알림 동의만으로 받는 쿠폰이 있으면 도구 설명의 consent 순서대로 먼저 받는다. consents에 있는 동의는 화면에 단추가 남아 있어도 다시 시도하거나 누르지 않고, 결과만 확인해 그 번호로 갱신한다. "
                + "실제 주문 수량을 읽고, 확인한 옵션을 받은 options 이름에 대응시켜 보고한다. "
                + "선택과 일치하는지 확인하고 맞지 않으면 바로잡아 다시 읽는다. 실제 할인 전 상품 합계와 포인트 차감 전 주문 합계를 모두 읽어 후보 가격에서 할인 금액을 두 번 빼지 않는다. 읽지 못한 금액은 비우고 ready=false와 failureReason으로 보고한다. 로그인 카드를 띄웠으면 조건을 보고하지 않고 로그인을 기다린다."
                + ("BUY".equals(listing.scope()) ? " 보고하기 전에 이번 요청과 기억에서 결제 카드 순서와 포인트 선호를 찾아 도구 설명대로 preferred를 정하고, 읽은 적립은 rewards로 보낸다. 카드나 포인트를 대화로 묻지 않는다. "
                    + "카드와 포인트마다 다른 할인과 합계는 도구 설명대로 combinations로 보낸다. 입력에 card가 있거나 pointsKrw가 0보다 크면 사람이 그 조합의 합계를 물은 것이니 그 카드와 포인트로 읽은 줄을 꼭 넣는다." : "");
        } else {
            data.put("intent", choice.intent()).put("orderTotalKrw", choice.price().orderTotalKrw()).put("chargeKrw", choice.price().chargeKrw());
            var card = choice.terms().cards().stream().filter(method -> method.id().equals(item.cardId())).findFirst();
            card.ifPresent(method -> data.put("card", method.label()));
            data.put("destination", choice.terms().destination());
            instruction = purchaseChosen(row, choice)
                ? "사람이 마지막 선택을 마쳤다. 상품과 판매처, 옵션, 수량, 배송지, 카드와 포인트를 주문서와 비교한다. "
                    + "표기가 달라도 같은 주문이면 진행한다. 명백히 다른 상품이나 옵션이면 제출하지 말고 사람에게 다시 묻는다. "
                    + "submission의 quantity는 실제 주문 수량, options는 화면 표기, matchedOptions는 실제 확인한 옵션을 받은 options 이름에 대응시킨 목록이다. "
                    + "선택한 조건에 맞추고 포인트는 새 합계까지만 쓴다. 금액이 바뀌면 알린다. 주문 합계나 청구액이 고른 금액보다 오르면 서버가 제출하지 않고 사람에게 다시 묻는다. 그때는 다시 누르지 않고 답을 기다린다. "
                    + (card.filter(LastChoice.Card::undecided).isPresent() ? METHOD_LATER : METHOD_CHOSEN)
                    + (card.filter(method -> method.lastFour() != null).isPresent() ? "" : PAY_APP)
                    + "결제 수단을 고르는 화면으로 넘어가는 단추는 이름이 결제하기여도 아직 제출이 아니므로 submission 없이 purchase=true, confirms_payment=false 로 누른다. "
                    + "결제 수단이 아직 보이지 않는 화면의 결제하기는 금액이 보여도 그런 단추다. 누르면 바로 결제된다고 쓰여 있으면 제출이다. "
                    + "결제 수단과 최종 금액이 정해진 화면에서 결제가 나가거나 결제 앱과 인증 화면을 여는 마지막 단추만 제출이다. 어느 쪽인지 분명하지 않으면 제출로 다룬다. "
                    + "제출은 browser_page_act에 purchase=true, confirms_payment=true와 방금 읽은 submission을 넣어 한 번만 누른다. "
                    + "제출 뒤 결제 비밀번호, 인증번호, 결제 앱 승인은 사람이 한다. " + TERMS
                    + "화면에서 인증 없는 즉시 결제로 판단할 때만 humanConfirms=false로 보낸다. 인증에서 확정하면 true, 모르면 생략한다. 일반 준비 동작으로는 결제를 제출하지 않는다."
                : "사람이 마지막 선택을 마쳤다. 같은 주문서만 준비한다. 주문하거나 결제를 제출하지 않는다.";
        }
        return instruction + "\n" + ExternalData.wrap(JSON.writeValueAsString(data));
    }
}
