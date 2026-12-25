package com.bifos.assistant.chat.search.domain;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import java.util.Optional;

/**
 * 지난 대화에서 찾는 줄 하나와 화면에 보이는 글이다. 어느 줄을 찾는지는 docs/features/chat/conversation-search/design.md 의 「찾는 줄」 이 갖는다.
 *
 * @param text 화면에 보이는 글. 풀지 못했으면 null 이다
 */
public record PastLine(ChatMessage message, String text) {

    /** 찾는 줄이면 그 글이다. 요약과 안내처럼 알림으로 남긴 줄, 비서에게 보내지 않은 글은 비어 있다. */
    public static Optional<PastLine> of(ChatMessage message) {
        if (message.notificationId() != null || message.steerState() != null && message.steerState().unsent()) {
            return Optional.empty();
        }
        String content = message.content();
        if (message.contentKeyId() != null && ChatMessage.UNREADABLE_CONTENT.equals(content)) {
            return Optional.of(new PastLine(message, null));
        }
        if (message.role() != MessageRole.SYSTEM) {
            return Optional.of(new PastLine(message, content));
        }
        if (RoomLines.isResult(message)) {
            return Optional.of(new PastLine(message, RoomResults.read(content).map(result -> RoomResults.readable(content)).orElse(null)));
        }
        return RoomLines.isTransfer(message)
            ? Optional.of(new PastLine(message, content.substring(RoomLines.TRANSFER_HEAD.length())))
            : Optional.empty();
    }


    public boolean readable() {
        return text != null;
    }


    /** 옮긴 결과와 결과 메시지는 사용자에게 비서가 알려 준 글로 보인다. */
    public boolean fromUser() {
        return message.role() == MessageRole.USER;
    }
}
