package com.bifos.assistant.agent.application.dto;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;

/**
 * 에이전트를 등록할 때 기능 서비스가 받는 값이다.
 *
 * @param ownerEmail 주인의 메일 주소. 꼭 있어야 한다
 */
public record AgentRegistration(
    String code,
    String name,
    String hermesProfile,
    String apiBaseUrl,
    CostMode costMode,
    CredentialScope credentialScope,
    String ownerEmail) {
}
