package com.bifos.assistant.connector.handoff.application.dto;

/**
 * 결과 전달 묶음의 번호와 상태다. 화면의 다시 전달 단추가 쓴다.
 *
 * @param status {@code DELIVERING}, {@code DELIVERED}, {@code FAILED}, {@code STOPPED}
 */
public record DeliveryRef(Long deliveryId, String status) {
}
