package com.bifos.assistant.chat.reply.application.dto;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Ask;
import java.util.List;

/**
 * 답 하나에 든 선택 카드 가운데 아직 답하지 않은 것이다.
 *
 * @param executionId 카드가 든 답의 실행
 * @param nextIsOpen 그 답 뒤에 알림 줄 말고는 아무 줄도 없다. 지금 저장하는 내 글이 카드 바로 다음 글이 된다
 */
public record UnansweredAsks(Long executionId, List<Ask> asks, boolean nextIsOpen) {

    public UnansweredAsks {
        asks = List.copyOf(asks);
    }
}
