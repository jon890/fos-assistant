package com.bifos.assistant.memory.domain;

import java.util.List;
import java.util.stream.Stream;

/**
 * 공용 제안의 대상과 검토 정보다. 제안자 번호는 담지 않는다.
 *
 * @param baseSection 제안의 바탕이 된 공용 절 본문의 SHA-256. 그 절이 없었거나 막힘 제안이면 null 이다
 * @param heard 사이트에서 일하지 않고 사용자에게 직접 들은 사실이다. 칸이 생기기 전에 저장한 줄은 거짓으로 읽는다
 */
public record TaskProposal(Kind kind, String site, String filePath, String section, List<String> proposers,
    String rejectedReason, boolean rejectedBefore, String baseSection, Boolean heard) {

    public TaskProposal {
        proposers = List.copyOf(proposers);
        heard = Boolean.TRUE.equals(heard);
    }


    public TaskProposal withProposer(String proposer) {
        return proposers.contains(proposer) ? this : withProposers(Stream.concat(proposers.stream(), Stream.of(proposer)).toList());
    }


    public TaskProposal withoutProposer(String proposer) {
        return withProposers(proposers.stream().filter(value -> !value.equals(proposer)).toList());
    }


    public TaskProposal withProposers(List<String> next) {
        return new TaskProposal(kind, site, filePath, section, next, rejectedReason, rejectedBefore, baseSection, heard);
    }


    public TaskProposal withBase(String nextBase) {
        return new TaskProposal(kind, site, filePath, section, proposers, rejectedReason, rejectedBefore, nextBase, heard);
    }


    public TaskProposal withHeard(boolean next) {
        return new TaskProposal(kind, site, filePath, section, proposers, rejectedReason, rejectedBefore, baseSection, next);
    }


    public TaskProposal rejected(String reason) {
        return new TaskProposal(kind, site, filePath, section, proposers, reason, true, baseSection, heard);
    }


    /** 사이트의 길을 담은 제안인가. 막힘 제안은 관리자만 본다. */
    public boolean route() {
        return kind != Kind.BLOCKED;
    }


    public enum Kind {
        FIX,
        NEW_PLAYBOOK,
        BLOCKED
    }
}
