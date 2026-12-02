package com.bifos.assistant.chat.conversation.application.dto;

/**
 * 대화 기록의 어느 범위를 읽을지다(chat-paging 설계 「인터페이스와 데이터」).
 *
 * @param kind 범위의 종류
 * @param id {@code BEFORE}, {@code AFTER}, {@code AROUND} 는 메시지 번호, {@code AROUND_EXECUTION} 은 실행 번호. 나머지는 null
 */
public record MessageCursor(Kind kind, Long id) {

    /** 대화 전체다. 옛 이력 조회와 품질 평가가 쓴다. */
    public static final MessageCursor ALL = new MessageCursor(Kind.ALL, null);

    /** 최근 단위 30개다. */
    public static final MessageCursor LATEST = new MessageCursor(Kind.LATEST, null);


    public enum Kind {
        ALL,
        LATEST,
        BEFORE,
        AFTER,
        AROUND,
        AROUND_EXECUTION
    }


    public static MessageCursor before(Long id) {
        return new MessageCursor(Kind.BEFORE, id);
    }


    public static MessageCursor after(Long id) {
        return new MessageCursor(Kind.AFTER, id);
    }


    public static MessageCursor around(Long id) {
        return new MessageCursor(Kind.AROUND, id);
    }


    public static MessageCursor aroundExecution(Long executionId) {
        return new MessageCursor(Kind.AROUND_EXECUTION, executionId);
    }


    /** 사용자가 대화를 처음 연 요청인가. 커서 없는 요청만 보고를 연 것으로 적는다. */
    public boolean opensConversation() {
        return kind == Kind.ALL || kind == Kind.LATEST;
    }
}
