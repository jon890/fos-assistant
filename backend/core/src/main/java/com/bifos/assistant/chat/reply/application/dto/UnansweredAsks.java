package com.bifos.assistant.chat.reply.application.dto;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Ask;
import java.util.List;

/**
 * 답 하나에 든 선택 카드 가운데 아직 답하지 않은 것이다.
 *
 * @param executionId 카드가 든 답의 실행
 */
public record UnansweredAsks(Long executionId, List<Ask> asks) {

    public UnansweredAsks {
        asks = List.copyOf(asks);
    }
}
