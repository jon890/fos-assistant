package com.bifos.assistant.memory.taskknowledge.application.dto;

/**
 * 관리자에게 보여 줄 제안이다. 제안자와 실행의 참조는 응답에 두지 않는다.
 *
 * @param sectionChanged 제안의 바탕이 된 공용 절이 그 뒤 바뀌었다
 */
public record TaskProposalView(Long id, int revision, String site, String kind, String filePath, String section,
    String content, int proposerCount, boolean rejectedBefore, String rejectedReason, boolean sectionChanged) {
}
