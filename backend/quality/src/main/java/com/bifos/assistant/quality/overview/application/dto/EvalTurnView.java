package com.bifos.assistant.quality.overview.application.dto;

import java.util.List;

/**
 * 문항의 한 차례다.
 *
 * @param card 차례가 띄운 승인 카드를 어떻게 하는지. 정하지 않았으면 null
 * @param actions 실행기가 누르는 화면 단추 동작의 이름
 */
public record EvalTurnView(String text, String attachment, boolean newConversation, String card, List<String> actions) {

    public EvalTurnView {
        actions = List.copyOf(actions);
    }
}
