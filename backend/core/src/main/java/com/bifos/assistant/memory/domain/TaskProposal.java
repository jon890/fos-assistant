package com.bifos.assistant.memory.domain;

import java.util.List;
import java.util.stream.Stream;

/** 공용 제안의 대상과 검토 정보다. 제안자 번호는 담지 않는다. */
public record TaskProposal(Kind kind, String site, String filePath, String section, List<String> proposers,
    String rejectedReason, boolean rejectedBefore) {

    public TaskProposal {
        proposers = List.copyOf(proposers);
    }


    public TaskProposal withProposer(String proposer) {
        return proposers.contains(proposer) ? this : new TaskProposal(kind, site, filePath, section,
            Stream.concat(proposers.stream(), Stream.of(proposer)).toList(), rejectedReason, rejectedBefore);
    }


    public TaskProposal rejected(String reason) {
        return new TaskProposal(kind, site, filePath, section, proposers, reason, true);
    }


    public enum Kind {
        FIX,
        NEW_PLAYBOOK,
        BLOCKED
    }
}
