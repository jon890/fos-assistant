package com.bifos.assistant.chat.nextturn.application.dto;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;

/**
 * 대기 줄에 글을 더한 결과다. 더한 트랜잭션이 커밋한 뒤 화면 알림과 판단 시작, 다음 turn 열기가 이 값을 받는다.
 *
 * @param conversation 글을 더한 대화
 * @param queue 더한 뒤의 대기 줄
 * @param judged 더한 글에 판단 표시를 붙였다. 커밋 뒤 판단을 시작한다
 */
public record PendingAppend(Conversation conversation, PendingMessages queue, boolean judged) {

    /** 더한 글이다. */
    public PendingMessage added() {
        return queue.items().getLast();
    }
}
