package com.bifos.assistant.followup.application.dto;

/**
 * 에이전트가 낸 제안을 둘 대화와, 상한과 거절 쿨다운을 셀 열쇠다.
 *
 * @param conversationId 제안 줄에 적을 대화
 * @param checkAgentId 살펴보기 제안이면 셀 에이전트, 사람 대화의 제안이면 null
 */
public record ProposalHome(Long conversationId, Long checkAgentId) {

    public boolean fromCheck() {
        return checkAgentId != null;
    }
}
