package com.bifos.assistant.memory.taskknowledge.application.dto;

/**
 * 관리자에게 보여 줄 제안이다. 제안자와 실행의 참조는 응답에 두지 않는다.
 *
 * @param sectionChanged 제안의 바탕이 된 공용 절이 그 뒤 바뀌었다
 * @param includesHeard 사용자가 말로 알려 준 내용이 들어 있거나 그런 제안을 대신했다. 화면에서 확인하지 않은 내용일 수 있다
 */
public record TaskProposalView(Long id, int revision, String site, String kind, String filePath, String section,
    String content, int proposerCount, boolean rejectedBefore, String rejectedReason, boolean sectionChanged,
    boolean includesHeard) {
}
