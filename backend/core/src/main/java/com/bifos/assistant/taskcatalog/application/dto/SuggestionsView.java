package com.bifos.assistant.taskcatalog.application.dto;

import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import java.util.List;

/**
 * 할 일 화면 추천 탭 "비서의 제안" 의 그날 상태와 카드다(docs/features/agent/task-catalog/design.md 의 「제안의 하루와 상태(PR3)」).
 *
 * @param state {@code NONE} 이면 보일 제안이 없고 고르는 중도 아니다. {@code PREPARING} 이면 고르는 중이다. {@code READY} 면 카드가 있다
 * @param cards 저장한 5장 이하에서 지금 숨김과 시작 제어가 걸린 근거를 뺀 것. {@code READY} 가 아니면 비어 있다
 */
public record SuggestionsView(State state, List<SuggestedCard> cards) {

    public static final SuggestionsView NONE = new SuggestionsView(State.NONE, List.of());
    public static final SuggestionsView PREPARING = new SuggestionsView(State.PREPARING, List.of());


    public SuggestionsView {
        cards = List.copyOf(cards);
    }


    public enum State {
        NONE,
        PREPARING,
        READY
    }
}
