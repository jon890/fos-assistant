package com.bifos.assistant.connector.handoff.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 대화의 일 카드 목록이다(docs/features/agent/multi-task-card/design.md 의 「카드 응답」).
 *
 * @param recheckAt 아직 카드가 아닌 일이 카드가 될 가장 이른 시각. 없으면 null
 */
public record WorkCardsView(List<TaskCardView> cards, Instant recheckAt) {

    public WorkCardsView {
        cards = List.copyOf(cards);
    }
}
