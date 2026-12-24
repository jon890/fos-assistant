package com.bifos.assistant.memory.taskknowledge.application.dto;

/**
 * 기억 화면에 보일 내 검토 전 제안이다. 제안자의 수나 지문은 담지 않는다.
 *
 * @param sectionChanged 제안한 뒤 공용 절이 바뀌어 비서에게 주지 않는다
 */
public record OwnProposalView(Long id, String site, String section, String sectionTitle, String content, boolean sectionChanged) {
}
