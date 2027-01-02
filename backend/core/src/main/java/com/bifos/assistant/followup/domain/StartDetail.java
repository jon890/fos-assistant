package com.bifos.assistant.followup.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 할 일과 제안의 「지금 하기」 가 쓰는 시작 글과, 「다르게 하기」 까지 셋이 남기는 시작 표시다. 할 일의 {@code detail_json} 에 암호화해
 * 둔다(docs/features/connectors/card-statement/design.md 의 「할 일에서 시작하기」).
 *
 * @param startText 누르면 사용자 메시지로 보낼 글. 시작 글이 없는 할 일을 「다르게 하기」 로 시작했으면 null
 * @param started 마지막으로 시작한 자리. 시작하지 않았거나 대기 글을 취소했으면 null
 * @param proposal 비서가 스스로 낸 제안이면 카드에 보일 글. 사용자가 예약 작업에 저장해 둔 시작 글이면 null
 * @param attachedBy 예약 작업에 저장해 둔 글을 붙인 실행의 번호. 비서가 낸 제안의 글이면 null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record StartDetail(String startText, Started started, Proposal proposal, Long attachedBy) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 시작 글이 없는 할 일을 「다르게 하기」 로 시작할 때 표시를 적을 빈 값이다. */
    public static StartDetail markOnly() {
        return new StartDetail(null, null, null, null);
    }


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


    /** 제목이나 기한을 고칠 때마다 이전 완료 요청의 권한을 거두되 진행 중인 일의 시작 자리는 남긴다. */
    public StartDetail requireCompletionConfirmation() {
        return started == null ? this : startedAt(new Started(started.conversationId(), started.afterMessageId(), true, started.revisionNumber() + 1));
    }


    /** 적을 것이 없는가. 시작 글이 없는 할 일의 시작 표시를 지운 뒤다. */
    public boolean blank() {
        return !hasStartText() && started == null;
    }


    public boolean hasStartText() {
        return startText != null && !startText.isBlank();
    }


    public String encode() {
        return JSON.writeValueAsString(this);
    }


    /** 저장된 값을 읽는다. 읽지 못하거나 시작 글과 시작 표시가 모두 없으면 비어 있다. */
    public static Optional<StartDetail> decode(String value) {
        try {
            return Optional.ofNullable(JSON.readValue(value, StartDetail.class))
                .filter(detail -> !detail.blank());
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
     * @param completionConfirmationRequired 제목이나 기한만 고쳐 이어진 시작 글의 근거 없이 완료할 수 없는가. 값이 없으면 그대로 완료할 수 있다
     * @param completionRevision 이 시작에서 제목이나 기한을 고친 횟수. 기존 값에 없으면 0이다
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Started(long conversationId, long afterMessageId, @Nullable Boolean completionConfirmationRequired, @Nullable Long completionRevision) {

        public Started(long conversationId, long afterMessageId) {
            this(conversationId, afterMessageId, null, null);
        }


        public long revisionNumber() {
            return completionRevision == null ? 0 : completionRevision;
        }


        public boolean requiresCompletionConfirmation() {
            return Boolean.TRUE.equals(completionConfirmationRequired);
        }
    }
}
