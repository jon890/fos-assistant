package com.bifos.assistant.chat.conversation.domain;

/**
 * 대기 글이 이미 시작한 일을 잇는 글인지다(docs/features/admin/usage-daily-quota/design.md 의 "시작 종류").
 *
 * @param executionId 이 글이 잇는 원래 실행. 서버가 확인한 것만 적는다. 새 요청이면 null 이다
 * @param cardAnswer 화면이 질문 카드의 답으로 보낸 글인가. 열린 카드의 답으로 확인하지 못했어도 참이다. 모델이 쓴 질문과 선택지가 섞여 있어 스킬을 글 중간에서 찾지 않는 데 쓴다
 */
public record Followed(Long executionId, boolean cardAnswer) {

    /** 사용자가 새로 청한 글이다. */
    public static final Followed NONE = new Followed(null, false);


    /** 그 실행을 잇는 글이다. {@code executionId} 가 null 이면 {@link #NONE} 과 같다. */
    public static Followed of(Long executionId) {
        return new Followed(executionId, false);
    }


    /** 질문 카드의 답이다. {@code executionId} 는 열린 카드의 답으로 확인했을 때만 있다. */
    public static Followed ofCardAnswer(Long executionId) {
        return new Followed(executionId, true);
    }
}
