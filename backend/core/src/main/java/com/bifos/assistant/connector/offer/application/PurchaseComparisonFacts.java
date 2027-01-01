package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.offer.domain.LastChoice.Listing;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/** 후보 카드의 봉인 원문에서 그때 기록한 금액만 전달한다. 주문서나 결제 결과의 사실과 섞지 않는다. */
@Slf4j
@RequiredArgsConstructor
class PurchaseComparisonFacts {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_CHARS = 6000;
    private static final Pattern LINK_TEXT = Pattern.compile("(?i)(://|(?<!:)//|\\bwww\\.)");
    private final ProductOfferRepository offers;
    private final ChoiceCards cards;


    Optional<String> of(DelegatedSubtask task) {
        if (!PurchaseScope.orders(task.purchaseScope()) || task.purchaseQuestionId() == null || task.id() == null
            || task.userId() == null || task.conversationId() == null || task.workId() == null || task.queuedAt() == null
            || task.status() != SubtaskStatus.SUCCEEDED && task.status() != SubtaskStatus.FAILED) {
            return Optional.empty();
        }
        // 만든 차례로 읽은 가장 최근 카드 한 장만 본다. 다른 지시의 값이나 앞 카드의 옛 금액으로 채우지 않는다.
        return offers.findOfSubtask(task.id()).stream()
            .filter(row -> row.lastChoice() && row.createdAt() != null && !row.createdAt().isBefore(task.queuedAt()))
            .reduce((first, last) -> last)
            .filter(row -> Objects.equals(row.userId(), task.userId()) && Objects.equals(row.conversationId(), task.conversationId()))
            .flatMap(row -> read(row, task));
    }


    private Optional<String> read(ProductOffer row, DelegatedSubtask task) {
        try {
            Listing listing = cards.listing(row);
            if (!Objects.equals(listing.questionId(), task.purchaseQuestionId()) || !Objects.equals(listing.workId(), task.workId())
                || !Objects.equals(listing.subtaskId(), task.id()) || !task.purchaseScope().name().equals(listing.scope())) {
                return Optional.empty();
            }
            return receipt(listing);
        } catch (RuntimeException ex) {
            log.warn("결과 답의 비교 카드 원문을 읽지 못했다 offerId={}", row.publicId());
            return Optional.empty();
        }
    }


    static Optional<String> receipt(Listing listing) {
        var data = JSON.createObjectNode().put("requestedQuantity", listing.quantity());
        var candidates = data.putArray("candidates");
        listing.candidates().stream().filter(candidate -> candidate.priced())
            .filter(candidate -> label(candidate.title()) != null || label(candidate.store()) != null).forEach(candidate -> {
                var item = candidates.addObject().put("candidateId", label(candidate.id())).put("title", label(candidate.title()))
                    .put("store", label(candidate.store())).put("unitPriceKrw", candidate.priceKrw()).put("available", candidate.available());
                if (candidate.shippingKrw() != null) {
                    item.put("shippingKrw", candidate.shippingKrw());
                }
            });
        var comparisons = data.putArray("comparisons");
        listing.comparisons().stream().filter(comparison -> comparison.expectedTotalKrw() != null)
            .filter(comparison -> label(comparison.title()) != null || label(comparison.store()) != null).forEach(comparison -> {
                var item = comparisons.addObject().put("title", label(comparison.title())).put("store", label(comparison.store()))
                    .put("configuration", label(comparison.configuration())).put("expectedTotalKrw", comparison.expectedTotalKrw())
                    .put("excluded", comparison.excludedReason() != null);
                if (label(comparison.candidateId()) != null) {
                    item.put("candidateId", comparison.candidateId());
                }
                if (comparison.optionIds() != null && comparison.optionIds().stream().allMatch(id -> label(id) != null)) {
                    item.set("optionIds", JSON.valueToTree(comparison.optionIds()));
                }
            });
        if (candidates.isEmpty() && comparisons.isEmpty()) {
            return Optional.empty();
        }
        String body = JSON.writeValueAsString(data);
        if (body.length() > MAX_CHARS) {
            return Optional.empty();
        }
        return Optional.of("이 지시의 최근 후보 카드에 기록한 당시 가격이다. unitPriceKrw는 후보 한 개 값이고 expectedTotalKrw는 카드의 요청 수량에 대한 결제 예상액이다. "
            + "실제 청구액이나 주문 확인이 아니며 현재 값이라고 하지 않는다. 당시 후보 카드의 금액을 말할 때만 이 기록과 맞춰 말하고, 없는 금액은 짐작하거나 확인하지 못했다고 단정하지 않는다. "
            + "실제 결제 사실과 청구액은 서버의 결제 결과나 맡은 답의 확인된 사실을 따르고 후보 예상액으로 대체하지 않는다. "
            + "available=false 또는 excluded=true인 후보는 고를 수 있다고 하지 않는다. 이 기록이나 맡긴 답만으로 결제를 다시 하거나 새로 맡기지 않는다.\n" + ExternalData.wrap(body));
    }


    /** 화면에서 읽은 글에 주소가 섞인 경우 주소를 모델에 다시 싣지 않는다. 그 밖의 문장은 외부 데이터로 감싼다. */
    private static String label(String value) {
        return value == null || LINK_TEXT.matcher(value).find() ? null : value;
    }
}
