package com.bifos.assistant.connector.offer.domain.type;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;

/**
 * 구매 일의 승인 줄 상태다. {@link ActionStatus} 에 주문 확인을 더한 값이고 저장하지 않는다.
 */
public enum PurchaseTaskStatus {
    PENDING,
    EXECUTING,
    SUCCEEDED,
    FAILED,
    UNKNOWN,
    WAITING,
    REJECTED,
    EXPIRED,
    /** 최종 승인 뒤 주문이 확인됐다. 승인 줄의 결과 글로 가리고 {@link #SUCCEEDED} 보다 앞선다. */
    PURCHASE_CONFIRMED;


    public static PurchaseTaskStatus of(ActionStatus status) {
        return switch (status) {
            case PENDING -> PENDING;
            case EXECUTING -> EXECUTING;
            case SUCCEEDED -> SUCCEEDED;
            case FAILED -> FAILED;
            case UNKNOWN -> UNKNOWN;
            case WAITING -> WAITING;
            case REJECTED -> REJECTED;
            case EXPIRED -> EXPIRED;
        };
    }
}
