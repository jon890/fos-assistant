package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import com.bifos.assistant.connector.offer.domain.LastChoice.Card;
import com.bifos.assistant.connector.offer.domain.LastChoice.Comparison;
import com.bifos.assistant.connector.offer.domain.LastChoice.Preferred;
import com.bifos.assistant.connector.offer.domain.LastChoice.Recommendation;
import com.bifos.assistant.connector.offer.domain.LastChoice.Reward;
import com.bifos.assistant.connector.offer.domain.LastChoice.Terms;
import com.bifos.assistant.connector.offer.domain.LastChoice.Variant;
import com.bifos.assistant.connector.offer.domain.type.ConsentState;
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
    /** 카드마다 포인트를 쓰지 않을 때, 기본값만큼 쓸 때와 모두 쓸 때를 읽어도 남는 수다. 넘는 줄은 버린다. */
    static final int REWARDS_MAX = 60;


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
        return new Recommendation(text(body, "candidateId"), strings(body, "optionIds"), text(body, "reason"));
    }


    static List<Comparison> comparisons(JsonNode source) {
        if (!source.hasNonNull("comparisons")) {
            return List.of();
        }
        List<Comparison> rows = new ArrayList<>();
        for (JsonNode row : array(source, "comparisons", CANDIDATES_MAX)) {
            fields(row, "title", "store", "configuration", "unitCount", "unitLabel", "expectedTotalKrw", "expectedRewardKrw",
                "conditionalRewardKrw", "rewardConditions", "excludedReason", "candidateId", "optionIds", "discountKrw", "consentCouponKrw");
            rows.add(new Comparison(text(row, "title"), text(row, "store"), text(row, "configuration"),
                row.hasNonNull("unitCount") ? Math.toIntExact(number(row, "unitCount")) : null, text(row, "unitLabel"),
                optionalNumber(row, "expectedTotalKrw"), optionalNumber(row, "expectedRewardKrw"), optionalNumber(row, "conditionalRewardKrw"),
                text(row, "rewardConditions"), text(row, "excludedReason"),
                text(row, "candidateId"), row.hasNonNull("optionIds") ? strings(row, "optionIds") : null, optionalNumber(row, "discountKrw"),
                optionalNumber(row, "consentCouponKrw")));
        }
        require(!rows.isEmpty());
        return rows;
    }


    static Terms terms(JsonNode report) {
        fields(report, "offerId", "lookupId", "revision", "shippingKrw", "discountKrw", "orderSubtotalKrw", "orderTotalKrw", "destination", "pointsSupported", "balanceKrw", "usableKrw",
            "cardsSupported", "cards", "ready", "quantity", "options", "failureReason", "rewards", "preferred", "consent");
        List<Card> cards = new ArrayList<>();
        for (JsonNode card : array(report, "cards", CARDS_MAX)) {
            fields(card, "issuer", "lastFour");
            cards.add(new Card(UUID.randomUUID(), text(card, "issuer"), text(card, "lastFour")));
        }
        List<String> options = report.hasNonNull("options") ? strings(report, "options") : null;
        JsonNode failure = report.path("failureReason");
        String failureReason = failure.isString() && failure.asString().isBlank() ? null : text(report, "failureReason");
        return new Terms(optionalNumber(report, "shippingKrw"), optionalNumber(report, "discountKrw"), text(report, "destination"), flag(report, "pointsSupported"),
            optionalNumber(report, "balanceKrw"), optionalNumber(report, "usableKrw"), flag(report, "cardsSupported"), cards, flag(report, "ready"),
            optionalNumber(report, "orderSubtotalKrw"), optionalNumber(report, "orderTotalKrw"),
            report.hasNonNull("quantity") ? Math.toIntExact(number(report, "quantity")) : null, options, failureReason,
            rewards(report.path("rewards"), cards), preferred(report.path("preferred"), cards));
    }


    /** 적립은 표시용이다. 모양이 틀렸거나 보고한 카드에 없는 줄만 버리고 조회는 그대로 받는다. 한도와 합계는 {@code LastChoice} 가 본다. */
    private static List<Reward> rewards(JsonNode source, List<Card> cards) {
        List<Reward> rows = new ArrayList<>();
        for (JsonNode row : source.isArray() ? source : List.<JsonNode>of()) {
            try {
                fields(row, "card", "pointsKrw", "expectedRewardKrw", "conditionalRewardKrw", "rewardConditions");
                UUID card = row.hasNonNull("card") ? listed(row.get("card"), cards) : null;
                require(rows.size() < REWARDS_MAX && (card != null || !row.hasNonNull("card")));
                rows.add(new Reward(card, number(row, "pointsKrw"), optionalNumber(row, "expectedRewardKrw"), optionalNumber(row, "conditionalRewardKrw"),
                    text(row, "rewardConditions")));
            } catch (IllegalArgumentException ex) {
                // 이 줄의 적립만 확인하지 못한 것으로 둔다.
            }
        }
        return rows;
    }


    /** 맞지 않는 값만 버린다. 보낸 카드가 목록에 없으면 다른 카드를 대신 고르지 않게 비워 두고, 그 카드를 고른 까닭도 버린다. */
    private static Preferred preferred(JsonNode source, List<Card> cards) {
        if (!source.isObject()) {
            return null;
        }
        UUID card = source.hasNonNull("card") ? listed(source.get("card"), cards) : null;
        boolean unlisted = card == null && source.hasNonNull("card");
        JsonNode points = source.path("pointsKrw");
        // 정수가 아닌 포인트는 음수로 넘겨 한도 검사에서 그 값만 비우게 한다.
        Long pointsKrw = !source.hasNonNull("pointsKrw") ? null : points.isIntegralNumber() && points.canConvertToLong() ? Long.valueOf(points.longValue()) : Long.valueOf(-1);
        String reason = source.path("reason").isString() ? source.get("reason").stringValue() : "";
        boolean shown = !unlisted && !reason.isBlank() && reason.length() <= 200 && reason.chars().noneMatch(Character::isISOControl);
        return new Preferred(card, pointsKrw, shown ? reason : null, unlisted || source.path("leaveCardEmpty").asBoolean(false));
    }


    /** 발급사와 끝 네 자리가 같은 카드의 이번 조회 번호다. 없거나 모양이 틀리면 null 이다. */
    private static UUID listed(JsonNode card, List<Card> cards) {
        String issuer = card.path("issuer").asString("");
        String lastFour = card.path("lastFour").asString("");
        return cards.stream().filter(row -> row.issuer().equals(issuer) && row.lastFour().equals(lastFour)).map(Card::id).findFirst().orElse(null);
    }


    /** 소식 받기 동의 보고다. 처음에는 쿠폰 이름만, 결과를 알릴 때는 받은 기록 번호만 온다. */
    record ConsentReport(UUID consentId, String coupon, ConsentState state) {
    }


    static ConsentReport consent(JsonNode report) {
        JsonNode body = report.path("consent");
        fields(body, "consentId", "coupon", "state");
        var state = ConsentState.valueOf(body.path("state").asString(""));
        String id = text(body, "consentId");
        String coupon = text(body, "coupon");
        require(id == null ? coupon != null && state == ConsentState.TRYING : coupon == null && state != ConsentState.TRYING);
        return new ConsentReport(id == null ? null : uuid(body, "consentId"), coupon, state);
    }


    static UUID uuid(JsonNode body, String key) {
        String value = text(body, key);
        require(value != null && value.length() == 36);
        return UUID.fromString(value);
    }


    private static List<String> strings(JsonNode body, String key) {
        List<String> values = new ArrayList<>();
        for (JsonNode value : array(body, key, OPTIONS_MAX)) {
            require(value.isString());
            values.add(value.asString());
        }
        return values;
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
