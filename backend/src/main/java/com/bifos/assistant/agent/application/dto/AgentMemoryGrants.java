package com.bifos.assistant.agent.application.dto;

import java.util.Set;

/**
 * 에이전트 하나가 받는 Memory collection 이다(ADR-053).
 *
 * @param collections 받는 collection 의 key
 */
public record AgentMemoryGrants(Set<String> collections) {

    /**
     * 찾은 모든 에이전트가 관리자 설정과 상관없이 받는 개인 지식 collection 이다(ADR-20261203 / personal-knowledge). 그룹 목록에 늘 붙고 관리자가
     * 붙이거나 떼지 못한다.
     */
    public static final String KNOWLEDGE = "knowledge";


    public AgentMemoryGrants {
        collections = Set.copyOf(collections);
    }


    public static AgentMemoryGrants none() {
        return new AgentMemoryGrants(Set.of());
    }
}
