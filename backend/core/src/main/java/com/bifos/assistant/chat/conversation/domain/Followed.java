package com.bifos.assistant.chat.conversation.domain;

/**
 * 대기 글이 이미 시작한 일을 잇는 글인지다(docs/features/admin/usage-daily-quota/design.md 의 "시작 종류").
 *
 * @param executionId 이 글이 잇는 원래 실행. 서버가 확인한 것만 적는다. 새 요청이면 null 이다
 */
public record Followed(Long executionId) {

    /** 사용자가 새로 청한 글이다. */
    public static final Followed NONE = new Followed(null);


    /** 그 실행을 잇는 글이다. {@code executionId} 가 null 이면 {@link #NONE} 과 같다. */
    public static Followed of(Long executionId) {
        return new Followed(executionId);
    }
}
