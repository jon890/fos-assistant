package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import com.bifos.assistant.connector.offer.domain.LastChoice.Card;
import com.bifos.assistant.connector.offer.domain.LastChoice.Combination;
import com.bifos.assistant.connector.offer.domain.LastChoice.Comparison;
import com.bifos.assistant.connector.offer.domain.LastChoice.FieldMismatch;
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
import java.util.function.Function;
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
    /** 적립과 같은 조합을 담는다. 합계가 빠진 채 고르지 않게 넘으면 보고를 받지 않는다. */
    static final int COMBINATIONS_MAX = 60;


    static List<Candidate> candidates(JsonNode source) {
        fields(source, "candidates", "budgetKrw", "quantity", "quantityUnit", "recommendation", "comparisons", "differentOrder");
        return rows(source, "candidates", CANDIDATES_MAX, ChoiceReports::candidate);
    }


    private static Candidate candidate(JsonNode candidate) {
        fields(candidate, "id", "title", "store", "url", "imageUrl", "compareUrl", "priceKrw", "shippingKrw", "noShipping", "arrival", "lastPriceKrw", "lastPaidAt", "available", "options", "slotGroup", "slotLabel", "difference");
        List<Variant> variants = rows(candidate, "options", OPTIONS_MAX, option -> {
            fields(option, "id", "group", "label", "imageUrl", "extraKrw", "soldOut");
            return new Variant(text(option, "id"), text(option, "group"), text(option, "label"), givenLink(option, "imageUrl"),
                givenNumber(option, "extraKrw"), flag(option, "soldOut"));
        });
        return new Candidate(text(candidate, "id"), text(candidate, "title"), text(candidate, "store"), text(candidate, "url", LastChoice.LINK_RANGE),
            givenLink(candidate, "imageUrl"), givenLink(candidate, "compareUrl"), givenNumber(candidate, "priceKrw"), givenNumber(candidate, "shippingKrw"),
            given(candidate, "noShipping") ? flag(candidate, "noShipping") : null, givenText(candidate, "arrival"), givenNumber(candidate, "lastPriceKrw"), givenText(candidate, "lastPaidAt"), flag(candidate, "available"), variants,
            givenText(candidate, "slotGroup"), givenText(candidate, "slotLabel"), givenText(candidate, "difference"));
    }


    /** 사용자가 닫은 결제와 다른 주문이라고 비서가 밝혔는가. */
    static boolean differentOrder(JsonNode source) {
        return source.hasNonNull("differentOrder") && flag(source, "differentOrder");
    }


    /** 수량 칸이 없으면 하나다. 칸이 있는데 비었거나 정수가 아니면 하나로 짐작하지 않고 거절한다. */
    static int quantity(JsonNode source) {
        return source.has("quantity") ? count(source, "quantity", LastChoice.QUANTITY_RANGE) : 1;
    }


    /** 수량을 세는 말이다. 비서가 알리지 않았으면 상품 종류로 짐작하지 않는다. */
    static String quantityUnit(JsonNode source) {
        return givenText(source, "quantityUnit");
    }


    static Recommendation recommendation(JsonNode source) {
        if (!source.hasNonNull("recommendation")) {
            return null;
        }
        var body = source.get("recommendation");
        field(body.isObject(), "recommendation", "칸이 candidateId, optionIds, reason 인 객체. 추천이 없으면 칸을 뺀다");
        try {
            fields(body, "candidateId", "optionIds", "reason");
            return new Recommendation(text(body, "candidateId"), strings(body, "optionIds"), text(body, "reason"));
        } catch (FieldMismatch ex) {
            throw ex.under("recommendation");
        }
    }


    static List<Comparison> comparisons(JsonNode source) {
        if (!source.hasNonNull("comparisons")) {
            return List.of();
        }
        List<Comparison> rows = rows(source, "comparisons", CANDIDATES_MAX, row -> {
            fields(row, "title", "store", "configuration", "unitCount", "unitLabel", "expectedTotalKrw", "expectedRewardKrw",
                "conditionalRewardKrw", "rewardConditions", "excludedReason", "candidateId", "optionIds", "discountKrw", "consentCouponKrw");
            return new Comparison(text(row, "title"), givenText(row, "store"), givenText(row, "configuration"),
                given(row, "unitCount") ? count(row, "unitCount", "1 이상의 정수") : null, givenText(row, "unitLabel"),
                givenNumber(row, "expectedTotalKrw"), givenNumber(row, "expectedRewardKrw"), givenNumber(row, "conditionalRewardKrw"),
                givenText(row, "rewardConditions"), givenText(row, "excludedReason"),
                givenText(row, "candidateId"), comparedOptions(row), givenNumber(row, "discountKrw"), givenNumber(row, "consentCouponKrw"));
        });
        field(!rows.isEmpty(), "comparisons", "한 줄 이상의 목록");
        return rows;
    }


    /** 후보에 넣지 않은 상품의 빈 옵션 목록은 연결하지 않은 비교다. 후보를 가리키면 빈 목록은 옵션 없는 구성이다. */
    private static List<String> comparedOptions(JsonNode row) {
        boolean unlinked = !given(row, "candidateId") && row.path("optionIds").isArray() && row.path("optionIds").isEmpty();
        return unlinked || !given(row, "optionIds") ? null : strings(row, "optionIds");
    }


    /**
     * 읽은 조건과 읽다가 버린 값이다. 조회는 한 번만 받으므로 비서가 버린 값을 다시 보낼 수 없다. 모두 표시한 것으로 알지 않게 답에 적는다.
     *
     * @param rewardLines {@code terms} 의 적립마다 보고에서 몇 번째 줄인지
     * @param orderSheet 비서가 주문서를 실제로 열어 읽었다고 했는가. 구매 단계 기록에만 쓴다
     */
    record ReadTerms(Terms terms, List<Integer> rewardLines, List<String> dropped, boolean orderSheet) {
        /** 저장한 카드와 비교해 버린 값을 모두 적은 문장이다. 버린 것이 없으면 빈 문자열이다. */
        String unsaved(LastChoice saved, boolean buying) {
            List<String> parts = new ArrayList<>(dropped);
            if (!terms.combinations().isEmpty() && saved.terms().combinations().isEmpty()) {
                parts.add(buying ? "combinations 전체(주문 합계나 구성을 확인하지 못했다)" : "combinations 전체(주문서 준비만 맡긴 일에는 결제수단을 고르지 않는다)");
            }
            if (saved.price() == null || !terms.ready()) {
                if (!terms.rewards().isEmpty()) {
                    parts.add("rewards 전체(주문 합계나 구성을 확인하지 못했다)");
                }
            } else {
                for (int i = 0; i < terms.rewards().size(); i++) {
                    if (!saved.terms().rewards().contains(terms.rewards().get(i))) {
                        parts.add("rewards " + rewardLines.get(i) + "번째 줄(포인트 한도나 주문 합계를 넘거나 앞 줄과 같은 조합이다)");
                    }
                }
            }
            if (terms.preferred() != null) {
                parts.addAll(unsavedDefault(saved, buying));
            }
            return parts.isEmpty() ? "" : " 저장하지 않은 값: " + String.join(", ", parts) + ". 이 값은 카드에 보이지 않으므로 표시했다고 말하지 않는다.";
        }


        private List<String> unsavedDefault(LastChoice saved, boolean buying) {
            if (!buying) {
                return List.of("preferred 전체(주문서 준비만 맡긴 일에는 기본값을 적용하지 않는다)");
            }
            if (saved.price() == null) {
                return List.of("preferred 전체(주문 합계나 구성을 확인하지 못했다)");
            }
            List<String> parts = new ArrayList<>();
            var sent = terms.preferred();
            var kept = saved.terms().preferred();
            if (sent.pointsKrw() != null && kept.pointsKrw() == null) {
                parts.add(!terms.ready() ? "preferred.pointsKrw(조건을 다 읽지 못해 포인트 없이 승인받는다)" : "preferred.pointsKrw(정수가 아니거나 쓸 수 있는 포인트를 넘거나 그 카드와 함께 쓸 수 없다)");
            }
            if (sent.cardId() != null && kept.cardId() == null) {
                parts.add("preferred.card(포인트로 전액을 내어 카드가 필요 없거나 사람이 고른 카드가 cards 에 없다)");
            }
            if (sent.reason() != null && kept.reason() == null) {
                parts.add("preferred.reason(버린 값의 까닭이다)");
            }
            return parts;
        }
    }


    static ReadTerms terms(JsonNode report) {
        fields(report, "offerId", "lookupId", "revision", "shippingKrw", "discountKrw", "orderSubtotalKrw", "orderTotalKrw", "destination", "pointsSupported", "balanceKrw", "usableKrw",
            "cardsSupported", "cards", "ready", "quantity", "options", "failureReason", "rewards", "preferred", "combinations", "consent", "orderSheet");
        List<Card> cards = rows(report, "cards", CARDS_MAX, card -> {
            fields(card, "issuer", "lastFour");
            return new Card(UUID.randomUUID(), text(card, "issuer", "카드 이름만 적은 40자까지의 글"), text(card, "lastFour", "카드 번호 끝 네 자리 숫자 글"));
        });
        List<String> options = report.hasNonNull("options") ? strings(report, "options") : null;
        JsonNode failure = report.path("failureReason");
        String failureReason = failure.isString() && failure.asString().isBlank() ? null : text(report, "failureReason");
        List<String> dropped = new ArrayList<>();
        List<Integer> lines = new ArrayList<>();
        var rewards = rewards(report, cards, lines, dropped);
        var terms = new Terms(optionalNumber(report, "shippingKrw"), optionalNumber(report, "discountKrw"), text(report, "destination", "비어 있지 않은 글, 2048자까지"), flag(report, "pointsSupported"),
            optionalNumber(report, "balanceKrw"), optionalNumber(report, "usableKrw"), flag(report, "cardsSupported"), cards, flag(report, "ready"),
            optionalNumber(report, "orderSubtotalKrw"), optionalNumber(report, "orderTotalKrw"),
            report.hasNonNull("quantity") ? count(report, "quantity", LastChoice.QUANTITY_RANGE) : null, options, failureReason,
            rewards, preferred(report, cards, dropped), combinations(report, cards));
        // 기록에만 쓰는 값이라 빠지거나 모양이 틀려도 조건 보고를 거절하지 않고 주문서를 열지 않은 것으로 본다.
        return new ReadTerms(terms, lines, dropped, report.path("orderSheet").asBoolean(false));
    }


    /**
     * 조합의 합계로 구매를 맡긴다. 표시만 하는 적립과 달리 한 줄이라도 틀리면 보고를 받지 않고 고쳐 보내게 한다. 칸 하나가 틀리면 그 칸의 자리를,
     * 줄의 구성이나 합계가 틀리면 {@code CombinationMismatch} 로 조합의 규칙을 답한다.
     */
    private static List<Combination> combinations(JsonNode report, List<Card> cards) {
        if (!given(report, "combinations")) {
            return List.of();
        }
        return rows(report, "combinations", COMBINATIONS_MAX, row -> {
            fields(row, "card", "pointsKrw", "discountKrw", "orderTotalKrw", "unavailableReason");
            UUID card = given(row, "card") ? listed(row.get("card"), cards) : null;
            field(card != null || !given(row, "card"), "card", "cards 에 넣은 카드 하나와 issuer, lastFour 가 같은 객체. 카드와 상관없는 줄이면 뺀다");
            return new Combination(card, givenNumber(row, "pointsKrw"), givenNumber(row, "discountKrw"), givenNumber(row, "orderTotalKrw"),
                givenText(row, "unavailableReason"));
        });
    }


    /** 적립은 표시용이다. 모양이 틀렸거나 보고한 카드에 없는 줄만 버리고 조회는 그대로 받는다. 한도와 합계는 {@code LastChoice} 가 본다. */
    private static List<Reward> rewards(JsonNode report, List<Card> cards, List<Integer> lines, List<String> dropped) {
        List<Reward> rows = new ArrayList<>();
        JsonNode source = report.path("rewards");
        if (given(report, "rewards") && !source.isArray()) {
            dropped.add("rewards 전체(목록이 아니다)");
        }
        for (int i = 0; source.isArray() && i < source.size(); i++) {
            JsonNode row = source.get(i);
            try {
                fields(row, "card", "pointsKrw", "expectedRewardKrw", "conditionalRewardKrw", "rewardConditions");
                UUID card = given(row, "card") ? listed(row.get("card"), cards) : null;
                require(rows.size() < REWARDS_MAX && (card != null || !given(row, "card")));
                rows.add(new Reward(card, number(row, "pointsKrw"), givenNumber(row, "expectedRewardKrw"), givenNumber(row, "conditionalRewardKrw"),
                    givenText(row, "rewardConditions")));
                lines.add(i + 1);
            } catch (IllegalArgumentException ex) {
                dropped.add("rewards " + (i + 1) + "번째 줄(칸의 모양이 틀렸거나 cards 에 없는 카드이거나 줄이 너무 많다)");
            }
        }
        return rows;
    }


    /** 맞지 않는 값만 버린다. 보낸 카드가 목록에 없으면 다른 카드를 대신 고르지 않게 비워 두고, 그 카드를 고른 까닭도 버린다. */
    private static Preferred preferred(JsonNode report, List<Card> cards, List<String> dropped) {
        JsonNode source = report.path("preferred");
        if (!source.isObject()) {
            if (given(report, "preferred")) {
                dropped.add("preferred 전체(객체가 아니다)");
            }
            return null;
        }
        if (!Set.of("card", "pointsKrw", "reason", "leaveCardEmpty", "cardChanged").containsAll(source.propertyNames())) {
            dropped.add("preferred 의 모르는 칸");
        }
        UUID card = given(source, "card") ? listed(source.get("card"), cards) : null;
        boolean unlisted = card == null && given(source, "card");
        // 읽지 못한 표시는 다른 카드를 대신 고르지 않게 비워 두는 쪽으로 읽는다.
        boolean empty = given(source, "leaveCardEmpty") && source.get("leaveCardEmpty").asBoolean(true);
        // 읽지 못한 표시는 바뀐 카드를 놓치지 않게 바꾼 쪽으로 읽는다.
        boolean changed = given(source, "cardChanged") && source.get("cardChanged").asBoolean(true);
        if (unlisted) {
            dropped.add("preferred.card(cards 에 없는 카드라 비워 두었다)");
        } else if (card != null && empty) {
            dropped.add("preferred.card(leaveCardEmpty 가 참이라 비워 두었다)");
        }
        JsonNode points = source.path("pointsKrw");
        // 정수가 아닌 포인트는 음수로 넘겨 한도 검사에서 그 값만 비우게 한다.
        Long pointsKrw = !given(source, "pointsKrw") ? null : points.isIntegralNumber() && points.canConvertToLong() ? Long.valueOf(points.longValue()) : Long.valueOf(-1);
        String reason = given(source, "reason") && source.get("reason").isString() ? source.get("reason").stringValue() : "";
        boolean shown = !unlisted && !reason.isBlank() && reason.length() <= 200 && reason.chars().noneMatch(Character::isISOControl);
        if (given(source, "reason") && !shown) {
            dropped.add("preferred.reason(버린 카드의 까닭이거나 한 줄 200자를 넘는다)");
        }
        return new Preferred(card, pointsKrw, shown ? reason : null, unlisted || empty, null, changed);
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
        String id = givenText(body, "consentId");
        String coupon = givenText(body, "coupon");
        require(id == null ? coupon != null && state == ConsentState.TRYING : coupon == null && state != ConsentState.TRYING);
        return new ConsentReport(id == null ? null : uuid(body, "consentId"), coupon, state);
    }


    static UUID uuid(JsonNode body, String key) {
        String accepted = "받은 " + key + " 그대로";
        String value = text(body, key, accepted);
        field(value != null && value.length() == 36, key, accepted);
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            throw new FieldMismatch(key, accepted);
        }
    }


    private static List<String> strings(JsonNode body, String key) {
        return rows(body, key, OPTIONS_MAX, value -> {
            field(value.isString(), "", "글");
            return value.asString();
        });
    }


    /** 선택 칸에 값이 있는지 본다. 모델은 비우라는 칸을 빈 문자열로 보내기도 해서 없는 것으로 읽는다. */
    private static boolean given(JsonNode body, String key) {
        return body.hasNonNull(key) && !(body.get(key).isString() && body.get(key).stringValue().isBlank());
    }


    private static String givenText(JsonNode body, String key) {
        return given(body, key) ? text(body, key) : null;
    }


    private static String givenLink(JsonNode body, String key) {
        return given(body, key) ? text(body, key, LastChoice.LINK_RANGE) : null;
    }


    static Long givenNumber(JsonNode body, String key) {
        return given(body, key) ? number(body, key) : null;
    }


    static Long optionalNumber(JsonNode body, String key) {
        return body.hasNonNull(key) ? number(body, key) : null;
    }


    static long number(JsonNode body, String key) {
        JsonNode value = body.path(key);
        field(value.isIntegralNumber() && value.canConvertToLong(), key, "따옴표 없는 정수");
        return value.longValue();
    }


    private static int count(JsonNode body, String key, String accepted) {
        JsonNode value = body.path(key);
        field(value.isIntegralNumber() && value.canConvertToInt(), key, accepted);
        return value.intValue();
    }


    /**
     * 한 줄 글이다. 200자 한도는 {@code LastChoice} 가 보고, 여기서는 칸의 모양만 보며 같은 받는 값을 답한다.
     *
     * <p>후보의 {@code arrival} 과 {@code lastPaidAt} 은 {@code LastChoice} 가 길이를 보지 않는다. 한도를 넘으면 화면이 그 값을 버린다.
     */
    private static String text(JsonNode body, String key) {
        return text(body, key, LastChoice.TEXT_RANGE);
    }


    private static String text(JsonNode body, String key, String accepted) {
        if (!body.hasNonNull(key)) {
            return null;
        }
        JsonNode value = body.get(key);
        field(value.isString() && !value.stringValue().isBlank() && value.stringValue().length() <= 2048, key, accepted);
        return value.stringValue();
    }


    private static boolean flag(JsonNode body, String key) {
        field(body.path(key).isBoolean(), key, "true 또는 false");
        return body.get(key).booleanValue();
    }


    /** 목록의 줄마다 읽는다. 틀린 칸에는 {@code candidates[0].url} 처럼 몇 번째 줄인지 붙인다. */
    private static <T> List<T> rows(JsonNode body, String key, int max, Function<JsonNode, T> read) {
        JsonNode source = body.path(key);
        field(source.isArray() && source.size() <= max, key, max + "개까지의 목록");
        List<T> rows = new ArrayList<>();
        for (int i = 0; i < source.size(); i++) {
            try {
                rows.add(read.apply(source.get(i)));
            } catch (FieldMismatch ex) {
                throw ex.under(key + "[" + i + "]");
            }
        }
        return rows;
    }


    private static void fields(JsonNode body, String... names) {
        String known = String.join(", ", names);
        field(body != null && body.isObject(), "", "칸이 " + known + " 인 객체");
        Set<String> accepted = Set.of(names);
        for (String name : body.propertyNames()) {
            field(accepted.contains(name), name, "없는 칸이라 뺀다. 이 자리의 칸은 " + known);
        }
    }


    private static void field(boolean valid, String name, String accepted) {
        if (!valid) {
            throw new FieldMismatch(name, accepted);
        }
    }


    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalArgumentException("invalid choice report");
        }
    }
}
