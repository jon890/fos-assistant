package com.bifos.assistant.chat.reply.application.dto;

/**
 * 화면이 질문 카드의 답으로 보낸 글이라는 표시다. 카드의 답에는 모델이 쓴 질문과 선택지가 섞여 있어 스킬을 글 중간에서 찾지 않는다.
 *
 * @param answer 카드의 답인가
 * @param askMessageId 그 카드가 든 답의 번호. 화면이 이력을 읽지 못해 아직 모르면 null 이다. 이 번호가 있을 때만 열린 카드의 답인지 확인한다
 */
public record AskAnswerMark(boolean answer, Long askMessageId) {

    /** 카드의 답이 아니다. */
    public static final AskAnswerMark NONE = new AskAnswerMark(false, null);


    /** 요청의 두 칸으로 만든다. 번호가 있으면 카드의 답이다. */
    public static AskAnswerMark of(Boolean cardAnswer, Long askMessageId) {
        return new AskAnswerMark(Boolean.TRUE.equals(cardAnswer) || askMessageId != null, askMessageId);
    }
}
