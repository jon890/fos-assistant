package com.bifos.assistant.chat.conversation.domain;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 기본 대화에 turn 잠금 없이 끼어드는 두 줄(옮긴 줄과 알림 줄)을 알아본다(single-chat-ui 설계 「사람이 없을 때 생긴 결과의 자리」).
 *
 * <p>옮긴 줄은 보관함 대화에 남은 사람 없는 turn 의 답을 기본 대화에 다시 적은 {@code SYSTEM} 메시지다. 본문이 암호화될 수 있어 SQL 로
 * 찾지 않고 읽은 뒤 머리 글로 본다. 화면의 {@code web/src/lib/room.ts} 가 같은 머리로 그 줄을 그린다.
 *
 * <p>살펴보기의 결과 메시지({@link #RESULT_HEAD})도 옮긴 줄로 본다. 다시 생성과 질문 묶음에서 빠지고, 답장은 바깥 글로 감싸고, 기억 판정은
 * 바깥 글을 읽은 대화로 본다(check-result-message 설계 DECISION2).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RoomLines {

    /** 옮긴 줄의 첫 줄 머리다. 그 뒤에 「「메일 담당」 이 새 메일을 살펴봤어요」 같은 글이 온다. */
    public static final String TRANSFER_HEAD = "[옮긴 결과] ";

    /** 결과 메시지의 머리다. 그 뒤에 버전 번호가 붙은 JSON 이 온다. 읽고 쓰기는 {@code RoomResults} 가 갖는다. */
    public static final String RESULT_HEAD = "[결과 메시지] ";


    /** 옮긴 줄의 본문이다. 첫 줄 뒤에 빈 줄과 원래 답 전문을 둔다. */
    public static String transferred(String firstLine, String answer) {
        return TRANSFER_HEAD + firstLine + "\n\n" + answer;
    }


    /** 옮긴 줄인가. 결과 메시지도 옮긴 줄이다. */
    public static boolean isTransfer(ChatMessage message) {
        return message.role() == MessageRole.SYSTEM
            && (message.content().startsWith(TRANSFER_HEAD) || message.content().startsWith(RESULT_HEAD));
    }


    /** 결과 메시지인가. */
    public static boolean isResult(ChatMessage message) {
        return message.role() == MessageRole.SYSTEM && message.content().startsWith(RESULT_HEAD);
    }


    /** 옮긴 줄이거나 알림 줄인가. 다시 생성과 질문 찾기가 건너뛴다(설계 DECISION29). */
    public static boolean interjected(ChatMessage message) {
        return message.role() == MessageRole.SYSTEM && (message.notificationId() != null || isTransfer(message));
    }


    /**
     * 다시 생성과 마무리 답이 마지막 질문을 찾을 때 건너뛸 줄이다. 옮긴 줄과 알림 줄({@link #interjected}), 비서에게 보내지 않은 답 중 글
     * (「멈췄어요」, 「이미 답이 끝났어요」)이다. 뒤의 둘은 그 turn 의 답보다 뒤에 저장될 수 있다(mid-turn-message 설계 「말풍선의 한 줄」).
     */
    public static boolean skippedForAnswer(ChatMessage message) {
        return interjected(message) || message.role() == MessageRole.USER && message.steerState() != null && message.steerState().unsent();
    }
}
