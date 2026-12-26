package com.bifos.assistant.chat.conversation.domain;

/**
 * 대기 글이 이미 시작한 일을 잇는 글인지와, 서버가 넣은 글인지다(docs/features/admin/usage-daily-quota/design.md 의 "시작 종류").
 *
 * @param executionId 이 글이 잇는 원래 실행. 서버가 확인한 것만 적는다. 새 요청이면 null 이다
 * @param serverAdded 서버가 넣은 글이다. 대기 줄의 개수와 길이 상한에 세지 않는다. 한 번 적으면 지우지 않는다
 * @param sendFirst 멈춘 줄에서도 이 글만 먼저 보낸다. 「그만해」 글로 멈춰 줄을 멈추거나 보내다 실패하면 지운다
 */
public record Followed(Long executionId, boolean serverAdded, boolean sendFirst) {


    /** 사용자가 새로 청한 글이다. */
    public static final Followed NONE = new Followed(null, false, false);

    /** 그 실행을 잇는 글이다. {@code executionId} 가 null 이면 {@link #NONE} 과 같다. */
    public static Followed of(Long executionId) {
        return new Followed(executionId, false, false);
    }


    /** 서버가 넣어 멈춘 줄에서도 먼저 보낼 글이다. */
    public static Followed addedByServer(Long executionId) {
        return new Followed(executionId, true, true);
    }


    Followed waiting() {
        return new Followed(executionId, serverAdded, false);
    }
}
