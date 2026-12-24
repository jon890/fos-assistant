package com.bifos.assistant.memory.taskknowledge.application.dto;

/**
 * 비서가 낸 제안의 처리 결과다.
 *
 * @param previous 먼저 읽고 합쳐야 할 내 옛 제안. {@link Outcome#READ_FIRST} 일 때만 있다
 */
public record ProposalSubmission(Outcome outcome, PendingProposal previous) {

    public static ProposalSubmission of(Outcome outcome) {
        return new ProposalSubmission(outcome, null);
    }


    public enum Outcome {
        STORED,
        /** 그 사이트에서 일하지 않았고 사용자에게 직접 들은 말로도 볼 수 없다. */
        NOT_ALLOWED,
        /** 평가 전용 사용자의 제안은 저장하지 않는다. */
        EVALUATION,
        /** 같은 글을 관리자가 이미 받아들였고 공용 절이 그 뒤 바뀌었다. */
        ALREADY_ACCEPTED,
        /** 같은 절에 낸 내 옛 제안을 이 실행이 읽지 않았다. */
        READ_FIRST
    }
}
