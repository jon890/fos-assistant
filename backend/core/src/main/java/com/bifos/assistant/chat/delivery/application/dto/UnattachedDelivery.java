package com.bifos.assistant.chat.delivery.application.dto;

import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import java.time.Instant;

/**
 * 알림 줄도 결과 답도 없는 {@code FAILED}, {@code STOPPED} 전달 묶음 하나다.
 *
 * @param deliveryId 묶음 번호
 * @param status 묶음의 상태
 * @param updatedAt 그 상태가 된 시각. 다시 전달 단추를 그릴 자리를 정한다
 */
public record UnattachedDelivery(Long deliveryId, DeliveryStatus status, Instant updatedAt) {
}
