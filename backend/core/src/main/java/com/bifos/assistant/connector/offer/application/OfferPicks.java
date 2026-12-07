package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferPicker;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 쇼핑 담당이 {@code prepare_offer} 의 {@code pick} 으로 카드를 같은 호출에서 고르는 규칙이다(docs/features/connectors/purchase-flow/design.md 의
 * 「담당이 고를 때」, ADR-20261207 / purchase-agent-pick).
 *
 * <p>고르기를 맡겼는지와 후보가 하나인지는 담당이 {@code reason} 으로 정한다. 여기서는 낱말이나 사이트로 판단하지 않고, 고른 판매처가 봉인한 원문의 바로 사는
 * 판매처 가운데 있고 옵션과 수량으로 예상 합계를 계산할 수 있는지만 본다. 고른 값에는 {@code final_purchase} 를 적어 사람의 판매처 승인이 되지 않게 한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class OfferPicks {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> KEYS = Set.of("seller_url", "options", "quantity", "reason");
    private static final int URL_MAX = 2048;
    private static final int OPTION_MAX = 200;
    private static final int GROUPS_MAX = 3;


    /** 모델 인자의 {@code pick} 을 읽은 결과다. */
    sealed interface Read permits Absent, Invalid, Pick {
    }

    /** {@code pick} 이 없다. */
    record Absent() implements Read {
    }

    /** {@code pick} 이 있지만 모양이 틀렸다. 카드는 열어 둔다. */
    record Invalid() implements Read {
    }

    /** 담당이 고른 값이다. */
    record Pick(String sellerUrl, Map<String, String> options, int quantity, OfferPicker by) implements Read {
    }


    static Read read(String argsJson) {
        JsonNode pick;
        try {
            pick = JSON.readTree(argsJson).path("pick");
        } catch (RuntimeException ex) {
            return new Absent();
        }
        if (pick.isMissingNode() || pick.isNull()) {
            return new Absent();
        }
        if (!pick.isObject() || !KEYS.containsAll(pick.propertyNames()) || !pick.path("seller_url").isString()
            || pick.path("seller_url").stringValue().length() > URL_MAX || !pick.path("quantity").isIntegralNumber()
            || !pick.path("reason").isString()) {
            return new Invalid();
        }
        OfferPicker by = switch (pick.path("reason").stringValue()) {
            case "delegated" -> OfferPicker.DELEGATED;
            case "single" -> OfferPicker.SINGLE;
            default -> null;
        };
        JsonNode options = pick.path("options");
        if (by == null || !options.isMissingNode() && (!options.isObject() || options.size() > GROUPS_MAX)) {
            return new Invalid();
        }
        Map<String, String> chosen = new LinkedHashMap<>();
        for (var entry : options.isObject() ? options.properties() : Set.<Map.Entry<String, JsonNode>>of()) {
            if (!entry.getValue().isString() || entry.getValue().stringValue().length() > OPTION_MAX) {
                return new Invalid();
            }
            chosen.put(entry.getKey(), entry.getValue().stringValue());
        }
        return new Pick(pick.path("seller_url").stringValue(), chosen, pick.path("quantity").intValue(), by);
    }


    /** 대시보드 준비에 넘길 인자다. {@code pick} 은 Control Plane 만 읽는다. 읽을 수 없는 인자는 그대로 둔다. */
    static String withoutPick(String argsJson) {
        try {
            JsonNode args = JSON.readTree(argsJson);
            if (args instanceof ObjectNode object && object.has("pick")) {
                object.remove("pick");
                return JSON.writeValueAsString(object);
            }
        } catch (RuntimeException ex) {
            return argsJson;
        }
        return argsJson;
    }


    /**
     * 봉인한 원문으로 고른 값을 만든다. 고른 판매처가 원문에 없거나 옵션과 수량으로 합계를 계산할 수 없으면 null 이다.
     *
     * @return {@link ProductOffer#choose} 에 넘길 고른 값 JSON
     */
    static String choice(JsonNode snapshot, Pick pick, Instant now) {
        JsonNode sellers = snapshot.path("sellers");
        for (int index = 0; index < sellers.size(); index++) {
            JsonNode seller = sellers.get(index);
            if (!pick.sellerUrl().equals(seller.path("url").stringValue())) {
                continue;
            }
            var priced = OfferSnapshot.price(seller, pick.options(), pick.quantity());
            if (priced == null) {
                return null;
            }
            ObjectNode written = JSON.createObjectNode()
                .put("seller", index)
                .put("store", seller.get("store").stringValue())
                .put("url", seller.get("url").stringValue())
                .put("quantity", pick.quantity())
                .put("total_krw", priced.totalKrw())
                .put("chosen_at", now.toString())
                .put("by", pick.by().name())
                .put("final_purchase", true);
            written.putArray("options").addAll(priced.labels().stream().map(JSON.getNodeFactory()::textNode).toList());
            return JSON.writeValueAsString(written);
        }
        return null;
    }
}
