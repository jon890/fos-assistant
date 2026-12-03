package com.bifos.assistant.connector.offer.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * 상품 고르기 카드 원문의 모양 검사와 판매처 단추의 예상 합계다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」).
 *
 * <p>모양은 대시보드 plugin 의 {@code connector_offer_validation.py} 와 같은 사례 표({@code test/resources/offer-snapshot-v1.json})로,
 * 예상 합계는 웹의 {@code product-offer.ts} 와 같은 사례 표({@code test/resources/offer-total-v1.json})로 검사한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class OfferSnapshot {
    static final int SELLERS_MAX = 8;
    static final int QUANTITY_MAX = 99;
    private static final long AMOUNT_BOUND = 1_000_000_000L;
    private static final Pattern CONTROL = Pattern.compile("[\\x{0000}-\\x{001f}\\x{007f}-\\x{009f}]");
    private static final Pattern HTTPS = Pattern.compile("https://\\S{1,2040}");
    private static final Set<String> OFFER_KEYS = Set.of("v", "title", "image_url", "last_purchase", "compare_url", "sellers", "others",
        "defaults");
    private static final Set<String> SELLER_KEYS = Set.of("store", "url", "price_krw", "options", "options_unknown", "shipping",
        "regional_extra");


    /** 카드 원문이 정한 모양인가. 아니면 카드를 만들지 않는다. */
    static boolean valid(JsonNode offer) {
        if (!shape(offer, OFFER_KEYS)) {
            return false;
        }
        JsonNode sellers = offer.get("sellers");
        JsonNode others = offer.get("others");
        if (!(offer.get("v").isInt() && offer.get("v").intValue() == 1 && text(offer.get("title"), 200)
            && optional(offer.get("image_url"), OfferSnapshot::https) && optional(offer.get("compare_url"), OfferSnapshot::https)
            && optional(offer.get("last_purchase"), last -> shape(last, Set.of("amount_krw", "paid_at"))
                && integer(last.get("amount_krw"), 0, AMOUNT_BOUND) && text(last.get("paid_at"), 40))
            && optional(offer.get("defaults"), OfferSnapshot::defaults))) {
            return false;
        }
        if (!sellers.isArray() || sellers.isEmpty() || sellers.size() > SELLERS_MAX) {
            return false;
        }
        Set<String> urls = new HashSet<>();
        for (JsonNode seller : sellers) {
            if (!seller(seller) || !urls.add(seller.get("url").stringValue())) {
                return false;
            }
        }
        if (!others.isArray() || others.size() > 40) {
            return false;
        }
        for (JsonNode other : others) {
            if (!(shape(other, Set.of("store", "price_krw", "url")) && text(other.get("store"), 100)
                && integer(other.get("price_krw"), 0, AMOUNT_BOUND) && https(other.get("url")))) {
                return false;
            }
        }
        return true;
    }


    /**
     * 그 판매처를 고른 값의 예상 합계다. {@code (판매가 + 고른 옵션 추가 금액 합) × 수량 + 기본 배송비} 이고, 무료 조건 금액이 있고 상품
     * 금액이 그 이상이면 배송비는 0 이다. 읽지 못한 추가 금액은 0 으로 본다. 그 판매처에서 고를 수 없으면 {@code null} 이다.
     *
     * <p>고를 수 없는 경우: 옵션이나 배송비를 모르는 판매처, 그 판매처의 묶음에 고른 값이 없거나 품절인 경우, 수량이 1~99 밖인 경우.
     * 그 판매처에 없는 묶음의 고른 값은 보지 않는다.
     *
     * @param options 묶음 이름마다 고른 값 글
     */
    static Priced price(JsonNode seller, Map<String, String> options, int quantity) {
        if (quantity < 1 || quantity > QUANTITY_MAX || seller.get("options_unknown").booleanValue()
            || seller.get("shipping").get("fee_krw").isNull()) {
            return null;
        }
        long extra = 0;
        List<String> labels = new ArrayList<>();
        for (JsonNode group : seller.get("options")) {
            String chosen = options.get(group.get("name").stringValue());
            JsonNode value = null;
            for (JsonNode candidate : group.get("values")) {
                if (candidate.get("label").stringValue().equals(chosen)) {
                    value = candidate;
                }
            }
            if (value == null || value.get("sold_out").isBoolean() && value.get("sold_out").booleanValue()) {
                return null;
            }
            extra += value.get("extra_krw").isNull() ? 0 : value.get("extra_krw").longValue();
            labels.add(chosen);
        }
        long item = (seller.get("price_krw").longValue() + extra) * quantity;
        JsonNode freeOver = seller.get("shipping").get("free_over_krw");
        long shipping = !freeOver.isNull() && item >= freeOver.longValue() ? 0 : seller.get("shipping").get("fee_krw").longValue();
        long total = item + shipping;
        if (item <= 0 || total >= AMOUNT_BOUND) {
            return null;
        }
        return new Priced(labels, total);
    }


    /** 고를 수 있는 판매처의 값이다. {@code labels} 는 그 판매처 묶음 차례의 옵션 글이다. */
    record Priced(List<String> labels, long totalKrw) {
    }


    private static boolean seller(JsonNode seller) {
        if (!shape(seller, SELLER_KEYS)) {
            return false;
        }
        JsonNode options = seller.get("options");
        JsonNode shipping = seller.get("shipping");
        if (!(text(seller.get("store"), 100) && https(seller.get("url")) && integer(seller.get("price_krw"), 1, AMOUNT_BOUND)
            && seller.get("options_unknown").isBoolean() && seller.get("regional_extra").isBoolean()
            && options.isArray() && options.size() <= 3
            && (!seller.get("options_unknown").booleanValue() || options.isEmpty())
            && shape(shipping, Set.of("fee_krw", "free_over_krw"))
            && optional(shipping.get("fee_krw"), fee -> integer(fee, 0, AMOUNT_BOUND))
            && optional(shipping.get("free_over_krw"), free -> integer(free, 0, AMOUNT_BOUND)))) {
            return false;
        }
        for (JsonNode group : options) {
            JsonNode values = group.get("values");
            if (!(shape(group, Set.of("name", "values")) && text(group.get("name"), 100) && values.isArray() && !values.isEmpty()
                && values.size() <= 50)) {
                return false;
            }
            for (JsonNode value : values) {
                if (!(shape(value, Set.of("label", "extra_krw", "sold_out")) && text(value.get("label"), 100)
                    && optional(value.get("extra_krw"), extra -> integer(extra, -AMOUNT_BOUND + 1, AMOUNT_BOUND))
                    && (value.get("sold_out").isNull() || value.get("sold_out").isBoolean()))) {
                    return false;
                }
            }
        }
        return true;
    }


    private static boolean defaults(JsonNode defaults) {
        if (!shape(defaults, Set.of("options", "quantity")) || !defaults.get("options").isArray()
            || defaults.get("options").size() > 3 || !integer(defaults.get("quantity"), 1, QUANTITY_MAX + 1)) {
            return false;
        }
        for (JsonNode option : defaults.get("options")) {
            if (!text(option, 100)) {
                return false;
            }
        }
        return true;
    }


    private static boolean shape(JsonNode node, Set<String> keys) {
        return node != null && node.isObject() && node.propertyNames().equals(keys);
    }


    private static boolean optional(JsonNode node, Predicate<JsonNode> check) {
        return node.isNull() || check.test(node);
    }


    /** 공백이 아닌 한 줄 글이다. 길이는 Python 의 {@code len} 처럼 코드 포인트로 센다. */
    private static boolean text(JsonNode node, int max) {
        if (node == null || !node.isString()) {
            return false;
        }
        String value = node.stringValue();
        return !value.isBlank() && value.codePointCount(0, value.length()) <= max && !CONTROL.matcher(value).find();
    }


    private static boolean https(JsonNode node) {
        return node != null && node.isString() && HTTPS.matcher(node.stringValue()).matches();
    }


    private static boolean integer(JsonNode node, long low, long high) {
        return node != null && node.isIntegralNumber() && node.canConvertToLong() && node.longValue() >= low && node.longValue() < high;
    }
}
