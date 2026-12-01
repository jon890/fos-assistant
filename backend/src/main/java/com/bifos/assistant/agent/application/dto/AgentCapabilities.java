package com.bifos.assistant.agent.application.dto;

import java.util.List;

/**
 * 에이전트가 할 수 있는 일이다(docs/features/agent/agent-team/spec.md 의 DECISION17). 두 목록 모두 이름순이다.
 *
 * @param connectors 연결과 바인딩이 모두 준비된 플러그인의 보이는 이름
 * @param skills 올린 스킬의 이름
 * @param connectorRemoved 붙은 플러그인이 모두 카탈로그에서 빠져 이 에이전트로 할 일이 없어졌다. 참이면 맡길 곳과 고르기에서 뺀다
 * (docs/features/agent/agent-team/README.md 「플러그인이 없어진 에이전트」)
 */
public record AgentCapabilities(List<String> connectors, List<String> skills, boolean connectorRemoved) {


    public static final AgentCapabilities NONE = new AgentCapabilities(List.of(), List.of());

    public AgentCapabilities {
        connectors = List.copyOf(connectors);
        skills = List.copyOf(skills);
    }


    public AgentCapabilities(List<String> connectors, List<String> skills) {
        this(connectors, skills, false);
    }
}
