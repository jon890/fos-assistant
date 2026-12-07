package com.bifos.assistant.connector.offer.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 사용자에게 보이는 주문서 조건이다. 탭과 제공자의 결제수단 식별자는 서버에만 둔다. */
public record PurchaseApprovalView(UUID offerId, long revision, Instant expiresAt, String title, List<String> options,
    int quantity, long orderTotalKrw, long usablePointsKrw, List<PointChoice> pointChoices, List<CardChoice> cards,
    UUID defaultCardId, PointsMode defaultPointsMode, Status status) {

    public enum PointsMode {
        ALL,
        NONE
    }

    public enum Status {
        READY,
        EXECUTING,
        FINISHED,
        EXPIRED
    }

    public record PointChoice(PointsMode mode, long pointsKrw, long chargeKrw, boolean enabled) {
    }

    public record CardChoice(UUID id, String label) {
    }
}
