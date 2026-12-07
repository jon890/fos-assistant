package com.bifos.assistant.connector.offer.application.dto;

import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalView.PointsMode;
import java.util.UUID;

/** 사용자는 주문서 개정과 목록에서 고른 값만 보낸다. */
public record PurchaseApprovalDecision(long revision, Decision decision, PointsMode pointsMode, UUID cardId) {
    public enum Decision {
        APPROVE,
        MANUAL,
        STOP
    }
}
