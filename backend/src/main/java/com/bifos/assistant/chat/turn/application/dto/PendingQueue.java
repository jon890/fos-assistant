package com.bifos.assistant.chat.turn.application.dto;

import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import java.util.List;

/**
 * 한 대화의 대기 줄이다. {@code held} 가 참이면 사용자가 풀 때까지 보내지 않는다.
 *
 * @param added 대기 저장이 방금 더한 글. 줄을 다시 읽은 때에는 이미 다음 turn 으로 빠졌을 수 있어 따로 담는다. 다른 응답은 null 이다
 */
public record PendingQueue(boolean held, List<PendingMessage> items, PendingMessage added) {

    public static PendingQueue of(PendingMessages queue) {
        return new PendingQueue(queue.held(), queue.items(), null);
    }


    public PendingQueue withAdded(PendingMessage message) {
        return new PendingQueue(held, items, message);
    }
}
