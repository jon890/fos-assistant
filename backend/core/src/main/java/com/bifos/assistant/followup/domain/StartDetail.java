package com.bifos.assistant.followup.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 할 일의 「지금 하기」 와 제안의 「지금 바로 진행하기」 가 쓰는 시작 글과 시작 표시다. 할 일의 {@code detail_json} 에 암호화해
 * 둔다(docs/features/connectors/card-statement/design.md 의 「할 일에서 시작하기」).
 *
 * @param startText 누르면 사용자 메시지로 보낼 글
 * @param started 마지막으로 시작한 자리. 시작하지 않았거나 대기 글을 취소했으면 null
 * @param proposal 비서가 스스로 낸 제안이면 카드에 보일 글. 사용자가 예약 작업에 저장해 둔 시작 글이면 null
 * @param attachedBy 예약 작업에 저장해 둔 글을 붙인 실행의 번호. 비서가 낸 제안의 글이면 null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record StartDetail(String startText, Started started, Proposal proposal, Long attachedBy) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 예약 작업에 저장해 둔 시작 글이다. */
    public static StartDetail of(String startText, Long executionId) {
        return new StartDetail(startText, null, null, executionId);
    }


    /** 비서가 스스로 낸 제안의 시작 글이다. */
    public static StartDetail of(ProposalText text) {
        return new StartDetail(text.startText(), null, new Proposal(text.reason(), text.source(), text.offer()), null);
    }


    public StartDetail startedAt(Started place) {
        return new StartDetail(startText, place, proposal, attachedBy);
    }


    public StartDetail notStarted() {
        return new StartDetail(startText, null, proposal, attachedBy);
    }


    public String encode() {
        return JSON.writeValueAsString(this);
    }


    /** 저장된 값을 읽는다. 읽지 못하거나 시작 글이 없으면 비어 있다. */
    public static Optional<StartDetail> decode(String value) {
        try {
            return Optional.ofNullable(JSON.readValue(value, StartDetail.class))
                .filter(detail -> detail.startText() != null && !detail.startText().isBlank());
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }


    /** 글을 내지 않는다. 시작 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "StartDetail[started=" + started + "]";
    }


    /**
     * 제안 카드가 시작 글과 함께 보일 글이다. 칸의 뜻은 {@link ProposalText} 가 갖는다.
     */
    public record Proposal(String reason, String source, String offer) {

        /** 글을 내지 않는다. */
        @Override
        public String toString() {
            return "Proposal[]";
        }
    }

    /**
     * 시작 글을 넣은 자리다.
     *
     * @param conversationId 넣은 대화 번호
     * @param afterMessageId 넣을 때 그 대화의 마지막 메시지 번호. 보낸 메시지는 이 번호 뒤에 있다
     */
    public record Started(long conversationId, long afterMessageId) {
    }
}
