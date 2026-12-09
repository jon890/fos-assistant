package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.offer.application.dto.CheckoutDraft;
import com.bifos.assistant.shared.contract.common.PurchasePointsMode;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 플러그인이 읽은 주문서의 필수값과 결제 수단을 확인한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class CheckoutSheetReader {

    static CheckoutDraft.Sheet readSheet(JsonNode result, JsonNode choice, Optional<String> rememberedCard) {
        if (result == null || !"READY".equals(text(result, "status")) || !"KRW".equals(text(result, "currency"))
            || !result.path("options").equals(choice.path("options")) || !result.path("quantity").equals(choice.path("quantity"))
            || !result.path("cards").isArray() || result.path("cards").size() > 20 || !result.path("orderTotalKrw").isIntegralNumber()
            || !result.path("usablePointsKrw").isIntegralNumber() || !result.path("orderTotalKrw").canConvertToLong()
            || !result.path("usablePointsKrw").canConvertToLong() || !result.path("allAvailable").isBoolean()
            || !result.path("noneAvailable").isBoolean() || !result.path("requiresConsent").isBoolean()
            || result.path("requiresConsent").booleanValue()) {
            return null;
        }
        try {
            var options = new ArrayList<String>();
            result.path("options").forEach(option -> options.add(option.stringValue()));
            var cards = new ArrayList<CheckoutDraft.Card>();
            result.path("cards").forEach(card -> cards.add(new CheckoutDraft.Card(UUID.randomUUID(), text(card, "ref"),
                text(card, "label"))));
            var last = text(result, "lastCardRef");
            var defaultCard = cards.stream().filter(card -> card.ref().equals(last)).findFirst()
                .or(() -> cards.stream().filter(card -> rememberedCard.filter(card.ref()::equals).isPresent()).findFirst())
                .map(CheckoutDraft.Card::id).orElse(null);
            var sheet = new CheckoutDraft.Sheet(text(result, "tab"), text(result, "document"),
                text(result, "checkoutRef"), text(result, "button"), text(result, "product"), text(result, "title"),
                options, result.path("quantity").intValue(), result.path("orderTotalKrw").longValue(), result.path("usablePointsKrw").longValue(),
                result.path("allAvailable").booleanValue(), result.path("noneAvailable").booleanValue(), cards, defaultCard, PurchasePointsMode.ALL,
                text(result, "shipping"));
            return sheet.points(PurchasePointsMode.ALL).enabled() || sheet.points(PurchasePointsMode.NONE).enabled() ? sheet : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }


    static String text(JsonNode object, String name) {
        if (object == null) {
            return null;
        }
        JsonNode value = object.path(name);
        return value.isString() ? value.stringValue() : null;
    }
}
