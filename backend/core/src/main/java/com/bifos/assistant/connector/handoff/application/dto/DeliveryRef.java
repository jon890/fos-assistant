package com.bifos.assistant.connector.handoff.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 결과 전달 묶음의 번호와 상태다. 화면의 다시 전달 단추가 쓴다.
 *
 * @param status {@code DELIVERING}, {@code DELIVERED}, {@code FAILED}, {@code STOPPED}
 * @param afterMessageId 카드 응답의 {@code failedDeliveries} 에서만 채운다. 실패하거나 멈춘 시각에 대화의 마지막이던 메시지 번호다
 */
public record DeliveryRef(Long deliveryId, String status, @JsonInclude(JsonInclude.Include.NON_NULL) Long afterMessageId) {

    /** 일 카드의 결과 답 묶음처럼 그릴 자리를 카드가 갖는 것이다. */
    public DeliveryRef(Long deliveryId, String status) {
        this(deliveryId, status, null);
    }
}
