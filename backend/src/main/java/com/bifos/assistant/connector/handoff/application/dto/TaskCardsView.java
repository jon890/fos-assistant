package com.bifos.assistant.connector.handoff.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 대화의 맡긴 일 카드 목록이다. 기준 실행 번호순이다.
 *
 * @param recheckAt 아직 카드가 아닌 도는 맡김이 카드가 될 가장 이른 시각. 그 순간에는 사건이 없으므로 화면이 이때 다시 읽는다. 없으면 null
 * @param elsewhere 기본 대화를 물었을 때만 차는 다른 대화의 기다리는 것. 최근 고친 대화가 앞이다. 다른 대화를 물으면 비어 있다
 */
public record TaskCardsView(List<TaskCardView> cards, Instant recheckAt, List<ElsewhereWaiting> elsewhere) {

    public TaskCardsView withElsewhere(List<ElsewhereWaiting> waiting) {
        return new TaskCardsView(cards, recheckAt, List.copyOf(waiting));
    }
}
