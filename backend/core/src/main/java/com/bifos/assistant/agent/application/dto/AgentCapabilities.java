package com.bifos.assistant.agent.application.dto;

import java.util.List;

/**
 * 에이전트가 할 수 있는 일이다(docs/features/agent/agent-team/spec.md 의 DECISION17). 두 목록 모두 이름순이다.
 *
 * @param connectors 연결과 바인딩이 모두 준비된 플러그인의 보이는 이름
 * @param skills 올린 스킬의 이름
 * @param connectorRemoved 붙은 플러그인이 모두 카탈로그에서 빠져 이 에이전트로 할 일이 없어졌다. 참이면 맡길 곳과 고르기에서 뺀다
 * (docs/features/agent/agent-team/flow.md 「플러그인이 없어진 에이전트」)
 * @param detachedConnectors 사용자가 이 에이전트에서 직접 떼어 지금 쓸 수 없는 독립 기능 플러그인의 보이는 이름. 맡기는 모델에게만 알린다
 * (docs/features/connectors/connection-explain/spec.md 의 REQ9)
 * @param preparingConnectors 연결은 돼 있고 이 에이전트에 반영하는 중이라 아직 쓸 수 없는 플러그인. 맡기는 모델에게만 알린다
 * (docs/features/connectors/connector/flow.md 의 「준비하는 중임을 알리기」)
 */
public record AgentCapabilities(List<String> connectors, List<String> skills, boolean connectorRemoved, List<String> detachedConnectors,
    List<Preparing> preparingConnectors) {

    /**
     * 준비하는 중인 플러그인 하나다.
     *
     * @param name 보이는 이름
     * @param readyInMinutes 늦어도 준비되기까지 남은 분. 언제 끝날지 모르면 null
     */
    public record Preparing(String name, Integer readyInMinutes) {
    }


    public static final AgentCapabilities NONE = new AgentCapabilities(List.of(), List.of());


    public AgentCapabilities {
        connectors = List.copyOf(connectors);
        skills = List.copyOf(skills);
        detachedConnectors = List.copyOf(detachedConnectors);
        preparingConnectors = List.copyOf(preparingConnectors);
    }


    /** 준비하는 중인 플러그인이 없는 에이전트다. */
    public AgentCapabilities(List<String> connectors, List<String> skills, boolean connectorRemoved, List<String> detachedConnectors) {
        this(connectors, skills, connectorRemoved, detachedConnectors, List.of());
    }


    public AgentCapabilities(List<String> connectors, List<String> skills) {
        this(connectors, skills, false, List.of());
    }
}
