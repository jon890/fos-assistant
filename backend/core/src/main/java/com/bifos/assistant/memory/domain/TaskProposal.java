package com.bifos.assistant.memory.domain;

import java.util.List;
import java.util.stream.Stream;

/**
 * 공용 제안의 대상과 검토 정보다. 제안자 번호는 담지 않는다.
 *
 * @param baseSection 제안의 바탕이 된 공용 절 본문의 SHA-256. 그 절이 없었거나 막힘 제안이면 null 이다
 * @param heard 이 줄에 온 글이 모두 사이트에서 일하지 않고 사용자에게 직접 들은 것이다. 거짓이면 사이트에서 읽은 글이 섞였을 수 있다
 * @param includesHeard 화면에서 직접 확인하지 않은 내용(사용자에게 들은 말 따위)이 하나라도 들어 있거나 그런 제안을 이어받았다. 한 번 참이면 돌아가지 않는다. 관리자에게 보이는 표시가 쓴다
 * @param failedProposers 이 제안대로 하다 막힌 사람의 지문이다. 같은 글을 다시 내도 그 사람에게는 주지 않는다
 * @param blockReason 막힘 제안이 지금 담았거나 관리자가 확인할 때 담았던 까닭의 지문이다. 원문은 닫을 때 비우므로 까닭이 달라졌는지를 이 값으로 본다. 다른 종류면 null 이다
 */
public record TaskProposal(Kind kind, String site, String filePath, String section, List<String> proposers,
    String rejectedReason, boolean rejectedBefore, String baseSection, Boolean heard, Boolean includesHeard, List<String> failedProposers,
    String blockReason) {

    public TaskProposal {
        proposers = List.copyOf(proposers);
        // 뒤에 생긴 칸은 전에 저장한 줄의 JSON 에 없다.
        heard = Boolean.TRUE.equals(heard);
        includesHeard = heard || Boolean.TRUE.equals(includesHeard);
        failedProposers = failedProposers == null ? List.of() : List.copyOf(failedProposers);
    }


    /** 아직 제안자와 바탕이 없는 새 제안이다. */
    public static TaskProposal of(Kind kind, String site, String filePath, String section, boolean heard) {
        return new TaskProposal(kind, site, filePath, section, List.of(), null, false, null, heard, heard, List.of(), null);
    }


    public TaskProposal withProposer(String proposer) {
        return proposers.contains(proposer) ? this : withProposers(Stream.concat(proposers.stream(), Stream.of(proposer)).toList());
    }


    public TaskProposal withoutProposer(String proposer) {
        return withProposers(proposers.stream().filter(value -> !value.equals(proposer)).toList());
    }


    public TaskProposal withProposers(List<String> next) {
        return new TaskProposal(kind, site, filePath, section, next, rejectedReason, rejectedBefore, baseSection, heard, includesHeard, failedProposers,
            blockReason);
    }


    public TaskProposal withBase(String nextBase) {
        return new TaskProposal(kind, site, filePath, section, proposers, rejectedReason, rejectedBefore, nextBase, heard, includesHeard,
            failedProposers, blockReason);
    }


    /**
     * @param only 이 줄에 온 글이 모두 사용자에게 들은 것인가
     * @param included 화면에서 확인하지 않은 내용이 하나라도 들어 있는가
     */
    public TaskProposal withHeard(boolean only, boolean included) {
        return new TaskProposal(kind, site, filePath, section, proposers, rejectedReason, rejectedBefore, baseSection, only, included,
            failedProposers, blockReason);
    }


    /** @param next 막힘 제안에 담은 까닭의 지문 */
    public TaskProposal withBlockReason(String next) {
        return new TaskProposal(kind, site, filePath, section, proposers, rejectedReason, rejectedBefore, baseSection, heard, includesHeard,
            failedProposers, next);
    }


    /** 그 사람을 제안에서 빼고 막혔다고 적는다. */
    public TaskProposal failedBy(String proposer) {
        List<String> next = hasFailed(proposer) ? failedProposers : Stream.concat(failedProposers.stream(), Stream.of(proposer)).toList();
        return new TaskProposal(kind, site, filePath, section, withoutProposer(proposer).proposers(), rejectedReason, rejectedBefore, baseSection,
            heard, includesHeard, next, blockReason);
    }


    public boolean hasFailed(String proposer) {
        return failedProposers.contains(proposer);
    }


    public TaskProposal rejected(String reason) {
        return new TaskProposal(kind, site, filePath, section, proposers, reason, true, baseSection, heard, includesHeard, failedProposers,
            blockReason);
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
