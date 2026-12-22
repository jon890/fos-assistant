package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import com.bifos.assistant.connector.offer.domain.LastChoice.Card;
import com.bifos.assistant.connector.offer.domain.LastChoice.Comparison;
import com.bifos.assistant.connector.offer.domain.LastChoice.Recommendation;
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
    /** 화면(`web/src/lib/last-choice.ts`)과 후보 도구 정의(`McpToolCatalog`)가 같은 한도를 쓴다. 넘으면 카드를 만들지 않는다. */
    static final int CANDIDATES_MAX = 20;
    static final int OPTIONS_MAX = 100;
    static final int CARDS_MAX = 20;


    static List<Candidate> candidates(JsonNode source) {
        fields(source, "candidates", "budgetKrw", "quantity", "recommendation", "comparisons");
        List<Candidate> candidates = new ArrayList<>();
        for (JsonNode candidate : array(source, "candidates", CANDIDATES_MAX)) {
            fields(candidate, "id", "title", "store", "url", "imageUrl", "compareUrl", "priceKrw", "shippingKrw", "arrival", "lastPriceKrw", "lastPaidAt", "available", "options");
            List<Variant> variants = new ArrayList<>();
            for (JsonNode option : array(candidate, "options", OPTIONS_MAX)) {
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


    static Recommendation recommendation(JsonNode source) {
        if (!source.hasNonNull("recommendation")) {
            return null;
        }
        var body = source.get("recommendation");
        fields(body, "candidateId", "optionIds", "reason");
        List<String> options = new ArrayList<>();
        for (JsonNode option : array(body, "optionIds", OPTIONS_MAX)) {
            require(option.isString());
            options.add(option.asString());
        }
        return new Recommendation(text(body, "candidateId"), options, text(body, "reason"));
    }


    static List<Comparison> comparisons(JsonNode source) {
        if (!source.hasNonNull("comparisons")) {
            return List.of();
        }
        List<Comparison> rows = new ArrayList<>();
        for (JsonNode row : array(source, "comparisons", CANDIDATES_MAX)) {
            fields(row, "title", "store", "configuration", "unitCount", "unitLabel", "expectedTotalKrw", "expectedRewardKrw",
                "conditionalRewardKrw", "rewardConditions", "excludedReason");
            rows.add(new Comparison(text(row, "title"), text(row, "store"), text(row, "configuration"),
                row.hasNonNull("unitCount") ? Math.toIntExact(number(row, "unitCount")) : null, text(row, "unitLabel"),
                optionalNumber(row, "expectedTotalKrw"), optionalNumber(row, "expectedRewardKrw"), optionalNumber(row, "conditionalRewardKrw"),
                text(row, "rewardConditions"), text(row, "excludedReason")));
        }
        require(!rows.isEmpty());
        return rows;
    }


    static Terms terms(JsonNode report) {
        fields(report, "offerId", "lookupId", "revision", "shippingKrw", "discountKrw", "orderSubtotalKrw", "orderTotalKrw", "destination", "pointsSupported", "balanceKrw", "usableKrw",
            "cardsSupported", "cards", "ready", "quantity", "options", "failureReason");
        List<Card> cards = new ArrayList<>();
        for (JsonNode card : array(report, "cards", CARDS_MAX)) {
            fields(card, "issuer", "lastFour");
            cards.add(new Card(UUID.randomUUID(), text(card, "issuer"), text(card, "lastFour")));
        }
        List<String> options = null;
        if (report.hasNonNull("options")) {
            options = new ArrayList<>();
            for (JsonNode value : array(report, "options", OPTIONS_MAX)) {
                require(value.isString());
                options.add(value.asString());
            }
        }
        JsonNode failure = report.path("failureReason");
        String failureReason = failure.isString() && failure.asString().isBlank() ? null : text(report, "failureReason");
        return new Terms(optionalNumber(report, "shippingKrw"), optionalNumber(report, "discountKrw"), text(report, "destination"), flag(report, "pointsSupported"),
            optionalNumber(report, "balanceKrw"), optionalNumber(report, "usableKrw"), flag(report, "cardsSupported"), cards, flag(report, "ready"),
            optionalNumber(report, "orderSubtotalKrw"), optionalNumber(report, "orderTotalKrw"),
            report.hasNonNull("quantity") ? Math.toIntExact(number(report, "quantity")) : null, options, failureReason);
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


    private static JsonNode array(JsonNode body, String key, int max) {
        require(body.path(key).isArray() && body.get(key).size() <= max);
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
