package com.bifos.assistant.connector.financial.application.dto;

import java.util.List;

/** 결제 직전 브라우저가 직접 읽어야 할 값이다. 타이밍에 따라 값이 바뀌면 기존 승인으로 결제할 수 없다. */
public record PurchasePaymentEvidence(String tab, String document, String checkoutRef, String button, String product, List<String> options,
    int quantity, String currency, long orderTotalKrw, long pointsKrw, long chargeKrw, String cardRef) {

    public PurchasePaymentEvidence {
        if (!token(tab, 128) || !token(document, 128) || !token(checkoutRef, 128) || !token(button, 128) || !text(product, 160)
            || options == null || options.size() > 3 || options.stream().anyMatch(option -> !text(option, 160))
            || quantity < 1 || quantity > 99 || !"KRW".equals(currency) || !amount(orderTotalKrw) || !amount(pointsKrw)
            || !amount(chargeKrw) || pointsKrw + chargeKrw != orderTotalKrw
            || (chargeKrw == 0 ? cardRef != null : !text(cardRef, 160))) {
            throw new IllegalArgumentException("invalid purchase payment evidence");
        }
        options = List.copyOf(options);
    }


    public static boolean amount(long amount) {
        return amount >= 0 && amount < 1_000_000_000;
    }


    public static boolean text(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit && value.chars().noneMatch(Character::isISOControl);
    }


    public static boolean token(String value, int limit) {
        return text(value, limit) && value.matches("[a-zA-Z0-9_-]+");
    }
}
