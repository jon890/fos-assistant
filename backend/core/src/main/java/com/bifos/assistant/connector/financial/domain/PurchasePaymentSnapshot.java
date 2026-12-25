package com.bifos.assistant.connector.financial.domain;

import static com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot.keys;
import static com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot.require;

import com.bifos.assistant.connector.financial.domain.type.FinancialOperation;
import java.util.ArrayList;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/** 봉인한 승인 원문과 claim 증거의 공통 소비 규칙이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PurchasePaymentSnapshot {
    static final String KIND = "PAYMENT";
    private static final Set<String> FIELDS = Set.of("tab", "document", "checkoutRef", "button", "product", "options", "quantity",
        "currency", "orderTotalKrw", "pointsKrw", "chargeKrw", "cardRef");


    static boolean is(JsonNode summary) {
        JsonNode kind = summary.path("kind");
        return kind.isString() && KIND.equals(kind.stringValue());
    }


    static void validate(JsonNode input, JsonNode args, JsonNode summary, JsonNode scope, FinancialOperation operation) {
        keys(summary, Set.of("kind", "operation"));
        require(operation == FinancialOperation.CREATE && operation.name().equals(summary.path("operation").stringValue()) && scope.isEmpty());
        require(input.isEmpty());
        read(args);
    }


    public static PurchasePaymentEvidence read(JsonNode value) {
        keys(value, FIELDS);
        require(value.path("options").isArray());
        var options = new ArrayList<String>();
        value.path("options").forEach(option -> options.add(option.stringValue()));
        var card = value.get("cardRef");
        require(card.isNull() || card.isString());
        long quantity = integer(value, "quantity");
        require(quantity >= 1 && quantity <= 99);
        return new PurchasePaymentEvidence(value.path("tab").stringValue(), value.path("document").stringValue(),
            value.path("checkoutRef").stringValue(), value.path("button").stringValue(), value.path("product").stringValue(), options, (int)quantity,
            value.path("currency").stringValue(), integer(value, "orderTotalKrw"), integer(value, "pointsKrw"),
            integer(value, "chargeKrw"), card.isNull() ? null : card.stringValue());
    }


    private static long integer(JsonNode value, String name) {
        var number = value.path(name);
        require(number.isIntegralNumber() && number.canConvertToLong());
        return number.longValue();
    }
}
