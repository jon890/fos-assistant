package com.bifos.assistant.admin.agent.application.dto;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;

/**
 * 관리자가 에이전트를 등록할 때 넘기는 값이다.
 *
 * <p>값의 모양 검증은 요청 DTO 가 끝낸다. 여기에는 검증 애너테이션을 달지 않는다.
 *
 * @param ownerEmail 주인의 메일 주소. 꼭 있어야 한다
 */
public record AgentCreateCommand(
    String code,
    String name,
    String hermesProfile,
    String apiBaseUrl,
    CostMode costMode,
    CredentialScope credentialScope,
    String ownerEmail) {
}
