package com.bifos.assistant.agent.application.port;

import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 에이전트에 붙어 쓸 수 있는 플러그인의 보이는 이름을 읽는다(docs/features/agent/agent-team/design.md 「할 수 있는 일을 모으기」).
 *
 * <p>{@code connector} 가 {@code agent} 보다 위라 port 를 여기 두고 {@code connector} 가 구현한다. 이름은 카탈로그가 갖고,
 * 카탈로그 캐시가 비었으면 대시보드를 부른다. 그래서 「대시보드를 부르지 않는다」 가 약속인 {@link AgentConnectorBindings} 와 나눈다.
 * 카탈로그를 읽지 못하면 예외 대신 이름을 비운다. 에이전트 목록이 카탈로그 장애로 실패하지 않게 하려는 것이다.
 */
public interface AgentConnectorNames {

    /**
     * 연결과 바인딩이 모두 준비된({@code READY}) 플러그인의 이름이다. 에이전트 번호마다 이름순이고, 없는 에이전트는 빠진다.
     */
    Map<Long, List<String>> readyConnectorNames(Collection<Long> agentIds);


    /**
     * 사용자가 에이전트에서 직접 떼어 지금 어디에도 붙지 않았고 다시 붙일 수 있는({@code READY}) 독립 기능 플러그인의 이름이다. 마지막으로 뗀 에이전트 번호마다 이름순이고, 없는
     * 에이전트는 빠진다. 카탈로그를 읽지 못하면 비운다.
     *
     * @param ownerByAgentId 비공개 에이전트의 번호마다 주인 번호. 연결의 주인과 같은 에이전트에만 싣는다
     */
    Map<Long, List<String>> detachedConnectorNames(Map<Long, Long> ownerByAgentId);


    /**
     * 연결은 준비됐고 그 에이전트에 반영하는 중인 플러그인과 남은 시간이다. 반영이 실패했거나 멈춘 것은 뺀다. 에이전트 번호마다 이름순이고, 없는
     * 에이전트는 빠진다. 카탈로그를 읽지 못하면 비운다.
     */
    Map<Long, List<AgentCapabilities.Preparing>> preparingConnectors(Collection<Long> agentIds);


    /**
     * 붙은 바인딩이 하나 이상이고 그 플러그인이 모두 카탈로그에서 빠진 에이전트의 번호다. 바인딩과 연결의 상태는 보지 않는다.
     * 카탈로그를 읽지 못하거나 비어 있으면 빈 집합이다. 대시보드 장애 동안 멀쩡한 에이전트를 쓸 수 없다고 보이지 않게 하려는 것이다.
     */
    Set<Long> onlyRemovedConnectors(Collection<Long> agentIds);
}
