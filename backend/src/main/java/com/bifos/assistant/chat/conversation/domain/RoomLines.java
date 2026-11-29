package com.bifos.assistant.chat.conversation.domain;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 기본 대화에 turn 잠금 없이 끼어드는 두 줄(옮긴 줄과 알림 줄)을 알아본다(single-chat-ui 설계 「사람이 없을 때 생긴 결과의 자리」).
 *
 * <p>옮긴 줄은 보관함 대화에 남은 사람 없는 turn 의 답을 기본 대화에 다시 적은 {@code SYSTEM} 메시지다. 본문이 암호화될 수 있어 SQL 로
 * 찾지 않고 읽은 뒤 머리 글로 본다. 화면의 {@code web/src/lib/room.ts} 가 같은 머리로 그 줄을 그린다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RoomLines {

    /** 옮긴 줄의 첫 줄 머리다. 그 뒤에 「「Gmail 담당」 이 새 메일을 살펴봤어요」 같은 글이 온다. */
    public static final String TRANSFER_HEAD = "[옮긴 결과] ";


    /** 옮긴 줄의 본문이다. 첫 줄 뒤에 빈 줄과 원래 답 전문을 둔다. */
    public static String transferred(String firstLine, String answer) {
        return TRANSFER_HEAD + firstLine + "\n\n" + answer;
    }


    /** 옮긴 줄인가. */
    public static boolean isTransfer(ChatMessage message) {
        return message.role() == MessageRole.SYSTEM && message.content().startsWith(TRANSFER_HEAD);
    }


    /** 옮긴 줄이거나 알림 줄인가. 다시 생성과 질문 찾기가 건너뛴다(설계 DECISION29). */
    public static boolean interjected(ChatMessage message) {
        return message.role() == MessageRole.SYSTEM && (message.notificationId() != null || isTransfer(message));
    }
}
