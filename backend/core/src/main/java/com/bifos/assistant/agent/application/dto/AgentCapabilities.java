package com.bifos.assistant.agent.application.dto;

import java.util.List;

/**
 * 에이전트가 할 수 있는 일이다(docs/features/agent/agent-team/spec.md 의 DECISION17). 두 목록 모두 이름순이다.
 *
 * @param connectors 연결과 바인딩이 모두 준비된 플러그인의 보이는 이름
 * @param skills 올린 스킬의 이름
 * @param connectorRemoved 붙은 플러그인이 모두 카탈로그에서 빠져 이 에이전트로 할 일이 없어졌다. 참이면 맡길 곳과 고르기에서 뺀다
 * (docs/features/agent/agent-team/flow.md 「플러그인이 없어진 에이전트」)
 * @param updatedDefaultDescription 위임 판단에서 예전 자동 기본 소개 대신 쓸 글. 사용자 소개를 쓰는 경우 null
 */
public record AgentCapabilities(List<String> connectors, List<String> skills, boolean connectorRemoved, String updatedDefaultDescription) {


    public static final AgentCapabilities NONE = new AgentCapabilities(List.of(), List.of());

    public AgentCapabilities {
        connectors = List.copyOf(connectors);
        skills = List.copyOf(skills);
    }


    public AgentCapabilities(List<String> connectors, List<String> skills) {
        this(connectors, skills, false);
    }


    public AgentCapabilities(List<String> connectors, List<String> skills, boolean connectorRemoved) {
        this(connectors, skills, connectorRemoved, null);
    }


    /** 맡길 대상을 고를 때 쓰는 소개다. 사용자가 저장한 소개는 이곳에서 고치지 않는다. */
    public String delegationDescription(String storedDescription) {
        return updatedDefaultDescription == null ? storedDescription : updatedDefaultDescription;
    }
}
