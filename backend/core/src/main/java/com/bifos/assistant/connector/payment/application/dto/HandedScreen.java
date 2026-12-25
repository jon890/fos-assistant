package com.bifos.assistant.connector.payment.application.dto;

import java.time.Instant;

/**
 * 사람에게 넘긴 화면 하나다.
 *
 * @param at 처음 넘긴 때
 * @param returnedAt 마지막으로 돌려받은 때. 아직 돌려받지 않았으면 null 이다
 */
public record HandedScreen(Instant at, Instant returnedAt) {
    /** 승인보다 나중에 돌려받았는가. 같은 때면 어느 쪽이 먼저인지 모르고, 승인 시각을 모르면 앞선 승인일 수 있어 나중으로 본다. */
    public boolean returnedSince(Instant approvedAt) {
        return returnedAt != null && (approvedAt == null || !approvedAt.isAfter(returnedAt));
    }
}
