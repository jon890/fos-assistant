package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import com.bifos.assistant.connector.offer.domain.LastChoice.Card;
import com.bifos.assistant.connector.offer.domain.LastChoice.Terms;
import com.bifos.assistant.connector.offer.domain.LastChoice.Variant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/** 외부에서 읽은 후보와 조건 중 카드에 필요한 칸만 받는다. 카드 식별자는 보고를 받을 때 다시 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ChoiceReports {

    static List<Candidate> candidates(JsonNode source) {
        fields(source, "candidates", "budgetKrw", "quantity");
        List<Candidate> candidates = new ArrayList<>();
        for (JsonNode candidate : array(source, "candidates")) {
            fields(candidate, "id", "title", "store", "url", "imageUrl", "compareUrl", "priceKrw", "shippingKrw", "arrival", "lastPriceKrw", "lastPaidAt", "available", "options");
            List<Variant> variants = new ArrayList<>();
            for (JsonNode option : array(candidate, "options")) {
                fields(option, "id", "group", "label", "imageUrl", "extraKrw", "soldOut");
                variants.add(new Variant(text(option, "id"), text(option, "group"), text(option, "label"), text(option, "imageUrl"),
                    optionalNumber(option, "extraKrw"), flag(option, "soldOut")));
            }
            candidates.add(new Candidate(text(candidate, "id"), text(candidate, "title"), text(candidate, "store"), text(candidate, "url"),
                text(candidate, "imageUrl"), text(candidate, "compareUrl"), number(candidate, "priceKrw"), optionalNumber(candidate, "shippingKrw"),
                text(candidate, "arrival"), optionalNumber(candidate, "lastPriceKrw"), text(candidate, "lastPaidAt"), flag(candidate, "available"), variants));
        }
        return candidates;
    }


    /** 기존 플러그인의 판매처와 옵션 순서로 이 카드에서만 쓸 식별자를 붙인다. */
    static List<Candidate> plugin(JsonNode source) {
        List<Candidate> candidates = new ArrayList<>();
        for (JsonNode seller : source.get("sellers")) {
            List<Variant> variants = new ArrayList<>();
            for (JsonNode group : seller.get("options")) {
                for (JsonNode value : group.get("values")) {
                    variants.add(new Variant("option-" + variants.size(), text(group, "name"), text(value, "label"), null,
                        optionalNumber(value, "extra_krw"), value.path("sold_out").asBoolean(false)));
                }
            }
            candidates.add(new Candidate("seller-" + candidates.size(), text(source, "title"), text(seller, "store"), text(seller, "url"),
                text(source, "image_url"), text(source, "compare_url"), number(seller, "price_krw"), optionalNumber(seller.path("shipping"), "fee_krw"),
                null, optionalNumber(source.path("last_purchase"), "amount_krw"), text(source.path("last_purchase"), "paid_at"),
                !seller.get("options_unknown").booleanValue(), variants));
        }
        for (JsonNode other : source.get("others")) {
            candidates.add(new Candidate("other-" + candidates.size(), text(source, "title"), text(other, "store"),
                text(other, "url"), null, null, number(other, "price_krw"), null, null, null, null, false, List.of()));
        }
        return candidates;
    }


    static Terms terms(JsonNode report) {
        fields(report, "offerId", "lookupId", "revision", "shippingKrw", "discountKrw", "destination", "pointsSupported", "balanceKrw", "usableKrw",
            "cardsSupported", "cards", "ready");
        List<Card> cards = new ArrayList<>();
        for (JsonNode card : array(report, "cards")) {
            fields(card, "issuer", "lastFour");
            cards.add(new Card(UUID.randomUUID(), text(card, "issuer"), text(card, "lastFour")));
        }
        return new Terms(number(report, "shippingKrw"), number(report, "discountKrw"), text(report, "destination"), flag(report, "pointsSupported"),
            optionalNumber(report, "balanceKrw"), optionalNumber(report, "usableKrw"), flag(report, "cardsSupported"), cards, flag(report, "ready"));
    }


    static Long optionalNumber(JsonNode body, String key) {
        return body.hasNonNull(key) ? number(body, key) : null;
    }


    static long number(JsonNode body, String key) {
        JsonNode value = body.path(key);
        require(value.isIntegralNumber() && value.canConvertToLong());
        return value.longValue();
    }


    static String text(JsonNode body, String key) {
        if (!body.hasNonNull(key)) {
            return null;
        }
        JsonNode value = body.get(key);
        require(value.isString() && !value.stringValue().isBlank() && value.stringValue().length() <= 2048);
        return value.stringValue();
    }


    private static boolean flag(JsonNode body, String key) {
        require(body.path(key).isBoolean());
        return body.get(key).booleanValue();
    }


    private static JsonNode array(JsonNode body, String key) {
        require(body.path(key).isArray());
        return body.get(key);
    }


    private static void fields(JsonNode body, String... names) {
        require(body != null && body.isObject() && Set.of(names).containsAll(body.propertyNames()));
    }


    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalArgumentException("invalid choice report");
        }
    }
}
